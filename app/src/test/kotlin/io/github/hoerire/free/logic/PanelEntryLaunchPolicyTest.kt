package io.github.hoerire.free.logic

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import io.github.hoerire.free.logic.sidebar.PanelEntryLaunchPolicy

class PanelEntryLaunchPolicyTest {
    @Test
    fun detectsLegacyEntryLayoutStructurally() {
        assertTrue(
            PanelEntryLaunchPolicy.usesLegacyEntryLayout(
                mapOf(
                    "alias" to "mAlias",
                    "pkg" to "mPkg",
                    "activity" to "mActivity",
                    "isCloned" to "mIsCloned",
                ),
            ),
        )
        assertFalse(
            PanelEntryLaunchPolicy.usesLegacyEntryLayout(
                mapOf(
                    "alias" to "a",
                    "pkg" to "p",
                    "activity" to "q",
                    "mutiUserId" to "A",
                ),
            ),
        )
        assertFalse(PanelEntryLaunchPolicy.usesLegacyEntryLayout(emptyMap()))
    }

    @Test
    fun legacyAppsLaunchSelfButToolsClonesAndModernStayHost() {
        assertTrue(PanelEntryLaunchPolicy.shouldLaunchSelf(true, isTool = false, isClone = false, hasEntry = true))
        assertFalse(PanelEntryLaunchPolicy.shouldLaunchSelf(true, isTool = true, isClone = false, hasEntry = true))
        assertFalse(PanelEntryLaunchPolicy.shouldLaunchSelf(true, isTool = false, isClone = true, hasEntry = true))
        assertFalse(PanelEntryLaunchPolicy.shouldLaunchSelf(true, isTool = false, isClone = false, hasEntry = false))
        assertFalse(PanelEntryLaunchPolicy.shouldLaunchSelf(false, isTool = false, isClone = false, hasEntry = true))
    }
}
