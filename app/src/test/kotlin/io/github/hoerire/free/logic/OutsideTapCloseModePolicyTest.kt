package io.github.hoerire.free.logic

import io.github.hoerire.free.config.OutsideTapCloseMode
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import io.github.hoerire.free.logic.window.OutsideTapCloseModePolicy

class OutsideTapCloseModePolicyTest {

    @Test
    fun `档位只在总闸与环境闸门都放行时生效`() {
        assertEquals(
            OutsideTapCloseMode.SingleTap,
            OutsideTapCloseModePolicy.activeMode(true, { true }, OutsideTapCloseMode.SingleTap),
        )
        assertEquals(
            OutsideTapCloseMode.DoubleTap,
            OutsideTapCloseModePolicy.activeMode(true, { true }, OutsideTapCloseMode.DoubleTap),
        )
        assertEquals(
            OutsideTapCloseMode.BottomTap,
            OutsideTapCloseModePolicy.activeMode(true, { true }, OutsideTapCloseMode.BottomTap),
        )
    }

    @Test
    fun `任一闸门关闭时档位为未启用`() {
        assertEquals(
            OutsideTapCloseMode.Disabled,
            OutsideTapCloseModePolicy.activeMode(false, { true }, OutsideTapCloseMode.SingleTap),
        )
        assertEquals(
            OutsideTapCloseMode.Disabled,
            OutsideTapCloseModePolicy.activeMode(true, { false }, OutsideTapCloseMode.DoubleTap),
        )
        assertEquals(
            OutsideTapCloseMode.Disabled,
            OutsideTapCloseModePolicy.activeMode(false, { false }, OutsideTapCloseMode.BottomTap),
        )
        assertEquals(
            OutsideTapCloseMode.Disabled,
            OutsideTapCloseModePolicy.activeMode(true, { true }, OutsideTapCloseMode.Disabled),
        )
    }

    @Test
    fun `总闸关闭时不读取环境闸门`() {
        // 环境闸门要读模块状态、前台应用与锁屏，位于指针事件与触摸区刷新的调用热路径：
        // 总闸关闭时不得读取。
        var reads = 0
        val environmentActive = { reads++; true }
        assertEquals(
            OutsideTapCloseMode.Disabled,
            OutsideTapCloseModePolicy.activeMode(false, environmentActive, OutsideTapCloseMode.SingleTap),
        )
        assertEquals(0, reads)
        assertEquals(
            OutsideTapCloseMode.SingleTap,
            OutsideTapCloseModePolicy.activeMode(true, environmentActive, OutsideTapCloseMode.SingleTap),
        )
        assertEquals(1, reads)
    }

    @Test
    fun `环境闸门要求模块可用且前台应用不在排除列表内`() {
        assertTrue(OutsideTapCloseModePolicy.environmentAllowed(moduleActive = true, foregroundExcluded = false))
        assertFalse(OutsideTapCloseModePolicy.environmentAllowed(moduleActive = false, foregroundExcluded = false))
        assertFalse(OutsideTapCloseModePolicy.environmentAllowed(moduleActive = true, foregroundExcluded = true))
    }

    @Test
    fun `保护标记只在档位生效时保留`() {
        assertTrue(OutsideTapCloseModePolicy.protectionWanted(true, true, OutsideTapCloseMode.SingleTap))
        assertTrue(OutsideTapCloseModePolicy.protectionWanted(true, true, OutsideTapCloseMode.BottomTap))
        assertFalse(OutsideTapCloseModePolicy.protectionWanted(false, true, OutsideTapCloseMode.SingleTap))
        assertFalse(OutsideTapCloseModePolicy.protectionWanted(true, false, OutsideTapCloseMode.SingleTap))
        assertFalse(OutsideTapCloseModePolicy.protectionWanted(true, true, OutsideTapCloseMode.Disabled))
    }

    @Test
    fun `保护标记的去留与档位是否生效一致`() {
        for (zoom in listOf(true, false)) {
            for (environment in listOf(true, false)) {
                for (mode in OutsideTapCloseMode.entries) {
                    val active =
                        OutsideTapCloseModePolicy.activeMode(zoom, { environment }, mode) != OutsideTapCloseMode.Disabled
                    assertEquals(active, OutsideTapCloseModePolicy.protectionWanted(environment, zoom, mode))
                }
            }
        }
    }
}
