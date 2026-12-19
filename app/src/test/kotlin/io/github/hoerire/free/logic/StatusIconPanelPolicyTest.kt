package io.github.hoerire.free.logic

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import io.github.hoerire.free.logic.icon.StatusIconPanelPolicy

/**
 * 面板展开判定与显现目标的纯逻辑回归。
 *
 * 安全方向固定为「宁可显示，不可永久隐藏」：读不到面板状态时按已展开处理。
 */
class StatusIconPanelPolicyTest {

    private val threshold = StatusIconPanelPolicy.SHADE_THRESHOLD

    private fun byInteractor(
        tracking: Boolean?,
        fullyCollapsed: Boolean?,
        hasFraction: Boolean,
        fraction: Float,
    ): Boolean? =
        StatusIconPanelPolicy.panelExpandedByInteractor(
            tracking,
            fullyCollapsed,
            hasFraction,
            fraction,
            threshold,
        )

    @Test
    fun `交互对象无结论时返回 null`() {
        assertNull(byInteractor(tracking = false, fullyCollapsed = null, hasFraction = true, fraction = 0f))
        assertNull(byInteractor(tracking = null, fullyCollapsed = null, hasFraction = false, fraction = 1f))
    }

    @Test
    fun `交互对象正在拖动时一律视为展开`() {
        assertTrue(
            byInteractor(tracking = true, fullyCollapsed = true, hasFraction = false, fraction = 0f) == true,
        )
    }

    @Test
    fun `交互对象未完全收起即视为展开`() {
        assertTrue(
            byInteractor(tracking = false, fullyCollapsed = false, hasFraction = false, fraction = 0f) == true,
        )
    }

    @Test
    fun `交互对象明确收起时只有收到过比例且比例超过阈值才算展开`() {
        // 未收到过 Oplus 比例时不采信比例。
        assertFalse(
            byInteractor(tracking = false, fullyCollapsed = true, hasFraction = false, fraction = 1f) == true,
        )
        assertFalse(
            byInteractor(tracking = false, fullyCollapsed = true, hasFraction = true, fraction = threshold) == true,
        )
        assertTrue(
            byInteractor(tracking = false, fullyCollapsed = true, hasFraction = true, fraction = 0.011f) == true,
        )
    }

    @Test
    fun `收到过比例时只看比例`() {
        // 展开标记不再参与：比例归零即收起。
        assertFalse(
            StatusIconPanelPolicy.expandedWithoutInteractor(
                hasFraction = true,
                fraction = 0f,
                shadeOpen = true,
                threshold = threshold,
            ),
        )
        assertTrue(
            StatusIconPanelPolicy.expandedWithoutInteractor(
                hasFraction = true,
                fraction = 0.5f,
                shadeOpen = false,
                threshold = threshold,
            ),
        )
    }

    @Test
    fun `未收到比例时参考展开标记`() {
        // 手势下拉不一定更新 AOSP 的比例，比例与标记任一成立即展开。
        assertTrue(
            StatusIconPanelPolicy.expandedWithoutInteractor(
                hasFraction = false,
                fraction = 0f,
                shadeOpen = true,
                threshold = threshold,
            ),
        )
        assertTrue(
            StatusIconPanelPolicy.expandedWithoutInteractor(
                hasFraction = false,
                fraction = 0.02f,
                shadeOpen = false,
                threshold = threshold,
            ),
        )
        assertFalse(
            StatusIconPanelPolicy.expandedWithoutInteractor(
                hasFraction = false,
                fraction = 0f,
                shadeOpen = false,
                threshold = threshold,
            ),
        )
    }

    @Test
    fun `比例等于阈值不算展开`() {
        assertFalse(
            StatusIconPanelPolicy.expandedWithoutInteractor(
                hasFraction = false,
                fraction = threshold,
                shadeOpen = false,
                threshold = threshold,
            ),
        )
    }

    @Test
    fun `锁屏与已下拉时完全显示`() {
        assertEquals(
            1f,
            StatusIconPanelPolicy.revealTarget(
                keyguardLocked = true,
                shadeOpen = false,
                hasFraction = false,
                fraction = 0f,
            ),
            0f,
        )
        assertEquals(
            1f,
            StatusIconPanelPolicy.revealTarget(
                keyguardLocked = false,
                shadeOpen = true,
                hasFraction = true,
                fraction = 0f,
            ),
            0f,
        )
    }

    @Test
    fun `其余情况跟随比例 未收到比例则隐藏`() {
        assertEquals(
            0.4f,
            StatusIconPanelPolicy.revealTarget(
                keyguardLocked = false,
                shadeOpen = false,
                hasFraction = true,
                fraction = 0.4f,
            ),
            0f,
        )
        assertEquals(
            0f,
            StatusIconPanelPolicy.revealTarget(
                keyguardLocked = false,
                shadeOpen = false,
                hasFraction = false,
                fraction = 0.8f,
            ),
            0f,
        )
    }

    @Test
    fun `显现目标被限定在 0 到 1 之间`() {
        assertEquals(1f, StatusIconPanelPolicy.revealChange(1.5f, 0f)!!, 0f)
        assertEquals(0f, StatusIconPanelPolicy.revealChange(-0.5f, 1f)!!, 0f)
    }

    @Test
    fun `非有限值不更新显现程度`() {
        assertNull(StatusIconPanelPolicy.revealChange(Float.NaN, 0.5f))
        assertNull(StatusIconPanelPolicy.revealChange(Float.POSITIVE_INFINITY, 0f))
        assertNull(StatusIconPanelPolicy.revealChange(Float.NEGATIVE_INFINITY, 1f))
    }

    @Test
    fun `锁屏由锁定变为解锁才触发槽位重算`() {
        assertTrue(StatusIconPanelPolicy.isUnlockTransition(previousLocked = true, keyguardLocked = false))
        assertFalse(StatusIconPanelPolicy.isUnlockTransition(previousLocked = true, keyguardLocked = true))
        assertFalse(StatusIconPanelPolicy.isUnlockTransition(previousLocked = false, keyguardLocked = true))
        assertFalse(StatusIconPanelPolicy.isUnlockTransition(previousLocked = false, keyguardLocked = false))
    }

    @Test
    fun `解锁重置首次触发且同一次解锁只重置一次`() {
        // 解锁广播与采样转换可能先后到达：去重窗口内只允许第一次触发布位重置。
        assertTrue(StatusIconPanelPolicy.shouldResetAfterUnlock(lastResetUptimeMs = -1L, nowUptimeMs = 0L))
        assertFalse(StatusIconPanelPolicy.shouldResetAfterUnlock(1000L, 1100L))
        assertFalse(StatusIconPanelPolicy.shouldResetAfterUnlock(1000L, 1999L))
        assertTrue(StatusIconPanelPolicy.shouldResetAfterUnlock(1000L, 2000L))
        assertTrue(StatusIconPanelPolicy.shouldResetAfterUnlock(1000L, 3500L))
        assertEquals(1000L, StatusIconPanelPolicy.UNLOCK_RESET_WINDOW_MS)
    }

    @Test
    fun `变化不足最小变化量时不更新`() {
        // 逐帧回调里重复的目标值是常态，每次都更新会无谓地标脏重绘。
        assertNull(StatusIconPanelPolicy.revealChange(0.5f, 0.5f))
        assertNull(StatusIconPanelPolicy.revealChange(0.5005f, 0.5f))
        assertNull(StatusIconPanelPolicy.revealChange(0.4995f, 0.5f))
        assertEquals(0.5011f, StatusIconPanelPolicy.revealChange(0.5011f, 0.5f)!!, 0f)
        assertEquals(0.001f, StatusIconPanelPolicy.REVEAL_EPSILON, 0f)
    }
}
