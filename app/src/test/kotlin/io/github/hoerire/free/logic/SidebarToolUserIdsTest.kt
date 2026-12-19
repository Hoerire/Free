package io.github.hoerire.free.logic

import io.github.hoerire.free.logic.sidebar.SidebarToolUserIds.isCloneUserId
import io.github.hoerire.free.logic.sidebar.SidebarToolUserIds.uidOfUserId
import io.github.hoerire.free.logic.sidebar.SidebarToolUserIds.userIdOfUid
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** 用户编号换算与分身用户 id 的有效范围。 */
class SidebarToolUserIdsTest {
    @Test
    fun uidAndUserIdRoundTripWithinAUserSegment() {
        assertEquals(0, userIdOfUid(10_123))
        assertEquals(12, userIdOfUid(1_200_000))
        assertEquals(12, userIdOfUid(uidOfUserId(12) + 10_000))
        assertEquals(1_200_000, uidOfUserId(12))
    }

    @Test
    fun cloneUserIdStartsAboveTheMainUserAndEndsAtTheLimit() {
        assertFalse(isCloneUserId(0))
        assertFalse(isCloneUserId(-1))
        assertTrue(isCloneUserId(1))
        assertTrue(isCloneUserId(21_474))
        assertFalse(isCloneUserId(21_475))
    }
}
