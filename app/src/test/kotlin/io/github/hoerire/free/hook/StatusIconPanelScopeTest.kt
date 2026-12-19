package io.github.hoerire.free.hook

import io.github.hoerire.free.logic.icon.StatusIconPanelPolicy
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import io.github.hoerire.free.hook.icon.findQsFractionMethods

/**
 * 隐藏图标作用域回归：ColorOS 17 的分离式控制中心不应被当作收起态隐藏。
 *
 * 根因：控制中心比例回调 `updateQSExpandFraction` 在 ColorOS 17 为 3 参 (F,F,Z)，
 * 旧代码按 4 参 (F,F,F,Z) getMethod 直接失败；同时 PanelExpansionInteractor 只反映
 * 通知中心，控制中心展开时 isFullyCollapsed 仍为 true。
 */
class StatusIconPanelScopeTest {

    private class FakeHost {
        // ColorOS 17：控制中心比例回调（3 参）
        fun updateQSExpandFraction(fraction: Float, other: Float, flag: Boolean) {}

        // ColorOS 15/16：旧 4 参重载
        fun updateQSExpandFraction(fraction: Float, a: Float, b: Float, flag: Boolean) {}

        // 首参不是 Float：不应被匹配（避免误挂同名非比例方法）
        fun updateQSExpandFraction(value: Int) {}

        // 名字不同：不应被匹配
        fun updateQsOtherFraction(fraction: Float) {}
    }

    @Test
    fun `ColorOS 17 的三参控制中心比例回调能被找到`() {
        val methods = findQsFractionMethods(FakeHost::class.java)
        val signatures = methods.map { it.parameterTypes.size }.sorted()
        assertEquals(listOf(3, 4), signatures)
        assertTrue(methods.all { it.name == "updateQSExpandFraction" })
    }

    @Test
    fun `控制中心展开时交互对象仍报收起也要视为展开`() {
        // 通知中心交互对象报告 isFullyCollapsed=true，但控制中心比例已到 1
        assertTrue(
            StatusIconPanelPolicy.panelExpandedByInteractor(
                tracking = false,
                fullyCollapsed = true,
                hasFraction = true,
                fraction = 1f,
                threshold = 0.01f,
            ) == true,
        )
    }

    @Test
    fun `交互对象判定优先级与兜底`() {
        // 拖动中直接视为展开
        assertTrue(StatusIconPanelPolicy.panelExpandedByInteractor(true, true, true, 0f, 0.01f) == true)
        // 交互对象明确展开
        assertTrue(StatusIconPanelPolicy.panelExpandedByInteractor(false, false, true, 0f, 0.01f) == true)
        // 交互对象明确收起且比例为 0 → 收起
        assertFalse(StatusIconPanelPolicy.panelExpandedByInteractor(false, true, true, 0f, 0.01f) == true)
        // 比例为 0 且交互对象无结论 → 交由调用方兜底
        assertNull(StatusIconPanelPolicy.panelExpandedByInteractor(false, null, true, 0f, 0.01f))
        // 阈值边界：等于阈值不算展开，大于才算
        assertFalse(StatusIconPanelPolicy.panelExpandedByInteractor(false, true, true, 0.01f, 0.01f) == true)
        assertTrue(StatusIconPanelPolicy.panelExpandedByInteractor(false, true, true, 0.011f, 0.01f) == true)
        // 尚未收到过比例时不采信 fraction
        assertFalse(StatusIconPanelPolicy.panelExpandedByInteractor(false, true, false, 1f, 0.01f) == true)
    }
}
