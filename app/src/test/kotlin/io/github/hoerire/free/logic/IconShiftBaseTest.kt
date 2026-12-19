package io.github.hoerire.free.logic

import org.junit.Assert.assertEquals
import org.junit.Test
import io.github.hoerire.free.logic.icon.IconShiftBase

class IconShiftBaseTest {
    @Test
    fun firstSightUsesCurrentAsBase() {
        assertEquals(12f, IconShiftBase.resolve(12f, null, null), 0.001f)
    }

    @Test
    fun ourOwnShiftDoesNotBecomeTheNextBase() {
        // 上一轮基准 0、写入 86；宿主没动，读到 86 仍应把基准保持为 0。
        assertEquals(0f, IconShiftBase.resolve(86f, 86f, 0f), 0.001f)
    }

    @Test
    fun hostResetAdoptsCurrent() {
        // 宿主把 translationX 写回 0（动画收尾），基准跟着回到 0。
        assertEquals(0f, IconShiftBase.resolve(0f, 86f, 40f), 0.001f)
    }

    @Test
    fun hostOwnTranslationBecomesNewBase() {
        // 宿主自己给了 3（例如入场动画），采用它。
        assertEquals(3f, IconShiftBase.resolve(3f, 86f, 0f), 0.001f)
    }

    @Test
    fun subPixelDifferenceStaysOnStoredBase() {
        assertEquals(0f, IconShiftBase.resolve(86.3f, 86f, 0f), 0.001f)
    }
}
