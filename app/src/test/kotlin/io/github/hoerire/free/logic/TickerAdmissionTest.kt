package io.github.hoerire.free.logic

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import io.github.hoerire.free.logic.ticker.TickerAdmission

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
