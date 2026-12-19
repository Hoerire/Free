package io.github.hoerire.free.hook

import android.os.Handler
import android.os.Looper
import android.view.View
import io.github.hoerire.free.log.ModuleLog
import io.github.libxposed.api.XposedInterface
import io.github.libxposed.api.XposedModule
import java.util.Collections
import java.util.WeakHashMap
import io.github.hoerire.free.runtime.ProcessConfiguration
import io.github.hoerire.free.runtime.OemReflection
import android.graphics.drawable.Drawable

/**
 * 锁屏页隐藏整条状态栏。
 *
 * 锁屏顶部状态栏为 `KeyguardStatusBarView`（id=keyguard_header），**仅存在于锁屏**；
 * 普通应用界面的状态栏是另一个 `PhoneStatusBarView`，此处不作处理。
 * 因此无需判断「当前是否锁屏」，隐藏该类本身即可。
 *
 * 静态设置 INVISIBLE 会被系统覆盖：锁屏每次状态更新都会调用 `setVisibility(0)`。
 * 因此此处拦截 `View.setVisibility`：命中该类时，开启期间一律按 INVISIBLE 放行。
 * 关闭时将实例恢复为 VISIBLE，其后的调用不再改写。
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

/**
 * 锁定标识：隐藏锁屏页顶部的小锁（上锁 / 解锁两种状态）。
 *
 * 该小锁即 `OplusLockIconView`（id=lock_icon_view，挂于 NotificationShadeWindowView
 * 顶部居中），图案由子视图 `EffectiveAnimationView` 按 animated-selector 切换：
 * 0=已上锁、1=指纹、2=未上锁、**-1=不显示**（选择器里对应透明）。
 *
 * 不能依赖设置 INVISIBLE：`OplusLegacyLockIconViewController.updateVisibility$2()` 的顺序为
 * `updateIcon(0/2) → setContentDescription → setVisibility(0)`；后置处理会被其自身
 * 的 setVisibility(0) 覆盖，图标在每次状态切换后重新出现。
 *
 * 此处做法为**改写参数**：将 `updateIcon(type, aod)` 的 type 统一改为 -1，使系统
 * 进入「无图标」的透明分支。不改布局，不与可见性/alpha 竞争状态，语义安全。
 * 关闭功能时以记录的原始 type 再调用一次 updateIcon 恢复。
 */
internal class LockIconHider(
    private val module: XposedModule,
    private val configuration: ProcessConfiguration,
) {
    @Volatile
    private var enabled = false

    /** 模块自身调用 updateIcon 写回期间为 true，钩子不记录类型、不覆盖原始状态。 */
    @Volatile
    private var internalWrite = false

    private val mainHandler = Handler(Looper.getMainLooper())
    private val views = Collections.newSetFromMap(WeakHashMap<View, Boolean>())
    private val lastType = WeakHashMap<View, Int>()
    private val lastAod = WeakHashMap<View, Boolean>()
    private val reported = Collections.synchronizedSet(HashSet<String>())

    fun install(classLoader: ClassLoader) {
        val type = OemReflection.loadOrNull(classLoader, LOCK_ICON_VIEW)
        if (type == null) {
            ModuleLog.debug(ModuleLog.TAG) { "LOCK_ICON_VIEW_ABSENT" }
            return
        }
        // 主方案：改写 updateIcon 的 type 参数。
        runCatching {
            val method =
                OemReflection.findMethod(
                    type,
                    "updateIcon",
                    Int::class.javaPrimitiveType!!,
                    Boolean::class.javaPrimitiveType!!,
                ) ?: throw NoSuchMethodException("updateIcon")
            method.apply { isAccessible = true }
            module
                .hook(method)
                .setExceptionMode(XposedInterface.ExceptionMode.PROTECTIVE)
                .setId("free.systemui.lock_icon.update")
                .intercept { hookCall ->
                    val host = hookCall.thisObject as? View
                    val requested = hookCall.args.getOrNull(0) as? Int
                    val aod = hookCall.args.getOrNull(1) as? Boolean ?: false
                    if (host != null && requested != null) {
                        if (!internalWrite) {
                            // 记住系统真正想要的类型，关闭开关时用来恢复。
                            lastType[host] = requested
                            lastAod[host] = aod
                            remember(host)
                        }
                        if (enabled) {
                            return@intercept hookCall.proceed(arrayOf<Any?>(-1, aod))
                        }
                    }
                    hookCall.proceed()
                }
        }.onFailure { ModuleLog.warn("LOCK_ICON_UPDATE_HOOK_FAILED", it) }
        // 兜底：某些皮肤/版本会绕过 updateIcon 直接换图，这时把图案的 alpha 压到 0。
        runCatching {
            val method =
                OemReflection.findMethod(type, "setImageDrawable", Drawable::class.java)
                    ?: throw NoSuchMethodException("setImageDrawable")
            method.apply { isAccessible = true }
            module
                .hook(method)
                .setExceptionMode(XposedInterface.ExceptionMode.PROTECTIVE)
                .setId("free.systemui.lock_icon.drawable")
                .intercept { hookCall ->
                    val proceeded = hookCall.proceed()
                    val host = hookCall.thisObject as? View
                    if (host != null) {
                        remember(host)
                        if (enabled) hideIcon(host)
                    }
                    proceeded
                }
        }.onFailure { ModuleLog.warn("LOCK_ICON_DRAWABLE_HOOK_FAILED", it) }
        configuration.observe { setEnabled(it.hideLockIconEffective) }
        ModuleLog.info("LOCK_ICON_HIDER_INSTALLED")
    }

    private fun remember(view: View) {
        views.add(view)
        if (reported.add(view.javaClass.name)) {
            ModuleLog.debug(ModuleLog.TAG) { "LOCK_ICON_VIEW_SEEN " + view.javaClass.name }
        }
    }

    /** 兜底路径：把锁图案本身透明掉；只改 alpha，不触发布局。 */
    private fun hideIcon(view: View, hidden: Boolean = true) {
        val action = Runnable {
            runCatching {
                (OemReflection.callNoArg(view, "getLockIcon") as? View)?.alpha =
                    if (hidden) 0f else 1f
            }
        }
        if (Looper.myLooper() === Looper.getMainLooper()) action.run() else mainHandler.post(action)
    }

    private fun setEnabled(next: Boolean) {
        if (next == enabled) return
        enabled = next
        // 立即按记住的类型重新调用一次：开启时走 -1，关闭时恢复系统原本的类型。
        val action =
            Runnable {
                for (view in ArrayList(views)) {
                    // alpha 恢复必须覆盖全量视图：只走 setImageDrawable 兜底的视图没有
                    // lastType 记录，按类型判空跳过会让关闭后 alpha=0 永久残留。
                    hideIcon(view, hidden = enabled)
                    val requested = lastType[view] ?: continue
                    val aod = lastAod[view] ?: false
                    runCatching {
                        internalWrite = true
                        try {
                            OemReflection.call(
                                view,
                                "updateIcon",
                                if (enabled) -1 else requested,
                                aod,
                            )
                        } finally {
                            internalWrite = false
                        }
                    }
                }
            }
        if (Looper.myLooper() === Looper.getMainLooper()) action.run() else mainHandler.post(action)
    }

    private companion object {
        const val LOCK_ICON_VIEW = "com.android.keyguard.OplusLockIconView"
    }
}
