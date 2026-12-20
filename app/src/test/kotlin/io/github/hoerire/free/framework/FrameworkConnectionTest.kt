package io.github.hoerire.free.framework

import android.content.SharedPreferences
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import io.github.hoerire.free.config.ModulePreferences
import io.github.hoerire.free.config.ModuleSettingsSnapshot

// ==== 来源：framework/FrameworkConnectionPolicyTest.kt ====
class FrameworkConnectionPolicyTest {
    @Test
    fun systemServerLoadedCurrentModuleIsActive() {
        val targets = listOf(RunningTarget(uid = 1000, upToDate = true))
        assertTrue(FrameworkConnectionPolicy.isModuleActive(targets))
    }

    @Test
    fun noInjectedProcessIsNotActive() {
        assertFalse(FrameworkConnectionPolicy.isModuleActive(emptyList()))
    }

    @Test
    fun staleSystemServerIsNotActive() {
        val targets = listOf(RunningTarget(uid = 1000, upToDate = false))
        assertFalse(FrameworkConnectionPolicy.isModuleActive(targets))
    }

    @Test
    fun onlyAuxiliaryProcessesUpdatedIsNotActive() {
        val targets =
            listOf(
                RunningTarget(uid = 1000, upToDate = false),
                RunningTarget(uid = 10240, upToDate = true),
                RunningTarget(uid = 10230, upToDate = true),
            )
        assertFalse(FrameworkConnectionPolicy.isModuleActive(targets))
    }
}

// ==== 来源：framework/FrameworkConnectionRemotePreferencesTest.kt ====
/** 远程偏好读写：提交结果原样返回，框架服务调用失败折成失败，类型不符的存量值按默认值修复。 */
class FrameworkConnectionRemotePreferencesTest {
    @Test
    fun writeReturnsTheCommitResultOfTheRemotePreferences() {
        val prefs = MemoryPreferences()
        val settings = ModuleSettingsSnapshot(enabled = true, revision = 3)

        assertTrue(FrameworkConnectionRemotePreferences.write(prefs, settings))
        assertEquals(3, prefs.getInt(ModulePreferences.KEY_SETTINGS_REVISION, -1))
        assertTrue(prefs.getBoolean(ModulePreferences.KEY_MODULE_ENABLED, false))
    }

    @Test
    fun rejectedCommitIsReportedAsFailure() {
        assertFalse(FrameworkConnectionRemotePreferences.write(MemoryPreferences(commitResult = false), ModuleSettingsSnapshot()))
    }

    @Test
    fun failingRemoteCallIsReportedAsFailure() {
        val prefs = MemoryPreferences().apply { editFailure = IllegalStateException("remote call failed") }

        assertFalse(FrameworkConnectionRemotePreferences.write(prefs, ModuleSettingsSnapshot(enabled = true)))
        assertFalse(prefs.getBoolean(ModulePreferences.KEY_MODULE_ENABLED, false))
    }

    @Test
    fun readablePreferencesAreReturnedAsStored() {
        val prefs = MemoryPreferences()
        val settings = ModuleSettingsSnapshot(enabled = true, revision = 5)
        FrameworkConnectionRemotePreferences.write(prefs, settings)

        assertEquals(settings, FrameworkConnectionRemotePreferences.readOrRepair(prefs))
    }

    @Test
    fun unreadablePreferencesAreRepairedWithDefaults() {
        val prefs = MemoryPreferences(ModulePreferences.KEY_MODULE_ENABLED to "not a boolean")

        assertEquals(ModuleSettingsSnapshot(), FrameworkConnectionRemotePreferences.readOrRepair(prefs))
        assertTrue(prefs.contains(ModulePreferences.KEY_SETTINGS_REVISION))
    }

    @Test
    fun unreadablePreferencesStayFailedWhileTheRepairCannotBeWritten() {
        val prefs =
            MemoryPreferences(ModulePreferences.KEY_MODULE_ENABLED to "not a boolean", commitResult = false)

        assertNull(FrameworkConnectionRemotePreferences.readOrRepair(prefs))
    }
}

/**
 * 只用于单测的内存 SharedPreferences。
 *
 * 编辑先暂存，commit 时按 commitResult 决定是否落盘并返回结果；editFailure 用来模拟框架服务调用失败。
 */
private class MemoryPreferences(
    vararg seeded: Pair<String, Any>,
    private val commitResult: Boolean = true,
) : SharedPreferences {
    private val cells = LinkedHashMap<String, Any>().apply { putAll(seeded) }
    var editFailure: RuntimeException? = null

    override fun getAll(): Map<String, *> = cells.toMap()

    override fun getString(key: String, defValue: String?): String? = cells[key] as String? ?: defValue

    @Suppress("UNCHECKED_CAST")
    override fun getStringSet(key: String, defValues: Set<String>?): Set<String>? =
        cells[key] as Set<String>? ?: defValues

    override fun getInt(key: String, defValue: Int): Int = cells[key] as Int? ?: defValue

    override fun getLong(key: String, defValue: Long): Long = cells[key] as Long? ?: defValue

    override fun getFloat(key: String, defValue: Float): Float = cells[key] as Float? ?: defValue

    override fun getBoolean(key: String, defValue: Boolean): Boolean = cells[key] as Boolean? ?: defValue

    override fun contains(key: String): Boolean = cells.containsKey(key)

    override fun edit(): SharedPreferences.Editor {
        editFailure?.let { failure -> throw failure }
        return Batch()
    }

    override fun registerOnSharedPreferenceChangeListener(
        listener: SharedPreferences.OnSharedPreferenceChangeListener?,
    ) = Unit

    override fun unregisterOnSharedPreferenceChangeListener(
        listener: SharedPreferences.OnSharedPreferenceChangeListener?,
    ) = Unit

    private inner class Batch : SharedPreferences.Editor {
        private val pending = LinkedHashMap<String, Any>()
        private val dropped = LinkedHashSet<String>()
        private var wiped = false

        override fun putString(key: String, value: String?): SharedPreferences.Editor = stage(key, value)

        override fun putStringSet(key: String, values: Set<String>?): SharedPreferences.Editor =
            stage(key, values?.toSet())

        override fun putInt(key: String, value: Int): SharedPreferences.Editor = stage(key, value)

        override fun putLong(key: String, value: Long): SharedPreferences.Editor = stage(key, value)

        override fun putFloat(key: String, value: Float): SharedPreferences.Editor = stage(key, value)

        override fun putBoolean(key: String, value: Boolean): SharedPreferences.Editor = stage(key, value)

        override fun remove(key: String): SharedPreferences.Editor = apply {
            pending.remove(key)
            dropped += key
        }

        override fun clear(): SharedPreferences.Editor = apply {
            wiped = true
            pending.clear()
            dropped.clear()
        }

        override fun commit(): Boolean = commitResult.also { accepted -> if (accepted) settle() }

        override fun apply() {
            settle()
        }

        private fun stage(key: String, value: Any?): SharedPreferences.Editor {
            if (value == null) {
                pending.remove(key)
                dropped += key
            } else {
                dropped -= key
                pending[key] = value
            }
            return this
        }

        private fun settle() {
            if (wiped) cells.clear()
            dropped.forEach { key -> cells.remove(key) }
            cells.putAll(pending)
        }
    }
}

// ==== 来源：framework/FrameworkConnectionServiceRegistryTest.kt ====
/**
 * 服务登记表的状态迁移：登记、探测时机、连接句柄的更换与发布顺序。
 *
 * 用对象引用充当服务句柄，探测结果由测试指定；这里不涉及真实的框架服务。
 */
class FrameworkConnectionServiceRegistryTest {
    /** 服务句柄的替身；登记表只按引用识别它。 */
    private class Handle

    private val published = mutableListOf<FrameworkConnectionState>()
    private val probed = mutableListOf<Handle>()
    private var probeResult: (Handle) -> FrameworkConnectionProbeOutcome<Handle> = { handle -> connected(handle) }
    private var systemSupported = true

    private val registry =
        FrameworkConnectionServiceRegistry<Handle>(
            probe = { handle ->
                probed += handle
                probeResult(handle)
            },
            systemSupported = { systemSupported },
            publish = { state -> published += state },
        )

    private fun last(): FrameworkConnectionState = published.last()

    @Test
    fun firstBindProbesTheServiceAndPublishesItsSnapshot() {
        val handle = Handle()

        registry.takeOver(handle)

        assertEquals(listOf<Handle>(handle), probed)
        assertEquals(listOf(ready()), published)
        assertEquals(ready(), registry.currentLink?.confirmed)
    }

    @Test
    fun repeatedBindOfTheSameServiceIsIgnored() {
        val handle = Handle()

        registry.takeOver(handle)
        registry.takeOver(handle)

        assertEquals(listOf<Handle>(handle), probed)
        assertEquals(1, published.size)
    }

    @Test
    fun diedBeforeBindDropsTheLateBind() {
        val handle = Handle()

        // 没有登记过的服务 died 不触发重新对账：此时没有可发布的局面变化。
        registry.release(handle)
        assertTrue(published.isEmpty())

        registry.takeOver(handle)

        assertTrue(probed.isEmpty())
        assertTrue(published.isEmpty())
        assertNull(registry.currentLink)
    }

    @Test
    fun diedServiceDropsTheLinkAndPublishesTheDisconnectedState() {
        val handle = Handle()
        registry.takeOver(handle)

        registry.release(handle)

        assertNull(registry.currentLink)
        assertEquals(listOf(ready(), FrameworkConnectionState()), published)
    }

    @Test
    fun failedProbeIsRememberedAndNotRepeatedOnTheNextReconciliation() {
        val failedHandle = Handle()
        val passingHandle = Handle()
        probeResult = { failed() }

        registry.takeOver(failedHandle)
        val failure = last()
        registry.takeOver(passingHandle)
        registry.release(passingHandle)

        assertEquals(FrameworkConnectionStatus.Error, failure.status)
        assertEquals(FrameworkConnectionIssue.ConnectionFailed, failure.issue)
        assertEquals(listOf<Handle>(failedHandle), probed)
        assertEquals(listOf(failure, multipleServices(), failure), published)
    }

    @Test
    fun failedProbeOfASecondServiceIsNotRepeatedEither() {
        val first = Handle()
        val second = Handle()
        registry.takeOver(first)
        probeResult = { failed() }

        registry.takeOver(second)
        registry.release(first)

        assertEquals(listOf<Handle>(first, second), probed)
        assertEquals(FrameworkConnectionIssue.ConnectionFailed, last().issue)
    }

    @Test
    fun twoServicesAtOnceAreIncompatibleUntilOneDies() {
        val first = Handle()
        val second = Handle()
        registry.takeOver(first)

        registry.takeOver(second)

        assertEquals(multipleServices(), last())
        assertEquals(listOf<Handle>(first), probed)
        assertNotNull(registry.currentLink)

        registry.release(second)

        assertEquals(listOf(ready(), multipleServices(), ready()), published)
        assertEquals(listOf<Handle>(first), probed)
    }

    @Test
    fun probeRequestedWhileTwoServicesAreAttachedRunsAfterTheOtherDies() {
        val first = Handle()
        val second = Handle()
        registry.takeOver(first)
        registry.takeOver(second)
        val link = registry.currentLink

        registry.probeAgain(checkNotNull(link))

        assertNull(registry.currentLink)
        assertEquals(listOf<Handle>(first), probed)

        registry.release(second)

        assertEquals(listOf<Handle>(first, first), probed)
        assertEquals(ready(), last())
    }

    @Test
    fun approvedScopeRequestProbesTheSameServiceAgain() {
        val handle = Handle()
        registry.takeOver(handle)
        val link = checkNotNull(registry.currentLink)
        registry.confirm(link, ready().copy(isRequestingScope = true))

        registry.probeAgain(checkNotNull(registry.currentLink))

        assertEquals(listOf<Handle>(handle, handle), probed)
        assertEquals(ready(), last())
    }

    @Test
    fun scopeReplyForAReplacedLinkIsIgnored() {
        val first = Handle()
        val second = Handle()
        registry.takeOver(first)
        val staleLink = checkNotNull(registry.currentLink)
        registry.release(first)
        registry.takeOver(second)
        val settled = published.size

        registry.failScopeRequest(staleLink)
        registry.probeAgain(staleLink)

        assertEquals(settled, published.size)
        assertEquals(listOf<Handle>(first, second), probed)
    }

    @Test
    fun failedScopeRequestRestoresTheSnapshotBeforeTheRequest() {
        val handle = Handle()
        registry.takeOver(handle)
        val link = checkNotNull(registry.currentLink)
        registry.confirm(link, ready().copy(isRequestingScope = true))

        registry.failScopeRequest(link)

        val restored = last()
        assertFalse(restored.isRequestingScope)
        assertEquals(FrameworkConnectionIssue.ScopeRequestFailed, restored.issue)
        assertEquals(FrameworkConnectionStatus.Connected, restored.status)
        assertEquals(restored, registry.currentLink?.confirmed)
    }

    @Test
    fun failedScopeRequestWithTwoServicesPublishesMultipleServices() {
        val handle = Handle()
        registry.takeOver(handle)
        val link = checkNotNull(registry.currentLink)
        registry.takeOver(Handle())

        registry.failScopeRequest(link)

        assertEquals(multipleServices(), last())
        assertEquals(FrameworkConnectionIssue.ScopeRequestFailed, registry.currentLink?.confirmed?.issue)
    }

    @Test
    fun writeFailureDropsTheLinkAndPublishesWriteFailed() {
        val handle = Handle()
        registry.takeOver(handle)
        val link = checkNotNull(registry.currentLink)

        registry.dropLink(link, ready().copy(isUpdating = true, isRequestingScope = true))

        assertNull(registry.currentLink)
        val broken = last()
        assertEquals(FrameworkConnectionStatus.Error, broken.status)
        assertEquals(FrameworkConnectionIssue.WriteFailed, broken.issue)
        assertFalse(broken.isUpdating)
        assertFalse(broken.isRequestingScope)
    }

    @Test
    fun writeFailureIsRememberedUntilTheServiceDies() {
        val handle = Handle()
        val other = Handle()
        registry.takeOver(handle)
        registry.dropLink(checkNotNull(registry.currentLink), ready())
        val broken = last()

        registry.takeOver(other)
        registry.release(other)

        assertEquals(listOf<Handle>(handle), probed)
        assertEquals(broken, last())
    }

    @Test
    fun confirmReplacesTheConfirmedSnapshotOfTheLink() {
        val handle = Handle()
        registry.takeOver(handle)
        val link = checkNotNull(registry.currentLink)
        val confirmed = ready().copy(settings = ModuleSettingsSnapshot(enabled = true))

        registry.confirm(link, confirmed)

        assertEquals(confirmed, registry.currentLink?.confirmed)
        assertEquals(confirmed, last())
    }

    @Test
    fun snapshotWithoutLinkFollowsTheReportedSystemSupport() {
        systemSupported = false
        val handle = Handle()

        registry.takeOver(handle)
        registry.takeOver(Handle())

        assertFalse(last().systemSupported)
        assertEquals(FrameworkConnectionStatus.Incompatible, last().status)
    }

    private fun connected(handle: Handle): FrameworkConnectionProbeOutcome<Handle> {
        val state = ready()
        return FrameworkConnectionProbeOutcome(FrameworkConnectionServiceLink(handle, unusedPrefs, state), state)
    }

    private fun failed(): FrameworkConnectionProbeOutcome<Handle> =
        FrameworkConnectionProbeOutcome(null, ready().copy(status = FrameworkConnectionStatus.Error, issue = FrameworkConnectionIssue.ConnectionFailed))

    companion object {
        /** 登记表不读写远程偏好；连接句柄只需要一个非空实例。 */
        private val unusedPrefs: SharedPreferences =
            object : SharedPreferences {
                override fun getAll(): Map<String, *> = emptyMap<String, Any>()

                override fun getString(key: String, defValue: String?): String? = defValue

                override fun getStringSet(key: String, defValues: Set<String>?): Set<String>? = defValues

                override fun getInt(key: String, defValue: Int): Int = defValue

                override fun getLong(key: String, defValue: Long): Long = defValue

                override fun getFloat(key: String, defValue: Float): Float = defValue

                override fun getBoolean(key: String, defValue: Boolean): Boolean = defValue

                override fun contains(key: String): Boolean = false

                override fun edit(): SharedPreferences.Editor =
                    throw UnsupportedOperationException("登记表不写入远程偏好")

                override fun registerOnSharedPreferenceChangeListener(
                    listener: SharedPreferences.OnSharedPreferenceChangeListener?,
                ) = Unit

                override fun unregisterOnSharedPreferenceChangeListener(
                    listener: SharedPreferences.OnSharedPreferenceChangeListener?,
                ) = Unit
            }

        private fun ready(): FrameworkConnectionState =
            FrameworkConnectionState(
                status = FrameworkConnectionStatus.Connected,
                serviceAvailable = true,
                frameworkName = "framework",
                grantedScopes = FrameworkConnectionState.REQUIRED_SCOPES,
                systemSupported = true,
            )

        private fun multipleServices(): FrameworkConnectionState =
            FrameworkConnectionState(
                status = FrameworkConnectionStatus.Incompatible,
                issue = FrameworkConnectionIssue.MultipleServices,
                systemSupported = true,
            )
    }
}

// ==== 来源：framework/FrameworkConnectionStateTest.kt ====
/** 「诊断模式」对写入门禁的放宽：只放开"必须有已注入进程"，其余条件照旧。 */
class FrameworkConnectionStateTest {
    private fun state(
        status: FrameworkConnectionStatus = FrameworkConnectionStatus.Waiting,
        diagnostic: Boolean = false,
        serviceAvailable: Boolean = true,
        scopes: Set<String> = FrameworkConnectionState.REQUIRED_SCOPES,
        updating: Boolean = false,
        systemSupported: Boolean = true,
    ) = FrameworkConnectionState(
        status = status,
        serviceAvailable = serviceAvailable,
        settings = ModuleSettingsSnapshot(verboseLogEnabled = diagnostic),
        grantedScopes = scopes,
        systemSupported = systemSupported,
        isUpdating = updating,
    )

    @Test
    fun waitingWithoutDiagnosticKeepsSettingsLocked() {
        val state = state()
        assertFalse(state.settingsEditable)
        assertFalse(state.canChangeSettings)
    }

    @Test
    fun waitingWithDiagnosticAllowsWriting() {
        val state = state(diagnostic = true)
        assertTrue(state.settingsEditable)
        assertTrue(state.canChangeSettings)
    }

    @Test
    fun diagnosticStillRequiresEveryScope() {
        val state = state(diagnostic = true, scopes = emptySet())
        assertFalse(state.settingsEditable)
        assertFalse(state.canChangeSettings)
    }

    @Test
    fun diagnosticStillRequiresFrameworkService() {
        val state = state(diagnostic = true, serviceAvailable = false)
        assertFalse(state.settingsEditable)
        assertFalse(state.canChangeSettings)
    }

    @Test
    fun connectedWorksWithoutDiagnostic() {
        val state = state(status = FrameworkConnectionStatus.Connected)
        assertTrue(state.settingsEditable)
        assertTrue(state.canChangeSettings)
    }

    @Test
    fun unsupportedSystemDisablesEverySettingEvenWhenConnected() {
        val state = state(status = FrameworkConnectionStatus.Connected, systemSupported = false)
        assertFalse("非 ColorOS 全部设置项置灰", state.settingsEditable)
        assertFalse("非 ColorOS 所有写入被拦下", state.canChangeSettings)
    }

    @Test
    fun unsupportedSystemAlsoBlocksScopeRequests() {
        val state =
            state(
                status = FrameworkConnectionStatus.Connected,
                scopes = emptySet(),
                systemSupported = false,
            )
        assertTrue("确实存在缺失作用域", state.missingScopes.isNotEmpty())
        assertFalse("非 ColorOS 作用域申请入口也禁用", state.canRequestScope)
        assertFalse(state.settingsEditable)
        assertFalse(state.canChangeSettings)
    }

    @Test
    fun unsupportedSystemCannotBeUnlockedByDiagnosticMode() {
        val state =
            state(
                status = FrameworkConnectionStatus.Waiting,
                diagnostic = true,
                systemSupported = false,
            )
        assertFalse("诊断模式不能绕过非 ColorOS 全局禁用", state.settingsEditable)
        assertFalse(state.canChangeSettings)
    }

    @Test
    fun supportedSystemKeepsSettingsEditable() {
        val state = state(status = FrameworkConnectionStatus.Connected, systemSupported = true)
        assertTrue("ColorOS 系统不全局禁用", state.settingsEditable)
        assertTrue(state.canChangeSettings)
        assertTrue(state.systemSupported)
    }

    @Test
    fun supportedSystemStillAllowsScopeRequest() {
        val state = state(status = FrameworkConnectionStatus.Connected, scopes = emptySet())
        assertTrue(state.canRequestScope)
    }

    @Test
    fun diagnosticIsNotASubstituteForAConnectedProcessWhenUpdating() {
        val state = state(diagnostic = true, updating = true)
        // 写入期间照旧挡住新写入，但控件可用性不跟着抖。
        assertFalse(state.canChangeSettings)
        assertTrue(state.settingsEditable)
    }
}
