package io.github.hoerire.free.logic

/** 浮层收起时采用的收场方式。 */
internal enum class RadialExitMode {
    /** 由 Compose 退场动画收回，结束后通知宿主移除。 */
    Animated,

    /** 没有可画内容或内容尚未组合：组合层不会回调收场，必须直接通知宿主移除。 */
    ImmediateNoContent,

    /** 系统动画关闭：跳过退场动画，直接通知宿主移除。 */
    ImmediateNoAnimation,
}

/**
 * 浮层收起与退场兜底规则。
 *
 * 退场完成回调由 window/CornerRadialOverlayContent 的 Compose 组合驱动；组合没有内容或协程未跑完时
 * 回调不会到来，窗口与全屏触摸层会永久保留。因此收场方式与兜底等待时长在这里判定，视图与宿主只执行并记录日志。
 */
internal object RadialExitPolicy {
    /** 退场兜底在正常收回时长之外多等的余量（毫秒）：覆盖主线程卡顿与动画首帧延迟，正常动画仍按原时长收场。 */
    const val FALLBACK_MARGIN_MS = 400L

    /**
     * 本次收起走哪条收场路径。
     *
     * 没有可画格子（metrics 为空）或内容尚未组合时不能等待 Compose 回调：空浮层没有可播的收起动画，
     * 等待只会让窗口与触摸层永久残留。系统关闭动画时同样直接收场。
     */
    fun exitMode(
        hasDrawableContent: Boolean,
        contentComposed: Boolean,
        animationsEnabled: Boolean,
    ): RadialExitMode =
        when {
            !hasDrawableContent || !contentComposed -> RadialExitMode.ImmediateNoContent
            !animationsEnabled -> RadialExitMode.ImmediateNoAnimation
            else -> RadialExitMode.Animated
        }

    /**
     * 退场兜底的等待时长：与收回动画同口径换算系统动画缩放，再加 [FALLBACK_MARGIN_MS]。
     *
     * 缩放非有限或非正时按 1 处理；收回动画到期前兜底不触发，正常动画路径的收场时长不变。
     */
    fun fallbackDelayMs(retractDurationMs: Int, durationScale: Float): Long {
        val duration = retractDurationMs.coerceAtLeast(0).toLong()
        val scale = if (durationScale.isFinite() && durationScale > 0f) durationScale else 1f
        val scaled = (duration * scale).toLong().coerceAtLeast(1L)
        return scaled + FALLBACK_MARGIN_MS
    }
}

/**
 * 浮层退场兜底的令牌：每次布置兜底换一个令牌，移除或重新布置都会作废旧回调。
 *
 * 令牌失效或目标浮层已被替换时，到点的兜底不得再操作当前窗口。
 */
internal class RadialExitFallbackTracker {
    private var token = 0L
    private var pending: Long? = null

    /** 布置一次兜底并返回令牌；重复布置使旧令牌失效。 */
    fun arm(): Long {
        token++
        pending = token
        return token
    }

    /** 浮层已正常移除或重新呼出：作废待触发的兜底。 */
    fun cancel() {
        pending = null
        token++
    }

    /**
     * 到点回调是否仍然有效：令牌匹配且目标浮层仍在。
     *
     * 有效时消费掉待触发记录，同一次布置只允许触发一次兜底。
     */
    fun isCurrent(armedToken: Long, overlayStillPresent: Boolean): Boolean {
        if (!overlayStillPresent || pending != armedToken) return false
        pending = null
        return true
    }
}
