package io.github.hoerire.free.platform.coloros

import android.view.View
import java.lang.reflect.InvocationTargetException
import java.lang.reflect.Method

/**
 * 侧边栏模糊：把厂商的两种实现（ColorOS 17 的实例管理器、旧版静态工具）收进同一层。
 *
 * 反射进来的方法只在 attach/update/close 三个动作里用，调用形态与宿主签名一一对应；
 * 这里不引入厂商类做依赖，缺特性时整条链路自然降级为「没有模糊」。
 */
internal class ColorOsSidebarBlur(
    target: ColorOsSidebarVisualTarget.Blur?,
) {
    private val backend: Backend? = when {
        target == null -> null
        target.platform -> PlatformBackend(
            manager = target.attach.declaringClass.getDeclaredConstructor().apply { isAccessible = true }
                .newInstance(),
            attach = target.attach,
            usesDefaultAttach = target.defaultAttach,
            update = target.update,
            release = checkNotNull(target.close),
        )
        else -> LegacyBackend(
            supports = checkNotNull(target.supports),
            create = target.attach,
            update = target.update,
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
        private val attach: Method,
        private val usesDefaultAttach: Boolean,
        private val update: Method,
        private val release: Method,
    ) : Backend {
        private var attached = false

        override fun attach(view: View): Session? {
            attached = true
            val success =
                if (usesDefaultAttach) {
                    // 新签名末尾两项由宿主 Kotlin 默认参数桥解析；mask 8 表示保留默认背景色。
                    attach.call(null, manager, view, true, true, 0, 8, null) == true
                } else {
                    attach.call(manager, view, true, true) == true
                }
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

    /** 旧版静态工具：先问 supports，再拿管理器。 */
    private class LegacyBackend(
        private val supports: Method,
        private val create: Method,
        private val update: Method,
    ) : Backend {
        override fun attach(view: View): Session? {
            if (supports.call(null) != true) return null
            val manager = create.call(null, view, false, false) ?: return null
            return object : Session {
                override fun update(alpha: Float) {
                    update.call(null, view, manager, alpha)
                }

                override fun close() = Unit
            }
        }
    }
}

private fun Method.call(receiver: Any?, vararg arguments: Any?): Any? =
    try {
        invoke(receiver, *arguments)
    } catch (caught: InvocationTargetException) {
        throw caught.targetException
    }
