package io.github.hoerire.free.logic

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import io.github.hoerire.free.logic.window.AutoDockPolicy

class AutoDockPolicyTest {

    private val selected = listOf("com.tencent.mm", "com.miHoYo.Yuanshen")

    @Test
    fun transientForegroundsAreRecognized() {
        assertTrue(AutoDockPolicy.isTransientForeground("com.android.systemui"))
        assertTrue(AutoDockPolicy.isTransientForeground("com.android.permissioncontroller"))
        assertTrue(AutoDockPolicy.isTransientForeground("com.android.intentresolver"))
        assertTrue(AutoDockPolicy.isTransientForeground("com.android.documentsui"))
        assertTrue(AutoDockPolicy.isTransientForeground("com.oplus.securitypermission"))
        assertFalse(AutoDockPolicy.isTransientForeground("com.tencent.mm"))
        assertFalse(AutoDockPolicy.isTransientForeground("com.android.launcher"))
        assertFalse(AutoDockPolicy.isTransientForeground(null))
    }

    @Test
    fun listedAppDocksWhenReturningHome() {
        assertTrue(
            AutoDockPolicy.shouldDock(true, selected, "com.tencent.mm", "com.android.launcher"),
        )
    }

    @Test
    fun listedAppDocksWhenSwitchingToAnotherApp() {
        assertTrue(
            AutoDockPolicy.shouldDock(true, selected, "com.tencent.mm", "com.tencent.mobileqq"),
        )
    }

    @Test
    fun listedAppDocksWhenSwitchingToAnotherListedApp() {
        assertTrue(
            AutoDockPolicy.shouldDock(true, selected, "com.tencent.mm", "com.miHoYo.Yuanshen"),
        )
    }

    @Test
    fun stayingInSameAppDocksNothing() {
        assertFalse(
            AutoDockPolicy.shouldDock(true, selected, "com.tencent.mm", "com.tencent.mm"),
        )
    }

    @Test
    fun transientForegroundDocksNothing() {
        // 权限弹窗 / 分享面板 / 锁屏只是盖在原应用上面，不算回到后台。
        assertFalse(
            AutoDockPolicy.shouldDock(
                true,
                selected,
                "com.tencent.mm",
                "com.android.permissioncontroller",
            ),
        )
        assertFalse(
            AutoDockPolicy.shouldDock(true, selected, "com.tencent.mm", "com.android.systemui"),
        )
    }

    @Test
    fun unlistedAppIsNotDocked() {
        assertFalse(
            AutoDockPolicy.shouldDock(true, selected, "com.tencent.mobileqq", "com.android.launcher"),
        )
    }

    @Test
    fun moduleDisabledDocksNothing() {
        assertFalse(
            AutoDockPolicy.shouldDock(false, selected, "com.tencent.mm", "com.tencent.mobileqq"),
        )
    }

    @Test
    fun emptyListDocksNothing() {
        assertFalse(
            AutoDockPolicy.shouldDock(true, emptyList(), "com.tencent.mm", "com.tencent.mobileqq"),
        )
    }

    @Test
    fun listedAppPauseIsKeptAliveWhenUserLeaves() {
        // 应用间切换：暂停比收窗判定更早，保活要在暂停这一刻接管。
        assertTrue(
            AutoDockPolicy.shouldKeepAliveOnPause(true, selected, "com.tencent.mm", true),
        )
    }

    @Test
    fun inAppPauseIsNotKeptAlive() {
        // 应用内跳转 userLeaving=false，不能拦暂停。
        assertFalse(
            AutoDockPolicy.shouldKeepAliveOnPause(true, selected, "com.tencent.mm", false),
        )
    }

    @Test
    fun pauseKeepAliveNeedsSwitchAndListing() {
        assertFalse(
            AutoDockPolicy.shouldKeepAliveOnPause(false, selected, "com.tencent.mm", true),
        )
        assertFalse(
            AutoDockPolicy.shouldKeepAliveOnPause(true, selected, "com.tencent.mobileqq", true),
        )
        assertFalse(
            AutoDockPolicy.shouldKeepAliveOnPause(true, selected, null, true),
        )
    }

    @Test
    fun cloneSwitchIsARealSwitch() {
        // 两个微信（主应用 + 分身）互相覆盖：包名相同、任务号不同，仍是一次真实切换。
        assertTrue(
            AutoDockPolicy.shouldDock(
                moduleEnabled = true,
                packages = selected,
                previousPackage = "com.tencent.mm",
                newForegroundPackage = "com.tencent.mm",
                sameInstance = false,
            ),
        )
        // 同一个任务重新 resume：不是切换。
        assertFalse(
            AutoDockPolicy.shouldDock(
                moduleEnabled = true,
                packages = selected,
                previousPackage = "com.tencent.mm",
                newForegroundPackage = "com.tencent.mm",
                sameInstance = true,
            ),
        )
    }

    @Test
    fun missingForegroundDocksNothing() {
        assertFalse(AutoDockPolicy.shouldDock(true, selected, null, "com.tencent.mobileqq"))
        assertFalse(AutoDockPolicy.shouldDock(true, selected, "com.tencent.mm", null))
    }
}
