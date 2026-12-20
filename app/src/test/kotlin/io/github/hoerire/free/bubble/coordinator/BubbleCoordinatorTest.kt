package io.github.hoerire.free.bubble.coordinator

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import io.github.hoerire.free.bubble.coordinator.BubbleDockPolicy
import io.github.hoerire.free.bubble.coordinator.BubbleDockState
import io.github.hoerire.free.bubble.coordinator.BubbleEnvironmentGate
import io.github.hoerire.free.bubble.coordinator.BubbleIdentity
import io.github.hoerire.free.bubble.coordinator.BubbleItem
import io.github.hoerire.free.bubble.coordinator.BubbleKey
import io.github.hoerire.free.bubble.coordinator.BubbleOverlaySlot
import io.github.hoerire.free.bubble.coordinator.BubblePayload
import io.github.hoerire.free.bubble.coordinator.BubblePreviewPolicy
import io.github.hoerire.free.bubble.coordinator.BubbleQueue
import io.github.hoerire.free.bubble.coordinator.BubbleRemovalPolicy
import io.github.hoerire.free.bubble.coordinator.BubbleSettings
import io.github.hoerire.free.bubble.coordinator.BubbleTimeoutPolicy
import io.github.hoerire.free.bubble.coordinator.BubbleTimeoutStep
import io.github.hoerire.free.bubble.suggestion.ImmediateSuggestionController
import io.github.hoerire.free.bubble.surface.BubbleGeometry
import io.github.hoerire.free.config.ModuleSettingsSnapshot

// ==== 来源：bubble/BubbleDockStateTest.kt ====
class BubbleDockStateTest {
    @Test
    fun dockedBubbleKeepsHalfVisibleForEveryBubbleSize() {
        // 92dp 设计窗口在任一缩放比例下都必须同步缩放窗口；
        // 贴边把窗口中心放到屏幕边缘，核心圆恰好露出一半。
        val density = 3f
        val screenWidth = 1272
        val designSize = Math.round(BubbleGeometry.VIEW_DP * density)
        for (percent in listOf(60, 80, 100, 120, 140)) {
            val scale = percent / 100f
            val windowSize = BubbleGeometry.windowSizePx(designSize, scale)
            val coreRadius = BubbleGeometry.CORE_RADIUS_DP * density * scale
            assertEquals(Math.round(designSize * scale).toFloat(), windowSize.toFloat())
            for (edge in listOf(-1, 1)) {
                val fraction =
                    BubbleGeometry.dockVisibleFraction(edge, windowSize, screenWidth, coreRadius)
                assertEquals(
                    "scale=" + percent + " edge=" + edge,
                    0.5f,
                    fraction,
                    0.01f,
                )
            }
        }
        // 缩放小于 100% 时窗口不能再退回固定 92dp，否则圆心偏移会让贴边只露约 1/3。
        assertTrue(BubbleGeometry.windowSizePx(designSize, 0.8f) < designSize)
        assertTrue(BubbleGeometry.windowSizePx(designSize, 1.4f) > designSize)
    }

    @Test
    fun autoDockAndManualDockUseSameEdgeAndTargetPosition() {
        val screenWidth = 1272
        val windowSize = 276
        val snap = 156f
        // 靠左/靠右时，自动贴边的最近边判定与手动松手的吸附判定一致。
        for (centerX in listOf(40f, 300f, 636f, 1000f, 1240f)) {
            val autoEdge = BubbleGeometry.nearestDockEdge(centerX, screenWidth)
            val manualEdge = BubbleGeometry.releaseDockEdge(centerX, screenWidth, snap)
            if (manualEdge != null) assertEquals(autoEdge, manualEdge)
            val target =
                BubbleGeometry.dockWindowX(autoEdge, windowSize, screenWidth)
            val expected =
                if (autoEdge < 0) -windowSize / 2 else screenWidth - windowSize / 2
            assertEquals(expected, target)
        }
        assertNull(BubbleGeometry.releaseDockEdge(636f, screenWidth, snap))
        assertEquals(-1, BubbleGeometry.nearestDockEdge(635f, screenWidth))
        assertEquals(1, BubbleGeometry.nearestDockEdge(637f, screenWidth))
    }

    @Test
    fun manualDragThenTimeoutStillDocksAndThenDims() {
        // 手动拖动到中间松手 -> 回到 Floating；拖动不能禁用普通通知的贴边能力。
        var state = BubbleDockState().shown(0)
        state = state.startDrag()
        assertTrue(state.dragging)
        assertEquals(0, state.edge)
        assertFalse(state.dimmed)
        state = state.stopDrag().float()
        assertFalse(state.dragging)
        assertFalse(state.isDocked)

        val dockingAllowed =
            BubbleDockPolicy.dockingAllowed(
                noticeOnly = false,
                isSuggestion = false,
            )
        val steps =
            BubbleTimeoutPolicy.steps(
                dismissOnTimeout = false,
                noticeOnly = false,
                dimOnTimeout = true,
                dockingAllowed = dockingAllowed,
            )
        assertEquals(
            listOf(BubbleTimeoutStep.Dock, BubbleTimeoutStep.Dim),
            steps,
        )
        val edge = BubbleGeometry.nearestDockEdge(300f, 1272)
        state = state.dock(edge)
        assertTrue(state.isDocked)
        assertFalse(state.dimmed)
        state = state.dimAfterDock(edge)
        assertTrue(state.isDocked)
        assertTrue(state.dimmed)
        assertEquals(-1, state.edge)
    }

    @Test
    fun draggingDockedDimmedBubbleClearsDockAndDimState() {
        var state = BubbleDockState().dimAfterDock(1)
        assertTrue(state.isDocked)
        assertTrue(state.dimmed)
        state = state.startDrag()
        assertFalse(state.isDocked)
        assertFalse(state.dimmed)
        assertTrue(state.dragging)
        state = state.stopDrag().float()
        assertEquals(BubbleDockState(edge = 0, dimmed = false, dragging = false), state)
    }

    @Test
    fun dockDisabledFallsBackToDimInPlace() {
        val dockingAllowed =
            BubbleDockPolicy.dockingAllowed(noticeOnly = false, isSuggestion = true)
        assertFalse(dockingAllowed)
        assertEquals(
            listOf(BubbleTimeoutStep.Dim),
            BubbleTimeoutPolicy.steps(
                dismissOnTimeout = false,
                noticeOnly = false,
                dimOnTimeout = true,
                dockingAllowed = dockingAllowed,
            ),
        )
        val state = BubbleDockState().shown(0).dimInPlace()
        assertEquals(0, state.edge)
        assertTrue(state.dimmed)
    }

    @Test
    fun suggestionWithOwnTimeoutDismissesWithoutDocking() {
        // 即时建议有自己的停留时间（10s）且不参与贴边：到点必须直接消失，不能贴边滞留。
        val dockingAllowed =
            BubbleDockPolicy.dockingAllowed(noticeOnly = false, isSuggestion = true)
        assertEquals(
            listOf(BubbleTimeoutStep.Dismiss),
            BubbleTimeoutPolicy.steps(
                dismissOnTimeout = false,
                noticeOnly = false,
                dimOnTimeout = false,
                dockingAllowed = dockingAllowed,
            ),
        )
    }

    @Test
    fun itemPolicyDecidesDockingCapabilityFromCurrentItem() {
        assertTrue(BubbleDockPolicy.dockingAllowed(noticeOnly = false, isSuggestion = false))
        assertFalse(BubbleDockPolicy.dockingAllowed(noticeOnly = true, isSuggestion = false))
        assertFalse(BubbleDockPolicy.dockingAllowed(noticeOnly = false, isSuggestion = true))
        // 同一窗口从即时建议换成普通通知时能力必须恢复为 true（反之必须关闭）。
        assertTrue(BubbleDockPolicy.dockingAllowed(noticeOnly = false, isSuggestion = false))
        assertFalse(BubbleDockPolicy.dockingAllowed(noticeOnly = false, isSuggestion = true))
    }

    @Test
    fun allDockWindowXWritesUseSharedFormula() {
        val windowSize = 221
        val screenWidth = 1272
        assertEquals(-110, BubbleGeometry.dockWindowX(-1, windowSize, screenWidth))
        assertEquals(1272 - 110, BubbleGeometry.dockWindowX(1, windowSize, screenWidth))
        assertEquals(0, BubbleGeometry.dockWindowX(0, windowSize, screenWidth))
    }
}

// ==== 来源：bubble/BubbleOverlaySlotTest.kt ====
class BubbleOverlaySlotTest {
    private fun previewSkip(stackOpen: Boolean): BubblePreviewPolicy.SkipReason? =
        BubblePreviewPolicy.skipReason(
            previewActive = true,
            isCall = false,
            noticeOnly = false,
            previewExists = false,
            stackOpen = stackOpen,
            deviceLocked = false,
            hasContent = true,
        )

    @Test
    fun selfCollapsedStackIsForgottenAndPreviewCanShowAgain() {
        val slot = BubbleOverlaySlot<Any>()
        val stack = Any()
        slot.install(stack)
        // 堆叠展开期间内容卡按既有规则跳过。
        assertEquals(BubblePreviewPolicy.SkipReason.STACK, previewSkip(slot.current != null))
        // 堆叠行自行收起（点空白/空闲超时）回调时按身份清掉引用。
        assertTrue(slot.acceptsCollapse(stack))
        slot.forget(stack)
        assertNull(slot.current)
        // 之后的新通知/贴边补弹不再被陈旧引用拦住。
        assertNull(previewSkip(slot.current != null))
    }

    @Test
    fun staleCollapseFromReplacedStackDoesNotDropNewStack() {
        val slot = BubbleOverlaySlot<Any>()
        val oldStack = Any()
        val newStack = Any()
        slot.install(oldStack)
        val dismissed = slot.remove()
        assertSame(oldStack, dismissed)
        assertNull(slot.current)
        // 旧堆叠退场动画期间新堆叠已经挂出。
        slot.install(newStack)
        assertFalse(slot.acceptsCollapse(oldStack))
        slot.forget(oldStack)
        assertSame(newStack, slot.current)
        // 宿主主动 dismissStack 后回调仍可继续处理（此时槽位已清空）。
        slot.remove()
        assertTrue(slot.acceptsCollapse(newStack))
    }
}

// ==== 来源：bubble/BubblePreviewInteractionTest.kt ====
class BubblePreviewInteractionTest {
    private fun item(pkg: String, key: String): BubbleItem =
        BubbleItem(
            identity = BubbleIdentity(pkg, 0, key),
            payload = BubblePayload(null, null, "app", "title", "body"),
            contentIntent = null,
        )

    private fun skipFor(item: BubbleItem): BubblePreviewPolicy.SkipReason? =
        BubblePreviewPolicy.skipReason(
            previewActive = true,
            isCall = false,
            noticeOnly = false,
            previewExists = false,
            stackOpen = false,
            deviceLocked = false,
            hasContent = true,
            previewConsumed = !item.previewEligible,
        )

    @Test
    fun newBubbleCanShowItsFirstContentCard() {
        val fresh = item("com.example.a", "k1")
        assertTrue(fresh.previewEligible)
        assertNull(skipFor(fresh))
    }

    @Test
    fun consumingOneInteractionStopsOtherBubblesWithoutRemovingThem() {
        val first = item("com.example.a", "k1")
        val second = item("com.example.b", "k2")
        val queue = listOf(first, second)
        assertNull(skipFor(first))
        assertNull(skipFor(second))

        // 用户点开/展开堆叠/点击其中一个气泡：当前队列都视为已交互。
        BubblePreviewPolicy.consumeAfterInteraction(queue)

        assertFalse(first.previewEligible)
        assertFalse(second.previewEligible)
        // 其它气泡不会因此被删除，仍留在队列里可手动点击。
        assertEquals(2, queue.size)
        assertEquals(BubblePreviewPolicy.SkipReason.CONSUMED, skipFor(first))
        assertEquals(BubblePreviewPolicy.SkipReason.CONSUMED, skipFor(second))

        // 之后新到达的通知是自己的新状态，仍可展示首次内容卡。
        val later = item("com.example.c", "k3")
        assertTrue(later.previewEligible)
        assertNull(skipFor(later))
    }

    @Test
    fun promotedOldBubbleDoesNotReplayPreview() {
        val head = item("com.example.a", "k1")
        val promoted = item("com.example.b", "k2")
        val waiting = item("com.example.c", "k3")
        BubblePreviewPolicy.suppressOnPromotion(promoted)
        assertFalse(promoted.previewEligible)
        assertTrue(head.previewEligible)
        assertTrue(waiting.previewEligible)
        assertEquals(BubblePreviewPolicy.SkipReason.CONSUMED, skipFor(promoted))
        // null 安全（队首被清空时）
        BubblePreviewPolicy.suppressOnPromotion(null)
    }

    @Test
    fun consumedBubbleDoesNotReplayWhenDockedOrSettingsChange() {
        val consumed = item("com.example.a", "k1")
        BubblePreviewPolicy.consumeAfterInteraction(listOf(consumed))
        val eligible = item("com.example.b", "k2")

        assertFalse(
            BubblePreviewPolicy.shouldReplayWhenDocked(
                edgeOnly = true,
                docked = true,
                previewVisible = false,
                previewEligible = consumed.previewEligible,
            ),
        )
        assertTrue(
            BubblePreviewPolicy.shouldReplayWhenDocked(
                edgeOnly = true,
                docked = true,
                previewVisible = false,
                previewEligible = eligible.previewEligible,
            ),
        )
        assertFalse(
            BubblePreviewPolicy.shouldReplayOnSettingsChange(
                previewActiveBefore = false,
                previewActiveAfter = true,
                edgeOnlyBefore = false,
                edgeOnlyAfter = false,
                bubbleVisible = true,
                docked = false,
                previewVisible = false,
                previewEligible = consumed.previewEligible,
            ),
        )
        assertTrue(
            BubblePreviewPolicy.shouldReplayOnSettingsChange(
                previewActiveBefore = false,
                previewActiveAfter = true,
                edgeOnlyBefore = false,
                edgeOnlyAfter = false,
                bubbleVisible = true,
                docked = false,
                previewVisible = false,
                previewEligible = eligible.previewEligible,
            ),
        )
    }
}

// ==== 来源：bubble/BubblePreviewPolicyTest.kt ====
class BubblePreviewPolicyTest {
    @Test
    fun floatingBubbleWithEdgeOnlyStillAllowsDirectPreview() {
        // 新气泡从浮动位置出现；开启贴边浮层也不能拦住内容卡直接展示。
        assertNull(
            BubblePreviewPolicy.skipReason(
                previewActive = true,
                isCall = false,
                noticeOnly = false,
                previewExists = false,
                stackOpen = false,
                deviceLocked = false,
                hasContent = true,
            ),
        )
        val settings =
            BubbleSettings.from(
                ModuleSettingsSnapshot(
                    enabled = true,
                    bubbleEnabled = true,
                    bubblePreviewEnabled = true,
                    bubblePreviewEdgeOnly = true,
                ),
            )
        assertTrue(settings.previewActive)
        assertTrue(settings.previewEdgeOnly)
    }

    @Test
    fun callPreviewBypassesDisabledPreviewSwitch() {
        assertNull(
            BubblePreviewPolicy.skipReason(
                previewActive = false,
                isCall = true,
                noticeOnly = false,
                previewExists = false,
                stackOpen = false,
                deviceLocked = false,
                hasContent = true,
            ),
        )
    }

    @Test
    fun existingPreviewAndGatesStillSuppressPreview() {
        fun reason(
            previewActive: Boolean = true,
            isCall: Boolean = false,
            noticeOnly: Boolean = false,
            previewExists: Boolean = false,
            stackOpen: Boolean = false,
            deviceLocked: Boolean = false,
            hasContent: Boolean = true,
        ) = BubblePreviewPolicy.skipReason(
            previewActive,
            isCall,
            noticeOnly,
            previewExists,
            stackOpen,
            deviceLocked,
            hasContent,
        )

        assertEquals(BubblePreviewPolicy.SkipReason.OFF, reason(previewActive = false))
        assertEquals(BubblePreviewPolicy.SkipReason.NOTICE_ONLY, reason(noticeOnly = true))
        assertEquals(BubblePreviewPolicy.SkipReason.EXISTING, reason(previewExists = true))
        assertEquals(BubblePreviewPolicy.SkipReason.STACK, reason(stackOpen = true))
        assertEquals(BubblePreviewPolicy.SkipReason.LOCKED, reason(deviceLocked = true))
        assertEquals(BubblePreviewPolicy.SkipReason.EMPTY, reason(hasContent = false))
    }

    @Test
    fun edgeOnlyOnlyReplaysPreviewWhenBubbleBecomesDocked() {
        assertTrue(
            BubblePreviewPolicy.shouldReplayWhenDocked(
                edgeOnly = true,
                docked = true,
                previewVisible = false,
            ),
        )
        // 气泡未贴边时不补弹——但也不收回正在展示的内容卡。
        assertFalse(
            BubblePreviewPolicy.shouldReplayWhenDocked(
                edgeOnly = true,
                docked = false,
                previewVisible = false,
            ),
        )
        assertFalse(
            BubblePreviewPolicy.shouldReplayWhenDocked(
                edgeOnly = true,
                docked = true,
                previewVisible = true,
            ),
        )
        assertFalse(
            BubblePreviewPolicy.shouldReplayWhenDocked(
                edgeOnly = false,
                docked = true,
                previewVisible = false,
            ),
        )
    }

    @Test
    fun settingsToggleReplaysPreviewForExistingBubble() {
        // 内容卡开关从关切到开：当前气泡直接补弹。
        assertTrue(
            BubblePreviewPolicy.shouldReplayOnSettingsChange(
                previewActiveBefore = false,
                previewActiveAfter = true,
                edgeOnlyBefore = false,
                edgeOnlyAfter = false,
                bubbleVisible = true,
                docked = false,
                previewVisible = false,
            ),
        )
        // 已经开着或已经存在内容卡时不重复弹。
        assertFalse(
            BubblePreviewPolicy.shouldReplayOnSettingsChange(
                previewActiveBefore = true,
                previewActiveAfter = true,
                edgeOnlyBefore = false,
                edgeOnlyAfter = false,
                bubbleVisible = true,
                docked = false,
                previewVisible = false,
            ),
        )
        assertFalse(
            BubblePreviewPolicy.shouldReplayOnSettingsChange(
                previewActiveBefore = false,
                previewActiveAfter = true,
                edgeOnlyBefore = false,
                edgeOnlyAfter = false,
                bubbleVisible = true,
                docked = false,
                previewVisible = true,
            ),
        )
        // 贴边浮层从关切到开：气泡已贴边时立即补弹，浮动时不弹。
        assertTrue(
            BubblePreviewPolicy.shouldReplayOnSettingsChange(
                previewActiveBefore = true,
                previewActiveAfter = true,
                edgeOnlyBefore = false,
                edgeOnlyAfter = true,
                bubbleVisible = true,
                docked = true,
                previewVisible = false,
            ),
        )
        assertFalse(
            BubblePreviewPolicy.shouldReplayOnSettingsChange(
                previewActiveBefore = true,
                previewActiveAfter = true,
                edgeOnlyBefore = false,
                edgeOnlyAfter = true,
                bubbleVisible = true,
                docked = false,
                previewVisible = false,
            ),
        )
        // 气泡不在屏上时不弹。
        assertFalse(
            BubblePreviewPolicy.shouldReplayOnSettingsChange(
                previewActiveBefore = false,
                previewActiveAfter = true,
                edgeOnlyBefore = false,
                edgeOnlyAfter = false,
                bubbleVisible = false,
                docked = false,
                previewVisible = false,
            ),
        )
    }

    @Test
    fun contentCardNotificationSkipsStatusBarScroll() {
        // 气泡通知命中、内容卡开启且有正文：由内容卡承接，不再滚动状态栏。
        assertTrue(
            BubblePreviewPolicy.shouldSkipStatusScroll(
                bubbleEligible = true,
                previewActive = true,
                isCall = false,
                noticeOnly = false,
                hasContent = true,
            ),
        )
    }

    @Test
    fun ordinaryScrollNotificationsAreNotSuppressed() {
        // 关闭内容卡：气泡应用仍照常滚动。
        assertFalse(
            BubblePreviewPolicy.shouldSkipStatusScroll(
                bubbleEligible = true,
                previewActive = false,
                isCall = false,
                noticeOnly = false,
                hasContent = true,
            ),
        )
        // 非气泡白名单应用：即使全局开着内容卡也照常滚动。
        assertFalse(
            BubblePreviewPolicy.shouldSkipStatusScroll(
                bubbleEligible = false,
                previewActive = true,
                isCall = false,
                noticeOnly = false,
                hasContent = true,
            ),
        )
        // 只通知模式不展开内容卡，滚动通知保持可用。
        assertFalse(
            BubblePreviewPolicy.shouldSkipStatusScroll(
                bubbleEligible = true,
                previewActive = true,
                isCall = false,
                noticeOnly = true,
                hasContent = true,
            ),
        )
        // 无标题/正文时内容卡会跳过，滚动仍照常。
        assertFalse(
            BubblePreviewPolicy.shouldSkipStatusScroll(
                bubbleEligible = true,
                previewActive = true,
                isCall = false,
                noticeOnly = false,
                hasContent = false,
            ),
        )
    }

    @Test
    fun callContentCardStillSuppressesDuplicateScroll() {
        assertTrue(
            BubblePreviewPolicy.shouldSkipStatusScroll(
                bubbleEligible = true,
                previewActive = false,
                isCall = true,
                noticeOnly = true,
                hasContent = true,
            ),
        )
        assertFalse(
            BubblePreviewPolicy.shouldSkipStatusScroll(
                bubbleEligible = true,
                previewActive = false,
                isCall = true,
                noticeOnly = false,
                hasContent = false,
            ),
        )
    }
}

// ==== 来源：bubble/BubbleQueueTest.kt ====
class BubbleQueueTest {
    @Test
    fun sameNotificationKeyReplacesInsteadOfStacking() {
        val queue = BubbleQueue()
        queue.add(item("com.example", 0, "k1"))
        queue.add(item("com.example", 0, "k1", body = "updated"))

        assertEquals(1, queue.size)
        assertEquals("updated", queue.head?.payload?.body)
    }

    @Test
    fun newestBecomesHeadAndOldestIsDroppedAtCapacity() {
        val queue = BubbleQueue(capacity = 2)
        queue.add(item("a", 0, "k1"))
        queue.add(item("b", 0, "k2"))
        queue.add(item("c", 0, "k3"))

        assertEquals(2, queue.size)
        assertEquals("c", queue.head?.packageName)
        assertEquals(listOf("c", "b"), queue.snapshot().map { it.packageName })
    }

    @Test
    fun cloneAndMainOfSamePackageAreDifferentEntries() {
        val queue = BubbleQueue()
        queue.add(item("com.tencent.mm", 0, "main"))
        queue.add(item("com.tencent.mm", 999, "clone"))

        assertEquals(2, queue.size)
        assertEquals(999, queue.head?.userId)
        // 删主应用那条不影响分身。
        queue.remove("main")
        assertEquals(1, queue.size)
        assertEquals(999, queue.head?.userId)
    }

    @Test
    fun pruneDropsEntriesThatAreNoLongerWhitelisted() {
        val queue = BubbleQueue()
        queue.add(item("a", 0, "k1"))
        queue.add(item("b", 0, "k2"))

        queue.prune { it.packageName == "a" }

        assertEquals(listOf("a"), queue.snapshot().map { it.packageName })
    }

    @Test
    fun removalPolicyOnlyDropsUserInitiatedRemovals() {
        // 用户点掉/清掉/超时：气泡一起收。
        assertTrue(BubbleRemovalPolicy.shouldDrop(1))
        assertTrue(BubbleRemovalPolicy.shouldDrop(2))
        assertTrue(BubbleRemovalPolicy.shouldDrop(3))
        assertTrue(BubbleRemovalPolicy.shouldDrop(19))
        // 应用自己 cancel（reason 8/9）不处理气泡。
        assertFalse(BubbleRemovalPolicy.shouldDrop(8))
        assertFalse(BubbleRemovalPolicy.shouldDrop(9))
        // 用户长按通知关闭频道（CHANNEL_BANNED=17）属用户主动清除，气泡一并收。
        assertTrue(BubbleRemovalPolicy.shouldDrop(17))
        // 无 reason 的原生流体云回调按用户清除处理。
        assertTrue(BubbleRemovalPolicy.shouldDrop(-1))
    }

    @Test
    fun whitelistKeysDistinguishMainAppFromClone() {
        val snapshot =
            ModuleSettingsSnapshot(
                enabled = true,
                bubbleEnabled = true,
                bubbleWhitelist = listOf("com.example"),
                bubbleCloneWhitelist = listOf("com.example#999"),
            )
        val settings = BubbleSettings.from(snapshot)

        assertTrue(settings.accepts(BubbleIdentity("com.example", 0)))
        assertTrue(settings.accepts(BubbleIdentity("com.example", 999)))
        // 勾了分身不等于勾了主应用，反之亦然。
        assertFalse(settings.accepts(BubbleIdentity("com.example", 998)))
        assertFalse(settings.accepts(BubbleIdentity("com.other", 0)))
    }

    @Test
    fun keyCodecRoundTripsAndRejectsMalformedKeys() {
        assertEquals("com.example", BubbleKey.key("com.example", 0))
        assertEquals("com.example#999", BubbleKey.key("com.example", 999))
        assertEquals(BubbleIdentity("com.example", 999), BubbleKey.parse("com.example#999"))
        assertEquals(BubbleIdentity("com.example", 0), BubbleKey.parse("com.example"))
        assertEquals(null, BubbleKey.parse("com.example#0"))
        assertEquals(null, BubbleKey.parse("#999"))
        assertEquals(null, BubbleKey.parse("com.example#abc"))
    }

    @Test
    fun moduleSwitchGatesBubbleWhitelist() {
        val off = ModuleSettingsSnapshot(bubbleEnabled = true, bubbleWhitelist = listOf("com.example"))
        assertFalse(BubbleSettings.from(off).active)

        val on =
            ModuleSettingsSnapshot(
                enabled = true,
                bubbleEnabled = true,
                bubbleWhitelist = listOf("com.example"),
            )
        assertTrue(BubbleSettings.from(on).active)
    }

    private fun item(
        packageName: String,
        userId: Int,
        key: String,
        body: String = "body",
    ): BubbleItem =
        BubbleItem(
            identity = BubbleIdentity(packageName, userId, key),
            payload = BubblePayload(null, null, packageName, "title", body),
            contentIntent = null,
        )
}

// ==== 来源：bubble/BubbleRemovalPolicyTest.kt ====
/**
 * 通知移除原因 → 气泡是否收回的纯函数用例。
 *
 * 口径：仅「用户主动清除」类原因收回气泡；应用自行 cancel 与系统整理/挂起保留。
 */
class BubbleRemovalPolicyTest {
    @Test
    fun userInitiatedReasonsDropBubble() {
        // CLICK / CANCEL / CANCEL_ALL / USER_STOPPED / PACKAGE_BANNED /
        // LISTENER_CANCEL(_ALL) / GROUP_SUMMARY_CANCELED / PROFILE_TURNED_OFF /
        // UNAUTOBUNDLED / CHANNEL_BANNED / SNOOZED / TIMEOUT / CHANNEL_REMOVED / CLEAR_DATA
        for (reason in intArrayOf(1, 2, 3, 6, 7, 10, 11, 12, 15, 16, 17, 18, 19, 20, 21)) {
            assertTrue("reason=$reason", BubbleRemovalPolicy.shouldDrop(reason))
        }
    }

    @Test
    fun channelBannedDropsBubble() {
        // 用户长按通知关闭频道：通知被系统移除，气泡不收会永久残留（autoDismiss 关时）。
        assertTrue(BubbleRemovalPolicy.shouldDrop(17))
    }

    @Test
    fun appCancelAndSystemReasonsKeepBubble() {
        // 8/9 = 应用自行 cancel（进度、临时提示），不代表用户已查看。
        assertFalse(BubbleRemovalPolicy.shouldDrop(8))
        assertFalse(BubbleRemovalPolicy.shouldDrop(9))
        // 13 = GROUP_OPTIMIZATION，14 = PACKAGE_SUSPENDED：系统整理/挂起，口径保留。
        assertFalse(BubbleRemovalPolicy.shouldDrop(13))
        assertFalse(BubbleRemovalPolicy.shouldDrop(14))
        // 4 = ERROR，5 = PACKAGE_CHANGED，22 = ASSISTANT_CANCEL：不在用户清除口径内。
        assertFalse(BubbleRemovalPolicy.shouldDrop(4))
        assertFalse(BubbleRemovalPolicy.shouldDrop(5))
        assertFalse(BubbleRemovalPolicy.shouldDrop(22))
        assertFalse(BubbleRemovalPolicy.shouldDrop(0))
    }

    @Test
    fun negativeReasonsAreTreatedAsUserClear() {
        // 负数来自没有 reason 的回调（原生流体云那条），按用户清除处理。
        assertTrue(BubbleRemovalPolicy.shouldDrop(-1))
        assertTrue(BubbleRemovalPolicy.shouldDrop(-100))
    }
}

// ==== 来源：bubble/BubbleTimeoutPolicyTest.kt ====
class BubbleTimeoutPolicyTest {
    @Test
    fun dimOnTimeoutDocksToEdgeThenDims() {
        // 变暗留置：必须先自动贴边，贴边完成后再变暗留置，不能原地直接变暗。
        assertEquals(
            listOf(BubbleTimeoutStep.Dock, BubbleTimeoutStep.Dim),
            BubbleTimeoutPolicy.steps(
                dismissOnTimeout = false,
                noticeOnly = false,
                dimOnTimeout = true,
                dockingAllowed = true,
            ),
        )
    }

    @Test
    fun dimOffStillDocksOnly() {
        assertEquals(
            listOf(BubbleTimeoutStep.Dock),
            BubbleTimeoutPolicy.steps(
                dismissOnTimeout = false,
                noticeOnly = false,
                dimOnTimeout = false,
                dockingAllowed = true,
            ),
        )
    }

    @Test
    fun dismissOnTimeoutStillDismissesWithoutDockOrDim() {
        assertEquals(
            listOf(BubbleTimeoutStep.Dismiss),
            BubbleTimeoutPolicy.steps(
                dismissOnTimeout = true,
                noticeOnly = false,
                dimOnTimeout = true,
                dockingAllowed = true,
            ),
        )
    }

    @Test
    fun noticeOnlyStillDismisses() {
        assertEquals(
            listOf(BubbleTimeoutStep.Dismiss),
            BubbleTimeoutPolicy.steps(
                dismissOnTimeout = false,
                noticeOnly = true,
                dimOnTimeout = true,
                dockingAllowed = true,
            ),
        )
    }

    @Test
    fun dimWithoutDockingFallsBackToDimInPlace() {
        assertEquals(
            listOf(BubbleTimeoutStep.Dim),
            BubbleTimeoutPolicy.steps(
                dismissOnTimeout = false,
                noticeOnly = false,
                dimOnTimeout = true,
                dockingAllowed = false,
            ),
        )
        assertEquals(
            listOf(BubbleTimeoutStep.Dismiss),
            BubbleTimeoutPolicy.steps(
                dismissOnTimeout = false,
                noticeOnly = false,
                dimOnTimeout = false,
                dockingAllowed = false,
            ),
        )
    }

    @Test
    fun flashlightOverrideKeepsBubbleUntilDismissed() {
        // -1（仅手电筒建议）常驻不计时：到点收起会让「关闭手电筒」入口在手电仍亮时消失。
        assertTrue(item(timeoutOverride = ImmediateSuggestionController.KEEP_UNTIL_DISMISSED).keepsUntilDismissed)
        // null/0 跟随「气泡停留」；正数覆盖值同样参与计时判定，不是常驻。
        assertFalse(item(timeoutOverride = null).keepsUntilDismissed)
        assertFalse(item(timeoutOverride = ImmediateSuggestionController.USE_BUBBLE_TIMEOUT).keepsUntilDismissed)
        assertFalse(item(timeoutOverride = 10).keepsUntilDismissed)
    }

    private fun item(timeoutOverride: Int?): BubbleItem =
        BubbleItem(
            identity = BubbleIdentity("com.example", 0, "k1"),
            payload = BubblePayload(null, null, "com.example", "title", "body"),
            contentIntent = null,
            timeoutOverride = timeoutOverride,
        )
}

// ==== 来源：bubble/ForegroundMatchTest.kt ====
/**
 * 前台豁免必须区分「主应用」与「分身应用」：两者包名相同、userId 不同。
 */
class ForegroundMatchTest {
    private val main = BubbleEnvironmentGate.ForegroundApp("com.example", 0)
    private val clone = BubbleEnvironmentGate.ForegroundApp("com.example", 999)
    private val other = BubbleEnvironmentGate.ForegroundApp("com.other", 0)

    @Test
    fun mainAppForegroundExemptsOnlyMainAppNotifications() {
        assertTrue(BubbleEnvironmentGate.matchesForeground(main, "com.example", 0))
        // 主应用在前台时，分身自己的通知不该被豁免。
        assertFalse(BubbleEnvironmentGate.matchesForeground(main, "com.example", 999))
        assertFalse(BubbleEnvironmentGate.matchesForeground(main, "com.other", 0))
    }

    @Test
    fun cloneForegroundExemptsOnlyThatClone() {
        assertTrue(BubbleEnvironmentGate.matchesForeground(clone, "com.example", 999))
        // 分身在前台时，主应用的通知不该被豁免。
        assertFalse(BubbleEnvironmentGate.matchesForeground(clone, "com.example", 0))
        assertFalse(BubbleEnvironmentGate.matchesForeground(other, "com.example", 999))
    }

    @Test
    fun unknownForegroundNeverExempts() {
        val unknown = BubbleEnvironmentGate.ForegroundApp(null, 0)
        assertFalse(BubbleEnvironmentGate.matchesForeground(unknown, "com.example", 0))
    }
}
