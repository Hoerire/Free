package io.github.hoerire.free.logic

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import io.github.hoerire.free.logic.bubble.NotificationPreviewWindowFrame
import io.github.hoerire.free.logic.bubble.NotificationPreviewTriangle
import io.github.hoerire.free.logic.bubble.NotificationPreviewAnchoredGeometry
import io.github.hoerire.free.logic.bubble.NotificationPreviewBounds
import io.github.hoerire.free.logic.bubble.NotificationPreviewPlacement

/** 内容卡贴着气泡展开、收回时的窗口边界与楔形裁剪。 */
class NotificationPreviewAnchoredGeometryTest {
    private val target = NotificationPreviewBounds(100, 200, 500, 400)
    private val anchorX = 200
    private val anchorY = 300

    @Test
    fun releasingStartsAtAnchorPoint() {
        assertEquals(
            NotificationPreviewWindowFrame(200, 300, 1, 1),
            frame(NotificationPreviewPlacement.SIDE_LEFT, far = 0f, near = 0f, secondary = 0f, releasing = true),
        )
    }

    @Test
    fun releasingEndsAtTarget() {
        assertEquals(
            NotificationPreviewWindowFrame(100, 200, 400, 200),
            frame(NotificationPreviewPlacement.SIDE_LEFT, far = 1f, near = 1f, secondary = 1f, releasing = true),
        )
    }

    @Test
    fun suctionStartsAtTargetAndEndsAtAnchor() {
        assertEquals(
            NotificationPreviewWindowFrame(100, 200, 400, 200),
            frame(NotificationPreviewPlacement.SIDE_LEFT, far = 0f, near = 0f, secondary = 0f, releasing = false),
        )
        assertEquals(
            NotificationPreviewWindowFrame(200, 300, 1, 1),
            frame(NotificationPreviewPlacement.SIDE_LEFT, far = 1f, near = 1f, secondary = 1f, releasing = false),
        )
    }

    @Test
    fun farEdgeIsTheEdgeAwayFromTheBubbleSide() {
        // 气泡在左：左边远、右边近。
        assertEquals(
            NotificationPreviewWindowFrame(100, 300, 100, 1),
            frame(NotificationPreviewPlacement.SIDE_LEFT, far = 1f, near = 0f, secondary = 0f, releasing = true),
        )
        assertEquals(
            NotificationPreviewWindowFrame(200, 300, 300, 1),
            frame(NotificationPreviewPlacement.SIDE_LEFT, far = 0f, near = 1f, secondary = 0f, releasing = true),
        )
        // 气泡在右：右边远、左边近。
        assertEquals(
            NotificationPreviewWindowFrame(200, 300, 300, 1),
            frame(NotificationPreviewPlacement.SIDE_RIGHT, far = 1f, near = 0f, secondary = 0f, releasing = true),
        )
        assertEquals(
            NotificationPreviewWindowFrame(100, 300, 100, 1),
            frame(NotificationPreviewPlacement.SIDE_RIGHT, far = 0f, near = 1f, secondary = 0f, releasing = true),
        )
    }

    @Test
    fun farEdgeIsVerticalWhenBubbleIsAboveOrBelow() {
        // 气泡在上：上边远、下边近。
        assertEquals(
            NotificationPreviewWindowFrame(200, 200, 1, 100),
            frame(NotificationPreviewPlacement.SIDE_ABOVE, far = 1f, near = 0f, secondary = 0f, releasing = true),
        )
        assertEquals(
            NotificationPreviewWindowFrame(200, 300, 1, 100),
            frame(NotificationPreviewPlacement.SIDE_ABOVE, far = 0f, near = 1f, secondary = 0f, releasing = true),
        )
        // 气泡在下：下边远、上边近。
        assertEquals(
            NotificationPreviewWindowFrame(200, 300, 1, 100),
            frame(NotificationPreviewPlacement.SIDE_BELOW, far = 1f, near = 0f, secondary = 0f, releasing = true),
        )
        assertEquals(
            NotificationPreviewWindowFrame(200, 200, 1, 100),
            frame(NotificationPreviewPlacement.SIDE_BELOW, far = 0f, near = 1f, secondary = 0f, releasing = true),
        )
    }

    @Test
    fun perpendicularEdgesFollowSecondaryProgress() {
        // 其余两边走完时上下边抵达落点，左右两边仍在锚点：窗口收成一条竖线。
        assertEquals(
            NotificationPreviewWindowFrame(200, 200, 1, 200),
            frame(NotificationPreviewPlacement.SIDE_LEFT, far = 0f, near = 0f, secondary = 1f, releasing = true),
        )
    }

    @Test
    fun halfwayProgressHalvesEveryEdgeDistance() {
        assertEquals(
            NotificationPreviewWindowFrame(150, 250, 200, 100),
            frame(NotificationPreviewPlacement.SIDE_LEFT, far = 0.5f, near = 0.5f, secondary = 0.5f, releasing = true),
        )
    }

    @Test
    fun suctionMovesOnlyTheDrivenEdge() {
        // 收回时只有下边走到一半：上边仍在落点，窗口高度缩短 50px。
        assertEquals(
            NotificationPreviewWindowFrame(100, 200, 400, 150),
            frame(NotificationPreviewPlacement.SIDE_BELOW, far = 0.5f, near = 0f, secondary = 0f, releasing = false),
        )
    }

    @Test
    fun morphTriangleFollowsAnchorSide() {
        val left = NotificationPreviewAnchoredGeometry.morphTriangle(400, 200, 0.5f, NotificationPreviewPlacement.SIDE_LEFT)
        assertEquals(NotificationPreviewTriangle(0f, 0f, 0f, 200f, 350f, 100f), left)
        val right = NotificationPreviewAnchoredGeometry.morphTriangle(400, 200, 0.5f, NotificationPreviewPlacement.SIDE_RIGHT)
        assertEquals(NotificationPreviewTriangle(400f, 0f, 400f, 200f, 50f, 100f), right)
        val above = NotificationPreviewAnchoredGeometry.morphTriangle(400, 200, 0.5f, NotificationPreviewPlacement.SIDE_ABOVE)
        assertEquals(NotificationPreviewTriangle(0f, 0f, 400f, 0f, 200f, 100f), above)
        val below = NotificationPreviewAnchoredGeometry.morphTriangle(400, 200, 0.5f, NotificationPreviewPlacement.SIDE_BELOW)
        assertEquals(NotificationPreviewTriangle(0f, 200f, 200f, 100f, 400f, 200f), below)
    }

    @Test
    fun morphTriangleStartsAsThinWedge() {
        val wedge = NotificationPreviewAnchoredGeometry.morphTriangle(400, 200, 0f, NotificationPreviewPlacement.SIDE_LEFT)
        assertEquals(NotificationPreviewTriangle(0f, 0f, 0f, 200f, 400f, 100f), wedge)
    }

    @Test
    fun morphIsSkippedOnceShapeSettlesOrSizeIsUnusable() {
        assertNull(
            NotificationPreviewAnchoredGeometry.morphTriangle(400, 200, 0.999f, NotificationPreviewPlacement.SIDE_LEFT),
        )
        assertNull(
            NotificationPreviewAnchoredGeometry.morphTriangle(1, 200, 0.5f, NotificationPreviewPlacement.SIDE_LEFT),
        )
        assertNull(
            NotificationPreviewAnchoredGeometry.morphTriangle(400, 1, 0.5f, NotificationPreviewPlacement.SIDE_LEFT),
        )
    }

    private fun frame(
        anchorSide: Int,
        far: Float,
        near: Float,
        secondary: Float,
        releasing: Boolean,
    ): NotificationPreviewWindowFrame =
        NotificationPreviewAnchoredGeometry.windowFrame(
            anchorX, anchorY, anchorSide, target, far, near, secondary, releasing,
        )
}
