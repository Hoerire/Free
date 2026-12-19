package io.github.hoerire.free.logic

import org.junit.Assert.assertEquals
import org.junit.Test
import io.github.hoerire.free.logic.settings.FrameworkConnectionPushTargets

/** 推送目标：静态兜底在前，其后是模块作用域与运行中的作用域包；伪条目与空白条目不参与。 */
class FrameworkConnectionPushTargetsTest {
    private val fallback =
        listOf(
            "android",
            "com.android.launcher",
            "com.android.launcher3",
            "com.oplus.launcher",
            "com.oplus.ohome",
            "com.android.systemui",
            "com.coloros.smartsidebar",
            "com.oplus.pscanvas",
            "com.android.providers.media.module",
            "com.android.providers.media",
        )

    @Test
    fun fallbackTargetsCoverEveryKnownScopePackage() {
        val selected = FrameworkConnectionPushTargets.select(moduleScopes = emptySet(), runningScopePackages = emptySet())

        assertEquals(fallback, selected.toList())
    }

    @Test
    fun scopePackagesFollowTheFallbackTargetsInOrder() {
        val selected =
            FrameworkConnectionPushTargets.select(
                moduleScopes = setOf("com.example.scope", "com.android.systemui"),
                runningScopePackages = setOf("com.example.running"),
            )

        assertEquals(fallback + listOf("com.example.scope", "com.example.running"), selected.toList())
    }

    @Test
    fun pseudoEntriesAndBlankEntriesAreSkipped() {
        val selected =
            FrameworkConnectionPushTargets.select(
                moduleScopes = setOf("system", "system_server", "", "   "),
                runningScopePackages = setOf("system", "com.example.running"),
            )

        assertEquals(fallback + listOf("com.example.running"), selected.toList())
    }

    @Test
    fun runningPackagesAlreadyCoveredByScopeAreNotRepeated() {
        val selected =
            FrameworkConnectionPushTargets.select(
                moduleScopes = setOf("com.example.both"),
                runningScopePackages = setOf("com.example.both"),
            )

        assertEquals(fallback + listOf("com.example.both"), selected.toList())
    }
}
