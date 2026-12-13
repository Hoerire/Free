package io.github.hoerire.free.gesture

import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * 上滑改写规则：普通小窗上的原生上滑一律换成变迷你，不再区分手势是否来自底部横条。
 */
class HandleSwipeUpModeRemapperTest {
    private fun rewrite(
        mode: Int,
        state: Int,
        enabled: Boolean = true,
    ): Int = HandleSwipeUpModeRemapper.remap(enabled, mode, state)

    @Test
    fun `普通小窗的上滑改为原生变迷你`() {
        assertEquals(4, rewrite(mode = 0, state = 1))
    }

    @Test
    fun `关闭开关后原样放行`() {
        assertEquals(0, rewrite(mode = 0, state = 1, enabled = false))
    }

    @Test
    fun `非上滑或非普通小窗都保留宿主模式`() {
        assertEquals(1, rewrite(1, 1))
        assertEquals(0, rewrite(0, 2))
        assertEquals(-1, rewrite(-1, 1))
        assertEquals(6, rewrite(6, 1))
    }
}
