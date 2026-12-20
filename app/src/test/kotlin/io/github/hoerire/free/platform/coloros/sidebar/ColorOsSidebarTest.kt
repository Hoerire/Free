package io.github.hoerire.free.platform.coloros.sidebar

import java.io.File
import java.io.InterruptedIOException
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeNotNull
import org.junit.Rule
import org.junit.rules.TemporaryFolder
import org.junit.Test
import org.luckypray.dexkit.DexKitBridge
import io.github.hoerire.free.config.ModuleSettingsSnapshot
import io.github.hoerire.free.config.PinnedTarget
import io.github.hoerire.free.config.RadialGroupSide
import io.github.hoerire.free.platform.coloros.sidebar.AppCatalogSnapshot
import io.github.hoerire.free.platform.coloros.sidebar.ColorOsPanelDimensions
import io.github.hoerire.free.platform.coloros.sidebar.ColorOsSidebarTargetPolicy
import io.github.hoerire.free.platform.coloros.sidebar.ColorOsSystemUiApplicationTarget
import io.github.hoerire.free.platform.coloros.sidebar.SidebarDexQuery
import io.github.hoerire.free.platform.coloros.sidebar.SidebarProtocol
import io.github.hoerire.free.platform.coloros.sidebar.SidebarSymbolCache
import io.github.hoerire.free.platform.coloros.sidebar.ToolLaunchPolicy
import io.github.hoerire.free.window.radial.AllAppsPanelGeometry

// ==== 来源：platform/coloros/AppCatalogSnapshotTest.kt ====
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

// ==== 来源：platform/coloros/ColorOsPanelDimensionsTest.kt ====
/** 侧边栏全部面板尺寸的资源解析与宿主回退策略（ColorOS 17 原样读取 / 15 按屏幕比例回退）。 */
class ColorOsPanelDimensionsTest {
    private fun px(dp: Int, density: Float): Int = (dp * density + 0.5f).toInt()

    @Test
    fun `ColorOS 17 五个 dimen 齐全时原样读取且不产生回退诊断`() {
        val density = 2.75f
        val host = mapOf(
            ColorOsPanelDimensions.MAX_WIDTH to px(360, density),
            ColorOsPanelDimensions.MAX_HEIGHT to px(640, density),
            ColorOsPanelDimensions.PORTRAIT_HEIGHT to px(578, density),
            ColorOsPanelDimensions.MARGIN_MIN to px(16, density),
            ColorOsPanelDimensions.MARGIN_MAX to px(40, density),
        )

        val resolved = ColorOsPanelDimensions.resolve(host::get, density)

        assertEquals(host.getValue(ColorOsPanelDimensions.MAX_WIDTH), resolved.maxWidth)
        assertEquals(host.getValue(ColorOsPanelDimensions.MAX_HEIGHT), resolved.maxHeight)
        assertEquals(host.getValue(ColorOsPanelDimensions.PORTRAIT_HEIGHT), resolved.portraitHeight)
        assertEquals(host.getValue(ColorOsPanelDimensions.MARGIN_MIN), resolved.minMargin)
        assertEquals(host.getValue(ColorOsPanelDimensions.MARGIN_MAX), resolved.maxMargin)
        assertNull("17 直接给出竖屏高度，不启用 15 的屏幕比例公式", resolved.portraitHeightRatio)
        assertTrue(resolved.fallbacks.isEmpty())

        val geometry = resolved.toGeometry(px(12, density))
        val bounds = AllAppsPanelGeometry.calculate(
            1264, 2778, geometry, AllAppsPanelGeometry.Mode.Portrait, leftSide = true,
        )
        assertEquals("17 竖屏高度仍是 578dp", px(578, density), bounds.height)
        assertEquals((2778 - px(578, density)) / 2, bounds.top)
    }

    @Test
    fun `ColorOS 15 缺少 small_portrait 时竖屏高度取屏幕高度的六成并以 max_height 封顶`() {
        // 15.5.7 资源实测：max_width=365dp max_height=645dp margin_min=16dp margin_max=40dp，
        // 没有 all_app_panel_height_small_portrait。原厂 AllAppPanelView.initPanelSize 的普通竖屏
        // 分支：height = min(max_height, displayHeight * 0.6)，top = (displayHeight - height) / 2。
        val density = 3.5f
        val host = mapOf(
            ColorOsPanelDimensions.MAX_WIDTH to px(365, density),
            ColorOsPanelDimensions.MAX_HEIGHT to px(645, density),
            ColorOsPanelDimensions.MARGIN_MIN to px(16, density),
            ColorOsPanelDimensions.MARGIN_MAX to px(40, density),
        )

        val resolved = ColorOsPanelDimensions.resolve(host::get, density)

        assertEquals(px(365, density), resolved.maxWidth)
        assertEquals(px(645, density), resolved.maxHeight)
        assertEquals(px(16, density), resolved.minMargin)
        assertEquals(px(40, density), resolved.maxMargin)
        assertEquals(0.6f, resolved.portraitHeightRatio)
        assertEquals(listOf(ColorOsPanelDimensions.PORTRAIT_RATIO_FALLBACK), resolved.fallbacks)

        val geometry = resolved.toGeometry(px(12, density))
        // 1264x2778（313dp 宽小屏，真机 RMX5010 的典型值）：60% 屏幕高度小于 max_height。
        val small = AllAppsPanelGeometry.calculate(
            1264, 2778, geometry, AllAppsPanelGeometry.Mode.Portrait, leftSide = true,
        )
        val expectedHeight = minOf(px(645, density), (2778 * 0.6f).toInt())
        assertEquals(expectedHeight, small.height)
        assertEquals((2778 - expectedHeight) / 2, small.top)
        assertEquals("宽度仍是 min(max_width, 屏宽 - 2*margin_min)", 1264 - 2 * px(16, density), small.width)
        assertEquals("左侧触发贴左边 gap", px(12, density), small.left)

        // 更高的屏幕：60% 超过 max_height 时仍被 max_height 封顶并居中。
        val tall = AllAppsPanelGeometry.calculate(
            1264, 4000, geometry, AllAppsPanelGeometry.Mode.Portrait, leftSide = false,
        )
        assertEquals(px(645, density), tall.height)
        assertEquals((4000 - px(645, density)) / 2, tall.top)
        assertEquals("右侧触发镜像贴右边 gap", 1264 - px(12, density) - tall.width, tall.left)
    }

    @Test
    fun `15 竖屏遇到大底边安全区时高度收口到屏幕内不越界`() {
        val density = 3.5f
        val host = mapOf(
            ColorOsPanelDimensions.MAX_WIDTH to px(365, density),
            ColorOsPanelDimensions.MAX_HEIGHT to px(645, density),
            ColorOsPanelDimensions.MARGIN_MIN to px(16, density),
            ColorOsPanelDimensions.MARGIN_MAX to px(40, density),
        )
        val geometry = ColorOsPanelDimensions.resolve(host::get, density).toGeometry(px(12, density))

        val bounds = AllAppsPanelGeometry.calculate(
            1264, 2778, geometry, AllAppsPanelGeometry.Mode.Portrait, leftSide = true,
            insetLeft = 0, insetTop = 100, insetRight = 0, insetBottom = 1600,
        )

        assertTrue(bounds.top >= 100)
        assertTrue(bounds.top + bounds.height <= 2778 - 1600)
        assertTrue(bounds.height > 0)
    }

    @Test
    fun `主资源与同义资源都缺失时按 density 使用默认尺寸`() {
        val density = 3f
        val resolved = ColorOsPanelDimensions.resolve({ null }, density)

        assertEquals(px(360, density), resolved.maxWidth)
        assertEquals(px(640, density), resolved.maxHeight)
        assertEquals(px(578, density), resolved.portraitHeight)
        assertEquals(px(16, density), resolved.minMargin)
        assertEquals(px(40, density), resolved.maxMargin)
        assertNull("完全读不到宿主尺寸时不猜 15，沿用 17 参考默认高度", resolved.portraitHeightRatio)
        assertEquals(5, resolved.fallbacks.size)
        assertTrue(resolved.fallbacks.all { it.contains("_DEFAULT_") })
    }

    @Test
    fun `零值负值与非法 density 都不会产生非正尺寸`() {
        val resolved = ColorOsPanelDimensions.resolve({ -8 }, 0f)

        assertEquals(360, resolved.maxWidth)
        assertEquals(640, resolved.maxHeight)
        assertEquals(578, resolved.portraitHeight)
        assertEquals(16, resolved.minMargin)
        assertEquals(40, resolved.maxMargin)
        assertNull(resolved.portraitHeightRatio)
        assertTrue(resolved.fallbacks.all { it.contains("_DEFAULT_") })
    }

    @Test
    fun `几何结果保留 gap 且所有尺寸为正`() {
        val resolved = ColorOsPanelDimensions.resolve({ null }, 2f)
        val geometry = resolved.toGeometry(20)

        assertEquals(20, geometry.gap)
        assertTrue(geometry.maxWidth > 0 && geometry.maxHeight > 0 && geometry.portraitHeight > 0)
        assertTrue(geometry.minMargin > 0 && geometry.maxMargin > 0)
    }

    @Test
    fun `gap 优先宿主方法值 失败后依次回退宿主资源与默认值`() {
        assertEquals(33, ColorOsPanelDimensions.resolveGap(33, { 44 }, 2.75f).pixels)
        assertNull(ColorOsPanelDimensions.resolveGap(33, { 44 }, 2.75f).fallback)
        assertEquals(0, ColorOsPanelDimensions.resolveGap(0, { 44 }, 2.75f).pixels)

        val alias = ColorOsPanelDimensions.resolveGap(
            null,
            { name -> if (name == "panel_gap_small_screen") 44 else null },
            2.75f,
        )
        assertEquals(44, alias.pixels)
        assertEquals("PANEL_DIMEN_FALLBACK_panel_gap_ALIAS_panel_gap_small_screen_44", alias.fallback)

        val default = ColorOsPanelDimensions.resolveGap(null, { null }, 2f)
        assertEquals(px(12, 2f), default.pixels)
        assertEquals("PANEL_DIMEN_FALLBACK_panel_gap_DEFAULT_" + px(12, 2f), default.fallback)
    }
}

// ==== 来源：platform/coloros/ColorOsSidebarTargetPolicyTest.kt ====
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

// ==== 来源：platform/coloros/ColorOsSystemUiApplicationTargetTest.kt ====
class ColorOsSystemUiApplicationTargetTest {
    @Test
    fun `两个类名都存在时优先 Android 17 的实现`() {
        val known = mapOf(
            ANDROID_17 to NewAndroidApplication::class.java,
            LEGACY to LegacyApplication::class.java,
        )
        val resolved = ColorOsSystemUiApplicationTarget.resolve { name -> known.getValue(name) }
        assertNotNull(resolved)
        assertEquals(ANDROID_17, resolved?.className)
    }

    @Test
    fun `新实现缺失时回退到旧类名`() {
        val resolved = ColorOsSystemUiApplicationTarget.resolve { name ->
            if (name == LEGACY) LegacyApplication::class.java else throw ClassNotFoundException(name)
        }
        assertEquals(LEGACY, resolved?.className)
    }

    private class NewAndroidApplication {
        fun onCreate() = Unit
    }

    private class LegacyApplication {
        fun onCreate() = Unit
    }

    private companion object {
        const val ANDROID_17 = "com.android.systemui.application.impl.SystemUIApplicationImpl"
        const val LEGACY = "com.android.systemui.SystemUIApplication"
    }
}

// ==== 来源：platform/coloros/SidebarDexQueryTest.kt ====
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

// ==== 来源：platform/coloros/SidebarProtocolTest.kt ====
class SidebarProtocolTest {
    @Test
    fun `只信任目标 uid 与当前协议版本`() {
        assertTrue(SidebarProtocol.isTrustedPeer(1000, 1000, 1))
        val untrusted = listOf(
            Triple(10226, 1000, 1),
            Triple(0, 1000, 1),
            Triple(1000, 1000, 2),
            Triple(-1, -1, 1),
        )
        untrusted.forEach { (sendingUid, expectedUid, version) ->
            val label = "sending=$sendingUid expected=$expectedUid version=$version"
            assertFalse(label, SidebarProtocol.isTrustedPeer(sendingUid, expectedUid, version))
        }
    }

    @Test
    fun `截止时间必须是有限且不超过上限的未来值`() {
        val now = 100L
        val lifetime = 2_000L
        assertTrue(SidebarProtocol.isValidDeadline(2_100L, now, lifetime))
        listOf(100L, 2_101L, Long.MAX_VALUE, Long.MIN_VALUE).forEach { deadline ->
            assertFalse("deadline=$deadline", SidebarProtocol.isValidDeadline(deadline, now, lifetime))
        }
    }

    @Test
    fun `请求 id 必须是规范写法的有界 uuid`() {
        assertTrue(SidebarProtocol.isValidRequestId("017500b2-fc2a-4403-aa28-196cfc137a68"))
        listOf("1-1-1-1-1", "x".repeat(36), "x".repeat(10_000)).forEach { id ->
            assertFalse("长度 ${id.length} 的 id 不该通过", SidebarProtocol.isValidRequestId(id))
        }
    }
}

// ==== 来源：platform/coloros/SidebarSymbolCacheTest.kt ====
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

// ==== 来源：platform/coloros/ToolLaunchPolicyTest.kt ====
class ToolLaunchPolicyTest {
    private fun facts(
        kind: ToolLaunchPolicy.Kind,
        action: String? = null,
        target: String? = null,
        componentPackage: String? = null,
        componentClass: String? = null,
        triggered: Boolean = false,
        packageName: Boolean = false,
        fromPackage: Boolean = false,
        extraFromPackage: Boolean = false,
    ) = ToolLaunchPolicy.Facts(
        kind = kind,
        action = action,
        targetPackage = target,
        componentPackage = componentPackage,
        componentClass = componentClass,
        hasTriggeredApp = triggered,
        hasPackageName = packageName,
        hasFromPackage = fromPackage,
        hasExtraFromPackage = extraFromPackage,
    )

    @Test
    fun `统一抓取接受任意未知工具目标并排除自引用与中继自身`() {
        // 不依赖 alias 白名单：未来新增的任意包名/action 都应被接管。
        assertTrue(
            ToolLaunchPolicy.shouldCapture(
                facts(
                    ToolLaunchPolicy.Kind.FOREGROUND_SERVICE,
                    action = "com.example.future.service.START",
                    target = "com.example.future",
                ),
            ),
        )
        // 只有 action 的隐式 Intent（如微信扫一扫）也允许交给系统解析。
        assertTrue(
            ToolLaunchPolicy.shouldCapture(
                facts(
                    ToolLaunchPolicy.Kind.ACTIVITY,
                    action = "com.tencent.mm.action.BIZSHORTCUT",
                ),
            ),
        )
        // 自引用 / 中继自身 / 空 Intent 必须安全回退原厂路径。
        assertFalse(
            ToolLaunchPolicy.shouldCapture(
                facts(
                    ToolLaunchPolicy.Kind.FOREGROUND_SERVICE,
                    action = "com.example.START",
                    target = ToolLaunchPolicy.SIDEBAR_PACKAGE,
                ),
            ),
        )
        assertFalse(
            ToolLaunchPolicy.shouldCapture(
                facts(
                    ToolLaunchPolicy.Kind.ACTIVITY,
                    action = ToolLaunchPolicy.COLD_START_ACTION,
                    target = "com.example.app",
                ),
            ),
        )
        assertFalse(ToolLaunchPolicy.shouldCapture(facts(ToolLaunchPolicy.Kind.SERVICE)))
    }

    @Test
    fun `colordirectservice 服务统一补 skip_gesture_check 与来源，但不覆盖工具自带来源`() {
        val noSource =
            facts(
                ToolLaunchPolicy.Kind.FOREGROUND_SERVICE,
                action = ToolLaunchPolicy.ACTION_SIDEBAR_SERVICE,
                target = ToolLaunchPolicy.DIRECT_SERVICE_PACKAGE,
            )
        val patch = ToolLaunchPolicy.coldPatch(noSource)
        assertEquals(true, patch[ToolLaunchPolicy.EXTRA_SKIP_GESTURE_CHECK])
        assertEquals(0, patch[ToolLaunchPolicy.EXTRA_START_UP_TYPE])
        assertEquals(
            ToolLaunchPolicy.SIDEBAR_PACKAGE,
            patch[ToolLaunchPolicy.EXTRA_TRIGGERED_APP],
        )
        assertEquals(ToolLaunchPolicy.SIDEBAR_PACKAGE, patch[ToolLaunchPolicy.EXTRA_FROM_PACKAGE])
        assertEquals(
            ToolLaunchPolicy.SIDEBAR_PACKAGE,
            patch[ToolLaunchPolicy.EXTRA_EXTRA_FROM_PACKAGE],
        )

        val withFromPackage =
            facts(
                ToolLaunchPolicy.Kind.FOREGROUND_SERVICE,
                action = ToolLaunchPolicy.ACTION_INVOKE_ENTRANCE,
                target = ToolLaunchPolicy.DIRECT_SERVICE_PACKAGE,
                fromPackage = true,
            )
        val patchExisting = ToolLaunchPolicy.coldPatch(withFromPackage)
        assertEquals(true, patchExisting[ToolLaunchPolicy.EXTRA_SKIP_GESTURE_CHECK])
        assertEquals(0, patchExisting[ToolLaunchPolicy.EXTRA_START_UP_TYPE])
        assertFalse(patchExisting.containsKey(ToolLaunchPolicy.EXTRA_TRIGGERED_APP))
        assertFalse(patchExisting.containsKey(ToolLaunchPolicy.EXTRA_FROM_PACKAGE))
        assertFalse(patchExisting.containsKey(ToolLaunchPolicy.EXTRA_EXTRA_FROM_PACKAGE))
    }

    @Test
    fun `组件类不对或不是服务时不能按 colordirectservice 契约补丁`() {
        val wrongClass =
            facts(
                ToolLaunchPolicy.Kind.FOREGROUND_SERVICE,
                action = ToolLaunchPolicy.ACTION_SIDEBAR_SERVICE,
                target = ToolLaunchPolicy.DIRECT_SERVICE_PACKAGE,
                componentPackage = ToolLaunchPolicy.DIRECT_SERVICE_PACKAGE,
                componentClass = "com.coloros.colordirectservice.OtherService",
            )
        assertFalse(ToolLaunchPolicy.isDirectServiceTarget(wrongClass))
        assertFalse(
            ToolLaunchPolicy.coldPatch(wrongClass)
                .containsKey(ToolLaunchPolicy.EXTRA_SKIP_GESTURE_CHECK),
        )

        val activity =
            facts(
                ToolLaunchPolicy.Kind.ACTIVITY,
                action = ToolLaunchPolicy.ACTION_SIDEBAR_SERVICE,
                target = ToolLaunchPolicy.DIRECT_SERVICE_PACKAGE,
                componentPackage = ToolLaunchPolicy.DIRECT_SERVICE_PACKAGE,
                componentClass = ToolLaunchPolicy.DIRECT_SERVICE_CLASS,
            )
        assertFalse(ToolLaunchPolicy.isDirectServiceTarget(activity))

        val correctComponent =
            facts(
                ToolLaunchPolicy.Kind.FOREGROUND_SERVICE,
                action = ToolLaunchPolicy.ACTION_INVOKE_ENTRANCE,
                componentPackage = ToolLaunchPolicy.DIRECT_SERVICE_PACKAGE,
                componentClass = ToolLaunchPolicy.DIRECT_SERVICE_CLASS,
            )
        assertTrue(ToolLaunchPolicy.isDirectServiceTarget(correctComponent))
    }

    @Test
    fun `未知服务与 Activity 工具原样转发，只补来源字段`() {
        // 类似 Omoji / 音乐面板 / 录音转文字等其它 OEM 服务：不注入识屏专用参数。
        val unknownService =
            facts(
                ToolLaunchPolicy.Kind.FOREGROUND_SERVICE,
                action = "com.oplus.omoji.panel",
                target = "com.oplus.omoji",
            )
        val servicePatch = ToolLaunchPolicy.coldPatch(unknownService)
        assertFalse(servicePatch.containsKey(ToolLaunchPolicy.EXTRA_SKIP_GESTURE_CHECK))
        assertFalse(servicePatch.containsKey(ToolLaunchPolicy.EXTRA_START_UP_TYPE))
        assertEquals(ToolLaunchPolicy.SIDEBAR_PACKAGE, servicePatch[ToolLaunchPolicy.EXTRA_FROM_PACKAGE])
        assertEquals(
            ToolLaunchPolicy.SIDEBAR_PACKAGE,
            servicePatch[ToolLaunchPolicy.EXTRA_EXTRA_FROM_PACKAGE],
        )

        // 类似支付宝扫一扫 / 微信扫一扫的 Activity：来源齐全时不加任何额外参数。
        val activity =
            facts(
                ToolLaunchPolicy.Kind.ACTIVITY,
                action = "com.tencent.mm.action.BIZSHORTCUT",
                target = "com.tencent.mm",
                fromPackage = true,
            )
        assertTrue(ToolLaunchPolicy.coldPatch(activity).isEmpty())
        assertTrue(ToolLaunchPolicy.requiresNewTask(activity.kind))
        assertFalse(ToolLaunchPolicy.requiresNewTask(ToolLaunchPolicy.Kind.FOREGROUND_SERVICE))
    }

    @Test
    fun `翻译服务走 SystemUI 中继，其余默认 system_server`() {
        val translation =
            facts(
                ToolLaunchPolicy.Kind.FOREGROUND_SERVICE,
                action = ToolLaunchPolicy.ACTION_GLOBAL_TRANSLATION,
                target = "com.coloros.translate",
            )
        assertEquals(
            ToolLaunchPolicy.Route.SYSTEM_UI_TRANSLATION,
            ToolLaunchPolicy.route(translation),
        )
        // 同名 action 的 Activity 路径不是 ScreenTranslationService，仍按普通 Activity 处理。
        val translationActivity =
            facts(
                ToolLaunchPolicy.Kind.ACTIVITY,
                action = ToolLaunchPolicy.ACTION_GLOBAL_TRANSLATION,
                target = "com.coloros.translate",
            )
        assertEquals(
            ToolLaunchPolicy.Route.SYSTEM_SERVER,
            ToolLaunchPolicy.route(translationActivity),
        )
        assertEquals(
            ToolLaunchPolicy.Route.SYSTEM_SERVER,
            ToolLaunchPolicy.route(
                facts(
                    ToolLaunchPolicy.Kind.FOREGROUND_SERVICE,
                    action = "com.oplus.intent.action.ACTION_MSS_PANEL",
                    target = "com.oplus.smartmediacontroller",
                ),
            ),
        )
    }

    @Test
    fun `正常启动失败后才走统一冷启动常量入口`() {
        // 正常路径成功：不触发兜底，避免多余干扰。
        assertNull(ToolLaunchPolicy.coldStartPlan(true, "com.tencent.mm"))
        // 正常路径失败：统一使用同一个 COLD_START_ACTION，并交给 SystemUI 兜底。
        val plan = ToolLaunchPolicy.coldStartPlan(false, "com.tencent.mm")
        assertTrue(plan != null)
        assertEquals(ToolLaunchPolicy.COLD_START_ACTION, plan!!.action)
        assertEquals(ToolLaunchPolicy.ROUTE_SYSTEM_UI, plan.route)
        assertTrue(plan.launchAppIfIntentFails)
        // 没有目标包时只重试原 Intent，不尝试拉起未知应用。
        assertFalse(ToolLaunchPolicy.coldStartPlan(false, null)!!.launchAppIfIntentFails)
        assertFalse(ToolLaunchPolicy.coldStartPlan(false, " ")!!.launchAppIfIntentFails)
        // 不能把侧边栏/模块自身当工具应用兜底拉起。
        assertFalse(
            ToolLaunchPolicy.coldStartPlan(false, ToolLaunchPolicy.SIDEBAR_PACKAGE)!!
                .launchAppIfIntentFails,
        )
        assertFalse(
            ToolLaunchPolicy.coldStartPlan(false, ToolLaunchPolicy.MODULE_PACKAGE)!!
                .launchAppIfIntentFails,
        )
    }

    @Test
    fun `启动 token 与中继发送方校验`() {
        assertTrue(ToolLaunchPolicy.isTrustedToken("secret", "secret"))
        assertFalse(ToolLaunchPolicy.isTrustedToken("other", "secret"))
        assertFalse(ToolLaunchPolicy.isTrustedToken(null, "secret"))
        assertFalse(ToolLaunchPolicy.isTrustedToken("", ""))
        assertFalse(ToolLaunchPolicy.isTrustedToken("secret", null))

        assertTrue(
            ToolLaunchPolicy.isTrustedSidebarRelaySender(
                1000,
                sidebarUid = 10214,
                moduleUid = 10300,
            ),
        )
        assertTrue(ToolLaunchPolicy.isTrustedSidebarRelaySender(10214, 10214, 10300))
        assertTrue(ToolLaunchPolicy.isTrustedSidebarRelaySender(10300, 10214, 10300))
        assertFalse(ToolLaunchPolicy.isTrustedSidebarRelaySender(10400, 10214, 10300))
        assertFalse(ToolLaunchPolicy.isTrustedSidebarRelaySender(-1, 10214, 10300))

        assertTrue(ToolLaunchPolicy.isTrustedSystemUiRelaySender(1000, 10300))
        assertTrue(ToolLaunchPolicy.isTrustedSystemUiRelaySender(10300, 10300))
        assertFalse(ToolLaunchPolicy.isTrustedSystemUiRelaySender(10214, 10300))
        assertTrue(ToolLaunchPolicy.isTrustedSystemUiRelaySender(1000, null))

        ToolLaunchPolicy.Kind.entries.forEach { kind ->
            assertEquals(kind, ToolLaunchPolicy.Kind.parse(kind.wire))
        }
        assertNull(ToolLaunchPolicy.Kind.parse("unknown"))
        assertNull(ToolLaunchPolicy.Kind.parse(null))
    }
}
