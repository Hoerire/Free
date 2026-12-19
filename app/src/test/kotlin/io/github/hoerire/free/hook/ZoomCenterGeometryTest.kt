package io.github.hoerire.free.hook

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import io.github.hoerire.free.hook.system.ZoomCenterGeometry

class ZoomCenterGeometryTest {
    @Test
    fun `按可见宽度算出的左沿与系统居中分支一致`() {
        // 1.5K 本机：可见宽 1020，屏幕 1272 -> 左右各 126
        assertEquals(126, ZoomCenterGeometry.centeredLeft(636, 1020))
        // 另一台 1216 宽机型：可见宽 991 -> 左 113（整数除法的中点偏右一格）
        assertEquals(113, ZoomCenterGeometry.centeredLeft(608, 991))
        // 奇数差：与系统整数除法一致，向下取整
        assertEquals(112, ZoomCenterGeometry.centeredLeft(608, 993))
    }

    @Test
    fun `右沿按缩放前宽度保留`() {
        val left = ZoomCenterGeometry.centeredLeft(608, 991)
        assertEquals(113 + 1216, ZoomCenterGeometry.centeredRight(left, 1216))
    }

    @Test
    fun `明确要求靠边的 flag 不参与居中`() {
        for (flag in listOf(13, 14, 22, 31)) {
            assertTrue(ZoomCenterGeometry.isSideFlag(flag))
        }
        for (flag in listOf(-1, 0, 10, 12)) {
            assertFalse(ZoomCenterGeometry.isSideFlag(flag))
        }
    }
}
