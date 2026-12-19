// 合并自：EdgeDragFullScreenHook、ExternalHandleHookInstaller、HandleSwipeUpHookInstaller

package io.github.hoerire.free.hook

import android.graphics.Point
import io.github.libxposed.api.XposedInterface
import io.github.libxposed.api.XposedModule
import io.github.hoerire.free.log.ModuleLog
import io.github.hoerire.free.runtime.ProcessConfiguration
import io.github.hoerire.free.runtime.OemReflection
import io.github.hoerire.free.runtime.OemClasses
import android.annotation.SuppressLint
import android.graphics.Canvas
import android.os.Handler
import android.os.Looper
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import java.lang.ref.WeakReference
import java.util.concurrent.atomic.AtomicBoolean
import android.graphics.Rect
import android.os.SystemClock
import io.github.hoerire.free.gesture.HandleSwipeUpModeRemapper
import java.lang.reflect.Field
import java.lang.reflect.InvocationTargetException
import java.lang.reflect.Method
import kotlin.math.abs
import io.github.hoerire.free.runtime.ModuleEnvironmentState

/**
 * 「左右拖动」：向外拖动小窗左右边时转为全屏。
 *
 * 系统现状（反编译确认，ColorOS 17）：
 * - 窗口底部有缩放区，下拉到底部「最大化区域」会变全屏（`FlexibleTaskScaleManager#isInMaxingRegion`）；
 * - 左右两侧的缩放区只有在全景工作台 / 小屏多比例机型上才生成
 *   （`FlexibleCaptionViewTouchRegionMgr#updateTouchRegionInFlexible` 的两个分支），
 *   本机为空，因此「左右两侧无区域、无法拖动」。
 *
 * 此处补三处，均受「灵动小窗 → 左右拖动」控制：
 * 1. `updateTouchRegion`：把左右各 [EDGE_DP] 的一条并进 caption 的可触摸区域（否则触摸到不了）；
 * 2. `getFlexibleTaskActionFlag`：原始判定为「未命中任何区」时，将左右两条改判为 5 / 7
 *    （左右边缘缩放），侧边因此可拖动缩放；
 * 3. `isInMaxingRegion`：**只要向外拉**（手指与屏幕中心距离变大）即判定为最大化，
 *    松手后走系统自身的 `fullScreenByScale`。向内拉不触发任何动作。
 *
 * 不修改窗口尺寸、不自行执行全屏：仅放开系统原有的判定，动作仍由系统完成。
 */
internal class EdgeDragFullScreenHook(
    private val module: XposedModule,
    private val configuration: ProcessConfiguration,
) {
    /** 密度现取：安装期缓存会在显示大小/分辨率变更后漂移 dp 折算。 */
    private val density: Float
        get() = android.content.res.Resources.getSystem().displayMetrics.density

    /** 本次拖动的起点横坐标（按任务记）：用来算「向外拉了多少」。 */
    private val startPoints = java.util.concurrent.ConcurrentHashMap<Int, Int>()

    /** 每个任务最后一次被询问的时刻：超过 GESTURE_GAP_MS 视为新一次拖动。 */
    private val lastSeen = java.util.concurrent.ConcurrentHashMap<Int, Long>()

    /** 本次拖动的是哪一侧：5 = 左边缘，7 = 右边缘（由动作判定钩子写入）。 */
    private val sides = java.util.concurrent.ConcurrentHashMap<Int, Int>()

    /**
     * 每个 caption 区域管理器当前的窗口缩放：分区域的尺寸必须除以它（见系统同名算法）。
     * 弱键 + 同步访问：强键会拖住已销毁窗口的区域管理器，system_server 慢泄漏。
     */
    private val regionScales = java.util.WeakHashMap<Any, Float>()

    /** 已见 caption（弱引用）：开关变化时逐个触发触摸区重算，及时并入/撤销左右触摸带。 */
    private val captions = java.util.WeakHashMap<Any, Unit>()

    /** caption 自身的无参 `updateTouchRegion()`，用于主动触发系统按当前开关重算触摸区。 */
    private var refreshTouchRegion: java.lang.reflect.Method? = null

    /** 最近一次已应用到触摸区的开关状态：仅变化时重算。 */
    @Volatile
    private var appliedActive: Boolean? = null

    fun install(classLoader: ClassLoader) {
        val regionClass = runCatching { classLoader.loadClass(TOUCH_REGION_MGR) }.getOrNull()
        val scaleClass = runCatching { classLoader.loadClass(SCALE_MANAGER) }.getOrNull()
        if (regionClass == null || scaleClass == null) {
            ModuleLog.warn("EDGE_DRAG_NO_CLASS", null)
            return
        }
        val installed = hookActionFlag(regionClass) + hookMaxingRegion(scaleClass) + hookTouchRegion(regionClass)
        if (installed == 0) {
            ModuleLog.warn("EDGE_DRAG_NO_METHOD", null)
            return
        }
        ModuleLog.install("EDGE_DRAG_INSTALLED_" + installed)
        refreshTouchRegion =
            runCatching {
                val captionClass = classLoader.loadClass(OemClasses.FLEXIBLE_CAPTION_VIEW)
                OemReflection.findMethod(captionClass, "updateTouchRegion")
            }.getOrNull()
        if (refreshTouchRegion == null) {
            ModuleLog.warn("EDGE_DRAG_REFRESH_METHOD_MISSING", null)
        }
        // 开关切换后已打开的 caption 不会自行重算，需主动触发，否则旧触摸带会残留到下次系统布局。
        configuration.observe { snapshot -> onSettingsChanged(snapshot.edgeDragFullScreenActive) }
    }

    /** 开关变化时重算所有已见 caption 的触摸区：关闭即撤销并入的左右触摸带，开启则重新并入。 */
    private fun onSettingsChanged(active: Boolean) {
        if (appliedActive == active) return
        appliedActive = active
        val refresh = refreshTouchRegion ?: return
        val seen = synchronized(captions) { captions.keys.toList() }
        for (caption in seen) {
            // 回调线程不定（设置推送/forceReload 兜底在调用方线程同步派发）；
            // caption 属 android.ui 线程，必须 post 回其自身 Handler 重算（与贴边白条同范式）。
            val handler = (caption as? android.view.View)?.handler
            if (handler == null) {
                // 未附着窗口：无触摸区可重算；重新附着时系统会再次触发 updateTouchRegion。
                continue
            }
            handler.post {
                runCatching { refresh.invoke(caption) }
                    .onFailure { ModuleLog.warn("EDGE_DRAG_TOUCH_REGION_REFRESH_FAILED", it) }
            }
        }
    }

    /** 侧边空白区改判为「左/右边缘缩放」。 */
    private fun hookActionFlag(regionClass: Class<*>): Int {
        val method = OemReflection.findMethodByArity(regionClass, "getFlexibleTaskActionFlag", 3) ?: return 0
        return runCatching {
            method.apply { isAccessible = true }
            module.hook(method)
                .setExceptionMode(XposedInterface.ExceptionMode.PROTECTIVE)
                .setId("free.system.edge_drag.flag")
                .intercept { hookCall ->
                    val proceeded = hookCall.proceed() as? Int ?: 0
                    if (!configuration.snapshot.edgeDragFullScreenActive) {
                        return@intercept proceeded
                    }
                    val x = hookCall.getArg(0) as? Int ?: return@intercept proceeded
                    val y = hookCall.getArg(1) as? Int ?: return@intercept proceeded
                    val caption = hookCall.getArg(2) ?: return@intercept proceeded
                    val width = (OemReflection.callNoArg(caption, "getWidth") as? Int) ?: 0
                    val height = (OemReflection.callNoArg(caption, "getHeight") as? Int) ?: 0
                    // 记录本次拖动所属侧：4/5 = 左，6/7 = 右。
                    // 横屏窗口较小时实际命中的是角部 4/6 而非侧边 5/7；不记录则
                    // 方向判断只能退回「离屏幕中心」，日志显示横屏下响应明显变慢。
                    val captionTask = OemReflection.readField(caption, "mTask")
                    val sideTaskId =
                        captionTask?.let { OemReflection.readField(it, "mTaskId") as? Int } ?: -1
                    when (proceeded) {
                        4, 5 -> if (sideTaskId >= 0) sides[sideTaskId] = 5
                        6, 7 -> if (sideTaskId >= 0) sides[sideTaskId] = 7
                    }
                    if (proceeded != 0) return@intercept proceeded
                    // 窗外防穿透会把坐标空间扩到窗口外，仅窗口内且位于可拖带内才改判。
                    if (width <= 0 || height <= 0 || x <= 0 || x >= width || y < 0) {
                        return@intercept proceeded
                    }
                    // 顶部留给横条/按钮（固定 dp，按缩放折算）。
                    // 不使用比例：横屏窗口较矮，按比例会占用大块侧边可拖区。
                    val scale = synchronized(regionScales) { regionScales[hookCall.thisObject] } ?: 1f
                    val topBar = ((TOP_BAR_DP * density) / scale).toInt()
                    if (y < topBar) return@intercept proceeded
                    // 底部同样让出（见 hookTouchRegion），与可触摸区域范围一致。
                    val bottomInset = ((BOTTOM_BAR_DP * density) / scale).toInt()
                    val bottom = height - bottomInset
                    if (y > bottom) return@intercept proceeded
                    // 侧边宽度必须按窗口缩放折算：系统自身的区域同样为 `dp * density / scale`。
                    // 日志显示不折算时横屏（scale 较小）实际仅一半宽度，横竖屏手感因此不一致。
                    val edge = ((EDGE_DP * density) / scale).toInt()
                    if (x <= edge || x >= width - edge) {
                        if (io.github.hoerire.free.log.VerboseLog.enabled) {
                            ModuleLog.debug(ModuleLog.TAG) {
                                "EDGE_DRAG_FLAG_x" + x + "_y" + y + "_w" + width + "_h" + height
                            }
                        }
                        val side = if (x <= edge) 5 else 7
                        return@intercept side
                    }
                    proceeded
                }
            1
        }.getOrElse {
            ModuleLog.warn("EDGE_DRAG_FLAG_HOOK_FAILED", it)
            0
        }
    }

    /** 左右边缘也算「最大化区域」，不必先滑到屏幕下方。 */
    private fun hookMaxingRegion(scaleClass: Class<*>): Int {
        val method =
            OemReflection.findMethodByArity(scaleClass, "isInMaxingRegion", 3) ?: return 0
        return runCatching {
            method.apply { isAccessible = true }
            module.hook(method)
                .setExceptionMode(XposedInterface.ExceptionMode.PROTECTIVE)
                .setId("free.system.edge_drag.maxing")
                .intercept { hookCall ->
                    val proceeded = hookCall.proceed() as? Boolean ?: false
                    if (proceeded || !configuration.snapshot.edgeDragFullScreenActive) {
                        return@intercept proceeded
                    }
                    val width = hookCall.getArg(0) as? Int ?: return@intercept proceeded
                    val point = hookCall.getArg(2) as? Point ?: return@intercept proceeded
                    val task = OemReflection.readField(hookCall.thisObject, "mTask")
                    if (width <= 0) return@intercept proceeded
                    val taskId = task?.let { OemReflection.readField(it, "mTaskId") as? Int } ?: -1
                    val center = width / 2f
                    // 一次拖动对应连续的一串询问；间隔超过 GESTURE_GAP_MS 视为重新开始。
                    val now = android.os.SystemClock.uptimeMillis()
                    val previousAt = lastSeen[taskId] ?: 0L
                    if (now - previousAt > GESTURE_GAP_MS) {
                        // 新拖动开始时顺带清理早已结束的其他任务：三张表只增不减，
                        // 不清理会在 system_server 慢泄漏。间隔超过 GESTURE_GAP_MS 即
                        // 不在拖动中，移除不影响进行中的手势。
                        for (entry in lastSeen.entries) {
                            val staleId = entry.key
                            if (staleId != taskId && now - entry.value > GESTURE_GAP_MS) {
                                lastSeen.remove(staleId)
                                startPoints.remove(staleId)
                                sides.remove(staleId)
                            }
                        }
                        startPoints[taskId] = point.x
                    }
                    lastSeen[taskId] = now
                    val startX = startPoints[taskId] ?: point.x
                    // 仅判断「被拖侧」是否朝屏幕外移动：横屏时左右两端到中心的距离差异很大，
                    // 日志显示横屏下用「是否远离屏幕中心」判定会出现单侧失效。
                    val side = sides[taskId] ?: 0
                    val movedOut: Float = when (side) {
                        5 -> (startX - point.x).toFloat()
                        7 -> (point.x - startX).toFloat()
                        else ->
                            kotlin.math.abs(point.x - center) -
                                kotlin.math.abs(startX - center)
                    }
                    // 判定口径：轻微向外拉动即计入（默认 12dp），松手即全屏。
                    var hit = movedOut >= OUTWARD_DP * density
                    // 兜底：已贴近屏幕左右边缘亦计入（竖屏窗口本就靠边）。
                    val margin =
                        (OemReflection.readField(hookCall.thisObject, "mMaxingHotRegionMargin") as? Int)
                            ?: (EDGE_DP * density).toInt()
                    if (!hit && margin > 0 && width > margin &&
                        point.x >= 0 && (point.x <= margin || point.x >= width - margin)
                    ) {
                        hit = true
                    }
                    if (io.github.hoerire.free.log.VerboseLog.enabled) {
                        ModuleLog.debug(ModuleLog.TAG) {
                            "EDGE_DRAG_EVAL_x" + point.x + "_sx" + startX + "_w" + width +
                                "_m" + movedOut.toInt() + "_hit" + (if (hit) 1 else 0)
                        }
                    }
                    hit
                }
            1
        }.getOrElse {
            ModuleLog.warn("EDGE_DRAG_MAXING_HOOK_FAILED", it)
            0
        }
    }

    /**
     * 把左右两条边加进 caption 的可触摸区域。
     *
     * 该步骤不可省略：系统仅将「已注册的缩放区」并入 mRegion；本机左右边为空，
     * 触摸无法到达 caption，后续改判 action flag 也不会执行。
     */
    private fun hookTouchRegion(regionClass: Class<*>): Int {
        val method = OemReflection.findMethodByArity(regionClass, "updateTouchRegion", 7) ?: return 0
        return runCatching {
            method.apply { isAccessible = true }
            module.hook(method)
                .setExceptionMode(XposedInterface.ExceptionMode.PROTECTIVE)
                .setId("free.system.edge_drag.region")
                .intercept { hookCall ->
                    val proceeded = hookCall.proceed()
                    val caption = hookCall.getArg(5)
                    if (caption != null) {
                        synchronized(captions) { captions[caption] = Unit }
                    }
                    if (caption == null || !configuration.snapshot.edgeDragFullScreenActive) {
                        return@intercept proceeded
                    }
                    runCatching {
                        val height = hookCall.getArg(0) as? Int ?: return@intercept proceeded
                        val width = hookCall.getArg(1) as? Int ?: return@intercept proceeded
                        if (width <= 0 || height <= 0) return@intercept proceeded
                        val region =
                            OemReflection.readField(hookCall.thisObject, "mRegion") as? android.graphics.Region
                                ?: return@intercept proceeded
                        val scale = (hookCall.getArg(4) as? Float)?.takeIf { it > 0f } ?: 1f
                        synchronized(regionScales) { regionScales[hookCall.thisObject] = scale }
                        val band = ((EDGE_DP * density) / scale).toInt()
                        val top = ((TOP_BAR_DP * density) / scale).toInt()
                        if (band <= 0 || top >= height) return@intercept proceeded
                        // 底部需让出：横屏小窗的输入框/发送按钮紧贴窗口下沿与右沿；
                        // 侧边可拖区若一直延伸到底部，会将「发送」这类边缘按钮的点击转给标题栏。
                        val bottomInset = ((BOTTOM_BAR_DP * density) / scale).toInt()
                        val bottom = (height - bottomInset).coerceAtLeast(top)
                        if (bottom <= top) return@intercept proceeded
                        val merged = android.graphics.Region(region)
                        merged.op(android.graphics.Region(0, top, band, bottom), android.graphics.Region.Op.UNION)
                        merged.op(
                            android.graphics.Region(width - band, top, width, bottom),
                            android.graphics.Region.Op.UNION,
                        )
                        if (io.github.hoerire.free.log.VerboseLog.enabled) {
                            ModuleLog.debug(ModuleLog.TAG) {
                                "EDGE_DRAG_REGION_w" + width + "_h" + height + "_band" + band
                            }
                        }
                        OemReflection.call(caption, "updateTouchableRegion", merged)
                    }
                    proceeded
                }
            1
        }.getOrElse {
            ModuleLog.warn("EDGE_DRAG_REGION_HOOK_FAILED", it)
            0
        }
    }

    private companion object {
        const val TOUCH_REGION_MGR = "com.android.server.wm.FlexibleCaptionViewTouchRegionMgr"
        const val SCALE_MANAGER = "com.android.server.wm.FlexibleTaskScaleManager"

        /**
         * 侧边可拖区域宽度（dp）：太宽会抢走应用内容边缘的点击。
         *
         * 2026-12-09 用户反馈「小窗右上角按钮无法点击 / 需多次点击」：18dp 的带子正好覆盖
         * 应用顶部工具栏按钮（窗口右沿向内 18dp、顶部 40dp 以下均为 caption 触摸区）。
         * 因此收窄至 12dp，并下移起拖点，既保留边缘拖拽，又让出应用自身的边缘按钮。
         */
        const val EDGE_DP = 12f

        /**
         * 顶部留给横条与按钮的高度（dp）：固定值，按窗口缩放折算，别用比例。
         *
         * 40dp 仅让出系统横条本身；应用自身的标题栏/工具栏通常还需 2～3 行，
         * 其返回键、菜单键正好落在左右两条可拖带内。因此提升至 72dp，让出常见应用顶栏。
         */
        const val TOP_BAR_DP = 72f

        /**
         * 侧边可拖区在窗口底部让出的高度（dp）。
         *
         * 横屏小窗输入行紧贴底部，发送按钮常落在右侧 ~18dp 带内；不让出该段，
         * 点击会被 caption 的可触摸区域接收，表现为「输入框可点、发送不可点」。
         */
        const val BOTTOM_BAR_DP = 96f

        /** 向外拉动该 dp 值即判定为「进入全屏」：轻微拉动即可，无需拖至屏幕边缘。 */
        const val OUTWARD_DP = 12f

        /** 两次询问间隔超过这么多毫秒，视为新的一次拖动。 */
        const val GESTURE_GAP_MS = 400L

    }
}


/**
 * 小窗的底部横条与顶部三点（设置项：灵动小窗 → 横条沉浸）。
 *
 * ## 行为
 *
 * - 平时**不绘制**，不看窗口大小、不看形态、不看谁触发的；
 * - 手指碰到底部**立刻显示**，拖动窗口期间全程显示；
 * - **抬手立即收回**（不需要等窗口失焦、不需要点别处）；
 * - 不撤 inset、不改布局参数、不改可见性、不改 alpha —— 小窗位置与内容始终不变。
 *
 * ## 为什么不改 vendor 的 alpha / 可见性
 *
 * 修改 vendor 状态（`updateThreeButtonVisibility(false)`、
 * 逐个将 `mControlView` / `mBottomHandleView` / 四个按钮的 alpha 归零）不可行：
 *
 * 1. `updateThreeButtonVisibility` 开头有 `if (mLastVisible == 请求值) return`，
 *    一旦 `mLastVisible` 已被写成 false，收尾那次调用直接返回，不执行任何操作。
 * 2. 实际绘制由 alpha 决定，而系统会**持续**通过
 *    `animateControlView` / `animateToolBarMode` / `animateBottomHandleView`
 *    将 alpha 拉回 1（日志中 `requestVisible = true` 连续出现）。
 *    逐字段修改始终追不上一帧之后的重绘。
 *
 * 因此**仅控制这一帧是否绘制**，不修改任何 vendor 状态：
 *
 * | 钩子 | 目标 | 作用 |
 * |---|---|---|
 * | `external_handle_draw` | `ViewGroup.dispatchDraw(Canvas)` | 命中 caption 且处于隐藏态时跳过绘制（整棵子树一帧都不画） |
 * | `external_handle_touch` | `FlexibleCaptionView.dispatchTouchEvent(MotionEvent)` | 触摸/拖动信号：落到小窗底部就显示，抬手立即收回 |
 *
 * 这与 [NavigationHandleImmersiveHook] 处理全面屏手势指示条思路相同：
 * 那边同样是"空闲时 `onDraw` 不调用原方法"，同样不改 inset、不改可见性、不触发重排。
 *
 * ## "不可见"仍可交互的原因
 *
 * 仅是不绘制。View 仍在布局中，命中判定依据
 * `mFlexibleCaptionViewRegionMgr` 的几何区域（`isInHandleButtonRegion()` /
 * `getFlexibleTaskActionFlag()`），与绘制、可见性、alpha 无关。
 * 因此点击横条关窗、横条上滑转迷你窗、三点菜单均照常工作。
 *
 * **不要改为 `setVisibility(GONE)`、不要移除触摸区域、不要修改 alpha**：
 * 前两者会使点击失效，后者会与 vendor 动画互相覆盖。
 */
@SuppressLint("PrivateApi")
internal class ExternalHandleHookInstaller(
    private val module: XposedModule,
    private val configuration: ProcessConfiguration,
) {
    private val installed = AtomicBoolean(false)
    private val handler = Handler(Looper.getMainLooper())

    /** 当前是否处于「显示」状态：手指按住期间为 true，抬手即 false。 */
    @Volatile private var revealed = false

    /** caption 的类型，用于在 `dispatchDraw` 中判断本帧绘制的是否为该类型。 */
    @Volatile private var captionType: Class<*>? = null

    /**
     * 最近一次被隐藏/触摸的 caption。弱引用，不阻止已销毁窗口回收。
     * android.ui 线程（钩子）写、主线程（兜底收回/设置关闭）读，须 volatile。
     */
    @Volatile private var lastCaption: WeakReference<View>? = null

    /**
     * 兜底收回：正常路径依赖 `ACTION_UP` / `ACTION_CANCEL` 立即收回，
     * 此处仅处理"抬手事件丢失"的情况（窗口在拖动中被销毁、事件被上层拦截等）。
     */
    private val safetyHide =
        Runnable {
            if (revealed) {
                revealed = false
                // caption 属 android.ui 线程，主线程直接 invalidate 会抛
                // CalledFromWrongThreadException；postInvalidate 线程安全。
                lastCaption?.get()?.postInvalidate()
                ModuleLog.debug("EXTERNAL_HANDLE_AUTO_HIDE") { "timeout" }
            }
        }

    fun install(classLoader: ClassLoader) {
        val captionClass = OemReflection.loadOrNull(classLoader, OemClasses.FLEXIBLE_CAPTION_VIEW)
        if (captionClass == null) {
            ModuleLog.warn("EXTERNAL_HANDLE_CAPTION_CLASS_MISSING", null)
            return
        }
        if (!installed.compareAndSet(false, true)) return
        captionType = captionClass

        hookDrawGate(classLoader)
        hookTouch(captionClass)

        configuration.observe { snapshot ->
            if (!snapshot.externalHandleEffective) handler.post { resetAll() }
        }
        ModuleLog.info("EXTERNAL_HANDLE_INSTALLED")
    }

    /**
     * 绘制闸门：隐藏态下 caption 的整棵子树一帧都不画。
     *
     * 仅挂 `ViewGroup.dispatchDraw(Canvas)` 一个点即可：它覆盖
     * `mThreeButtonFrame` / `mBottomFrame` / `mControlView` / `mBottomHandleView`
     * 以及工具条模式下四个按钮的全部绘制，无需逐个追赶 vendor 动画。
     *
     * 代价控制：`gateActive` 是 volatile 布尔，关闭本功能或处于显示态时
     * 只有一次读 + 一次 `proceed()`，不做类型判断、不做反射。
     */
    private fun hookDrawGate(classLoader: ClassLoader) {
        val target =
            runCatching {
                ViewGroup::class.java.getDeclaredMethod("dispatchDraw", Canvas::class.java)
                    .apply { isAccessible = true }
            }.getOrNull()
                ?: runCatching {
                    classLoader.loadClass("android.view.ViewGroup")
                        .getDeclaredMethod("dispatchDraw", Canvas::class.java)
                        .apply { isAccessible = true }
                }.getOrNull()
        if (target == null) {
            ModuleLog.warn("EXTERNAL_HANDLE_DRAW_TARGET_MISSING", null)
            return
        }
        module
            .hook(target)
            .setExceptionMode(XposedInterface.ExceptionMode.PROTECTIVE)
            .setId("free.system.external_handle_draw")
            .intercept { hookCall ->
                if (gateActive() && captionType?.isInstance(hookCall.thisObject) == true) {
                    // 记下最近被隐藏的 caption：设置关闭时用它请求重绘；
                    // 只在触摸时记录的话，从未被触摸过的 caption 关闭后得不到刷新。
                    val caption = hookCall.thisObject as? View
                    if (caption != null && lastCaption?.get() !== caption) {
                        lastCaption = WeakReference(caption)
                    }
                    return@intercept null
                }
                hookCall.proceed()
            }
    }

    /**
     * 触摸信号：落到小窗底部就显示，抬手立即收回。
     *
     * 只观察、不消费事件——`chain.proceed()` 照常把事件交给原厂处理，
     * 所以点击关闭、拖拽缩放、底部上滑转迷你窗的行为完全不变。
     *
     * 续时覆盖整次触摸：拖动时手指很快离开底部条带；仅在"仍在条带内"的事件上续时
     * 会使横条在拖动中途消失。显示期内任何 DOWN/MOVE 均续时，抬手即收。
     */
    private fun hookTouch(captionClass: Class<*>) {
        val target =
            captionClass.declaredMethods.firstOrNull {
                it.name == "dispatchTouchEvent" &&
                    it.parameterCount == 1 &&
                    it.parameterTypes[0] == MotionEvent::class.java
            }?.apply { isAccessible = true } ?: run {
                ModuleLog.warn("EXTERNAL_HANDLE_TOUCH_TARGET_MISSING", null)
                return
            }
        module
            .hook(target)
            .setExceptionMode(XposedInterface.ExceptionMode.PROTECTIVE)
            .setId("free.system.external_handle_touch")
            .intercept { hookCall ->
                val caption = hookCall.thisObject as? View
                val event = hookCall.getArg(0) as? MotionEvent
                if (caption != null && event != null && configuration.snapshot.externalHandleEffective) {
                    when (event.actionMasked) {
                        MotionEvent.ACTION_DOWN,
                        MotionEvent.ACTION_MOVE,
                        -> if (revealed || isInBottomBand(caption, event)) reveal(caption)

                        MotionEvent.ACTION_UP,
                        MotionEvent.ACTION_CANCEL,
                        -> if (revealed) hideNow()
                    }
                }
                hookCall.proceed()
            }
    }

    /** 闸门是否生效：功能开启且当前不处于显示态。 */
    private fun gateActive(): Boolean =
        !revealed && configuration.snapshot.externalHandleEffective

    private fun reveal(caption: View) {
        lastCaption = WeakReference(caption)
        if (!revealed) {
            revealed = true
            // 由"不绘制"切换到"绘制"必须请求重绘，否则需等待下一帧由其它原因触发。
            runCatching { caption.invalidate() }
            ModuleLog.debug("EXTERNAL_HANDLE_REVEALED") { "shown" }
        }
        // 丢失抬手事件时在超时后收回，避免横条持续显示。
        handler.removeCallbacks(safetyHide)
        handler.postDelayed(safetyHide, SAFETY_HIDE_MS)
    }

    private fun hideNow() {
        handler.removeCallbacks(safetyHide)
        if (!revealed) return
        revealed = false
        // 同理：由"绘制"切回"不绘制"时主动请求一帧清除残影。
        lastCaption?.get()?.let { caption -> runCatching { caption.invalidate() } }
        ModuleLog.debug("EXTERNAL_HANDLE_HIDDEN") { "released" }
    }

    /**
     * 触点是否落在小窗底部条带内。
     *
     * 优先使用 caption 自身的手柄区域判定（`isInHandleButtonRegion`，即横条的可点范围）；
     * 取不到时退回"底部四分之一"这一粗略判据，保证触摸总能唤出。
     */
    private fun isInBottomBand(caption: View, event: MotionEvent): Boolean {
        if (event.actionMasked != MotionEvent.ACTION_DOWN &&
            event.actionMasked != MotionEvent.ACTION_MOVE
        ) {
            return false
        }
        val y = event.y
        if (y <= 0f || y > caption.height) return false
        val precise =
            runCatching {
                OemReflection.call(caption, "isInHandleButtonRegion", event.x.toInt(), y.toInt()) as? Boolean
            }.getOrNull()
        if (precise == true) return true
        return y >= caption.height * BOTTOM_BAND_RATIO
    }

    /** 设置关闭：解除闸门，绘制立即回到系统原本的样子。 */
    private fun resetAll() {
        handler.removeCallbacks(safetyHide)
        revealed = false
        // 闸门只影响后续 dispatchDraw：不主动请求重绘，caption 会停留在
        // 上一帧的隐藏态，直到其它原因触发绘制才恢复。
        // 本方法在主线程执行，caption 属 android.ui 线程：直接 invalidate 会抛
        // CalledFromWrongThreadException（被吞则不重绘），用线程安全的 postInvalidate。
        lastCaption?.get()?.postInvalidate()
        lastCaption = null
        ModuleLog.info("EXTERNAL_HANDLE_RESTORED")
    }

    private companion object {
        /**
         * 兜底收回的超时（毫秒）。
         *
         * 正常路径抬手即收，该值仅在"抬手事件丢失"时生效；
         * 取明显长于一次拖拽的时长即可，不参与常规时序。
         */
        const val SAFETY_HIDE_MS = 3000L

        /** 兜底判据：触点落在小窗底部该范围内即视为"触及底部"。 */
        const val BOTTOM_BAND_RATIO = 0.75f
    }
}


/**
 * 把普通小窗上滑的「关闭」改成原生「变迷你」。
 *
 * 原厂手势分工：上滑关闭小窗（模式 0）、下拉伸全屏（模式 1）、角部快速滑动变迷你（模式 4）。
 * 此处将上滑映射到原生已有的 4：仅在目标进程、设置开关、前台策略、窗口状态均满足时
 * 才改写，其余模式原样返回；反射失败一律降级为「不改」——功能不生效只少一个特性，
 * 改错模式会直接影响系统手势。
 */
@SuppressLint("PrivateApi")
internal class HandleSwipeUpHookInstaller(
    private val module: XposedModule,
    private val configuration: ProcessConfiguration,
    private val environment: ModuleEnvironmentState,
) {
    /** 只在第一次真正改写时留一条记录，避免每次滑动都刷日志。 */
    private val remappedOnce = AtomicBoolean(false)

    /** 本次手势是否由模块侧改写而来；只有改写过的 4 才能放宽下一道门槛。 */
    private val relaxedGate = ThreadLocal<Boolean>()


    /** 状态探测失败在滑动路径上高频发生，必须节流。 */
    private val failureLog = ThrottledFailureLog(FAILURE_LOG_INTERVAL_MS)

    fun install(classLoader: ClassLoader) {
        try {
            val target = SwipeTarget.resolve(classLoader)
            module
                .hook(target.gestureMode)
                .setExceptionMode(XposedInterface.ExceptionMode.PROTECTIVE)
                .setId(HOOK_ID)
                .intercept { hookCall -> remapGestureMode(hookCall, target) }
            module
                .hook(target.cornerQuickSwip)
                .setExceptionMode(XposedInterface.ExceptionMode.PROTECTIVE)
                .setId(QUICK_SWIP_HOOK_ID)
                .intercept { hookCall -> relaxCornerQuickSwip(hookCall) }
            ModuleLog.info("HANDLE_SWIPE_UP_HOOK_INSTALLED")
        } catch (caught: ReflectiveOperationException) {
            ModuleLog.warn("HANDLE_SWIPE_UP_TARGET_UNAVAILABLE", caught)
        } catch (caught: LinkageError) {
            ModuleLog.warn("HANDLE_SWIPE_UP_TARGET_LINKAGE_FAILED", caught)
        }
    }

    /** 先放行原厂实现拿原始模式，再决定是否覆盖；任何不确定都退回原值。 */
    private fun remapGestureMode(chain: XposedInterface.Chain, target: SwipeTarget): Any? {
        relaxedGate.remove()
        val returned = chain.proceed()
        val originalMode = (returned as? Number)?.toInt() ?: return returned
        if (!configuration.snapshot.handleSwipeUpToMiniEffective) {
            ModuleLog.info("ZOOM_SCENE_SWIPE_UP_OFF")
            return returned
        }
        if (!environment.isModuleActive() || environment.isForegroundExcluded()) {
            ModuleLog.info("ZOOM_SCENE_SWIPE_UP_BLOCKED")
            return returned
        }
        val actionFlag = (chain.getArg(1) as? Number)?.toInt() ?: return returned
        val flexibleState = if (probeOrdinaryTask(target, chain.thisObject)) {
            ORDINARY_FLEXIBLE_STATE
        } else {
            UNKNOWN_STATE
        }
        val remapped = HandleSwipeUpModeRemapper.remap(
            enabled = true,
            originalMode = originalMode,
            flexibleState = flexibleState,
        )
        if (remapped != originalMode) {
            relaxedGate.set(true)
            if (remappedOnce.compareAndSet(false, true)) {
                ModuleLog.info("HANDLE_SWIPE_UP_MODE_REMAPPED")
            }
        }
        return remapped
    }

    /**
     * 放宽「角部快速上滑」的距离/速度门槛。
     *
     * 原厂对模式 4 要求位移 ≥100dp、速度 ≥0.3×窗高；从「上滑全屏」改写过来的手势
     * 往往只达原厂全屏门槛的位移，因而被该判定退回 -1。此处仅对本次改写产生的 4
     * 生效：按窗高比例放宽门槛，未命中则原样交回原厂判定。
     */
    private fun relaxCornerQuickSwip(chain: XposedInterface.Chain): Any? {
        val ours = relaxedGate.get() == true
        relaxedGate.remove()
        if (!ours) return chain.proceed()
        val gestureMode = (chain.getArg(3) as? Number)?.toInt() ?: return chain.proceed()
        if (gestureMode != MINI_WINDOW_MODE) return chain.proceed()
        val bounds = chain.getArg(1) as? Rect ?: return chain.proceed()
        val currentY = (chain.getArg(2) as? Number)?.toInt() ?: return chain.proceed()
        val start = chain.getArg(4) as? Point ?: return chain.proceed()
        val height = bounds.height().coerceAtLeast(1)
        val travelled = abs(currentY - start.y)
        val speed = abs((chain.getArg(0) as? Number)?.toFloat() ?: 0f)
        val pass = travelled >= height * RELAXED_DISTANCE_RATIO || speed >= height * RELAXED_SPEED_RATIO
        return if (pass) MINI_WINDOW_MODE else chain.proceed()
    }

    /** 取不到窗口状态时按「非普通小窗」处理：宁可不变更，也不改错窗口的模式。 */
    private fun probeOrdinaryTask(target: SwipeTarget, scaleManager: Any?): Boolean {
        if (scaleManager == null) return false
        return try {
            target.isOrdinaryFlexibleTask(scaleManager)
        } catch (caught: ReflectiveOperationException) {
            failureLog.report("HANDLE_SWIPE_UP_STATE_REFLECTION_FAILED", caught)
            false
        } catch (caught: RuntimeException) {
            failureLog.report("HANDLE_SWIPE_UP_STATE_FAILED", caught)
            false
        }
    }

    /** 已校验过的系统成员绑定；绑定之后拦截路径只做调用。 */
    private class SwipeTarget(
        val gestureMode: Method,
        val cornerQuickSwip: Method,
        private val taskField: Field,
        private val controllerField: Field,
        private val flexibleStateQuery: Method,
    ) {
        fun isOrdinaryFlexibleTask(scaleManager: Any): Boolean {
            val task = taskField.get(scaleManager) ?: return false
            val controller = controllerField.get(scaleManager) ?: return false
            return flexibleStateQuery.callUnwrapped(controller, task, ORDINARY_FLEXIBLE_STATE) == true
        }

        companion object {
            fun resolve(classLoader: ClassLoader): SwipeTarget {
                val scaleService = classLoader.loadClass(OemClasses.FLEXIBLE_TASK_SCALE_MANAGER)
                val controller = classLoader.loadClass(OemClasses.FLEXIBLE_TASK_CONTROLLER)
                val task = classLoader.loadClass(OemClasses.TASK)
                // 方法本身不在父类上：换到父类去猜会绑错实现，因此只查声明类。
                val gestureParams = arrayOf(
                    Double::class.javaPrimitiveType!!,
                    Int::class.javaPrimitiveType!!,
                    Float::class.javaPrimitiveType!!,
                    Point::class.java,
                    Point::class.java,
                )
                val gestureModeMethod = scaleService
                    .getDeclaredMethod("getGestureMode", *gestureParams)
                    .apply { isAccessible = true }
                // 模式 4 的后续步骤在调用者中还需通过距离/速度判定，只有调用者自身识别该组阈值。
                val quickSwipMethod = scaleService
                    .getDeclaredMethod(
                        "startGestureCornerQuickSwip",
                        Float::class.javaPrimitiveType!!,
                        Rect::class.java,
                        Int::class.javaPrimitiveType!!,
                        Int::class.javaPrimitiveType!!,
                        Point::class.java,
                    ).apply { isAccessible = true }
                return SwipeTarget(
                    gestureMode = gestureModeMethod,
                    cornerQuickSwip = quickSwipMethod,
                    taskField = scaleService.hiddenField("mTask"),
                    controllerField = scaleService.hiddenField("mFlexibleTaskController"),
                    flexibleStateQuery =
                        controller.hiddenMethod(
                            "isTaskInFlexibleState",
                            arrayOf(task, Int::class.javaPrimitiveType!!),
                        ),
                )
            }
        }
    }
}

/** 计算类继承链（含自身），用于查私有成员。 */
private fun Class<*>.selfAndSupers(): List<Class<*>> {
    val chain = mutableListOf<Class<*>>()
    var current: Class<*>? = this
    while (current != null) {
        chain += current
        current = current.superclass
    }
    return chain
}

private fun Class<*>.hiddenField(name: String): Field =
    selfAndSupers()
        .firstNotNullOfOrNull { owner ->
            try {
                owner.getDeclaredField(name)
            } catch (_: NoSuchFieldException) {
                null
            }
        }?.apply { isAccessible = true }
        ?: throw NoSuchFieldException(name)

private fun Class<*>.hiddenMethod(name: String, parameters: Array<Class<*>>): Method =
    selfAndSupers()
        .firstNotNullOfOrNull { owner ->
            try {
                owner.getDeclaredMethod(name, *parameters)
            } catch (_: NoSuchMethodException) {
                null
            }
        }?.apply { isAccessible = true }
        ?: throw NoSuchMethodException(name)

/** 反射调用透传业务异常，避免包装为 InvocationTargetException 而丢失原因。 */
private fun Method.callUnwrapped(instance: Any?, vararg arguments: Any?): Any? =
    try {
        invoke(instance, *arguments)
    } catch (caught: InvocationTargetException) {
        throw caught.targetException
    }

/** 同一进程内按时间窗丢弃重复的失败日志：滑动路径上的失败会持续触发。 */
private class ThrottledFailureLog(private val intervalMs: Long) {
    private var lastAt = -intervalMs

    fun report(code: String, throwable: Throwable) {
        val timestamp = SystemClock.uptimeMillis()
        if (timestamp - lastAt < intervalMs) return
        lastAt = timestamp
        ModuleLog.warn(code, throwable)
    }
}

private const val HOOK_ID = "free.system.handle_up_to_mini"
private const val QUICK_SWIP_HOOK_ID = "free.system.handle_up_to_mini.quick_swip"
private const val MINI_WINDOW_MODE = 4
private const val RELAXED_DISTANCE_RATIO = 0.08f
private const val RELAXED_SPEED_RATIO = 0.15f
private const val ORDINARY_FLEXIBLE_STATE = 1
private const val UNKNOWN_STATE = -1
private const val FAILURE_LOG_INTERVAL_MS = 10_000L
