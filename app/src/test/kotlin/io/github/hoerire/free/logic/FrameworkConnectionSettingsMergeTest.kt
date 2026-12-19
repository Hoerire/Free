package io.github.hoerire.free.logic

import io.github.hoerire.free.config.ModuleSettingsSnapshot
import io.github.hoerire.free.config.PinnedTarget
import io.github.hoerire.free.config.RadialGroup
import io.github.hoerire.free.config.ZoomScenario
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import io.github.hoerire.free.logic.settings.FrameworkConnectionSettingsMerge

/** 写入前的内容合并与版本号维护，以及各设置项提交内容的规整。 */
class FrameworkConnectionSettingsMergeTest {
    private val current = ModuleSettingsSnapshot(revision = 7)

    @Test
    fun unchangedContentIsNotWritten() {
        assertNull(FrameworkConnectionSettingsMerge.merge(current) { it })
    }

    @Test
    fun revisionAloneIsNotAContentChange() {
        assertNull(FrameworkConnectionSettingsMerge.merge(current) { it.copy(revision = it.revision + 100) })
    }

    @Test
    fun changedContentIsWrittenWithRevisionRaisedByOne() {
        val merged =
            FrameworkConnectionSettingsMerge.merge(current) { it.copy(enabled = true, revision = 999) }

        assertEquals(ModuleSettingsSnapshot(enabled = true, revision = 8), merged)
    }

    @Test
    fun mergeAppliesTheChangeToTheCurrentSnapshot() {
        val base = ModuleSettingsSnapshot(enabled = true, cornerTriggerRangeDp = 20, revision = 1)

        val merged = FrameworkConnectionSettingsMerge.merge(base) { it.copy(cornerTriggerRangeDp = 30) }

        assertEquals(base.copy(cornerTriggerRangeDp = 30, revision = 2), merged)
    }

    @Test
    fun bothCornersSubmittedOffAreStoredAsBothOn() {
        val merged = FrameworkConnectionSettingsMerge.cornerSides(current, leftEnabled = false, rightEnabled = false)

        assertTrue(merged.leftCornerEnabled)
        assertTrue(merged.rightCornerEnabled)
    }

    @Test
    fun singleCornerOffKeepsTheOtherCornerOn() {
        val leftOnly = FrameworkConnectionSettingsMerge.cornerSides(current, true, false)
        val rightOnly = FrameworkConnectionSettingsMerge.cornerSides(current, false, true)

        assertTrue(leftOnly.leftCornerEnabled)
        assertFalse(leftOnly.rightCornerEnabled)
        assertFalse(rightOnly.leftCornerEnabled)
        assertTrue(rightOnly.rightCornerEnabled)
    }

    @Test
    fun cornerSidesKeepEveryOtherField() {
        val base = ModuleSettingsSnapshot(enabled = true, radialKeepOpen = true, revision = 4)

        val merged = FrameworkConnectionSettingsMerge.cornerSides(base, leftEnabled = true, rightEnabled = false)

        assertEquals(base.copy(leftCornerEnabled = true, rightCornerEnabled = false), merged)
    }

    @Test
    fun hiddenStatusIconKeysAreTrimmedAndDeduplicatedInOrder() {
        val merged =
            FrameworkConnectionSettingsMerge.hiddenStatusIcons(
                current,
                listOf(" wifi ", "wifi", "bt", " bt"),
            )

        assertEquals(listOf("wifi", "bt"), merged.hiddenStatusIcons)
    }

    @Test
    fun packageListsDropInvalidAndDuplicateEntries() {
        val decoded =
            FrameworkConnectionSettingsMerge.decodePackageList(
                listOf(" com.example.a ", "com.example.a", "not a package", "", "com.example.b"),
            )

        assertEquals(listOf("com.example.a", "com.example.b"), decoded)
    }

    @Test
    fun statusScrollExcludedKeepsOnlyWellFormedKeys() {
        val excluded =
            FrameworkConnectionSettingsMerge.statusScrollExcluded(
                listOf("com.example.a", "com.example.b#10", "bad key", "com.example.a"),
            )

        assertEquals(listOf("com.example.a", "com.example.b#10"), excluded)
    }

    @Test
    fun zoomSceneExcludedOnlyReplacesTheSubmittedScenario() {
        val base =
            ModuleSettingsSnapshot(
                zoomSceneExcluded =
                    mapOf(ZoomScenario.Notice to listOf("com.example.old"), ZoomScenario.HeadsUp to listOf("com.example.keep")),
            )

        val merged =
            FrameworkConnectionSettingsMerge.zoomSceneExcluded(base, ZoomScenario.Notice, listOf("com.example.new"))

        assertEquals(
            mapOf(ZoomScenario.Notice to listOf("com.example.new"), ZoomScenario.HeadsUp to listOf("com.example.keep")),
            merged.zoomSceneExcluded,
        )
        assertEquals(base, merged.copy(zoomSceneExcluded = base.zoomSceneExcluded))
    }

    @Test
    fun emptyZoomSceneListRemovesTheScenarioEntry() {
        val base = ModuleSettingsSnapshot(zoomSceneExcluded = mapOf(ZoomScenario.Notice to listOf("com.example.a")))

        val merged = FrameworkConnectionSettingsMerge.zoomSceneExcluded(base, ZoomScenario.Notice, emptyList())

        assertEquals(emptyMap<ZoomScenario, List<String>>(), merged.zoomSceneExcluded)
    }

    @Test
    fun pinnedTargetsCannotAppearInBothGroups() {
        val appA = PinnedTarget.App("com.example.a", "com.example.a.Main")
        val appB = PinnedTarget.App("com.example.b", "com.example.b.Main")
        val appC = PinnedTarget.App("com.example.c", "com.example.c.Main")
        val base = ModuleSettingsSnapshot(pinnedTargets = listOf(appA), alternatePinnedTargets = listOf(appB))

        val primary = FrameworkConnectionSettingsMerge.pinnedTargets(base, RadialGroup.Primary, listOf(appB, appC))
        val alternate = FrameworkConnectionSettingsMerge.pinnedTargets(base, RadialGroup.Alternate, listOf(appA, appB, appB))

        assertEquals(listOf(appC), primary.pinnedTargets)
        assertTrue(primary.pinsSaved)
        assertEquals(listOf(appB), primary.alternatePinnedTargets)
        assertEquals(listOf(appB), alternate.alternatePinnedTargets)
        assertEquals(listOf(appA), alternate.pinnedTargets)
        assertFalse(alternate.pinsSaved)
    }

    @Test
    fun pinnedTargetsAreNormalizedBeforeSaving() {
        val app = PinnedTarget.App("com.example.a", ".Main")

        val merged =
            FrameworkConnectionSettingsMerge.pinnedTargets(current, RadialGroup.Primary, listOf(app, app))

        assertEquals(listOf(PinnedTarget.App("com.example.a", "com.example.a.Main")), merged.pinnedTargets)
    }
}
