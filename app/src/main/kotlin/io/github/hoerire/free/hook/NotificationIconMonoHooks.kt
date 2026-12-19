package io.github.hoerire.free.hook

import android.content.res.ColorStateList
import android.graphics.ColorFilter
import android.graphics.drawable.Drawable
import android.os.Handler
import android.os.Looper
import android.widget.ImageView
import io.github.hoerire.free.log.ModuleLog
import io.github.libxposed.api.XposedInterface
import io.github.libxposed.api.XposedModule
import java.lang.reflect.Method
import io.github.hoerire.free.runtime.OemReflection

/**
 * 通知图标单色化在 SystemUI 里的挂钩：只注册钩子、转发参数，不做判断。
 *
 * 挂钩分组：
 * - StatusBarIconView.setDecorColor：状态栏图标色的来源，触发对应视图重新处理；
 * - ImageView 的 setColorFilter / setImageTintList：已替换的图标不接收系统的滤镜与 tint；
 * - ImageView 的 setImageDrawable / setImageResource：设图后触发处理；
 * - StatusBarIconView.setNotification：捕获通知对象并延迟补刷；
 * - StatusBarIconView 的 setIconColor / setStaticDrawableColor：息屏显示的图标色来源。
 *
 * 全部钩子以 PROTECTIVE 异常模式安装，单个钩子安装失败只记录对应的日志码。
 */
internal class NotificationIconMonoHooks(
    private val module: XposedModule,
    private val looper: Looper,
    private val handler: Handler,
    private val state: NotificationIconMonoState,
    private val scope: NotificationIconMonoScope,
    private val views: NotificationIconMonoViewProcessor,
) {
    /**
     * StatusBarIconView.setDecorColor(int)：复用系统算好的通知图标 tint。
     * 记下颜色并重新处理该视图；调用线程不是主线程时转到主线程执行。
     */
    fun hookDecorColor(viewClass: Class<*>) {
        val method = viewClass.getDeclaredMethod("setDecorColor", Int::class.javaPrimitiveType)
        method.apply { isAccessible = true }
        module
            .hook(method)
            .setExceptionMode(XposedInterface.ExceptionMode.PROTECTIVE)
            .setId("free.systemui.mono_icon.decor")
            .intercept { hookCall ->
                val proceeded = hookCall.proceed()
                val view = hookCall.thisObject as? ImageView
                val color = hookCall.args.getOrNull(0) as? Int
                if (view != null && color != null) {
                    if (Looper.myLooper() === looper) {
                        views.onDecorColor(view, color)
                    } else {
                        handler.post { views.onDecorColor(view, color) }
                    }
                }
                proceeded
            }
    }

    /**
     * ImageView 的四个设图 / 着色入口。
     *
     * AnimatedImageView.setImageResource → ImageView.setImageResource 走私有
     * resolveUri/updateDrawable，不会经过 setImageDrawable；ColorOS 的
     * OplusStatusBarIconView.applyDynamicIcon 等路径用 setImageResource 设图。
     * 因此补挂 setImageResource，避免这类图标永远不触发 onView。
     */
    fun hookImageView(classLoader: ClassLoader) {
        val imageViewClass =
            runCatching { Class.forName("android.widget.ImageView", false, classLoader) }.getOrNull()
                ?: return
        runCatching {
            val method = imageViewClass.getDeclaredMethod("setColorFilter", ColorFilter::class.java)
            method.apply { isAccessible = true }
            module
                .hook(method)
                .setExceptionMode(XposedInterface.ExceptionMode.PROTECTIVE)
                .setId("free.systemui.mono_icon.color_filter")
                .intercept { hookCall ->
                    val view = hookCall.thisObject as? ImageView
                    if (view != null && scope.isMonoEnabledFor(view) && scope.isNotificationIcon(view) &&
                        state.replacements[view] != null
                    ) {
                        hookCall.proceed(arrayOf<Any?>(null))
                    } else {
                        hookCall.proceed()
                    }
                }
        }.onFailure { ModuleLog.warn("MONO_ICON_FILTER_HOOK_FAILED", it) }
        runCatching {
            val method =
                imageViewClass.getDeclaredMethod("setImageTintList", ColorStateList::class.java)
            method.apply { isAccessible = true }
            module
                .hook(method)
                .setExceptionMode(XposedInterface.ExceptionMode.PROTECTIVE)
                .setId("free.systemui.mono_icon.tint")
                .intercept { hookCall ->
                    val view = hookCall.thisObject as? ImageView
                    if (view != null && scope.isMonoEnabledFor(view) && scope.isNotificationIcon(view) &&
                        state.replacements[view] != null
                    ) {
                        hookCall.proceed(arrayOf<Any?>(null))
                    } else {
                        hookCall.proceed()
                    }
                }
        }.onFailure { ModuleLog.warn("MONO_ICON_TINT_HOOK_FAILED", it) }
        runCatching {
            val method =
                imageViewClass.getDeclaredMethod(
                    "setImageDrawable",
                    Drawable::class.java,
                )
            method.apply { isAccessible = true }
            module
                .hook(method)
                .setExceptionMode(XposedInterface.ExceptionMode.PROTECTIVE)
                .setId("free.systemui.mono_icon.drawable")
                .intercept { hookCall ->
                    val proceeded = hookCall.proceed()
                    val view = hookCall.thisObject as? ImageView
                    if (view != null) views.onImageChanged(view)
                    proceeded
                }
        }.onFailure { ModuleLog.warn("MONO_ICON_DRAWABLE_HOOK_FAILED", it) }
        runCatching {
            val method = imageViewClass.getDeclaredMethod("setImageResource", Int::class.javaPrimitiveType)
            method.apply { isAccessible = true }
            module
                .hook(method)
                .setExceptionMode(XposedInterface.ExceptionMode.PROTECTIVE)
                .setId("free.systemui.mono_icon.resource")
                .intercept { hookCall ->
                    val proceeded = hookCall.proceed()
                    val view = hookCall.thisObject as? ImageView
                    if (view != null) views.onImageChanged(view)
                    proceeded
                }
        }.onFailure { ModuleLog.warn("MONO_ICON_RESOURCE_HOOK_FAILED", it) }
    }

    /**
     * 挂钩 StatusBarIconView.setNotification(StatusBarNotification[, CharSequence])。
     * ColorOS 17 的 StatusBarIconViewBinder 绑定通知时走这里；捕获通知对象后延迟一次
     * onView，覆盖 setNotification 早于挂载 / 早于单色开关生效的时序。
     */
    fun hookNotificationBind(viewClass: Class<*>) {
        val methods = findNotificationBindMethods(viewClass)
        if (methods.isEmpty()) {
            // 目标方法不存在（ROM 改签名 / 类名变化）：留诊断码，便于从用户日志定位漏覆盖。
            ModuleLog.warn("MONO_ICON_BIND_HOOK_NOT_FOUND")
        } else {
            ModuleLog.debug(ModuleLog.TAG) { "MONO_ICON_BIND_HOOK n=" + methods.size }
        }
        for ((index, method) in methods.withIndex()) {
            runCatching {
                method.apply { isAccessible = true }
                module
                    .hook(method)
                    .setExceptionMode(XposedInterface.ExceptionMode.PROTECTIVE)
                    .setId("free.systemui.mono_icon.bind_" + index)
                    .intercept { hookCall ->
                        val proceeded = hookCall.proceed()
                        val view = hookCall.thisObject as? ImageView
                        val sbn = hookCall.args.getOrNull(0)
                        if (view != null && sbn != null) {
                            state.boundNotifications[view] = sbn
                            state.candidateIcons.add(view)
                            view.post {
                                if (scope.isMonoEnabledFor(view) && scope.isNotificationIcon(view)) views.onView(view)
                            }
                        }
                        proceeded
                    }
            }.onFailure { ModuleLog.warn("MONO_ICON_BIND_HOOK_FAILED", it) }
        }
    }

    /**
     * 息屏显示的颜色来源补丁。
     *
     * 状态栏由系统调 setDecorColor 直接给颜色；息屏显示不给，只把颜色写进 mIconColor
     * （而且往往在绑图之后），所以这里把新的颜色记下来再重绘一次。
     * 只对锁屏 / 息屏显示根下的图标生效，状态栏链路保持「只认 setDecorColor」的语义。
     */
    fun hookIconColor(viewClass: Class<*>) {
        runCatching {
            val method =
                OemReflection.findMethod(
                    viewClass,
                    "setIconColor",
                    Int::class.javaPrimitiveType!!,
                    Boolean::class.javaPrimitiveType!!,
                ) ?: throw NoSuchMethodException("setIconColor")
            method.apply { isAccessible = true }
            module
                .hook(method)
                .setExceptionMode(XposedInterface.ExceptionMode.PROTECTIVE)
                .setId("free.systemui.mono_icon.icon_color")
                .intercept { hookCall ->
                    val proceeded = hookCall.proceed()
                    val view = hookCall.thisObject as? ImageView
                    val color = hookCall.args.getOrNull(0) as? Int
                    if (state.aodEnabled && view != null && color != null && scope.isKeyguardIcon(view)) {
                        val run = Runnable { views.onDecorColor(view, color) }
                        if (Looper.myLooper() === looper) run.run() else handler.post(run)
                    }
                    proceeded
                }
        }.onFailure { ModuleLog.warn("MONO_ICON_ICON_COLOR_HOOK_FAILED", it) }
        runCatching {
            val method =
                OemReflection.findMethod(
                    viewClass,
                    "setStaticDrawableColor",
                    Int::class.javaPrimitiveType!!,
                ) ?: throw NoSuchMethodException("setStaticDrawableColor")
            method.apply { isAccessible = true }
            module
                .hook(method)
                .setExceptionMode(XposedInterface.ExceptionMode.PROTECTIVE)
                .setId("free.systemui.mono_icon.static_color")
                .intercept { hookCall ->
                    val proceeded = hookCall.proceed()
                    val view = hookCall.thisObject as? ImageView
                    val color = hookCall.args.getOrNull(0) as? Int
                    if (state.aodEnabled && view != null && color != null && scope.isKeyguardIcon(view)) {
                        val run = Runnable { views.onDecorColor(view, color) }
                        if (Looper.myLooper() === looper) run.run() else handler.post(run)
                    }
                    proceeded
                }
        }.onFailure { ModuleLog.warn("MONO_ICON_STATIC_COLOR_HOOK_FAILED", it) }
    }
}

/**
 * StatusBarIconView.setNotification(StatusBarNotification[, CharSequence]) 的全部重载。
 *
 * 按方法名加首参类型定位：首参必须是 android.service.notification.StatusBarNotification，
 * 同名的其它重载不是通知绑定入口。目标类上没有这样的方法时返回空列表。
 */
internal fun findNotificationBindMethods(viewClass: Class<*>): List<Method> =
    runCatching {
        viewClass.declaredMethods.filter {
            it.name == "setNotification" &&
                it.parameterTypes.isNotEmpty() &&
                it.parameterTypes[0].name == "android.service.notification.StatusBarNotification"
        }
    }.getOrDefault(emptyList())
