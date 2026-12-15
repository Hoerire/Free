package io.github.hoerire.free.platform.coloros

import android.view.View
import java.lang.reflect.InvocationTargetException
import java.lang.reflect.Method

/**
 * 侧边栏模糊：执行 VisualTarget 解析出的平台模糊调用描述。
 *
 * 反射进来的方法只在 attach/update/close 三个动作里用，静态桥与实例方法的调用差异
 * 完全由 [ColorOsSidebarVisualTarget.Blur.Attach] 描述；这里不写死厂商签名或类名，
 * 缺特性时整条链路自然降级为「没有模糊」。
 */
internal class ColorOsSidebarBlur(
    target: ColorOsSidebarVisualTarget.Blur?,
) {
    private val backend: Backend? = target?.let { blur ->
        PlatformBackend(
            manager = blur.attach.method.declaringClass.getDeclaredConstructor().apply { isAccessible = true }
                .newInstance(),
            attach = blur.attach,
            update = blur.update,
            release = blur.close,
        )
    }

    val available: Boolean
        get() = backend != null

    fun attach(view: View): Session? = backend?.attach(view)

    fun close() {
        backend?.release()
    }

    internal interface Session {
        fun update(alpha: Float)

        fun close()
    }

    private interface Backend {
        fun attach(view: View): Session?

        fun release() = Unit
    }

    /** ColorOS 17：一个管理器实例对应一次挂载。 */
    private class PlatformBackend(
        private val manager: Any,
        private val attach: ColorOsSidebarVisualTarget.Blur.Attach,
        private val update: Method,
        private val release: Method,
    ) : Backend {
        private var attached = false

        override fun attach(view: View): Session? {
            attached = true
            val arguments =
                attach.arguments.map { argument ->
                    when (argument) {
                        ColorOsSidebarVisualTarget.Blur.Argument.Manager -> manager
                        ColorOsSidebarVisualTarget.Blur.Argument.View -> view
                        is ColorOsSidebarVisualTarget.Blur.Argument.Constant -> argument.value
                    }
                }.toTypedArray()
            val success = attach.method.call(if (attach.static) null else manager, *arguments) == true
            if (!success) {
                releaseImpl()
                return null
            }
            return object : Session {
                override fun update(alpha: Float) {
                    update.call(manager, alpha)
                }

                override fun close() = releaseImpl()
            }
        }

        override fun release() = releaseImpl()

        private fun releaseImpl() {
            if (!attached) return
            attached = false
            release.call(manager)
        }
    }
}

private fun Method.call(receiver: Any?, vararg arguments: Any?): Any? =
    try {
        invoke(receiver, *arguments)
    } catch (caught: InvocationTargetException) {
        throw caught.targetException
    }
