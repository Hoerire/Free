package io.github.hoerire.free.logic

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import io.github.hoerire.free.logic.bubble.NotificationPreviewEntranceFrame
import io.github.hoerire.free.logic.bubble.NotificationPreviewMotion

/** 内容卡展开、收回的进度曲线：分段点、幅度与端点取值。 */
class NotificationPreviewMotionTest {
    private val panelAlpha = 0.8f
    private val startRadius = 3f
    private val panelRadius = 54f

    @Test
    fun entranceStartsAsInvisibleDot() {
        val frame = entrance(0f)
        assertEquals(0f, frame.farProgress, 0f)
        assertEquals(0f, frame.nearProgress, 0f)
        assertEquals(0f, frame.secondaryProgress, 0f)
        assertEquals(startRadius, frame.cornerRadiusPx, 0f)
        assertEquals(0f, frame.shapeProgress, 0f)
        assertEquals(1f, frame.scaleX, 0f)
        assertEquals(1f, frame.scaleY, 0f)
        assertEquals(0f, frame.alpha, 0f)
        assertEquals(0f, frame.childrenAlpha, 0f)
    }

    @Test
    fun entranceEndsAsRestingPanel() {
        val frame = entrance(1f)
        assertEquals(1f, frame.farProgress, 0f)
        assertEquals(1f, frame.nearProgress, 0f)
        assertEquals(1f, frame.secondaryProgress, 0f)
        assertEquals(panelRadius, frame.cornerRadiusPx, 0f)
        assertEquals(1f, frame.shapeProgress, 0f)
        assertEquals(1f, frame.scaleX, 1e-6f)
        assertEquals(1f, frame.scaleY, 1e-6f)
        assertEquals(panelAlpha, frame.alpha, 0f)
        assertEquals(1f, frame.childrenAlpha, 0f)
    }

    @Test
    fun nearEdgeLagsBehindFarEdge() {
        // 进度 0.1：远端已经离开锚点，近端尚未启动。
        val early = entrance(0.1f)
        assertTrue(early.farProgress > 0f)
        assertEquals(0f, early.nearProgress, 0f)
        // 进度 0.3：两边都在途中，近端落后于远端。
        val midway = entrance(0.3f)
        assertTrue(midway.nearProgress > 0f)
        assertTrue(midway.farProgress > midway.nearProgress)
    }

    @Test
    fun entranceFollowsItsFormulas() {
        val progress = 0.25f
        val frame = entrance(progress)
        val stretch = Math.sin(Math.PI * (progress * 1.12f).toDouble()).toFloat()
        assertEquals(easeOut(progress / 0.72f), frame.farProgress, 1e-6f)
        assertEquals(easeOut((progress - 0.16f) / 0.84f), frame.nearProgress, 1e-6f)
        assertEquals(easeOut(progress / 0.86f), frame.secondaryProgress, 1e-6f)
        assertEquals(3f + 51f * easeOut(progress / 0.82f), frame.cornerRadiusPx, 1e-4f)
        assertEquals(progress / 0.34f, frame.shapeProgress, 1e-6f)
        assertEquals(1f + 0.045f * stretch, frame.scaleX, 1e-6f)
        assertEquals(1f - 0.035f * stretch, frame.scaleY, 1e-6f)
        assertEquals(panelAlpha * (progress / 0.38f), frame.alpha, 1e-6f)
        assertEquals((progress - 0.2f) / 0.58f, frame.childrenAlpha, 1e-6f)
    }

    @Test
    fun stretchPeaksBeforeTheEndAndSettlesAtRest() {
        val peak = entrance(0.5f / 1.12f)
        assertEquals(1.045f, peak.scaleX, 1e-5f)
        assertEquals(0.965f, peak.scaleY, 1e-5f)
        val settled = entrance(1f / 1.12f)
        assertEquals(1f, settled.scaleX, 1e-5f)
        assertEquals(1f, settled.scaleY, 1e-5f)
    }

    @Test
    fun panelAlphaIsReachedBeforeChildrenFadeIn() {
        assertEquals(panelAlpha, entrance(0.38f).alpha, 1e-6f)
        assertEquals(0f, entrance(0.2f).childrenAlpha, 1e-6f)
        assertEquals(1f, entrance(0.78f).childrenAlpha, 1e-6f)
    }

    @Test
    fun collapseStartsFromTheCurrentState() {
        val frame = NotificationPreviewMotion.collapseFrame(0f, 54f, 3f, 0.4f, 0.1f)
        assertEquals(0f, frame.nearSuction, 0f)
        assertEquals(0f, frame.farSuction, 0f)
        assertEquals(0f, frame.secondarySuction, 0f)
        assertEquals(54f, frame.cornerRadiusPx, 0f)
        assertEquals(1f, frame.shapeProgress, 0f)
        assertEquals(1f, frame.scaleX, 0f)
        assertEquals(1f, frame.scaleY, 0f)
        assertEquals(0.4f, frame.alpha, 0f)
        assertEquals(0.1f, frame.childrenAlpha, 0f)
    }

    @Test
    fun collapseEndsAsVanishedDot() {
        val frame = NotificationPreviewMotion.collapseFrame(1f, 54f, 3f, 0.4f, 0.1f)
        assertEquals(1f, frame.nearSuction, 0f)
        assertEquals(1f, frame.farSuction, 0f)
        assertEquals(1f, frame.secondarySuction, 0f)
        assertEquals(3f, frame.cornerRadiusPx, 0f)
        assertEquals(0f, frame.shapeProgress, 0f)
        assertEquals(1f, frame.scaleX, 1e-6f)
        assertEquals(1f, frame.scaleY, 1e-6f)
        assertEquals(0f, frame.alpha, 1e-6f)
        assertEquals(0f, frame.childrenAlpha, 0f)
    }

    @Test
    fun collapseFollowsItsFormulas() {
        val progress = 0.25f
        val frame = NotificationPreviewMotion.collapseFrame(progress, 54f, 3f, 0.4f, 0.1f)
        val recoil = Math.sin(Math.PI * (progress * 1.15f).toDouble()).toFloat()
        val shape = Math.pow(progress.toDouble(), 1.12f.toDouble()).toFloat()
        assertEquals(NotificationPreviewMotion.easeInOut(progress / 0.60f), frame.nearSuction, 1e-6f)
        assertEquals(NotificationPreviewMotion.easeInOut((progress - 0.16f) / 0.84f), frame.farSuction, 1e-6f)
        assertEquals(NotificationPreviewMotion.easeInOut(progress), frame.secondarySuction, 1e-6f)
        assertEquals(54f + (3f - 54f) * shape, frame.cornerRadiusPx, 1e-4f)
        assertEquals(1f - progress / 0.32f, frame.shapeProgress, 1e-6f)
        assertEquals(1f - 0.04f * recoil, frame.scaleX, 1e-6f)
        assertEquals(1f + 0.05f * recoil, frame.scaleY, 1e-6f)
        assertEquals(0.4f * (1f - (progress - 0.18f) / 0.82f), frame.alpha, 1e-6f)
        assertEquals(0.1f * (1f - progress / 0.56f), frame.childrenAlpha, 1e-6f)
    }

    @Test
    fun recoilPeaksBeforeTheEndAndSettlesAtRest() {
        val peak = NotificationPreviewMotion.collapseFrame(0.5f / 1.15f, 54f, 3f, 0.4f, 0.1f)
        assertEquals(0.96f, peak.scaleX, 1e-5f)
        assertEquals(1.05f, peak.scaleY, 1e-5f)
        val settled = NotificationPreviewMotion.collapseFrame(1f / 1.15f, 54f, 3f, 0.4f, 0.1f)
        assertEquals(1f, settled.scaleX, 1e-5f)
        assertEquals(1f, settled.scaleY, 1e-5f)
    }

    @Test
    fun easingCurvesMatchTheirDefinitions() {
        assertEquals(0.875f, NotificationPreviewMotion.easeOutCubic(0.5f), 1e-6f)
        assertEquals(0f, NotificationPreviewMotion.easeOutCubic(0f), 0f)
        assertEquals(1f, NotificationPreviewMotion.easeOutCubic(1f), 0f)
        assertEquals(0.0625f, NotificationPreviewMotion.easeInOut(0.25f), 1e-6f)
        assertEquals(0.5f, NotificationPreviewMotion.easeInOut(0.5f), 1e-6f)
        assertEquals(0.9375f, NotificationPreviewMotion.easeInOut(0.75f), 1e-6f)
        assertEquals(0f, NotificationPreviewMotion.easeInOut(0f), 0f)
        assertEquals(1f, NotificationPreviewMotion.easeInOut(1f), 0f)
    }

    private fun entrance(progress: Float): NotificationPreviewEntranceFrame =
        NotificationPreviewMotion.entranceFrame(progress, panelAlpha, startRadius, panelRadius)

    /** 与被测实现无关写法相同的减速曲线，用作期望值。 */
    private fun easeOut(value: Float): Float {
        val unit = value.coerceIn(0f, 1f)
        return 1f - (1f - unit) * (1f - unit) * (1f - unit)
    }
}
