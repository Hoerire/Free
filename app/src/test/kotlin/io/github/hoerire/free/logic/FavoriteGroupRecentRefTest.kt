package io.github.hoerire.free.logic

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import io.github.hoerire.free.logic.sidebar.RecentRef
import io.github.hoerire.free.logic.sidebar.FavoriteGroupRecentRefs

class FavoriteGroupRecentRefTest {

    @Test
    fun barePackageIsMainUser() {
        val ref = requireNotNull(FavoriteGroupRecentRefs.parse("com.tencent.mm"))
        assertEquals("com.tencent.mm", ref.packageName)
        assertEquals(0, ref.userId)
        assertNull(ref.activity)
        assertEquals("com.tencent.mm#0", ref.key)
    }

    @Test
    fun packageWithPositiveUserIdIsClone() {
        val ref = requireNotNull(FavoriteGroupRecentRefs.parse("com.tencent.mm#999"))
        assertEquals(999, ref.userId)
        assertNull(ref.activity)
        assertEquals("com.tencent.mm#999", ref.key)
    }

    @Test
    fun packageWithUserIdAndActivityKeepsActivityHint() {
        val ref = requireNotNull(FavoriteGroupRecentRefs.parse("com.tencent.mm#999#com.tencent.mm.ui.LauncherUI"))
        assertEquals(999, ref.userId)
        assertEquals("com.tencent.mm.ui.LauncherUI", ref.activity)
    }

    @Test
    fun userIdThatIsNotPositiveFallsBackToMainUser() {
        assertEquals(0, requireNotNull(FavoriteGroupRecentRefs.parse("com.a#0")).userId)
        assertEquals(0, requireNotNull(FavoriteGroupRecentRefs.parse("com.a#-5")).userId)
        assertEquals(0, requireNotNull(FavoriteGroupRecentRefs.parse("com.a#abc")).userId)
    }

    @Test
    fun emptyPackageIsRejected() {
        assertNull(FavoriteGroupRecentRefs.parse(""))
        assertNull(FavoriteGroupRecentRefs.parse("#999"))
    }

    @Test
    fun pushedEntriesComeFirstAndWinOnDuplicateKey() {
        val merged = FavoriteGroupRecentRefs.merge(
            pushed = listOf("com.game", "com.b#999"),
            usage = listOf(RecentRef("com.game", 0, null), RecentRef("com.c", 0, null)),
        )
        assertEquals(listOf("com.game#0", "com.b#999", "com.c#0"), merged.map { it.key })
    }

    @Test
    fun sidebarHostAndFrameworkAreRemoved() {
        val merged = FavoriteGroupRecentRefs.merge(
            pushed = listOf("android", "com.coloros.smartsidebar", "com.a"),
            usage = emptyList(),
        )
        assertEquals(listOf("com.a#0"), merged.map { it.key })
    }

    @Test
    fun cloneAndMainAppWithSamePackageStaySeparate() {
        val merged = FavoriteGroupRecentRefs.merge(pushed = listOf("com.a", "com.a#999"), usage = emptyList())
        assertEquals(listOf("com.a#0", "com.a#999"), merged.map { it.key })
    }
}
