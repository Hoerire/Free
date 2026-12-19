package io.github.hoerire.free.platform.coloros

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Test
import io.github.hoerire.free.platform.coloros.sidebar.ColorOsSystemUiApplicationTarget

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
