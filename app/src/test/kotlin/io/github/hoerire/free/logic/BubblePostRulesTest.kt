package io.github.hoerire.free.logic

import io.github.hoerire.free.config.KnownPackages
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import io.github.hoerire.free.logic.bubble.BubblePostVerdict
import io.github.hoerire.free.logic.bubble.BubblePostRules

class BubblePostRulesTest {
    @Test
    fun androidSystemUiAndInjectedProcessPackagesAreIgnored() {
        assertTrue(BubblePostRules.isIgnoredSource(KnownPackages.ANDROID, "com.example.host"))
        assertTrue(BubblePostRules.isIgnoredSource(KnownPackages.SYSTEM_UI, "com.example.host"))
        assertTrue(BubblePostRules.isIgnoredSource("com.oplus.systemui", "com.example.host"))
        // 被注入进程自己产生的通知同样不接管。
        assertTrue(BubblePostRules.isIgnoredSource("com.example.host", "com.example.host"))
        assertFalse(BubblePostRules.isIgnoredSource("com.example.app", "com.example.host"))
    }

    @Test
    fun callNotificationIsOnlyEligibleWhenCallTakeoverIsEnabled() {
        assertFalse(BubblePostRules.isBubbleEligible(isCall = true, takeoverFullscreen = false, isGroupSummary = false, isOngoing = true))
        // 通话通知通常也是 ONGOING，来电放行时不按常驻通知排除。
        assertTrue(BubblePostRules.isBubbleEligible(isCall = true, takeoverFullscreen = true, isGroupSummary = false, isOngoing = true))
    }

    @Test
    fun groupSummaryAndOngoingNotificationsAreNotEligible() {
        assertFalse(BubblePostRules.isBubbleEligible(isCall = false, takeoverFullscreen = true, isGroupSummary = true, isOngoing = false))
        assertFalse(BubblePostRules.isBubbleEligible(isCall = false, takeoverFullscreen = true, isGroupSummary = false, isOngoing = true))
        assertTrue(BubblePostRules.isBubbleEligible(isCall = false, takeoverFullscreen = false, isGroupSummary = false, isOngoing = false))
    }

    @Test
    fun nothingIsHandledWhenEveryChannelIsOff() {
        val reads = mutableListOf<String>()
        val verdict =
            BubblePostRules.decide(
                bubbleActive = false,
                tickerActive = false,
                callTakeover = false,
                eligible = true,
                takeoverApplies = { reads += "takeover"; true },
                acceptsBubble = { reads += "accepts"; true },
                suppressionReason = { reads += "suppression"; null },
            )
        assertEquals(BubblePostVerdict.Drop, verdict)
        assertEquals(emptyList<String>(), reads)
    }

    @Test
    fun ineligibleNotificationIsDroppedWithoutReadingTheHost() {
        var reads = 0
        val verdict =
            BubblePostRules.decide(
                bubbleActive = true,
                tickerActive = true,
                callTakeover = false,
                eligible = false,
                takeoverApplies = { reads++; true },
                acceptsBubble = { reads++; true },
                suppressionReason = { reads++; null },
            )
        assertEquals(BubblePostVerdict.Drop, verdict)
        assertEquals(0, reads)
    }

    @Test
    fun callTakeoverShowsBubbleOutsideScopeWhenTheAppIsTakenOver() {
        var acceptsReads = 0
        val verdict =
            BubblePostRules.decide(
                bubbleActive = false,
                tickerActive = false,
                callTakeover = true,
                eligible = true,
                takeoverApplies = { true },
                acceptsBubble = { acceptsReads++; false },
                suppressionReason = { "GAME" },
            )
        assertEquals(BubblePostVerdict.Handle(wantsBubble = true, wantsTicker = false), verdict)
        // 气泡通知关闭时不按「应用范围」判定。
        assertEquals(0, acceptsReads)
    }

    @Test
    fun callTakeoverIsSuppressedByNothing() {
        var suppressionReads = 0
        val verdict =
            BubblePostRules.decide(
                bubbleActive = false,
                tickerActive = false,
                callTakeover = true,
                eligible = true,
                takeoverApplies = { false },
                acceptsBubble = { true },
                suppressionReason = { suppressionReads++; "LOCKED" },
            )
        // 第三方应用判定不成立、气泡通知与滚动通知又都关闭：不接管。
        assertEquals(BubblePostVerdict.Drop, verdict)
        assertEquals(0, suppressionReads)
    }

    @Test
    fun scopedNotificationIsHandledAsBubbleAndTicker() {
        val verdict =
            BubblePostRules.decide(
                bubbleActive = true,
                tickerActive = true,
                callTakeover = false,
                eligible = true,
                takeoverApplies = { true },
                acceptsBubble = { true },
                suppressionReason = { null },
            )
        assertEquals(BubblePostVerdict.Handle(wantsBubble = true, wantsTicker = true), verdict)
    }

    @Test
    fun outOfScopeNotificationIsOnlyScrolled() {
        val verdict =
            BubblePostRules.decide(
                bubbleActive = true,
                tickerActive = true,
                callTakeover = false,
                eligible = true,
                takeoverApplies = { false },
                acceptsBubble = { false },
                suppressionReason = { null },
            )
        assertEquals(BubblePostVerdict.Handle(wantsBubble = false, wantsTicker = true), verdict)
    }

    @Test
    fun outOfScopeNotificationIsDroppedWhenTickerIsOff() {
        val verdict =
            BubblePostRules.decide(
                bubbleActive = true,
                tickerActive = false,
                callTakeover = false,
                eligible = true,
                takeoverApplies = { false },
                acceptsBubble = { false },
                suppressionReason = { null },
            )
        assertEquals(BubblePostVerdict.Drop, verdict)
    }

    @Test
    fun doNotDisturbSuppressesBothChannelsAndKeepsTheReason() {
        val verdict =
            BubblePostRules.decide(
                bubbleActive = true,
                tickerActive = true,
                callTakeover = false,
                eligible = true,
                takeoverApplies = { false },
                acceptsBubble = { true },
                suppressionReason = { "FOREGROUND" },
            )
        assertEquals(BubblePostVerdict.Suppressed("FOREGROUND"), verdict)
    }

    @Test
    fun hostReadsHappenInOrderAndOnlyWhenNeeded() {
        val reads = mutableListOf<String>()
        val verdict =
            BubblePostRules.decide(
                bubbleActive = true,
                tickerActive = false,
                callTakeover = true,
                eligible = true,
                takeoverApplies = { reads += "takeover"; false },
                acceptsBubble = { reads += "accepts"; true },
                suppressionReason = { reads += "suppression"; "GAME" },
            )
        assertEquals(BubblePostVerdict.Handle(wantsBubble = true, wantsTicker = false), verdict)
        // 来电接管不读取免打扰；「应用范围」在来电接管判定之后读取。
        assertEquals(listOf("takeover", "accepts"), reads)
    }

    @Test
    fun takeoverIsNotReadWhenTheNotificationIsNotACallTakeover() {
        val reads = mutableListOf<String>()
        BubblePostRules.decide(
            bubbleActive = true,
            tickerActive = false,
            callTakeover = false,
            eligible = true,
            takeoverApplies = { reads += "takeover"; true },
            acceptsBubble = { reads += "accepts"; true },
            suppressionReason = { reads += "suppression"; null },
        )
        assertEquals(listOf("accepts", "suppression"), reads)
    }
}
