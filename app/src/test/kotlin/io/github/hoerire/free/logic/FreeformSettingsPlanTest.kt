package io.github.hoerire.free.logic

import io.github.hoerire.free.config.ModuleSettingsSnapshot
import io.github.hoerire.free.config.PredictiveBackMode
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import io.github.hoerire.free.logic.radial.FreeformSettingsPlanPolicy

class FreeformSettingsPlanTest {
    private val enabled = ModuleSettingsSnapshot(enabled = true)

    private fun decide(
        previous: ModuleSettingsSnapshot = enabled,
        settings: ModuleSettingsSnapshot = enabled,
        pointerRegistered: Boolean = true,
        colorOs17OrNewer: Boolean = true,
        catalogMatchesSettings: Boolean = true,
        catalogEmpty: Boolean = false,
        hasSidebarPins: Boolean = false,
        hostingPanel: Boolean = false,
    ) = FreeformSettingsPlanPolicy.decide(
        previous, settings, pointerRegistered, colorOs17OrNewer,
        catalogMatchesSettings, catalogEmpty, hasSidebarPins, hostingPanel,
    )

    @Test
    fun unchangedSettingsKeepEverythingAsIs() {
        val plan = decide()
        assertFalse(plan.resetPanelFallback)
        assertFalse(plan.resuming)
        assertTrue(plan.monitorActive)
        assertFalse(plan.refreshSidebarEntries)
        assertFalse(plan.refreshCatalog)
        assertFalse(plan.reloadCatalogApps)
        assertFalse(plan.teardownMenu)
    }

    @Test
    fun disabledModuleResetsFallbackAndTearsDownTheMenu() {
        val plan = decide(settings = ModuleSettingsSnapshot(enabled = false))
        assertTrue(plan.resetPanelFallback)
        assertFalse(plan.monitorActive)
        assertFalse(plan.refreshCatalog)
        assertTrue(plan.teardownMenu)
    }

    @Test
    fun unregisteredInputChannelCountsAsResuming() {
        val plan = decide(pointerRegistered = false)
        assertTrue(plan.resuming)
        assertTrue(plan.refreshCatalog)
        assertTrue(plan.reloadCatalogApps)
    }

    @Test
    fun panelResumedFromOffResetsFallbackAndReloadsCatalog() {
        val cornerOff = ModuleSettingsSnapshot(enabled = true, radialInteractionEnabled = false)
        val plan = decide(previous = cornerOff, settings = cornerOff.copy(desktopSwipePanel = true))
        assertTrue(plan.resuming)
        assertTrue(plan.resetPanelFallback)
        assertTrue(plan.refreshCatalog)
        assertTrue(plan.reloadCatalogApps)
    }

    @Test
    fun panelSourceChangeResetsFallbackWithoutResuming() {
        val plan = decide(settings = enabled.copy(panelHiddenPackages = listOf("com.example")))
        assertTrue(plan.resetPanelFallback)
        assertFalse(plan.resuming)
    }

    @Test
    fun staleCatalogIsRefreshedWithoutReloadingApps() {
        val plan = decide(catalogMatchesSettings = false)
        assertTrue(plan.refreshCatalog)
        assertFalse(plan.reloadCatalogApps)
    }

    @Test
    fun emptyCatalogIsReloaded() {
        val plan = decide(catalogEmpty = true)
        assertTrue(plan.refreshCatalog)
        assertTrue(plan.reloadCatalogApps)
    }

    @Test
    fun sidebarEntriesRefreshOnlyWithPinsAndARestart() {
        assertFalse(decide(hasSidebarPins = true).refreshSidebarEntries)
        val plan = decide(
            settings = enabled.copy(pinsSaved = true),
            hasSidebarPins = true,
        )
        assertTrue(plan.refreshSidebarEntries)
        assertTrue(plan.reloadCatalogApps)
    }

    @Test
    fun monitorStaysRegisteredForOtherConsumersWhenCornerIsOff() {
        val cornerOff = enabled.copy(radialInteractionEnabled = false)
        assertTrue(decide(settings = cornerOff.copy(desktopSwipePanel = true)).monitorActive)
        assertTrue(decide(settings = cornerOff.copy(longPressMuteEnabled = true)).monitorActive)
        // 没有任何消费者时不注册，系统版本不改变这一点。
        assertFalse(decide(settings = cornerOff, colorOs17OrNewer = true).monitorActive)
    }

    @Test
    fun desktopBackSupportRegistersTheInputMonitorOnlyOnColorOs17AndNewer() {
        // 桌面返回手势只在 ColorOS 17 及以上识别：旧版上不能只因为它注册输入监视器。
        val settings = enabled.copy(
            radialInteractionEnabled = false,
            predictiveBackMode = PredictiveBackMode.ZoomUpMoreDown,
            predictiveBackDesktop = true,
        )
        assertTrue(decide(settings = settings, colorOs17OrNewer = true).monitorActive)
        assertFalse(decide(settings = settings, colorOs17OrNewer = false).monitorActive)
    }

    @Test
    fun cornerOffTearsDownTheMenuUnlessItHostsThePanel() {
        val cornerOff = enabled.copy(radialInteractionEnabled = false)
        assertTrue(decide(settings = cornerOff).teardownMenu)
        assertFalse(decide(settings = cornerOff, hostingPanel = true).teardownMenu)
    }

    @Test
    fun predictiveBackAloneDoesNotRegisterTheInputMonitor() {
        val settings = enabled.copy(
            radialInteractionEnabled = false,
            predictiveBackMode = PredictiveBackMode.ZoomUpMoreDown,
        )
        assertFalse(decide(settings = settings).monitorActive)
    }
}
