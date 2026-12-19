package io.github.hoerire.free.logic

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import io.github.hoerire.free.logic.sidebar.RecentRef
import io.github.hoerire.free.logic.sidebar.UsageCacheChoice
import io.github.hoerire.free.logic.sidebar.UsageStatRow
import io.github.hoerire.free.logic.sidebar.UsageSnapshot
import io.github.hoerire.free.logic.sidebar.FavoriteGroupUsagePolicy

class FavoriteGroupUsagePolicyTest {

    private fun ref(pkg: String) = RecentRef(pkg, 0, null)

    @Test
    fun cacheChoiceFollowsForceAndFreshness() {
        assertEquals(UsageCacheChoice.HIT, FavoriteGroupUsagePolicy.choose(force = false, cacheFresh = true))
        assertEquals(UsageCacheChoice.STALE, FavoriteGroupUsagePolicy.choose(force = false, cacheFresh = false))
        assertEquals(UsageCacheChoice.QUERY, FavoriteGroupUsagePolicy.choose(force = true, cacheFresh = true))
        assertEquals(UsageCacheChoice.QUERY, FavoriteGroupUsagePolicy.choose(force = true, cacheFresh = false))
    }

    @Test
    fun eventsAreOrderedByTimeDescendingAndDeduped() {
        val ordered = FavoriteGroupUsagePolicy.order(
            eventHits = listOf(100L to ref("com.a"), 300L to ref("com.b"), 200L to ref("com.a")),
            aggregated = { emptyList() },
        )
        assertEquals(listOf("com.b#0", "com.a#0"), ordered.map { it.key })
    }

    @Test
    fun aggregatedStatsAreNotReadWhenEventsAlreadyCoverEnoughApps() {
        var queries = 0
        val ordered = FavoriteGroupUsagePolicy.order(
            eventHits = listOf(3L to ref("com.a"), 2L to ref("com.b"), 1L to ref("com.c")),
            aggregated = { queries++; emptyList() },
        )
        assertEquals(0, queries)
        assertEquals(3, ordered.size)
    }

    @Test
    fun aggregatedStatsFillAppsMissingFromEvents() {
        val ordered = FavoriteGroupUsagePolicy.order(
            eventHits = listOf(3L to ref("com.a")),
            aggregated = {
                listOf(
                    UsageStatRow("com.b", lastTimeUsed = 50, totalTimeInForeground = 10),
                    UsageStatRow("com.a", lastTimeUsed = 99, totalTimeInForeground = 10),
                    UsageStatRow("com.never", lastTimeUsed = 0, totalTimeInForeground = 10),
                    UsageStatRow("com.zero", lastTimeUsed = 50, totalTimeInForeground = 0),
                    UsageStatRow("com.c", lastTimeUsed = 60, totalTimeInForeground = 5),
                )
            },
        )
        assertEquals(listOf("com.a#0", "com.c#0", "com.b#0"), ordered.map { it.key })
    }

    @Test
    fun aggregatedStatsAreUsedWhenThereIsNoEvent() {
        val ordered = FavoriteGroupUsagePolicy.order(
            eventHits = emptyList(),
            aggregated = { listOf(UsageStatRow("com.b", 50, 10)) },
        )
        assertEquals(listOf("com.b#0"), ordered.map { it.key })
    }

    @Test
    fun encodedLayoutIsHeaderTimeThenRefs() {
        val text = FavoriteGroupUsagePolicy.encode(
            UsageSnapshot(1000L, listOf(RecentRef("com.a", 0, null), RecentRef("com.b", 999, "com.b.Main"))),
        )
        assertEquals("free-panel-usage-v1\n1000\ncom.a#0#\ncom.b#999#com.b.Main", text)
    }

    @Test
    fun encodedSnapshotSurvivesDecoding() {
        val snapshot = UsageSnapshot(1234L, listOf(RecentRef("com.a", 0, null), RecentRef("com.b", 999, "com.b.Main")))
        assertEquals(snapshot, FavoriteGroupUsagePolicy.decode(FavoriteGroupUsagePolicy.encode(snapshot).split('\n')))
    }

    @Test
    fun decodingRejectsForeignHeaderShortContentAndBrokenTime() {
        assertNull(FavoriteGroupUsagePolicy.decode(listOf("other", "1", "com.a")))
        assertNull(FavoriteGroupUsagePolicy.decode(listOf(FavoriteGroupUsagePolicy.CACHE_HEADER, "1")))
        assertNull(FavoriteGroupUsagePolicy.decode(listOf(FavoriteGroupUsagePolicy.CACHE_HEADER, "x", "com.a")))
        assertNull(FavoriteGroupUsagePolicy.decode(listOf(FavoriteGroupUsagePolicy.CACHE_HEADER, "1", "")))
    }
}
