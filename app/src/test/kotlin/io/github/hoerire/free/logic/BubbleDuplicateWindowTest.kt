package io.github.hoerire.free.logic

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import io.github.hoerire.free.logic.bubble.BubbleDuplicateWindow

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
