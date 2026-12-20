package io.github.hoerire.free.hook.notification

import android.app.KeyguardManager
import android.content.Context
import android.os.Bundle
import io.github.libxposed.api.XposedInterface
import io.github.libxposed.api.XposedModule
import io.github.hoerire.free.config.CallNotificationGuard
import io.github.hoerire.free.config.KnownPackages
import io.github.hoerire.free.config.ZoomScenario
import io.github.hoerire.free.logic.window.ZoomLaunchRules
import io.github.hoerire.free.log.ModuleLog
import io.github.hoerire.free.platform.coloros.core.OplusZoomWindow
import io.github.hoerire.free.runtime.OemReflection
import io.github.hoerire.free.runtime.ProcessConfiguration
import android.content.Intent
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.service.notification.StatusBarNotification
import io.github.hoerire.free.bubble.clone.CloneDeepLinkStore
import io.github.hoerire.free.config.ModulePreferences
import android.app.Notification
import java.util.concurrent.ConcurrentHashMap

/**
 * 通知点击小窗：ColorOS 在 SystemUI 侧用 setNotificationTypeStarterLog(Bundle, NotificationEntry)
 * 组装启动参数，随后把 Bundle 交给 system_server 的 ActivityStarter。
 *
 * 在方法执行前改写这个 Bundle 即可决定窗口形态：
 *  - extra_window_mode = 100（自由窗口）
 *  - 键 android:activity.mZoomLaunchFlags = 5
 *  - 键 androidx.activity.LaunchScenario = 1
 *
 * 同时必须删除 Bundle 中所有 remote + animation/transition 键。这些键使 SystemUI
 * 将本次启动的转场交给横幅层处理；删除后横幅不再参与转场，窗口直接在自由窗层创建，
 * 因此不会被横幅遮挡。这是「点开后不被横幅覆盖」的关键。
 *
 * 主应用与分身应用的通知走同一段处理（移除通知横幅、剥离转场、收起通知中心、场景判定），
 * 只有写入小窗启动参数按通知所属用户区分：这些参数只对主用户成立，分身应用的灵动小窗由
 * system_server 侧的判定按分身用户改走系统小窗入口代发。各步骤的取值见 [ZoomLaunchRules.noticeSteps]。
 */
internal class NotifBundleHook(
    private val module: XposedModule,
    private val configuration: ProcessConfiguration,
    private val context: Context,
) {
    @Volatile
    private var headsUpManager: Any? = null

    fun install(classLoader: ClassLoader) {
        hookHeadsUpManager(classLoader)
        for (name in CANDIDATES) {
            val target = runCatching { classLoader.loadClass(name) }.getOrNull() ?: continue
            val method =
                target.declaredMethods.firstOrNull { candidate ->
                    candidate.name == METHOD_NAME && candidate.parameterCount == 2
                } ?: continue
            method.apply { isAccessible = true }
            val hooked = runCatching {
                module
                    .hook(method)
                    .setExceptionMode(XposedInterface.ExceptionMode.PROTECTIVE)
                    .setId("free.notif.bundle." + target.simpleName)
                    .intercept { hookCall ->
                        runCatching { rewriteBundle(hookCall.thisObject, hookCall.args) }
                        hookCall.proceed()
                    }
            }.isSuccess
            if (hooked) {
                io.github.hoerire.free.log.ModuleLog.info("NOTIF_BUNDLE_HOOKED_" + target.simpleName)
                return
            }
        }
        ModuleLog.warn("NOTIF_BUNDLE_HOOK_UNAVAILABLE")
    }

    private fun rewriteBundle(starter: Any?, args: List<Any?>) {
        val settings = configuration.snapshot
        // 通知点击改小窗属于小窗链路：总开关关闭时保持系统原有启动方式。
        if (!settings.zoomInteractionActive) return
        // 锁屏状态下不接管，通知点击保持系统默认的全屏 + 解锁流程。
        //
        // 与 system_server 侧抢占路径（ActivityStarterZoomInjector 的 when 第一支
        // isDeviceUnlocked == false → 不接管）口径一致：锁屏下开小窗必须先解锁才能看到
        // 内容，实际表现为「小窗浮在全屏之上」。该路径只检查开关与名单、不含锁屏判定时，
        // 锁屏下拉通知中心点击通知会开成小窗。
        if (isKeyguardLocked()) {
            ModuleLog.info("NOTIF_BUNDLE_SKIP_KEYGUARD")
            return
        }
        val bundle = args.getOrNull(0) as? Bundle ?: return
        val entry = args.getOrNull(1)
        // 通话通知保持系统默认启动：不写小窗参数，点开就是全屏通话界面。
        if (CallNotificationGuard.isCallNotification(notificationOf(entry))) {
            ModuleLog.info("NOTIF_BUNDLE_SKIP_CALL")
            return
        }
        val pkg = packageOf(entry)
        if (pkg != null && pkg in SKIP_PACKAGES) return
        // 排除列表（暂停增强）与「禁用浮窗」名单均保持系统原有启动方式。
        // 只检查排除列表时，「禁用浮窗」名单中的应用从通知中心或通知横幅点开仍会被改为小窗。
        if (pkg != null && (settings.isBlacklisted(pkg) || settings.isZoomLaunchExcluded(pkg))) {
            ModuleLog.debug(TAG) { "NOTIF_BUNDLE_SKIPPED_EXCLUDED " + pkg }
            return
        }

        // 通知横幅与通知中心共用此启动组装入口，各自仅受自身开关约束；
        // 仅判断「通知横幅」会导致关闭「通知中心」后仍从此入口以小窗启动。
        val key = keyOf(entry)
        val headsUp = isHeadsUp(key)
        // 将该事实同步给 system_server：它读不到写入 options 的键（日志显示 alwaysZoom 恒为 0），
        // 只能按「两个开关任一开启即接管」判定，因此「关闭横幅、仅保留通知中心」时点击横幅也会被改为小窗。
        // 必须在下方 allowed 判断**之前**发布：开关关闭时本函数会直接返回。
        io.github.hoerire.free.hook.launch.ZoomLaunchSpec.publishScene(
            context.contentResolver,
            if (headsUp) {
                io.github.hoerire.free.hook.launch.ZoomLaunchSpec.SCENE_HEADS_UP
            } else {
                io.github.hoerire.free.hook.launch.ZoomLaunchSpec.SCENE_NOTICE
            },
        )
        val allowed =
            if (headsUp) settings.zoomLaunchHeadsUpEffective else settings.zoomLaunchNoticeEffective
        if (!allowed) {
            ModuleLog.info(if (headsUp) "ZOOM_SCENE_HEADS_UP_OFF" else "ZOOM_SCENE_NOTICE_OFF")
            return
        }
        // 按场景排除：该应用在这个通知场景下保持系统原有启动方式。
        val scenario = if (headsUp) ZoomScenario.HeadsUp else ZoomScenario.Notice
        if (pkg != null && settings.isZoomSceneExcluded(scenario, pkg)) {
            ModuleLog.debug(TAG) { "NOTIF_BUNDLE_SKIPPED_SCENE_" + scenario.storedValue + " " + pkg }
            return
        }

        // 主应用与分身应用的通知执行同一套步骤，只有写入小窗启动参数按通知所属用户区分。
        val notificationUser = userIdOf(entry)
        val steps = ZoomLaunchRules.noticeSteps(headsUp = headsUp, notificationUser = notificationUser)

        // 通知横幅场景在启动前移除横幅：不移除时，灵动小窗打开后横幅仍留在屏幕上。
        val dismissed = steps.removeHeadsUp && dismissHeadsUp(key)

        // remote 转场按全屏目标计算动画尺寸；与小窗启动同时存在时会先铺满整屏再缩回小窗。
        // 此处一律剥离，改由模块侧自行收起通知中心，使窗口直接以最终尺寸出现。
        val dropped = dropRemoteTransition(bundle)

        // 小窗启动参数只对主用户成立，写进分身启动会让窗口建不出来；分身应用即使进入
        // system_server 侧的判定，也会改走系统小窗入口按分身用户代发，不依赖这里的参数。
        if (steps.writeZoomParams) {
            bundle.putInt(KEY_EXTRA_WINDOW_MODE, VALUE_FREEFORM)
            bundle.putInt(KEY_ZOOM_LAUNCH_FLAGS, VALUE_ZOOM_LAUNCH_FLAGS)
            bundle.putInt(KEY_LAUNCH_SCENARIO, 1)
            bundle.putInt(KEY_WINDOWING_MODE, VALUE_FREEFORM)
        } else {
            ModuleLog.info("NOTIF_BUNDLE_SKIP_ZOOM_PARAMS_u" + notificationUser)
        }

        // 剥离转场后系统须等新窗口获得焦点才收起面板，导致应用先启动而面板仍展开。
        // 横幅场景面板本未展开，无需收起。
        val collapsed = if (steps.collapseShade) collapseShadeForActivityStart(starter) else false

        ModuleLog.debug(TAG) { "NOTIF_BUNDLE_ZOOM pkg=" + pkg +
                " headsUp=" + headsUp +
                " dismissed=" + dismissed +
                " dropped=" + dropped +
                " shadeCollapsed=" + collapsed }
    }

    /**
     * 当前是否处于锁屏（含息屏后的锁屏界面）。
     *
     * 直接查询 KeyguardManager：通知点击由用户操作触发，此刻读到的是实时值，
     * 无需像环境状态那样依靠广播维持缓存。查不到时按「未锁屏」处理，宁可放行也不误判。
     */
    private fun isKeyguardLocked(): Boolean =
        runCatching {
            (context.getSystemService(Context.KEYGUARD_SERVICE) as? KeyguardManager)
                ?.isKeyguardLocked == true
        }.getOrDefault(false)

    /**
     * HeadsUpManagerImpl 实例仅在构造时可得；此处挂构造函数保存引用。
     * 持有该实例才能在启动前移除横幅（isHeadsUpEntry → removeNotification）。
     */
    private fun hookHeadsUpManager(classLoader: ClassLoader) {
        val target =
            runCatching { classLoader.loadClass(HEADS_UP_CLASS) }.getOrNull()
                ?: run {
                    ModuleLog.warn("NOTIF_HEADS_UP_CLASS_MISSING")
                    return
                }
        var hooks = 0
        target.declaredConstructors.forEach { constructor ->
            constructor.apply { isAccessible = true }
            runCatching {
                module
                    .hook(constructor)
                    .setExceptionMode(XposedInterface.ExceptionMode.PROTECTIVE)
                    .setId("free.notif.headsup." + constructor.parameterCount)
                    .intercept { hookCall ->
                        val proceeded = hookCall.proceed()
                        headsUpManager = hookCall.thisObject
                        proceeded
                    }
                hooks++
            }
        }
        // 实例通常早于本钩子被 Dagger 创建，构造函数不会再触发；
        // showNotification 每次横幅弹出都会走，用它把实例抓下来。
        var showHooked = false
        runCatching {
            val show =
                target.declaredMethods.firstOrNull {
                    it.name == "showNotification" && it.parameterCount == 2
                } ?: return@runCatching
            show.apply { isAccessible = true }
            module
                .hook(show)
                .setExceptionMode(XposedInterface.ExceptionMode.PROTECTIVE)
                .setId("free.notif.headsup.show")
                .intercept { hookCall ->
                    headsUpManager = hookCall.thisObject
                    hookCall.proceed()
                }
            showHooked = true
        }.onFailure { ModuleLog.warn("NOTIF_HEADS_UP_SHOW_HOOK_FAILED", it) }
        io.github.hoerire.free.log.ModuleLog.info("NOTIF_HEADS_UP_CTOR_HOOKS_" + hooks + "_SHOW_" + showHooked)
    }

    /**
     * 收起通知中心。
     *
     * 使用 ShadeController 中与「启动 Activity 时收起」同名的方法，
     * 与系统自身在启动外部界面时的收起路径一致，保留原生收起动画。
     */
    private fun collapseShadeForActivityStart(starter: Any?): Boolean {
        val controller = OemReflection.readField(starter, "shadeController") ?: return false
        return runCatching {
            controller.javaClass.getMethod("collapseShadeForActivityStart").invoke(controller)
            true
        }.onFailure {
            ModuleLog.warn("NOTIF_SHADE_COLLAPSE_FAILED", it as? RuntimeException)
        }.getOrDefault(false)
    }


    /**
     * 条目是否正以横幅显示。
     *
     * 通知横幅与通知中心共用同一个启动组装入口，判定结果决定按哪个开关处理。
     * 管理器或 key 不可用时按通知中心处理，避免「通知横幅」的开关影响通知中心内的点击。
     */
    private fun isHeadsUp(key: String?): Boolean {
        val manager = headsUpManager
        if (manager == null || key == null) {
            ModuleLog.debug(TAG) { "NOTIF_HEADS_UP_STATE_UNKNOWN" }
            return false
        }
        return runCatching {
            manager.javaClass.methods
                .firstOrNull { it.name == "isHeadsUpEntry" && it.parameterCount == 1 }
                ?.invoke(manager, key) as? Boolean
        }.getOrDefault(false) == true
    }

    /** 移除正在以横幅显示的条目；条目在通知中心内时返回 false。 */
    private fun dismissHeadsUp(key: String?): Boolean {
        val manager = headsUpManager
        if (manager == null || key == null) {
            ModuleLog.debug(TAG) { "NOTIF_HEADS_UP_MANAGER_NULL" }
            return false
        }
        return runCatching {
            val removed =
                manager.javaClass.methods
                    .firstOrNull { it.name == "removeNotification" && it.parameterCount == 3 }
                    ?.invoke(manager, key, true, "free")
            ModuleLog.debug(TAG) { "NOTIF_HEADS_UP_DISMISSED " + key + " -> " + (removed ?: "void") }
            true
        }.onFailure { ModuleLog.warn("NOTIF_HEADS_UP_DISMISS_FAILED", it) }
            .getOrDefault(false)
    }

    private fun keyOf(entry: Any?): String? {
        if (entry == null) return null
        return runCatching {
            entry.javaClass.methods
                .firstOrNull { it.name == "getKey" && it.parameterCount == 0 }
                ?.invoke(entry) as? String
        }.getOrNull()
    }

    /** 返回被删掉的键，便于在日志里确认转场确实被剥掉。 */
    private fun dropRemoteTransition(bundle: Bundle): String {
        val keys = runCatching { bundle.keySet().toTypedArray() }.getOrDefault(emptyArray())
        val removed = StringBuilder()
        for (key in keys) {
            val lower = key.lowercase()
            if (!lower.contains("remote")) continue
            if (!lower.contains("animation") && !lower.contains("transition")) continue
            runCatching { bundle.remove(key) }
            if (removed.isNotEmpty()) removed.append(',')
            removed.append(key)
        }
        return if (removed.isEmpty()) "-" else removed.toString()
    }

    private fun notificationOf(entry: Any?): android.app.Notification? =
        runCatching {
            val sbn = entry?.javaClass?.getMethod("getSbn")?.invoke(entry)
            sbn?.javaClass?.getMethod("getNotification")?.invoke(sbn) as? android.app.Notification
        }.getOrNull()

    /** 通知所属用户：主用户返回 0；取不到时按主用户处理（宁可放行也不误拦）。 */
    private fun userIdOf(entry: Any?): Int {
        if (entry == null) return 0
        return runCatching {
            val sbn = entry.javaClass.getMethod("getSbn").invoke(entry)
            (sbn?.javaClass?.getMethod("getUserId")?.invoke(sbn) as? Int) ?: 0
        }.getOrDefault(0)
    }

    private fun packageOf(entry: Any?): String? {
        if (entry == null) return null
        return runCatching {
            val sbn = entry.javaClass.getMethod("getSbn").invoke(entry)
            sbn?.javaClass?.getMethod("getPackageName")?.invoke(sbn) as? String
        }.getOrNull()
    }

    private companion object {
        const val TAG = ModuleLog.TAG
        const val METHOD_NAME = "setNotificationTypeStarterLog"
        const val HEADS_UP_CLASS =
            "com.android.systemui.statusbar.notification.headsup.HeadsUpManagerImpl"
        const val KEY_EXTRA_WINDOW_MODE = OplusZoomWindow.EXTRA_WINDOW_MODE
        const val KEY_ZOOM_LAUNCH_FLAGS = OplusZoomWindow.EXTRA_ZOOM_LAUNCH_FLAGS

        /** 通知点击走的是带 zoomFlags=5 的自由窗参数，与普通启动的 0 不同。 */
        const val VALUE_ZOOM_LAUNCH_FLAGS = 5
        const val KEY_LAUNCH_SCENARIO = OplusZoomWindow.EXTRA_LAUNCH_SCENARIO
        const val KEY_WINDOWING_MODE = OplusZoomWindow.EXTRA_WINDOWING_MODE
        const val VALUE_FREEFORM = OplusZoomWindow.WINDOW_MODE_ZOOM
        val SKIP_PACKAGES = setOf(KnownPackages.SYSTEM_UI, KnownPackages.ANDROID)
        val CANDIDATES = listOf(
            "com.oplus.systemui.statusbar.phone.OplusStatusBarNotificationActivityStarterExImpl",
            "com.android.systemui.statusbar.phone.OplusStatusBarNotificationActivityStarterExImpl",
            "com.oplus.systemui.statusbar.phone.StatusBarNotificationActivityStarterExImpl",
        )
    }
}

/**
 * 分身通知深链的**捕获端**（system_server）。
 *
 * 要解决的问题：分身通知的 `contentIntent` 由分身实例签发，SystemUI 拿到的只是一个
 * 不透明的 `PendingIntent`；直接 `send()` 会按 `PendingIntentRecord.key.userId` 落到主用户，
 * 无法取得会话参数。唯一可靠路径是读出记录中的原始 Intent，
 * 在目标用户上下文重建 PendingIntent 后再发送；这需要把 Intent 送到 SystemUI。
 *
 * 捕获点选在**通知入库**（`NotificationRecord` 构造），而非发送时：
 * 发送时捕获必须先发出原始 `contentIntent`（落到主应用），再通过「压掉那次启动」
 * 纠正，代价是一次错误启动。入库时捕获完全不改变启动行为，点击气泡时直接发送正确的那一个。
 *
 * 死锁约束（曾出现一次死锁）：本钩子处于 NotificationManagerService
 * 的持锁路径上，函数内**仅读取对象字段**，不调用任何跨进程方法；`Parcel.marshall` 与
 * `Settings.Global` 写入全部延迟到主线程下一轮执行，此时锁已释放。
 */
internal class NotificationCloneCaptureHook(
    private val module: XposedModule,
    private val configuration: ProcessConfiguration,
) {
    private val handler = Handler(Looper.getMainLooper())
    private var installedHooks = 0

    fun install(classLoader: ClassLoader) {
        val record =
            runCatching { Class.forName(RECORD_CLASS, false, classLoader) }.getOrNull()
                ?: run {
                    ModuleLog.warn("CLONE_DEEPLINK_CLASS_MISSING", null)
                    return
                }
        // 构造函数签名随版本变更（渠道参数增删数次），仅按「是否含 SBN 参数」筛选，
        // 不硬编码参数表；取得 SBN 即取得通知 key 与 contentIntent。
        val targets =
            record.declaredConstructors.filter { constructor ->
                constructor.parameterTypes.any { StatusBarNotification::class.java.isAssignableFrom(it) }
            }
        if (targets.isEmpty()) {
            ModuleLog.warn("CLONE_DEEPLINK_CTOR_MISSING", null)
            return
        }
        targets.forEachIndexed { index, constructor ->
            constructor.apply { isAccessible = true }
            module
                .hook(constructor)
                .setExceptionMode(XposedInterface.ExceptionMode.PROTECTIVE)
                .setId("free.clone.deeplink." + index)
                .intercept { hookCall ->
                    runCatching { capture(hookCall.args) }
                    hookCall.proceed()
                }
            installedHooks++
        }
        ModuleLog.info("CLONE_DEEPLINK_HOOKS_INSTALLED")
    }

    /** 持锁钩子内：只读字段、只取引用，不做任何序列化或设置写入。 */
    private fun capture(args: List<Any?>?) {
        val sbn = args?.firstOrNull { it is StatusBarNotification } as? StatusBarNotification
            ?: return
        // 通话通知不参与深链捕获：通话页的启动走系统自己的接听链路。
        if (CallNotificationGuard.isCallNotification(sbn.notification)) return
        // 主用户的通知不需要这条通道：直接发送 contentIntent 本来就在正确的用户里。
        val userId = sbn.userId
        if (userId <= 0) return
        val packageName = sbn.packageName ?: return
        if (!configuration.snapshot.acceptsBubble(packageName, userId)) {
            // 仅「气泡应用范围」内的分身需要该通道：其余分身通知按原样放行，
            // 不写设置也不占用设置项。诊断模式下保留一行日志，便于确认是闸门拦截还是钩子未安装。
            ModuleLog.debug(TAG) { "CLONE_DEEPLINK_SKIP_GATE_" + packageName + "_u" + userId }
            return
        }
        val notification = sbn.notification ?: return
        val contentIntent = notification.contentIntent ?: run {
            ModuleLog.debug(TAG) { "CLONE_DEEPLINK_SKIP_NO_CONTENT_" + packageName + "_u" + userId }
            return
        }
        // 系统进程里这个 PendingIntent 的 mTarget 就是本进程的 PendingIntentRecord（本地 binder
        // 反序列化回来还是同一个对象），因此可以纯反射读字段；若是跨进程代理则字段读不到，则放弃。
        val record = OemReflection.readField(contentIntent, "mTarget")
        if (record == null) {
            ModuleLog.info("CLONE_DEEPLINK_NO_RECORD")
            return
        }
        val key = OemReflection.readField(record, "key")
        if (key == null) {
            ModuleLog.info("CLONE_DEEPLINK_NO_KEY")
            return
        }
        val requestIntent = OemReflection.readField(key, "requestIntent") as? Intent
        if (requestIntent == null) {
            ModuleLog.info("CLONE_DEEPLINK_NO_INTENT")
            return
        }
        val ownerUserId = OemReflection.readField(key, "userId") as? Int ?: userId
        if (ownerUserId <= 0) return
        val notificationKey = sbn.key ?: return
        // 拷贝一份再交出去：原对象仍归 NotificationManagerService 所有。
        val snapshot = Intent(requestIntent)
        handler.post { publish(notificationKey, packageName, ownerUserId, snapshot) }
    }

    /** 主线程下一轮：此时 NMS 的锁已释放，可以序列化并写设置。 */
    private fun publish(
        notificationKey: String,
        packageName: String,
        userId: Int,
        intent: Intent,
    ) {
        val resolver = systemContext()?.contentResolver ?: return
        val now = System.currentTimeMillis()
        val line = CloneDeepLinkStore.encodeLine(notificationKey, intent, userId, now) ?: run {
            ModuleLog.debug(TAG) { "CLONE_DEEPLINK_PACK_SKIPPED_" + packageName + "_u" + userId }
            return
        }
        val raw = runCatching {
            Settings.Global.getString(resolver, ModulePreferences.KEY_CLONE_DEEP_LINK)
        }.getOrNull()
        if (CloneDeepLinkStore.containsIdentical(raw, line, now)) return
        runCatching {
            val merged = CloneDeepLinkStore.merge(raw, line, now)
            Settings.Global.putString(
                resolver,
                ModulePreferences.KEY_CLONE_DEEP_LINK,
                merged,
            )
            ModuleLog.info("CLONE_DEEPLINK_CAPTURED_" + packageName + "_u" + userId)
            ModuleLog.debug(TAG) {
                "CLONE_DEEPLINK_CAPTURED_DETAIL_" + packageName +
                    "_u" + userId +
                    "_c" + (intent.component?.className ?: "-") +
                    "_ac" + intent.action.orEmpty() +
                    "_l" + line.length +
                    "_n" + (merged.count { it == '\n' } + 1)
            }
        }.onFailure { ModuleLog.warn("CLONE_DEEPLINK_WRITE_FAILED", it) }
    }

    /** system_server 里没有现成 Context，ActivityThread 的系统上下文是唯一稳定来源。 */
    private fun systemContext(): Context? = OemReflection.systemContext()

    private companion object {
        const val TAG = ModuleLog.TAG
        const val RECORD_CLASS = "com.android.server.notification.NotificationRecord"
    }
}

/**
 * 「全屏通知」拦截（系统相关 → 气泡通知 → 来电通知）。
 *
 * 在 SystemUI 里拦住**全屏来电通知**的拉起，通知本身不动：
 * - 解锁时：所有应用的全屏来电通知都不再弹出全屏界面，一律改用气泡呈现；
 *   点气泡走通知自己的 contentIntent 进入应用。**不受「应用范围」约束**。
 * - 只处理通话类通知（category=call 或 voip 通道），其它全屏通知不碰；
 *   **只接管第三方应用**：系统来电（telecom/dialer/incallui）与系统应用一律放行，
 *   保持系统原样的全屏来电界面。
 * - 锁屏时：**一律放行**，保持系统原样（用户要能直接在锁屏上处理来电）。
 *
 * 不改 AppOp 的原因：`USE_FULL_SCREEN_INTENT` 为常驻状态，无法做到「仅在解锁时限制」；
 * 且应用发现权限被关闭后会自行拉起系统权限页（日志显示微信每次来电均跳转该页面）。
 *
 * 两个入口都挂：
 * 1. AOSP 管线 `LaunchFullScreenIntentProvider#launchFullScreenIntent(NotificationEntry)`；
 * 2. ColorOS 自己的全屏横幅 `FullScreenBannerHelper#showBanner(NotificationEntry)`。
 * 哪个先命中由日志 `FULLSCREEN_BLOCKED_<来源>_<包>` 给出，便于换版本时确认。
 *
 * 只读配置与锁屏状态，不做跨进程调用；任何异常都 PROTECTIVE 兜底，不影响通知本身。
 */
internal class FullScreenNotificationHook(
    private val module: XposedModule,
    private val configuration: ProcessConfiguration,
    private val context: Context,
) {
    private val logged = ConcurrentHashMap.newKeySet<String>()

    private val keyguard: KeyguardManager? =
        runCatching {
            context.getSystemService(Context.KEYGUARD_SERVICE) as? KeyguardManager
        }.getOrNull()

    fun install(classLoader: ClassLoader) {
        var hooked = 0
        hooked += hookLaunchProvider(classLoader)
        hooked += hookColorOsBanner(classLoader)
        if (hooked > 0) {
            ModuleLog.install("FULLSCREEN_HOOK_INSTALLED_" + hooked)
        } else {
            ModuleLog.warn("FULLSCREEN_HOOK_NO_TARGET")
        }
    }

    private fun hookLaunchProvider(classLoader: ClassLoader): Int {
        val type =
            runCatching {
                classLoader.loadClass("com.android.systemui.statusbar.notification.collection.provider.LaunchFullScreenIntentProvider")
            }.getOrNull() ?: return 0
        val entryClass =
            runCatching {
                classLoader.loadClass("com.android.systemui.statusbar.notification.collection.NotificationEntry")
            }.getOrNull() ?: return 0
        val method =
            runCatching { type.getDeclaredMethod("launchFullScreenIntent", entryClass) }
                .getOrNull() ?: return 0
        method.apply { isAccessible = true }
        return runCatching {
            module
                .hook(method)
                .setExceptionMode(XposedInterface.ExceptionMode.PROTECTIVE)
                .setId("free.fullscreen.launch_provider")
                .intercept { hookCall ->
                    val entry = hookCall.args?.firstOrNull()
                    if (shouldBlock(entry)) {
                        note("launch", entry)
                        null
                    } else {
                        hookCall.proceed()
                    }
                }
            1
        }.getOrElse {
            ModuleLog.warn("FULLSCREEN_HOOK_LAUNCH_FAILED", it)
            0
        }
    }

    private fun hookColorOsBanner(classLoader: ClassLoader): Int {
        val type =
            runCatching {
                classLoader.loadClass("com.oplus.systemui.notification.interruption.fullscreenbanner.FullScreenBannerHelper")
            }.getOrNull() ?: return 0
        val entryClass =
            runCatching {
                classLoader.loadClass("com.android.systemui.statusbar.notification.collection.NotificationEntry")
            }.getOrNull() ?: return 0
        val method =
            runCatching { type.getDeclaredMethod("showBanner", entryClass) }.getOrNull()
                ?: return 0
        method.apply { isAccessible = true }
        return runCatching {
            module
                .hook(method)
                .setExceptionMode(XposedInterface.ExceptionMode.PROTECTIVE)
                .setId("free.fullscreen.oplus_banner")
                .intercept { hookCall ->
                    val entry = hookCall.args?.firstOrNull()
                    if (shouldBlock(entry)) {
                        note("banner", entry)
                        null
                    } else {
                        hookCall.proceed()
                    }
                }
            1
        }.getOrElse {
            ModuleLog.warn("FULLSCREEN_HOOK_BANNER_FAILED", it)
            0
        }
    }

    /**
     * 是否拦截本次全屏拉起。
     *
     * 锁屏 → 放行；系统通话/闹钟/设置 → 放行；其余第三方应用 → 拦。
     */
    private fun shouldBlock(entry: Any?): Boolean {
        if (entry == null) return false
        val snapshot = configuration.snapshot
        // 独立选项：只看模块总开关与「来电通知」，气泡/滚动开关都不影响。
        if (!snapshot.takeoverFullscreenActive) return false
        // 锁屏时保持系统原样：来电须能直接在全屏界面接听。
        if (runCatching { keyguard?.isKeyguardLocked == true }.getOrDefault(false)) return false
        // 只接管第三方应用：系统来电与系统应用保持原样。
        val pkg = packageOf(entry) ?: return false
        if (!CallNotificationGuard.shouldTakeOver(context, pkg)) return false
        // 只拦通话类通知：其它全屏通知（提醒、验证等）保持系统原样。
        val notification = notificationOf(entry) ?: return false
        if (!CallNotificationGuard.isCallNotification(notification)) return false
        return true
    }

    private fun notificationOf(entry: Any?): Notification? {
        val target = entry ?: return null
        val sbn =
            runCatching { target.javaClass.getMethod("getSbn").invoke(target) }.getOrNull()
                ?: runCatching { target.javaClass.getMethod("getSBN").invoke(target) }.getOrNull()
                ?: return null
        return runCatching {
            sbn.javaClass.getMethod("getNotification").invoke(sbn) as? Notification
        }.getOrNull()
    }

    private fun packageOf(entry: Any?): String? {
        val target = entry ?: return null
        val sbn =
            runCatching { target.javaClass.getMethod("getSbn").invoke(target) }.getOrNull()
                ?: runCatching { target.javaClass.getMethod("getSBN").invoke(target) }.getOrNull()
                ?: return null
        return runCatching {
            sbn.javaClass.getMethod("getPackageName").invoke(sbn) as? String
        }.getOrNull()
    }

    private fun note(source: String, entry: Any?) {
        val pkg = packageOf(entry) ?: "?"
        if (logged.add(source + "/" + pkg)) {
            ModuleLog.info("FULLSCREEN_BLOCKED_" + source + "_" + pkg)
        }
    }

}
