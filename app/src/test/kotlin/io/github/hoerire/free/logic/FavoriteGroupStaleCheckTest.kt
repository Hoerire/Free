package io.github.hoerire.free.logic

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import io.github.hoerire.free.logic.sidebar.FavoriteGroupStaleCheck

class FavoriteGroupStaleCheckTest {

    @Test
    fun itemCountMatchesWhenEqualOrWhenEitherSideIsUnknown() {
        assertTrue(FavoriteGroupStaleCheck.countMatches(expected = 5, actual = 5))
        assertTrue(FavoriteGroupStaleCheck.countMatches(expected = null, actual = 5))
        assertTrue(FavoriteGroupStaleCheck.countMatches(expected = 5, actual = null))
        assertFalse(FavoriteGroupStaleCheck.countMatches(expected = 5, actual = 4))
    }

    @Test
    fun listIsSettledOnlyWhenContentAndCountBothMatch() {
        assertTrue(FavoriteGroupStaleCheck.isSettled(contentSame = true, countOk = true))
        assertFalse(FavoriteGroupStaleCheck.isSettled(contentSame = false, countOk = true))
        assertFalse(FavoriteGroupStaleCheck.isSettled(contentSame = true, countOk = false))
    }

    @Test
    fun notifyIsRequiredWhenAnythingChangedOrStillDiffers() {
        assertTrue(FavoriteGroupStaleCheck.needsNotify(applied = true, contentSame = true, countOk = true, afterSame = true))
        assertTrue(FavoriteGroupStaleCheck.needsNotify(applied = false, contentSame = false, countOk = true, afterSame = true))
        assertTrue(FavoriteGroupStaleCheck.needsNotify(applied = false, contentSame = true, countOk = false, afterSame = true))
        assertTrue(FavoriteGroupStaleCheck.needsNotify(applied = false, contentSame = true, countOk = true, afterSame = false))
        assertFalse(FavoriteGroupStaleCheck.needsNotify(applied = false, contentSame = true, countOk = true, afterSame = true))
    }
}
