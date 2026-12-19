package io.github.hoerire.free.apps

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeNotNull
import org.junit.Test
import io.github.hoerire.free.apps.automap.SidebarAutoMap

/**
 * 用真机侧边栏 APK 夹具核对 [SidebarAutoMap]/[PanelAutoMap] 的入口与面板结构解析。
 *
 * 夹具由环境变量 FREE_TEST_SIDEBAR_APKS 给出（分号或换行分隔的 APK 绝对路径）；
 * 未提供时整例跳过，不把大 APK 或带本机路径的清单提交进仓库。
 */
class SidebarAutoMapFixtureTest {
    private fun fixtures(): List<String> {
        val raw = System.getenv("FREE_TEST_SIDEBAR_APKS")
        assumeNotNull(raw)
        return raw!!
            .split(';', '\n')
            .map { it.trim() }
            .filter { it.isNotEmpty() }
    }

    private fun resetCaches() {
        for (name in listOf("SidebarAutoMap", "PanelAutoMap")) {
            val cls = Class.forName("io.github.hoerire.free.apps.automap." + name)
            for (fieldName in listOf("cached", "failed", "pendingReason")) {
                val field = runCatching { cls.getDeclaredField(fieldName) }.getOrNull() ?: continue
                field.isAccessible = true
                when (field.type) {
                    java.lang.Boolean.TYPE -> field.setBoolean(null, false)
                    else -> field.set(null, null)
                }
            }
        }
    }

    @Test
    fun `夹具 APK 的入口字段、代理与面板结构完整解析`() {
        val fixtures = fixtures()
        for (apk in fixtures) {
            resetCaches()
            val side = SidebarAutoMap.resolvePaths(listOf(apk))
            assertNotNull("SidebarAutoMap: " + apk, side)
            side!!
            for (semantic in listOf("alias", "label", "iconRes", "type", "pkg", "category", "isHidden")) {
                assertNotNull(apk + " entryField " + semantic, side.entryField(semantic))
            }
            val legacy = side.entryField("isCloned") != null
            if (legacy) {
                assertNotNull(apk + " legacy iconLink", side.entryField("iconLink"))
                assertNotNull(apk + " legacy extraData", side.entryField("extraData"))
                assertTrue(apk + " legacy schema should not expose mutiUserId", side.entryField("mutiUserId") == null)
            } else {
                assertNotNull(apk + " modern mutiUserId", side.entryField("mutiUserId"))
            }
            assertNotNull(apk + " helperClass", side.helperClass)
            assertNotNull(apk + " entryBeanClass", side.entryBeanClass)
            assertNotNull(apk + " launcherProxyClass", side.launcherProxyClass)
            assertNotNull(apk + " toolProxyClass", side.toolProxyClass)
            assertNotNull(apk + " shortcutProxyClass", side.shortcutProxyClass)
            assertNotNull(apk + " launcherLoad", side.launcherLoad)
            assertNotNull(apk + " toolHelperClass", side.toolHelperClass)
            assertNotNull(apk + " shortcutHelperClass", side.shortcutHelperClass)

            val panel = side.panel
            assertNotNull(apk + " panel", panel)
            panel!!
            assertEquals(apk + " entryBean class", side.entryBeanClass, panel.classes.entryBean)
            assertEquals(apk + " launcherProxy class", side.launcherProxyClass, panel.classes.launcherProxy)
            assertEquals(apk + " toolProxy class", side.toolProxyClass, panel.classes.toolProxy)
            assertEquals(apk + " entry fields", side.entryFields, panel.labels.entryFields)
            assertNotNull(apk + " labels.entryBeanField", panel.labels.entryBeanField)
            assertNotNull(apk + " labels.titleLabelData", panel.classes.titleLabelData)
            assertNotNull(apk + " labels.titleCtor", panel.labels.titleCtor)
            assertNotNull(apk + " labels.titleTextField", panel.labels.textField)
            assertNotNull(apk + " labels.titleKeyField", panel.labels.keyField)
            assertNotNull(apk + " labels.clickTypeField", panel.labels.clickTypeField)
            assertNotNull(apk + " panel.searchHelper", panel.panel.searchHelper)
            assertNotNull(apk + " panel.allAppAdapter", panel.panel.allAppAdapter)
            assertNotNull(apk + " adapter.dataField", panel.adapter.dataField)
            assertNotNull(apk + " adapter.itemClickField", panel.adapter.itemClickField)
            assertNotNull(apk + " launcherProxy.findInCache", panel.launcherProxy.findInCache)
            assertNotNull(apk + " launcherProxy.createAndAdd", panel.launcherProxy.createAndAdd)
            assertNotNull(apk + " labels.entryFiveArgCtor", panel.labels.entryFiveArgCtor)
            val ctorParams = panel.labels.entryFiveArgCtorParams
            assertTrue(apk + " ctor params " + ctorParams, ctorParams.size == 5)
            assertTrue(
                apk + " ctor params should name entry roles " + ctorParams,
                ctorParams.containsAll(listOf("alias", "pkg", "activity", "type")),
            )
            if (legacy) {
                assertNotNull(apk + " legacy isCloned field", panel.labels.entryFields["isCloned"])
                assertTrue(
                    apk + " legacy entryFields should not expose mutiUserId",
                    panel.labels.entryFields["mutiUserId"] == null,
                )
                assertTrue(
                    apk + " legacy launcher params " + panel.launcherProxy.findParams,
                    panel.launcherProxy.findParams.contains("isCloned"),
                )
                assertTrue(
                    apk + " legacy ctor params " + ctorParams,
                    ctorParams.contains("isCloned"),
                )
            } else {
                assertTrue(
                    apk + " launcher params " + panel.launcherProxy.findParams,
                    panel.launcherProxy.findParams.contains("userId"),
                )
                assertTrue(
                    apk + " ctor params " + ctorParams,
                    ctorParams.contains("mutiUserId"),
                )
            }
        }
    }
}
