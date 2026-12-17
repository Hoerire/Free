package io.github.hoerire.free.hook

import android.os.Handler
import android.os.Looper
import android.view.View
import io.github.hoerire.free.log.ModuleLog
import io.github.libxposed.api.XposedInterface
import io.github.libxposed.api.XposedModule
import java.util.Collections
import java.util.WeakHashMap

/**
 * 隐藏状态：锁屏页面下隐藏整条状态栏。
 *
 * 锁屏顶部那条是 `KeyguardStatusBarView`（id=keyguard_header），它**只存在于锁屏**；
 * 普通应用界面上的状态栏是另一个 `PhoneStatusBarView`，这里完全不碰。
 * 所以不需要判断「现在是不是锁屏」——隐藏这个类本身即可。
 *
 * 静态设 INVISIBLE 会被系统覆盖：钥匙屏每次状态更新都会给它 `setVisibility(0)`。
 * 因此这里拦截 `View.setVisibility`：命中这个类时，开启期间一律按 INVISIBLE 放行。
 * 关闭时把实例恢复成 VISIBLE，之后的调用就不再改写。
 */
internal class KeyguardStatusBarHider(
    private val module: XposedModule,
    private val configuration: ProcessConfiguration,
) {
    @Volatile
    private var enabled = false

    private val mainHandler = Handler(Looper.getMainLooper())
    private val views = Collections.newSetFromMap(WeakHashMap<View, Boolean>())
    private val reported = Collections.synchronizedSet(HashSet<String>())

    fun install(classLoader: ClassLoader) {
        val type = OemReflection.loadOrNull(classLoader, KEYGUARD_STATUS_BAR)
        if (type == null) {
            ModuleLog.debug(ModuleLog.TAG) { "KEYGUARD_STATUS_BAR_ABSENT" }
            return
        }
        for (constructor in type.declaredConstructors) {
            runCatching {
                constructor.apply { isAccessible = true }
                module
                    .hook(constructor)
                    .setExceptionMode(XposedInterface.ExceptionMode.PROTECTIVE)
                    .setId("free.systemui.hide_kgsb.init")
                    .intercept { hookCall ->
                        val proceeded = hookCall.proceed()
                        (hookCall.thisObject as? View)?.let(::remember)
                        proceeded
                    }
            }.onFailure { ModuleLog.warn("KGSB_INIT_HOOK_FAILED", it) }
        }
        runCatching {
            val viewClass = OemReflection.loadOrNull(classLoader, "android.view.View")
                ?: throw ClassNotFoundException("android.view.View")
            val method =
                OemReflection.findMethod(
                    viewClass,
                    "setVisibility",
                    Int::class.javaPrimitiveType!!,
                ) ?: throw NoSuchMethodException("setVisibility")
            method.apply { isAccessible = true }
            module
                .hook(method)
                .setExceptionMode(XposedInterface.ExceptionMode.PROTECTIVE)
                .setId("free.systemui.hide_kgsb.visibility")
                .intercept { hookCall ->
                    val host = hookCall.thisObject as? View
                    if (enabled && isKeyguardBar(host)) {
                        return@intercept hookCall.proceed(arrayOf<Any?>(View.INVISIBLE))
                    }
                    hookCall.proceed()
                }
        }.onFailure { ModuleLog.warn("KGSB_VISIBILITY_HOOK_FAILED", it) }
        configuration.observe { setEnabled(it.hideKeyguardStatusBarEffective) }
        ModuleLog.info("KEYGUARD_STATUS_BAR_HIDER_INSTALLED")
    }

    private fun isKeyguardBar(view: View?): Boolean {
        if (view == null) return false
        if (views.contains(view)) return true
        val name = view.javaClass.name
        return name == KEYGUARD_STATUS_BAR || name.endsWith("KeyguardStatusBarView")
    }

    private fun remember(view: View) {
        views.add(view)
        if (reported.add(view.javaClass.name)) {
            ModuleLog.debug(ModuleLog.TAG) { "KGSB_VIEW_SEEN " + view.javaClass.name }
        }
        if (enabled) hide(view)
    }

    private fun hide(view: View) {
        if (view.visibility != View.INVISIBLE) view.visibility = View.INVISIBLE
    }

    private fun restore(view: View) {
        if (view.visibility == View.INVISIBLE) view.visibility = View.VISIBLE
    }

    private fun setEnabled(next: Boolean) {
        if (next == enabled) return
        enabled = next
        val action =
            Runnable {
                for (view in ArrayList(views)) {
                    if (enabled) hide(view) else restore(view)
                }
            }
        if (Looper.myLooper() === Looper.getMainLooper()) action.run() else mainHandler.post(action)
    }

    private companion object {
        const val KEYGUARD_STATUS_BAR =
            "com.android.systemui.statusbar.phone.KeyguardStatusBarView"
    }
}
