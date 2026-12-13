package io.github.hoerire.free.framework

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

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
