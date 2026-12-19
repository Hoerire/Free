package io.github.hoerire.free.hook

import android.view.View
import android.view.ViewParent
import android.widget.ImageView
import io.github.hoerire.free.logic.MonoIconViewRules
import io.github.hoerire.free.logic.NotificationIconScope
import io.github.hoerire.free.log.ModuleLog
import java.util.Collections

/**
 * 视图是否属于通知图标单色化的处理范围：只读视图树并缓存判定结果，不替换图标。
 *
 * 类名 / 资源 id 名 / 通知 key 的规则在 [NotificationIconScope] 与 [MonoIconViewRules]；
 * 这里只负责沿视图树取参、按视图缓存结果，以及作用域未命中时的诊断日志。
 */
internal class NotificationIconMonoScope(private val state: NotificationIconMonoState) {

    /** 视图类是否属于 StatusBarIconView 系（StatusBarIconView / StatIconView 等子类，按类缓存）。 */
    private val statusBarIconViewClasses = java.util.concurrent.ConcurrentHashMap<Class<*>, Boolean>()

    /** 作用域未命中日志的去重表（只对 StatusBarIconView 系视图记录，避免刷屏）。 */
    private val scopeMissSeen = Collections.synchronizedSet(HashSet<String>())

    /** onView 提前返回原因的诊断去重表。 */
    private val skipSeen = Collections.synchronizedSet(HashSet<String>())

    /** 锁屏 / 息屏显示下未识别成通知图标的视图的诊断去重表。 */
    private val keyguardSeen = Collections.synchronizedSet(HashSet<String>())

    /** 视图类是否属于 StatusBarIconView 系：自身或各级父类的类名含 StatusBarIconView。 */
    fun isStatusBarIconView(view: View): Boolean =
        statusBarIconViewClasses.getOrPut(view.javaClass) {
            MonoIconViewRules.isStatusBarIconViewClass(statusBarIconHierarchy(view))
        }

    /** 视图自身及各级父类的类名，到 View / ImageView 之前为止。 */
    private fun statusBarIconHierarchy(view: View): List<String> {
        val names = ArrayList<String>()
        var type: Class<*>? = view.javaClass
        while (type != null && type != View::class.java && type != ImageView::class.java) {
            names.add(type.name)
            type = type.superclass
        }
        return names
    }

    /**
     * 视图是否是单色化要处理的通知图标。
     *
     * 判定规则在 [NotificationIconScope]：主状态栏只认 StatusBarWindowView 根下、不在
     * 通知中心 / 控制中心 / 锁屏面板父链里的通知图标；锁屏 / 息屏显示只认钥匙屏根下的
     * 通知区或 StatusBarIconView 系视图。命中后按根视图缓存：根视图变了（例如视图被挪进
     * 通知架 / 展开面板）就重新判定，缓存不能放行过期的结果。
     */
    fun isNotificationIcon(view: ImageView): Boolean {
        val root = view.rootView
        if (state.notificationIcons[view] === root) return true
        val rootName = root?.javaClass?.name
        val keyguard = isKeyguardIcon(view)
        var parent: ViewParent? = view.parent
        var inArea = false
        val ancestorClasses = ArrayList<String>(8)
        val ancestorIds = ArrayList<String?>(8)
        var depth = 0
        while (parent is View && depth < MAX_ANCESTOR_DEPTH) {
            val candidate = parent
            val className = candidate.javaClass.name
            ancestorClasses.add(className)
            val idName =
                if (candidate.id != View.NO_ID) {
                    runCatching { candidate.resources.getResourceEntryName(candidate.id) }
                        .getOrNull()
                } else {
                    null
                }
            ancestorIds.add(idName)
            if (NotificationIconScope.isNotificationAreaId(idName)) {
                inArea = true
            }
            parent = candidate.parent
            depth++
        }
        val barIcon = isStatusBarIconView(view)
        // 已绑定 StatusBarNotification 的 StatusBarIconView 系视图不依赖容器 id 名（覆盖新版本 /
        // 新容器 / 深层包装布局），但仍要求主状态栏根且父链不在面板 / 锁屏里（只改主状态栏）。
        val hasNotification =
            barIcon &&
                (state.boundNotifications[view] != null ||
                    NotificationIconMonoNotificationReader.of(view) != null)
        val matched =
            if (keyguard) {
                NotificationIconScope.isKeyguardNotification(inArea, view.javaClass.name)
            } else {
                NotificationIconScope.isMainStatusBarNotification(
                    rootClassName = rootName,
                    ancestorClassNames = ancestorClasses,
                    ancestorIds = ancestorIds,
                    selfClassName = view.javaClass.name,
                    hasNotification = hasNotification,
                    notificationIconView = barIcon,
                )
            }
        if (!matched) {
            diagnoseKeyguardIcon(view)
            diagnoseScopeMiss(view)
            return false
        }
        if (root != null) state.notificationIcons[view] = root
        return true
    }

    /**
     * 视图是否挂在锁屏 / 息屏显示的根下。
     *
     * 息屏显示没有状态栏窗口，图标树挂在 KeyguardRootView 下；厂商也可能换成息屏显示
     * 自己的容器，所以按名字同时认这几类根（规则见 [MonoIconViewRules.isKeyguardRoot]）。
     * 未挂载的视图 rootView 是它自己，这里返回 false，由挂载后的补判再处理。
     */
    fun isKeyguardIcon(view: View): Boolean =
        MonoIconViewRules.isKeyguardRoot(view.rootView.javaClass.name)

    /** 视图所属的单色开关：锁屏 / 息屏显示图标走 [NotificationIconMonoState.aodEnabled]，其余走状态栏开关。 */
    fun isMonoEnabledFor(view: View): Boolean =
        if (isKeyguardIcon(view)) state.aodEnabled else state.enabled

    /**
     * 通知所属应用包名：优先通知（StatusBarNotification）的 packageName，
     * 其次图标视图 mSlot 的包名前缀。
     */
    fun packageOf(view: View): String? {
        // 1) setNotification 钩子捕获的通知对象；2) 视图字段里的 StatusBarNotification。
        NotificationIconMonoNotificationReader.string(
            state.boundNotifications[view] ?: NotificationIconMonoNotificationReader.of(view),
            "getPackageName",
        )?.let { return it }

        // 3) 视图 mSlot 兜底：兼容 "pkg|..." 与通知 key "0|pkg|id|tag|user"（分身用户在末段）两种格式，
        //    只取第一段会把通知 key 解析成 "0"。
        var type: Class<*>? = view.javaClass
        while (type != null && type != View::class.java) {
            val field = runCatching { type.getDeclaredField("mSlot") }.getOrNull()
            if (field != null) {
                field.apply { isAccessible = true }
                val slot = runCatching { field.get(view) as? String }.getOrNull()
                NotificationIconScope.packageFromSlot(slot)?.let { return it }
            }
            type = type.superclass
        }
        return null
    }

    /** 作用域未命中日志：对 StatusBarIconView 系视图首次出现时记录根视图与父链。 */
    private fun diagnoseScopeMiss(view: View) {
        if (!isStatusBarIconView(view)) return
        val rootName = view.rootView?.javaClass?.name
        var parent: ViewParent? = view.parent
        val chain = StringBuilder()
        var depth = 0
        while (parent is View && depth < MAX_DIAGNOSTIC_CHAIN_DEPTH) {
            if (depth > 0) chain.append(" < ")
            chain.append(parent.javaClass.simpleName)
            val idName =
                if (parent.id != View.NO_ID) {
                    runCatching { parent.resources.getResourceEntryName(parent.id) }.getOrNull()
                } else {
                    null
                }
            if (!idName.isNullOrEmpty()) chain.append('#').append(idName)
            parent = parent.parent
            depth++
        }
        val key = "miss:" + rootName + ":" + view.javaClass.name + ":" + chain
        if (scopeMissSeen.add(key)) {
            ModuleLog.debug(ModuleLog.TAG) {
                "MONO_ICON_SCOPE_MISS self=" + view.javaClass.name +
                    " root=" + rootName +
                    " chain=" + chain
            }
        }
    }

    /** onView 提前返回原因的诊断：同一个原因、类名与根视图只记录一次。 */
    fun noteSkip(view: ImageView, reason: String) {
        val key = reason + ":" + view.javaClass.name + ":" + view.rootView?.javaClass?.name
        if (skipSeen.add(key)) {
            ModuleLog.debug(ModuleLog.TAG) {
                "MONO_ICON_SKIP reason=" + reason +
                    " self=" + view.javaClass.name +
                    " root=" + view.rootView?.javaClass?.name
            }
        }
    }

    /**
     * 诊断：锁屏 / 息屏显示下没能认成通知图标的 ImageView，首次出现时记下类名与父链。
     *
     * 只写一次：息屏显示每一帧都会走绘制，不去重会把日志刷爆。
     */
    private fun diagnoseKeyguardIcon(view: ImageView) {
        if (view.drawable == null || !isKeyguardIcon(view)) return
        val chain = StringBuilder(view.javaClass.name)
        var parent: ViewParent? = view.parent
        var depth = 0
        while (parent is View && depth < MAX_DIAGNOSTIC_CHAIN_DEPTH) {
            chain.append(" < ").append(parent.javaClass.name)
            parent = parent.parent
            depth++
        }
        if (keyguardSeen.add(chain.toString())) {
            ModuleLog.debug(ModuleLog.TAG) { "MONO_ICON_KG_VIEW " + chain }
        }
    }

    private companion object {
        /** 作用域判定时最多向上查看的父视图层数。 */
        const val MAX_ANCESTOR_DEPTH = 32

        /** 诊断日志里父链最多记录的层数。 */
        const val MAX_DIAGNOSTIC_CHAIN_DEPTH = 6
    }
}
