package io.github.hoerire.free.platform.coloros

import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assume.assumeNotNull
import org.junit.Test
import org.luckypray.dexkit.DexKitBridge
import java.io.File
import java.io.InterruptedIOException
import io.github.hoerire.free.platform.coloros.sidebar.SidebarDexQuery

/**
 * 用真机夹具核对 [SidebarDexQuery] 产出的描述符表。
 *
 * 夹具由环境变量给出：索引文件每行是「APK 路径 + 制表符 + 人工核对过的 key=descriptor 文件」。
 * 环境变量缺失（普通 CI）时整例跳过，不影响其余单测。
 */
class SidebarDexQueryTest {
    private data class Fixture(val apk: String, val checkedSymbols: File)

    /** 读出夹具索引并加载 DexKit 本地库。 */
    private fun fixtures(): List<Fixture> {
        val index = System.getenv("FREE_TEST_SIDEBAR_FIXTURES")
        val nativeLibrary = System.getenv("FREE_TEST_DEXKIT_LIBRARY")
        assumeNotNull(index, nativeLibrary)
        System.load(nativeLibrary!!)
        return File(index!!)
            .readLines()
            .filter { row -> row.isNotBlank() }
            .map { row ->
                val columns = row.split('\t')
                Fixture(apk = columns[0], checkedSymbols = File(columns[1]))
            }
    }

    /** 人工核对过的 key=descriptor 行，解析成映射。 */
    private fun checkedTable(file: File): Map<String, String> =
        file.readLines()
            .filter { row -> row.isNotBlank() }
            .associate { row ->
                val separator = row.indexOf('=')
                row.take(separator) to row.substring(separator + 1)
            }

    private fun query(apkPath: String): Map<String, String> =
        DexKitBridge.create(apkPath).use { bridge ->
            bridge.setThreadNum(1)
            SidebarDexQuery.find(bridge)
        }

    @Test
    fun `夹具里的侧边栏 APK 解析结果与人工核对表一致`() {
        for (fixture in fixtures()) {
            assertEquals(
                "Sidebar APK: " + fixture.apk,
                checkedTable(fixture.checkedSymbols),
                query(fixture.apk),
            )
        }
    }

    @Test
    fun `查询过程中被中断时抛出取消异常而不是返回半份能力表`() {
        val apk = fixtures().first().apk
        DexKitBridge.create(apk).use { bridge ->
            bridge.setThreadNum(1)
            try {
                Thread.currentThread().interrupt()
                val cancelled = assertThrows(InterruptedIOException::class.java) {
                    SidebarDexQuery.find(bridge)
                }
                assertEquals("SIDEBAR_DEX_CANCELLED", cancelled.message)
            } finally {
                // 清掉中断位，避免影响后续用例。
                Thread.interrupted()
            }
        }
    }
}
