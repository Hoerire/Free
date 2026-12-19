package io.github.hoerire.free.logic

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class FreeformDemotionPolicyTest {
    @Test
    fun quotaIsFullOnlyWhenInteractionIsOnAndCountReachesTheLimit() {
        assertFalse(FreeformDemotionPolicy.isQuotaFull(zoomInteractionActive = false, 3, 3))
        assertFalse(FreeformDemotionPolicy.isQuotaFull(zoomInteractionActive = true, 2, 3))
        assertTrue(FreeformDemotionPolicy.isQuotaFull(zoomInteractionActive = true, 3, 3))
        assertTrue(FreeformDemotionPolicy.isQuotaFull(zoomInteractionActive = true, 4, 3))
    }

    private val windows = listOf(
        FreeformOrdinaryWindow(taskId = 31, packageName = "com.example", userId = 0),
        FreeformOrdinaryWindow(taskId = 12, packageName = "com.example", userId = 999),
        FreeformOrdinaryWindow(taskId = 45, packageName = "com.other", userId = 0),
    )

    @Test
    fun oldestWindowIsDemotedWhenNothingIsExcluded() {
        assertEquals(1, FreeformDemotionPolicy.demotionTargetIndex(windows, null, -1))
    }

    @Test
    fun excludedInstanceIsKeptAndTheNextOldestIsDemoted() {
        assertEquals(0, FreeformDemotionPolicy.demotionTargetIndex(windows, "com.example", 999))
    }

    @Test
    fun samePackageOfAnotherUserIsStillADemotionCandidate() {
        // 主应用与分身共用包名：只排除同一用户的实例。
        assertEquals(1, FreeformDemotionPolicy.demotionTargetIndex(windows, "com.example", 0))
    }

    @Test
    fun noCandidateMeansNoDemotion() {
        assertNull(FreeformDemotionPolicy.demotionTargetIndex(emptyList(), null, -1))
        val onlyMine = listOf(FreeformOrdinaryWindow(5, "com.example", 0))
        assertNull(FreeformDemotionPolicy.demotionTargetIndex(onlyMine, "com.example", 0))
        // 包名为空的排除条件不排除任何窗口。
        assertEquals(0, FreeformDemotionPolicy.demotionTargetIndex(onlyMine, "", 0))
    }
}
