package io.github.hoerire.free.framework

import android.content.SharedPreferences
import io.github.hoerire.free.config.ModuleSettingsSnapshot
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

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
