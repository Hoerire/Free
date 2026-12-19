package io.github.hoerire.free.logic

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import io.github.hoerire.free.logic.radial.FreeformCancelWatch

class FreeformCancelWatchTest {
    @Test
    fun aSecondWatchIsNotScheduledWhileOneIsPending() {
        val watch = FreeformCancelWatch()
        val first = watch.request()
        assertNotNull(first)
        // 观察窗在等待时不重复投递。
        assertNull(watch.request())
    }

    @Test
    fun watchElapsesWithoutActivityAndFreesTheSlot() {
        val watch = FreeformCancelWatch()
        val token = watch.request() ?: error("观察窗没有启动")
        assertTrue(watch.isElapsed(token))
        // 到期后等待位空出，下一次取消可以再启动观察窗。
        assertEquals(token + 1, watch.request())
    }

    @Test
    fun activityInvalidatesThePendingWatch() {
        val watch = FreeformCancelWatch()
        val token = watch.request() ?: error("观察窗没有启动")
        // 有移动或抬手到达：这条流仍在投递事件，到期的观察窗不再有效。
        watch.onActivity()
        assertFalse(watch.isElapsed(token))
    }

    @Test
    fun activityAllowsANewWatchWithANewToken() {
        val watch = FreeformCancelWatch()
        val first = watch.request() ?: error("观察窗没有启动")
        watch.onActivity()
        val second = watch.request()
        assertNotEquals(first, second)
        // 旧观察窗的到期通知不影响新观察窗。
        assertFalse(watch.isElapsed(first))
        assertTrue(watch.isElapsed(second ?: error("观察窗没有启动")))
    }

    @Test
    fun activityWithoutAPendingWatchStillInvalidatesEarlierTokens() {
        val watch = FreeformCancelWatch()
        watch.onActivity()
        val token = watch.request()
        assertFalse(watch.isElapsed(token!! - 1))
        assertTrue(watch.isElapsed(token))
    }
}
