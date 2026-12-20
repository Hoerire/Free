package io.github.hoerire.free.config

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

// ==== 来源：config/BackdropLevelTest.kt ====
/** 背景滑条的两个方向互斥：负值只压暗，正值只模糊，0 两侧都不动。 */
class BackdropLevelTest {
    @Test
    fun middleKeepsBackdropUntouched() {
        assertEquals(0f, ModulePreferences.backdropShadeAlpha(0), 0f)
        assertEquals(0, ModulePreferences.backdropBlurDp(0))
    }

    @Test
    fun negativeSideIsShadeOnly() {
        assertEquals(0.4f, ModulePreferences.backdropShadeAlpha(-40), 0.0001f)
        assertEquals(1f, ModulePreferences.backdropShadeAlpha(-100), 0f)
        assertEquals(0, ModulePreferences.backdropBlurDp(-100))
    }

    @Test
    fun positiveSideIsBlurOnly() {
        assertEquals(0f, ModulePreferences.backdropShadeAlpha(50), 0f)
        assertEquals(50, ModulePreferences.backdropBlurDp(50))
        assertEquals(ModulePreferences.MAX_RADIAL_BLUR_DP, ModulePreferences.backdropBlurDp(100))
    }

    @Test
    fun outOfRangeValuesAreClamped() {
        assertEquals(1f, ModulePreferences.backdropShadeAlpha(-400), 0f)
        assertEquals(ModulePreferences.MAX_RADIAL_BLUR_DP, ModulePreferences.backdropBlurDp(400))
    }
}

// ==== 来源：config/ZoomSceneExcludedTest.kt ====
class ZoomSceneExcludedTest {
    @Test
    fun codecRoundTripsByScenario() {
        val source =
            mapOf(
                ZoomScenario.Notice to listOf("com.example.chat", "com.example.mail"),
                ZoomScenario.Clipboard to listOf("com.example.browser"),
            )

        val decoded =
            ModulePreferences.decodeZoomSceneExcluded(
                ModulePreferences.encodeZoomSceneExcluded(source),
            )

        assertEquals(source, decoded)
    }

    @Test
    fun decoderIgnoresUnknownScenarioAndInvalidPackage() {
        val decoded =
            ModulePreferences.decodeZoomSceneExcluded(
                "notice:com.example.chat\n" +
                    "unknown:com.example.other\n" +
                    "notice:not-a-package\n" +
                    "heads_up:com.example.mail",
            )

        assertEquals(
            mapOf(
                ZoomScenario.Notice to listOf("com.example.chat"),
                ZoomScenario.HeadsUp to listOf("com.example.mail"),
            ),
            decoded,
        )
    }

    @Test
    fun snapshotChecksOnlyMatchingScenario() {
        val snapshot =
            ModuleSettingsSnapshot(
                zoomSceneExcluded =
                    mapOf(
                        ZoomScenario.Notice to listOf("com.example.chat"),
                    ),
            )

        assertTrue(snapshot.isZoomSceneExcluded(ZoomScenario.Notice, "com.example.chat"))
        assertFalse(snapshot.isZoomSceneExcluded(ZoomScenario.HeadsUp, "com.example.chat"))
        assertFalse(snapshot.isZoomSceneExcluded(ZoomScenario.Notice, null))
    }

    @Test
    fun defaultIsEmpty() {
        assertTrue(ModuleSettingsSnapshot().zoomSceneExcluded.isEmpty())
    }
}
