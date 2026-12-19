package io.github.hoerire.free.bubble

import android.os.Handler
import android.view.View
import io.github.hoerire.free.runtime.OemReflection
import io.github.libxposed.api.XposedInterface
import io.github.libxposed.api.XposedModule

/**
 * 滚动通知的挂钩：报出状态栏容器的候选视图，并在通知被点开时通知编排方停止对应的滚动。
 *
 * 四组挂钩各自独立安装，由 StatusTickerController 逐组捕获异常，一组失败不影响其余各组。
 * 候选视图一律经主线程 Handler 投递一次再处理：Fragment 回调（onCreateView、onViewCreated）拿到的视图
 * 在回调返回之后才接入视图树，在挂钩回调内同步解析容器取不到完整的层级。
 *
 * 类查找经 OemReflection.loadOrNull，与按名称加载的语义相同。方法查找只看目标类自身声明的方法，
 * 不用 OemReflection.findMethod：后者沿继承链查找，目标类没有覆写时会挂到父类的方法上，挂钩对象随之改变。
 * 系统界面进程的状态栏类名不取 runtime/OemClasses.kt：该处收录的是 system_server 侧的厂商类。
 */
internal class StatusTickerHooks(
    private val module: XposedModule,
    private val handler: Handler,
    private val logger: (code: String, throwable: Throwable?) -> Unit,
    private val onCandidateView: (view: View) -> Unit,
    private val onNotificationOpened: (key: String) -> Unit,
) {
    /**
     * 状态栏 Fragment 的两个回调：onViewCreated 为主；ColorOS 的部分版本只走 onCreateView，
     * 没有 onViewCreated 回调，因此同时挂钩 onCreateView 的返回值。
     */
    fun installFragmentHooks(classLoader: ClassLoader) {
        var hooked = false
        for (name in FRAGMENT_CLASSES) {
            val cls = OemReflection.loadOrNull(classLoader, name) ?: continue
            for (method in cls.declaredMethods) {
                val types = method.parameterTypes
                if (method.name != "onViewCreated" || types.isEmpty() ||
                    !View::class.java.isAssignableFrom(types[0])
                ) {
                    continue
                }
                method.apply { isAccessible = true }
                module
                    .hook(method)
                    .setExceptionMode(XposedInterface.ExceptionMode.PROTECTIVE)
                    .setId("free.bubble.statusbar.fragment." + name)
                    .intercept { hookCall ->
                        val proceeded = hookCall.proceed()
                        (hookCall.args?.firstOrNull() as? View)?.let { view ->
                            handler.post { onCandidateView(view) }
                        }
                        proceeded
                    }
                hooked = true
                break
            }
            if (hooked) break
        }
        for (name in FRAGMENT_CLASSES) {
            val cls = OemReflection.loadOrNull(classLoader, name) ?: continue
            val method =
                cls.declaredMethods.firstOrNull {
                    it.name == "onCreateView" && View::class.java.isAssignableFrom(it.returnType)
                } ?: continue
            method.apply { isAccessible = true }
            module
                .hook(method)
                .setExceptionMode(XposedInterface.ExceptionMode.PROTECTIVE)
                .setId("free.bubble.statusbar.createview." + name)
                .intercept { hookCall ->
                    val proceeded = hookCall.proceed()
                    (proceeded as? View)?.let { view -> handler.post { onCandidateView(view) } }
                    proceeded
                }
            break
        }
    }

    /** 状态栏视图填充完成：把视图自身作为候选视图报出。 */
    fun installViewHooks(classLoader: ClassLoader) {
        for (name in STATUS_BAR_VIEW_CLASSES) {
            val cls = OemReflection.loadOrNull(classLoader, name) ?: continue
            val method = runCatching { cls.getDeclaredMethod("onFinishInflate") }.getOrNull()
                ?: continue
            method.apply { isAccessible = true }
            module
                .hook(method)
                .setExceptionMode(XposedInterface.ExceptionMode.PROTECTIVE)
                .setId("free.bubble.statusbar.inflate." + name)
                .intercept { hookCall ->
                    val proceeded = hookCall.proceed()
                    (hookCall.thisObject as? View)?.let { view ->
                        handler.post { onCandidateView(view) }
                    }
                    proceeded
                }
        }
    }

    /** 状态栏窗口视图挂到窗口：把视图自身作为候选视图报出。 */
    fun installWindowHooks(classLoader: ClassLoader) {
        for (name in WINDOW_CLASSES) {
            val cls = OemReflection.loadOrNull(classLoader, name) ?: continue
            val method =
                cls.declaredMethods.firstOrNull {
                    it.name == "onAttachedToWindow" && it.parameterCount == 0
                } ?: continue
            method.apply { isAccessible = true }
            module
                .hook(method)
                .setExceptionMode(XposedInterface.ExceptionMode.PROTECTIVE)
                .setId("free.bubble.statusbar.window." + name)
                .intercept { hookCall ->
                    val proceeded = hookCall.proceed()
                    (hookCall.thisObject as? View)?.let { view ->
                        handler.post { onCandidateView(view) }
                    }
                    proceeded
                }
        }
    }

    /**
     * 点开通知时停止这条通知的滚动。
     *
     * 气泡通知关闭、只开启滚动通知时，点开通知横幅走的是系统界面的 NotificationClicker；
     * 通知如果不自动清除，点开后不会被移除，只依赖移除事件停不下滚动。
     *
     * 系统自带的 NotificationClicker 与厂商的 OplusNotificationClicker 各有一个，命中哪个取决于系统版本；
     * 两个都挂钩。同一个点击因此触发两次停止请求，第二次找不到对应的滚动通知，没有副作用。
     */
    fun installClickHook(classLoader: ClassLoader) {
        val classes =
            listOf(
                "com.android.systemui.statusbar.notification.NotificationClicker",
                "com.oplus.systemui.statusbar.notification.OplusNotificationClicker",
            )
        var installed = 0
        for (name in classes) {
            val type = OemReflection.loadOrNull(classLoader, name) ?: continue
            val method =
                runCatching {
                    type.getDeclaredMethod("onClick", View::class.java).apply { isAccessible = true }
                }.getOrNull() ?: continue
            module
                .hook(method)
                .setExceptionMode(XposedInterface.ExceptionMode.PROTECTIVE)
                .setId("free.status_ticker.click." + installed)
                .intercept { hookCall ->
                    runCatching {
                        val key = notificationKeyOf(hookCall.getArg(0))
                        if (key != null) onNotificationOpened(key)
                    }
                    hookCall.proceed()
                }
            installed++
        }
        if (installed == 0) logger("STATUS_TICKER_CLICK_HOOK_MISSING", null)
    }

    /** 点击目标对应的通知 key：先取通知条目的 getKey，取不到再读条目内 StatusBarNotification 的 key。 */
    private fun notificationKeyOf(row: Any?): String? {
        val entry = OemReflection.readField(row, "mEntry") ?: return null
        val direct = OemReflection.callNoArg(entry, "getKey") as? String
        if (direct != null) return direct
        val sbn = OemReflection.readField(entry, "mSbn") ?: return null
        return OemReflection.readField(sbn, "key") as? String
    }

    private companion object {
        val FRAGMENT_CLASSES =
            listOf(
                "com.android.systemui.statusbar.phone.fragment.CollapsedStatusBarFragment",
                "com.oplus.systemui.statusbar.phone.fragment.CollapsedStatusBarFragment",
                "com.oplus.systemui.statusbar.phone.fragment.CollapsedStatusBarFragmentEx",
                "com.oplus.systemui.statusbar.phone.fragment.CollapsedStatusBarFragmentExImpl",
            )

        val STATUS_BAR_VIEW_CLASSES =
            listOf(
                "com.android.systemui.statusbar.phone.PhoneStatusBarView",
                "com.oplus.systemui.statusbar.phone.PhoneStatusBarView",
                "com.oplus.systemui.statusbar.phone.OplusPhoneStatusBarView",
                "com.oplus.systemui.statusbar.phone.OplusPhoneStatusBarViewExImpl",
            )

        val WINDOW_CLASSES =
            listOf(
                "com.android.systemui.statusbar.window.StatusBarWindowView",
                "com.oplus.systemui.statusbar.window.StatusBarWindowView",
                "com.oplus.systemui.statusbar.phone.OplusStatusBarWindowView",
            )
    }
}
