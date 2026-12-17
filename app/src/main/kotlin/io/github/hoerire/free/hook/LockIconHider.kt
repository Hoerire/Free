package io.github.hoerire.free.hook

import android.graphics.drawable.Drawable
import android.os.Handler
import android.os.Looper
import android.view.View
import io.github.hoerire.free.log.ModuleLog
import io.github.libxposed.api.XposedInterface
import io.github.libxposed.api.XposedModule
import java.util.Collections
import java.util.WeakHashMap

/**
 * 锁定标识：隐藏锁屏页面顶部那个小锁（上锁 / 解锁两种状态）。
 *
 * 那个小锁就是 `OplusLockIconView`（id=lock_icon_view，挂在 NotificationShadeWindowView
 * 顶部居中），图案由子视图 `EffectiveAnimationView` 按 animated-selector 切换：
 * 0=已上锁、1=指纹、2=未上锁、**-1=不显示**（选择器里对应透明）。
 *
 * 不能靠设 INVISIBLE：`OplusLegacyLockIconViewController.updateVisibility$2()` 的顺序是
 * `updateIcon(0/2) → setContentDescription → setVisibility(0)`，我们的后置处理会被它自己
 * 的 setVisibility(0) 覆盖，所以每次状态切换都"复活"。
 *
 * 这里的做法是**改参数**：把 `updateIcon(type, aod)` 的 type 一律换成 -1，让系统自己
 * 走到「无图标」那条透明分支。不改布局、不和可见性/alpha 抢状态，语义也安全。
 * 关闭功能时用记住的原始 type 再调一次 updateIcon 恢复。
 */
internal class LockIconHider(
    private val module: XposedModule,
    private val configuration: ProcessConfiguration,
) {
    @Volatile
    private var enabled = false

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
                        // 记住系统真正想要的类型，关闭开关时用来恢复。
                        lastType[host] = requested
                        lastAod[host] = aod
                        remember(host)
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
                    val requested = lastType[view] ?: continue
                    val aod = lastAod[view] ?: false
                    runCatching {
                        OemReflection.call(
                            view,
                            "updateIcon",
                            if (enabled) -1 else requested,
                            aod,
                        )
                    }
                    hideIcon(view, hidden = enabled)
                }
            }
        if (Looper.myLooper() === Looper.getMainLooper()) action.run() else mainHandler.post(action)
    }

    private companion object {
        const val LOCK_ICON_VIEW = "com.android.keyguard.OplusLockIconView"
    }
}
