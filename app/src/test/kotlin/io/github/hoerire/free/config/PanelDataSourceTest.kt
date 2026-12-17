package io.github.hoerire.free.config

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PanelDataSourceTest {

    @Test
    fun `默认数据来源是模块数据`() {
        assertEquals(PanelDataSource.ModuleData, ModulePreferences.DEFAULT_PANEL_DATA_SOURCE)
        assertEquals(PanelDataSource.ModuleData, PanelDataSource.fromStoredValue(1))
        assertEquals(PanelDataSource.ModuleData, PanelDataSource.entries.last())
    }

    @Test
    fun `存储值稳定且未知值回落模块数据`() {
        assertEquals(0, PanelDataSource.SystemNative.storedValue)
        assertEquals(1, PanelDataSource.ModuleData.storedValue)
        assertEquals(PanelDataSource.SystemNative, PanelDataSource.fromStoredValue(0))
        assertEquals(PanelDataSource.ModuleData, PanelDataSource.fromStoredValue(1))
        assertEquals(PanelDataSource.ModuleData, PanelDataSource.fromStoredValue(-1))
        assertEquals(PanelDataSource.ModuleData, PanelDataSource.fromStoredValue(42))
    }

    @Test
    fun `数据来源选择互斥`() {
        assertTrue(PanelDataSource.ModuleData.usesModuleData)
        assertFalse(PanelDataSource.ModuleData.usesSystemNativeData)
        assertTrue(PanelDataSource.SystemNative.usesSystemNativeData)
        assertFalse(PanelDataSource.SystemNative.usesModuleData)
    }
}
