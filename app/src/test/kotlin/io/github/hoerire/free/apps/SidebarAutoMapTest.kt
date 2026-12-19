package io.github.hoerire.free.apps

import io.github.hoerire.free.logic.SidebarAutoMapDexFixture
import io.github.hoerire.free.logic.SidebarAutoMapDexFixture.Clazz
import io.github.hoerire.free.logic.SidebarAutoMapDexFixture.OBJECT
import io.github.hoerire.free.logic.SidebarAutoMapFixture
import io.github.hoerire.free.log.ModuleLog
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.io.File
import java.io.FileOutputStream
import java.lang.reflect.Field
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import io.github.hoerire.free.apps.automap.PanelAutoMap
import io.github.hoerire.free.apps.automap.DexAutoMapConstants
import io.github.hoerire.free.apps.automap.PanelAutoMapResult
import io.github.hoerire.free.apps.automap.SidebarAutoMap
import io.github.hoerire.free.apps.automap.SidebarAutoMapDexSource

/**
 * 侧边栏入口解析的 APK 读取与入口对象：在 JVM 上用合成 dex 打成的临时 APK 核对读取上限、
 * 定位结果、进程内缓存与失败状态。模块日志经 [ModuleLog.attach] 截获，用于核对日志码。
 */
class SidebarAutoMapTest {
    private val codes = ArrayList<String>()
    private val files = ArrayList<File>()
    private lateinit var sinkField: Field
    private var originalSink: Any? = null

    @Before
    fun captureModuleLog() {
        sinkField = ModuleLog::class.java.getDeclaredField("sink").apply { isAccessible = true }
        originalSink = sinkField.get(null)
        ModuleLog.attach { _, code, _ -> codes += code }
        resetCaches()
    }

    @After
    fun restoreModuleLog() {
        sinkField.set(null, originalSink)
        resetCaches()
        files.forEach { it.delete() }
    }

    /** 入口对象与「更多」面板解析都按进程记住结果与失败，逐例清空。 */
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
        codes.clear()
    }

    private fun sidebarCodes(): List<String> = codes.filter { it.startsWith("SIDEBAR_AUTOMAP_") }

    /** 把 dex 字节打成只含 classes.dex 的临时 APK。 */
    private fun apk(dex: ByteArray, name: String = "classes.dex"): File {
        val file = File.createTempFile("sidebar-automap", ".apk")
        files += file
        ZipOutputStream(FileOutputStream(file).buffered()).use { zip ->
            zip.putNextEntry(ZipEntry(name))
            zip.write(dex)
            zip.closeEntry()
        }
        return file
    }

    @Test
    fun `按 classes 序号读取 dex 并受数量上限约束`() {
        val file = File.createTempFile("sidebar-automap", ".apk")
        files += file
        ZipOutputStream(FileOutputStream(file).buffered()).use { zip ->
            val names =
                listOf("classes10.dex", "META-INF/classes.dex", "classes.dex", "resources.txt", "classes2.dex") +
                    (11..40).map { "classes" + it + ".dex" }
            names.forEach { name ->
                zip.putNextEntry(ZipEntry(name))
                zip.write(name.toByteArray())
                zip.closeEntry()
            }
        }
        val entries = SidebarAutoMapDexSource.readDexEntries(file.path)
        assertEquals(DexAutoMapConstants.MAX_DEX_FILES, entries.size)
        assertEquals("classes.dex", String(entries[0]))
        assertEquals("classes2.dex", String(entries[1]))
        assertEquals("classes10.dex", String(entries[2]))
        assertEquals("classes39.dex", String(entries[31]))
        assertEquals(emptyList<ByteArray>(), SidebarAutoMapDexSource.readDexEntries(apk(ByteArray(0), "other.bin").path))
    }

    @Test
    fun `从 APK 定位侧边栏宿主的成员并按进程缓存结果`() {
        val apk = apk(SidebarAutoMapFixture.dex())
        val result = SidebarAutoMap.resolvePaths(listOf(apk.path))!!
        assertEquals(SidebarAutoMapFixture.HELPER, result.helperClass)
        assertEquals("init", result.init)
        assertEquals("proxies", result.proxiesField)
        assertEquals("initProxies", result.initProxies)
        assertEquals("INSTANCE", result.helperSingletonField)
        assertEquals("getInstance", result.helperSingletonFactory)
        assertTrue(result.helperNoArgConstructor)
        assertEquals("getItems", result.dataAccessor)
        assertEquals("preload", result.preload)
        assertEquals(listOf("clear"), result.clearLike)
        assertEquals("load", result.launcherLoad)
        assertEquals("f0", result.entryField("alias"))
        assertEquals("f12", result.entryField("isHidden"))
        assertEquals("getToolByAlias", result.getToolByAlias)
        assertEquals("INSTANCE", result.toolSingletonField)
        assertEquals("onClick", result.handle)
        assertEquals(listOf("onClick=8", "onLongClick=3"), result.handleCounts)
        assertEquals("get", result.getShortcut)
        assertEquals("INSTANCE", result.shortcutSingletonField)
        assertEquals("icon", result.shortcutIconField)
        assertEquals("getIcon", result.shortcutGetIcon)
        assertEquals("launch", result.appPlatformLaunch)
        assertEquals("mContext", result.absToolContextField)
        assertEquals(SidebarAutoMapFixture.TOOL_HELPER, result.toolHelperClass)
        assertEquals("getInstance", result.toolSingletonFactory)
        assertEquals(SidebarAutoMapFixture.SHORTCUT_HELPER, result.shortcutHelperClass)
        assertEquals(SidebarAutoMapFixture.ENTRY, result.entryBeanClass)
        assertEquals(SidebarAutoMapFixture.LAUNCHER_PROXY, result.launcherProxyClass)
        assertEquals(SidebarAutoMapFixture.TOOL_PROXY, result.toolProxyClass)
        assertEquals(SidebarAutoMapFixture.SHORTCUT_PROXY, result.shortcutProxyClass)
        assertEquals(SidebarAutoMapFixture.PLATFORM, result.appPlatformClass)
        assertEquals(SidebarAutoMapFixture.IDENTIFY_TOOL, result.screenIdentifyToolClass)
        assertEquals(SidebarAutoMapFixture.APP, result.appContextClass)
        assertEquals("sContext", result.appContextField)
        // 「更多」面板的结构由 PanelAutoMap 解析，入口对象只把它并入结果。
        val panel = PanelAutoMap::class.java.getDeclaredField("cached").apply { isAccessible = true }.get(null) as PanelAutoMapResult?
        assertSame(panel, result.panel)
        assertEquals(panel?.mainPanel?.stateCandidates.orEmpty(), result.panelStateCandidates)
        val state = panel?.mainPanel?.stateCandidates.orEmpty().firstOrNull() ?: "-"
        val summary =
            ("i=initProxies;x=proxies;d=getItems;p=preload;l=load;t=getToolByAlias;h=onClick:8;s=get;c=icon;S=" + state +
                ";a=launch;f=f0/f1/f2/f6/f7/f10/f13/f12;P=" + (panel?.summary() ?: "-")).take(360)
        // 摘要整体截断到 360 个字符。
        assertEquals(summary, result.summary())
        assertEquals(listOf("SIDEBAR_AUTOMAP_OK_" + summary), sidebarCodes())
    }

    @Test
    fun `类表为空时以异常类名作为失败原因码且只诊断一次`() {
        val badMagic = SidebarAutoMapFixture.dex().also { it[3] = 'x'.code.toByte() }
        val apk = apk(badMagic)
        assertNull(SidebarAutoMap.resolvePaths(listOf(apk.path)))
        // dex 解码失败的原因码经 simpleName 进入日志：类名 AutoMapException 是日志码的一部分。
        assertEquals(listOf("SIDEBAR_AUTOMAP_FAILED_AutoMapException"), sidebarCodes())
        // 失败同样被记住：之后不再解析，也不再输出日志。
        assertNull(SidebarAutoMap.resolvePaths(listOf(apk(SidebarAutoMapFixture.dex()).path)))
        assertEquals(1, sidebarCodes().size)
        assertNull(SidebarAutoMap.cachedResult())
    }

    @Test
    fun `找不到助手类时以 NO_HELPER 结束`() {
        val plain =
            SidebarAutoMapDexFixture.Builder().apply { classes += Clazz(OBJECT) }.build()
        assertNull(SidebarAutoMap.resolvePaths(listOf(apk(plain).path)))
        assertEquals(listOf("SIDEBAR_AUTOMAP_FAILED_NO_HELPER"), sidebarCodes())
    }

    @Test
    fun `没有 APK 路径时以 NO_APK 结束`() {
        assertNull(SidebarAutoMap.resolvePaths(listOf("", "  ")))
        assertEquals(listOf("SIDEBAR_AUTOMAP_FAILED_NO_APK"), sidebarCodes())
    }

    @Test
    fun `单个 APK 读取失败不阻断其余 APK`() {
        val missing = File(filesDirectory(), "absent-" + System.nanoTime() + ".apk").path
        val result = SidebarAutoMap.resolvePaths(listOf(missing, apk(SidebarAutoMapFixture.dex()).path))
        assertEquals("load", result!!.launcherLoad)
        assertEquals(1, sidebarCodes().size)
        assertTrue(sidebarCodes().single().startsWith("SIDEBAR_AUTOMAP_OK_"))
    }

    private fun filesDirectory(): File = File(System.getProperty("java.io.tmpdir"))
}
