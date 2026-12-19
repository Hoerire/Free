package io.github.hoerire.free.hook

import android.graphics.Point
import io.github.libxposed.api.XposedInterface
import io.github.libxposed.api.XposedModule
import io.github.hoerire.free.log.ModuleLog
import io.github.hoerire.free.runtime.ProcessConfiguration
import io.github.hoerire.free.runtime.OemReflection
import io.github.hoerire.free.runtime.OemClasses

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
                    // 方向判断只能退回「离屏幕中心」，横屏下响应明显变慢（实测）。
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
                    // 不折算时横屏（scale 较小）实际仅一半宽度，横竖屏手感不一致（实测）。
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
                    // 用「是否远离屏幕中心」判定会出现单侧失效（实测横屏）。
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
                    // 兜底：已贴近屏幕左右边缘亦计入（旧行为，竖屏窗口本就靠边）。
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