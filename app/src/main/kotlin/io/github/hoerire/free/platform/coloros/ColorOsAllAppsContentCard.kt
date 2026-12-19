package io.github.hoerire.free.platform.coloros

import android.content.Context
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import io.github.hoerire.free.logic.AllAppsHostPanelProbe
import io.github.hoerire.free.logic.AllAppsPanelPosture
import io.github.hoerire.free.window.AllAppsPanelGeometry
import java.lang.reflect.InvocationTargetException
import java.lang.reflect.Method

/**
 * 「更多」面板的卡片、模糊、尺寸与姿态：把宿主内容视图放进与宿主样式一致的 COUICardView，
 * 并读取窗口摆放所需的尺寸与姿态。
 *
 * 背景层加入后必须先完成一次布局才能挂上模糊：宿主模糊管理器读取的是背景层的窗口坐标。
 * 因此 [attachBlur] 在背景层布局完成前返回 false。
 */
internal class ColorOsAllAppsContentCard(
    private val access: ColorOsAllAppsContentAccess,
    private val host: ColorOsAllAppsContentHost,
    private val context: Context,
    private val view: ViewGroup,
    private val resource: Any,
    private val isLandscape: Method,
    private val isPortrait: Method,
    private val isTabletop: Method,
    private val gap: Method,
    private val sidebarBlur: ColorOsSidebarBlur,
    private val shadow: ColorOsSidebarVisualTarget.Shadow?,
    private val state: ColorOsAllAppsContentState,
) {
    private val panel get() = access.panel
    private val cardClass get() = access.cardClass

    /** 宿主「全部」视图是全屏覆盖容器（ColorOS 15）时，记录其内层卡片的测量结果；否则为 null。 */
    var hostPanel: AllAppsPanelGeometry.HostPanel? = null
        private set

    private var blur: ColorOsSidebarBlur.Session? = null
    private var blurView: View? = null
    private var blurPrepared = false
    private var card: FrameLayout? = null

    private fun userBackgroundColor(): Int? = host.userPanel()?.let { user ->
        panel.userPanel.bgColorGetter?.let { getter ->
            (runCatching { access.invokeSymbol(user, access.userClass, getter) }.getOrNull() as? Number)?.toInt()
        }
    }

    /**
     * 创建面板卡片并把宿主内容视图放入其中；卡片样式取自宿主用户面板，
     * 宿主用户面板尚未建立时抛出异常。
     */
    fun create(screenWidth: Int, screenHeight: Int): FrameLayout {
        val userPanel = host.userPanel() ?: throw IllegalStateException("SIDEBAR_STYLE_NOT_READY")
        val surface = construct(cardClass) as FrameLayout
        val floatType = Float::class.javaPrimitiveType
        val booleanType = Boolean::class.javaPrimitiveType
        val intType = Int::class.javaPrimitiveType
        cardClass.getMethod("setRadius", floatType).call(surface, cardClass.getMethod("getRadius").call(userPanel))
        cardClass.getMethod("setWeight", floatType).call(surface, cardClass.getMethod("getWeight").call(userPanel))
        cardClass.getMethod("setPreventCornerOverlap", booleanType).call(surface, false)
        cardClass.getMethod("setUseCompatPadding", booleanType).call(surface, false)
        userBackgroundColor()?.let { color ->
            cardClass.getMethod("setCardBackgroundColor", intType).call(surface, color)
        }
        surface.clipToOutline = true
        surface.isForceDarkAllowed = false
        shadow?.let { implement ->
            implement.setup?.call(null, surface)
            implement.update?.call(null, surface, 1f)
        }
        val overlay = probeHostPanel(screenWidth, screenHeight)
        hostPanel = overlay
        if (overlay != null) {
            panelLog(
                "PANEL_HOST_OVERLAY_" + overlay.panelWidth + "x" + overlay.panelHeight +
                    "_AT_" + overlay.offsetLeft + "," + overlay.panelTop +
                    "_HOST_" + overlay.hostWidth + "x" + overlay.hostHeight,
            )
            // 全屏容器仍按自己的全屏坐标系摆放内层卡片：把容器按测量偏移反向平移，
            // 让内层卡片正好落在模块卡片 (0,0) 且与卡片同尺寸。
            val hostParams = FrameLayout.LayoutParams(overlay.hostWidth, overlay.hostHeight).apply {
                leftMargin = -overlay.offsetLeft
                topMargin = -overlay.offsetTop
                gravity = Gravity.TOP or Gravity.LEFT
            }
            surface.addView(view, hostParams)
        } else {
            val fill = FrameLayout.LayoutParams(-1, -1)
            surface.addView(view, fill)
        }
        card = surface
        return surface
    }

    /**
     * ColorOS 15 的 AllAppPanelView 是一层全屏覆盖容器：onMeasure 忽略父约束、按全屏尺寸
     * 测量自己，onLayout 再把内层 COUICardView 摆到按全屏算出的 (marginStart, marginTop)。
     * 直接将其放入模块卡片会按全屏坐标偏移或裁切。这里用全屏规格探测一次真实布局，
     * 若内层卡片不是铺满容器（有偏移或尺寸更小），就返回它的矩形供窗口对齐；
     * ColorOS 17 这类直接铺满容器的内容视图返回 null，保持原路径。
     */
    private fun probeHostPanel(screenWidth: Int, screenHeight: Int): AllAppsPanelGeometry.HostPanel? {
        if (!AllAppsHostPanelProbe.hasSize(screenWidth, screenHeight) || view.childCount <= 0) return null
        return try {
            val widthSpec = View.MeasureSpec.makeMeasureSpec(screenWidth, View.MeasureSpec.EXACTLY)
            val heightSpec = View.MeasureSpec.makeMeasureSpec(screenHeight, View.MeasureSpec.EXACTLY)
            view.measure(widthSpec, heightSpec)
            val hostWidth = view.measuredWidth
            val hostHeight = view.measuredHeight
            if (!AllAppsHostPanelProbe.hasSize(hostWidth, hostHeight)) return null
            view.layout(0, 0, hostWidth, hostHeight)
            val child = directPanelChild() ?: return null
            // 内层卡片不铺满全屏容器时才把它的矩形交给窗口对齐；判断见 logic/AllAppsHostPanelProbe。
            val inner =
                AllAppsHostPanelProbe.innerCard(
                    hostWidth,
                    hostHeight,
                    child.left,
                    child.top,
                    child.width,
                    child.height,
                ) ?: return null
            AllAppsPanelGeometry.HostPanel(
                inner.hostWidth,
                inner.hostHeight,
                inner.left,
                inner.top,
                inner.width,
                inner.height,
                inner.top,
            )
        } catch (failure: Exception) {
            panelLog("PANEL_HOST_PROBE_FAILED_" + failureDescription(failure))
            null
        }
    }

    /** 全屏容器的直接子视图里代表内层卡片的那一个；取哪一个的判断见 logic/AllAppsHostPanelProbe。 */
    private fun directPanelChild(): View? {
        val index =
            AllAppsHostPanelProbe.directChildIndex(view.childCount) { candidate ->
                cardClass.isInstance(view.getChildAt(candidate))
            } ?: return null
        return view.getChildAt(index)
    }

    /** 新加的背景 View 得先走完一次布局，厂商模糊管理器才能拿到它的窗口坐标。 */
    fun attachBlur(): Boolean {
        val surface = card ?: return false
        if (blur != null) return true
        if (blurPrepared) {
            val layer = blurView ?: return true
            if (!layer.isLaidOut || layer.isLayoutRequested ||
                layer.width != surface.width || layer.height != surface.height
            ) {
                return false
            }
            val session = sidebarBlur.attach(layer) ?: run {
                surface.removeView(layer)
                blurView = null
                return true
            }
            layer.background?.setBounds(0, 0, layer.width, layer.height)
            cardClass.getMethod("setCardBackgroundColor", Int::class.javaPrimitiveType).call(surface, 0)
            blur = session
            blurView = layer
            updateBlur(1f)
            return true
        }
        blurPrepared = true
        if (!sidebarBlur.available) return true
        val layer = View(context)
        surface.addView(layer, 0, FrameLayout.LayoutParams(-1, -1))
        blurView = layer
        return false
    }

    fun updateBlur(alpha: Float) {
        blur?.update(alpha)
        card?.let { surface -> shadow?.update?.call(null, surface, alpha) }
    }

    /** 读取宿主的面板尺寸资源；资源缺失时的回退见 ColorOsPanelDimensions。 */
    fun dimensions(): AllAppsPanelGeometry.Dimensions {
        val resources = context.resources
        val readDimen: (String) -> Int? = { name ->
            val id = hostResourceId(context, name, "dimen")
            if (id == null) {
                null
            } else {
                runCatching { resources.getDimensionPixelSize(id) }
                    .getOrNull()
                    ?.takeIf { it > 0 }
            }
        }
        val density = resources.displayMetrics.density
        val resolved = ColorOsPanelDimensions.resolve(readDimen, density)
        resolved.fallbacks.forEach(::panelLog)
        val hostGap =
            try {
                gap.call(null) as? Int
            } catch (failure: Exception) {
                panelLog("PANEL_GAP_CALL_FAILED_" + failureDescription(failure))
                null
            }
        val gapResolved = ColorOsPanelDimensions.resolveGap(hostGap, readDimen, density)
        gapResolved.fallback?.let(::panelLog)
        return resolved.toGeometry(gapResolved.pixels)
    }

    /** 面板的摆放姿态；姿态来源的优先级见 logic/AllAppsPanelPosture。 */
    fun mode(): AllAppsPanelGeometry.Mode {
        // Configuration 只在桌平判定不成立时读取一次。
        val orientation =
            lazy(LazyThreadSafetyMode.NONE) { context.resources.configuration.orientation }
        val posture =
            AllAppsPanelPosture.decide(
                tabletop = { modePredicate(isTabletop, false) },
                configurationLandscape = {
                    orientation.value == android.content.res.Configuration.ORIENTATION_LANDSCAPE
                },
                configurationPortrait = {
                    orientation.value == android.content.res.Configuration.ORIENTATION_PORTRAIT
                },
                landscape = { modePredicate(isLandscape) },
                portrait = { modePredicate(isPortrait) },
            )
        return when (posture) {
            AllAppsPanelPosture.Posture.TABLETOP -> AllAppsPanelGeometry.Mode.Tabletop
            AllAppsPanelPosture.Posture.LANDSCAPE -> AllAppsPanelGeometry.Mode.Landscape
            AllAppsPanelPosture.Posture.PORTRAIT -> AllAppsPanelGeometry.Mode.Portrait
            AllAppsPanelPosture.Posture.LARGE_PORTRAIT -> AllAppsPanelGeometry.Mode.LargePortrait
        }
    }

    /** 调用宿主的姿态判定方法；调用失败时输出诊断并返回 null。 */
    private fun modePredicate(method: Method, vararg args: Any?): Boolean? =
        try {
            method.call(resource, *args) as? Boolean
        } catch (failure: Exception) {
            panelLog("PANEL_MODE_PREDICATE_FAILED_" + method.name + "_" + failureDescription(failure))
            null
        }

    /** 关闭面板时释放模糊与卡片资源；加载标志一并清除，面板不再视为订阅中。 */
    fun release() {
        state.loading = false
        blurView?.background = null
        blurView = null
        sidebarBlur.close()
        blur = null
        card = null
    }

    private fun Method.call(target: Any?, vararg callArgs: Any?): Any? =
        try {
            invoke(target, *callArgs)
        } catch (failure: InvocationTargetException) {
            val cause = failure.cause
            if (cause is Error) throw cause
            throw failure
        }

    private fun construct(type: Class<*>): Any {
        return try {
            type.getConstructor(Context::class.java).newInstance(context)
        } catch (failure: InvocationTargetException) {
            throw failure.cause?.takeIf { it is Error } ?: failure
        }
    }
}
