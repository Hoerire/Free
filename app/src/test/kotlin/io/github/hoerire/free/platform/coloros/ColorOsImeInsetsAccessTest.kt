package io.github.hoerire.free.platform.coloros

import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import io.github.hoerire.free.platform.coloros.core.ColorOsImeInsetsAccess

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
