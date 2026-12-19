package io.github.hoerire.free.hook

import android.view.View
import io.github.hoerire.free.config.KnownPackages
import io.github.hoerire.free.config.StatusIconOption
import io.github.hoerire.free.logic.StatusIconSlotMatch
import io.github.hoerire.free.logic.StatusIconSlotMatch.CaptureBranch
import io.github.hoerire.free.log.ModuleLog
import io.github.hoerire.free.log.VerboseLog
import io.github.libxposed.api.XposedInterface
import io.github.libxposed.api.XposedModule
import java.util.Collections
import java.util.WeakHashMap

/**
 * 隐藏图标的窗口扫描与登记：维护「视图 → 选项 key」登记表，并处理不走绘制层的视图。
 *
 * 登记有两条来源，缺一不可：
 * - setVisibleState 回调：视图在任意窗口绑定 / 更新时即登记，不依赖扫描是否走到该窗口；
 * - 周期扫描：覆盖主状态栏、下拉镜像及重建的实例。
 *
 * 登记只记录归属，不修改 visibility，使补位能取得真实宽度；是否绘制由 [StatusIconVisibility]
 * 按显现程度决定。时钟、电池这类不在 StatusIconContainer 中的独立视图走另一条路：
 * 绘制层 alpha 不会触发宿主重排，空档无法收回，因此按真实可见性隐藏。
 */
internal class StatusIconWindowRegistry(
    private val module: XposedModule,
    private val owner: StatusIconHider,
    private val shift: StatusIconLayoutShift,
) {
    @Volatile
    private var rootView: View? = null

    /** 模块侧主动设为 GONE 的视图；仅恢复这些，不改动宿主自身的隐藏逻辑。 */
    private val hiddenViews = Collections.synchronizedMap(WeakHashMap<View, Boolean>())

    /** 整条状态栏用 alpha 隐藏：保留触摸，避免下拉手势被一起藏没。 */
    private val alphaBackup = Collections.synchronizedMap(WeakHashMap<View, Float>())

    /**
     * 时钟 / 电池这类独立视图用真实可见性隐藏。
     *
     * 它们不在 StatusIconContainer 中，绘制层 alpha 不会触发宿主重排，空档无法收回；
     * 系统自身的「时间显示 / 电池样式：不显示」即修改可见性，采用同样做法才能一并收回宽度。
     * 绘制层登记保留：无缝镜像帧仍按 alpha 隐藏。
     */
    private val visibilityBackup = Collections.synchronizedMap(WeakHashMap<View, Int>())

    private val reportedSlots = Collections.synchronizedSet(HashSet<String>())
    private val byIdReported = Collections.synchronizedSet(HashSet<String>())

    /** 是否已见到带 slot 的状态图标。 */
    fun hasReportedSlots(): Boolean = reportedSlots.isNotEmpty()

    /** 捕获每个状态图标视图的 slot：宿主每次更新可见状态后，把视图归属到选项并登记。 */
    internal fun hookIconView(classLoader: ClassLoader) {
        val type =
            runCatching { classLoader.loadClass("com.android.systemui.statusbar.StatusBarIconView") }
                .getOrNull() ?: return
        val slotMethod = runCatching { type.getMethod("getSlot") }.getOrNull()
        type.declaredMethods
            .filter { it.name == "setVisibleState" }
            .forEach { method ->
                method.apply { isAccessible = true }
                runCatching {
                    module
                        .hook(method)
                        .setExceptionMode(XposedInterface.ExceptionMode.PROTECTIVE)
                        .setId("free.hide_icons.slot")
                        .intercept { hookCall ->
                            val proceeded = hookCall.proceed()
                            val view = hookCall.thisObject as? View
                            if (view != null) {
                                rootView = view.rootView
                                owner.roots[view.rootView] = true
                                val slot =
                                    runCatching { slotMethod?.invoke(view) as? String }
                                        .getOrNull()
                                if (slot != null) {
                                    StatusIconSlotMatch.matchKey(slot)?.let { key ->
                                        owner.registerDrawKey(view, key)
                                        // 信号格这类图标的实际绘制者为外层 Compose 包装；
                                        // 此处按内层 dot 的 slot 一并登记包装层，
                                        // 不依赖扫描是否走到当前窗口（否则偶发暴露）。
                                        val parent = view.parent
                                        if (parent is View &&
                                            parent.javaClass.name.contains("ComposeIconView")
                                        ) {
                                            owner.registerDrawKey(parent, key)
                                        }
                                    }
                                    reportSlot(slot)
                                }
                            }
                            proceeded
                        }
                }.onFailure { ModuleLog.warn("HIDE_ICON_SLOT_HOOK_FAILED", it) }
            }
    }

    /**
     * 绑定图标包装（Compose 信号格 / 非 Compose 的 WiFi 单图标）：它自己是容器的直接
     * 子视图，但内部 dotView 才有 slot。直接挂包装层的 setVisibleState：任意窗口中的
     * 实例都会在绑定 / 更新时登记，不再依赖扫描是否恰好走到该窗口。
     *
     * 名单必须包含 WiFi 的非 Compose 包装（SingleBindableStatusBarIconView /
     * ModernStatusBarWifiView）：它们不继承 StatusBarIconView，hookIconView 覆盖不到；
     * 漏掉时勾「信号」只隐藏蜂窝。
     */
    internal fun hookBindableIconViews(classLoader: ClassLoader) {
        var hooked = 0
        for (name in BINDABLE_ICON_VIEW_CLASSES) {
            val type = runCatching { classLoader.loadClass(name) }.getOrNull() ?: continue
            val method =
                runCatching {
                    type.getDeclaredMethod("setVisibleState", Int::class.javaPrimitiveType)
                }.getOrNull() ?: continue
            method.apply { isAccessible = true }
            module
                .hook(method)
                .setExceptionMode(XposedInterface.ExceptionMode.PROTECTIVE)
                .setId("free.hide_icons.wrapper")
                .intercept { hookCall ->
                    val proceeded = hookCall.proceed()
                    val view = hookCall.thisObject as? View
                    if (view != null) {
                        owner.roots[view.rootView] = true
                        rootView = view.rootView
                        // 先按子树 dotView 的 slot 归属；独立 WiFi 视图无 dot 时回退自身 getSlot。
                        val key = nestedSlotKey(view)
                            ?: slotOf(view)?.let { StatusIconSlotMatch.matchKey(it) }
                        key?.let { owner.registerDrawKey(view, it) }
                    }
                    proceeded
                }
            hooked++
        }
        if (hooked > 0) ModuleLog.info("HIDE_ICON_WRAPPER_HOOKED_" + hooked)
    }

    /** Compose 图标包装：在子树里找一个带 slot 的 StatusBarIconView，返回它对应的 key。 */
    private fun nestedSlotKey(view: View): String? {
        if (view !is android.view.ViewGroup) return null
        val queue = ArrayDeque<View>()
        for (index in 0 until view.childCount) queue.add(view.getChildAt(index))
        var visited = 0
        while (queue.isNotEmpty() && visited < 12) {
            val child = queue.removeFirst()
            visited++
            if (child.javaClass.name.contains("StatusBarIconView")) {
                slotOf(child)?.let { StatusIconSlotMatch.matchKey(it) }?.let { return it }
            }
            if (child is android.view.ViewGroup && visited < 8) {
                for (index in 0 until child.childCount) queue.add(child.getChildAt(index))
            }
        }
        return null
    }

    /** 反射读 slot（StatusBarIconView / NetworkSpeedView 都有 getSlot()）。 */
    private fun slotOf(view: View): String? =
        runCatching {
            view.javaClass.getMethod("getSlot").invoke(view) as? String
        }.getOrNull()

    private fun reportSlot(slot: String) {
        if (reportedSlots.add(slot) && reportedSlots.size <= SLOT_PROBE_LIMIT) {
            ModuleLog.info("HIDE_ICON_SLOT_" + slot)
        }
    }

    /** 独立视图：实时网速。只登记；可见性交给绘制层，宿主自己的 setVisibleState 保持原样。 */
    fun registerNetSpeed(root: View) {
        val speedId =
            runCatching {
                root.rootView.resources.getIdentifier(
                    NET_SPEED_ID,
                    "id",
                    KnownPackages.SYSTEM_UI,
                )
            }.getOrDefault(0)
        if (speedId != 0) {
            val speed = runCatching { root.rootView.findViewById<View>(speedId) }.getOrNull()
            if (speed != null) {
                owner.registerDrawKey(speed, StatusIconOption.NetSpeed.key)
            }
        }
    }

    /**
     * 遍历窗口里的所有图标视图，按类名归属到选项并登记。
     *
     * 归属分支的顺序见 [StatusIconSlotMatch.captureBranch]；发现图标容器时交给补位挂钩。
     */
    fun sweepWindow(root: View) {
        val window = root.rootView as? android.view.ViewGroup ?: return
        val queue = ArrayDeque<View>()
        queue.add(window)
        var visited = 0
        while (queue.isNotEmpty() && visited < 900) {
            val view = queue.removeFirst()
            visited++
            // 通知小图标（NotificationIconContainer）归「通知图标」功能管理；
            // 隐藏图标的登记 / 补位不得涉及它们，否则会隐藏 DSH 等通知图标并留下空槽位。
            if (inNotificationIconArea(view)) continue
            val name = view.javaClass.name
            val key =
                when (StatusIconSlotMatch.captureBranch(name)) {
                    CaptureBranch.CLOCK -> StatusIconOption.Clock.key
                    CaptureBranch.NETWORK_SPEED -> StatusIconOption.NetSpeed.key
                    // 非 Compose 绑定包装（WiFi）：先于通用 slot 分流；自身 getSlot 取不到时
                    // 回退子树 dotView 的 slot，否则被通用分支遮蔽、登记不上。
                    CaptureBranch.BINDABLE_WRAPPER ->
                        slotOf(view)?.let { StatusIconSlotMatch.matchKey(it) } ?: nestedSlotKey(view)
                    CaptureBranch.SLOT_VIEW ->
                        slotOf(view)?.let { StatusIconSlotMatch.matchKey(it) }
                    CaptureBranch.COMPOSE_WRAPPER -> nestedSlotKey(view)
                    // 图标外层包装（StatIconView 等）本身无 slot，实际的 StatusBarIconView 位于内层。
                    // 容器布局使用包装层，因此必须将包装层一并归属到 slot：否则既无法在绘制层
                    // 隐藏（内层已隐藏），也不会计入补位宽度，被隐藏图标右侧会余出一格空白。
                    CaptureBranch.STAT_ICON_WRAPPER ->
                        slotOf(view)?.let { StatusIconSlotMatch.matchKey(it) } ?: nestedSlotKey(view)
                    CaptureBranch.NONE -> null
                }
            if (key != null) {
                // 仅登记，不修改 visibility，使补位能取得真实宽度。
                owner.registerDrawKey(view, key)
            }
            if (view is android.view.ViewGroup &&
                name.contains("StatusIconContainer")
            ) {
                runCatching { shift.hookContainerLayout(view) }
            }
            if (view is android.view.ViewGroup) {
                for (index in 0 until view.childCount) queue.add(view.getChildAt(index))
            }
        }
    }

    /**
     * 是否位于通知小图标区域：NotificationIconContainer 之内，或
     * notificationIcons / notification_icon_area 之下。
     */
    private fun inNotificationIconArea(view: View): Boolean {
        var parent: android.view.ViewParent? = view.parent
        var depth = 0
        while (parent is View && depth < 12) {
            val candidate = parent
            if (candidate is android.view.ViewGroup &&
                candidate.javaClass.name.contains("NotificationIconContainer")
            ) {
                return true
            }
            if (candidate.id != View.NO_ID) {
                val name =
                    runCatching { candidate.resources.getResourceEntryName(candidate.id) }
                        .getOrNull()
                if (name == "notificationIcons" || name == "notification_icon_area") {
                    return true
                }
            }
            parent = candidate.parent
            depth++
        }
        return false
    }

    /** 按资源 id 用 alpha 隐藏（整条状态栏）；恢复时还原宿主原本的 alpha。 */
    fun hideByAlpha(root: View, idName: String, key: String, collapsed: Boolean) {
        val id =
            runCatching {
                root.rootView.resources.getIdentifier(idName, "id", KnownPackages.SYSTEM_UI)
            }.getOrDefault(0)
        if (id == 0) return
        val view = runCatching { root.rootView.findViewById<View>(id) }.getOrNull() ?: return
        if (collapsed && owner.selectedForHide(key) && !owner.isKeyguardLocked()) {
            if (!alphaBackup.containsKey(view)) alphaBackup[view] = view.alpha
            view.alpha = 0f
        } else {
            val previous = alphaBackup.remove(view) ?: return
            view.alpha = previous
        }
    }

    /** 按资源 id 登记一个独立视图；隐藏同样只走绘制层，不改宿主可见性。 */
    fun hideById(root: View, idName: String, key: String, collapsed: Boolean) {
        val id =
            runCatching {
                root.rootView.resources.getIdentifier(idName, "id", KnownPackages.SYSTEM_UI)
            }.getOrDefault(0)
        if (id == 0) return
        val view = runCatching { root.rootView.findViewById<View>(id) }.getOrNull()
        if (VerboseLog.enabled && byIdReported.add(idName)) {
            ModuleLog.raw(
                android.util.Log.INFO,
                "HIDE_ICON_BYID_" + idName + "_" + (view != null),
                null,
            )
        }
        if (view == null) return
        owner.registerDrawKey(view, key)
    }

    /**
     * 按资源 id 用真实可见性隐藏（时钟 / 电池）。
     *
     * 宿主对可见性变化会重新布局，隐藏项占用的宽度自然收回；
     * 同时仍登记绘制层，镜像帧（复用 display list）继续按 alpha 隐藏。
     * 仅还原模块侧修改过的视图，宿主自身的 GONE（如系统设置中已关闭电池）不会被强制显示。
     */
    fun hideByIdVisibility(root: View, idName: String, key: String, collapsed: Boolean) {
        val id =
            runCatching {
                root.rootView.resources.getIdentifier(idName, "id", KnownPackages.SYSTEM_UI)
            }.getOrDefault(0)
        if (id == 0) return
        val view = runCatching { root.rootView.findViewById<View>(id) }.getOrNull() ?: return
        owner.registerDrawKey(view, key)
        val hide = collapsed && owner.selectedForHide(key) && !owner.isKeyguardLocked()
        if (hide) {
            if (!visibilityBackup.containsKey(view)) visibilityBackup[view] = view.visibility
            if (view.visibility != View.GONE) view.visibility = View.GONE
        } else {
            val previous = visibilityBackup.remove(view) ?: return
            if (view.visibility != previous) view.visibility = previous
        }
    }

    /**
     * 时钟：宿主没有稳定的资源 id（本机 getIdentifier("clock") 为 0），
     * 改按类名（StatClock / ClockTimeView）查找叶子视图，并以真实可见性隐藏。
     *
     * 绘制层仍会标脏 / 隐藏它（扫描时已登记），此处仅负责触发宿主重排、收回宽度。
     */
    fun hideClockVisibility(root: View, collapsed: Boolean) {
        val window = root.rootView
        val hide = collapsed && owner.selectedForHide(StatusIconOption.Clock.key) &&
            !owner.isKeyguardLocked()
        val queue = ArrayDeque<View>()
        queue.add(window)
        var visited = 0
        while (queue.isNotEmpty() && visited < 900) {
            val view = queue.removeFirst()
            visited++
            val name = view.javaClass.name
            val idName = idNameOf(view)
            val isClock =
                name.contains("StatClock") ||
                    name.contains("ClockTimeView") ||
                    (idName != null && idName.contains("clock") && !idName.contains("footer"))
            if (isClock) {
                if (hide) {
                    if (!visibilityBackup.containsKey(view)) visibilityBackup[view] = view.visibility
                    if (view.visibility != View.GONE) view.visibility = View.GONE
                } else {
                    val previous = visibilityBackup.remove(view) ?: continue
                    if (view.visibility != previous) view.visibility = previous
                }
            }
            if (view is android.view.ViewGroup) {
                for (index in 0 until view.childCount) queue.add(view.getChildAt(index))
            }
        }
    }

    /** 资源 id 名（时钟按类名查，电池按 id 查，两处都要用）。 */
    private fun idNameOf(view: View): String? =
        if (view.id == View.NO_ID) {
            null
        } else {
            runCatching { view.resources.getResourceEntryName(view.id) }.getOrNull()
        }

    /** View 路径（锁屏状态栏）的制式文字：mobile_type_text 直接 GONE。 */
    fun applyTypeText(root: View, collapsed: Boolean) {
        val typeId =
            runCatching {
                root.rootView.resources.getIdentifier(
                    "mobile_type_text",
                    "id",
                    KnownPackages.SYSTEM_UI,
                )
            }.getOrDefault(0)
        if (typeId == 0) return
        val hide =
            collapsed &&
                owner.selectedForHide(StatusIconOption.NetworkType.key) &&
                !owner.isKeyguardLocked()
        val queue = ArrayDeque<View>()
        queue.add(root.rootView)
        var visited = 0
        while (queue.isNotEmpty() && visited < 600) {
            val view = queue.removeFirst()
            visited++
            if (view.id == typeId) {
                if (hide) {
                    hiddenViews[view] = true
                    view.visibility = View.GONE
                } else if (hiddenViews.remove(view) != null) {
                    view.visibility = View.VISIBLE
                }
            }
            if (view is android.view.ViewGroup) {
                for (index in 0 until view.childCount) queue.add(view.getChildAt(index))
            }
        }
    }

    /**
     * Compose 内容兜底：直接改「信号」包装里 ComposeView 的 alpha。
     *
     * drawChild 的 alpha 只对走 ViewGroup.drawChild 的子视图有效，Compose 内容走自己的
     * RenderNode，覆盖不到堆叠布局里的制式文字和上下行箭头。改 ComposeView 这个真实
     * View 的 alpha 对整棵 Compose 内容生效；每 200ms 跟随 reveal 连续变化，
     * 不依赖 Compose 重组是否发生。
     */
    fun applyComposeAlpha() {
        for (view in owner.registeredDrawViews()) {
            val key = owner.drawKeyOf(view) ?: continue
            if (!view.javaClass.name.contains("ComposeIconView")) continue
            if (view !is android.view.ViewGroup) continue
            // 取消勾选时须将 alpha 设回 1，否则会停留在 0（表现为「关闭开关也无法恢复」）。
            val reveal = owner.drawReveal(key)
            for (index in 0 until view.childCount) {
                val child = view.getChildAt(index)
                if (!child.javaClass.name.contains("ComposeView")) continue
                if (child.alpha != reveal) child.alpha = reveal
            }
        }
    }

    private companion object {
        const val NET_SPEED_ID = "network_speed"
        const val SLOT_PROBE_LIMIT = 40

        /**
         * 绑定图标包装类：Compose 变体（信号格）与非 Compose 变体（WiFi 单图标），
         * 含系统基类与 Oplus 子类。均继承 ModernStatusBarView，内部 dotView 才带 slot。
         */
        val BINDABLE_ICON_VIEW_CLASSES =
            listOf(
                "com.android.systemui.statusbar.pipeline.shared.ui.view" +
                    ".SingleBindableStatusBarComposeIconView",
                "com.oplus.systemui.statusbar.pipeline.shared.ui.view" +
                    ".OplusSingleBindableStatusBarComposeIconView",
                // 非 Compose 单图标包装：ColorOS 15/16/17 堆叠管线的 WiFi 走这里，
                // 既非老 StatusBarIconView 也不含 Compose：hookIconView 挂不到它，
                // 扫描的通用 slot 分支也不会回退到内层 dot。
                "com.android.systemui.statusbar.pipeline.shared.ui.view" +
                    ".SingleBindableStatusBarIconView",
                // 个别配置改用独立 WiFi 视图（new_status_bar_wifi_group，同样继承 ModernStatusBarView）。
                "com.android.systemui.statusbar.pipeline.wifi.ui.view" +
                    ".ModernStatusBarWifiView",
                "com.oplus.systemui.statusbar.phone.signal.widget" +
                    ".OplusModernStatusBarWifiView",
            )
    }
}
