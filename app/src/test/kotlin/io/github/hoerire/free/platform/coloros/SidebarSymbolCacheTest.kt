package io.github.hoerire.free.platform.coloros

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import io.github.hoerire.free.platform.coloros.sidebar.SidebarSymbolCache

class SidebarSymbolCacheTest {
    @get:Rule
    val temporary = TemporaryFolder()

    // 夹具里的描述符就是 DexKit 的输入契约，必须保持真实格式。
    private val baseSymbols = mapOf(
        "blurClose" to "Lexample/Blur;->close()V",
        "blurUpdate" to "Lexample/Blur;->update(F)V",
        "blurAttach" to "Lexample/Blur;->attach(Landroid/view/View;ZZ)Z",
        "blurKind" to "platform",
        "unit" to "Lexample/Unit;->instance:Lexample/Unit;",
        "shadowUpdate" to "Lexample/Shadow;->update(Landroid/view/View;F)V",
        "shadowSetup" to "Lexample/Shadow;->setup(Landroid/view/View;)V",
        "shadowKind" to "available",
        "hover" to "Lexample/Predicates;->hover(Z)Z",
        "portrait" to "Lexample/Predicates;->portrait()Z",
        "landscape" to "Lexample/Predicates;->landscape()Z",
        "panelGap" to "Lexample/Size;->gap()I",
        "resource" to "Lexample/Resource;->instance:Lexample/Predicates;",
    )

    @Test
    fun `缓存往返读写并拒绝别的宿主规则`() {
        val file = temporary.newFile()
        SidebarSymbolCache.write(file, "host-rule", baseSymbols)
        assertEquals(baseSymbols, SidebarSymbolCache.read(file, "host-rule"))
        assertNull(SidebarSymbolCache.read(file, "other-host-rule"))
    }

    @Test
    fun `缺键未知键与畸形描述符在解析前就被拒`() {
        val broken = listOf(
            baseSymbols - "hover",
            baseSymbols - "panelGap",
            baseSymbols + ("unknown" to "value"),
            baseSymbols + ("blurKind" to "unknown"),
            baseSymbols + ("hover" to "Lexample/Predicates;->hover(Z)"),
            baseSymbols + ("hover" to "Lexample/Predicates;->hover(V)Z"),
            baseSymbols + ("unit" to "Lexample/Unit;->instance:V"),
        )
        broken.forEach(::assertRejected)
    }

    @Test
    fun `blur 不可用时不允许残留可调用的 blur 成员`() {
        val blurOff = baseSymbols - setOf("blurAttach", "blurUpdate", "blurClose") +
            ("blurKind" to "unavailable")
        assertAccepted(blurOff)
    }

    @Test
    fun `shadow 不可用时只接受完整的空成员形态`() {
        val shadowOff = baseSymbols - setOf("shadowSetup", "shadowUpdate") +
            ("shadowKind" to "unavailable")
        assertAccepted(shadowOff)
        val withoutBlur = shadowOff - setOf("blurAttach", "blurUpdate", "blurClose") +
            ("blurKind" to "unavailable")
        assertAccepted(withoutBlur)
    }

    @Test
    fun `shadow 键不全或 kind 未知时整份缓存作废`() {
        val shadowOff = baseSymbols - setOf("shadowSetup", "shadowUpdate") +
            ("shadowKind" to "unavailable")
        val broken = listOf(
            baseSymbols - "shadowSetup",
            baseSymbols - "shadowUpdate",
            baseSymbols - setOf("shadowSetup", "shadowUpdate"),
            shadowOff + ("shadowSetup" to baseSymbols.getValue("shadowSetup")),
            shadowOff + ("shadowUpdate" to baseSymbols.getValue("shadowUpdate")),
            baseSymbols + ("shadowKind" to "unavailable"),
            baseSymbols + ("shadowKind" to "unknown"),
            baseSymbols - "shadowKind",
            shadowOff - "shadowKind",
        )
        broken.forEach(::assertRejected)
    }

    @Test
    fun `platform-default 形态必须带齐整套平台成员`() {
        val defaults = baseSymbols + mapOf(
            "blurKind" to "platform-default",
            "blurAttach" to "Lexample/Blur;->attachDefault(Lexample/Blur;Landroid/view/View;ZZIILjava/lang/Object;)Z",
        )
        assertAccepted(defaults)
        listOf(
            defaults - "blurAttach",
            defaults - "blurUpdate",
            defaults - "blurClose",
            defaults + ("blurSupports" to "Lexample/Blur;->supports()Z"),
            defaults + ("blurKind" to "platform-mode"),
        ).forEach(::assertRejected)
    }

    @Test
    fun `旧版 legacy 形态已移除`() {
        val legacy = baseSymbols - "blurClose" + mapOf(
            "blurKind" to "legacy",
            "blurSupports" to "Lexample/Blur;->supports()Z",
        )
        assertRejected(legacy)
        assertRejected(baseSymbols + ("blurKind" to "legacy"))
    }

    private fun assertAccepted(symbols: Map<String, String>) {
        val file = temporary.newFile()
        SidebarSymbolCache.write(file, IDENTITY, symbols)
        assertEquals(symbols, SidebarSymbolCache.read(file, IDENTITY))
    }

    private fun assertRejected(symbols: Map<String, String>) {
        val file = temporary.newFile()
        SidebarSymbolCache.write(file, IDENTITY, symbols)
        assertNull(SidebarSymbolCache.read(file, IDENTITY))
    }

    private companion object {
        const val IDENTITY = "identity"
    }
}
