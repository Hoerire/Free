package io.github.hoerire.free.bubble

import android.content.Context
import io.github.hoerire.free.logic.BubbleLandingRules

/**
 * 气泡落点：新气泡出现位置的判定与运行位置的记录。
 *
 * 上一条气泡的浮动位置作为下一条气泡的落点，同一屏幕方向下直接复用；贴边状态不参与，
 * 没有可用的运行位置时读取落点存储里的默认位置。判定规则见 [BubbleLandingRules]。
 *
 * @param access 协调器提供的共享状态与动作入口。
 */
internal class BubbleCoordinatorLanding(
    private val context: Context,
    private val access: BubbleCoordinatorAccess,
) {
    private var runtimeX = 0
    private var runtimeY = 0
    private var runtimeDock = 0
    private var runtimeLandscape = false
    private var hasRuntimePosition = false

    private val placement: BubblePlacementStore get() = access.placement

    /**
     * 摆放新气泡。
     *
     * 「只通知」模式下强制浮动、不吸附边缘：贴边气泡在 show() 里不计时，
     * 而该气泡既不能点击也不能拖动，贴边后会成为无法收回的残留。
     */
    fun placeBubble(bubble: BubbleSurfaceView, item: BubbleItem) {
        val noticeOnly = access.noticeOnlyFor(item)
        val landscape = isLandscape()
        val landing =
            BubbleLandingRules.landing(
                hasRuntimePosition = hasRuntimePosition,
                sameOrientation = runtimeLandscape == landscape,
                freePositionRequired = item.suggestionId != null,
                noticeOnly = noticeOnly,
                runtimeX = runtimeX,
                runtimeY = runtimeY,
                runtimeDock = runtimeDock,
                persistedX = { placement.positionX(landscape) },
                persistedY = { placement.positionY(landscape) },
                persistedDock = { placement.dockEdge(landscape) },
            )
        if (landing.fromRuntime) {
            bubble.applyRuntimePosition(landing.x, landing.y, landing.dock)
        } else {
            bubble.applyPersistedPosition(landing.x, landing.y, landing.dock)
        }
    }

    /** 记录气泡当前的浮动位置，作为下一条气泡的落点。 */
    fun rememberPosition(bubble: BubbleSurfaceView) {
        // 贴边状态不参与「下一条气泡出现在哪里」，保留上一次的浮动坐标。
        if (bubble.isDocked()) return
        val bounds = runCatching { bubble.getWindowBounds() }.getOrNull() ?: return
        runtimeX = bounds.left
        runtimeY = bounds.top
        runtimeDock = bubble.getDockEdge()
        runtimeLandscape = isLandscape()
        hasRuntimePosition = true
    }

    /** 屏幕方向切换后旧方向的运行位置作废。 */
    fun forgetRuntimePosition() {
        hasRuntimePosition = false
    }

    private fun isLandscape(): Boolean =
        context.resources.configuration.orientation ==
            android.content.res.Configuration.ORIENTATION_LANDSCAPE
}
