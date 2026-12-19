package io.github.hoerire.free.logic

import org.junit.Assert.assertEquals
import org.junit.Test
import io.github.hoerire.free.logic.sidebar.SidebarClientNativeStamp

class SidebarClientNativeStampTest {
    @Test
    fun `指纹按系统版本、构建标识、侧边栏版本与更新时间组成`() {
        assertEquals(
            "34|TP1A.220905.001|10234|1700000000000",
            SidebarClientNativeStamp.compose(sdkInt = 34, display = "TP1A.220905.001", versionCode = 10_234L, lastUpdateTime = 1_700_000_000_000L),
        )
    }

    @Test
    fun `包信息取不到时版本与更新时间写 -1`() {
        assertEquals(
            "34|TP1A.220905.001|-1|-1",
            SidebarClientNativeStamp.compose(sdkInt = 34, display = "TP1A.220905.001", versionCode = null, lastUpdateTime = null),
        )
    }

    @Test
    fun `侧边栏版本或系统升级都会改变指纹`() {
        val before = SidebarClientNativeStamp.compose(sdkInt = 34, display = "build-a", versionCode = 1L, lastUpdateTime = 10L)

        org.junit.Assert.assertNotEquals(before, SidebarClientNativeStamp.compose(34, "build-a", 2L, 10L))
        org.junit.Assert.assertNotEquals(before, SidebarClientNativeStamp.compose(35, "build-a", 1L, 10L))
        org.junit.Assert.assertNotEquals(before, SidebarClientNativeStamp.compose(34, "build-b", 1L, 10L))
    }
}
