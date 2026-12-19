package io.github.hoerire.free.logic

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import io.github.hoerire.free.logic.sidebar.MorePanelNativeAvailability

class MorePanelNativeAvailabilityTest {

    @Test
    fun `从未成功过原生时未确认`() {
        val availability = MorePanelNativeAvailability(load = { null }, save = {})
        assertFalse(availability.isConfirmed("stamp-a"))
    }

    @Test
    fun `原生成功后跨持久化实例仍保持确认`() {
        val storage = HashMap<String, String>()
        val first = MorePanelNativeAvailability(load = { storage["stamp"] }, save = { storage["stamp"] = it })
        first.confirm("stamp-a")
        assertEquals("stamp-a", storage["stamp"])

        // 模拟 system_server 重启/侧栏 :ui 进程重建后重新构造：仍读到已确认。
        val second = MorePanelNativeAvailability(load = { storage["stamp"] }, save = { storage["stamp"] = it })
        assertTrue(second.isConfirmed("stamp-a"))
    }

    @Test
    fun `侧栏更新或系统升级导致指纹变化后自动作废旧确认`() {
        val storage = HashMap<String, String>()
        val availability = MorePanelNativeAvailability(
            load = { storage["stamp"] },
            save = { storage["stamp"] = it },
        )
        availability.confirm("sidebar-17.11.2")

        // 系统侧栏更新/OTA 后指纹变了：不再算已确认，并清掉旧值，允许重新探测。
        assertFalse(availability.isConfirmed("sidebar-17.13.0"))
        assertEquals("", storage["stamp"])
        // 清掉后即使旧指纹回来也要重新成功一次，不能凭陈旧值直接确认。
        assertFalse(availability.isConfirmed("sidebar-17.11.2"))
    }

    @Test
    fun `空指纹不会被记录为已确认`() {
        val storage = HashMap<String, String>()
        val availability = MorePanelNativeAvailability(
            load = { storage["stamp"] },
            save = { storage["stamp"] = it },
        )
        availability.confirm("")
        assertFalse(availability.isConfirmed(""))
    }
}
