package io.github.hoerire.free.hook.fluidcloud

import android.content.res.Resources
import android.graphics.Canvas
import android.view.View
import android.view.ViewGroup
import android.widget.TextView
import io.github.hoerire.free.log.ModuleLog
import io.github.hoerire.free.logic.fluidcloud.FluidCloudCapsuleSizing
import io.github.hoerire.free.runtime.OemReflection
import io.github.libxposed.api.XposedInterface
import io.github.libxposed.api.XposedModule
import java.lang.reflect.Method
import java.util.WeakHashMap
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * 本模块发布的胶囊不得遮住时钟：原生胶囊按内容自适应宽度（`CapsuleView.onMeasure` 只受插件的最大宽度约束），
 * 文字长时会向左盖住时钟。这里在原生测量之后按「时钟右缘 + 间距」设上限，超限即重新测量。
 *
 * 只管本模块发布的胶囊（[FluidCloudCapsuleLayoutHook.isShownByModule]）：系统自己的胶囊（音乐、导航、充电等）
 * 不在登记表里，原生测量之后直接返回，宽度、位置、点击与展开都是系统原有的行为。
 * 本模块的胶囊无论有没有由模块整理的文字（应用自己指定了短文本、显示实时计时的也一样）都受这里的限幅。
 *
 * - 内容宽度：原生 `CapsuleView` 自己量出的宽度；
 * - 时钟右缘：与时钟同窗口的状态栏时钟（按 id / 类名定位，与滚动通知的时钟定位同一套 id）；
 * - 胶囊右界：电池区域左缘（找不到电池视图退回网速视图左缘，再退回宿主右缘减电池典型宽度）；
 *   左侧通知图标与网速允许被盖住，时钟与电池不允许；
 * - 宽度上限与时钟避让的算术在 [FluidCloudCapsuleSizing]（纯规则），这里只量、算、重新测量。
 *   找不到时钟时不放弃：只跳过宽度钳位，居中排法照常。
 *
 * 本模块发布的胶囊（由 [FluidCloudCapsuleLayoutHook] 登记）一律排成居中的连续一行，所以这里还接管
 * 插件自带的 ConstraintLayout（胶囊页面根布局）的三件事，都是挂在它自己声明的方法上：
 * - onMeasure / onLayout（[installPageLayout]）：是本模块胶囊的页面时，由 [FluidCloudCapsuleLayoutHook.measure] /
 *   [FluidCloudCapsuleLayoutHook.layout] 量与摆：图标紧贴文字、整行以摄像头挖孔为中心，
 *   胶囊宽度 = 内容宽度 + 挖孔宽度；其余情况原样执行原生测量与摆放；
 * - dispatchDraw（[installSplitDraw]）：是本模块胶囊的页面时，由 [FluidCloudCapsuleLayoutHook.drawSplit]
 *   把整行内容按挖孔左缘分两遍画，落在挖孔里的那一段接在挖孔右侧，内容不被摄像头挡住。
 *
 * 不改约束、不置避让区宽度：原生测量之前改这两样都会让页面根布局塌缩到最小宽度，文字被挤到胶囊之外。
 * 三件事没有全部接管时本模块不发布胶囊（[FluidCloudCapsuleLayoutHook.isReady]）：排不出来就不显示。
 * 容器尚未布局（宽为 0）时跳过钳位，下一次测量再钳位。
 */
internal class FluidCloudCapsuleSizingHook(private val module: XposedModule) {
    private val location = IntArray(2)

    /** 时钟缓存：按根视图记一份，根视图换了或时钟脱离窗口时重新查找。 */
    private var clockRoot: ViewGroup? = null
    private var cachedClock: TextView? = null

    /** 已经报告过「找不到时钟、跳过宽度钳位」的胶囊视图；每个胶囊视图只报一次。 */
    private val reportedNoClock = WeakHashMap<View, Boolean>()

    /** 上一次钳位判定的关键输入；与本次相同（未钳住的原因不变）时不再重复记录诊断行。 */
    private var clampInputs: IntArray? = null

    /** 在插件类加载器就绪后安装（与 H2 同批）。 */
    fun install(pluginLoader: ClassLoader) {
        val viewClass =
            OemReflection.loadOrNull(pluginLoader, CAPSULE_VIEW) ?: run {
                ModuleLog.warn("FLUID_CAPSULE_SIZE_HOOK_SKIPPED", null)
                return
            }
        // 新插件实例：上一份插件的胶囊登记与资源 id 一并作废；页面钩子重新挂好之前不算就绪。
        FluidCloudCapsuleLayoutHook.onPluginConnected()
        FluidCloudCapsuleLayoutHook.setHooksReady(false)
        val pageHooks = installPageLayout(pluginLoader)
        val drawHooked = installSplitDraw(pluginLoader)
        val measureHooked =
            runCatching {
                val onMeasure =
                    viewClass.getDeclaredMethod(
                        "onMeasure",
                        Int::class.javaPrimitiveType!!,
                        Int::class.javaPrimitiveType!!,
                    )
                onMeasure.isAccessible = true
                module
                    .hook(onMeasure)
                    .setExceptionMode(XposedInterface.ExceptionMode.PROTECTIVE)
                    .setId("free.systemui.fluid_cloud.capsule_measure")
                    .intercept { hookCall ->
                        val view = hookCall.thisObject as? View
                        val widthSpec = hookCall.getArg(0) as? Int
                        val heightSpec = hookCall.getArg(1) as? Int
                        val proceeded = hookCall.proceed()
                        // 钳位里会用更小的宽度规格重新测量同一个视图，再次进入本钩子：
                        // 重入的那一次只做原生测量，不再钳位，否则会无限递归。
                        if (view != null && clamping !== view) {
                            val previous = clamping
                            clamping = view
                            try {
                                runCatching { clamp(view = view, widthSpec = widthSpec, heightSpec = heightSpec) }
                                    .onFailure { ModuleLog.warn("FLUID_CAPSULE_SIZE_CLAMP_FAILED", it) }
                            } finally {
                                clamping = previous
                            }
                        }
                        proceeded
                    }
                true
            }.onFailure { ModuleLog.warn("FLUID_CAPSULE_SIZE_HOOK_FAILED", it) }.getOrDefault(false)
        FluidCloudCapsuleLayoutHook.setHooksReady(pageHooks == 2 && drawHooked && measureHooked)
    }

    /**
     * 居中的连续内容：接管本模块胶囊页面根布局的测量与摆放。
     *
     * 页面根布局是插件自带的 ConstraintLayout，它的布局参数类与字段都已被 R8 改名，靠改约束排不出连续内容。
     * 这里直接挂在它自己的 onMeasure / onLayout 上：是本模块胶囊的页面时，
     * 由 [FluidCloudCapsuleLayoutHook.measure] / [FluidCloudCapsuleLayoutHook.layout] 完成；
     * 其余 ConstraintLayout（系统自己的胶囊、胶囊里的分节、卡片）原样执行。
     *
     * @return 挂上了几个（0 到 2）。挂不上的那一个记一条 warn：没有它们本模块的胶囊排不出来，不会发布。
     */
    private fun installPageLayout(pluginLoader: ClassLoader): Int {
        val layoutClass =
            OemReflection.loadOrNull(pluginLoader, CONSTRAINT_LAYOUT) ?: run {
                ModuleLog.warn("FLUID_CAPSULE_LAYOUT_PAGE_HOOK_SKIPPED", null)
                return 0
            }
        var hooked = 0
        runCatching {
            val onMeasure =
                layoutClass.getDeclaredMethod(
                    "onMeasure",
                    Int::class.javaPrimitiveType!!,
                    Int::class.javaPrimitiveType!!,
                )
            onMeasure.isAccessible = true
            module
                .hook(onMeasure)
                .setExceptionMode(XposedInterface.ExceptionMode.PROTECTIVE)
                .setId("free.systemui.fluid_cloud.capsule_page_measure")
                .intercept { hookCall ->
                    val pageRoot = hookCall.thisObject as? View
                    val widthSpec = hookCall.getArg(0) as? Int
                    val heightSpec = hookCall.getArg(1) as? Int
                    if (pageRoot == null || widthSpec == null || heightSpec == null ||
                        !FluidCloudCapsuleLayoutHook.measure(pageRoot, widthSpec, heightSpec)
                    ) {
                        hookCall.proceed()
                    } else {
                        // 已由布局钩子完成测量，不再执行原生测量；onMeasure 没有返回值。
                        null
                    }
                }
            hooked++
        }.onFailure { ModuleLog.warn("FLUID_CAPSULE_LAYOUT_PAGE_HOOK_FAILED_MEASURE", it) }
        runCatching {
            val onLayout =
                layoutClass.getDeclaredMethod(
                    "onLayout",
                    Boolean::class.javaPrimitiveType!!,
                    Int::class.javaPrimitiveType!!,
                    Int::class.javaPrimitiveType!!,
                    Int::class.javaPrimitiveType!!,
                    Int::class.javaPrimitiveType!!,
                )
            onLayout.isAccessible = true
            module
                .hook(onLayout)
                .setExceptionMode(XposedInterface.ExceptionMode.PROTECTIVE)
                .setId("free.systemui.fluid_cloud.capsule_page_layout")
                .intercept { hookCall ->
                    val pageRoot = hookCall.thisObject as? View
                    if (pageRoot == null || !FluidCloudCapsuleLayoutHook.layout(pageRoot)) {
                        hookCall.proceed()
                    } else {
                        null
                    }
                }
            hooked++
        }.onFailure { ModuleLog.warn("FLUID_CAPSULE_LAYOUT_PAGE_HOOK_FAILED_LAYOUT", it) }
        return hooked
    }

    /**
     * 挖孔处跳过去：接管本模块胶囊页面根布局的绘制（dispatchDraw，插件自己的 ConstraintLayout 声明了它）。
     *
     * 页面按本模块排法摆好之后，[FluidCloudCapsuleLayoutHook.drawSplit] 把整行内容按挖孔左缘分两遍画：
     * 左边的一段按原位置，右边的一段向右挪一个挖孔宽度、从挖孔右缘开始。图标与文字都走这一条路，
     * 不依赖各个文字视图自己的绘制方法，也不改它们的内边距；文字滚动时流到挖孔左缘的内容自动从右缘出现。
     *
     * 没有按本模块排法摆好的页面时（系统自己的胶囊、其余全部情况）入口处只做一次不加锁的布尔判断就执行原生绘制。
     *
     * 注意重入：[FluidCloudCapsuleLayoutHook.drawSplit] 画两遍内容时会反射调用 dispatchDraw，再次进入本钩子；
     * 它在重入期间返回 false，这里就执行原生绘制，所以两遍各画一次，不会无限递归。
     *
     * @return 是否挂上。挂不上时记一条 warn：没有它内容会被摄像头挡住，本模块的胶囊不会发布。
     */
    private fun installSplitDraw(pluginLoader: ClassLoader): Boolean {
        val layoutClass =
            OemReflection.loadOrNull(pluginLoader, CONSTRAINT_LAYOUT) ?: run {
                ModuleLog.warn("FLUID_CAPSULE_LAYOUT_SPLIT_HOOK_SKIPPED", null)
                return false
            }
        return runCatching {
            val dispatchDraw = layoutClass.getDeclaredMethod("dispatchDraw", Canvas::class.java)
            dispatchDraw.isAccessible = true
            module
                .hook(dispatchDraw)
                .setExceptionMode(XposedInterface.ExceptionMode.PROTECTIVE)
                .setId("free.systemui.fluid_cloud.capsule_split_draw")
                .intercept { hookCall ->
                    val pageRoot = hookCall.thisObject as? View
                    val surface = hookCall.getArg(0) as? Canvas
                    val split =
                        pageRoot != null && surface != null &&
                            FluidCloudCapsuleLayoutHook.hasManualPages() &&
                            runCatching { FluidCloudCapsuleLayoutHook.drawSplit(pageRoot, surface) }.getOrDefault(false)
                    if (split) {
                        // 已由布局钩子分两遍画完，不再执行原生的那一次绘制；dispatchDraw 没有返回值。
                        null
                    } else {
                        hookCall.proceed()
                    }
                }
            ModuleLog.info("FLUID_CAPSULE_LAYOUT_SPLIT_HOOK_INSTALLED", null)
            true
        }.onFailure { ModuleLog.warn("FLUID_CAPSULE_LAYOUT_SPLIT_HOOK_FAILED", it) }.getOrDefault(false)
    }

    /**
     * 正在执行宽度钳位的胶囊视图。
     *
     * 钳位会用更小的宽度规格调用 view.measure，重新进入同一个 onMeasure 钩子；
     * 重入时钩子据此跳过钳位，只做原生测量。测量只发生在主线程，单个引用即可。
     */
    @Volatile
    private var clamping: View? = null

    private fun clamp(view: View?, widthSpec: Int?, heightSpec: Int?) {
        if (view == null || heightSpec == null || widthSpec == null) return
        // 只管本模块发布的胶囊：系统自己的胶囊保持原生测量结果，不重新测量、不改任何属性。
        // 已收回、还在退场动画里的本模块胶囊同样算在内：它在离开窗口之前宽度不应突然改变。
        if (!FluidCloudCapsuleLayoutHook.isShownByModule(view)) return
        val container = view.parent as? View ?: return
        // 容器尚未完成过布局（宽为 0）时不钳位：没有可靠的右界可用，等下一帧。
        if (container.width <= 0 || view.measuredWidth <= 0) return
        val root = container.rootView as? ViewGroup ?: return
        // 找不到状态栏时钟时不放弃：只跳过宽度钳位（胶囊按居中排法量出的宽度显示），其余处理照常。
        val clock = locateClock(root)
        if (clock == null || clock.width <= 0 || !clock.isShown) {
            if (reportedNoClock.put(view, true) == null) {
                ModuleLog.warn("FLUID_CAPSULE_SIZE_CLAMP_SKIPPED_NO_CLOCK", null)
            }
            return
        }
        val density = view.resources.displayMetrics.density
        val margin = (CLOCK_MARGIN_DP * density).toInt().coerceAtLeast(0)
        val minWidth = view.minimumWidth.takeIf { it > 0 } ?: (MIN_WIDTH_DP * density).toInt()
        val battery = locateByIdOrClass(root, BATTERY_IDS, "BatteryMeterView")
        val netSpeed = locateByIdOrClass(root, NET_SPEED_IDS, null)

        // 坐标取窗口坐标；只读各视图的实际落位，不碰容器的位置与平移：
        // 这里只用更小的 AT_MOST 重新测量胶囊，胶囊摆在哪里仍由系统完成。
        clock.getLocationInWindow(location)
        val clockLeft = location[0]
        // 时钟为胶囊让位时可能收缩布局宽度，而文字仍按原字号绘制、绘制范围越过收缩后的边界：
        // 边界按实际绘制右缘取（文字排版宽度与布局宽度里较大者），钳位避开的是可见的字。
        val clockRight = max(clockLeft + clock.width, clockTextRightOf(clock) ?: clockLeft)
        // 右界是电池区域左缘：找不到电池视图时退回网速视图左缘，再退回宿主右缘减去电池典型宽度。
        val hostRight = hostRight(root, container)
        val capsuleRight =
            when {
                battery != null -> {
                    battery.getLocationInWindow(location)
                    location[0] - margin
                }
                netSpeed != null -> {
                    netSpeed.getLocationInWindow(location)
                    location[0] - margin
                }
                else -> hostRight - (BATTERY_TYPICAL_DP * density).toInt() - margin
            }

        // 本模块发布的胶囊居中在摄像头上：左右两半各自按同一套规则限幅，两侧都不压到时钟与电池。
        val centered =
            runCatching {
                FluidCloudCapsuleLayoutHook.centeredWidthLimit(view, clockRight, capsuleRight, margin)
            }.getOrNull()
        // 内容超过居中限幅时按限幅重新测量：胶囊页面根布局随之收窄文字组，超出的部分交给跑马灯。
        if (centered != null) widenWithin(view, widthSpec, heightSpec, centered)

        val decision =
            FluidCloudCapsuleSizing.resolve(
                contentWidth = view.measuredWidth,
                clockRight = clockRight,
                capsuleRight = capsuleRight,
                minWidth = minWidth,
                margin = margin,
            )
        val limit =
            if (centered != null && centered >= minWidth) {
                min(decision.capsuleWidth, centered)
            } else {
                decision.capsuleWidth
            }
        if (limit < view.measuredWidth) {
            measureWithin(view, widthSpec, heightSpec, limit)
        }
        // 钳位判定的关键输入（状态变化才记一行）：胶囊左缘 = 容器中心 − 最终宽/2，
        // 须不小于 clockRight + margin。真机核对时钟遮挡时看这一行与时钟的实际位置比对。
        val clampState = intArrayOf(clockLeft, clock.width, capsuleRight, centered ?: -1, limit, view.measuredWidth)
        if (!clampInputs.contentEquals(clampState)) {
            clampInputs = clampState
            ModuleLog.debug("FLUID_CAPSULE_SIZE_CLAMP_INPUTS") {
                "clock" + clockLeft + "-" + clockRight + " right" + capsuleRight +
                    " centered" + (centered ?: -1) + " limit" + limit + " w" + view.measuredWidth
            }
        }
        ModuleLog.debug { "FLUID_CAPSULE_SIZE_" + view.measuredWidth + "x" + decision.capsuleLeft }
    }

    /**
     * 放宽原生对胶囊宽度的封顶（只对本模块发布的胶囊）。
     *
     * 原生 `CapsuleView.onMeasure` 把宽度封顶在 capsule_view_max_width。内容顶到了这个上限、
     * 而居中限幅 [limit] 更大时，在 [limit] 内按原生同样的方式再量一次；内容没有顶到上限时不动，
     * 内容短时胶囊不会被拉宽。
     */
    private fun widenWithin(view: View, widthSpec: Int, heightSpec: Int, limit: Int) {
        val nativeCap = nativeCap(view, widthSpec)
        if (nativeCap <= 0 || limit <= nativeCap || view.measuredWidth < nativeCap) return
        measureWithoutNativeCap(view, widthSpec, heightSpec, limit)
    }

    /** 不超过 [limit] 地重新测量胶囊；[limit] 高于原生封顶时改用不带封顶的测量。 */
    private fun measureWithin(view: View, widthSpec: Int, heightSpec: Int, limit: Int) {
        val nativeCap = nativeCap(view, widthSpec)
        if (nativeCap in 1 until limit) {
            measureWithoutNativeCap(view, widthSpec, heightSpec, limit)
        } else {
            view.measure(View.MeasureSpec.makeMeasureSpec(limit, View.MeasureSpec.AT_MOST), heightSpec)
        }
    }

    /**
     * 原生给胶囊宽度的封顶（像素）：父容器给的宽度与 capsule_view_max_width 的较小者。
     * 插件里取不到这个尺寸（或父容器没给宽度）时返回 0，表示不做放宽。
     */
    private fun nativeCap(view: View, widthSpec: Int): Int {
        val resources = view.resources
        val dimension =
            nativeCaps[resources]
                ?: resources
                    .getIdentifier(NATIVE_MAX_WIDTH, "dimen", PLUGIN_PACKAGE)
                    .also { nativeCaps[resources] = it }
        if (dimension == 0) return 0
        return min(View.MeasureSpec.getSize(widthSpec), resources.getDimensionPixelOffset(dimension))
    }

    /**
     * 不带原生封顶地测量胶囊：与 FrameLayout 包着唯一子视图时的测量一致，
     * 只是把宽度上限换成 [limit]。胶囊的视图结构与此不同时放弃，保持原生测量的结果。
     */
    private fun measureWithoutNativeCap(view: View, widthSpec: Int, heightSpec: Int, limit: Int) {
        val group = view as? ViewGroup ?: return
        val setDimension = setMeasuredDimension ?: return
        if (group.childCount != 1) return
        val child = group.getChildAt(0)
        val params = child.layoutParams as? ViewGroup.MarginLayoutParams ?: return
        if (params.width != ViewGroup.LayoutParams.MATCH_PARENT) return
        if (params.height != ViewGroup.LayoutParams.WRAP_CONTENT) return
        val width = min(View.MeasureSpec.getSize(widthSpec), limit)
        if (width <= 0 || View.MeasureSpec.getMode(widthSpec) == View.MeasureSpec.UNSPECIFIED) return
        val widthSpecLimited = View.MeasureSpec.makeMeasureSpec(width, View.MeasureSpec.AT_MOST)
        val horizontalPadding = group.paddingLeft + group.paddingRight
        val verticalPadding = group.paddingTop + group.paddingBottom
        child.measure(
            ViewGroup.getChildMeasureSpec(
                widthSpecLimited,
                horizontalPadding + params.leftMargin + params.rightMargin,
                params.width,
            ),
            ViewGroup.getChildMeasureSpec(
                heightSpec,
                verticalPadding + params.topMargin + params.bottomMargin,
                params.height,
            ),
        )
        val measuredWidth =
            max(
                child.measuredWidth + params.leftMargin + params.rightMargin + horizontalPadding,
                minimumWidthOf(group),
            )
        val measuredHeight =
            max(
                child.measuredHeight + params.topMargin + params.bottomMargin + verticalPadding,
                minimumHeightOf(group),
            )
        val state = child.measuredState
        runCatching {
            setDimension.invoke(
                group,
                View.resolveSizeAndState(measuredWidth, widthSpecLimited, state),
                resolveHeightState(measuredHeight, heightSpec, state),
            )
        }
    }

    /** 时钟文字的绘制右缘（窗口横坐标）：时钟视图是 TextView 时按当前文字排版实测；取不到时为 null。 */
    private fun clockTextRightOf(clock: View): Int? {
        val textView = clock as? TextView ?: return null
        val text = textView.text?.takeIf { it.isNotEmpty() } ?: return null
        return runCatching {
            textView.getLocationInWindow(location)
            val layout = textView.layout
            val lineWidth =
                if (layout != null && layout.lineCount > 0) {
                    layout.getLineWidth(0)
                } else {
                    textView.paint.measureText(text, 0, text.length)
                }
            location[0] + textView.compoundPaddingLeft + lineWidth.roundToInt()
        }.getOrNull()
    }

    /** View 的建议最小宽度：最小宽度与背景图的最小宽度取较大者。 */
    private fun minimumWidthOf(view: View): Int = max(view.minimumWidth, view.background?.minimumWidth ?: 0)

    /** View 的建议最小高度：最小高度与背景图的最小高度取较大者。 */
    private fun minimumHeightOf(view: View): Int = max(view.minimumHeight, view.background?.minimumHeight ?: 0)

    /** 高度的测量结果：与 FrameLayout 一致，把子视图的状态位放到高度所在的那一组。 */
    private fun resolveHeightState(size: Int, heightSpec: Int, childState: Int): Int {
        val mask = View.MEASURED_STATE_MASK shl View.MEASURED_HEIGHT_STATE_SHIFT
        val heightState = (childState and View.MEASURED_STATE_MASK) shl View.MEASURED_HEIGHT_STATE_SHIFT
        val resolved = View.resolveSizeAndState(size, heightSpec, heightState or (childState and mask.inv()))
        return (resolved and mask.inv()) or heightState
    }

    /** 宿主右缘（窗口坐标）：状态栏根视图的右缘。 */
    private fun hostRight(root: ViewGroup, container: View): Int {
        val host = container.parent as? View ?: root
        host.getLocationInWindow(location)
        return location[0] + host.width
    }

    /** 按资源 id（包名限定）再按类名简单名查找视图；都没有返回 null。 */
    private fun locateByIdOrClass(
        root: ViewGroup,
        ids: List<Pair<String, String>>,
        className: String?,
    ): View? {
        val resources = root.resources
        for ((name, packageName) in ids) {
            val id = resources.getIdentifier(name, "id", packageName)
            if (id == 0) continue
            val match = root.findViewById<View>(id) ?: continue
            if (match.isShown && match.width > 0) return match
        }
        if (className != null) {
            findBySimpleName(root, className)?.let { return it }
        }
        return null
    }

    private fun findBySimpleName(view: View, simpleName: String): View? {
        if (view.javaClass.simpleName == simpleName && view.isShown && view.width > 0) return view
        if (view !is ViewGroup) return null
        for (index in 0 until view.childCount) {
            val found = findBySimpleName(view.getChildAt(index), simpleName)
            if (found != null) return found
        }
        return null
    }

    private fun locateClock(root: ViewGroup): TextView? {
        val cached = cachedClock
        if (clockRoot === root && cached != null && cached.parent != null) return cached
        val found = searchClock(root)
        clockRoot = root
        cachedClock = found
        return found
    }

    private fun searchClock(root: ViewGroup): TextView? {
        val resources = root.resources
        for ((name, packageName) in CLOCK_IDS) {
            val id = resources.getIdentifier(name, "id", packageName)
            if (id == 0) continue
            val match = root.findViewById<View>(id)
            if (match is TextView) return match
        }
        return findByClassName(root)
    }

    private fun findByClassName(view: View): TextView? {
        if (view is TextView) {
            val name = view.javaClass.name
            if (name.endsWith("Clock") || name.contains(".ClockController")) return view
        }
        if (view !is ViewGroup) return null
        for (index in 0 until view.childCount) {
            val found = findByClassName(view.getChildAt(index))
            if (found != null) return found
        }
        return null
    }

    /** 原生胶囊宽度封顶对应的尺寸，按插件资源缓存。 */
    private val nativeCaps = WeakHashMap<Resources, Int>()

    /** View 设置测量结果的方法（受保护的成员，经反射调用）。 */
    private val setMeasuredDimension: Method? =
        runCatching {
            View::class.java
                .getDeclaredMethod(
                    "setMeasuredDimension",
                    Int::class.javaPrimitiveType,
                    Int::class.javaPrimitiveType,
                )
                .apply { isAccessible = true }
        }.getOrNull()

    private companion object {
        const val CAPSULE_VIEW = "com.oplus.systemui.plugins.seedling.capsule.ui.view.CapsuleView"

        /** 胶囊页面根布局：插件自带的 ConstraintLayout（capsule_page_root）。 */
        const val CONSTRAINT_LAYOUT = "androidx.constraintlayout.widget.ConstraintLayout"

        /** 流体云插件（SystemUIPlugin.apk）的资源包名。 */
        const val PLUGIN_PACKAGE = "com.oplus.systemui.plugins"

        /** 原生给胶囊宽度的封顶（本机 202dp）。 */
        const val NATIVE_MAX_WIDTH = "capsule_view_max_width"

        /** 时钟与胶囊之间的最小间距（dp）。 */
        const val CLOCK_MARGIN_DP = 4f

        /** 胶囊最小宽度（dp）：至少容得下左侧图标。 */
        const val MIN_WIDTH_DP = 32f

        /** 找不到电池与网速视图时的电池典型宽度（dp）。 */
        const val BATTERY_TYPICAL_DP = 48f

        /** 电池视图的资源 id 与所在包，顺序即查找顺序。 */
        val BATTERY_IDS =
            listOf(
                "battery" to "com.android.systemui",
                "battery_level" to "com.android.systemui",
                "oplus_battery" to "com.android.systemui",
            )

        /** 网速视图的资源 id 与所在包（ColorOS 网速在状态栏右侧）。 */
        val NET_SPEED_IDS =
            listOf(
                "oplus_net_speed" to "com.android.systemui",
                "net_speed" to "com.android.systemui",
                "netspeed" to "com.android.systemui",
            )

        /** 时钟的资源 id 与所在包，顺序即查找顺序。 */
        val CLOCK_IDS =
            listOf(
                "status_bar_clock" to "android",
                "clock" to "com.android.systemui",
                "status_bar_clock" to "com.android.systemui",
                "status_bar_elapsed_time" to "android",
            )
    }
}
