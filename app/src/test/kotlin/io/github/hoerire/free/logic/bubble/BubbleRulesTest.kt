package io.github.hoerire.free.logic.bubble

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import io.github.hoerire.free.config.KnownPackages
import io.github.hoerire.free.logic.bubble.BubbleCallAudioTracker
import io.github.hoerire.free.logic.bubble.BubbleDuplicateWindow
import io.github.hoerire.free.logic.bubble.BubbleInstallRetryRules
import io.github.hoerire.free.logic.bubble.BubbleLanding
import io.github.hoerire.free.logic.bubble.BubbleLandingRules
import io.github.hoerire.free.logic.bubble.BubblePostRules
import io.github.hoerire.free.logic.bubble.BubblePostVerdict
import io.github.hoerire.free.logic.bubble.BubbleScreenListRules
import io.github.hoerire.free.logic.bubble.BubbleSettingsRules
import io.github.hoerire.free.logic.bubble.BubbleSurfaceCurves
import io.github.hoerire.free.logic.bubble.BubbleSurfaceDragLanding
import io.github.hoerire.free.logic.bubble.BubbleSurfaceGeometry
import io.github.hoerire.free.logic.bubble.BubbleSurfaceGestureRules
import io.github.hoerire.free.logic.bubble.BubbleSurfaceLandingFrame
import io.github.hoerire.free.logic.bubble.BubbleSurfacePermits
import io.github.hoerire.free.logic.bubble.BubbleSurfacePixelBounds
import io.github.hoerire.free.logic.bubble.BubbleSurfaceSwipe
import io.github.hoerire.free.logic.bubble.BubbleTimeoutPlan
import io.github.hoerire.free.logic.bubble.BubbleTimeoutRules
import io.github.hoerire.free.logic.bubble.ClipboardAddressRules
import io.github.hoerire.free.logic.bubble.ClipboardClassifyRules
import io.github.hoerire.free.logic.bubble.ClipboardExpressRules
import io.github.hoerire.free.logic.bubble.ClipboardKinds
import io.github.hoerire.free.logic.bubble.ClipboardLinkApps
import io.github.hoerire.free.logic.bubble.ClipboardLinkRules
import io.github.hoerire.free.logic.bubble.ClipboardPayloadRules
import io.github.hoerire.free.logic.bubble.ClipboardPhoneRules
import io.github.hoerire.free.logic.bubble.ClipboardSearchRules
import io.github.hoerire.free.logic.bubble.ImmediateSuggestionClipboardDedupe
import io.github.hoerire.free.logic.bubble.ImmediateSuggestionClipboardRules
import io.github.hoerire.free.logic.bubble.ImmediateSuggestionClipItem
import io.github.hoerire.free.logic.bubble.ImmediateSuggestionFileSaveDedupe
import io.github.hoerire.free.logic.bubble.ImmediateSuggestionTorchState
import io.github.hoerire.free.logic.bubble.ImmediateSuggestionTorchStep
import io.github.hoerire.free.logic.bubble.ImmediateSuggestionTriggerRules
import io.github.hoerire.free.logic.bubble.NotificationPreviewAnchoredGeometry
import io.github.hoerire.free.logic.bubble.NotificationPreviewBounds
import io.github.hoerire.free.logic.bubble.NotificationPreviewEntranceFrame
import io.github.hoerire.free.logic.bubble.NotificationPreviewLanding
import io.github.hoerire.free.logic.bubble.NotificationPreviewMetrics
import io.github.hoerire.free.logic.bubble.NotificationPreviewMotion
import io.github.hoerire.free.logic.bubble.NotificationPreviewPlacement
import io.github.hoerire.free.logic.bubble.NotificationPreviewRules
import io.github.hoerire.free.logic.bubble.NotificationPreviewTextFit
import io.github.hoerire.free.logic.bubble.NotificationPreviewTiming
import io.github.hoerire.free.logic.bubble.NotificationPreviewTriangle
import io.github.hoerire.free.logic.bubble.NotificationPreviewWindowFrame

// ==== 来源：logic/BubbleCallAudioRulesTest.kt ====
class BubbleCallAudioRulesTest {
    @Test
    fun ringingNeverEndsTheCall() {
        val tracker = BubbleCallAudioTracker()
        // 接听之前不在通话音频模式：不能据此判定挂断。
        repeat(5) { assertFalse(tracker.sample(inCallAudio = false)) }
    }

    @Test
    fun callEndsAfterTwoIdleSamplesInARow() {
        val tracker = BubbleCallAudioTracker()
        assertFalse(tracker.sample(inCallAudio = true))
        assertFalse(tracker.sample(inCallAudio = false))
        assertTrue(tracker.sample(inCallAudio = false))
    }

    @Test
    fun returningToCallAudioRestartsTheIdleCount() {
        val tracker = BubbleCallAudioTracker()
        tracker.sample(inCallAudio = true)
        tracker.sample(inCallAudio = false)
        tracker.sample(inCallAudio = true)
        assertFalse(tracker.sample(inCallAudio = false))
        assertTrue(tracker.sample(inCallAudio = false))
    }

    @Test
    fun stateResetsAfterTheCallEndsOrWhenNoCallBubbleRemains() {
        val ended = BubbleCallAudioTracker()
        ended.sample(inCallAudio = true)
        assertTrue(ended.sample(inCallAudio = false) || ended.sample(inCallAudio = false))
        // 判定挂断后状态复位：需要重新进入通话音频模式才会再次判定。
        repeat(3) { assertFalse(ended.sample(inCallAudio = false)) }

        val reset = BubbleCallAudioTracker()
        reset.sample(inCallAudio = true)
        reset.reset()
        repeat(3) { assertFalse(reset.sample(inCallAudio = false)) }
    }
}

// ==== 来源：logic/BubbleDuplicateWindowTest.kt ====
class BubbleDuplicateWindowTest {
    private var now = 0L
    private val window = BubbleDuplicateWindow { now }

    @Test
    fun notificationWithoutKeyIsNeverADuplicate() {
        assertFalse(window.isDuplicate(null))
    }

    @Test
    fun sameKeyInsideTheWindowIsADuplicate() {
        assertFalse(window.isDuplicate("k"))
        now = 1_199L
        assertTrue(window.isDuplicate("k"))
    }

    @Test
    fun keyOutsideTheWindowIsTreatedAsNew() {
        window.isDuplicate("k")
        now = 1_200L
        assertFalse(window.isDuplicate("k"))
    }

    @Test
    fun everyArrivalRefreshesTheWindow() {
        window.isDuplicate("k")
        now = 1_000L
        assertTrue(window.isDuplicate("k"))
        // 第二次到达把时刻刷新为 1000，下一次到达按新的时刻计算窗口。
        now = 2_100L
        assertTrue(window.isDuplicate("k"))
    }

    @Test
    fun staleKeysAreEvictedWhenTheTableGrows() {
        for (index in 0 until 64) window.isDuplicate("k$index")
        now = 30_001L
        // 第 65 个 key 触发清理：30 秒之前的记录被移除。
        window.isDuplicate("fresh")
        assertFalse(window.isDuplicate("k0"))
        assertTrue(window.isDuplicate("fresh"))
    }
}

// ==== 来源：logic/BubbleInstallRetryRulesTest.kt ====
class BubbleInstallRetryRulesTest {
    @Test
    fun firstFailureSchedulesFirstRetry() {
        assertEquals(
            BubbleInstallRetryRules.Step(
                action = BubbleInstallRetryRules.Action.RETRY,
                retries = 1,
                delayMs = BubbleInstallRetryRules.RETRY_DELAY_MS,
            ),
            BubbleInstallRetryRules.next(hookCount = 0, retries = 0),
        )
        assertEquals(800L, BubbleInstallRetryRules.RETRY_DELAY_MS)
    }

    @Test
    fun fiveRetriesAreAllowedThenGiveUp() {
        // 初次失败 + 5 次重试：retries 0..4 安排重试，retries=5 时放弃
        for (retries in 0 until BubbleInstallRetryRules.MAX_RETRIES) {
            val step = BubbleInstallRetryRules.next(hookCount = 0, retries = retries)
            assertEquals(BubbleInstallRetryRules.Action.RETRY, step.action)
            assertEquals(retries + 1, step.retries)
            assertEquals(800L, step.delayMs)
        }
        assertEquals(
            BubbleInstallRetryRules.Step(
                action = BubbleInstallRetryRules.Action.GIVE_UP,
                retries = BubbleInstallRetryRules.MAX_RETRIES,
                delayMs = 0L,
            ),
            BubbleInstallRetryRules.next(hookCount = 0, retries = BubbleInstallRetryRules.MAX_RETRIES),
        )
        assertEquals(5, BubbleInstallRetryRules.MAX_RETRIES)
    }

    @Test
    fun partialOrFullSuccessNeverRetries() {
        // 任一方法挂上（命中数 > 0，含部分成功）即安装成功，不重试也不改计数
        for (count in listOf(1, 2, 5)) {
            val step = BubbleInstallRetryRules.next(hookCount = count, retries = 0)
            assertEquals(BubbleInstallRetryRules.Action.INSTALLED, step.action)
            assertEquals(0, step.retries)
            assertEquals(0L, step.delayMs)
        }
        // 即使此前已经失败过几次，本次成功也不重试
        val step = BubbleInstallRetryRules.next(hookCount = 1, retries = 3)
        assertEquals(BubbleInstallRetryRules.Action.INSTALLED, step.action)
        assertEquals(3, step.retries)
    }
}

// ==== 来源：logic/BubbleLandingRulesTest.kt ====
class BubbleLandingRulesTest {
    private var reads = 0

    private fun landing(
        hasRuntimePosition: Boolean,
        sameOrientation: Boolean = true,
        freePositionRequired: Boolean = false,
        noticeOnly: Boolean = false,
        runtimeDock: Int = 0,
    ): BubbleLanding =
        BubbleLandingRules.landing(
            hasRuntimePosition = hasRuntimePosition,
            sameOrientation = sameOrientation,
            freePositionRequired = freePositionRequired,
            noticeOnly = noticeOnly,
            runtimeX = 10,
            runtimeY = 20,
            runtimeDock = runtimeDock,
            persistedX = { reads++; 30 },
            persistedY = { reads++; 40 },
            persistedDock = { reads++; -1 },
        )

    @Test
    fun runtimePositionIsReusedInTheSameOrientation() {
        reads = 0
        assertEquals(BubbleLanding(10, 20, 0, fromRuntime = true), landing(hasRuntimePosition = true))
        // 运行位置可用时不读取落点存储。
        assertEquals(0, reads)
    }

    @Test
    fun runtimeDockIsInheritedByPlainNotifications() {
        assertEquals(BubbleLanding(10, 20, -1, fromRuntime = true), landing(hasRuntimePosition = true, runtimeDock = -1))
    }

    @Test
    fun noticeOnlyBubbleStaysFloating() {
        assertEquals(BubbleLanding(10, 20, 0, fromRuntime = true), landing(hasRuntimePosition = true, noticeOnly = true, runtimeDock = -1))
    }

    @Test
    fun suggestionNeverInheritsADockedPosition() {
        reads = 0
        val result = landing(hasRuntimePosition = true, freePositionRequired = true, runtimeDock = 1)
        assertEquals(BubbleLanding(30, 40, 0, fromRuntime = false), result)
        // 建议必须浮动：贴边方向不需要读取。
        assertEquals(2, reads)
    }

    @Test
    fun suggestionMayReuseAFloatingRuntimePosition() {
        assertEquals(BubbleLanding(10, 20, 0, fromRuntime = true), landing(hasRuntimePosition = true, freePositionRequired = true, runtimeDock = 0))
    }

    @Test
    fun orientationChangeFallsBackToPersistedPosition() {
        assertEquals(BubbleLanding(30, 40, -1, fromRuntime = false), landing(hasRuntimePosition = true, sameOrientation = false))
    }

    @Test
    fun persistedPositionIsUsedWhenNothingWasRecorded() {
        assertEquals(BubbleLanding(30, 40, -1, fromRuntime = false), landing(hasRuntimePosition = false))
        assertEquals(BubbleLanding(30, 40, 0, fromRuntime = false), landing(hasRuntimePosition = false, noticeOnly = true))
    }
}

// ==== 来源：logic/BubblePostRulesTest.kt ====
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

// ==== 来源：logic/BubbleScreenListRulesTest.kt ====
/** 测试用候选：只带规则读取的字段，不依赖图标位图。 */
private data class Candidate(
    val pkg: String,
    val title: String,
    val user: Int = 0,
)

class BubbleScreenListRulesTest {
    private val pkg: (Candidate) -> String = Candidate::pkg
    private val title: (Candidate) -> String = Candidate::title
    private val user: (Candidate) -> Int = Candidate::user
    private val key: (Candidate) -> String = { "${it.pkg}#${it.user}" }

    private fun cloneCandidates(clones: List<Candidate>, query: String): List<Candidate> =
        BubbleScreenListRules.cloneCandidates(
            clones,
            query,
            packageName = pkg,
            label = title,
            userId = user,
        )

    @Test
    fun modulePackageIsThePackageExcludedFromCandidates() {
        assertEquals("io.github.hoerire.free", KnownPackages.MODULE)
    }

    @Test
    fun mainCandidatesDropModuleItself() {
        val module = Candidate(KnownPackages.MODULE, "Free")
        val other = Candidate("com.example.chat", "Chat")
        assertEquals(
            listOf(other),
            BubbleScreenListRules.mainCandidates(listOf(module, other), "", pkg, title),
        )
    }

    @Test
    fun blankQueryKeepsEveryCandidate() {
        val b = Candidate("com.b", "B")
        val a = Candidate("com.a", "A")
        assertEquals(listOf(a, b), BubbleScreenListRules.mainCandidates(listOf(b, a), "", pkg, title))
        assertEquals(listOf(a, b), BubbleScreenListRules.mainCandidates(listOf(b, a), "   ", pkg, title))

        val cloneB = Candidate("com.b", "B", 2)
        val cloneA = Candidate("com.a", "A", 1)
        assertEquals(listOf(cloneA, cloneB), cloneCandidates(listOf(cloneB, cloneA), ""))
        assertEquals(listOf(cloneA, cloneB), cloneCandidates(listOf(cloneB, cloneA), "   "))
    }

    @Test
    fun queryMatchesTitleOrPackageIgnoringCase() {
        val weChat = Candidate("com.tencent.mm", "WeChat")
        val reader = Candidate("com.example.reader", "Reader")
        val mail = Candidate("com.example.mail", "Mail")
        val apps = listOf(weChat, reader, mail)

        assertEquals(listOf(weChat), BubbleScreenListRules.mainCandidates(apps, "wechat", pkg, title))
        assertEquals(listOf(weChat), BubbleScreenListRules.mainCandidates(apps, "TENCENT", pkg, title))
        // 命中多条时仍按名称排序：Mail 排在 Reader 之前。
        assertEquals(
            listOf(mail, reader),
            BubbleScreenListRules.mainCandidates(apps, "com.example", pkg, title),
        )
        assertEquals(
            emptyList<Candidate>(),
            BubbleScreenListRules.mainCandidates(apps, "missing", pkg, title),
        )
    }

    @Test
    fun mainCandidatesSortByTitleAndKeepInputOrderForEqualTitles() {
        val zed = Candidate("com.z", "Zed")
        val alphaSecond = Candidate("com.a2", "Alpha")
        val mike = Candidate("com.m", "Mike")
        val alphaFirst = Candidate("com.a1", "Alpha")

        assertEquals(
            listOf(alphaSecond, alphaFirst, mike, zed),
            BubbleScreenListRules.mainCandidates(listOf(zed, alphaSecond, mike, alphaFirst), "", pkg, title),
        )
    }

    @Test
    fun cloneCandidatesMatchLabelOrPackageIgnoringCase() {
        val weChat = Candidate("com.tencent.mm", "微信", 10)
        val reader = Candidate("com.example.reader", "Reader", 11)
        val clones = listOf(weChat, reader)

        assertEquals(listOf(weChat), cloneCandidates(clones, "微信"))
        assertEquals(listOf(weChat), cloneCandidates(clones, "Tencent"))
        assertEquals(listOf(reader), cloneCandidates(clones, "reader"))
        assertEquals(emptyList<Candidate>(), cloneCandidates(clones, "missing"))
    }

    @Test
    fun cloneCandidatesSortByLabelThenUser() {
        val late = Candidate("com.a", "Same", 999)
        val beta = Candidate("com.b", "Beta", 5)
        val early = Candidate("com.a", "Same", 10)

        assertEquals(listOf(beta, early, late), cloneCandidates(listOf(late, beta, early), ""))
    }

    @Test
    fun cloneIndexNumbersEachPackageFromOneInUserOrder() {
        val late = Candidate("com.a", "A", 999)
        val other = Candidate("com.b", "B", 5)
        val early = Candidate("com.a", "A", 10)

        assertEquals(
            mapOf("com.a#10" to 1, "com.a#999" to 2, "com.b#5" to 1),
            BubbleScreenListRules.cloneIndexByKey(listOf(late, other, early), pkg, user, key),
        )
        assertEquals(
            emptyMap<String, Int>(),
            BubbleScreenListRules.cloneIndexByKey(emptyList(), pkg, user, key),
        )
    }
}

// ==== 来源：logic/BubbleSettingsRulesTest.kt ====
class BubbleSettingsRulesTest {
    @Test
    fun callBubbleOnlyFollowsCallTakeover() {
        assertTrue(BubbleSettingsRules.keepsAfterSettingsChange(isCall = true, suggestionType = null, takeoverApplies = true, suggestionsActive = false, suggestionEnabled = { false }, bubbleAccepts = { false }))
        assertFalse(BubbleSettingsRules.keepsAfterSettingsChange(isCall = true, suggestionType = null, takeoverApplies = false, suggestionsActive = true, suggestionEnabled = { true }, bubbleAccepts = { true }))
    }

    @Test
    fun suggestionOnlyFollowsSuggestionSwitches() {
        val enabled = { type: String -> type == "flashlight" }
        // 即时建议不受「应用范围」名单约束。
        assertTrue(BubbleSettingsRules.keepsAfterSettingsChange(isCall = false, suggestionType = "flashlight", takeoverApplies = false, suggestionsActive = true, suggestionEnabled = enabled, bubbleAccepts = { false }))
        assertFalse(BubbleSettingsRules.keepsAfterSettingsChange(isCall = false, suggestionType = "music", takeoverApplies = false, suggestionsActive = true, suggestionEnabled = enabled, bubbleAccepts = { true }))
        assertFalse(BubbleSettingsRules.keepsAfterSettingsChange(isCall = false, suggestionType = "flashlight", takeoverApplies = false, suggestionsActive = false, suggestionEnabled = enabled, bubbleAccepts = { true }))
    }

    @Test
    fun plainNotificationFollowsApplicationScope() {
        assertTrue(BubbleSettingsRules.keepsAfterSettingsChange(isCall = false, suggestionType = null, takeoverApplies = false, suggestionsActive = false, suggestionEnabled = { false }, bubbleAccepts = { true }))
        assertFalse(BubbleSettingsRules.keepsAfterSettingsChange(isCall = false, suggestionType = null, takeoverApplies = false, suggestionsActive = false, suggestionEnabled = { false }, bubbleAccepts = { false }))
    }

    @Test
    fun onlyTheBranchOfTheItemTypeIsEvaluated() {
        val reads = mutableListOf<String>()
        BubbleSettingsRules.keepsAfterSettingsChange(isCall = true, suggestionType = "music", takeoverApplies = true, suggestionsActive = true, suggestionEnabled = { reads += "enabled"; true }, bubbleAccepts = { reads += "accepts"; true })
        BubbleSettingsRules.keepsAfterSettingsChange(isCall = false, suggestionType = "music", takeoverApplies = true, suggestionsActive = true, suggestionEnabled = { reads += "enabled"; true }, bubbleAccepts = { reads += "accepts"; true })
        BubbleSettingsRules.keepsAfterSettingsChange(isCall = false, suggestionType = null, takeoverApplies = true, suggestionsActive = true, suggestionEnabled = { reads += "enabled"; true }, bubbleAccepts = { reads += "accepts"; true })
        assertEquals(listOf("enabled", "accepts"), reads)
    }
}

// ==== 来源：logic/BubbleSurfaceCurvesTest.kt ====
class BubbleSurfaceCurvesTest {
    @Test
    fun clampAndLerpFollowTheEndpoints() {
        assertEquals(0f, BubbleSurfaceCurves.clamp(-1f, 0f, 1f), 0f)
        assertEquals(1f, BubbleSurfaceCurves.clamp(5f, 0f, 1f), 0f)
        assertEquals(0.5f, BubbleSurfaceCurves.clamp(0.5f, 0f, 1f), 0f)
        assertEquals(1f, BubbleSurfaceCurves.lerp(1f, 0.78f, 0f), 0f)
        assertEquals(0.78f, BubbleSurfaceCurves.lerp(1f, 0.78f, 1f), 0f)
    }

    @Test
    fun smoothEasesAtBothEnds() {
        assertEquals(0f, BubbleSurfaceCurves.smooth(0f), 0f)
        assertEquals(1f, BubbleSurfaceCurves.smooth(1f), 0f)
        assertEquals(0.5f, BubbleSurfaceCurves.smooth(0.5f), 0f)
        assertEquals(0.15625f, BubbleSurfaceCurves.smooth(0.25f), 0f)
        // 超出 0–1 的进度按端点取值。
        assertEquals(0f, BubbleSurfaceCurves.smooth(-1f), 0f)
        assertEquals(1f, BubbleSurfaceCurves.smooth(2f), 0f)
    }

    @Test
    fun backCurvesOvershootInOppositeDirections() {
        assertEquals(0f, BubbleSurfaceCurves.backIn(0f), 0f)
        assertEquals(1f, BubbleSurfaceCurves.backIn(1f), 1e-6f)
        assertTrue(BubbleSurfaceCurves.backIn(0.5f) < 0f)
        assertEquals(0f, BubbleSurfaceCurves.backOut(0f), 0f)
        assertEquals(1f, BubbleSurfaceCurves.backOut(1f), 0f)
        assertTrue(BubbleSurfaceCurves.backOut(0.5f) > 1f)
    }

    @Test
    fun restingAlphaIsHalvedWhenDocked() {
        assertEquals(1f, BubbleSurfaceCurves.restingAlpha(docked = false), 0f)
        assertEquals(0.5f, BubbleSurfaceCurves.restingAlpha(docked = true), 0f)
    }

    @Test
    fun burstFadesAfterAShortDelay() {
        assertEquals(1f, BubbleSurfaceCurves.burstAlpha(0f), 0f)
        assertEquals(1f, BubbleSurfaceCurves.burstAlpha(0.18f), 1e-6f)
        assertEquals(0.5f, BubbleSurfaceCurves.burstAlpha(0.49f), 1e-6f)
        assertEquals(0f, BubbleSurfaceCurves.burstAlpha(1f), 0f)
    }

    @Test
    fun burstScaleSwellsThenSettles() {
        assertEquals(1f, BubbleSurfaceCurves.burstScale(0f), 1e-6f)
        assertEquals(1.18f, BubbleSurfaceCurves.burstScale(0.35f), 1e-6f)
        assertEquals(1f, BubbleSurfaceCurves.burstScale(1f), 1e-6f)
    }

    @Test
    fun burstFragmentsAppearLateAndFadeWhileFlying() {
        assertEquals(0f, BubbleSurfaceCurves.burstFragmentProgress(0f), 0f)
        assertEquals(0.5f, BubbleSurfaceCurves.burstFragmentProgress(0.56f), 1e-6f)
        assertEquals(1f, BubbleSurfaceCurves.burstFragmentProgress(1f), 0f)
        assertEquals(210, BubbleSurfaceCurves.burstFragmentAlpha(0f))
        assertEquals(0, BubbleSurfaceCurves.burstFragmentAlpha(1f))
    }

    @Test
    fun burstFragmentsAreSpreadEvenlyWithAStagger() {
        assertEquals(0.0, BubbleSurfaceCurves.burstFragmentAngleRadians(0), 1e-9)
        assertEquals(Math.toRadians(38.0), BubbleSurfaceCurves.burstFragmentAngleRadians(1), 1e-9)
        assertEquals(Math.toRadians(60.0), BubbleSurfaceCurves.burstFragmentAngleRadians(2), 1e-9)
        assertEquals(Math.toRadians(98.0), BubbleSurfaceCurves.burstFragmentAngleRadians(3), 1e-9)
    }

    @Test
    fun burstFragmentSizeVariesWithTheIndex() {
        assertEquals(18f, BubbleSurfaceCurves.burstFragmentDistanceDp(0f, 0), 0f)
        assertEquals(42f, BubbleSurfaceCurves.burstFragmentDistanceDp(1f, 0), 0f)
        assertEquals(22f, BubbleSurfaceCurves.burstFragmentDistanceDp(0f, 2), 0f)
        assertEquals(46f, BubbleSurfaceCurves.burstFragmentDistanceDp(1f, 5), 0f)
        assertEquals(1.8f, BubbleSurfaceCurves.burstFragmentRadiusDp(0), 0f)
        assertEquals(3.8f, BubbleSurfaceCurves.burstFragmentRadiusDp(2), 0f)
        assertEquals(2.8f, BubbleSurfaceCurves.burstFragmentRadiusDp(4), 0f)
    }

    @Test
    fun breathingScalesAroundOne() {
        assertEquals(1f, BubbleSurfaceCurves.breathingScale(0f), 0f)
        assertEquals(1.02f, BubbleSurfaceCurves.breathingScale((Math.PI / 2).toFloat()), 1e-6f)
        assertEquals(0.98f, BubbleSurfaceCurves.breathingScale((Math.PI * 1.5).toFloat()), 1e-6f)
    }

    @Test
    fun breathingProgressLoopsWithinOnePeriod() {
        assertEquals(0f, BubbleSurfaceCurves.breathingFrameProgress(0f), 0f)
        assertEquals(0.5f, BubbleSurfaceCurves.breathingFrameProgress(Math.PI.toFloat()), 1e-6f)
        assertEquals(0f, BubbleSurfaceCurves.breathingFrameProgress(BubbleSurfaceCurves.breathingPhaseRange()), 0f)
    }

    @Test
    fun dockBreathingUsesTheDimmedBaseWhenDimmed() {
        val still = BubbleSurfaceCurves.dockBreathFrame(0f, dimmed = false)
        assertEquals(0.5f, still.alpha, 0f)
        assertEquals(1f, still.scaleX, 0f)
        assertEquals(1f, still.scaleY, 0f)

        val peak = BubbleSurfaceCurves.dockBreathFrame(0.5f, dimmed = false)
        assertEquals(0.35f, peak.alpha, 1e-6f)
        assertEquals(0.945f, peak.scaleX, 1e-6f)
        assertEquals(0.963f, peak.scaleY, 1e-6f)

        assertEquals(0.2f, BubbleSurfaceCurves.dockBreathFrame(0.5f, dimmed = true).alpha, 1e-6f)
    }

    @Test
    fun landingBouncesTwiceWithASmallerEcho() {
        assertEquals(BubbleSurfaceLandingFrame.Bounce(0f, 1f), BubbleSurfaceCurves.landingFrame(0f))
        assertEquals(BubbleSurfaceLandingFrame.Bounce(0.44f / 0.45f, 1f), BubbleSurfaceCurves.landingFrame(0.44f))
        assertEquals(BubbleSurfaceLandingFrame.Rest, BubbleSurfaceCurves.landingFrame(0.45f))
        assertEquals(BubbleSurfaceLandingFrame.Bounce(0f, 0.68f), BubbleSurfaceCurves.landingFrame(0.52f))
        assertEquals(BubbleSurfaceLandingFrame.Rest, BubbleSurfaceCurves.landingFrame(0.91f))
        assertEquals(BubbleSurfaceLandingFrame.Rest, BubbleSurfaceCurves.landingFrame(1f))

        val echo = BubbleSurfaceCurves.landingFrame(0.715f) as BubbleSurfaceLandingFrame.Bounce
        assertEquals(0.5f, echo.progress, 1e-6f)
        assertEquals(0.68f, echo.amplitude, 0f)
    }

    @Test
    fun iconCrossfadeHandsOverFromOutgoingToIncoming() {
        val start = BubbleSurfaceCurves.iconCrossfade(0f)
        assertEquals(1f, start.outgoingAlpha, 0f)
        assertEquals(1f, start.outgoingScale, 0f)
        assertEquals(0f, start.incomingAlpha, 0f)
        assertEquals(0.78f, start.incomingScale, 0f)

        val end = BubbleSurfaceCurves.iconCrossfade(1f)
        assertEquals(0f, end.outgoingAlpha, 0f)
        assertEquals(0.78f, end.outgoingScale, 0f)
        assertEquals(1f, end.incomingAlpha, 0f)
        assertEquals(1f, end.incomingScale, 0f)

        val middle = BubbleSurfaceCurves.iconCrossfade(0.5f)
        assertEquals(0.5f, middle.outgoingAlpha, 1e-6f)
        assertEquals(0.5f, middle.incomingAlpha, 1e-6f)
        assertEquals(0.89f, middle.outgoingScale, 1e-6f)
        assertEquals(0.89f, middle.incomingScale, 1e-6f)
    }

    @Test
    fun stackBadgeScaleCollapsesWhenExpandedAndRestoresWhenCollapsed() {
        assertEquals(0f, BubbleSurfaceCurves.stackBadgeScale(start = 1f, expanded = true, progress = 1f), 1e-6f)
        assertEquals(1f, BubbleSurfaceCurves.stackBadgeScale(start = 1f, expanded = true, progress = 0f), 0f)
        assertEquals(1f, BubbleSurfaceCurves.stackBadgeScale(start = 0f, expanded = false, progress = 1f), 1e-6f)
        assertEquals(0f, BubbleSurfaceCurves.stackBadgeScale(start = 0f, expanded = false, progress = 0f), 0f)
    }

    @Test
    fun stackBadgeScaleIsCapped() {
        assertEquals(1.18f, BubbleSurfaceCurves.stackBadgeScale(start = 2f, expanded = true, progress = 0f), 0f)
        assertEquals(0f, BubbleSurfaceCurves.stackBadgeScale(start = -1f, expanded = true, progress = 0f), 0f)
    }
}

// ==== 来源：logic/BubbleSurfaceGeometryTest.kt ====
class BubbleSurfaceGeometryTest {
    /** 1dp = 3px，便于把 dp 阈值换算成整数像素。 */
    private val density = 3f

    /** 1080×2400 的屏幕，上下各有一条系统栏，气泡窗口边长 276px。 */
    private fun range() = BubbleSurfaceGeometry.windowRange(
        displayWidth = 1080,
        displayHeight = 2400,
        insetLeft = 0,
        insetRight = 0,
        insetTop = 80,
        insetBottom = 60,
        windowSize = 276,
        density = density,
    )

    @Test
    fun dpRoundsHalfUp() {
        assertEquals(24, BubbleSurfaceGeometry.dpToPx(8f, density))
        assertEquals(36, BubbleSurfaceGeometry.dpToPx(12f, density))
        assertEquals(3, BubbleSurfaceGeometry.dpToPx(2.5f, 1f))
    }

    @Test
    fun windowRangeKeepsMarginsInsideTheSystemBars() {
        val range = range()
        // 左右与上侧各留 8dp（24px）。
        assertEquals(24, range.visibleLeft)
        assertEquals(1080 - 276 - 24, range.visibleRight)
        assertEquals(80 + 24, range.safeTop)
        // 下侧留 12dp（36px）。
        assertEquals(2400 - 60 - 276 - 36, range.safeBottom)
    }

    @Test
    fun windowRangeRemovesSideInsetsToo() {
        val range = BubbleSurfaceGeometry.windowRange(1080, 2400, 30, 40, 80, 60, 276, density)
        assertEquals(30 + 24, range.visibleLeft)
        assertEquals(1080 - 40 - 276 - 24, range.visibleRight)
    }

    @Test
    fun rangeLengthNeverGoesNegative() {
        assertEquals(756, BubbleSurfaceGeometry.rangeLength(24, 780))
        assertEquals(0, BubbleSurfaceGeometry.rangeLength(780, 24))
    }

    @Test
    fun percentOriginStartsFromTheRangeStart() {
        // 756 × 88% = 665.28，四舍五入为 665。
        assertEquals(24 + 665, BubbleSurfaceGeometry.percentOrigin(24, 756, 88))
    }

    @Test
    fun configuredPercentIsNotClamped() {
        assertEquals(24 + 1134, BubbleSurfaceGeometry.percentOrigin(24, 756, 150))
    }

    @Test
    fun persistedPercentIsClampedToTheRange() {
        assertEquals(24, BubbleSurfaceGeometry.clampedPercentOrigin(24, 756, -5))
        assertEquals(24 + 665, BubbleSurfaceGeometry.clampedPercentOrigin(24, 756, 88))
        assertEquals(780, BubbleSurfaceGeometry.clampedPercentOrigin(24, 756, 150))
    }

    @Test
    fun positionPercentClampsOnlyTheHorizontalAxis() {
        val range = range()
        val inside = BubbleSurfaceGeometry.positionPercent(689, 2000, range)
        assertEquals(88, inside.x)
        assertEquals(99, inside.y)

        val outside = BubbleSurfaceGeometry.positionPercent(5000, 5000, range)
        assertEquals(100, outside.x)
        assertEquals(254, outside.y)
    }

    @Test
    fun clampToIntKeepsTheWindowInsideTheRange() {
        assertEquals(780, BubbleSurfaceGeometry.clampToInt(5000, 24, 780))
        assertEquals(24, BubbleSurfaceGeometry.clampToInt(-10, 24, 780))
        assertEquals(300, BubbleSurfaceGeometry.clampToInt(300, 24, 780))
    }

    @Test
    fun dragXAllowsHalfAWindowOffScreen() {
        assertEquals(150, BubbleSurfaceGeometry.dragX(100, 50f, 276, 1080))
        assertEquals(-138, BubbleSurfaceGeometry.dragX(100, -500f, 276, 1080))
        assertEquals(1080 - 138, BubbleSurfaceGeometry.dragX(100, 2000f, 276, 1080))
    }

    @Test
    fun dragYStaysInsideTheSafeRange() {
        assertEquals(600, BubbleSurfaceGeometry.dragY(500, 100f, 104, 2028))
        assertEquals(104, BubbleSurfaceGeometry.dragY(500, -1000f, 104, 2028))
        assertEquals(2028, BubbleSurfaceGeometry.dragY(500, 5000f, 104, 2028))
    }

    @Test
    fun centeredResizeOffsetIsHalfOfTheSizeChange() {
        assertEquals(46, BubbleSurfaceGeometry.centeredResizeOffset(276, 368))
        assertEquals(-46, BubbleSurfaceGeometry.centeredResizeOffset(368, 276))
        assertEquals(0, BubbleSurfaceGeometry.centeredResizeOffset(276, 276))
    }

    @Test
    fun bottomDismissBandStarts52DpAboveTheSafeBottom() {
        assertEquals(2028 - 156, BubbleSurfaceGeometry.bottomDismissLimit(2028, density))
    }

    @Test
    fun landingDocksOnlyWhenAnEdgeIsWithinReachAndDockingIsAllowed() {
        val limit = 1872
        assertEquals(
            BubbleSurfaceDragLanding.Dock(1),
            BubbleSurfaceGeometry.dragLanding(windowY = 1000, releaseEdge = 1, dockingAllowed = true, bottomDismissLimit = limit),
        )
        assertEquals(
            BubbleSurfaceDragLanding.StayFloating,
            BubbleSurfaceGeometry.dragLanding(windowY = 1000, releaseEdge = 1, dockingAllowed = false, bottomDismissLimit = limit),
        )
        assertEquals(
            BubbleSurfaceDragLanding.StayFloating,
            BubbleSurfaceGeometry.dragLanding(windowY = 1000, releaseEdge = null, dockingAllowed = true, bottomDismissLimit = limit),
        )
    }

    @Test
    fun bottomDismissBandTakesPrecedenceOverDocking() {
        val limit = 1872
        assertEquals(
            BubbleSurfaceDragLanding.DismissToBottom,
            BubbleSurfaceGeometry.dragLanding(windowY = limit, releaseEdge = -1, dockingAllowed = true, bottomDismissLimit = limit),
        )
        assertEquals(
            BubbleSurfaceDragLanding.Dock(-1),
            BubbleSurfaceGeometry.dragLanding(windowY = limit - 1, releaseEdge = -1, dockingAllowed = true, bottomDismissLimit = limit),
        )
    }

    @Test
    fun imeCountsAsVisibleOnlyWhenItIsTallEnough() {
        assertTrue(BubbleSurfaceGeometry.isImeVisible(reportedVisible = true, imeInsetBottom = 150, density = density))
        assertFalse(BubbleSurfaceGeometry.isImeVisible(reportedVisible = true, imeInsetBottom = 144, density = density))
        assertFalse(BubbleSurfaceGeometry.isImeVisible(reportedVisible = false, imeInsetBottom = 900, density = density))
    }

    @Test
    fun imeAvoidanceLiftsTheWindowAboveTheKeyboardButNotAboveTheSafeTop() {
        // 已经在面板之上：保持不动。
        assertEquals(500, BubbleSurfaceGeometry.imeAvoidY(500, 1500, 276, 104, density))
        // 上移到面板上沿之上并留出 12dp。
        assertEquals(1500 - 276 - 36, BubbleSurfaceGeometry.imeAvoidY(1500, 1500, 276, 104, density))
        // 面板上沿以上放不下整个窗口：只抬到可取范围的上界。
        assertEquals(104, BubbleSurfaceGeometry.imeAvoidY(1500, 400, 276, 104, density))
    }

    @Test
    fun badgeDirectionIsAUnitVectorAlongTheOffset() {
        val direction = BubbleSurfaceGeometry.badgeDirection(13.5f, 14.5f)
        assertEquals(1f, Math.hypot(direction.x.toDouble(), direction.y.toDouble()).toFloat(), 1e-6f)
        assertEquals(13.5f / 14.5f, direction.x / direction.y, 1e-6f)
        assertTrue(direction.x > 0f && direction.y > 0f)
    }

    @Test
    fun mirroredOffsetFlipsWhenDockedToTheRight() {
        assertEquals(112f, BubbleSurfaceGeometry.mirroredOffset(46f, 66f, dockedRight = false), 0f)
        assertEquals(-20f, BubbleSurfaceGeometry.mirroredOffset(46f, 66f, dockedRight = true), 0f)
    }

    @Test
    fun fittedBoundsKeepsTheAspectRatioInsideTheBox() {
        // 宽图以宽度为准，上下居中。
        assertEquals(
            BubbleSurfacePixelBounds(0, 5, 20, 15),
            BubbleSurfaceGeometry.fittedBounds(100, 50, 0f, 0f, 20f, 20f),
        )
        // 高图以高度为准，左右居中。
        assertEquals(
            BubbleSurfacePixelBounds(5, 0, 15, 20),
            BubbleSurfaceGeometry.fittedBounds(50, 100, 0f, 0f, 20f, 20f),
        )
    }

    @Test
    fun fittedBoundsFillsTheBoxWhenTheDrawableHasNoIntrinsicSize() {
        val expected = BubbleSurfacePixelBounds(3, 4, 13, 14)
        assertEquals(expected, BubbleSurfaceGeometry.fittedBounds(0, 0, 2.5f, 3.5f, 12.5f, 13.5f))
        assertEquals(expected, BubbleSurfaceGeometry.fittedBounds(-1, 10, 2.5f, 3.5f, 12.5f, 13.5f))
    }
}

// ==== 来源：logic/BubbleSurfaceGestureRulesTest.kt ====
class BubbleSurfaceGestureRulesTest {
    /** 1dp = 3px，便于把 dp 阈值换算成整数像素。 */
    private val density = 3f

    @Test
    fun thresholdsAreExpressedInDp() {
        assertEquals(66, BubbleSurfaceGeometry.dpToPx(BubbleSurfaceGestureRules.EXPAND_SWIPE_DP, density))
        assertEquals(240, BubbleSurfaceGeometry.dpToPx(BubbleSurfaceGestureRules.FLICK_MIN_DP, density))
        assertEquals(120, BubbleSurfaceGeometry.dpToPx(BubbleSurfaceGestureRules.QUICK_DISMISS_MIN_DP, density))
        assertEquals(1350, BubbleSurfaceGeometry.dpToPx(BubbleSurfaceGestureRules.QUICK_DISMISS_MIN_VELOCITY, density))
        assertEquals(114, BubbleSurfaceGeometry.dpToPx(BubbleSurfaceGestureRules.SWIPE_THRESHOLD_DP, density))
        assertEquals(450L, BubbleSurfaceGestureRules.LONG_PRESS_DELAY_MS)
    }

    @Test
    fun dragStartsOnlyBeyondTheTouchSlop() {
        assertFalse(BubbleSurfaceGestureRules.isDragStart(3f, 4f, touchSlopPx = 5))
        assertTrue(BubbleSurfaceGestureRules.isDragStart(3.1f, 4f, touchSlopPx = 5))
    }

    @Test
    fun coreTouchIncludesTheMarginAroundTheCore() {
        assertTrue(BubbleSurfaceGestureRules.isInsideTouchRadius(3f, 4f, touchRadiusPx = 5f))
        assertFalse(BubbleSurfaceGestureRules.isInsideTouchRadius(4f, 4f, touchRadiusPx = 5f))
    }

    @Test
    fun expandSwipeNeedsALongPressAndAClearlyVerticalUpwardMovement() {
        // 22dp = 66px，位移须超过它。
        val upward = -67f
        assertTrue(
            BubbleSurfaceGestureRules.isExpandSwipe(
                longPressHandled = true, dragging = false, distanceX = 0f, distanceY = upward, density = density,
            ),
        )
        assertFalse(
            BubbleSurfaceGestureRules.isExpandSwipe(
                longPressHandled = false, dragging = false, distanceX = 0f, distanceY = upward, density = density,
            ),
        )
        assertFalse(
            BubbleSurfaceGestureRules.isExpandSwipe(
                longPressHandled = true, dragging = true, distanceX = 0f, distanceY = upward, density = density,
            ),
        )
        // 位移刚好等于阈值，或横向占比过高。
        assertFalse(
            BubbleSurfaceGestureRules.isExpandSwipe(
                longPressHandled = true, dragging = false, distanceX = 0f, distanceY = -66f, density = density,
            ),
        )
        assertFalse(
            BubbleSurfaceGestureRules.isExpandSwipe(
                longPressHandled = true, dragging = false, distanceX = 100f, distanceY = -100f, density = density,
            ),
        )
    }

    @Test
    fun flickNeedsElapsedTimeDistanceAndVerticalDirection() {
        // 80dp = 240px，位移须超过它。
        val vertical = -241f
        assertTrue(releaseSwipe(elapsedMs = 220L, distanceX = 0f, distanceY = vertical, velocityY = 0f))
        assertFalse(releaseSwipe(elapsedMs = 221L, distanceX = 0f, distanceY = vertical, velocityY = 0f))
        assertFalse(releaseSwipe(elapsedMs = 220L, distanceX = 0f, distanceY = -240f, velocityY = 0f))
        assertFalse(releaseSwipe(elapsedMs = 220L, distanceX = 200f, distanceY = vertical, velocityY = 0f))
    }

    @Test
    fun quickDownDismissesAFastShortSwipe() {
        val velocity = 1350f
        assertTrue(releaseSwipe(elapsedMs = 900L, distanceX = 200f, distanceY = 241f, velocityY = velocity))
        // 速度不足、行程不足 40dp、横向占比过高、方向向上：都不收起。
        assertFalse(releaseSwipe(elapsedMs = 900L, distanceX = 200f, distanceY = 241f, velocityY = 1349f))
        assertFalse(releaseSwipe(elapsedMs = 900L, distanceX = 200f, distanceY = 119f, velocityY = velocity))
        assertFalse(releaseSwipe(elapsedMs = 900L, distanceX = 300f, distanceY = 241f, velocityY = velocity))
        assertFalse(releaseSwipe(elapsedMs = 900L, distanceX = 200f, distanceY = -241f, velocityY = velocity))
    }

    @Test
    fun slowLongDragIsNotASwipe() {
        assertFalse(releaseSwipe(elapsedMs = 1000L, distanceX = 0f, distanceY = 600f, velocityY = 0f))
    }

    @Test
    fun swipeThresholdSeparatesTapFromSwipe() {
        assertNull(BubbleSurfaceGestureRules.swipeOf(10f, -113f, density))
        assertEquals(BubbleSurfaceSwipe.ToEdge(-1), BubbleSurfaceGestureRules.swipeOf(-200f, 50f, density))
        assertEquals(BubbleSurfaceSwipe.ToEdge(1), BubbleSurfaceGestureRules.swipeOf(115f, 0f, density))
        assertEquals(BubbleSurfaceSwipe.Vertical(up = true), BubbleSurfaceGestureRules.swipeOf(20f, -200f, density))
        assertEquals(BubbleSurfaceSwipe.Vertical(up = false), BubbleSurfaceGestureRules.swipeOf(20f, 200f, density))
    }

    private fun releaseSwipe(elapsedMs: Long, distanceX: Float, distanceY: Float, velocityY: Float): Boolean =
        BubbleSurfaceGestureRules.isReleaseSwipe(
            elapsedMs = elapsedMs,
            distanceX = distanceX,
            distanceY = distanceY,
            velocityY = velocityY,
            density = density,
        )
}

// ==== 来源：logic/BubbleSurfacePermitsTest.kt ====
class BubbleSurfacePermitsTest {
    @Test
    fun timeoutIsPendingOnlyWhenNotSuspendedWithAPositiveDuration() {
        assertTrue(BubbleSurfacePermits.hasPendingTimeout(timeoutSuspended = false, timeoutSeconds = 3))
        assertFalse(BubbleSurfacePermits.hasPendingTimeout(timeoutSuspended = true, timeoutSeconds = 3))
        assertFalse(BubbleSurfacePermits.hasPendingTimeout(timeoutSuspended = false, timeoutSeconds = 0))
    }

    @Test
    fun onlyAnAttachedFloatingBubbleIsActive() {
        assertTrue(BubbleSurfacePermits.isFloatingActive(attached = true, dismissing = false, docked = false))
        assertFalse(BubbleSurfacePermits.isFloatingActive(attached = false, dismissing = false, docked = false))
        assertFalse(BubbleSurfacePermits.isFloatingActive(attached = true, dismissing = true, docked = false))
        assertFalse(BubbleSurfacePermits.isFloatingActive(attached = true, dismissing = false, docked = true))
    }

    @Test
    fun timeoutArmsOnlyForAnActiveFloatingBubbleWithAPendingDuration() {
        assertTrue(BubbleSurfacePermits.mayArmTimeout(true, false, false, false, 5))
        // 贴边气泡不计时。
        assertFalse(BubbleSurfacePermits.mayArmTimeout(true, false, true, false, 5))
        // 内容卡展示期间不计时。
        assertFalse(BubbleSurfacePermits.mayArmTimeout(true, false, false, true, 5))
        // 收起途中与未挂出时不计时。
        assertFalse(BubbleSurfacePermits.mayArmTimeout(true, true, false, false, 5))
        assertFalse(BubbleSurfacePermits.mayArmTimeout(false, false, false, false, 5))
        // 停留时长为零表示一直停留。
        assertFalse(BubbleSurfacePermits.mayArmTimeout(true, false, false, false, 0))
    }

    @Test
    fun motionStopsWhenDetachedDismissingOrSuppressedByTheContentCard() {
        assertTrue(BubbleSurfacePermits.isMotionAllowed(attached = true, dismissing = false, landingSuppressed = false))
        assertFalse(BubbleSurfacePermits.isMotionAllowed(attached = false, dismissing = false, landingSuppressed = false))
        assertFalse(BubbleSurfacePermits.isMotionAllowed(attached = true, dismissing = true, landingSuppressed = false))
        assertFalse(BubbleSurfacePermits.isMotionAllowed(attached = true, dismissing = false, landingSuppressed = true))
    }

    @Test
    fun breathingNeedsEveryQuietFloatingCondition() {
        fun breathe(
            continuousMotion: Boolean = true,
            attached: Boolean = true,
            dismissing: Boolean = false,
            landingSuppressed: Boolean = false,
            docked: Boolean = false,
            dimmed: Boolean = false,
            dragging: Boolean = false,
            bursting: Boolean = false,
        ) = BubbleSurfacePermits.mayBreathe(
            continuousMotion, attached, dismissing, landingSuppressed, docked, dimmed, dragging, bursting,
        )

        assertTrue(breathe())
        assertFalse(breathe(continuousMotion = false))
        assertFalse(breathe(attached = false))
        assertFalse(breathe(dismissing = true))
        assertFalse(breathe(landingSuppressed = true))
        assertFalse(breathe(docked = true))
        assertFalse(breathe(dimmed = true))
        assertFalse(breathe(dragging = true))
        assertFalse(breathe(bursting = true))
    }

    @Test
    fun landingRepeatsWithoutRegardToDraggingOrBursting() {
        fun repeatLanding(
            continuousMotion: Boolean = true,
            attached: Boolean = true,
            dismissing: Boolean = false,
            landingSuppressed: Boolean = false,
            docked: Boolean = false,
            dimmed: Boolean = false,
        ) = BubbleSurfacePermits.mayRepeatLanding(
            continuousMotion, attached, dismissing, landingSuppressed, docked, dimmed,
        )

        assertTrue(repeatLanding())
        assertFalse(repeatLanding(continuousMotion = false))
        assertFalse(repeatLanding(attached = false))
        assertFalse(repeatLanding(dismissing = true))
        assertFalse(repeatLanding(landingSuppressed = true))
        assertFalse(repeatLanding(docked = true))
        assertFalse(repeatLanding(dimmed = true))
    }
}

// ==== 来源：logic/BubbleTimeoutRulesTest.kt ====
class BubbleTimeoutRulesTest {
    @Test
    fun noticeOnlyAppliesToPlainNotificationsOnly() {
        assertTrue(BubbleTimeoutRules.noticeOnly(noticeOnlySetting = true, isSuggestion = false, isCall = false))
        // 即时建议点击即执行，窗口不能设为不接收触摸。
        assertFalse(BubbleTimeoutRules.noticeOnly(noticeOnlySetting = true, isSuggestion = true, isCall = false))
        // 来电必须可点、可接。
        assertFalse(BubbleTimeoutRules.noticeOnly(noticeOnlySetting = true, isSuggestion = false, isCall = true))
        assertFalse(BubbleTimeoutRules.noticeOnly(noticeOnlySetting = false, isSuggestion = false, isCall = false))
    }

    private fun plan(
        isCall: Boolean = false,
        keepsUntilDismissed: Boolean = false,
        noticeOnly: Boolean = false,
        deviceLocked: () -> Boolean = { false },
        screenInteractive: Boolean = true,
        autoDismiss: Boolean = true,
    ): BubbleTimeoutPlan =
        BubbleTimeoutRules.timeoutFor(
            isCall = isCall,
            keepsUntilDismissed = keepsUntilDismissed,
            noticeOnly = noticeOnly,
            deviceLocked = deviceLocked,
            screenInteractive = screenInteractive,
            autoDismiss = autoDismiss,
            timeoutSeconds = 5,
            dimOnTimeout = true,
            dismissOnTimeout = false,
        )

    @Test
    fun callAndPersistentSuggestionsNeverTimeOut() {
        assertEquals(BubbleTimeoutPlan(0, false), plan(isCall = true))
        assertEquals(BubbleTimeoutPlan(0, false), plan(keepsUntilDismissed = true))
    }

    @Test
    fun lockStateIsNotReadForCallAndPersistentSuggestions() {
        var reads = 0
        val lock = { reads++; false }
        plan(isCall = true, deviceLocked = lock)
        plan(keepsUntilDismissed = true, deviceLocked = lock)
        assertEquals(0, reads)
        plan(deviceLocked = lock)
        assertEquals(1, reads)
    }

    @Test
    fun lockedOrDarkScreenStopsTheTimer() {
        assertEquals(BubbleTimeoutPlan(0, false), plan(deviceLocked = { true }))
        assertEquals(BubbleTimeoutPlan(0, false), plan(screenInteractive = false))
        assertEquals(BubbleTimeoutPlan(0, false, notice = true), plan(noticeOnly = true, deviceLocked = { true }))
    }

    @Test
    fun timerStaysOffWhenAutoDismissIsDisabled() {
        assertEquals(BubbleTimeoutPlan(0, false), plan(autoDismiss = false))
    }

    @Test
    fun noticeOnlyTimesOutEvenWhenAutoDismissIsDisabled() {
        assertEquals(
            BubbleTimeoutPlan(5, false, dismiss = true, notice = true),
            plan(autoDismiss = false, noticeOnly = true),
        )
    }

    @Test
    fun plainNotificationFollowsTimeoutSettings() {
        assertEquals(BubbleTimeoutPlan(5, true, dismiss = false, notice = false), plan())
    }

    @Test
    fun autoDismissValidatorOnlyChecksScreenForNoticeOnly() {
        assertTrue(BubbleTimeoutRules.autoDismissAllowed(autoDismiss = true, headNoticeOnly = false, screenSuspended = false))
        // 只通知的气泡无法拖动也无法点击，到点必须照常收起。
        assertTrue(BubbleTimeoutRules.autoDismissAllowed(autoDismiss = false, headNoticeOnly = true, screenSuspended = false))
        assertFalse(BubbleTimeoutRules.autoDismissAllowed(autoDismiss = false, headNoticeOnly = false, screenSuspended = false))
        assertFalse(BubbleTimeoutRules.autoDismissAllowed(autoDismiss = true, headNoticeOnly = true, screenSuspended = true))
    }
}

// ==== 来源：logic/ClipboardAddressRulesTest.kt ====
/** 地址与坐标的识别门槛保持不变：地图应用复制的内容继续被识别，普通句子不产生地址建议。 */
class ClipboardAddressRulesTest {
    @Test
    fun completeAddressIsRecognized() {
        val address = "浙江省杭州市西湖区文三路138号"
        assertEquals(address, ClipboardAddressRules.address(address))
        assertEquals(address, ClipboardAddressRules.address("地址：" + address))
        assertNull(ClipboardAddressRules.address(null))
        assertNull(ClipboardAddressRules.address("西湖区"))
    }

    @Test
    fun placeCardPicksTheAddressLineAndSkipsMetadata() {
        val card = "某餐厅\n浙江省杭州市西湖区文三路138号\n电话：0571-88888888\n营业时间 9:00-21:00"
        assertEquals("浙江省杭州市西湖区文三路138号", ClipboardAddressRules.address(card))
        assertNull(ClipboardAddressRules.address("浙江省杭州市西湖区文三路138号 电话 0571-88888888"))
    }

    @Test
    fun sentencesAreNotAddresses() {
        assertNull(ClipboardAddressRules.address("今天的会议在市中心召开"))
        assertNull(ClipboardAddressRules.address("他住在西湖区的朋友家"))
        assertNull(ClipboardAddressRules.address("浙江省杭州市西湖区文三路138号。"))
    }

    @Test
    fun scoreReflectsAddressCompleteness() {
        assertEquals(5, ClipboardAddressRules.addressScore("浙江省杭州市西湖区文三路138号"))
        assertEquals(4, ClipboardAddressRules.addressScore("杭州市西湖区文三路"))
        assertEquals(4, ClipboardAddressRules.addressScore("西湖区文三路138号"))
        assertEquals(3, ClipboardAddressRules.addressScore("杭州市文三路138号"))
        assertEquals(2, ClipboardAddressRules.addressScore("文三路138号"))
        // 没有门牌号且缺少区 / 县，只有市与街道词不算地址。
        assertEquals(0, ClipboardAddressRules.addressScore("杭州市中心广场"))
        assertEquals(0, ClipboardAddressRules.addressScore("文三路"))
    }

    @Test
    fun englishAddressIsRecognized() {
        val line = "1600 Amphitheatre Pkwy, Mountain View, CA 94043"
        assertEquals(line, ClipboardAddressRules.address(line))
        assertEquals(6, ClipboardAddressRules.addressScore(line))
    }

    @Test
    fun coordinatePairIsNormalizedToLatitudeLongitude() {
        assertEquals("39.989643,116.481028", ClipboardAddressRules.coordinates("116.481028,39.989643"))
        assertEquals("39.989643,116.481028", ClipboardAddressRules.coordinates("39.989643，116.481028"))
        assertEquals("31.230400,121.473700", ClipboardAddressRules.coordinates("31.2304, 121.4737"))
        assertEquals("-33.865143,151.209900", ClipboardAddressRules.coordinates("-33.865143,151.209900"))
        // 两个数都超出纬度范围时不给出坐标。
        assertNull(ClipboardAddressRules.coordinates("100.500,200.500"))
    }

    @Test
    fun coordinatesNeedShortFreeTextWithoutLinks() {
        assertNull(ClipboardAddressRules.coordinates(null))
        assertNull(ClipboardAddressRules.coordinates(""))
        assertNull(ClipboardAddressRules.coordinates("https://example.com/116.481028,39.989643"))
        assertNull(
            ClipboardAddressRules.coordinates("位置 " + "x".repeat(200) + " 116.481028,39.989643"),
        )
    }
}

// ==== 来源：logic/ClipboardClassifyRulesTest.kt ====
/** 分类的先后顺序、早退条件与去重上限保持固定，气泡通知才按既有方式逐条给出剪贴板建议。 */
class ClipboardClassifyRulesTest {
    private fun kinds(text: String?): List<Int> =
        ClipboardClassifyRules.classifyAll(text).map { it.kind }

    @Test
    fun emptyTextGivesNothing() {
        assertTrue(ClipboardClassifyRules.classifyAll(null).isEmpty())
        assertTrue(ClipboardClassifyRules.classifyAll("").isEmpty())
        assertTrue(ClipboardClassifyRules.classifyAll(" \n ").isEmpty())
    }

    @Test
    fun textLongerThanLimitIsNotClassified() {
        val prefix = "https://example.com/"
        assertEquals(listOf(ClipboardKinds.LINK), kinds(prefix + "a".repeat(4096 - prefix.length)))
        assertTrue(
            ClipboardClassifyRules.classifyAll(prefix + "a".repeat(4097 - prefix.length)).isEmpty(),
        )
    }

    @Test
    fun placeCardKeepsCategoryOrder() {
        val text = "某餐厅 https://maps.example.com/p/1\n电话：0571-88888888\n地址：浙江省杭州市西湖区文三路138号"
        val results = ClipboardClassifyRules.classifyAll(text)
        assertEquals(
            listOf(ClipboardKinds.PHONE, ClipboardKinds.LINK, ClipboardKinds.ADDRESS),
            results.map { it.kind },
        )
        assertEquals(
            listOf("057188888888", "https://maps.example.com/p/1", "浙江省杭州市西湖区文三路138号"),
            results.map { it.value },
        )
        assertEquals(text, results[0].display)
        assertEquals("maps.example.com/p/1", results[1].display)
    }

    @Test
    fun deepLinkIsSkippedWhenAnHttpLinkExists() {
        val results =
            ClipboardClassifyRules.classifyAll("看这个 https://example.com/a 还有 snssdk1128://aweme/detail/123")
        assertEquals(listOf(ClipboardKinds.LINK), results.map { it.kind })
        assertEquals(listOf("https://example.com/a"), results.map { it.value })
    }

    @Test
    fun searchIsAddedOnlyWhenNothingElseMatches() {
        assertEquals(listOf(ClipboardKinds.SEARCH), kinds("无线耳机"))
        assertEquals(listOf(ClipboardKinds.LINK), kinds("https://example.com/a"))
        assertEquals(listOf(ClipboardKinds.PHONE), kinds("13800138000"))
    }

    @Test
    fun sameValueIsKeptOnceUnderTheEarlierCategory() {
        // 11 位数字同时符合电话号码与纯数字运单号：电话在前，同值的运单号不再重复给出。
        val results = ClipboardClassifyRules.classifyAll("13800138000")
        assertEquals(1, results.size)
        assertEquals(ClipboardKinds.PHONE, results.single().kind)
    }

    @Test
    fun resultsAreCappedAtMaxResults() {
        val text = (1..(ClipboardKinds.MAX_RESULTS + 2)).joinToString("\n") { "https://example.com/" + it }
        val results = ClipboardClassifyRules.classifyAll(text)
        assertEquals(ClipboardKinds.MAX_RESULTS, results.size)
        assertEquals(
            listOf("https://example.com/1", "https://example.com/2"),
            results.take(2).map { it.value },
        )
    }

    @Test
    fun xianyuShareTextRoutesTaobaoFamilyLinkToIdlefish() {
        val xianyu = ClipboardClassifyRules.classifyAll("闲鱼 https://m.tb.cn/h.abc").single()
        assertEquals(ClipboardKinds.SHOPPING, xianyu.kind)
        assertEquals("com.taobao.idlefish", xianyu.appPackage)

        val taobao = ClipboardClassifyRules.classifyAll("https://m.tb.cn/h.abc").single()
        assertEquals(ClipboardKinds.SHOPPING, taobao.kind)
        assertEquals("com.taobao.taobao", taobao.appPackage)
    }

    @Test
    fun nonLinkDisplayIsTheTruncatedOriginalText() {
        val text = "备注" + "x".repeat(200) + " 快递 SF1234567890123"
        val express = ClipboardClassifyRules.classifyAll(text).single()
        assertEquals(ClipboardKinds.EXPRESS, express.kind)
        assertEquals("SF1234567890123", express.value)
        assertEquals(140, express.display.length)
        assertEquals(text.substring(0, 140), express.display)
    }

    @Test
    fun singleCategoryTextsAreRecognized() {
        assertEquals(listOf(ClipboardKinds.COORDINATES), kinds("116.481028,39.989643"))
        assertEquals(listOf(ClipboardKinds.ADDRESS), kinds("浙江省杭州市西湖区文三路138号"))
        assertEquals(listOf(ClipboardKinds.EXPRESS), kinds("顺丰快递 SF1234567890123"))
        assertEquals(listOf(ClipboardKinds.PHONE), kinds("店铺\n电话：13800138000"))
        assertEquals(listOf(ClipboardKinds.APP_LINK), kinds("coolapk://feed/123"))
        assertEquals(
            "com.coolapk.market",
            ClipboardClassifyRules.classifyAll("coolapk://feed/123").single().appPackage,
        )
    }
}

// ==== 来源：logic/ClipboardExpressRulesTest.kt ====
/** 快递单号的识别范围保持不变：既有的单号格式继续被识别，普通数字不产生建议。 */
class ClipboardExpressRulesTest {
    @Test
    fun trackingNumbersAreNormalized() {
        assertEquals("SF1234567890123", ClipboardExpressRules.expressNumber("SF1234567890123"))
        assertEquals("SF1234567890123", ClipboardExpressRules.expressNumber("sf1234567890123"))
        assertEquals("YT778912345678", ClipboardExpressRules.expressNumber("YT 7789 1234 5678"))
        assertEquals("EE123456789AA", ClipboardExpressRules.expressNumber("ee123456789aa"))
        assertEquals("7731466401128", ClipboardExpressRules.expressNumber("7731 4664 01128"))
    }

    @Test
    fun trackingNumberInsideShareTextIsExtracted() {
        assertEquals("SF1234567890123", ClipboardExpressRules.expressNumber("顺丰快递单号 sf1234567890123"))
        // 关键词后面的数字片段长度不足，不算运单号。
        assertNull(ClipboardExpressRules.expressNumber("快递 12345678"))
    }

    @Test
    fun plainNumbersAndWordsAreRejected() {
        assertNull(ClipboardExpressRules.expressNumber(null))
        assertNull(ClipboardExpressRules.expressNumber("123456789"))
        assertNull(ClipboardExpressRules.expressNumber("无线耳机"))
    }
}

// ==== 来源：logic/ClipboardLinkRulesTest.kt ====
/** 链接的提取、正文与归属应用保持不变，分享链接继续落到对应应用而不是浏览器。 */
class ClipboardLinkRulesTest {
    @Test
    fun firstUrlIgnoresSurroundingShareText() {
        assertEquals(
            "https://v.douyin.com/iRNBho6/",
            ClipboardLinkRules.firstUrl("7.88 复制打开抖音 https://v.douyin.com/iRNBho6/ xyz"),
        )
        assertEquals("https://example.com/a", ClipboardLinkRules.firstUrl("看这个 https://example.com/a。还有"))
        assertEquals("https://example.com/a", ClipboardLinkRules.firstUrl("https://example.com/a."))
    }

    @Test
    fun bareHostBecomesHttpsLink() {
        assertEquals("https://example.com", ClipboardLinkRules.firstUrl("example.com"))
        assertEquals("https://example.com/path?q=1", ClipboardLinkRules.firstUrl("example.com/path?q=1"))
        assertEquals("https://example.com", ClipboardLinkRules.allUrls("example.com").single())
        assertNull(ClipboardLinkRules.firstUrl("localhost"))
        assertNull(ClipboardLinkRules.firstUrl("没有链接"))
        assertNull(ClipboardLinkRules.firstUrl(null))
        assertTrue(ClipboardLinkRules.allUrls("没有链接").isEmpty())
    }

    @Test
    fun allUrlsKeepsOrderAndDropsRepeats() {
        assertEquals(
            listOf("https://b23.tv/AbCdEf", "https://v.douyin.com/iRNBho6/"),
            ClipboardLinkRules.allUrls(
                "https://b23.tv/AbCdEf https://b23.tv/AbCdEf https://v.douyin.com/iRNBho6/",
            ),
        )
        val many =
            (1..(ClipboardKinds.MAX_RESULTS + 2)).joinToString(" ") { "https://example.com/" + it }
        assertEquals(ClipboardKinds.MAX_RESULTS, ClipboardLinkRules.allUrls(many).size)
    }

    @Test
    fun linkDisplayKeepsPathAndTruncates() {
        assertEquals("weibo.com/a1", ClipboardLinkRules.linkDisplay("https://weibo.com/a1"))
        val display = ClipboardLinkRules.linkDisplay("https://example.com/" + "a".repeat(100))
        assertEquals(64, display.length)
        assertEquals("example.com/" + "a".repeat(51) + "…", display)
    }

    @Test
    fun deepLinkRequiresNonHttpSchemeAndPayload() {
        assertEquals("coolapk://feed/123", ClipboardLinkRules.deepLink("coolapk://feed/123"))
        assertNull(ClipboardLinkRules.deepLink("https://example.com/a"))
        assertNull(ClipboardLinkRules.deepLink("ab://x"))
        assertNull(ClipboardLinkRules.deepLink("看这个 coolapk://feed/123"))
        assertNull(ClipboardLinkRules.deepLink(null))
    }

    @Test
    fun hostOfNormalizesTheHost() {
        assertEquals("example.com", ClipboardLinkRules.hostOf("https://User@Example.COM:8080/path?q=1#frag"))
        assertEquals("example.com", ClipboardLinkRules.hostOf("example.com/a"))
        assertNull(ClipboardLinkRules.hostOf("https://"))
        assertNull(ClipboardLinkRules.hostOf(null))
    }

    @Test
    fun stripUrlsLeavesTheRestOfTheText() {
        assertEquals(
            "某餐厅  \n电话：0571-88888888",
            ClipboardLinkRules.stripUrls("某餐厅 https://maps.example.com/p/1\n电话：0571-88888888"),
        )
    }

    @Test
    fun shareHostsMapToTheirApps() {
        assertEquals(
            "com.phoenix.read",
            ClipboardLinkApps.appPackageForUrl("https://applink.changdunovel.com/abc123"),
        )
        assertEquals(
            "com.ss.android.ugc.aweme",
            ClipboardLinkApps.appPackageForUrl("7.88 复制打开抖音 https://v.douyin.com/iRNBho6/ xyz"),
        )
        assertNull(ClipboardLinkApps.appPackageForUrl("https://example.invalid/abc"))
        assertNull(ClipboardLinkApps.appPackageForUrl(null))
    }

    @Test
    fun shoppingAndTaobaoFamilyHosts() {
        assertTrue(ClipboardLinkApps.isShoppingUrl("https://mobile.yangkeduo.com/goods.html?goods_id=1"))
        assertTrue(ClipboardLinkApps.isShoppingUrl("https://m.tb.cn/h.abc"))
        assertFalse(ClipboardLinkApps.isShoppingUrl("https://notjd.com"))
        assertTrue(ClipboardLinkApps.isTaobaoFamilyHost("https://m.tb.cn/h.abc"))
        assertFalse(ClipboardLinkApps.isTaobaoFamilyHost("https://www.tmall.hk/x"))
        assertFalse(ClipboardLinkApps.isTaobaoFamilyHost(null))
    }

    @Test
    fun schemesMapToTheirApps() {
        assertEquals("com.coolapk.market", ClipboardLinkApps.appPackageForScheme("coolapk://feed/123"))
        assertEquals(
            "com.taobao.taobao",
            ClipboardLinkApps.appPackageForScheme("tbopen://m.taobao.com/tbopen/index.html?a=1"),
        )
        assertNull(ClipboardLinkApps.appPackageForScheme("geo:37.4,122.1"))
        assertNull(ClipboardLinkApps.appPackageForScheme("unknown://abc"))
        assertNull(ClipboardLinkApps.appPackageForScheme(null))
    }

    @Test
    fun xianyuMarkerIsCaseInsensitive() {
        assertTrue(ClipboardLinkApps.isXianyuShare("【闲鱼】https://m.tb.cn/h.abc"))
        assertTrue(ClipboardLinkApps.isXianyuShare("Goofish share"))
        assertFalse(ClipboardLinkApps.isXianyuShare("https://m.tb.cn/h.abc"))
    }
}

// ==== 来源：logic/ClipboardPayloadRulesTest.kt ====
/** 载荷判定、条目合并与类别标签保持不变：两条来路据此得到同一份文本与同一组类别数值。 */
class ClipboardPayloadRulesTest {
    @Test
    fun fileAndUriPayloadsAreExcluded() {
        assertTrue(ClipboardPayloadRules.isFileOrUriPayload("/storage/emulated/0/Download/a.pdf"))
        assertTrue(ClipboardPayloadRules.isFileOrUriPayload("content://media/external/file/1"))
        assertTrue(ClipboardPayloadRules.isFileOrUriPayload("file:///sdcard/a.jpg"))
        assertTrue(ClipboardPayloadRules.isFileOrUriPayload("media://external/file/1"))
        assertTrue(ClipboardPayloadRules.isFileOrUriPayload("storage/emulated/0/a.pdf"))
    }

    @Test
    fun emptyTextIsNotExecutable() {
        assertTrue(ClipboardPayloadRules.isFileOrUriPayload(null))
        assertTrue(ClipboardPayloadRules.isFileOrUriPayload(""))
        assertTrue(ClipboardPayloadRules.isFileOrUriPayload("   "))
    }

    @Test
    fun ordinaryTextIsNotFilePayload() {
        assertFalse(ClipboardPayloadRules.isFileOrUriPayload("https://example.com/a"))
        assertFalse(ClipboardPayloadRules.isFileOrUriPayload("13800138000"))
        // 只有以路径开头才算文件载荷，正文中间出现路径不影响。
        assertFalse(ClipboardPayloadRules.isFileOrUriPayload("正文 /storage/emulated/0/a.pdf"))
    }

    @Test
    fun itemsAreJoinedInOrderWithoutRepeats() {
        val parts = listOf(
            "https://b23.tv/AbCdEf",
            " https://v.douyin.com/iRNBho6/ ",
            "https://b23.tv/AbCdEf",
            "",
            null,
        )
        assertEquals(
            "https://b23.tv/AbCdEf\nhttps://v.douyin.com/iRNBho6/",
            ClipboardPayloadRules.textOf(parts.size) { parts[it] },
        )
    }

    @Test
    fun singleItemIsTrimmedAndEmptyClipReadsNothing() {
        assertEquals("无线耳机", ClipboardPayloadRules.textOf(1) { "  无线耳机  " })
        assertEquals("", ClipboardPayloadRules.textOf(1) { null })
        var read = false
        assertEquals("", ClipboardPayloadRules.textOf(0) { read = true; "x" })
        assertFalse(read)
    }

    @Test
    fun kindValuesAreStable() {
        assertEquals(1, ClipboardKinds.PHONE)
        assertEquals(2, ClipboardKinds.EXPRESS)
        assertEquals(3, ClipboardKinds.LINK)
        assertEquals(4, ClipboardKinds.SHOPPING)
        assertEquals(5, ClipboardKinds.APP_LINK)
        assertEquals(6, ClipboardKinds.ADDRESS)
        assertEquals(7, ClipboardKinds.COORDINATES)
        assertEquals(8, ClipboardKinds.SEARCH)
        assertEquals(4, ClipboardKinds.MAX_RESULTS)
    }

    @Test
    fun kindTagsAreStable() {
        assertEquals("phone", ClipboardKinds.tagOf(ClipboardKinds.PHONE))
        assertEquals("express", ClipboardKinds.tagOf(ClipboardKinds.EXPRESS))
        assertEquals("link", ClipboardKinds.tagOf(ClipboardKinds.LINK))
        assertEquals("shopping", ClipboardKinds.tagOf(ClipboardKinds.SHOPPING))
        assertEquals("app_link", ClipboardKinds.tagOf(ClipboardKinds.APP_LINK))
        assertEquals("address", ClipboardKinds.tagOf(ClipboardKinds.ADDRESS))
        assertEquals("coordinates", ClipboardKinds.tagOf(ClipboardKinds.COORDINATES))
        assertEquals("search", ClipboardKinds.tagOf(ClipboardKinds.SEARCH))
        assertEquals("99", ClipboardKinds.tagOf(99))
    }
}

// ==== 来源：logic/ClipboardPhoneRulesTest.kt ====
/** 电话号码的判定与规整保持不变：建议里给出的号码必须仍可直接拨出。 */
class ClipboardPhoneRulesTest {
    @Test
    fun separatorsAndPrefixesAreRemoved() {
        assertEquals("13800138000", ClipboardPhoneRules.phoneNumber("138 0013 8000"))
        assertEquals("13800138000", ClipboardPhoneRules.phoneNumber("tel:13800138000"))
        assertEquals("01012345678", ClipboardPhoneRules.phoneNumber("010-12345678"))
        assertEquals("+8613800138000", ClipboardPhoneRules.phoneNumber("+86 138 0013 8000"))
        assertEquals("+8613800138000", ClipboardPhoneRules.phoneNumber("008613800138000"))
        assertEquals("4001234567", ClipboardPhoneRules.phoneNumber("400-123-4567"))
        assertEquals("12345", ClipboardPhoneRules.phoneNumber("12345"))
    }

    @Test
    fun nonNumbersAreRejected() {
        assertNull(ClipboardPhoneRules.phoneNumber(null))
        assertNull(ClipboardPhoneRules.phoneNumber("无线耳机"))
        assertNull(ClipboardPhoneRules.phoneNumber("123"))
        assertNull(ClipboardPhoneRules.phoneNumber("1380013800"))
        assertNull(ClipboardPhoneRules.phoneNumber("1380013800013800138000222"))
    }

    @Test
    fun firstStandalonePhoneLineWins() {
        assertEquals(
            "057188888888",
            ClipboardPhoneRules.phoneInLines("某餐厅\n电话：0571-88888888\n营业时间 9:00"),
        )
        assertEquals("13800138000", ClipboardPhoneRules.phoneInLines("店铺\n手机: 138 0013 8000"))
        assertEquals(
            "13800138000",
            ClipboardPhoneRules.phoneInLines("电话：13800138000\n电话：13900139000"),
        )
    }

    @Test
    fun textWithoutLineBreakHasNoPhoneLine() {
        // 没有换行时整段文本已经由 phoneNumber 判定过，这里不再重复识别。
        assertNull(ClipboardPhoneRules.phoneInLines(null))
        assertNull(ClipboardPhoneRules.phoneInLines("电话 13800138000"))
        assertNull(ClipboardPhoneRules.phoneInLines("某餐厅\n营业时间 9:00"))
    }
}

// ==== 来源：logic/ClipboardSearchRulesTest.kt ====
/** 普通文字搜索的范围保持不变：一个词或一小段话可搜，口令样式的片段与无意义文本不产生建议。 */
class ClipboardSearchRulesTest {
    @Test
    fun wordsAndShortPassagesBecomeSearchQueries() {
        assertEquals("无线耳机", ClipboardSearchRules.searchQuery("无线耳机"))
        assertEquals("测", ClipboardSearchRules.searchQuery("测"))
        assertEquals(
            "明天 下午三点 开会 记得带电脑",
            ClipboardSearchRules.searchQuery("  明天   下午三点 开会\n记得带电脑 "),
        )
        assertEquals("明天 下午三点 开会", ClipboardSearchRules.searchQuery("明天\u3000下午三点 开会"))
    }

    @Test
    fun textWithoutLettersOrHanIsRejected() {
        assertNull(ClipboardSearchRules.searchQuery(null))
        assertNull(ClipboardSearchRules.searchQuery("   "))
        assertNull(ClipboardSearchRules.searchQuery("123456"))
        assertNull(ClipboardSearchRules.searchQuery("！！！"))
        assertNull(ClipboardSearchRules.searchQuery("😀😀"))
    }

    @Test
    fun overlongTextIsRejected() {
        assertNull(ClipboardSearchRules.searchQuery("测".repeat(121)))
        assertEquals("测".repeat(120), ClipboardSearchRules.searchQuery("测".repeat(120)))
    }

    @Test
    fun longUnbrokenNonHanTokenIsRejected() {
        // 较长、无空格且不含汉字的片段更像口令、密钥或哈希，不作为搜索建议。
        assertNull(ClipboardSearchRules.searchQuery("a".repeat(41)))
        assertEquals("a".repeat(40), ClipboardSearchRules.searchQuery("a".repeat(40)))
        val passage = "a".repeat(60) + " " + "b"
        assertEquals(passage, ClipboardSearchRules.searchQuery(passage))
        assertEquals("测".repeat(60), ClipboardSearchRules.searchQuery("测".repeat(60)))
    }
}

// ==== 来源：logic/ImmediateSuggestionClipboardRulesTest.kt ====
/** 「复制内容」建议纯判定的单测：整批签名、建议编号、正文与标题、链接打开目标的优先级。 */
class ImmediateSuggestionClipboardRulesTest {
    private val kindTag: (Int) -> String = { kind ->
        when (kind) {
            1 -> "phone"
            3 -> "link"
            4 -> "shopping"
            else -> "other"
        }
    }

    // ---- 整批签名 ----

    @Test
    fun signatureJoinsNonEmptyItems() {
        val items =
            listOf(
                ImmediateSuggestionClipItem(3, "https://a.com"),
                ImmediateSuggestionClipItem(9, ""),
                ImmediateSuggestionClipItem(1, "13800138000"),
            )
        assertEquals("3=https://a.com;1=13800138000", ImmediateSuggestionClipboardRules.signatureOf(items))
    }

    @Test
    fun signatureOfEmptyBatchIsEmpty() {
        assertEquals("", ImmediateSuggestionClipboardRules.signatureOf(emptyList()))
    }

    @Test
    fun signatureDistinguishesBatchOrder() {
        val first = listOf(ImmediateSuggestionClipItem(3, "https://a.com"), ImmediateSuggestionClipItem(3, "https://b.com"))
        val second = listOf(ImmediateSuggestionClipItem(3, "https://b.com"), ImmediateSuggestionClipItem(3, "https://a.com"))
        assertFalse(
            ImmediateSuggestionClipboardRules.signatureOf(first) == ImmediateSuggestionClipboardRules.signatureOf(second),
        )
    }

    // ---- 建议编号 ----

    @Test
    fun singleOccurrenceKindHasPlainId() {
        val ids = ImmediateSuggestionClipboardRules.suggestionIds(listOf(ImmediateSuggestionClipItem(3, "a")), kindTag)
        assertEquals(listOf("clipboard:link"), ids)
    }

    @Test
    fun repeatedKindIsNumberedInOrder() {
        val items = listOf(ImmediateSuggestionClipItem(3, "a"), ImmediateSuggestionClipItem(3, "b"), ImmediateSuggestionClipItem(3, "c"))
        val ids = ImmediateSuggestionClipboardRules.suggestionIds(items, kindTag)
        assertEquals(listOf("clipboard:link:1", "clipboard:link:2", "clipboard:link:3"), ids)
    }

    @Test
    fun mixedKindsNumberOnlyRepeatedOnes() {
        val items =
            listOf(
                ImmediateSuggestionClipItem(3, "a"),
                ImmediateSuggestionClipItem(4, "b"),
                ImmediateSuggestionClipItem(3, "c"),
            )
        val ids = ImmediateSuggestionClipboardRules.suggestionIds(items, kindTag)
        assertEquals(listOf("clipboard:link:1", "clipboard:shopping", "clipboard:link:2"), ids)
    }

    // ---- 正文与标题 ----

    @Test
    fun searchBodyTruncatesAfterFortyChars() {
        assertEquals("a".repeat(40), ImmediateSuggestionClipboardRules.searchBody("a".repeat(40)))
        assertEquals("b".repeat(40) + "…", ImmediateSuggestionClipboardRules.searchBody("b".repeat(41)))
        assertEquals("关键词", ImmediateSuggestionClipboardRules.searchBody("关键词"))
    }

    @Test
    fun linkBodyPrefersDisplayThenHostThenValue() {
        assertEquals("分享文本", ImmediateSuggestionClipboardRules.linkBody("分享文本", "a.com", "https://a.com/x"))
        assertEquals("a.com", ImmediateSuggestionClipboardRules.linkBody("", "a.com", "https://a.com/x"))
        assertEquals("https://a.com/x", ImmediateSuggestionClipboardRules.linkBody("", null, "https://a.com/x"))
        assertEquals("https://a.com/x", ImmediateSuggestionClipboardRules.linkBody("", "", "https://a.com/x"))
    }

    @Test
    fun openAppTitleWrapsLabel() {
        assertEquals("用淘宝打开", ImmediateSuggestionClipboardRules.openAppTitle("淘宝"))
    }

    @Test
    fun browserFallbackTitleNamesBrowserWhenAvailable() {
        var labelReads = 0
        val title =
            ImmediateSuggestionClipboardRules.browserFallbackTitle(shopping = true) {
                labelReads++
                "Chrome"
            }
        assertEquals("用Chrome打开", title)
        assertEquals(1, labelReads)
    }

    @Test
    fun browserFallbackTitleFallsBackByKind() {
        assertEquals("打开购物链接", ImmediateSuggestionClipboardRules.browserFallbackTitle(shopping = true) { null })
        assertEquals("打开链接", ImmediateSuggestionClipboardRules.browserFallbackTitle(shopping = false) { null })
    }

    @Test
    fun appLinkHostAddsPrefixOnlyOnce() {
        assertEquals("applink.example.com", ImmediateSuggestionClipboardRules.appLinkHost("example.com"))
        assertNull(ImmediateSuggestionClipboardRules.appLinkHost("applink.example.com"))
        assertNull(ImmediateSuggestionClipboardRules.appLinkHost(null))
    }

    @Test
    fun browserPackageNameRecognition() {
        assertTrue(ImmediateSuggestionClipboardRules.isBrowserPackageName("com.android.browser"))
        assertTrue(ImmediateSuggestionClipboardRules.isBrowserPackageName("com.android.chrome"))
        assertTrue(ImmediateSuggestionClipboardRules.isBrowserPackageName("mark.via"))
        assertTrue(ImmediateSuggestionClipboardRules.isBrowserPackageName("com.UCMobile"))
        assertTrue(ImmediateSuggestionClipboardRules.isBrowserPackageName("com.quark.browser"))
        assertFalse(ImmediateSuggestionClipboardRules.isBrowserPackageName("com.taobao.idlefish"))
        assertFalse(ImmediateSuggestionClipboardRules.isBrowserPackageName("com.miui.home"))
    }

    // ---- 链接打开目标的优先级 ----

    @Test
    fun linkTargetPrefersAppHandlingOriginalLink() {
        var appLinkReads = 0
        var browserReads = 0
        val target =
            ImmediateSuggestionClipboardRules.linkTarget(
                appPackage = "com.example.app",
                isInstalled = { true },
                resolveInApp = { "original" },
                resolveAppLinkInApp = { appLinkReads++; null },
                firstNonBrowser = { browserReads++; null },
            )
        assertEquals("original", target)
        assertEquals(0, appLinkReads)
        assertEquals(0, browserReads)
    }

    @Test
    fun linkTargetTriesAppLinkDomainNext() {
        val target =
            ImmediateSuggestionClipboardRules.linkTarget(
                appPackage = "com.example.app",
                isInstalled = { true },
                resolveInApp = { null },
                resolveAppLinkInApp = { "applink" },
                firstNonBrowser = { "browser-only" },
            )
        assertEquals("applink", target)
    }

    @Test
    fun linkTargetFallsBackToFirstNonBrowser() {
        var installReads = 0
        val target =
            ImmediateSuggestionClipboardRules.linkTarget(
                appPackage = "com.example.app",
                isInstalled = { installReads++; true },
                resolveInApp = { null },
                resolveAppLinkInApp = { null },
                firstNonBrowser = { "first-non-browser" },
            )
        assertEquals("first-non-browser", target)
        assertEquals(1, installReads)
    }

    @Test
    fun linkTargetSkipsAppLayersWhenAppMissingOrNotInstalled() {
        var appReads = 0
        val withoutPackage =
            ImmediateSuggestionClipboardRules.linkTarget<String>(
                appPackage = null,
                isInstalled = { true },
                resolveInApp = { appReads++; "original" },
                resolveAppLinkInApp = { appReads++; "applink" },
                firstNonBrowser = { "first-non-browser" },
            )
        val notInstalled =
            ImmediateSuggestionClipboardRules.linkTarget<String>(
                appPackage = "com.example.app",
                isInstalled = { false },
                resolveInApp = { appReads++; "original" },
                resolveAppLinkInApp = { appReads++; "applink" },
                firstNonBrowser = { "first-non-browser" },
            )
        assertEquals("first-non-browser", withoutPackage)
        assertEquals("first-non-browser", notInstalled)
        assertEquals(0, appReads)
    }

    @Test
    fun linkTargetReturnsNullWhenNothingHandlesLink() {
        val target =
            ImmediateSuggestionClipboardRules.linkTarget<String>(
                appPackage = "com.example.app",
                isInstalled = { true },
                resolveInApp = { null },
                resolveAppLinkInApp = { null },
                firstNonBrowser = { null },
            )
        assertNull(target)
    }
}

// ==== 来源：logic/ImmediateSuggestionDedupeWindowsTest.kt ====
/**
 * 即时建议去重窗口的单测：文件保存按路径去重，复制内容按整批签名去重。
 * 时钟由测试注入，窗口边界按 [ImmediateSuggestionClipboardDedupe] 的 2.5 秒取值核对。
 */
class ImmediateSuggestionDedupeWindowsTest {
    private var now = 0L
    private var clockReads = 0L
    private val clock = { clockReads++; now }

    // ---- 文件保存 ----

    @Test
    fun savedFileAcceptsFirstArrival() {
        val dedupe = ImmediateSuggestionFileSaveDedupe(clock)
        assertTrue(dedupe.accepts("/storage/emulated/0/a.pdf"))
    }

    @Test
    fun savedFileRejectsSamePathInsideWindow() {
        val dedupe = ImmediateSuggestionFileSaveDedupe(clock)
        dedupe.accepts("/storage/emulated/0/a.pdf")
        now = 2_499L
        assertFalse(dedupe.accepts("/storage/emulated/0/a.pdf"))
    }

    @Test
    fun savedFileAcceptsSamePathAtWindowEnd() {
        val dedupe = ImmediateSuggestionFileSaveDedupe(clock)
        dedupe.accepts("/storage/emulated/0/a.pdf")
        now = 2_500L
        assertTrue(dedupe.accepts("/storage/emulated/0/a.pdf"))
    }

    @Test
    fun savedFileAcceptsDifferentPathImmediately() {
        val dedupe = ImmediateSuggestionFileSaveDedupe(clock)
        dedupe.accepts("/storage/emulated/0/a.pdf")
        assertTrue(dedupe.accepts("/storage/emulated/0/b.pdf"))
    }

    @Test
    fun rejectedSavedFileDoesNotExtendWindow() {
        val dedupe = ImmediateSuggestionFileSaveDedupe(clock)
        dedupe.accepts("/storage/emulated/0/a.pdf")
        now = 2_400L
        assertFalse(dedupe.accepts("/storage/emulated/0/a.pdf"))
        // 窗口仍从首次被接受的时刻算起：2.5 秒整即放行。
        now = 2_500L
        assertTrue(dedupe.accepts("/storage/emulated/0/a.pdf"))
    }

    @Test
    fun savedFileReadsClockOnEveryArrival() {
        val dedupe = ImmediateSuggestionFileSaveDedupe(clock)
        dedupe.accepts("/storage/emulated/0/a.pdf")
        dedupe.accepts("/storage/emulated/0/a.pdf")
        assertEquals(2L, clockReads)
    }

    // ---- 复制内容 ----

    @Test
    fun emptyClipboardSignatureIsNeverDuplicate() {
        val dedupe = ImmediateSuggestionClipboardDedupe(clock)
        dedupe.markShown("")
        assertFalse(dedupe.isDuplicate(""))
        // 空签名不读取时钟。
        assertEquals(1L, clockReads)
    }

    @Test
    fun firstClipboardBatchIsNotDuplicate() {
        val dedupe = ImmediateSuggestionClipboardDedupe(clock)
        assertFalse(dedupe.isDuplicate("3=https://a.com"))
    }

    @Test
    fun shownBatchIsDuplicateInsideWindow() {
        val dedupe = ImmediateSuggestionClipboardDedupe(clock)
        dedupe.markShown("3=https://a.com;3=https://b.com")
        now = 2_499L
        assertTrue(dedupe.isDuplicate("3=https://a.com;3=https://b.com"))
    }

    @Test
    fun shownBatchIsNewAtWindowEnd() {
        val dedupe = ImmediateSuggestionClipboardDedupe(clock)
        dedupe.markShown("3=https://a.com")
        now = 2_500L
        assertFalse(dedupe.isDuplicate("3=https://a.com"))
    }

    @Test
    fun differentBatchIsNotDuplicate() {
        val dedupe = ImmediateSuggestionClipboardDedupe(clock)
        dedupe.markShown("3=https://a.com")
        // 只看第一条会把「一次复制多条链接」判错，因此签名按整批比较。
        assertFalse(dedupe.isDuplicate("3=https://a.com;1=13800138000"))
    }

    @Test
    fun duplicateCheckDoesNotRefreshWindow() {
        val dedupe = ImmediateSuggestionClipboardDedupe(clock)
        dedupe.markShown("3=https://a.com")
        now = 2_400L
        assertTrue(dedupe.isDuplicate("3=https://a.com"))
        now = 2_500L
        assertFalse(dedupe.isDuplicate("3=https://a.com"))
    }

    @Test
    fun clipboardClockIsReadOnlyForRepeatedSignature() {
        val dedupe = ImmediateSuggestionClipboardDedupe(clock)
        clockReads = 0L
        assertFalse(dedupe.isDuplicate("3=https://a.com"))
        assertEquals(0L, clockReads)
        dedupe.markShown("3=https://a.com")
        clockReads = 0L
        assertFalse(dedupe.isDuplicate("1=13800138000"))
        assertEquals(0L, clockReads)
        assertTrue(dedupe.isDuplicate("3=https://a.com"))
        assertEquals(1L, clockReads)
    }
}

// ==== 来源：logic/ImmediateSuggestionTorchStateTest.kt ====
/**
 * 手电筒开启状态跟踪与「打开手电」建议撤回条件的单测（无 Android 依赖）。
 *
 * 回归场景：手电筒持续开启时建议常驻；最后一个摄像头关灯才撤回；
 * 还有摄像头开着时，个别关灯不能让建议消失。
 */
class ImmediateSuggestionTorchStateTest {
    private val state = ImmediateSuggestionTorchState()

    @Test
    fun torchOnSchedulesSuggestion() {
        assertEquals(ImmediateSuggestionTorchStep.ScheduleSuggestion, state.onTorchModeChanged("0", true))
        assertEquals(setOf("0"), state.activeCameraIds)
    }

    @Test
    fun everyTorchOnReschedules() {
        state.onTorchModeChanged("0", true)
        assertEquals(ImmediateSuggestionTorchStep.ScheduleSuggestion, state.onTorchModeChanged("1", true))
        assertEquals(ImmediateSuggestionTorchStep.ScheduleSuggestion, state.onTorchModeChanged("1", true))
        assertEquals(setOf("0", "1"), state.activeCameraIds)
    }

    @Test
    fun torchOffWhileAnotherStaysOnChangesNothing() {
        state.onTorchModeChanged("0", true)
        state.onTorchModeChanged("1", true)
        assertEquals(ImmediateSuggestionTorchStep.Unchanged, state.onTorchModeChanged("0", false))
        assertEquals(setOf("1"), state.activeCameraIds)
    }

    @Test
    fun lastTorchOffDismissesSuggestion() {
        state.onTorchModeChanged("0", true)
        state.onTorchModeChanged("1", true)
        state.onTorchModeChanged("0", false)
        assertEquals(ImmediateSuggestionTorchStep.DismissSuggestion, state.onTorchModeChanged("1", false))
        assertTrue(state.activeCameraIds.isEmpty())
    }

    @Test
    fun torchOffWithoutActiveTorchStillDismisses() {
        // 开启事件早于监听注册时，注入侧没有记录到开启状态；关灯回调到达时同样撤回，建议不会残留。
        assertEquals(ImmediateSuggestionTorchStep.DismissSuggestion, state.onTorchModeChanged("0", false))
    }

    @Test
    fun torchOnAfterDismissSchedulesAgain() {
        state.onTorchModeChanged("0", true)
        state.onTorchModeChanged("0", false)
        assertEquals(ImmediateSuggestionTorchStep.ScheduleSuggestion, state.onTorchModeChanged("0", true))
    }
}

// ==== 来源：logic/ImmediateSuggestionTriggerRulesTest.kt ====
/**
 * 即时建议各场景触发与撤回条件的单测。
 *
 * 宿主读取以计数的 lambda 代替：既验证结论，也验证按需读取（前置条件不满足时不读取其后的宿主状态）。
 */
class ImmediateSuggestionTriggerRulesTest {
    // ---- 打开手电 ----

    @Test
    fun torchDisabledSkipsTorchStateAndForeground() {
        var torchReads = 0
        var foregroundReads = 0
        val allowed =
            ImmediateSuggestionTriggerRules.torchSuggestionAllowed(
                isEnabled = { false },
                torchActive = { torchReads++; true },
                foregroundPackage = { foregroundReads++; "com.android.camera" },
            )
        assertFalse(allowed)
        assertEquals(0, torchReads)
        assertEquals(0, foregroundReads)
    }

    @Test
    fun torchOffSkipsForegroundRead() {
        var foregroundReads = 0
        val allowed =
            ImmediateSuggestionTriggerRules.torchSuggestionAllowed(
                isEnabled = { true },
                torchActive = { false },
                foregroundPackage = { foregroundReads++; null },
            )
        assertFalse(allowed)
        assertEquals(0, foregroundReads)
    }

    @Test
    fun torchOnIsBlockedOnlyInCameraForeground() {
        assertFalse(torchAllowed(enabled = true, torchActive = true, foreground = "com.android.camera"))
        assertFalse(torchAllowed(enabled = true, torchActive = true, foreground = "Com.Oplus.Camera"))
        assertTrue(torchAllowed(enabled = true, torchActive = true, foreground = "com.example.reader"))
        assertTrue(torchAllowed(enabled = true, torchActive = true, foreground = null))
    }

    @Test
    fun cameraPackageMatchIgnoresCase() {
        assertTrue(ImmediateSuggestionTriggerRules.isCameraForeground("com.oplus.CAMERA"))
        assertFalse(ImmediateSuggestionTriggerRules.isCameraForeground("com.example.cam"))
        assertFalse(ImmediateSuggestionTriggerRules.isCameraForeground(null))
    }

    private fun torchAllowed(enabled: Boolean, torchActive: Boolean, foreground: String?): Boolean =
        ImmediateSuggestionTriggerRules.torchSuggestionAllowed(
            isEnabled = { enabled },
            torchActive = { torchActive },
            foregroundPackage = { foreground },
        )

    // ---- 耳机音乐 ----

    @Test
    fun musicDisabledSkipsAudioReads() {
        var audioReads = 0
        val allowed =
            ImmediateSuggestionTriggerRules.musicSuggestionAllowed(
                isEnabled = { false },
                hasAudioService = true,
                isMusicActive = { audioReads++; false },
                headsetConnected = { audioReads++; true },
            )
        assertFalse(allowed)
        assertEquals(0, audioReads)
    }

    @Test
    fun musicWithoutAudioServiceSkipsAudioReads() {
        var audioReads = 0
        val allowed =
            ImmediateSuggestionTriggerRules.musicSuggestionAllowed(
                isEnabled = { true },
                hasAudioService = false,
                isMusicActive = { audioReads++; false },
                headsetConnected = { audioReads++; true },
            )
        assertFalse(allowed)
        assertEquals(0, audioReads)
    }

    @Test
    fun musicPlayingSkipsHeadsetRead() {
        var headsetReads = 0
        val allowed =
            ImmediateSuggestionTriggerRules.musicSuggestionAllowed(
                isEnabled = { true },
                hasAudioService = true,
                isMusicActive = { true },
                headsetConnected = { headsetReads++; true },
            )
        assertFalse(allowed)
        assertEquals(0, headsetReads)
    }

    @Test
    fun musicNeedsIdlePlaybackAndConnectedHeadset() {
        assertFalse(musicAllowed(isMusicActive = false, headsetConnected = false))
        assertFalse(musicAllowed(isMusicActive = true, headsetConnected = false))
        assertTrue(musicAllowed(isMusicActive = false, headsetConnected = true))
    }

    @Test
    fun headsetTypeSetDecidesHeadsetPresence() {
        val headsetTypes = setOf(3, 4, 8)
        assertTrue(ImmediateSuggestionTriggerRules.containsHeadsetType(listOf(1, 8), headsetTypes))
        assertFalse(ImmediateSuggestionTriggerRules.containsHeadsetType(listOf(1, 2), headsetTypes))
        assertFalse(ImmediateSuggestionTriggerRules.containsHeadsetType(emptyList(), headsetTypes))
    }

    @Test
    fun musicSuggestionRevokedOnlyWithoutHeadset() {
        assertTrue(ImmediateSuggestionTriggerRules.musicSuggestionRevoked(headsetConnected = false))
        assertFalse(ImmediateSuggestionTriggerRules.musicSuggestionRevoked(headsetConnected = true))
    }

    private fun musicAllowed(isMusicActive: Boolean, headsetConnected: Boolean): Boolean =
        ImmediateSuggestionTriggerRules.musicSuggestionAllowed(
            isEnabled = { true },
            hasAudioService = true,
            isMusicActive = { isMusicActive },
            headsetConnected = { headsetConnected },
        )

    // ---- 应用安装 ----

    @Test
    fun installDisabledIsNeverAllowed() {
        var enabledReads = 0
        val allowed =
            ImmediateSuggestionTriggerRules.installedAppSuggestionAllowed(
                isEnabled = { enabledReads++; false },
                packageName = "com.example.new",
                foregroundAtReceive = "com.other",
            )
        assertFalse(allowed)
        assertEquals(1, enabledReads)
    }

    @Test
    fun installOfAppAlreadyInForegroundIsBlocked() {
        assertFalse(installAllowed(packageName = "com.example.new", foregroundAtReceive = "com.example.new"))
    }

    @Test
    fun installOfBackgroundAppIsAllowed() {
        assertTrue(installAllowed(packageName = "com.example.new", foregroundAtReceive = "com.other"))
        assertTrue(installAllowed(packageName = "com.example.new", foregroundAtReceive = null))
    }

    private fun installAllowed(packageName: String, foregroundAtReceive: String?): Boolean =
        ImmediateSuggestionTriggerRules.installedAppSuggestionAllowed(
            isEnabled = { true },
            packageName = packageName,
            foregroundAtReceive = foregroundAtReceive,
        )

    // ---- 文件保存 ----

    @Test
    fun savedFilePathRequiresSharedOrPrivateStorage() {
        assertFalse(ImmediateSuggestionTriggerRules.savedFilePathAccepted(""))
        assertTrue(ImmediateSuggestionTriggerRules.savedFilePathAccepted("/storage/emulated/0/Download/a.pdf"))
        assertTrue(ImmediateSuggestionTriggerRules.savedFilePathAccepted("/data/user/0/com.example/f.bin"))
        assertFalse(ImmediateSuggestionTriggerRules.savedFilePathAccepted("/data/data/com.example/f.bin"))
        assertFalse(ImmediateSuggestionTriggerRules.savedFilePathAccepted("storage/emulated/0/a.pdf"))
    }

    // ---- 复制内容 ----

    @Test
    fun clipboardTextRejectedBeforePayloadCheck() {
        var payloadReads = 0
        val payload = { text: String -> payloadReads++; false }
        assertFalse(ImmediateSuggestionTriggerRules.clipboardTextAccepted("", null, payload))
        assertFalse(ImmediateSuggestionTriggerRules.clipboardTextAccepted("a".repeat(4097), null, payload))
        assertFalse(ImmediateSuggestionTriggerRules.clipboardTextAccepted("same", "same", payload))
        assertEquals(0, payloadReads)
    }

    @Test
    fun clipboardFilePayloadIsRejected() {
        var payloadReads = 0
        val payload = { text: String -> payloadReads++; true }
        assertFalse(ImmediateSuggestionTriggerRules.clipboardTextAccepted("/storage/emulated/0/a.pdf", null, payload))
        assertEquals(1, payloadReads)
    }

    @Test
    fun clipboardPlainTextIsAccepted() {
        val payload = { text: String -> false }
        assertTrue(ImmediateSuggestionTriggerRules.clipboardTextAccepted("13800138000", "13900139000", payload))
        assertTrue(ImmediateSuggestionTriggerRules.clipboardTextAccepted("a".repeat(4096), null, payload))
        assertTrue(ImmediateSuggestionTriggerRules.clipboardTextAccepted("same", null, payload))
    }

    @Test
    fun emptySuggestionIdMeansMainClipboardEntry() {
        assertEquals("clipboard", ImmediateSuggestionTriggerRules.suggestionId(""))
        assertEquals("clipboard:link", ImmediateSuggestionTriggerRules.suggestionId("clipboard:link"))
    }

    @Test
    fun mainClipboardEntryYieldsToNativeSuggestion() {
        var availabilityReads = 0
        val available = { availabilityReads++; true }
        val unavailable = { availabilityReads++; false }
        assertTrue(ImmediateSuggestionTriggerRules.yieldsToNativeClipboard("clipboard", available))
        assertFalse(ImmediateSuggestionTriggerRules.yieldsToNativeClipboard("clipboard", unavailable))
        assertEquals(2, availabilityReads)
    }

    @Test
    fun secondaryClipboardEntryNeverYields() {
        var availabilityReads = 0
        val allowed =
            ImmediateSuggestionTriggerRules.yieldsToNativeClipboard("clipboard:link") {
                availabilityReads++
                true
            }
        assertFalse(allowed)
        assertEquals(0, availabilityReads)
    }

    // ---- 用户划掉 ----

    @Test
    fun onlyKeepAwakeReleasesCooldownOnUserDismiss() {
        assertTrue(ImmediateSuggestionTriggerRules.releasesCooldownOnUserDismiss("keep_awake"))
        for (id in listOf("flashlight", "music", "app_install", "clipboard", "clipboard:link", "file_save")) {
            assertFalse(id, ImmediateSuggestionTriggerRules.releasesCooldownOnUserDismiss(id))
        }
    }
}

// ==== 来源：logic/NotificationPreviewAnchoredGeometryTest.kt ====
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

// ==== 来源：logic/NotificationPreviewBoundsTest.kt ====
/** 内容卡的整数像素边界：宽度、中心与包含、相交的判定与 android.graphics.Rect 保持一致。 */
class NotificationPreviewBoundsTest {
    private val bounds = NotificationPreviewBounds(10, 20, 110, 70)

    @Test
    fun widthHeightAndCenterFollowTheEdges() {
        assertEquals(100, bounds.width)
        assertEquals(50, bounds.height)
        assertEquals(60, bounds.centerX)
        // 宽度为奇数时中心向下取整，与 Rect.centerX() 相同。
        assertEquals(60, NotificationPreviewBounds(10, 0, 111, 0).centerX)
    }

    @Test
    fun emptyBoundsHaveNoArea() {
        assertFalse(bounds.isEmpty)
        assertTrue(NotificationPreviewBounds(10, 20, 10, 70).isEmpty)
        assertTrue(NotificationPreviewBounds(10, 70, 110, 20).isEmpty)
        assertTrue(NotificationPreviewBounds(10, 20, 5, 70).isEmpty)
    }

    @Test
    fun containsRequiresEveryEdgeInside() {
        assertTrue(bounds.contains(NotificationPreviewBounds(20, 30, 100, 60)))
        assertTrue(bounds.contains(bounds))
        assertFalse(bounds.contains(NotificationPreviewBounds(0, 30, 100, 60)))
        assertFalse(bounds.contains(NotificationPreviewBounds(20, 30, 120, 60)))
        assertFalse(bounds.contains(NotificationPreviewBounds(20, 0, 100, 60)))
        assertFalse(bounds.contains(NotificationPreviewBounds(20, 30, 100, 80)))
    }

    @Test
    fun intersectsNeedsOverlapOnBothAxes() {
        assertTrue(bounds.intersects(NotificationPreviewBounds(100, 60, 130, 90)))
        // 只在横轴或纵轴上重叠不算相交；恰好贴边也不算。
        assertFalse(bounds.intersects(NotificationPreviewBounds(110, 20, 200, 70)))
        assertFalse(bounds.intersects(NotificationPreviewBounds(10, 70, 110, 90)))
        assertFalse(bounds.intersects(NotificationPreviewBounds(130, 20, 200, 70)))
    }
}

// ==== 来源：logic/NotificationPreviewMetricsTest.kt ====
/** 内容卡布局与尺寸换算的边界：不透明度收口、文本可用宽度、缩放比例、内边距与自适应宽度。 */
class NotificationPreviewMetricsTest {
    @Test
    fun panelAlphaIsClampedToItsRange() {
        assertEquals(0.35f, NotificationPreviewMetrics.panelAlpha(10), 0f)
        assertEquals(0.35f, NotificationPreviewMetrics.panelAlpha(35), 0f)
        assertEquals(0.7f, NotificationPreviewMetrics.panelAlpha(70), 0f)
        assertEquals(1f, NotificationPreviewMetrics.panelAlpha(100), 0f)
        assertEquals(1f, NotificationPreviewMetrics.panelAlpha(150), 0f)
    }

    @Test
    fun overlayAlphaIsClampedToItsRange() {
        assertEquals(0, NotificationPreviewMetrics.overlayAlphaPercent(-5))
        assertEquals(30, NotificationPreviewMetrics.overlayAlphaPercent(30))
        assertEquals(70, NotificationPreviewMetrics.overlayAlphaPercent(70))
        assertEquals(70, NotificationPreviewMetrics.overlayAlphaPercent(90))
    }

    @Test
    fun overlayColorAlphaIsRoundedFromPercent() {
        assertEquals(0, NotificationPreviewMetrics.overlayAlpha(0))
        assertEquals(128, NotificationPreviewMetrics.overlayAlpha(50))
        assertEquals(179, NotificationPreviewMetrics.overlayAlpha(70))
    }

    @Test
    fun availableTextWidthNeverDropsBelowOne() {
        assertEquals(234, NotificationPreviewMetrics.availableTextWidthPx(300, 30, 6))
        assertEquals(1, NotificationPreviewMetrics.availableTextWidthPx(30, 30, 6))
        assertEquals(1, NotificationPreviewMetrics.availableTextWidthPx(0, 0, 0))
    }

    @Test
    fun noScaleWhenBothLinesFit() {
        assertNull(NotificationPreviewMetrics.textScaleForHeight(40, 50, 200, 5, 48, 12))
        // 刚好放得下。
        assertNull(NotificationPreviewMetrics.textScaleForHeight(40, 50, 107, 5, 48, 12))
    }

    @Test
    fun scaleShrinksWithThePanelHeight() {
        val scale = NotificationPreviewMetrics.textScaleForHeight(40, 50, 100, 5, 48, 12)!!
        assertEquals(88f / 95f, scale, 1e-6f)
    }

    @Test
    fun scaleStopsAtItsMinimum() {
        assertEquals(
            0.78f,
            NotificationPreviewMetrics.textScaleForHeight(40, 50, 80, 5, 48, 12)!!,
            1e-6f,
        )
        assertEquals(
            0.78f,
            NotificationPreviewMetrics.textScaleForHeight(40, 50, 30, 5, 48, 12)!!,
            1e-6f,
        )
    }

    @Test
    fun verticalPaddingSplitsSpareHeightWithinLimit() {
        // 剩余高度 105px，平分后超过上限 21px，取上限。
        assertEquals(21, NotificationPreviewMetrics.verticalPaddingPx(200, 40, 50, 5, 21))
        assertEquals(2, NotificationPreviewMetrics.verticalPaddingPx(100, 40, 50, 5, 21))
        assertEquals(3, NotificationPreviewMetrics.verticalPaddingPx(102, 40, 50, 5, 21))
        // 放不下时不出现负的内边距。
        assertEquals(0, NotificationPreviewMetrics.verticalPaddingPx(90, 40, 50, 5, 21))
    }

    @Test
    fun autoWidthAddsPaddingAndStaysWithinLimits() {
        assertEquals(268, NotificationPreviewMetrics.autoWidthPx(200, 30, 8, 180, 360))
        assertEquals(180, NotificationPreviewMetrics.autoWidthPx(20, 30, 8, 180, 360))
        assertEquals(360, NotificationPreviewMetrics.autoWidthPx(400, 30, 8, 180, 360))
    }
}

// ==== 来源：logic/NotificationPreviewMotionTest.kt ====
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

// ==== 来源：logic/NotificationPreviewPlacementTest.kt ====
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

// ==== 来源：logic/NotificationPreviewRulesTest.kt ====
/** 内容卡展开、收回与正文滚动的条件。 */
class NotificationPreviewRulesTest {
    @Test
    fun contentCardIsShownOnlyOnceAndOnlyWithAWindowManager() {
        assertTrue(NotificationPreviewRules.canShow(attached = false, windowAvailable = true))
        assertFalse(NotificationPreviewRules.canShow(attached = true, windowAvailable = true))
        assertFalse(NotificationPreviewRules.canShow(attached = false, windowAvailable = false))
    }

    @Test
    fun anchorIsAcceptedOnlyWhileAttachedAndNotDismissing() {
        assertTrue(NotificationPreviewRules.acceptsAnchor(attached = true, dismissing = false))
        assertFalse(NotificationPreviewRules.acceptsAnchor(attached = false, dismissing = false))
        assertFalse(NotificationPreviewRules.acceptsAnchor(attached = true, dismissing = true))
    }

    @Test
    fun placementIsRefreshedOnlyWhenAnchorMovedAfterEntrance() {
        assertTrue(NotificationPreviewRules.shouldRefreshPlacement(anchorChanged = true, entranceRunning = false))
        assertFalse(NotificationPreviewRules.shouldRefreshPlacement(anchorChanged = false, entranceRunning = false))
        assertFalse(NotificationPreviewRules.shouldRefreshPlacement(anchorChanged = true, entranceRunning = true))
    }

    @Test
    fun anchorPollingStopsOnceDismissingStarts() {
        assertTrue(NotificationPreviewRules.shouldPollAnchor(attached = true, dismissing = false))
        assertFalse(NotificationPreviewRules.shouldPollAnchor(attached = false, dismissing = false))
        assertFalse(NotificationPreviewRules.shouldPollAnchor(attached = true, dismissing = true))
    }

    @Test
    fun dwellIsScheduledOnlyOncePerContentCard() {
        assertTrue(
            NotificationPreviewRules.canScheduleDwell(
                dwellScheduled = false, attached = true, dismissing = false,
            ),
        )
        assertFalse(
            NotificationPreviewRules.canScheduleDwell(
                dwellScheduled = true, attached = true, dismissing = false,
            ),
        )
        assertFalse(
            NotificationPreviewRules.canScheduleDwell(
                dwellScheduled = false, attached = false, dismissing = false,
            ),
        )
        assertFalse(
            NotificationPreviewRules.canScheduleDwell(
                dwellScheduled = false, attached = true, dismissing = true,
            ),
        )
    }

    @Test
    fun callContentCardStaysAfterContentSettles() {
        assertFalse(NotificationPreviewRules.dismissesAfterDwell(keepAlive = true))
        assertTrue(NotificationPreviewRules.dismissesAfterDwell(keepAlive = false))
    }

    @Test
    fun dismissIsIgnoredWhenNotAttachedOrAlreadyDismissing() {
        assertTrue(NotificationPreviewRules.canDismiss(attached = true, dismissing = false))
        assertFalse(NotificationPreviewRules.canDismiss(attached = false, dismissing = false))
        assertFalse(NotificationPreviewRules.canDismiss(attached = true, dismissing = true))
    }

    @Test
    fun scrollNeedsEveryGateOpen() {
        assertTrue(
            NotificationPreviewRules.canScroll(scrolling = true, attached = true, dismissing = false, dwellScheduled = false),
        )
        assertFalse(
            NotificationPreviewRules.canScroll(scrolling = false, attached = true, dismissing = false, dwellScheduled = false),
        )
        assertFalse(
            NotificationPreviewRules.canScroll(scrolling = true, attached = false, dismissing = false, dwellScheduled = false),
        )
        assertFalse(
            NotificationPreviewRules.canScroll(scrolling = true, attached = true, dismissing = true, dwellScheduled = false),
        )
        assertFalse(
            NotificationPreviewRules.canScroll(scrolling = true, attached = true, dismissing = false, dwellScheduled = true),
        )
    }

    @Test
    fun scrollRangeIsTextWidthMinusViewport() {
        assertEquals(120f, NotificationPreviewRules.scrollRangePx(320f, 200), 0f)
    }

    @Test
    fun invisibleContentCardKeepsItsOffsetWithoutAdvancing() {
        var advances = 0
        val offset = NotificationPreviewRules.advanceScroll(offset = -40f, visible = false) { advances++; -60f }
        assertEquals(-40f, offset, 0f)
        assertEquals(0, advances)
    }

    @Test
    fun visibleContentCardAdvances() {
        val offset = NotificationPreviewRules.advanceScroll(offset = -40f, visible = true) { -60f }
        assertEquals(-60f, offset, 0f)
    }

    @Test
    fun scrollFinishesAtTheEndOfTheText() {
        assertTrue(NotificationPreviewRules.isScrollFinished(offset = -120f, scrollRangePx = 120f))
        assertFalse(NotificationPreviewRules.isScrollFinished(offset = -119.9f, scrollRangePx = 120f))
    }

    @Test
    fun durationsStayAsDelivered() {
        assertEquals(330L, NotificationPreviewTiming.ENTRANCE_DURATION_MS)
        assertEquals(270L, NotificationPreviewTiming.COLLAPSE_DURATION_MS)
        assertEquals(3_000L, NotificationPreviewTiming.DWELL_MS)
        assertEquals(320L, NotificationPreviewTiming.ANCHOR_POLL_FIRST_DELAY_MS)
        assertEquals(360L, NotificationPreviewTiming.ANCHOR_POLL_INTERVAL_MS)
    }
}

// ==== 来源：logic/NotificationPreviewTextFitTest.kt ====
/** 内容卡文本的截断判定：先压缩字号，仍放不下才省略。 */
class NotificationPreviewTextFitTest {
    @Test
    fun textWithinAvailableWidthFits() {
        assertTrue(NotificationPreviewTextFit.fits(100f, 100))
        assertTrue(NotificationPreviewTextFit.fits(99.5f, 100))
        assertFalse(NotificationPreviewTextFit.fits(100.5f, 100))
    }

    @Test
    fun unmeasuredTextCountsAsFitting() {
        assertTrue(NotificationPreviewTextFit.fits(0f, 0))
        assertTrue(NotificationPreviewTextFit.fits(-1f, 0))
    }

    @Test
    fun sizeShrinksInProportionToAvailableWidth() {
        assertEquals(11.7f, NotificationPreviewTextFit.fittedSizeSp(13f, 10f, 180, 200f), 1e-6f)
    }

    @Test
    fun sizeNeverDropsBelowMinimum() {
        assertEquals(10f, NotificationPreviewTextFit.fittedSizeSp(13f, 10f, 150, 200f), 1e-6f)
        assertEquals(10f, NotificationPreviewTextFit.fittedSizeSp(10f, 10f, 100, 200f), 1e-6f)
    }

    @Test
    fun ellipsisOnlyWhenStillTooWideAfterScaling() {
        assertFalse(NotificationPreviewTextFit.needsEllipsis(100f, 100))
        assertFalse(NotificationPreviewTextFit.needsEllipsis(99.9f, 100))
        assertTrue(NotificationPreviewTextFit.needsEllipsis(100.1f, 100))
    }

    @Test
    fun titleLineJoinsSenderAndApp() {
        assertEquals("张三 · 微信", NotificationPreviewTextFit.titleLine("张三", "微信"))
    }

    @Test
    fun titleLineKeepsTheSideThatExists() {
        assertEquals("微信", NotificationPreviewTextFit.titleLine(null, "微信"))
        assertEquals("微信", NotificationPreviewTextFit.titleLine("", "微信"))
        assertEquals("张三", NotificationPreviewTextFit.titleLine("张三", null))
        assertEquals("张三", NotificationPreviewTextFit.titleLine("张三", ""))
        assertEquals("", NotificationPreviewTextFit.titleLine(null, null))
        assertEquals("", NotificationPreviewTextFit.titleLine("", ""))
    }
}
