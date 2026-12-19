package io.github.hoerire.free.logic

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import io.github.hoerire.free.logic.settings.ScopeRestartBlock
import io.github.hoerire.free.logic.settings.ScopeRestartReadiness
import io.github.hoerire.free.logic.settings.ScopeRestartPolicy

class ScopeRestartPolicyTest {
    private fun readiness(
        serviceAvailable: Boolean = true,
        moduleEnabled: Boolean = true,
        scopes: Collection<String> = listOf("com.android.systemui", "com.coloros.smartsidebar"),
        requestInFlight: Boolean = false,
    ): ScopeRestartReadiness =
        ScopeRestartPolicy.evaluate(
            serviceAvailable = serviceAvailable,
            moduleEnabled = moduleEnabled,
            scopes = scopes,
            requestInFlight = requestInFlight,
        )

    @Test
    fun restartableScopesIncludeLauncherAndExcludeSystemServer() {
        val scopes =
            listOf(
                "system",
                "android",
                "system_server",
                "io.github.hoerire.free",
                "com.android.systemui",
                "com.android.launcher",
                "com.coloros.smartsidebar",
                "com.oplus.pscanvas",
                "com.android.systemui",
                " ",
                "com.example.custom",
            )
        val result = ScopeRestartPolicy.restartableScopes(scopes)
        assertEquals(
            listOf(
                "com.android.launcher",
                "com.android.systemui",
                "com.coloros.smartsidebar",
                "com.example.custom",
                "com.oplus.pscanvas",
            ),
            result,
        )
        assertTrue(result.contains("com.android.launcher"))
        assertFalse(result.contains("system"))
        assertFalse(result.contains("android"))
        assertFalse(result.contains("system_server"))
    }

    @Test
    fun launcherTargetsAreIdentifiedSemanticallyForFallback() {
        val scopes =
            listOf(
                "system",
                "com.android.systemui",
                "com.coloros.smartsidebar",
                "com.android.launcher",
                "com.android.launcher3",
                "com.oplus.launcher",
                "com.example.myhome",
            )
        val launchers =
            ScopeRestartPolicy.launcherScopes(
                scopes,
                homePackages = setOf("com.example.myhome"),
            )
        assertEquals(
            setOf(
                "com.android.launcher",
                "com.android.launcher3",
                "com.oplus.launcher",
                "com.example.myhome",
            ),
            launchers,
        )
        assertTrue(ScopeRestartPolicy.isHomeOrLauncher("com.android.launcher"))
        assertTrue(ScopeRestartPolicy.isHomeOrLauncher("com.android.launcher3"))
        assertTrue(ScopeRestartPolicy.isHomeOrLauncher("com.oplus.launcher"))
        assertTrue(
            ScopeRestartPolicy.isHomeOrLauncher(
                "com.example.myhome",
                homePackages = setOf("com.example.myhome"),
            ),
        )
        assertFalse(ScopeRestartPolicy.isHomeOrLauncher("com.android.systemui"))
        assertFalse(ScopeRestartPolicy.isHomeOrLauncher("com.oplus.pscanvas"))
    }

    @Test
    fun launcherStaysTargetWhenMissingFromRunningScopeSnapshot() {
        // 旧版桌面进程可能早于模块/框架服务启动，LSPosed 的 runningTargets 里没有它；
        // 桌面仍必须进入重启目标，才能触发旧版无 hook 的辅助重启路径。
        val scopes =
            listOf(
                "system",
                "com.android.launcher",
                "com.android.systemui",
                "com.coloros.smartsidebar",
                "com.oplus.pscanvas",
            )
        val running =
            setOf("com.android.systemui", "com.coloros.smartsidebar", "com.oplus.pscanvas")
        val targets =
            ScopeRestartPolicy.restartTargets(
                scopes = scopes,
                runningScopes = running,
                homePackages = setOf("com.android.launcher"),
            )
        assertEquals(
            listOf(
                "com.android.launcher",
                "com.android.systemui",
                "com.coloros.smartsidebar",
                "com.oplus.pscanvas",
            ),
            targets,
        )
        assertFalse(targets.contains("system"))
    }

    @Test
    fun restartTargetsStillSkipNonRunningNonLauncherScopes() {
        val scopes =
            listOf(
                "com.android.launcher",
                "com.android.systemui",
                "com.coloros.smartsidebar",
                "com.oplus.pscanvas",
            )
        val targets =
            ScopeRestartPolicy.restartTargets(
                scopes = scopes,
                runningScopes = setOf("com.android.launcher", "com.android.systemui"),
                homePackages = setOf("com.android.launcher"),
            )
        assertEquals(listOf("com.android.launcher", "com.android.systemui"), targets)
    }

    @Test
    fun restartTargetsFallBackToAllWhenRunningSnapshotEmpty() {
        val scopes =
            listOf(
                "system",
                "android",
                "com.android.launcher",
                "com.android.systemui",
                "com.coloros.smartsidebar",
            )
        val targets =
            ScopeRestartPolicy.restartTargets(
                scopes = scopes,
                runningScopes = emptySet(),
                homePackages = emptySet(),
            )
        assertEquals(
            listOf(
                "com.android.launcher",
                "com.android.systemui",
                "com.coloros.smartsidebar",
            ),
            targets,
        )
    }

    @Test
    fun restartTargetsFallBackToAllWhenRunningSnapshotMatchesNoScope() {
        val scopes = listOf("com.android.launcher", "com.android.systemui")
        val targets =
            ScopeRestartPolicy.restartTargets(
                scopes = scopes,
                runningScopes = setOf("com.example.stale"),
                homePackages = emptySet(),
            )
        assertEquals(listOf("com.android.launcher", "com.android.systemui"), targets)
    }

    @Test
    fun customHomePackageAlwaysTargeted() {
        val scopes =
            listOf("com.example.myhome", "com.android.systemui", "com.coloros.smartsidebar")
        val targets =
            ScopeRestartPolicy.restartTargets(
                scopes = scopes,
                runningScopes = setOf("com.android.systemui", "com.coloros.smartsidebar"),
                homePackages = setOf("com.example.myhome"),
            )
        assertEquals(
            listOf("com.android.systemui", "com.coloros.smartsidebar", "com.example.myhome"),
            targets,
        )
    }

    @Test
    fun systemServerStillHardExcluded() {
        val result =
            ScopeRestartPolicy.restartableScopes(
                listOf("system", "android", "system_server", "com.android.systemui"),
            )
        assertEquals(listOf("com.android.systemui"), result)
        val state =
            ScopeRestartPolicy.evaluate(
                serviceAvailable = true,
                moduleEnabled = true,
                scopes = listOf("system", "android", "system_server"),
                requestInFlight = false,
            )
        assertFalse(state.canRestart)
        assertEquals(ScopeRestartBlock.NoScopes, state.block)
    }

    @Test
    fun successRequiresLauncherConfirmedToo() {
        val scopes =
            listOf(
                "system",
                "com.android.launcher",
                "com.android.systemui",
                "com.coloros.smartsidebar",
            )
        val targets = ScopeRestartPolicy.restartableScopes(scopes)
        assertEquals(
            listOf(
                "com.android.launcher",
                "com.android.systemui",
                "com.coloros.smartsidebar",
            ),
            targets,
        )
        // SystemUI + Sidebar 成功、Launcher 未确认时不能算全部成功。
        assertFalse(ScopeRestartPolicy.isAllRestarted(completed = 2, total = targets.size))
        assertTrue(ScopeRestartPolicy.isAllRestarted(completed = 3, total = targets.size))
        assertFalse(ScopeRestartPolicy.isAllRestarted(completed = 0, total = 0))
    }

    @Test
    fun readyWithoutRequiringSystemServerConnected() {
        // 模块更新后 system_server 还是旧版也允许重启作用域（只要求服务可用/模块启用/有作用域）。
        val ready = readiness()
        assertTrue(ready.canRestart)
        assertNull(ready.block)
    }

    @Test
    fun frameworkServiceUnavailableBlocks() {
        val state = readiness(serviceAvailable = false)
        assertFalse(state.canRestart)
        assertEquals(ScopeRestartBlock.FrameworkUnavailable, state.block)
    }

    @Test
    fun moduleDisabledBlocks() {
        val state = readiness(moduleEnabled = false)
        assertFalse(state.canRestart)
        assertEquals(ScopeRestartBlock.ModuleDisabled, state.block)
    }

    @Test
    fun systemServerOnlyScopeMeansNoScopes() {
        val state = readiness(scopes = listOf("system", "android"))
        assertFalse(state.canRestart)
        assertEquals(ScopeRestartBlock.NoScopes, state.block)
    }

    @Test
    fun requestInFlightBlocks() {
        val state = readiness(requestInFlight = true)
        assertFalse(state.canRestart)
        assertEquals(ScopeRestartBlock.RequestInFlight, state.block)
    }

    @Test
    fun restartRequiresExplicitConfirmation() {
        val ready = readiness()
        assertFalse(ScopeRestartPolicy.acceptsRestart(confirmed = false, readiness = ready))
        assertTrue(ScopeRestartPolicy.acceptsRestart(confirmed = true, readiness = ready))
    }

    @Test
    fun confirmationCannotBypassGate() {
        val blocked = readiness(moduleEnabled = false)
        assertFalse(ScopeRestartPolicy.acceptsRestart(confirmed = true, readiness = blocked))
    }

    @Test
    fun trustedSenderRequiresMatchingPackageAndPositiveUid() {
        assertTrue(
            ScopeRestartPolicy.isTrustedSender(
                senderUid = 10123,
                packagesForUid = listOf("io.github.hoerire.free"),
                expectedPackage = "io.github.hoerire.free",
            ),
        )
        assertFalse(
            ScopeRestartPolicy.isTrustedSender(
                senderUid = 10123,
                packagesForUid = listOf("com.example.other"),
                expectedPackage = "io.github.hoerire.free",
            ),
        )
        assertFalse(
            ScopeRestartPolicy.isTrustedSender(
                senderUid = -1,
                packagesForUid = listOf("io.github.hoerire.free"),
                expectedPackage = "io.github.hoerire.free",
            ),
        )
        assertFalse(
            ScopeRestartPolicy.isTrustedSender(
                senderUid = 0,
                packagesForUid = listOf("io.github.hoerire.free"),
                expectedPackage = "io.github.hoerire.free",
            ),
        )
        assertFalse(
            ScopeRestartPolicy.isTrustedSender(
                senderUid = 10123,
                packagesForUid = null,
                expectedPackage = "io.github.hoerire.free",
            ),
        )
    }

    @Test
    fun restartCompletedOnlyWhenPidChanges() {
        assertTrue(ScopeRestartPolicy.isRestartCompleted(2119, 4321))
        assertFalse(ScopeRestartPolicy.isRestartCompleted(2119, 2119))
        assertFalse(ScopeRestartPolicy.isRestartCompleted(-1, 4321))
        assertFalse(ScopeRestartPolicy.isRestartCompleted(2119, -1))
    }

    @Test
    fun newProcessDetectionForMultiProcessScopes() {
        assertTrue(ScopeRestartPolicy.isNewProcess(setOf(100, 200), 300))
        assertFalse(ScopeRestartPolicy.isNewProcess(setOf(100, 200), 200))
        assertFalse(ScopeRestartPolicy.isNewProcess(emptySet(), 300))
        assertFalse(ScopeRestartPolicy.isNewProcess(setOf(100), -1))
    }
}
