package io.github.hoerire.free.hook

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import io.github.hoerire.free.hook.icon.NotificationIconMonoNotificationReader

/**
 * 通知对象反射读取的回归：手绘字形表识别特例只需要 category / tag / channel，
 * 任一字段缺失或为空串都应返回 null，不读取通知正文。
 */
class NotificationIconMonoNotificationReaderTest {

    /** 通知对象的形态：category 是公开字段，channelId 经方法读取。 */
    class FakeNotification(
        private val channelId: String,
        @JvmField val category: String = "missed_call",
    ) {
        fun getChannelId(): String = channelId
    }

    class FakeSbn(private val tag: String, private val inner: Any?) {
        fun getTag(): String = tag

        fun getNotification(): Any? = inner
    }

    class TagOnly(private val tag: String) {
        fun getTag(): String = tag
    }

    @Test
    fun readsCategoryTagAndChannel() {
        val meta = NotificationIconMonoNotificationReader.overrideMeta(
            FakeSbn("tag_a", FakeNotification("channel_a", "missed_call")),
        )
        assertEquals("missed_call", meta.first)
        assertEquals("tag_a", meta.second)
        assertEquals("channel_a", meta.third)
    }

    @Test
    fun nullNotificationYieldsAllNull() {
        val meta = NotificationIconMonoNotificationReader.overrideMeta(null)
        assertNull(meta.first)
        assertNull(meta.second)
        assertNull(meta.third)
    }

    @Test
    fun missingNotificationLeavesCategoryAndChannelNull() {
        val meta = NotificationIconMonoNotificationReader.overrideMeta(FakeSbn("tag_a", null))
        assertNull(meta.first)
        assertEquals("tag_a", meta.second)
        assertNull(meta.third)
    }

    @Test
    fun emptyStringsAreTreatedAsAbsent() {
        val meta = NotificationIconMonoNotificationReader.overrideMeta(
            FakeSbn("", FakeNotification("", "")),
        )
        assertNull(meta.first)
        assertNull(meta.second)
        assertNull(meta.third)
    }

    @Test
    fun stringReaderIgnoresMissingMethodsAndEmptyResults() {
        assertNull(NotificationIconMonoNotificationReader.string(null, "getTag"))
        assertNull(NotificationIconMonoNotificationReader.string(TagOnly("tag_b"), "getChannelId"))
        assertEquals("tag_b", NotificationIconMonoNotificationReader.string(TagOnly("tag_b"), "getTag"))
        assertNull(NotificationIconMonoNotificationReader.string(TagOnly(""), "getTag"))
    }
}
