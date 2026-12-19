package io.github.hoerire.free.logic

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import io.github.hoerire.free.logic.sidebar.AllAppsEndpointAdapterSchedule

/** 更多面板适配器补绑的轮询间隔。 */
class AllAppsEndpointAdapterScheduleTest {
    @Test
    fun `轮询间隔逐次加长`() {
        val delays =
            (0 until DELAY_COUNT).map { attempt ->
                requireNotNull(AllAppsEndpointAdapterSchedule.fallbackDelayMs(attempt))
            }
        assertEquals(listOf(60L, 150L, 350L, 700L, 1300L, 2200L), delays)
        assertEquals(delays.sorted(), delays)
    }

    @Test
    fun `间隔用尽后不再等待`() {
        assertNull(AllAppsEndpointAdapterSchedule.fallbackDelayMs(DELAY_COUNT))
        assertNull(AllAppsEndpointAdapterSchedule.fallbackDelayMs(DELAY_COUNT + 1))
    }

    @Test
    fun `每一次轮询都有间隔`() {
        for (attempt in 0 until DELAY_COUNT) {
            assertTrue(AllAppsEndpointAdapterSchedule.fallbackDelayMs(attempt) != null)
        }
    }

    private companion object {
        const val DELAY_COUNT = 6
    }
}
