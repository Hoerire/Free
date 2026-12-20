package io.github.hoerire.free.logic.settings

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import io.github.hoerire.free.config.ModuleSettingsSnapshot
import io.github.hoerire.free.config.PinnedTarget
import io.github.hoerire.free.config.RadialGroup
import io.github.hoerire.free.config.ZoomScenario
import io.github.hoerire.free.logic.settings.FrameworkConnectionPushTargets
import io.github.hoerire.free.logic.settings.FrameworkConnectionSettingsMerge
import io.github.hoerire.free.logic.settings.FrameworkConnectionWriteGate
import io.github.hoerire.free.logic.settings.ScopeRestartBlock
import io.github.hoerire.free.logic.settings.ScopeRestartPolicy
import io.github.hoerire.free.logic.settings.ScopeRestartReadiness

// ==== 来源：logic/FrameworkConnectionPushTargetsTest.kt ====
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

// ==== 来源：logic/FrameworkConnectionSettingsMergeTest.kt ====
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

// ==== 来源：logic/FrameworkConnectionWriteGateTest.kt ====
/** 写入门禁：普通门禁放行的写入不再计算诊断模式放行；诊断模式只放行「关 → 开」那一次。 */
class FrameworkConnectionWriteGateTest {
    private var unlockEvaluated = false

    private fun permits(ordinaryGate: Boolean, unlock: Boolean): Boolean {
        unlockEvaluated = false
        return FrameworkConnectionWriteGate.permits(ordinaryGate) {
            unlockEvaluated = true
            unlock
        }
    }

    private fun diagnosticUnlock(
        nextVerboseLogEnabled: Boolean = true,
        verboseLogEnabled: Boolean = false,
        serviceAvailable: Boolean = true,
        scopesAllGranted: Boolean = true,
        isUpdating: Boolean = false,
        isRequestingScope: Boolean = false,
        systemSupported: Boolean = true,
    ): Boolean =
        FrameworkConnectionWriteGate.diagnosticUnlock(
            nextVerboseLogEnabled,
            verboseLogEnabled,
            serviceAvailable,
            scopesAllGranted,
            isUpdating,
            isRequestingScope,
            systemSupported,
        )

    @Test
    fun ordinaryGatePermitsWithoutEvaluatingDiagnosticUnlock() {
        assertTrue(permits(ordinaryGate = true, unlock = false))
        assertFalse(unlockEvaluated)
    }

    @Test
    fun closedOrdinaryGateReliesOnDiagnosticUnlock() {
        assertTrue(permits(ordinaryGate = false, unlock = true))
        assertTrue(unlockEvaluated)
    }

    @Test
    fun closedOrdinaryGateWithoutDiagnosticUnlockRejectsTheWrite() {
        assertFalse(permits(ordinaryGate = false, unlock = false))
        assertTrue(unlockEvaluated)
    }

    @Test
    fun turningDiagnosticModeOnIsUnlockedWhileWaitingForInjection() {
        assertTrue(diagnosticUnlock())
    }

    @Test
    fun writeThatLeavesDiagnosticModeOffIsNotAnUnlock() {
        assertFalse(diagnosticUnlock(nextVerboseLogEnabled = false))
    }

    @Test
    fun diagnosticModeAlreadyOnIsNotAnUnlock() {
        assertFalse(diagnosticUnlock(verboseLogEnabled = true))
    }

    @Test
    fun missingFrameworkServiceBlocksTheUnlock() {
        assertFalse(diagnosticUnlock(serviceAvailable = false))
    }

    @Test
    fun missingScopeBlocksTheUnlock() {
        assertFalse(diagnosticUnlock(scopesAllGranted = false))
    }

    @Test
    fun writeInProgressBlocksTheUnlock() {
        assertFalse(diagnosticUnlock(isUpdating = true))
    }

    @Test
    fun pendingScopeReplyBlocksTheUnlock() {
        assertFalse(diagnosticUnlock(isRequestingScope = true))
    }

    @Test
    fun unsupportedSystemBlocksTheUnlock() {
        assertFalse(diagnosticUnlock(systemSupported = false))
    }
}

// ==== 来源：logic/ScopeRestartPolicyTest.kt ====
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
