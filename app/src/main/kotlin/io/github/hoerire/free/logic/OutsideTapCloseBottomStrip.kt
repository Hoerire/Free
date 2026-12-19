package io.github.hoerire.free.logic

import io.github.hoerire.free.gesture.ScreenRect

/** 底部横条命中区：高 32dp，两侧各让出 15% 再放宽 6dp。 */
private const val STRIP_HEIGHT_DP = 32f
private const val STRIP_SIDE_SLACK_DP = 6f
private const val STRIP_SIDE_MARGIN_PERCENT = 15

/** 点击判定：按住超过 400ms 算长按，位移超过 8dp 算滑动。 */
private const val TAP_HOLD_LIMIT_MS = 400L
private const val TAP_DRIFT_LIMIT_DP = 8f

/** 向上位移超过 4dp 即判为上滑（变迷你窗），不再当点击处理。 */
private const val TAP_UPWARD_GUARD_DP = 4f

/**
 * 「关闭小窗」底部横条档的点击判定：一次触摸是否算「点中小窗底部的横条」。
 *
 * 横条区域对齐系统底部条，两侧留边避免窗口下沿的左右角被误判成横条。
 * 只把「按在横条上、无明显位移、时长较短」的那一次判为点击；长按与上滑（变迷你窗）
 * 一律判否，否则会拦截系统自身的横条手势。
 */
internal object OutsideTapCloseBottomStrip {

    /** 点是否落在小窗底部横条的命中带内。 */
    fun contains(x: Float, y: Float, window: ScreenRect, density: Float): Boolean {
        if (window.isEmpty) return false
        val stripTop = window.bottom - (STRIP_HEIGHT_DP * density).toInt()
        val slack = (STRIP_SIDE_SLACK_DP * density).toInt()
        val margin = (window.right - window.left) * STRIP_SIDE_MARGIN_PERCENT / 100
        val insideX = x >= window.left + margin - slack && x <= window.right - margin + slack
        val insideY = y >= stripTop && y <= window.bottom + slack
        return insideX && insideY
    }

    /**
     * 按下到抬手是否构成一次横条点击。
     *
     * 上滑必须按方向单独判定：底部手柄上滑（变迷你窗）速度触发、位移极小，
     * 只靠位移容差拦不住，会被当成点击把窗口关掉。
     * [window] 与 [density] 只在轮到对应判定时读取，读取顺序即判定顺序。
     */
    fun isTap(
        sameWindow: Boolean,
        heldMs: Long,
        downX: Float,
        downY: Float,
        upX: Float,
        upY: Float,
        window: () -> ScreenRect?,
        density: () -> Float,
    ): Boolean {
        if (!sameWindow) return false
        if (heldMs > TAP_HOLD_LIMIT_MS) return false
        val bounds = window() ?: return false
        if (bounds.isEmpty) return false
        if (!contains(downX, downY, bounds, density())) return false
        if (!contains(upX, upY, bounds, density())) return false
        val metrics = density()
        if (downY - upY > TAP_UPWARD_GUARD_DP * metrics) return false
        val driftX = upX - downX
        val driftY = upY - downY
        val slop = TAP_DRIFT_LIMIT_DP * metrics
        return driftX * driftX + driftY * driftY <= slop * slop
    }
}
