package io.github.hoerire.free.logic

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import io.github.hoerire.free.logic.radial.FreeformOrdinaryWindow
import io.github.hoerire.free.logic.radial.FreeformDemotionPolicy

class FreeformDemotionPolicyTest {
    @Test
    fun quotaIsFullOnlyWhenInteractionIsOnAndCountReachesTheLimit() {
        assertFalse(FreeformDemotionPolicy.isQuotaFull(zoomInteractionActive = false, 3, 3))
        assertFalse(FreeformDemotionPolicy.isQuotaFull(zoomInteractionActive = true, 2, 3))
        assertTrue(FreeformDemotionPolicy.isQuotaFull(zoomInteractionActive = true, 3, 3))
        assertTrue(FreeformDemotionPolicy.isQuotaFull(zoomInteractionActive = true, 4, 3))
    }

    private fun window(taskId: Int, packageName: String, userId: Int) =
        FreeformOrdinaryWindow({ taskId }, { packageName }, { userId })

    private val windows =
        listOf(
            window(31, "com.example", 0),
            window(12, "com.example", 999),
            window(45, "com.other", 0),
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
        val onlyMine = listOf(window(5, "com.example", 0))
        assertNull(FreeformDemotionPolicy.demotionTargetIndex(onlyMine, "com.example", 0))
        // 包名为空的排除条件不排除任何窗口。
        assertEquals(0, FreeformDemotionPolicy.demotionTargetIndex(onlyMine, "", 0))
    }

    @Test
    fun packageNameAndUserAreNotReadWhenNothingIsExcluded() {
        val reads = mutableListOf<String>()
        fun candidate(taskId: Int) =
            FreeformOrdinaryWindow(
                { reads.add("id$taskId"); taskId },
                { reads.add("pkg"); "com.example" },
                { reads.add("user"); 0 },
            )
        val candidates = listOf(candidate(31), candidate(12))
        assertEquals(1, FreeformDemotionPolicy.demotionTargetIndex(candidates, null, -1))
        assertEquals(1, FreeformDemotionPolicy.demotionTargetIndex(candidates, "", 0))
        // 没有要排除的实例：只读取任务编号，第二轮判定直接复用。
        assertEquals(listOf("id31", "id12"), reads.toList())
    }

    @Test
    fun userIsReadOnlyWhenThePackageMatchesTheExcludedInstance() {
        val reads = mutableListOf<String>()
        val candidates =
            listOf(
                FreeformOrdinaryWindow({ reads.add("id1"); 1 }, { reads.add("pkgOther"); "com.other" }, { reads.add("userOther"); 0 }),
                FreeformOrdinaryWindow({ reads.add("id2"); 2 }, { reads.add("pkgMine"); "com.example" }, { reads.add("userMine"); 0 }),
                FreeformOrdinaryWindow({ reads.add("id3"); 3 }, { reads.add("pkgClone"); "com.example" }, { reads.add("userClone"); 999 }),
            )
        // 气泡属于主应用实例：同包名的分身窗口仍是候选，主应用自己的窗口被排除且不读任务编号。
        assertEquals(0, FreeformDemotionPolicy.demotionTargetIndex(candidates, "com.example", 0))
        assertEquals(
            listOf("pkgOther", "pkgMine", "userMine", "pkgClone", "userClone", "id1", "id3"),
            reads,
        )
    }

    @Test
    fun excludedWindowKeepsItsTaskIdUnread() {
        var idReads = 0
        val onlyMine = listOf(FreeformOrdinaryWindow({ idReads++; 5 }, { "com.example" }, { 0 }))
        assertNull(FreeformDemotionPolicy.demotionTargetIndex(onlyMine, "com.example", 0))
        assertEquals(0, idReads)
    }
}
