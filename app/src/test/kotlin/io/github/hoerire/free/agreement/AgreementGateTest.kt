package io.github.hoerire.free.agreement

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** 用户协议展示条件与「滚动到底才可同意」判定的契约测试。 */
class AgreementGateTest {
    @Test
    fun `首次打开没有同意记录时展示协议`() {
        assertTrue(AgreementGate.shouldShow(accepted = false))
    }

    @Test
    fun `已同意且正文未变时不再展示协议`() {
        assertFalse(AgreementGate.shouldShow(accepted = true, acceptedRevision = "abc", currentRevision = "abc"))
    }

    @Test
    fun `协议正文改过之后重新展示`() {
        assertTrue(AgreementGate.shouldShow(accepted = true, acceptedRevision = "abc", currentRevision = "def"))
        // 旧版本没有指纹记录时（空串）也重新展示一次，确保新条款被看到。
        assertTrue(AgreementGate.shouldShow(accepted = true, acceptedRevision = "", currentRevision = "def"))
    }

    @Test
    fun `正文指纹随内容变化且稳定`() {
        val a = AgreementGate.revisionOf("协议正文 A")
        val b = AgreementGate.revisionOf("协议正文 B")
        assertEquals(a, AgreementGate.revisionOf("协议正文 A"))
        assertNotEquals(a, b)
        assertEquals(16, a.length)
    }

    @Test
    fun `未滚动到底不能同意`() {
        assertFalse(
            AgreementGate.canAccept(
                contentLoaded = true,
                scrollOffsetPx = 0,
                maxScrollPx = 1200,
            ),
        )
        // 距底部还差 3px，超出 2px 容错，仍不可同意。
        assertFalse(
            AgreementGate.canAccept(
                contentLoaded = true,
                scrollOffsetPx = 1197,
                maxScrollPx = 1200,
                tolerancePx = 2,
            ),
        )
    }

    @Test
    fun `滚动到底或处于容错范围内才可同意`() {
        assertTrue(
            AgreementGate.canAccept(
                contentLoaded = true,
                scrollOffsetPx = 1198,
                maxScrollPx = 1200,
                tolerancePx = 2,
            ),
        )
        assertTrue(
            AgreementGate.canAccept(
                contentLoaded = true,
                scrollOffsetPx = 1200,
                maxScrollPx = 1200,
                tolerancePx = 0,
            ),
        )
        // 惯性回弹等场景下偏移可能超过最大值，仍视为已到底。
        assertTrue(
            AgreementGate.canAccept(
                contentLoaded = true,
                scrollOffsetPx = 1260,
                maxScrollPx = 1200,
                tolerancePx = 2,
            ),
        )
    }

    @Test
    fun `内容尚未加载时即使处于底部也不能同意`() {
        assertFalse(
            AgreementGate.canAccept(
                contentLoaded = false,
                scrollOffsetPx = 0,
                maxScrollPx = 0,
            ),
        )
    }

    @Test
    fun `内容不足一屏时视为已到底`() {
        assertTrue(AgreementGate.isAtBottom(scrollOffsetPx = 0, maxScrollPx = 0))
        assertTrue(AgreementGate.isAtBottom(scrollOffsetPx = 0, maxScrollPx = -1))
        assertTrue(
            AgreementGate.canAccept(
                contentLoaded = true,
                scrollOffsetPx = 0,
                maxScrollPx = 0,
            ),
        )
    }

    @Test
    fun `容错距离和负偏移按合法范围处理`() {
        assertFalse(
            AgreementGate.isAtBottom(
                scrollOffsetPx = -10,
                maxScrollPx = 100,
                tolerancePx = 2,
            ),
        )
        // 负数容错按 0 处理：必须真正滚到最大值。
        assertFalse(
            AgreementGate.isAtBottom(
                scrollOffsetPx = 99,
                maxScrollPx = 100,
                tolerancePx = -5,
            ),
        )
        assertTrue(
            AgreementGate.isAtBottom(
                scrollOffsetPx = 100,
                maxScrollPx = 100,
                tolerancePx = -5,
            ),
        )
    }
}
