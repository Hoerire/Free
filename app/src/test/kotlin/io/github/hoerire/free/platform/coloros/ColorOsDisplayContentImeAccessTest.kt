package io.github.hoerire.free.platform.coloros

import org.junit.Assert.assertSame
import org.junit.Test
import io.github.hoerire.free.platform.coloros.core.ColorOsDisplayContentImeAccess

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
