package io.github.hoerire.free.logic

import org.junit.Assert.assertEquals
import org.junit.Test
import io.github.hoerire.free.logic.bubble.BubbleLanding
import io.github.hoerire.free.logic.bubble.BubbleLandingRules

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
