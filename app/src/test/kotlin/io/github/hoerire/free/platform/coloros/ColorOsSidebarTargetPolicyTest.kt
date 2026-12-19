package io.github.hoerire.free.platform.coloros

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import io.github.hoerire.free.platform.coloros.sidebar.ColorOsSidebarTargetPolicy

class ColorOsSidebarTargetPolicyTest {
    private fun app(
        enabled: Boolean = true,
        systemApp: Boolean = true,
        suspended: Boolean = false,
        flags: Int = 1,
    ) = ColorOsSidebarTargetPolicy.AppFacts(
        enabled = enabled,
        systemApp = systemApp,
        suspended = suspended,
        flags = flags,
    )

    private fun service(
        enabled: Boolean = true,
        exported: Boolean = true,
        permission: String? = ColorOsSidebarTargetPolicy.REQUIRED_PERMISSION,
        processName: String? = ColorOsSidebarTargetPolicy.PROCESS_NAME,
    ) = ColorOsSidebarTargetPolicy.ServiceFacts(
        enabled = enabled,
        exported = exported,
        permission = permission,
        processName = processName,
    )

    @Test
    fun `ColorOS 15 非导出但受权限保护的系统服务允许绑定并记录放行诊断码`() {
        val decision = ColorOsSidebarTargetPolicy.evaluate(
            app(),
            service(exported = false),
        )
        assertTrue(decision.allowed)
        assertNull(decision.warnCode)
        assertEquals("SIDEBAR_SERVICE_UNEXPORTED_ALLOWED", decision.infoCode)
    }

    @Test
    fun `ColorOS 17 导出服务正常放行且不额外记录诊断码`() {
        val decision = ColorOsSidebarTargetPolicy.evaluate(
            app(),
            service(exported = true),
        )
        assertTrue(decision.allowed)
        assertNull(decision.warnCode)
        assertNull(decision.infoCode)
    }

    @Test
    fun `应用禁用与服务禁用给出不同诊断码`() {
        val appDisabled = ColorOsSidebarTargetPolicy.evaluate(
            app(enabled = false),
            service(),
        )
        val serviceDisabled = ColorOsSidebarTargetPolicy.evaluate(
            app(),
            service(enabled = false),
        )
        assertFalse(appDisabled.allowed)
        assertEquals("SIDEBAR_APP_DISABLED", appDisabled.warnCode)
        assertFalse(serviceDisabled.allowed)
        assertEquals("SIDEBAR_SERVICE_DISABLED", serviceDisabled.warnCode)
        assertTrue(appDisabled.warnCode != serviceDisabled.warnCode)
    }

    @Test
    fun `非导出且服务被禁用时优先报告服务禁用而不是 exported 限制`() {
        val decision = ColorOsSidebarTargetPolicy.evaluate(
            app(),
            service(enabled = false, exported = false),
        )
        assertFalse(decision.allowed)
        assertEquals("SIDEBAR_SERVICE_DISABLED", decision.warnCode)
    }

    @Test
    fun `非系统应用被拒绝`() {
        val decision = ColorOsSidebarTargetPolicy.evaluate(
            app(systemApp = false, flags = 0),
            service(),
        )
        assertFalse(decision.allowed)
        assertEquals("SIDEBAR_NOT_SYSTEM_APP_0", decision.warnCode)
    }

    @Test
    fun `挂起应用被拒绝`() {
        val decision = ColorOsSidebarTargetPolicy.evaluate(
            app(suspended = true),
            service(),
        )
        assertFalse(decision.allowed)
        assertEquals("SIDEBAR_SUSPENDED", decision.warnCode)
    }

    @Test
    fun `非导出服务缺少所需权限时仍拒绝`() {
        val decision = ColorOsSidebarTargetPolicy.evaluate(
            app(),
            service(exported = false, permission = "android.permission.INTERNET"),
        )
        assertFalse(decision.allowed)
        assertEquals(
            "SIDEBAR_SERVICE_MISMATCH_android.permission.INTERNET_" +
                ColorOsSidebarTargetPolicy.PROCESS_NAME,
            decision.warnCode,
        )
        assertNull(decision.infoCode)
    }

    @Test
    fun `非导出服务不在预期进程时仍拒绝`() {
        val decision = ColorOsSidebarTargetPolicy.evaluate(
            app(),
            service(exported = false, processName = "com.coloros.smartsidebar:edgepanel"),
        )
        assertFalse(decision.allowed)
        assertEquals(
            "SIDEBAR_SERVICE_MISMATCH_" +
                ColorOsSidebarTargetPolicy.REQUIRED_PERMISSION +
                "_com.coloros.smartsidebar:edgepanel",
            decision.warnCode,
        )
        assertNull(decision.infoCode)
    }

    @Test
    fun `服务信息缺失时沿用应用级校验`() {
        val decision = ColorOsSidebarTargetPolicy.evaluate(app(), service = null)
        assertTrue(decision.allowed)
        assertNull(decision.warnCode)
        assertNull(decision.infoCode)
    }
}
