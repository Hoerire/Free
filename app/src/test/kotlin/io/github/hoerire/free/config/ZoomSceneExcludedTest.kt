package io.github.hoerire.free.config

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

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
