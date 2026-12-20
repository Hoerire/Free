package io.github.hoerire.free.logic.ticker

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import io.github.hoerire.free.logic.ticker.PanelExpansionTracker
import io.github.hoerire.free.logic.ticker.StatusScrollDisplay
import io.github.hoerire.free.logic.ticker.StatusScrollDwell
import io.github.hoerire.free.logic.ticker.StatusScrollEdgeFade
import io.github.hoerire.free.logic.ticker.StatusScrollFilter
import io.github.hoerire.free.logic.ticker.StatusScrollForeground
import io.github.hoerire.free.logic.ticker.StatusScrollFrameStats
import io.github.hoerire.free.logic.ticker.StatusScrollGeometry
import io.github.hoerire.free.logic.ticker.StatusScrollMotion
import io.github.hoerire.free.logic.ticker.StatusScrollTextLayout
import io.github.hoerire.free.logic.ticker.StatusScrollWidthTable
import io.github.hoerire.free.logic.ticker.TickerAdmission
import io.github.hoerire.free.logic.ticker.TickerHandoff
import io.github.hoerire.free.logic.ticker.TickerHandoff.Finished
import io.github.hoerire.free.logic.ticker.TickerHandoff.Located
import io.github.hoerire.free.logic.ticker.TickerHandoff.Stop
import io.github.hoerire.free.logic.ticker.TickerPanelRules
import io.github.hoerire.free.logic.ticker.TickerPanelSkipLatch
import io.github.hoerire.free.logic.ticker.TickerRoundGuard
import io.github.hoerire.free.logic.ticker.TickerScanPolicy

// ==== 来源：logic/PanelExpansionTrackerTest.kt ====
class PanelExpansionTrackerTest {
    @Test
    fun `下拉比例一大于零就视为展开`() {
        val tracker = PanelExpansionTracker()
        assertTrue(tracker.onFraction(0.02f))
        assertTrue(tracker.expanded)
        // 同一帧重复上报不再翻转
        assertFalse(tracker.onFraction(0.4f))
    }

    @Test
    fun `fraction 回到零不直接判定收起`() {
        val tracker = PanelExpansionTracker()
        tracker.onFraction(1f)
        // 手指在拖动起点可能短暂读到 0，不能因此放滚动条出来。
        assertFalse(tracker.onFraction(0f))
        assertTrue(tracker.expanded)
        assertTrue(tracker.onExpanded(false))
        assertFalse(tracker.expanded)
    }

    @Test
    fun `收起时清掉残留比例`() {
        val tracker = PanelExpansionTracker()
        tracker.onFraction(1f)
        // 只清状态不清比例，下一次 onExpanded(true) 前的旧值会误导后续判断。
        tracker.onExpanded(false)
        assertFalse(tracker.expanded)
        assertTrue(tracker.onFraction(0.2f))
        assertTrue(tracker.expanded)
    }

    @Test
    fun `非法比例不会翻转状态`() {
        val tracker = PanelExpansionTracker()
        assertFalse(tracker.onFraction(Float.NaN))
        assertFalse(tracker.onFraction(Float.NEGATIVE_INFINITY))
        assertFalse(tracker.onFraction(-3f))
        assertFalse(tracker.expanded)
    }

    @Test
    fun `收起判定可以重复上报`() {
        val tracker = PanelExpansionTracker()
        assertTrue(tracker.onExpanded(true))
        assertFalse(tracker.onExpanded(true))
        assertTrue(tracker.onExpanded(false))
        assertFalse(tracker.onExpanded(false))
    }
}

// ==== 来源：logic/StatusScrollDisplayTest.kt ====
class StatusScrollDisplayTest {
    @Test
    fun panelBlocksDisplayWhenSuspendedOrExpanded() {
        assertFalse(StatusScrollDisplay.isPanelBlocked(suspended = false, panelExpanded = false))
        assertTrue(StatusScrollDisplay.isPanelBlocked(suspended = true, panelExpanded = false))
        assertTrue(StatusScrollDisplay.isPanelBlocked(suspended = false, panelExpanded = true))
    }

    @Test
    fun scrollRunsOnlyWithTextOutsideThePanel() {
        assertEquals(
            StatusScrollDisplay.Start.RUN,
            StatusScrollDisplay.startVerdict(hasText = true, textEmpty = false, panelBlocked = false, textNeedsScroll = { true }),
        )
        assertEquals(
            StatusScrollDisplay.Start.STOP_WITH_DWELL,
            StatusScrollDisplay.startVerdict(hasText = true, textEmpty = false, panelBlocked = false, textNeedsScroll = { false }),
        )
        assertEquals(
            StatusScrollDisplay.Start.STOP,
            StatusScrollDisplay.startVerdict(hasText = true, textEmpty = false, panelBlocked = true, textNeedsScroll = { true }),
        )
        assertEquals(
            StatusScrollDisplay.Start.STOP,
            StatusScrollDisplay.startVerdict(hasText = false, textEmpty = false, panelBlocked = false, textNeedsScroll = { true }),
        )
        assertEquals(
            StatusScrollDisplay.Start.STOP,
            StatusScrollDisplay.startVerdict(hasText = true, textEmpty = true, panelBlocked = false, textNeedsScroll = { true }),
        )
    }

    @Test
    fun hostStateIsNotReadWhenThereIsNothingToScroll() {
        var scrollChecks = 0
        val verdict =
            StatusScrollDisplay.startVerdict(
                hasText = true,
                textEmpty = false,
                panelBlocked = true,
                textNeedsScroll = { scrollChecks++; true },
            )
        assertEquals(StatusScrollDisplay.Start.STOP, verdict)
        // 被面板挡住时不读取流体云等宿主状态。
        assertEquals(0, scrollChecks)
    }

    @Test
    fun abortedStartStillDwellsForShortText() {
        assertTrue(StatusScrollDisplay.needsShortDwellAfterStart(scrollActive = false, hasText = true))
        assertFalse(StatusScrollDisplay.needsShortDwellAfterStart(scrollActive = true, hasText = true))
        assertFalse(StatusScrollDisplay.needsShortDwellAfterStart(scrollActive = false, hasText = false))
    }

    @Test
    fun hiddenPeersAreRestoredOnlyWhileIdleOutsideThePanel() {
        assertTrue(
            StatusScrollDisplay.shouldRestoreHiddenPeers(hasText = false, panelSuspended = false, panelExpanded = false, hasHiddenPeers = true),
        )
        assertFalse(
            StatusScrollDisplay.shouldRestoreHiddenPeers(hasText = true, panelSuspended = false, panelExpanded = false, hasHiddenPeers = true),
        )
        assertFalse(
            StatusScrollDisplay.shouldRestoreHiddenPeers(hasText = false, panelSuspended = true, panelExpanded = false, hasHiddenPeers = true),
        )
        assertFalse(
            StatusScrollDisplay.shouldRestoreHiddenPeers(hasText = false, panelSuspended = false, panelExpanded = true, hasHiddenPeers = true),
        )
        assertFalse(
            StatusScrollDisplay.shouldRestoreHiddenPeers(hasText = false, panelSuspended = false, panelExpanded = false, hasHiddenPeers = false),
        )
    }
}

// ==== 来源：logic/StatusScrollDwellTest.kt ====
class StatusScrollDwellTest {
    @Test
    fun shortDwellFollowsTheSettingRange() {
        assertEquals(5_000L, StatusScrollDwell.shortDwellMillis(5))
        assertEquals(1_000L, StatusScrollDwell.shortDwellMillis(0))
        assertEquals(15_000L, StatusScrollDwell.shortDwellMillis(99))
    }

    @Test
    fun scrollingStartsWhenTheFadeInEnds() {
        // 起滚落在淡入中途会与挂载、隐藏邻居挤在同一帧；淡入结束后再留一段静止则像掉帧。
        assertEquals(StatusScrollDwell.FADE_IN_MS, StatusScrollDwell.SCROLL_START_DELAY_MS)
    }

    @Test
    fun earlyRemovalIsDeferredWhileTheScreenIsInteractive() {
        assertTrue(StatusScrollDwell.shouldDeferRemoval(force = false, hasText = true, elapsedMs = 0L, screenInteractive = { true }))
        assertTrue(StatusScrollDwell.shouldDeferRemoval(force = false, hasText = true, elapsedMs = 1_499L, screenInteractive = { true }))
        assertEquals(1_000L, StatusScrollDwell.deferredDelayMs(500L))
    }

    @Test
    fun screenStateIsReadOnlyWhenTheOtherConditionsHold() {
        var screenReads = 0
        val probe = { screenReads++; false }
        // 强制移除、没有文字、已过守护时长：都不需要读取屏幕状态。
        StatusScrollDwell.shouldDeferRemoval(force = true, hasText = true, elapsedMs = 0L, screenInteractive = probe)
        StatusScrollDwell.shouldDeferRemoval(force = false, hasText = false, elapsedMs = 0L, screenInteractive = probe)
        StatusScrollDwell.shouldDeferRemoval(force = false, hasText = true, elapsedMs = 1_500L, screenInteractive = probe)
        assertEquals(0, screenReads)
        StatusScrollDwell.shouldDeferRemoval(force = false, hasText = true, elapsedMs = 0L, screenInteractive = probe)
        assertEquals(1, screenReads)
    }

    @Test
    fun removalIsNotDeferredWhenGuardDoesNotApply() {
        assertFalse(StatusScrollDwell.shouldDeferRemoval(force = true, hasText = true, elapsedMs = 0L, screenInteractive = { true }))
        assertFalse(StatusScrollDwell.shouldDeferRemoval(force = false, hasText = false, elapsedMs = 0L, screenInteractive = { true }))
        assertFalse(StatusScrollDwell.shouldDeferRemoval(force = false, hasText = true, elapsedMs = 1_500L, screenInteractive = { true }))
        assertFalse(StatusScrollDwell.shouldDeferRemoval(force = false, hasText = true, elapsedMs = -1L, screenInteractive = { true }))
        // 息屏时的清理必须照常执行。
        assertFalse(StatusScrollDwell.shouldDeferRemoval(force = false, hasText = true, elapsedMs = 0L, screenInteractive = { false }))
    }
}

// ==== 来源：logic/StatusScrollEdgeFadeTest.kt ====
class StatusScrollEdgeFadeTest {
    private val clipWidth = 300f
    private val maxFade = 30f

    @Test
    fun shortTextNeverFades() {
        assertNull(StatusScrollEdgeFade.widths(needsScroll = false, fullWidth = 200f, offsetX = 0f, clipWidth = clipWidth, maxFade = maxFade))
    }

    @Test
    fun longTextFadesOnTheRightBeforeScrollingStarts() {
        val widths = StatusScrollEdgeFade.widths(needsScroll = true, fullWidth = 1000f, offsetX = 0f, clipWidth = clipWidth, maxFade = maxFade)
        assertNotNull(widths)
        assertEquals(0f, widths!!.left, 0f)
        assertEquals(maxFade, widths.right, 0f)
    }

    @Test
    fun leftFadeAppearsOnceTextHasScrolledOut() {
        val widths = StatusScrollEdgeFade.widths(needsScroll = true, fullWidth = 1000f, offsetX = -1f, clipWidth = clipWidth, maxFade = maxFade)
        assertEquals(maxFade, widths!!.left, 0f)
        assertEquals(maxFade, widths.right, 0f)
    }

    @Test
    fun rightFadeDisappearsWhenTheTailIsInsideTheViewport() {
        // 尾部恰好不再伸出右界时右端不渐隐；已经滚出一段，左端仍然渐隐。
        val atEdge = StatusScrollEdgeFade.widths(needsScroll = true, fullWidth = 1000f, offsetX = -700f, clipWidth = clipWidth, maxFade = maxFade)
        assertEquals(0f, atEdge!!.right, 0f)
        assertEquals(maxFade, atEdge.left, 0f)
        val beyond = StatusScrollEdgeFade.widths(needsScroll = true, fullWidth = 1000f, offsetX = -699f, clipWidth = clipWidth, maxFade = maxFade)
        assertEquals(maxFade, beyond!!.right, 0f)
    }

    @Test
    fun unmeasuredLongTextKeepsTheRightFade() {
        val widths = StatusScrollEdgeFade.widths(needsScroll = true, fullWidth = Float.MAX_VALUE, offsetX = -900f, clipWidth = clipWidth, maxFade = maxFade)
        assertEquals(maxFade, widths!!.left, 0f)
        assertEquals(maxFade, widths.right, 0f)
    }

    @Test
    fun shaderIsReusedWithinTolerance() {
        val current = StatusScrollEdgeFade.Signature(viewWidth = 300, left = 0f, right = 30f, color = -1)
        assertTrue(StatusScrollEdgeFade.canReuseShader(current, current))
        val near = StatusScrollEdgeFade.Signature(viewWidth = 300, left = 0f, right = 35.9f, color = -1)
        assertTrue(StatusScrollEdgeFade.canReuseShader(near, current))
        val far = StatusScrollEdgeFade.Signature(viewWidth = 300, left = 0f, right = 36.1f, color = -1)
        assertFalse(StatusScrollEdgeFade.canReuseShader(far, current))
        assertFalse(StatusScrollEdgeFade.canReuseShader(current.copy(color = -16777216), current))
        assertFalse(StatusScrollEdgeFade.canReuseShader(current.copy(viewWidth = 301), current))
        assertFalse(StatusScrollEdgeFade.canReuseShader(null, current))
    }
}

// ==== 来源：logic/StatusScrollFilterTest.kt ====
class StatusScrollFilterTest {

    private val excluded = listOf("com.tencent.mm", "com.example.notes#999")

    @Test
    fun listedMainAppIsFiltered() {
        assertFalse(StatusScrollFilter.accepts(excluded, "com.tencent.mm"))
    }

    @Test
    fun unlistedAppStillScrolls() {
        assertTrue(StatusScrollFilter.accepts(excluded, "com.tencent.mobileqq"))
    }

    @Test
    fun emptyListFiltersNothing() {
        assertTrue(StatusScrollFilter.accepts(emptyList(), "com.tencent.mm"))
    }

    /** 分身靠 `包名#userId` 单独列出：排除分身不影响主应用。 */
    @Test
    fun listedCloneIsFiltered() {
        assertFalse(StatusScrollFilter.accepts(excluded, "com.example.notes#999"))
    }

    @Test
    fun otherCloneOfListedCloneStillScrolls() {
        assertTrue(StatusScrollFilter.accepts(excluded, "com.example.notes#998"))
    }

    /** 主应用与分身同包名：排除主应用不会连带挡掉分身。 */
    @Test
    fun listedMainDoesNotFilterItsClone() {
        assertTrue(StatusScrollFilter.accepts(excluded, "com.tencent.mm#999"))
    }

    @Test
    fun listedCloneDoesNotFilterItsMain() {
        assertTrue(StatusScrollFilter.accepts(excluded, "com.example.notes"))
    }
}

// ==== 来源：logic/StatusScrollForegroundTest.kt ====
class StatusScrollForegroundTest {
    private val white = -1
    private val black = -0x1000000

    @Test
    fun clockColorWinsAndLaterSourcesAreNotRead() {
        var barReads = 0
        var nightReads = 0
        val color =
            StatusScrollForeground.resolve(
                clockColor = { 0xFF123456.toInt() },
                styleColor = white,
                statusBarIconColor = { barReads++; black },
                nightMode = { nightReads++; true },
            )
        assertEquals(0xFF123456.toInt(), color)
        assertEquals(0, barReads)
        assertEquals(0, nightReads)
    }

    @Test
    fun transparentClockColorFallsBackToLastSyncedStyle() {
        val color =
            StatusScrollForeground.resolve(
                clockColor = { 0x00123456 },
                styleColor = white,
                statusBarIconColor = { black },
                nightMode = { true },
            )
        assertEquals(white, color)
    }

    @Test
    fun statusBarIconColorIsReadOnlyWhenClockAndStyleAreMissing() {
        var barReads = 0
        val color =
            StatusScrollForeground.resolve(
                clockColor = { null },
                styleColor = StatusScrollForeground.UNSET,
                statusBarIconColor = { barReads++; 0xFFABCDEF.toInt() },
                nightMode = { true },
            )
        assertEquals(0xFFABCDEF.toInt(), color)
        assertEquals(1, barReads)
    }

    @Test
    fun nightModeIsOnlyAGuessWhenEverySourceIsMissing() {
        val day =
            StatusScrollForeground.resolve(
                clockColor = { null },
                styleColor = StatusScrollForeground.UNSET,
                statusBarIconColor = { StatusScrollForeground.UNSET },
                nightMode = { false },
            )
        val night =
            StatusScrollForeground.resolve(
                clockColor = { null },
                styleColor = StatusScrollForeground.UNSET,
                statusBarIconColor = { StatusScrollForeground.UNSET },
                nightMode = { true },
            )
        assertEquals(black, day)
        assertEquals(white, night)
    }

    @Test
    fun hasAlphaRejectsOnlyFullyTransparentColors() {
        assertFalse(StatusScrollForeground.hasAlpha(0x00FFFFFF))
        assertTrue(StatusScrollForeground.hasAlpha(0x01000000))
        assertTrue(StatusScrollForeground.hasAlpha(white))
    }
}

// ==== 来源：logic/StatusScrollGeometryTest.kt ====
class StatusScrollGeometryTest {
    @Test
    fun rowHeightMatchesTheClockWhenKnown() {
        assertEquals(30, StatusScrollGeometry.rowHeightForClock(clockHeight = 30, statusBarHeight = 40, minRow = 18))
        // 不超过状态栏高度，也不低于最小行高。
        assertEquals(40, StatusScrollGeometry.rowHeightForClock(clockHeight = 60, statusBarHeight = 40, minRow = 18))
        assertEquals(18, StatusScrollGeometry.rowHeightForClock(clockHeight = 5, statusBarHeight = 40, minRow = 18))
    }

    @Test
    fun rowHeightFallsBackToHostThenClockThenStatusBar() {
        assertEquals(36, StatusScrollGeometry.rowHeightForHost(hostHeight = 36, clockViewHeight = 28, statusBarHeight = 40, minRow = 18))
        assertEquals(28, StatusScrollGeometry.rowHeightForHost(hostHeight = 0, clockViewHeight = 28, statusBarHeight = 40, minRow = 18))
        assertEquals(40, StatusScrollGeometry.rowHeightForHost(hostHeight = 0, clockViewHeight = 0, statusBarHeight = 40, minRow = 18))
        assertEquals(40, StatusScrollGeometry.rowHeightForHost(hostHeight = 100, clockViewHeight = 28, statusBarHeight = 40, minRow = 18))
    }

    @Test
    fun rowTopAlignsWithTheClockCenter() {
        assertEquals(15, StatusScrollGeometry.centeredTop(height = 20, clockTop = 10, clockHeight = 30, hostHeight = 60, centerBias = 4))
        // 对齐后越出宿主时退到宿主内居中。
        assertEquals(24, StatusScrollGeometry.centeredTop(height = 20, clockTop = 0, clockHeight = 10, hostHeight = 60, centerBias = 4))
        // 没有时钟几何：宿主内居中；宿主还没有高度时取固定落点。
        assertEquals(24, StatusScrollGeometry.centeredTop(height = 20, clockTop = -1, clockHeight = 0, hostHeight = 60, centerBias = 4))
        assertEquals(4, StatusScrollGeometry.centeredTop(height = 20, clockTop = -1, clockHeight = 0, hostHeight = 0, centerBias = 4))
    }

    @Test
    fun hostGeometryNeedsItsOwnThresholdPerAxis() {
        assertTrue(StatusScrollGeometry.hostGeometryChanged(width = 524, height = 100, lastWidth = 500, lastHeight = 100, minWidthChange = 24, minHeightChange = 8))
        assertFalse(StatusScrollGeometry.hostGeometryChanged(width = 523, height = 100, lastWidth = 500, lastHeight = 100, minWidthChange = 24, minHeightChange = 8))
        assertTrue(StatusScrollGeometry.hostGeometryChanged(width = 500, height = 108, lastWidth = 500, lastHeight = 100, minWidthChange = 24, minHeightChange = 8))
        assertFalse(StatusScrollGeometry.hostGeometryChanged(width = 500, height = 107, lastWidth = 500, lastHeight = 100, minWidthChange = 24, minHeightChange = 8))
    }

    @Test
    fun onlyAFullyVisibleClockIsCapturable() {
        assertTrue(StatusScrollGeometry.isClockCapturable(visible = true, translationY = 0f, alpha = 1f, height = 30))
        assertFalse(StatusScrollGeometry.isClockCapturable(visible = false, translationY = 0f, alpha = 1f, height = 30))
        assertFalse(StatusScrollGeometry.isClockCapturable(visible = true, translationY = -4f, alpha = 1f, height = 30))
        assertFalse(StatusScrollGeometry.isClockCapturable(visible = true, translationY = 0f, alpha = 0.98f, height = 30))
        assertFalse(StatusScrollGeometry.isClockCapturable(visible = true, translationY = 0f, alpha = 1f, height = 0))
    }

    @Test
    fun clockTextSizeIsClampedForTheTicker() {
        assertEquals(12f, StatusScrollGeometry.clampTextSize(20f, 9f, 12f), 0f)
        assertEquals(9f, StatusScrollGeometry.clampTextSize(6f, 9f, 12f), 0f)
        assertEquals(10.5f, StatusScrollGeometry.clampTextSize(10.5f, 9f, 12f), 0f)
    }

    @Test
    fun peerIsVisibleOnlyWithEnoughAlpha() {
        assertTrue(StatusScrollGeometry.isPeerVisible(visible = true, alpha = 0.02f))
        assertFalse(StatusScrollGeometry.isPeerVisible(visible = true, alpha = 0.01f))
        assertFalse(StatusScrollGeometry.isPeerVisible(visible = false, alpha = 1f))
    }

    @Test
    fun iconFillsTheLongestEdgeAndStaysCentered() {
        val wide = StatusScrollGeometry.fitIcon(intrinsicWidth = 144, intrinsicHeight = 72, size = 72)
        assertEquals(72, wide.width)
        assertEquals(36, wide.height)
        assertEquals(0, wide.left)
        assertEquals(18, wide.top)
        assertEquals(36 * StatusScrollGeometry.ICON_CORNER_RATIO, wide.cornerRadius, 0.0001f)

        val tall = StatusScrollGeometry.fitIcon(intrinsicWidth = 50, intrinsicHeight = 100, size = 72)
        assertEquals(36, tall.width)
        assertEquals(72, tall.height)
        assertEquals(18, tall.left)
        assertEquals(0, tall.top)

        val noSize = StatusScrollGeometry.fitIcon(intrinsicWidth = 0, intrinsicHeight = -1, size = 72)
        assertEquals(72, noSize.width)
        assertEquals(72, noSize.height)
        assertEquals(0, noSize.left)
    }
}

// ==== 来源：logic/StatusScrollMotionTest.kt ====
class StatusScrollMotionTest {
    @Test
    fun unfinishedLazyWidthNeverSettlesARound() {
        val settle =
            StatusScrollMotion.settle(
                advancedOffset = -5000f,
                totalWidth = null,
                completedRounds = 0,
                displayRounds = 1,
            )
        assertEquals(-5000f, settle.offset, 0f)
        assertEquals(0, settle.completedRounds)
        assertFalse(settle.finished)
    }

    @Test
    fun roundSettlesOnlyOnceTailPassesViewportEdge() {
        val before =
            StatusScrollMotion.settle(-999f, 1000f, completedRounds = 0, displayRounds = 2)
        assertEquals(-999f, before.offset, 0f)
        assertEquals(0, before.completedRounds)
        assertFalse(before.finished)

        val complete =
            StatusScrollMotion.settle(-1000f, 1000f, completedRounds = 0, displayRounds = 2)
        // 还要再滚一轮：位移回到起点。
        assertEquals(0f, complete.offset, 0f)
        assertEquals(1, complete.completedRounds)
        assertFalse(complete.finished)
    }

    @Test
    fun lastRoundIsFinishedWithoutRestarting() {
        val settle =
            StatusScrollMotion.settle(-1000f, 1000f, completedRounds = 1, displayRounds = 2)
        assertTrue(settle.finished)
        assertEquals(2, settle.completedRounds)
        assertEquals(-1000f, settle.offset, 0f)
    }

    @Test
    fun limitToCurrentRoundOnlyLowersTheRoundCount() {
        assertEquals(1, StatusScrollMotion.limitToCurrentRound(displayRounds = 3, completedRounds = 0))
        assertEquals(3, StatusScrollMotion.limitToCurrentRound(displayRounds = 5, completedRounds = 2))
        assertEquals(1, StatusScrollMotion.limitToCurrentRound(displayRounds = 1, completedRounds = 0))
    }

    @Test
    fun frameDiagnosticsUseTheirOwnThresholds() {
        assertFalse(StatusScrollMotion.isSlowFrame(29L))
        assertTrue(StatusScrollMotion.isSlowFrame(30L))
        assertFalse(StatusScrollMotion.isStall(80L))
        assertTrue(StatusScrollMotion.isStall(81L))
    }

    @Test
    fun frameStatsSummarizeOneScrollRound() {
        val stats = StatusScrollFrameStats()
        stats.record(16L)
        stats.record(20L)
        stats.record(21L)
        stats.record(100L)
        assertEquals(4, stats.count)
        assertEquals(39L, stats.averageMs())
        assertEquals(100L, stats.maxFrameMs)
        // 超过 20ms 的帧计入 over20，恰好 20ms 的不计。
        assertEquals(2, stats.overBudgetFrames)
        stats.reset()
        assertEquals(0, stats.count)
        assertEquals(0L, stats.maxFrameMs)
        assertEquals(0, stats.overBudgetFrames)
    }
}

// ==== 来源：logic/StatusScrollTextLayoutTest.kt ====
class StatusScrollTextLayoutTest {
    @Test
    fun lazyMeasurementStartsAtTwoHundredFiftySixChars() {
        assertFalse(StatusScrollTextLayout.usesLazyWidth(255))
        assertTrue(StatusScrollTextLayout.usesLazyWidth(256))
    }

    @Test
    fun contentWidthDropsPaddingAndIconSlot() {
        assertEquals(474, StatusScrollTextLayout.contentWidth(500, 6, 20))
        // 扣除后不足 1 时取 1。
        assertEquals(1, StatusScrollTextLayout.contentWidth(10, 20, 5))
    }

    @Test
    fun baselineCentersGlyphsVertically() {
        assertEquals(23f, StatusScrollTextLayout.baselineY(40, -10f, 4f), 0.001f)
    }

    @Test
    fun surrogateSafeRangeKeepsPairsWhole() {
        val text = "a\uD83D\uDE00b"
        // 起点落在低代理上：向前并入它的高代理。
        assertEquals(1..3, StatusScrollTextLayout.surrogateSafeRange(text, 2, 4))
        // 末字符是高代理：向后并入它的低代理。
        assertEquals(0..2, StatusScrollTextLayout.surrogateSafeRange(text, 0, 2))
        // 边界已经落在代理对之外时不变。
        assertEquals(0..0, StatusScrollTextLayout.surrogateSafeRange(text, 0, 1))
        assertEquals(3..3, StatusScrollTextLayout.surrogateSafeRange(text, 3, 4))
    }

    @Test
    fun widthTableMeasuresChunkByChunkUntilCovered() {
        val table = StatusScrollWidthTable(600)
        // 至少量完第一块，才能判断「要不要滚」。
        assertEquals(256, table.pendingCountFor(0f))
        table.appendChunk(FloatArray(256) { 1f })
        assertEquals(256, table.indexed)
        assertEquals(256f, table.coveredWidth, 0f)
        assertEquals(0, table.pendingCountFor(100f))
        assertEquals(256, table.pendingCountFor(256.5f))
        table.appendChunk(FloatArray(256) { 1f })
        assertEquals(512, table.indexed)
        // 最后一块只量剩余的字符。
        assertEquals(88, table.pendingCountFor(10_000f))
        table.appendChunk(FloatArray(88) { 1f })
        assertTrue(table.isComplete)
        assertEquals(600f, table.coveredWidth, 0f)
        assertEquals(600f, table.widths()[600], 0f)
        assertEquals(0, table.pendingCountFor(Float.MAX_VALUE))
    }

    @Test
    fun widthTableSumsFractionalWidthsInOrder() {
        val table = StatusScrollWidthTable(3)
        table.appendChunk(floatArrayOf(0.5f, 0.25f))
        table.appendChunk(floatArrayOf(2f))
        assertEquals(0.75f, table.widths()[2], 0f)
        assertEquals(2.75f, table.coveredWidth, 0f)
    }

    @Test
    fun widthTableOfEmptyTextHasNothingToMeasure() {
        val table = StatusScrollWidthTable(0)
        assertEquals(0, table.pendingCountFor(1f))
        assertTrue(table.isComplete)
        assertEquals(0f, table.coveredWidth, 0f)
    }
}

// ==== 来源：logic/TickerAdmissionTest.kt ====
/** 滚动通知准入判定的用例：常驻标志、去重输入、正在滚动时的处置与入场筛查的读取顺序。 */
class TickerAdmissionTest {

    // ---- 常驻通知 ----

    @Test
    fun flagValuesMatchFrameworkNotificationFlags() {
        assertEquals(0x00000020, TickerAdmission.FLAG_NO_CLEAR)
        assertEquals(0x00000040, TickerAdmission.FLAG_FOREGROUND_SERVICE)
    }

    @Test
    fun ongoingNotificationIsPersistentWithoutReadingFlags() {
        var flagReads = 0
        val persistent = TickerAdmission.isPersistent(isOngoing = true, flags = { flagReads++; 0 })
        assertTrue(persistent)
        assertEquals(0, flagReads)
    }

    @Test
    fun noClearOrForegroundServiceFlagIsPersistent() {
        assertTrue(TickerAdmission.isPersistent(isOngoing = false, flags = { TickerAdmission.FLAG_NO_CLEAR }))
        assertTrue(
            TickerAdmission.isPersistent(isOngoing = false, flags = { TickerAdmission.FLAG_FOREGROUND_SERVICE }),
        )
        assertTrue(
            TickerAdmission.isPersistent(
                isOngoing = false,
                flags = { 0x10 or TickerAdmission.FLAG_FOREGROUND_SERVICE },
            ),
        )
    }

    @Test
    fun otherFlagsAreNotPersistent() {
        assertFalse(TickerAdmission.isPersistent(isOngoing = false, flags = { 0 }))
        assertFalse(TickerAdmission.isPersistent(isOngoing = false, flags = { 0x10 }))
    }

    // ---- 去重输入 ----

    @Test
    fun onlyPersistentOrMusicNotificationsNeedRepeatGate() {
        assertFalse(TickerAdmission.needsRepeatGate(persistent = false, music = false))
        assertTrue(TickerAdmission.needsRepeatGate(persistent = true, music = false))
        assertTrue(TickerAdmission.needsRepeatGate(persistent = false, music = true))
    }

    @Test
    fun repeatKeyPrefersNotificationKey() {
        assertEquals("key", TickerAdmission.repeatKey("key", "com.example.app", 7))
        assertEquals("com.example.app#7", TickerAdmission.repeatKey(null, "com.example.app", 7))
    }

    @Test
    fun musicContentKeyJoinsTrimmedTitleAndBody() {
        assertEquals(
            "标题\u0000正文",
            TickerAdmission.musicContentKey(music = true, title = " 标题 ", body = " 正文 "),
        )
        assertEquals("", TickerAdmission.musicContentKey(music = false, title = "标题", body = "正文"))
    }

    // ---- 正在滚动时到达 ----

    @Test
    fun updateOfSameNotificationIsDropped() {
        assertEquals(
            TickerAdmission.WhileShowing.DROP,
            TickerAdmission.whileShowing(notificationKey = "a", tickingKey = "a", music = false),
        )
    }

    @Test
    fun sameKeyMusicIsQueuedBecauseTrackChanged() {
        assertEquals(
            TickerAdmission.WhileShowing.QUEUE,
            TickerAdmission.whileShowing(notificationKey = "a", tickingKey = "a", music = true),
        )
    }

    @Test
    fun differentOrMissingKeyIsQueued() {
        assertEquals(
            TickerAdmission.WhileShowing.QUEUE,
            TickerAdmission.whileShowing(notificationKey = "b", tickingKey = "a", music = false),
        )
        assertEquals(
            TickerAdmission.WhileShowing.QUEUE,
            TickerAdmission.whileShowing(notificationKey = null, tickingKey = null, music = false),
        )
    }

    // ---- 入场筛查 ----

    /** 记录每一项读取发生的次数与先后，用来断言筛查顺序。 */
    private class Reads {
        val order = mutableListOf<String>()
    }

    private fun screen(
        active: Boolean = true,
        expanded: Boolean = false,
        packageName: String? = "com.example.app",
        excludedKey: String? = null,
        previewBlocks: Boolean = false,
        text: String = "标题 正文",
        reads: Reads = Reads(),
    ): TickerAdmission.Verdict<String> =
        TickerAdmission.screen(
            scrollActive = active,
            panelExpanded = { reads.order.add("panel"); expanded },
            packageName = { reads.order.add("package"); packageName },
            identity = { reads.order.add("identity"); it },
            excludedKey = { reads.order.add("excluded"); excludedKey },
            previewBlocks = { reads.order.add("preview"); previewBlocks },
            text = { reads.order.add("text"); text },
        )

    @Test
    fun inactiveScrollReadsNothing() {
        val reads = Reads()
        val verdict = screen(active = false, reads = reads)
        assertEquals(TickerAdmission.Verdict.Inactive, verdict)
        assertEquals(emptyList<String>(), reads.order)
    }

    @Test
    fun expandedPanelSkipsBeforeReadingThePackage() {
        val reads = Reads()
        val verdict = screen(expanded = true, reads = reads)
        assertEquals(TickerAdmission.Verdict.PanelExpanded, verdict)
        assertEquals(listOf("panel"), reads.order)
    }

    @Test
    fun missingPackageStopsBeforeBuildingIdentity() {
        val reads = Reads()
        val verdict = screen(packageName = null, reads = reads)
        assertEquals(TickerAdmission.Verdict.NoPackage, verdict)
        assertEquals(listOf("panel", "package"), reads.order)
    }

    @Test
    fun excludedAppIsReportedWithItsKeyAndSkipsTheRest() {
        val reads = Reads()
        val verdict = screen(excludedKey = "com.example.app", reads = reads)
        assertEquals(TickerAdmission.Verdict.Excluded("com.example.app"), verdict)
        assertEquals(listOf("panel", "package", "identity", "excluded"), reads.order)
    }

    @Test
    fun previewBlockedSkipsTextComposing() {
        val reads = Reads()
        val verdict = screen(previewBlocks = true, reads = reads)
        assertEquals(TickerAdmission.Verdict.PreviewBlocked, verdict)
        assertEquals(listOf("panel", "package", "identity", "excluded", "preview"), reads.order)
    }

    @Test
    fun blankComposedTextIsRejected() {
        val verdict = screen(text = " \u3000")
        assertEquals(TickerAdmission.Verdict.BlankText, verdict)
    }

    @Test
    fun acceptedNotificationCarriesIdentityAndText() {
        val reads = Reads()
        val verdict = screen(text = "标题 正文", reads = reads)
        assertEquals(TickerAdmission.Verdict.Accepted("com.example.app", "标题 正文"), verdict)
        assertEquals(
            listOf("panel", "package", "identity", "excluded", "preview", "text"),
            reads.order,
        )
    }
}

// ==== 来源：logic/TickerHandoffTest.kt ====
/** 滚动通知轮换规则的用例：停止、一轮结束与容器定位完成时，排队项如何接续。 */
class TickerHandoffTest {

    // ---- 停止某条通知 ----

    @Test
    fun stopWithoutKeyReadsNothing() {
        var pendingReads = 0
        val stop =
            TickerHandoff.onStop(
                key = null,
                tickingKey = "a",
                pending = { pendingReads++; "queued" },
                keyOf = { it },
            )
        assertEquals(Stop.None, stop)
        assertEquals(0, pendingReads)
    }

    @Test
    fun stoppingTickingKeyStopsTheRoundAndCarriesDifferentQueuedKey() {
        val stop = TickerHandoff.onStop(key = "a", tickingKey = "a", pending = { "b" }, keyOf = { it })
        assertEquals(Stop.StopTicking("b"), stop)
    }

    @Test
    fun stoppingTickingKeyDropsQueuedUpdateOfSameKey() {
        val stop = TickerHandoff.onStop(key = "a", tickingKey = "a", pending = { "a" }, keyOf = { it })
        assertEquals(Stop.StopTicking(null), stop)
    }

    @Test
    fun stoppingTickingKeyCarriesQueuedItemWithoutKey() {
        val stop = TickerHandoff.onStop(key = "a", tickingKey = "a", pending = { "no-key" }, keyOf = { null })
        assertEquals(Stop.StopTicking("no-key"), stop)
    }

    @Test
    fun stoppingTickingKeyWithEmptyQueueStopsOnlyTheRound() {
        val stop = TickerHandoff.onStop(key = "a", tickingKey = "a", pending = { null }, keyOf = { it })
        assertEquals(Stop.StopTicking(null), stop)
    }

    @Test
    fun stoppingQueuedKeyOnlyClearsTheQueue() {
        val stop = TickerHandoff.onStop(key = "b", tickingKey = "a", pending = { "b" }, keyOf = { it })
        assertEquals(Stop.ClearPending, stop)
    }

    @Test
    fun stoppingUnrelatedKeyDoesNothing() {
        val stop = TickerHandoff.onStop(key = "c", tickingKey = "a", pending = { "b" }, keyOf = { it })
        assertEquals(Stop.None, stop)
        val noQueue = TickerHandoff.onStop(key = "c", tickingKey = "a", pending = { null }, keyOf = { it })
        assertEquals(Stop.None, noQueue)
    }

    // ---- 一轮结束 ----

    @Test
    fun staleFinishIsRejectedWithoutReadingState() {
        var stateReads = 0
        val finished =
            TickerHandoff.onRoundFinished(
                roundIsCurrent = false,
                panelExpanded = { stateReads++; false },
                pending = { stateReads++; "queued" },
            )
        assertEquals(Finished.Stale, finished)
        assertEquals(0, stateReads)
    }

    @Test
    fun finishWhilePanelExpandedDropsTheQueueWithoutReadingIt() {
        var pendingReads = 0
        val finished =
            TickerHandoff.onRoundFinished(
                roundIsCurrent = true,
                panelExpanded = { true },
                pending = { pendingReads++; "queued" },
            )
        assertEquals(Finished.DropQueued, finished)
        assertEquals(0, pendingReads)
    }

    @Test
    fun finishWithoutQueueIsIdle() {
        val finished =
            TickerHandoff.onRoundFinished(roundIsCurrent = true, panelExpanded = { false }, pending = { null })
        assertEquals(Finished.Idle, finished)
    }

    @Test
    fun finishShowsTheQueuedItem() {
        val finished =
            TickerHandoff.onRoundFinished(
                roundIsCurrent = true,
                panelExpanded = { false },
                pending = { "queued" },
            )
        assertEquals(Finished.ShowQueued("queued"), finished)
    }

    // ---- 容器定位完成 ----

    @Test
    fun hostLocatedWhilePanelExpandedDropsTheQueue() {
        assertEquals(Located.DropQueued, TickerHandoff.onHostLocated(panelExpanded = true, pending = "queued"))
    }

    @Test
    fun hostLocatedShowsTheQueuedItemFirst() {
        assertEquals(Located.ShowQueued("queued"), TickerHandoff.onHostLocated(false, "queued"))
    }

    @Test
    fun hostLocatedWithoutQueueOnlyAttachesTheOverlay() {
        assertEquals(Located.AttachOverlay, TickerHandoff.onHostLocated(panelExpanded = false, pending = null))
    }
}

// ==== 来源：logic/TickerPanelRulesTest.kt ====
/** 面板展开期间滚动通知暂停规则的用例。 */
class TickerPanelRulesTest {

    @Test
    fun expandedPanelSuspendsInsteadOfRemoving() {
        assertEquals(
            TickerPanelRules.Dismissal.SUSPEND_FOR_PANEL,
            TickerPanelRules.dismissal(panelExpanded = true),
        )
    }

    @Test
    fun collapsedPanelRemovesImmediately() {
        assertEquals(
            TickerPanelRules.Dismissal.REMOVE_IMMEDIATELY,
            TickerPanelRules.dismissal(panelExpanded = false),
        )
    }

    @Test
    fun panelSkipIsLoggedOncePerExpansion() {
        val latch = TickerPanelSkipLatch()
        assertTrue(latch.claimPanelSkipLog())
        assertFalse(latch.claimPanelSkipLog())
        assertFalse(latch.claimPanelSkipLog())
    }

    @Test
    fun collapsingThePanelRestoresTheLogClaim() {
        val latch = TickerPanelSkipLatch()
        assertTrue(latch.claimPanelSkipLog())
        latch.onPanelCollapsed()
        assertTrue(latch.claimPanelSkipLog())
        assertFalse(latch.claimPanelSkipLog())
    }
}

// ==== 来源：logic/TickerRoundGuardTest.kt ====
/** 滚动轮次令牌的用例：只有最新一轮的结束回调生效。 */
class TickerRoundGuardTest {
    @Test
    fun staleFinishFromDismissedRoundDoesNotClearContinuation() {
        val guard = TickerRoundGuard()
        val roundA = guard.newRound()
        assertTrue(guard.isCurrent(roundA))
        // stopFor(A) 收起 A 并同步接续 B：A 的迟到回调不得再被当作当前一轮。
        val roundB = guard.newRound()
        assertFalse(guard.isCurrent(roundA))
        assertTrue(guard.isCurrent(roundB))
    }

    @Test
    fun naturalFinishOfCurrentRoundIsAccepted() {
        val guard = TickerRoundGuard()
        val round = guard.newRound()
        // 自然滚完：回调仍属于当前一轮，照常消费排队项。
        assertTrue(guard.isCurrent(round))
    }

    @Test
    fun invalidateRejectsCallbackWithoutStartingNewRound() {
        val guard = TickerRoundGuard()
        val round = guard.newRound()
        // 状态栏容器尚未定位的分支：保留排队项、作废当前一轮的迟到回调，
        // 回调若照常生效会先消费排队项再返回，排队项随之丢失。
        guard.invalidate()
        assertFalse(guard.isCurrent(round))
    }

    @Test
    fun onlyLatestRoundIsCurrentAcrossSuccessiveStops() {
        val guard = TickerRoundGuard()
        val first = guard.newRound()
        val second = guard.newRound()
        val third = guard.newRound()
        assertFalse(guard.isCurrent(first))
        assertFalse(guard.isCurrent(second))
        assertTrue(guard.isCurrent(third))
    }
}

// ==== 来源：logic/TickerScanPolicyTest.kt ====
/** 状态栏容器定位重试规则的用例。 */
class TickerScanPolicyTest {

    @Test
    fun locatedHostEndsTheScan() {
        assertFalse(TickerScanPolicy.shouldRetry(hostLocated = true, attempts = 0))
    }

    @Test
    fun missingHostIsRetriedUntilAttemptsRunOut() {
        assertTrue(TickerScanPolicy.shouldRetry(hostLocated = false, attempts = 0))
        assertTrue(TickerScanPolicy.shouldRetry(hostLocated = false, attempts = 59))
        assertFalse(TickerScanPolicy.shouldRetry(hostLocated = false, attempts = 60))
    }

    @Test
    fun timingConstantsAreUnchanged() {
        assertEquals(500L, TickerScanPolicy.SCAN_INTERVAL_MS)
        assertEquals(60, TickerScanPolicy.MAX_SCAN_ATTEMPTS)
    }
}
