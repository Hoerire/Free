package io.github.hoerire.free.bubble

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import io.github.hoerire.free.bubble.coordinator.BubbleRemovalPolicy

/**
 * 通知移除原因 → 气泡是否收回的纯函数用例。
 *
 * 口径：仅「用户主动清除」类原因收回气泡；应用自行 cancel 与系统整理/挂起保留。
 */
class BubbleRemovalPolicyTest {
    @Test
    fun userInitiatedReasonsDropBubble() {
        // CLICK / CANCEL / CANCEL_ALL / USER_STOPPED / PACKAGE_BANNED /
        // LISTENER_CANCEL(_ALL) / GROUP_SUMMARY_CANCELED / PROFILE_TURNED_OFF /
        // UNAUTOBUNDLED / CHANNEL_BANNED / SNOOZED / TIMEOUT / CHANNEL_REMOVED / CLEAR_DATA
        for (reason in intArrayOf(1, 2, 3, 6, 7, 10, 11, 12, 15, 16, 17, 18, 19, 20, 21)) {
            assertTrue("reason=$reason", BubbleRemovalPolicy.shouldDrop(reason))
        }
    }

    @Test
    fun channelBannedDropsBubble() {
        // 用户长按通知关闭频道：通知被系统移除，气泡不收会永久残留（autoDismiss 关时）。
        assertTrue(BubbleRemovalPolicy.shouldDrop(17))
    }

    @Test
    fun appCancelAndSystemReasonsKeepBubble() {
        // 8/9 = 应用自行 cancel（进度、临时提示），不代表用户已查看。
        assertFalse(BubbleRemovalPolicy.shouldDrop(8))
        assertFalse(BubbleRemovalPolicy.shouldDrop(9))
        // 13 = GROUP_OPTIMIZATION，14 = PACKAGE_SUSPENDED：系统整理/挂起，口径保留。
        assertFalse(BubbleRemovalPolicy.shouldDrop(13))
        assertFalse(BubbleRemovalPolicy.shouldDrop(14))
        // 4 = ERROR，5 = PACKAGE_CHANGED，22 = ASSISTANT_CANCEL：不在用户清除口径内。
        assertFalse(BubbleRemovalPolicy.shouldDrop(4))
        assertFalse(BubbleRemovalPolicy.shouldDrop(5))
        assertFalse(BubbleRemovalPolicy.shouldDrop(22))
        assertFalse(BubbleRemovalPolicy.shouldDrop(0))
    }

    @Test
    fun negativeReasonsAreTreatedAsUserClear() {
        // 负数来自没有 reason 的回调（原生流体云那条），按用户清除处理。
        assertTrue(BubbleRemovalPolicy.shouldDrop(-1))
        assertTrue(BubbleRemovalPolicy.shouldDrop(-100))
    }
}
