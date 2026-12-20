package io.github.hoerire.free.platform.coloros.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import io.github.hoerire.free.config.StatusTickerIconMode
import io.github.hoerire.free.platform.coloros.core.ColorOsDisplayContentImeAccess
import io.github.hoerire.free.platform.coloros.core.ColorOsImeInsetsAccess
import io.github.hoerire.free.platform.coloros.core.ColorOsSupport
import io.github.hoerire.free.platform.coloros.core.ColorOsSupportPolicy
import io.github.hoerire.free.platform.coloros.core.ColorOsTaskImeBoundsAccess

// ==== 来源：platform/coloros/ColorOsDisplayContentImeAccessTest.kt ====
class ColorOsDisplayContentImeAccessTest {
    @Test
    fun `Android 17 的访问器优先于旧字段`() {
        val window = WindowStateStub()
        val access = ColorOsDisplayContentImeAccess(
            GetterDisplayContent::class.java,
            WindowStateStub::class.java,
        )
        assertSame(window, access.get(GetterDisplayContent(window)))
    }

    @Test
    fun `只有旧字段时也能取到输入法窗口`() {
        val window = WindowStateStub()
        val access = ColorOsDisplayContentImeAccess(
            FieldDisplayContent::class.java,
            WindowStateStub::class.java,
        )
        assertSame(window, access.get(FieldDisplayContent(window)))
    }

    @Test
    fun `访问器暂时返回空时退回旧字段`() {
        val window = WindowStateStub()
        val access = ColorOsDisplayContentImeAccess(
            HalfGetterDisplayContent::class.java,
            WindowStateStub::class.java,
        )
        val content = HalfGetterDisplayContent(null, window)
        assertSame(window, access.get(content))
        assertSame(window, access.getAll(content).single())
    }

    @Test
    fun `访问器与旧字段都有效时全部交给调用方交叉验证`() {
        val methodWindow = WindowStateStub()
        val fieldWindow = WindowStateStub()
        val access = ColorOsDisplayContentImeAccess(
            BothDisplayContent::class.java,
            WindowStateStub::class.java,
        )
        val content = BothDisplayContent(methodWindow, fieldWindow)
        assertSame(methodWindow, access.get(content))
        val all = access.getAll(content)
        assertSame(2, all.size)
        assertSame(methodWindow, all[0])
        assertSame(fieldWindow, all[1])
    }

    private class WindowStateStub

    private class GetterDisplayContent(private val window: WindowStateStub) {
        @Suppress("unused")
        private fun getImeWindow(): WindowStateStub = window
    }

    private class FieldDisplayContent(
        @Suppress("unused") private val mInputMethodWindow: WindowStateStub,
    )

    private class HalfGetterDisplayContent(
        private val methodWindow: WindowStateStub?,
        @Suppress("unused") private val mInputMethodWindow: WindowStateStub?,
    ) {
        @Suppress("unused")
        fun getImeWindow(): WindowStateStub? = methodWindow
    }

    private class BothDisplayContent(
        private val methodWindow: WindowStateStub,
        @Suppress("unused") private val mInputMethodWindow: WindowStateStub,
    ) {
        @Suppress("unused")
        fun getImeWindow(): WindowStateStub = methodWindow
    }
}

// ==== 来源：platform/coloros/ColorOsImeInsetsAccessTest.kt ====
class ColorOsImeInsetsAccessTest {
    @Test
    fun `从 InsetsStateController 读取显示状态与边界`() {
        val frame = FrameStub()
        val source = SourceStub(visible = true, bounds = frame)
        val provider = ProviderStub(showing = true, source = source)
        val display = DisplayStub(ControllerStub(provider))
        val access = ColorOsImeInsetsAccess(DisplayStub::class.java)

        val reading = access.read(display)
        assertTrue(reading?.showing == true)
        assertSame(frame, reading?.frame)
    }

    @Test
    fun `缺少 isImeShowing 时退回输入法源的可见性`() {
        val source = SourceStub(visible = true, bounds = FrameStub())
        val provider = SourceOnlyProvider(source)
        val display = DisplayStub(ControllerWith(provider))
        val access = ColorOsImeInsetsAccess(DisplayStub::class.java)

        val reading = access.read(display)
        assertTrue(reading?.showing == true)
        assertSame(source.bounds, reading?.frame)
    }

    @Test
    fun `缺少 Insets 入口或访问抛异常时安静降级`() {
        val noController = ColorOsImeInsetsAccess(NoControllerDisplay::class.java)
        assertNull(noController.read(NoControllerDisplay()))

        val failing = ColorOsImeInsetsAccess(FailingDisplay::class.java)
        assertNull(failing.read(FailingDisplay()))
    }

    @Test
    fun `isImeShowing 为假但输入法源仍可见时按可见处理`() {
        val provider = ProviderStub(showing = false, source = SourceStub(visible = true, bounds = FrameStub()))
        val display = DisplayStub(ControllerStub(provider))
        val access = ColorOsImeInsetsAccess(DisplayStub::class.java)
        assertTrue(access.read(display)?.showing == true)
    }

    @Test
    fun `输入法源未显示时如实返回`() {
        val provider = ProviderStub(showing = false, source = SourceStub(visible = false, bounds = null))
        val display = DisplayStub(ControllerStub(provider))
        val access = ColorOsImeInsetsAccess(DisplayStub::class.java)
        val reading = access.read(display)
        assertFalse(reading?.showing == true)
        assertNull(reading?.frame)
    }

    private class FrameStub

    private class SourceStub(val visible: Boolean, val bounds: Any?) {
        @Suppress("unused")
        fun isVisible(): Boolean = visible

        @Suppress("unused")
        fun getFrame(): Any? = bounds
    }

    private class ProviderStub(val showing: Boolean, private val source: SourceStub) {
        @Suppress("unused")
        fun isImeShowing(): Boolean = showing

        @Suppress("unused")
        fun getSource(): SourceStub = source
    }

    private class SourceOnlyProvider(private val source: SourceStub) {
        @Suppress("unused")
        fun getSource(): SourceStub = source
    }

    private class ControllerStub(private val provider: ProviderStub) {
        @Suppress("unused")
        fun getImeSourceProvider(): ProviderStub = provider
    }

    private class ControllerWith(private val provider: SourceOnlyProvider) {
        @Suppress("unused")
        fun getImeSourceProvider(): SourceOnlyProvider = provider
    }

    private class DisplayStub(private val controller: Any) {
        @Suppress("unused")
        fun getInsetsStateController(): Any = controller
    }

    private class NoControllerDisplay

    private class FailingDisplay {
        @Suppress("unused")
        fun getInsetsStateController(): Any = throw IllegalStateException("boom")
    }
}

// ==== 来源：platform/coloros/ColorOsSupportPolicyTest.kt ====
/**
 * ColorOS 识别与版本门禁的纯逻辑契约。
 *
 * 关键约定：
 * - ColorOS 15/16/17 都属于受支持系统，首页不提示「系统不支持」；
 * - 只有完全不是 ColorOS 才在首页提示「系统不支持」；
 * - 气泡通知与滚动通知在 ColorOS 15/16/17 均可用；
 * - 系统贴边浮标侧功能要求 ColorOS 16+，贴边白条 / 返回手势 / 单色图标要求 ColorOS 17+；
 * - 非 ColorOS 的 Android 17（API 37）不能仅凭 SDK 版本被当成 ColorOS 17。
 */
class ColorOsSupportPolicyTest {
    private fun detect(sdk: Int, vararg props: Pair<String, String>): ColorOsSupport =
        ColorOsSupportPolicy.detect(mapOf(*props), sdk)

    private val colorOs17Props =
        arrayOf(
            ColorOsSupportPolicy.PROP_OPLUS_ROM to "V17.0.0",
            ColorOsSupportPolicy.PROP_OPLUS_ROM_DISPLAY to "17.0.1",
            ColorOsSupportPolicy.PROP_DISPLAY_ID to "PLQ110_17.0.1.200(CN01)",
            ColorOsSupportPolicy.PROP_FINGERPRINT to
                "OnePlus/PLQ110/OP6113L1:17/CP2A.260605.016/B.103d1db:user/release-keys",
            ColorOsSupportPolicy.PROP_BRAND to "OnePlus",
            ColorOsSupportPolicy.PROP_MANUFACTURER to "OnePlus",
        )

    private val colorOs16Props =
        arrayOf(
            ColorOsSupportPolicy.PROP_OPLUS_ROM to "V16.0.0",
            ColorOsSupportPolicy.PROP_OPLUS_ROM_DISPLAY to "16.0.10",
            ColorOsSupportPolicy.PROP_DISPLAY_ID to "PLK110_16.0.10.500(CN01)",
            ColorOsSupportPolicy.PROP_FINGERPRINT to
                "OnePlus/PLK110/OP6113L1:16/BP2A.250605.031.A2/12345678:user/release-keys",
            ColorOsSupportPolicy.PROP_BRAND to "OnePlus",
            ColorOsSupportPolicy.PROP_MANUFACTURER to "OnePlus",
        )

    private val colorOs15Props =
        arrayOf(
            ColorOsSupportPolicy.PROP_OPLUS_ROM to "V15.0.0",
            ColorOsSupportPolicy.PROP_OPLUS_ROM_DISPLAY to "15.0.1",
            ColorOsSupportPolicy.PROP_DISPLAY_ID to "PKJ110_15.0.1.100(CN01)",
            ColorOsSupportPolicy.PROP_FINGERPRINT to
                "OnePlus/PKJ110/OP6113L1:15/AQ3A.250605.031.A2/12345678:user/release-keys",
            ColorOsSupportPolicy.PROP_BRAND to "OnePlus",
            ColorOsSupportPolicy.PROP_MANUFACTURER to "OnePlus",
        )

    private val nonColorOsAndroid17Props =
        arrayOf(
            ColorOsSupportPolicy.PROP_DISPLAY_ID to "BP2A.250605.031.A2",
            ColorOsSupportPolicy.PROP_FINGERPRINT to
                "google/husky/husky:17/BP2A.250605.031.A2/12345678:user/release-keys",
            ColorOsSupportPolicy.PROP_BRAND to "google",
            ColorOsSupportPolicy.PROP_MANUFACTURER to "Google",
        )

    @Test
    fun 本机ColorOS17判定为ColorOS并满足两项功能的版本要求() {
        val support = detect(37, *colorOs17Props)
        assertTrue(support.isColorOs)
        assertEquals(17, support.majorVersion)
        assertTrue(support.isColorOs17OrNewer)
        assertFalse(ColorOsSupportPolicy.homepageSystemUnsupported(support))
        assertFalse(ColorOsSupportPolicy.predictiveBackVersionUnsupported(support))
        assertFalse(ColorOsSupportPolicy.floatHandleWhiteBarVersionUnsupported(support))
        assertTrue(ColorOsSupportPolicy.predictiveBackControlsEnabled(true, support))
        assertTrue(ColorOsSupportPolicy.floatHandleWhiteBarControlsEnabled(true, support))
        assertTrue(ColorOsSupportPolicy.floatHandleWhiteBarAlphaControlsEnabled(true, true, support))
        assertTrue("ColorOS 17 贴边可用", ColorOsSupportPolicy.dockingSupported(support))
        assertTrue(ColorOsSupportPolicy.autoDockSupported(support))
        assertTrue("ColorOS 17 气泡通知可用", ColorOsSupportPolicy.bubbleNotifySupported(support))
        assertTrue(ColorOsSupportPolicy.bubbleNotifyControlsEnabled(true, support))
        assertTrue(ColorOsSupportPolicy.bubbleNotifyActive(true, support))
        assertTrue("ColorOS 17 滚动通知可用", ColorOsSupportPolicy.statusScrollSupported(support))
        assertTrue(ColorOsSupportPolicy.statusScrollControlsEnabled(true, support))
        assertTrue(ColorOsSupportPolicy.statusScrollActive(true, support))
        assertTrue("ColorOS 17 单色图标可用", ColorOsSupportPolicy.monoIconSupported(support))
        assertTrue(ColorOsSupportPolicy.monoIconControlsEnabled(true, support))
        assertTrue(ColorOsSupportPolicy.monoIconActive(true, support))
        assertEquals(
            StatusTickerIconMode.Monochrome,
            ColorOsSupportPolicy.effectiveTickerIconMode(StatusTickerIconMode.Monochrome, support),
        )
    }

    @Test
    fun ColorOS16是受支持系统贴边可用但返回手势与贴边白条版本不支持() {
        val support = detect(36, *colorOs16Props)
        assertTrue(support.isColorOs)
        assertEquals(16, support.majorVersion)
        assertFalse(support.isColorOs17OrNewer)
        assertFalse("ColorOS 16 首页不提示系统不支持", ColorOsSupportPolicy.homepageSystemUnsupported(support))
        assertTrue(ColorOsSupportPolicy.predictiveBackVersionUnsupported(support))
        assertTrue(ColorOsSupportPolicy.floatHandleWhiteBarVersionUnsupported(support))
        assertFalse(ColorOsSupportPolicy.predictiveBackControlsEnabled(true, support))
        assertFalse(ColorOsSupportPolicy.floatHandleWhiteBarControlsEnabled(true, support))
        assertFalse(ColorOsSupportPolicy.floatHandleWhiteBarAlphaControlsEnabled(true, true, support))
        assertTrue("ColorOS 16 贴边可用", ColorOsSupportPolicy.dockingSupported(support))
        assertTrue(ColorOsSupportPolicy.dockingControlsEnabled(true, support))
        assertTrue(ColorOsSupportPolicy.autoDockSupported(support))
        assertTrue(ColorOsSupportPolicy.autoDockControlsEnabled(true, support))
        assertFalse(ColorOsSupportPolicy.autoDockVersionUnsupported(support))
        assertTrue("ColorOS 16 滚动通知仍可用", ColorOsSupportPolicy.statusScrollSupported(support))
        assertTrue(ColorOsSupportPolicy.statusScrollControlsEnabled(true, support))
        assertTrue(ColorOsSupportPolicy.statusScrollActive(true, support))
        assertTrue("ColorOS 16 气泡通知可用", ColorOsSupportPolicy.bubbleNotifySupported(support))
        assertFalse(ColorOsSupportPolicy.bubbleNotifyVersionUnsupported(support))
        assertTrue(ColorOsSupportPolicy.bubbleNotifyControlsEnabled(true, support))
        assertTrue(ColorOsSupportPolicy.bubbleNotifyActive(true, support))
        assertFalse("ColorOS 16 单色图标不可用", ColorOsSupportPolicy.monoIconSupported(support))
        assertTrue(ColorOsSupportPolicy.monoIconVersionUnsupported(support))
        assertFalse(ColorOsSupportPolicy.monoIconControlsEnabled(true, support))
        assertFalse(ColorOsSupportPolicy.monoIconActive(true, support))
        assertEquals(
            StatusTickerIconMode.FollowSystem,
            ColorOsSupportPolicy.effectiveTickerIconMode(StatusTickerIconMode.Monochrome, support),
        )
    }

    @Test
    fun ColorOS15是受支持系统但返回手势贴边白条与全部贴边功能版本不支持() {
        val support = detect(35, *colorOs15Props)
        assertTrue(support.isColorOs)
        assertEquals(15, support.majorVersion)
        assertFalse(support.isColorOs17OrNewer)
        assertFalse("ColorOS 15 首页不提示系统不支持", ColorOsSupportPolicy.homepageSystemUnsupported(support))
        assertFalse("ColorOS 15 不全局禁用其它功能", ColorOsSupportPolicy.allOptionsDisabled(support))
        assertTrue(ColorOsSupportPolicy.predictiveBackVersionUnsupported(support))
        assertTrue(ColorOsSupportPolicy.floatHandleWhiteBarVersionUnsupported(support))
        assertFalse(ColorOsSupportPolicy.predictiveBackControlsEnabled(true, support))
        assertFalse(ColorOsSupportPolicy.floatHandleWhiteBarControlsEnabled(true, support))
        assertTrue("ColorOS 15 贴边全部不可用", ColorOsSupportPolicy.dockingVersionUnsupported(support))
        assertFalse(ColorOsSupportPolicy.dockingSupported(support))
        assertFalse(ColorOsSupportPolicy.dockingControlsEnabled(true, support))
        assertFalse(ColorOsSupportPolicy.autoDockSupported(support))
        assertTrue(ColorOsSupportPolicy.autoDockVersionUnsupported(support))
        assertFalse(ColorOsSupportPolicy.autoDockControlsEnabled(true, support))
        assertTrue("ColorOS 15 滚动通知仍可用", ColorOsSupportPolicy.statusScrollSupported(support))
        assertTrue(ColorOsSupportPolicy.statusScrollControlsEnabled(true, support))
        assertTrue(ColorOsSupportPolicy.statusScrollActive(true, support))
        assertTrue("ColorOS 15 气泡通知可用", ColorOsSupportPolicy.bubbleNotifySupported(support))
        assertFalse(ColorOsSupportPolicy.bubbleNotifyVersionUnsupported(support))
        assertTrue(ColorOsSupportPolicy.bubbleNotifyControlsEnabled(true, support))
        assertTrue(ColorOsSupportPolicy.bubbleNotifyActive(true, support))
        assertFalse("ColorOS 15 单色图标不可用", ColorOsSupportPolicy.monoIconSupported(support))
        assertTrue(ColorOsSupportPolicy.monoIconVersionUnsupported(support))
        assertFalse(ColorOsSupportPolicy.monoIconControlsEnabled(true, support))
        assertFalse(ColorOsSupportPolicy.monoIconActive(true, support))
        assertEquals(
            StatusTickerIconMode.FollowSystem,
            ColorOsSupportPolicy.effectiveTickerIconMode(StatusTickerIconMode.Monochrome, support),
        )
    }

    @Test
    fun 非ColorOS的Android17不被当成ColorOS也不满足任何ColorOS17功能() {
        val support = detect(37, *nonColorOsAndroid17Props)
        assertFalse(support.isColorOs)
        assertEquals(null, support.majorVersion)
        assertFalse(support.isColorOs17OrNewer)
        assertTrue(ColorOsSupportPolicy.homepageSystemUnsupported(support))
        assertTrue(ColorOsSupportPolicy.predictiveBackVersionUnsupported(support))
        assertTrue(ColorOsSupportPolicy.floatHandleWhiteBarVersionUnsupported(support))
        assertFalse(ColorOsSupportPolicy.predictiveBackControlsEnabled(true, support))
        assertFalse(ColorOsSupportPolicy.floatHandleWhiteBarControlsEnabled(true, support))
        assertTrue(ColorOsSupportPolicy.allOptionsDisabled(support))
        assertTrue("非 ColorOS 贴边也不可用", ColorOsSupportPolicy.dockingVersionUnsupported(support))
        assertFalse(ColorOsSupportPolicy.autoDockSupported(support))
        assertFalse(ColorOsSupportPolicy.dockingActive(true, support))
        assertFalse("非 ColorOS 气泡通知不可用", ColorOsSupportPolicy.bubbleNotifySupported(support))
        assertFalse(ColorOsSupportPolicy.bubbleNotifyActive(true, support))
        assertFalse("非 ColorOS 滚动通知随全局禁用", ColorOsSupportPolicy.statusScrollSupported(support))
        assertFalse(ColorOsSupportPolicy.statusScrollActive(true, support))
        assertFalse("非 ColorOS 单色图标不可用", ColorOsSupportPolicy.monoIconSupported(support))
        assertFalse(ColorOsSupportPolicy.monoIconControlsEnabled(true, support))
        assertFalse(ColorOsSupportPolicy.monoIconActive(true, support))
        assertEquals(
            StatusTickerIconMode.FollowSystem,
            ColorOsSupportPolicy.effectiveTickerIconMode(StatusTickerIconMode.Monochrome, support),
        )
    }

    @Test
    fun SDK37不能把ColorOS16误判成ColorOS17() {
        val support = detect(37, *colorOs16Props)
        assertTrue(support.isColorOs)
        assertEquals(16, support.majorVersion)
        assertFalse(support.isColorOs17OrNewer)
        assertTrue(ColorOsSupportPolicy.predictiveBackVersionUnsupported(support))
        assertTrue(ColorOsSupportPolicy.floatHandleWhiteBarVersionUnsupported(support))
    }

    @Test
    fun ColorOS17的ROM版本优先于SDK版本() {
        val support = detect(36, *colorOs17Props)
        assertTrue(support.isColorOs)
        assertEquals(17, support.majorVersion)
        assertTrue(support.isColorOs17OrNewer)
    }

    @Test
    fun 单看oplusrom属性即可识别ColorOS17() {
        val support = detect(37, ColorOsSupportPolicy.PROP_OPLUS_ROM to "V17.0.0")
        assertTrue(support.isColorOs)
        assertEquals(17, support.majorVersion)
        assertTrue(support.isColorOs17OrNewer)
    }

    @Test
    fun 单看oplusrom_display属性即可识别ColorOS17() {
        val support = detect(37, ColorOsSupportPolicy.PROP_OPLUS_ROM_DISPLAY to "17.0.1")
        assertTrue(support.isColorOs)
        assertEquals(17, support.majorVersion)
        assertTrue(support.isColorOs17OrNewer)
    }

    @Test
    fun opporom旧属性可识别ColorOS但版本不足17() {
        val support = detect(37, ColorOsSupportPolicy.PROP_OPPO_ROM to "V11.1")
        assertTrue(support.isColorOs)
        assertEquals(11, support.majorVersion)
        assertFalse(support.isColorOs17OrNewer)
        assertFalse(ColorOsSupportPolicy.homepageSystemUnsupported(support))
        assertTrue(ColorOsSupportPolicy.predictiveBackVersionUnsupported(support))
    }

    @Test
    fun coloros版本属性带ColorOS前缀也能解析() {
        val support =
            detect(37, ColorOsSupportPolicy.PROP_COLOROS_ROM to "ColorOS 17.0.0")
        assertTrue(support.isColorOs)
        assertEquals(17, support.majorVersion)
        assertTrue(support.isColorOs17OrNewer)
    }

    @Test
    fun 属性缺失时OPlus品牌加ColorOS构建号可识别() {
        val onePlus16 =
            detect(
                36,
                ColorOsSupportPolicy.PROP_BRAND to "OnePlus",
                ColorOsSupportPolicy.PROP_DISPLAY_ID to "PJZ110_16.0.3.502(CN01)",
            )
        assertTrue(onePlus16.isColorOs)
        assertEquals(16, onePlus16.majorVersion)
        assertFalse(onePlus16.isColorOs17OrNewer)

        val realme16 =
            detect(
                36,
                ColorOsSupportPolicy.PROP_MANUFACTURER to "realme",
                ColorOsSupportPolicy.PROP_DISPLAY_ID to "RMX5010_16.0.10.500(CN01)",
            )
        assertTrue(realme16.isColorOs)
        assertEquals(16, realme16.majorVersion)
    }

    @Test
    fun 非OPlus品牌即使构建号带版本样式也不算ColorOS() {
        val support =
            detect(
                37,
                ColorOsSupportPolicy.PROP_BRAND to "google",
                ColorOsSupportPolicy.PROP_MANUFACTURER to "Google",
                ColorOsSupportPolicy.PROP_FINGERPRINT to
                    "google/husky/husky:17/BP2A.250605.031.A2/12345678:user/release-keys",
                ColorOsSupportPolicy.PROP_DISPLAY_ID to "HUSKY_17.0.1.200(CN01)",
            )
        assertFalse(support.isColorOs)
        assertEquals(null, support.majorVersion)
        assertFalse(support.isColorOs17OrNewer)
        assertTrue(ColorOsSupportPolicy.homepageSystemUnsupported(support))
    }

    @Test
    fun 只出现ColorOS字样但读不到版本号时按未知版本保守处理() {
        val support =
            detect(
                37,
                ColorOsSupportPolicy.PROP_FINGERPRINT to "OPPO/PKJ110/ColorOS:17/unknown",
            )
        assertTrue(support.isColorOs)
        assertEquals(null, support.majorVersion)
        assertFalse(support.isColorOs17OrNewer)
        assertTrue(ColorOsSupportPolicy.predictiveBackVersionUnsupported(support))
        assertTrue(ColorOsSupportPolicy.floatHandleWhiteBarVersionUnsupported(support))
        assertFalse(ColorOsSupportPolicy.homepageSystemUnsupported(support))
    }

    @Test
    fun oplusrom主版本优先于构建号() {
        val support =
            detect(
                37,
                ColorOsSupportPolicy.PROP_OPLUS_ROM to "V16.0.0",
                ColorOsSupportPolicy.PROP_DISPLAY_ID to "PLQ110_17.0.1.200(CN01)",
                ColorOsSupportPolicy.PROP_BRAND to "OnePlus",
            )
        assertTrue(support.isColorOs)
        assertEquals(16, support.majorVersion)
        assertFalse(support.isColorOs17OrNewer)
    }

    @Test
    fun 空属性与非ColorOS字段不误判() {
        val support = detect(37)
        assertFalse(support.isColorOs)
        assertEquals(null, support.majorVersion)
        assertFalse(support.isColorOs17OrNewer)
        assertTrue(ColorOsSupportPolicy.homepageSystemUnsupported(support))
    }

    @Test
    fun ColorOS15贴边逻辑不生效而ColorOS16与17生效() {
        val colorOs15 = detect(35, *colorOs15Props)
        val colorOs16 = detect(36, *colorOs16Props)
        val colorOs17 = detect(37, *colorOs17Props)
        // 旧配置为真时，15 上也必须判为不生效；16/17 保持原开关结果。
        assertFalse(ColorOsSupportPolicy.dockingActive(true, colorOs15))
        assertTrue(ColorOsSupportPolicy.dockingActive(true, colorOs16))
        assertTrue(ColorOsSupportPolicy.dockingActive(true, colorOs17))
        assertFalse(ColorOsSupportPolicy.dockingActive(false, colorOs16))
        assertFalse(ColorOsSupportPolicy.autoDockActive(true, colorOs15))
        assertTrue(ColorOsSupportPolicy.autoDockActive(true, colorOs16))
        assertTrue(ColorOsSupportPolicy.autoDockActive(true, colorOs17))
        assertFalse(ColorOsSupportPolicy.autoDockActive(false, colorOs17))
        // 原有不可用状态（模块关闭等）优先于版本门禁。
        assertFalse(ColorOsSupportPolicy.dockingControlsEnabled(false, colorOs16))
        assertFalse(ColorOsSupportPolicy.autoDockControlsEnabled(false, colorOs17))
    }

    @Test
    fun 气泡贴边浮层在ColorOS15与16与17都可用而非ColorOS走全局禁用() {
        val colorOs15 = detect(35, *colorOs15Props)
        val colorOs16 = detect(36, *colorOs16Props)
        val colorOs17 = detect(37, *colorOs17Props)
        assertTrue("气泡贴边不属于系统浮标贴边，ColorOS 15 也补弹", ColorOsSupportPolicy.bubbleEdgePreviewActive(true, colorOs15))
        assertTrue(ColorOsSupportPolicy.bubbleEdgePreviewActive(true, colorOs16))
        assertTrue(ColorOsSupportPolicy.bubbleEdgePreviewActive(true, colorOs17))
        assertFalse(ColorOsSupportPolicy.bubbleEdgePreviewActive(false, colorOs15))
        assertFalse(ColorOsSupportPolicy.bubbleEdgePreviewActive(false, colorOs17))
        assertFalse(ColorOsSupportPolicy.bubbleEdgePreviewActive(true, detect(37, *nonColorOsAndroid17Props)))
    }

    @Test
    fun 滚动通知在ColorOS15与16与17都可用而非ColorOS走全局禁用() {
        for (props in listOf(colorOs15Props, colorOs16Props, colorOs17Props)) {
            val support = detect(17, *props)
            assertTrue(ColorOsSupportPolicy.statusScrollSupported(support))
            assertTrue(ColorOsSupportPolicy.statusScrollControlsEnabled(true, support))
            assertTrue(ColorOsSupportPolicy.statusScrollActive(true, support))
            assertFalse(ColorOsSupportPolicy.statusScrollVersionUnsupported(support))
            // 原有不可用状态（模块关闭等）仍优先。
            assertFalse(ColorOsSupportPolicy.statusScrollControlsEnabled(false, support))
            assertFalse(ColorOsSupportPolicy.statusScrollActive(false, support))
        }
        val nonColorOs = detect(37, *nonColorOsAndroid17Props)
        assertFalse(ColorOsSupportPolicy.statusScrollSupported(nonColorOs))
        assertFalse(ColorOsSupportPolicy.statusScrollControlsEnabled(true, nonColorOs))
        assertFalse(ColorOsSupportPolicy.statusScrollActive(true, nonColorOs))
    }

    @Test
    fun 单色图标仅在ColorOS17可用而15与16不可用() {
        val colorOs15 = detect(35, *colorOs15Props)
        val colorOs16 = detect(36, *colorOs16Props)
        val colorOs17 = detect(37, *colorOs17Props)
        assertFalse(ColorOsSupportPolicy.monoIconSupported(colorOs15))
        assertFalse(ColorOsSupportPolicy.monoIconSupported(colorOs16))
        assertTrue(ColorOsSupportPolicy.monoIconSupported(colorOs17))
        assertFalse(ColorOsSupportPolicy.monoIconControlsEnabled(true, colorOs15))
        assertFalse(ColorOsSupportPolicy.monoIconControlsEnabled(true, colorOs16))
        assertTrue(ColorOsSupportPolicy.monoIconControlsEnabled(true, colorOs17))
        assertFalse(ColorOsSupportPolicy.monoIconActive(true, colorOs15))
        assertFalse(ColorOsSupportPolicy.monoIconActive(true, colorOs16))
        assertTrue(ColorOsSupportPolicy.monoIconActive(true, colorOs17))
        // 原有不可用状态优先于版本门禁。
        assertFalse(ColorOsSupportPolicy.monoIconControlsEnabled(false, colorOs17))
        assertFalse(ColorOsSupportPolicy.monoIconActive(false, colorOs17))
        // 滚动通知单色样式旧配置在 15/16 回退跟随系统，17 保持原选择。
        assertEquals(
            StatusTickerIconMode.FollowSystem,
            ColorOsSupportPolicy.effectiveTickerIconMode(StatusTickerIconMode.Monochrome, colorOs15),
        )
        assertEquals(
            StatusTickerIconMode.FollowSystem,
            ColorOsSupportPolicy.effectiveTickerIconMode(StatusTickerIconMode.Monochrome, colorOs16),
        )
        assertEquals(
            StatusTickerIconMode.Monochrome,
            ColorOsSupportPolicy.effectiveTickerIconMode(StatusTickerIconMode.Monochrome, colorOs17),
        )
        assertEquals(
            StatusTickerIconMode.FollowSystem,
            ColorOsSupportPolicy.effectiveTickerIconMode(StatusTickerIconMode.FollowSystem, colorOs17),
        )
    }

    @Test
    fun 气泡通知在ColorOS15与16与17都可用而非ColorOS走全局禁用() {
        for (props in listOf(colorOs15Props, colorOs16Props, colorOs17Props)) {
            val support = detect(17, *props)
            assertTrue(ColorOsSupportPolicy.bubbleNotifySupported(support))
            assertTrue(ColorOsSupportPolicy.bubbleNotifyControlsEnabled(true, support))
            assertTrue(ColorOsSupportPolicy.bubbleNotifyActive(true, support))
            assertFalse(ColorOsSupportPolicy.bubbleNotifyVersionUnsupported(support))
            assertFalse(ColorOsSupportPolicy.bubbleNotifyControlsEnabled(false, support))
            assertFalse(ColorOsSupportPolicy.bubbleNotifyActive(false, support))
        }
        val nonColorOs = detect(37, *nonColorOsAndroid17Props)
        assertFalse(ColorOsSupportPolicy.bubbleNotifySupported(nonColorOs))
        assertTrue(ColorOsSupportPolicy.bubbleNotifyVersionUnsupported(nonColorOs))
        assertFalse(ColorOsSupportPolicy.bubbleNotifyControlsEnabled(true, nonColorOs))
        assertFalse(ColorOsSupportPolicy.bubbleNotifyActive(true, nonColorOs))
    }

    @Test
    fun 非ColorOS全局禁用所有选项而ColorOS各版本不全局禁用() {
        val nonColorOs = detect(37, *nonColorOsAndroid17Props)
        assertTrue("非 ColorOS 全部选项置灰禁用", ColorOsSupportPolicy.allOptionsDisabled(nonColorOs))

        val colorOs17 = detect(37, *colorOs17Props)
        val colorOs16 = detect(36, *colorOs16Props)
        val colorOs15 = detect(35, *colorOs15Props)
        assertFalse("ColorOS 17 不全局禁用", ColorOsSupportPolicy.allOptionsDisabled(colorOs17))
        assertFalse("ColorOS 16 不全局禁用", ColorOsSupportPolicy.allOptionsDisabled(colorOs16))
        assertFalse("ColorOS 15 不全局禁用", ColorOsSupportPolicy.allOptionsDisabled(colorOs15))
    }

    @Test
    fun 原有不可用状态优先于版本门禁() {
        val support = detect(37, *colorOs17Props)
        assertFalse(ColorOsSupportPolicy.predictiveBackControlsEnabled(false, support))
        assertFalse(ColorOsSupportPolicy.floatHandleWhiteBarControlsEnabled(false, support))
        assertFalse(ColorOsSupportPolicy.floatHandleWhiteBarAlphaControlsEnabled(false, true, support))
    }

    @Test
    fun 白条关闭时透明滑条即使版本支持也置灰() {
        val support = detect(37, *colorOs17Props)
        assertTrue(ColorOsSupportPolicy.floatHandleWhiteBarControlsEnabled(true, support))
        assertFalse(ColorOsSupportPolicy.floatHandleWhiteBarAlphaControlsEnabled(true, false, support))
    }
}

// ==== 来源：platform/coloros/ColorOsTaskImeBoundsAccessTest.kt ====
class ColorOsTaskImeBoundsAccessTest {
    @Test
    fun `每次读取都取任务当下的输入法边界`() {
        val firstExtension = ImeTaskExtension(ImeBounds())
        val secondExtension = ImeTaskExtension(ImeBounds())
        val access = access()

        assertSame(firstExtension.bounds, access.get(taskWith(firstExtension)))
        assertSame(secondExtension.bounds, access.get(taskWith(secondExtension)))

        firstExtension.bounds = ImeBounds()
        assertSame(firstExtension.bounds, access.get(taskWith(firstExtension)))

        firstExtension.bounds = null
        assertNull(access.get(taskWith(firstExtension)))
    }

    @Test
    fun `缺失包装或扩展时不会残留上一次结果`() {
        val access = access()
        assertNull(access.get(Task(null)))
        assertNull(access.get(Task(TaskWrapperImpl(null))))
    }

    @Test
    fun `原访问器的失败按原样抛出`() {
        val failure = IllegalStateException("IME bounds unavailable")
        val access = access()
        try {
            access.get(taskWith(ImeTaskExtension(null, failure)))
            throw AssertionError("expected accessor failure")
        } catch (thrown: IllegalStateException) {
            assertSame(failure, thrown)
        }
    }

    @Test(expected = NoSuchMethodException::class)
    fun `边界类型不符时在安装钩子前就拒绝`() {
        ColorOsTaskImeBoundsAccess(
            Task::class.java,
            ImeTaskExtension::class.java,
            String::class.java,
        )
    }

    private fun access() = ColorOsTaskImeBoundsAccess(
        Task::class.java,
        ImeTaskExtension::class.java,
        ImeBounds::class.java,
    )

    private fun taskWith(extension: TaskExtension) = Task(TaskWrapperImpl(extension))

    private class ImeBounds

    private interface TaskExtension

    private class ImeTaskExtension(
        var bounds: ImeBounds?,
        private val failure: RuntimeException? = null,
    ) : TaskExtension {
        @Suppress("unused")
        fun getFlexibleTaskPosAfterIme(): ImeBounds? {
            failure?.let { throw it }
            return bounds
        }
    }

    private interface TaskWrapper {
        fun getExtImpl(): TaskExtension?
    }

    private class TaskWrapperImpl(private val extension: TaskExtension?) : TaskWrapper {
        override fun getExtImpl(): TaskExtension? = extension
    }

    private class Task(private val wrapper: TaskWrapper?) {
        @Suppress("unused")
        fun getWrapper(): TaskWrapper? = wrapper
    }
}
