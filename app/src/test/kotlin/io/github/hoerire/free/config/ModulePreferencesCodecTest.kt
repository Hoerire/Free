package io.github.hoerire.free.config

import org.junit.Assert.assertEquals
import org.junit.Test

/** 名单编解码的边界：空输入、非法条目、重复项、条数上限、固定输出顺序与往返一致。 */
class ModulePreferencesCodecTest {
    @Test
    fun nullAndBlankInputDecodeToEmptyAndEmptyInputEncodesToEmptyString() {
        assertEquals(emptyList<String>(), ModulePreferences.decodePackages(null))
        assertEquals(emptyList<String>(), ModulePreferences.decodePackages(" \n\n"))
        assertEquals(emptyList<String>(), ModulePreferences.decodeBubbleKeys(null))
        assertEquals(emptyList<String>(), ModulePreferences.decodeStatusIcons(null))
        assertEquals(
            emptyMap<ZoomScenario, List<String>>(),
            ModulePreferences.decodeZoomSceneExcluded(null),
        )
        assertEquals("", ModulePreferences.encodePackages(emptyList()))
        assertEquals("", ModulePreferences.encodeBubbleKeys(emptyList()))
        assertEquals("", ModulePreferences.encodeStatusIcons(emptyList()))
        assertEquals("", ModulePreferences.encodeZoomSceneExcluded(emptyMap()))
    }

    @Test
    fun packageListsKeepWellFormedNamesOnceInFirstSeenOrder() {
        val raw =
            " com.example.b \n" +
                "not-a-package\n" +
                "com\n" +
                "com.example.a\n" +
                "Com.Example_1\n" +
                "1com.example\n" +
                "com.1example\n" +
                "com..example\n" +
                "com.example.b"

        assertEquals(
            listOf("com.example.b", "com.example.a", "Com.Example_1"),
            ModulePreferences.decodePackages(raw),
        )
    }

    @Test
    fun packageListsRoundTrip() {
        val packages = listOf("com.example.a", "com.example.b", "org.example.c")

        assertEquals(
            packages,
            ModulePreferences.decodePackages(ModulePreferences.encodePackages(packages)),
        )
        assertEquals(
            "com.example.a\ncom.example.b",
            ModulePreferences.encodePackages(
                listOf("com.example.a", "bad", "com.example.b", "com.example.a"),
            ),
        )
    }

    @Test
    fun packageListsStopAtTwoHundredEntries() {
        val packages = (1..250).map { "com.example.app$it" }
        val encoded = ModulePreferences.encodePackages(packages)
        val decoded = ModulePreferences.decodePackages(packages.joinToString("\n"))

        assertEquals(200, decoded.size)
        assertEquals("com.example.app1", decoded.first())
        assertEquals("com.example.app200", decoded.last())
        assertEquals(decoded, ModulePreferences.decodePackages(encoded))
    }

    @Test
    fun bubbleKeysDistinguishMainAppFromClone() {
        val raw =
            "com.example.chat\n" +
                "com.example.chat#999\n" +
                "com.example.chat#999999\n" +
                "com.example.chat#0\n" +
                "com.example.chat#1000000\n" +
                "plain\n" +
                "com.example.chat\n"

        assertEquals(
            listOf("com.example.chat", "com.example.chat#999", "com.example.chat#999999"),
            ModulePreferences.decodeBubbleKeys(raw),
        )
    }

    @Test
    fun bubbleKeysRoundTripAndStopAtTwoHundredEntries() {
        val keys = (1..250).map { "com.example.app$it" } + "com.example.app1#999"
        val encoded = ModulePreferences.encodeBubbleKeys(keys)

        assertEquals(
            "com.example.app1#999",
            ModulePreferences.encodeBubbleKeys(listOf("com.example.app1#999")),
        )
        assertEquals(200, ModulePreferences.decodeBubbleKeys(encoded).size)
        assertEquals(keys.take(200), ModulePreferences.decodeBubbleKeys(encoded))
    }

    @Test
    fun statusIconsDropUnknownKeysAndDuplicates() {
        val signal = StatusIconOption.Signal.key
        val battery = StatusIconOption.Battery.key

        assertEquals(
            listOf(signal, battery),
            ModulePreferences.decodeStatusIcons(" $signal , $battery , unknown, $signal ,"),
        )
        assertEquals(
            "$battery,$signal",
            ModulePreferences.encodeStatusIcons(listOf(" $battery ", "unknown", battery, signal)),
        )
    }

    @Test
    fun zoomSceneExcludedEncodesInFixedScenarioOrder() {
        val excluded =
            mapOf(
                ZoomScenario.Clipboard to listOf("com.example.c"),
                ZoomScenario.Notice to listOf("com.example.a", "com.example.a"),
            )

        assertEquals(
            "notice:com.example.a\nclipboard:com.example.c",
            ModulePreferences.encodeZoomSceneExcluded(excluded),
        )
    }

    @Test
    fun zoomSceneExcludedDropsBrokenLinesAndCapsEachScenario() {
        val broken =
            ":com.example.a\n" +
                "notice\n" +
                "notice:\n" +
                "notice:com.example.a:b\n" +
                "\n" +
                "control_center:com.example.b"

        assertEquals(
            mapOf(ZoomScenario.ControlCenter to listOf("com.example.b")),
            ModulePreferences.decodeZoomSceneExcluded(broken),
        )

        val capped =
            (1..250).map { "notice:com.example.app$it" }.joinToString("\n") +
                "\nheads_up:com.example.keep"
        val decoded = ModulePreferences.decodeZoomSceneExcluded(capped)
        assertEquals(200, decoded.getValue(ZoomScenario.Notice).size)
        assertEquals("com.example.app200", decoded.getValue(ZoomScenario.Notice).last())
        assertEquals(listOf("com.example.keep"), decoded.getValue(ZoomScenario.HeadsUp))
    }
}
