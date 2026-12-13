package io.github.hoerire.free.platform.coloros

import android.annotation.SuppressLint
import android.content.res.Resources
import android.graphics.Path
import android.graphics.drawable.AdaptiveIconDrawable
import android.graphics.drawable.Drawable
import android.util.Log
import java.lang.reflect.InvocationTargetException
import kotlin.math.roundToInt

/**
 * 把系统给的自适应图标重新塑形成圆形前景。
 *
 * 只在目录工作线程动 Drawable：形状、图层与缩放仍然交给 ColorOS 自己画，
 * 本类只把系统私有入口反射出来调用一次，失败就退回原图标，不自己画。
 */
internal class ColorOsRadialIconRenderer(
    private val resources: Resources,
    private val logger: (Int, String, Throwable?) -> Unit,
) {
    private var failureReported = false

    private val native: NativeAccess? by lazy {
        try {
            NativeAccess()
        } catch (failure: ReflectiveOperationException) {
            reportFailure(failure)
            null
        } catch (failure: RuntimeException) {
            reportFailure(failure)
            null
        } catch (failure: LinkageError) {
            reportFailure(failure)
            null
        }
    }

    fun shapedIcon(source: Drawable): Drawable {
        // 非自适应图标没有可重新塑形的图层，原样交还系统结果。
        if (source !is AdaptiveIconDrawable) return source
        val bridge = native ?: return source
        val state = source.constantState ?: return source
        return try {
            rebuild(source, state, bridge)
        } catch (failure: InvocationTargetException) {
            val cause = failure.targetException
            if (cause is Error) throw cause
            reportFailure(cause)
            source
        } catch (failure: ReflectiveOperationException) {
            reportFailure(failure)
            source
        } catch (failure: RuntimeException) {
            reportFailure(failure)
            source
        }
    }

    private fun rebuild(
        source: AdaptiveIconDrawable,
        state: Drawable.ConstantState,
        bridge: NativeAccess,
    ): Drawable {
        val originConfig = bridge.config.get(bridge.extension.get(source))
        val icon = state.newDrawable(resources).mutate() as AdaptiveIconDrawable
        val iconExtension = bridge.extension.get(icon)
        val maxSize = bridge.maxIconSize.invoke(null, resources) as Int
        check(maxSize > 0)
        // 前景缩放与是否平台图标都沿用系统配置，这里只负责把外框铺满绘制区。
        val foregroundScale = originConfig?.let { bridge.foregroundScale.invoke(it) as Float } ?: 1f
        val isPlatform = originConfig?.let { bridge.platform.invoke(it) as Boolean } ?: false
        val isAdaptive = originConfig?.let { bridge.adaptive.invoke(it) as Boolean } ?: true
        bridge.buildMethod.invoke(
            iconExtension,
            resources,
            maxSize,
            (maxSize * foregroundScale).roundToInt(),
            maskPath(),
            isPlatform,
            isAdaptive,
        )
        return icon
    }

    private fun maskPath(): Path {
        val radius = VIEWPORT / 2f
        return Path().apply {
            addRoundRect(0f, 0f, VIEWPORT, VIEWPORT, radius, radius, Path.Direction.CW)
        }
    }

    private fun reportFailure(cause: Throwable) {
        if (failureReported) return
        failureReported = true
        logger(Log.WARN, "RADIAL_NATIVE_ICON_SHAPE_UNAVAILABLE", cause)
    }

    // ColorOS 的图标配置没有公开 API；任何一步解析失败，shapedIcon 都会保留系统原图标。
    @SuppressLint("PrivateApi")
    private class NativeAccess {
        val extension: java.lang.reflect.Field = AdaptiveIconDrawable::class.java.getField("mIconDrawableExt")
        private val extensionType = Class.forName("android.graphics.drawable.AdaptiveIconDrawableExtImpl")
        val config = extensionType.getDeclaredField("mConfig").apply { isAccessible = true }
        private val configType = Class.forName("android.app.uxicons.CustomAdaptiveIconConfig")
        val foregroundScale = configType.getMethod("getForegroundScalePercent")
        val platform = configType.getMethod("getIsPlatformDrawable")
        val adaptive = configType.getMethod("getIsAdaptiveIconDrawable")
        val maxIconSize = Class.forName("com.oplus.util.UxScreenUtil").getMethod("getMaxIconSize", Resources::class.java)
        val buildParams = arrayOf<Class<*>>(
            Resources::class.java,
            Int::class.javaPrimitiveType!!,
            Int::class.javaPrimitiveType!!,
            Path::class.java,
            Boolean::class.javaPrimitiveType!!,
            Boolean::class.javaPrimitiveType!!,
        )
        val buildMethod = extensionType.getMethod("buildAdaptiveIconDrawable", *buildParams)
    }

    private companion object {
        /** 系统 mask 的 150 单位坐标系。 */
        const val VIEWPORT = 150f
    }
}
