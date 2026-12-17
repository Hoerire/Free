package io.github.hoerire.free.platform.coloros

import java.lang.reflect.InvocationTargetException
import java.lang.reflect.Method
import java.util.concurrent.ConcurrentHashMap

/** 输入法 Insets 的只读快照：是否显示与屏幕坐标下的输入法边界。 */
internal data class ImeInsetsReading(val showing: Boolean, val frame: Any?)

/**
 * 可选读取 DisplayContent 的输入法 Insets 状态（显示状态 + 屏幕边界）。
 *
 * 输入法动画/窗口切换期间，单独的 WindowState 引用或它的触摸区可能短暂滞后；
 * InsetsStateController 的 IME 源是同一套 WMS 状态里的另一条独立信号，用来交叉
 * 验证和兜底。任何成员缺失、访问异常都只降级为 null，不阻断主 hook 的安装。
 */
internal class ColorOsImeInsetsAccess(displayContentClass: Class<*>) {
    private val controllerGetter: Method? =
        methodInHierarchy(displayContentClass, "getInsetsStateController")
    private val methodCache = ConcurrentHashMap<String, Any>()

    fun read(displayContent: Any): ImeInsetsReading? {
        val controller = controllerGetter?.let { call(it, displayContent) } ?: return null
        val provider =
            resolveCall(controller.javaClass, "getImeSourceProvider", controller) ?: return null
        val source = resolveCall(provider.javaClass, "getSource", provider)
        // 两个信号任一为真都按「输入法仍可见」处理，宁可保守。
        val reportedShowing = resolveCall(provider.javaClass, "isImeShowing", provider) as? Boolean
        val sourceVisible = source?.let { resolveCall(it.javaClass, "isVisible", it) } as? Boolean
        val showing = reportedShowing == true || sourceVisible == true
        val frame =
            source?.let { resolveCall(it.javaClass, "getFrame", it) }
                ?: resolveCall(provider.javaClass, "getFrame", provider)
        return ImeInsetsReading(showing, frame)
    }

    private fun resolveCall(targetClass: Class<*>, name: String, receiver: Any): Any? {
        val cacheKey = targetClass.name + "#" + name
        val cached = methodCache[cacheKey]
        val method =
            when (cached) {
                is Method -> cached
                NONE -> return null
                else -> {
                    val found = methodInHierarchy(targetClass, name)
                    methodCache[cacheKey] = found ?: NONE
                    found ?: return null
                }
            }
        return call(method, receiver)
    }

    private fun call(method: Method, receiver: Any): Any? =
        try {
            method.invoke(receiver)
        } catch (_: InvocationTargetException) {
            null
        } catch (_: IllegalAccessException) {
            null
        } catch (_: RuntimeException) {
            null
        }

    private companion object {
        val NONE = Any()

        fun methodInHierarchy(start: Class<*>, name: String): Method? {
            var type: Class<*>? = start
            while (type != null) {
                val current = type
                val method =
                    runCatching {
                        current.getDeclaredMethod(name).also { it.isAccessible = true }
                    }.getOrNull()
                if (method != null && method.parameterCount == 0) return method
                type = current.superclass
            }
            return null
        }
    }
}
