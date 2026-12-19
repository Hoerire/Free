package io.github.hoerire.free.logic

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import io.github.hoerire.free.logic.bubble.NotificationPreviewBounds
import io.github.hoerire.free.logic.bubble.NotificationPreviewLanding
import io.github.hoerire.free.logic.bubble.NotificationPreviewPlacement

/** 内容卡落点求解的回归清单：候选顺序、完整候选的取舍，以及宿主读取按需求值。 */
class NotificationPreviewPlacementTest {
    /** 屏幕 1000 x 2400；状态栏 100、输入法 300、四周留白 10。 */
    private val safe = NotificationPreviewPlacement.safeArea(
        screen = NotificationPreviewBounds(0, 0, 1000, 2400),
        barLeftPx = 0, barTopPx = 100, barRightPx = 0, bottomInsetPx = 300, marginPx = 10,
    )

    @Test
    fun safeAreaDeductsBarsKeyboardAndMargin() {
        assertEquals(NotificationPreviewBounds(10, 110, 990, 2090), safe)
        assertEquals(
            NotificationPreviewBounds(60, 110, 950, 2310),
            NotificationPreviewPlacement.safeArea(
                screen = NotificationPreviewBounds(0, 0, 1000, 2400),
                barLeftPx = 50, barTopPx = 100, barRightPx = 40, bottomInsetPx = 80, marginPx = 10,
            ),
        )
    }

    @Test
    fun bubbleOnLeftHalfExpandsRightwardTopAligned() {
        // 并排：顶边与气泡对齐，间距为气泡高度的四分之一。
        val landing = resolve(NotificationPreviewBounds(100, 500, 200, 600))
        assertEquals(NotificationPreviewPlacement.SIDE_RIGHT, landing?.side)
        assertEquals(NotificationPreviewBounds(225, 500, 525, 600), landing?.bounds)
    }

    @Test
    fun bubbleOnRightHalfExpandsLeftward() {
        val landing = resolve(NotificationPreviewBounds(800, 500, 900, 600))
        assertEquals(NotificationPreviewPlacement.SIDE_LEFT, landing?.side)
        assertEquals(NotificationPreviewBounds(475, 500, 775, 600), landing?.bounds)
    }

    @Test
    fun abovePreferenceTriesAboveFirst() {
        val landing = resolve(
            NotificationPreviewBounds(100, 500, 200, 600),
            preference = NotificationPreviewPlacement.Preference.ABOVE,
        )
        assertEquals(NotificationPreviewPlacement.SIDE_ABOVE, landing?.side)
        // 上方以气泡为中心，左端不越过可显示区域。
        assertEquals(NotificationPreviewBounds(10, 375, 310, 475), landing?.bounds)
    }

    @Test
    fun belowPreferenceTriesBelowFirst() {
        val landing = resolve(
            NotificationPreviewBounds(100, 500, 200, 600),
            preference = NotificationPreviewPlacement.Preference.BELOW,
        )
        assertEquals(NotificationPreviewPlacement.SIDE_BELOW, landing?.side)
        assertEquals(NotificationPreviewBounds(10, 625, 310, 725), landing?.bounds)
    }

    @Test
    fun verticalCandidateIsCenteredOnBubble() {
        val landing = resolve(
            NotificationPreviewBounds(400, 500, 500, 600),
            preference = NotificationPreviewPlacement.Preference.ABOVE,
        )
        assertEquals(NotificationPreviewBounds(300, 375, 600, 475), landing?.bounds)
    }

    @Test
    fun preferredSideCrossingSafeTopFallsToOppositeSide() {
        val landing = resolve(
            NotificationPreviewBounds(400, 115, 500, 215),
            preference = NotificationPreviewPlacement.Preference.ABOVE,
        )
        assertEquals(NotificationPreviewPlacement.SIDE_BELOW, landing?.side)
        assertEquals(NotificationPreviewBounds(300, 240, 600, 340), landing?.bounds)
    }

    @Test
    fun preferredSideCrossingKeyboardFallsToOppositeSide() {
        val landing = resolve(
            NotificationPreviewBounds(400, 1950, 500, 2050),
            preference = NotificationPreviewPlacement.Preference.BELOW,
        )
        assertEquals(NotificationPreviewPlacement.SIDE_ABOVE, landing?.side)
        assertEquals(NotificationPreviewBounds(300, 1825, 600, 1925), landing?.bounds)
    }

    @Test
    fun narrowInwardSideFallsBackToVertical() {
        // 气泡偏左，右侧只剩 65px，不足最小宽度 80px；左侧同样放不下，改落在上方。
        val landing = resolve(NotificationPreviewBounds(10, 500, 900, 600))
        assertEquals(NotificationPreviewPlacement.SIDE_ABOVE, landing?.side)
        assertEquals(NotificationPreviewBounds(305, 375, 605, 475), landing?.bounds)
    }

    @Test
    fun sideBySideWidthIsLimitedByRoom() {
        val landing = resolve(NotificationPreviewBounds(10, 500, 700, 600))
        assertEquals(NotificationPreviewPlacement.SIDE_RIGHT, landing?.side)
        // 期望 300px，右侧只有 265px：右端停在可显示区域边缘，不越过。
        assertEquals(NotificationPreviewBounds(725, 500, 990, 600), landing?.bounds)
    }

    @Test
    fun fluidCloudBlocksCandidate() {
        val anchor = NotificationPreviewBounds(100, 500, 200, 600)
        val landing = resolve(anchor, cloud = NotificationPreviewBounds(225, 500, 600, 600))
        assertEquals(NotificationPreviewPlacement.SIDE_ABOVE, landing?.side)
        assertEquals(NotificationPreviewBounds(10, 375, 310, 475), landing?.bounds)
    }

    @Test
    fun fluidCloudAwayFromCandidateKeepsIt() {
        val anchor = NotificationPreviewBounds(100, 500, 200, 600)
        val landing = resolve(anchor, cloud = NotificationPreviewBounds(700, 450, 900, 650))
        assertEquals(NotificationPreviewPlacement.SIDE_RIGHT, landing?.side)
        assertEquals(NotificationPreviewBounds(225, 500, 525, 600), landing?.bounds)
    }

    @Test
    fun bubbleFillingSafeAreaHasNoLanding() {
        assertNull(resolve(NotificationPreviewBounds(10, 110, 990, 2090)))
    }

    @Test
    fun emptyAnchorSkipsEveryHostRead() {
        var reads = 0
        val landing = NotificationPreviewPlacement.resolve(
            anchor = NotificationPreviewBounds(5, 5, 5, 5),
            preference = NotificationPreviewPlacement.Preference.AUTO,
            minimumWidthPx = 80,
            safeArea = { reads++; safe },
            fluidCloud = { reads++; null },
            desiredWidthPx = { reads++; 300 },
        )
        assertNull(landing)
        assertEquals(0, reads)
    }

    @Test
    fun unavailableSafeAreaSkipsFluidCloudAndText() {
        var laterReads = 0
        assertNull(
            NotificationPreviewPlacement.resolve(
                anchor = NotificationPreviewBounds(100, 500, 200, 600),
                preference = NotificationPreviewPlacement.Preference.AUTO,
                minimumWidthPx = 80,
                safeArea = { null },
                fluidCloud = { laterReads++; null },
                desiredWidthPx = { laterReads++; 300 },
            ),
        )
        assertEquals(0, laterReads)
    }

    @Test
    fun emptySafeAreaSkipsFluidCloudAndText() {
        var laterReads = 0
        assertNull(
            NotificationPreviewPlacement.resolve(
                anchor = NotificationPreviewBounds(100, 500, 200, 600),
                preference = NotificationPreviewPlacement.Preference.AUTO,
                minimumWidthPx = 80,
                safeArea = { NotificationPreviewBounds(10, 110, 10, 110) },
                fluidCloud = { laterReads++; null },
                desiredWidthPx = { laterReads++; 300 },
            ),
        )
        assertEquals(0, laterReads)
    }

    @Test
    fun hostValuesAreReadOnceInOrder() {
        val order = mutableListOf<String>()
        NotificationPreviewPlacement.resolve(
            anchor = NotificationPreviewBounds(100, 500, 200, 600),
            preference = NotificationPreviewPlacement.Preference.AUTO,
            minimumWidthPx = 80,
            safeArea = { order.add("safe"); safe },
            fluidCloud = { order.add("cloud"); null },
            desiredWidthPx = { order.add("width"); 300 },
        )
        // 可显示区域在前，流体云与期望宽度各读取一次，四个候选共用结果。
        assertEquals(listOf("safe", "cloud", "width"), order)
    }

    @Test
    fun gapIsAQuarterOfBubbleHeightRounded() {
        // 高度 90：间距 22.5 四舍五入为 23。
        val landing = resolve(NotificationPreviewBounds(100, 500, 190, 590))
        assertEquals(NotificationPreviewBounds(213, 500, 513, 590), landing?.bounds)
    }

    private fun resolve(
        anchor: NotificationPreviewBounds,
        preference: NotificationPreviewPlacement.Preference = NotificationPreviewPlacement.Preference.AUTO,
        cloud: NotificationPreviewBounds? = null,
    ): NotificationPreviewLanding? =
        NotificationPreviewPlacement.resolve(
            anchor = anchor,
            preference = preference,
            minimumWidthPx = 80,
            safeArea = { safe },
            fluidCloud = { cloud },
            desiredWidthPx = { 300 },
        )
}
