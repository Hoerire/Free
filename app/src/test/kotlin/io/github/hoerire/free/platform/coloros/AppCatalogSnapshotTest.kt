package io.github.hoerire.free.platform.coloros

import io.github.hoerire.free.config.ModuleSettingsSnapshot
import io.github.hoerire.free.config.PinnedTarget
import io.github.hoerire.free.config.RadialGroupSide
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import io.github.hoerire.free.platform.coloros.sidebar.AppCatalogSnapshot

/**
 * 已准备好的目录快照与「最新一次请求」是否算同一份配置。
 *
 * 判定过宽会拿旧图标去启动新应用，过窄则每次调设置都白重建一遍。
 */
class AppCatalogSnapshotTest {
    private val defaults = ModuleSettingsSnapshot()

    private fun prepared(settings: ModuleSettingsSnapshot): AppCatalogSnapshot =
        AppCatalogSnapshot(settings = settings)

    @Test
    fun `迟到的旧目录无法覆盖更新的选择`() {
        val finished = prepared(defaults)
        assertTrue(finished.matches(defaults))
        assertFalse("固定项状态变了就不算同一份", finished.matches(defaults.copy(pinsSaved = true)))
    }

    @Test
    fun `无关的手势设置不会让已备好的图标失效`() {
        val finished = prepared(defaults)
        assertTrue(finished.matches(defaults.copy(cornerTriggerRangeDp = 100, enabled = true)))
    }

    @Test
    fun `改动第二组固定项会让目录失效`() {
        val finished = prepared(defaults)
        val edited = defaults.copy(
            alternatePinnedTargets = listOf(PinnedTarget.App("com.alt", "com.alt.Main")),
        )
        assertFalse(finished.matches(edited))
    }

    @Test
    fun `面板过滤名单变化会让目录失效`() {
        val finished = prepared(defaults)
        assertFalse(
            "面板过滤影响自绘面板列表，名单变化必须重建",
            finished.matches(defaults.copy(panelHiddenPackages = listOf("com.hidden.app"))),
        )
    }

    @Test
    fun `只切换生效侧不需要重建目录`() {
        // 两组目录总是一起准备，换边只是决定这一侧取哪一份。
        val finished = prepared(defaults)
        assertTrue(finished.matches(defaults.copy(secondaryGroupSide = RadialGroupSide.Left)))
    }
}
