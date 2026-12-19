package io.github.hoerire.free.bubble

import io.github.hoerire.free.config.ModuleSettingsSnapshot
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import io.github.hoerire.free.bubble.coordinator.BubbleSettings
import io.github.hoerire.free.bubble.coordinator.BubblePreviewPolicy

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
