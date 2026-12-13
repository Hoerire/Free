package io.github.hoerire.free.platform.coloros

import org.junit.Assert.assertSame
import org.junit.Test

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

    private class WindowStateStub

    private class GetterDisplayContent(private val window: WindowStateStub) {
        @Suppress("unused")
        private fun getImeWindow(): WindowStateStub = window
    }

    private class FieldDisplayContent(
        @Suppress("unused") private val mInputMethodWindow: WindowStateStub,
    )
}
