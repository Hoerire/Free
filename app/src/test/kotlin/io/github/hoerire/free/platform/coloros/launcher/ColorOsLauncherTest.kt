package io.github.hoerire.free.platform.coloros.launcher

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Rule
import org.junit.rules.TemporaryFolder
import org.junit.Test
import io.github.hoerire.free.platform.coloros.launcher.LauncherDexQuery
import io.github.hoerire.free.platform.coloros.launcher.LauncherSymbolCache

// ==== 来源：platform/coloros/LauncherSymbolCacheTest.kt ====
class LauncherSymbolCacheTest {
    @get:Rule
    val temporary = TemporaryFolder()

    // 夹具按真实形态取值：类名是带包点的全名，成员名是普通标识符；五个值互不相等，
    // 这样任何一处错位都不可能靠数值巧合蒙混过关。
    private val symbols = LauncherDexQuery.Symbols(
        className = "com.android.quickstep.OplusBaseTouchInteractionService",
        inputMethod = "onInputEvent",
        monitorField = "mInputMonitor",
        wrapperClass = "android.view.InputMonitor",
        pilferMethod = "pilferPointers",
    )

    @Test
    fun `缓存往返后五个符号逐一对上`() {
        val file = temporary.newFile()
        LauncherSymbolCache.write(file, IDENTITY, symbols)
        val restored = requireNotNull(LauncherSymbolCache.read(file, IDENTITY))
        assertEquals(symbols.className, restored.className)
        assertEquals(symbols.inputMethod, restored.inputMethod)
        assertEquals(symbols.monitorField, restored.monitorField)
        assertEquals(symbols.wrapperClass, restored.wrapperClass)
        assertEquals(symbols.pilferMethod, restored.pilferMethod)
    }

    @Test
    fun `身份不符时整份缓存作废`() {
        val file = temporary.newFile()
        LauncherSymbolCache.write(file, IDENTITY, symbols)
        assertNull(LauncherSymbolCache.read(file, "other-launcher-identity"))
    }

    @Test
    fun `行数不是六行时整份缓存作废`() {
        val file = temporary.newFile()
        val rows = persistedRows()
        listOf(
            rows.dropLast(1),
            rows + "mExtraMonitor",
            emptyList<String>(),
        ).forEach { broken ->
            file.writeText(broken.joinToString("\n"))
            assertNull(LauncherSymbolCache.read(file, IDENTITY))
        }
    }

    @Test
    fun `任一符号名不合规时整份缓存作废`() {
        val file = temporary.newFile()
        listOf(
            "1mInputMonitor", // 首字符不能是数字
            "mInput-Monitor", // 不允许连字符
            "mInputMonitor()", // 不是纯符号名
            "", // 空行
        ).forEach { invalid ->
            val rows = persistedRows().toMutableList()
            rows[3] = invalid
            file.writeText(rows.joinToString("\n"))
            assertNull(LauncherSymbolCache.read(file, IDENTITY))
        }
    }

    @Test
    fun `字段次序被调换的文件不会被当成正确符号`() {
        val file = temporary.newFile()
        // 旧读法先取 subList(1, 6)，再按 [4][0][1][2][3] 装填构造参数；要让它凑出正确 Symbols，
        // 文件五列必须写成 inputMethod, monitorField, wrapperClass, pilferMethod, className。
        // 新读法按写入顺序直读，于是这份文件整体错位。五个符号名本身仍然合法，
        // 所以读回的是非 null 的错值，绝不会等于写入的 Symbols。
        val swapped = listOf(
            IDENTITY,
            symbols.inputMethod,
            symbols.monitorField,
            symbols.wrapperClass,
            symbols.pilferMethod,
            symbols.className,
        )
        file.writeText(swapped.joinToString("\n"))
        val restored = requireNotNull(LauncherSymbolCache.read(file, IDENTITY))
        assertNotEquals(symbols, restored)
        assertEquals(symbols.inputMethod, restored.className)
        assertEquals(symbols.monitorField, restored.inputMethod)
        assertEquals(symbols.wrapperClass, restored.monitorField)
        assertEquals(symbols.pilferMethod, restored.wrapperClass)
        assertEquals(symbols.className, restored.pilferMethod)
    }

    /** 对照行序与 [LauncherSymbolCache.write] 的落盘顺序一致：首行身份，其后五个符号。 */
    private fun persistedRows(): List<String> = listOf(
        IDENTITY,
        symbols.className,
        symbols.inputMethod,
        symbols.monitorField,
        symbols.wrapperClass,
        symbols.pilferMethod,
    )

    private companion object {
        const val IDENTITY = "launcher-cache-identity"
    }
}
