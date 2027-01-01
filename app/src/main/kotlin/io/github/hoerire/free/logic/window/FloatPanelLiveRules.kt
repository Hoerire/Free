package io.github.hoerire.free.logic.window

import kotlin.math.max
import kotlin.math.roundToInt

/**
 * 灵动窗口「实时画面」的纯规则：不依赖 Android 类，便于 JVM 单测。
 *
 * 实时画面是**面板可见期的只读预览**：面板里的每张 liveAllowed 卡片都建立预览源（含屏内/前台/
 * 自由浮窗任务与后台/贴边/挂机任务，见 `platform/coloros/floatpanel/FloatPanelLiveTasks.kt`
 * 与 [FloatPanelLivePreviews]）。面板背景不透明，屏内可见任务在卡片里只读镜像/抓帧不会与下层真实
 * 窗口叠成重影。实时路径绝不改动任务 bounds/可见性/焦点/触摸区域/系统转场，面板隐藏即释放全部
 * 实时目标；无法安全出帧时回退抓帧/动态快照/图标并持续指数退避重试。
 * 本文件只负责其中可纯函数化的判定/几何/镜像变换。
 */
internal object FloatPanelLiveRules {

    /** 屏幕内小窗原点矩形（像素坐标，left/top/right/bottom）。 */
    data class Bounds(val left: Int, val top: Int, val right: Int, val bottom: Int) {
        val width: Int get() = right - left
        val height: Int get() = bottom - top
        val isEmpty: Boolean get() = width <= 0 || height <= 0

        fun intersects(other: Bounds): Boolean =
            left < other.right && other.left < right && top < other.bottom && other.top < bottom
    }

    /** 镜像层在卡片预览 SurfaceView 里的 center-crop 变换。 */
    data class MirrorTransform(
        val scale: Float,
        val offsetX: Float,
        val offsetY: Float,
        val cropWidth: Int,
        val cropHeight: Int,
    )

    /**
     * 源任务画面（sourceWidth x sourceHeight）铺满预览（viewWidth x viewHeight）的 center-crop：
     * scale = max(viewW/srcW, viewH/srcH)，再居中偏移；任一边非正返回 null。
     */
    fun mirrorTransform(
        sourceWidth: Int,
        sourceHeight: Int,
        viewWidth: Int,
        viewHeight: Int,
    ): MirrorTransform? {
        if (sourceWidth <= 0 || sourceHeight <= 0 || viewWidth <= 0 || viewHeight <= 0) return null
        val scale = max(viewWidth.toFloat() / sourceWidth, viewHeight.toFloat() / sourceHeight)
        val offsetX = (viewWidth - sourceWidth * scale) / 2f
        val offsetY = (viewHeight - sourceHeight * scale) / 2f
        return MirrorTransform(scale, offsetX, offsetY, sourceWidth, sourceHeight)
    }

    // ---- 显示目标判定（镜像优先 + 抓帧兜底） ----

    /**
     * 一张实时卡此刻的显示目标：
     * - 所有 liveAllowed 卡片在面板可见、实时能力允许时都建立实时目标（含屏内/前台/自由浮窗卡）；
     * - mirrorAllowed：默认 true——所有 liveAllowed 卡片（屏内/前台/后台/贴边/挂机）都先尝试
     *   多源只读镜像（Task 容器 / 窗口客户端根 VRI Surface / 窗口容器），镜像全部源失败后由
     *   captureLayers 抓帧/动态快照兜底；全卡片跟随 SurfaceFlinger 刷新率（最高 165Hz）；
     * - mirror：显示镜像 SurfaceView（taskLive、镜像可用且允许镜像）；
     * - capture：继续跑抓帧/动态刷新。镜像真正绑定完成前保留抓帧作为过渡兜底，
     *   镜像绑定成功后才停掉该卡抓帧；镜像失败/不可用时自动回到抓帧，不出现空窗。
     */
    data class TargetDecision(val mirror: Boolean, val capture: Boolean)

    fun targetDecision(
        panelVisible: Boolean,
        liveSupported: Boolean,
        liveAllowed: Boolean,
        taskLive: Boolean,
        mirrorUsable: Boolean,
        mirrorBound: Boolean,
        mirrorAllowed: Boolean = true,
    ): TargetDecision {
        if (!panelVisible || !liveSupported || !liveAllowed) {
            return TargetDecision(mirror = false, capture = false)
        }
        val mirror = mirrorAllowed && taskLive && mirrorUsable
        val capture = !(mirror && mirrorBound)
        return TargetDecision(mirror = mirror, capture = capture)
    }

    /** 两组键集合的增量差：只对 added/removed 增删绑定，其余保持运行。 */
    data class TargetDiff(val added: Set<String>, val removed: Set<String>)

    fun diffKeys(previous: Set<String>, next: Set<String>): TargetDiff =
        TargetDiff(added = next - previous, removed = previous - next)

    // ---- 失败重试退避（不永久跳过） ----

    /** 抓帧最长边：降采样抓取，控制内存与 SurfaceFlinger 负担。 */
    /**
     * 实时抓帧最长边上限（px）。
     *
     * 用户反馈卡片内容模糊：原 900 对 424×930 的预览视图几乎没有余量（1.03×），细节发糊。
     * 改为 1400 ≈ 预览视图像素的 1.5 倍，由 View 下采样显示；抓帧像素量约为原来的 2.4×，
     * 用内存/功耗换清晰度（用户明确接受）。
     */
    const val CAPTURE_MAX_SIDE = 1400

    /** 单个抓帧源允许的最大边长；异常巨大的 SurfaceControl 层（隐藏窗口容器等）不参与抓帧。 */
    const val CAPTURE_SOURCE_MAX_DIM = 4_096

    /** 抓帧缩放：最长边不超过 [CAPTURE_MAX_SIDE]，不放大。 */
    fun captureScale(sourceWidth: Int, sourceHeight: Int): Float {
        if (sourceWidth <= 0 || sourceHeight <= 0) return 1f
        return minOf(1f, CAPTURE_MAX_SIDE.toFloat() / max(sourceWidth, sourceHeight).toFloat())
    }

    /** 抓帧源尺寸是否可用（正尺寸且不超过上限，避免对超大隐藏容器层整层抓帧）。 */
    fun usableCaptureSourceSize(width: Int, height: Int): Boolean =
        width in 1..CAPTURE_SOURCE_MAX_DIM && height in 1..CAPTURE_SOURCE_MAX_DIM

    /**
     * 抓帧裁剪尺寸候选（按横竖屏）：横屏任务但源尺寸仍报告竖屏（旧任务 bounds 残留在竖屏配置）时，
     * 先尝试横向裁剪 (max x min) 并标记 _LAND，再退回原始竖屏裁剪 _PORT；竖屏任务只给原始尺寸。
     */
    fun captureCropCandidates(
        width: Int,
        height: Int,
        landscape: Boolean,
    ): List<Pair<String, Pair<Int, Int>>> {
        if (!usableCaptureSourceSize(width, height)) return emptyList()
        return if (landscape && width < height) {
            listOf("_LAND" to (height to width), "_PORT" to (width to height))
        } else {
            listOf("" to (width to height))
        }
    }

    /** 抓帧轮询最短间隔（毫秒）：即使 165Hz 屏幕也至少间隔 4ms，避免忙等主线程。 */
    const val CAPTURE_POLL_MIN_MS = 4L

    /** 抓帧轮询最长间隔（毫秒）；显示刷新率异常时回退 60Hz（16ms）。 */
    const val CAPTURE_POLL_MAX_MS = 50L

    /**
     * 抓帧轮询间隔：按设备最大显示刷新率取帧间隔（165Hz→6ms、120Hz→8ms、60Hz→16ms），
     * 夹取到 [CAPTURE_POLL_MIN_MS, CAPTURE_POLL_MAX_MS]；刷新率非法/缺失回退 60Hz。
     * 实际吞吐仍受 captureLayers 单次耗时与并发 worker 数限制，绝不阻塞主线程。
     */
    fun capturePollIntervalMs(refreshRateHz: Float): Long {
        val rate = if (refreshRateHz.isFinite() && refreshRateHz > 0f) refreshRateHz else 60f
        val frameMs = (1000f / rate).toLong()
        return frameMs.coerceIn(CAPTURE_POLL_MIN_MS, CAPTURE_POLL_MAX_MS)
    }

    /** 抓帧帧率统计（每秒日志）：frames / elapsedMs 换算为整数 fps，非法输入返回 0。 */
    fun captureFps(frames: Int, elapsedMs: Long): Int {
        if (frames <= 0 || elapsedMs <= 0L) return 0
        return ((frames * 1000.0) / elapsedMs.toDouble()).roundToInt().coerceAtLeast(0)
    }

    /** 镜像绑定失败后的首次重试延迟。 */
    const val MIRROR_RETRY_BASE_MS = 500L

    /** 镜像绑定退避上限。 */
    const val MIRROR_RETRY_MAX_MS = 5_000L

    /** 抓帧降级后的首次重试延迟。 */
    const val CAPTURE_RETRY_BASE_MS = 3_500L

    /** 抓帧退避上限：持续重试，不永久停在静态。 */
    const val CAPTURE_RETRY_MAX_MS = 15_000L

    /**
     * 第 [failures] 次失败后的重试延迟：base * 2^(failures-1)，钳制在 [baseMs, maxMs]。
     * failures <= 1 返回 baseMs；非正参数按至少 1ms 处理。
     */
    fun retryDelayMs(
        failures: Int,
        baseMs: Long,
        maxMs: Long,
    ): Long {
        val base = baseMs.coerceAtLeast(1L)
        val cap = maxMs.coerceAtLeast(base)
        if (failures <= 1) return base
        var delay = base
        var remaining = (failures - 1).coerceAtMost(30)
        while (remaining > 0 && delay < cap) {
            delay = if (delay > cap / 2) cap else delay * 2
            remaining--
        }
        return delay.coerceAtMost(cap)
    }

    /** 是否已过退避时间；lastFailureMs <= 0 或时钟回拨（now < lastFailure）按立即可重试处理。 */
    fun retryAllowed(
        nowMs: Long,
        lastFailureMs: Long,
        failures: Int,
        baseMs: Long,
        maxMs: Long,
    ): Boolean {
        if (lastFailureMs <= 0L) return true
        if (nowMs < lastFailureMs) return true
        return nowMs - lastFailureMs >= retryDelayMs(failures, baseMs, maxMs)
    }

    /** 距离下次允许重试还需等待的毫秒数；已到时间返回 0。 */
    fun retryDueInMs(
        nowMs: Long,
        lastFailureMs: Long,
        failures: Int,
        baseMs: Long,
        maxMs: Long,
    ): Long {
        if (lastFailureMs <= 0L || nowMs < lastFailureMs) return 0L
        return (retryDelayMs(failures, baseMs, maxMs) - (nowMs - lastFailureMs)).coerceAtLeast(0L)
    }
}
