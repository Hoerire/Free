package io.github.hoerire.free.logic

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import io.github.hoerire.free.logic.icon.MonoIconViewRules

/**
 * 视图级判定的纯逻辑回归：
 * 1. StatusBarIconView 系按自身与父类的类名识别；
 * 2. 锁屏 / 息屏显示按根视图类名识别，状态栏窗口根不算；
 * 3. 系统应用按系统标志或 uid 识别；
 * 4. 图标色的可用性与息屏显示图标行的容量。
 */
class MonoIconViewRulesTest {

    @Test
    fun statusBarIconViewIsRecognizedAlongHierarchy() {
        assertTrue(
            MonoIconViewRules.isStatusBarIconViewClass(
                listOf("com.android.systemui.statusbar.StatusBarIconView"),
            ),
        )
        // ColorOS 17 的 StatIconView：自身类名不含，父类含
        assertTrue(
            MonoIconViewRules.isStatusBarIconViewClass(
                listOf(
                    "com.oplus.systemui.statusbar.phone.OplusStatusBarIconView",
                    "com.android.systemui.statusbar.StatusBarIconView",
                    "android.widget.ImageView",
                ),
            ),
        )
        assertFalse(MonoIconViewRules.isStatusBarIconViewClass(listOf("android.widget.ImageView")))
        assertFalse(MonoIconViewRules.isStatusBarIconViewClass(emptyList()))
    }

    @Test
    fun keyguardRootsAreRecognizedByName() {
        assertTrue(MonoIconViewRules.isKeyguardRoot("com.android.systemui.statusbar.phone.KeyguardRootView"))
        assertTrue(MonoIconViewRules.isKeyguardRoot("com.android.keyguard.KeyguardView"))
        assertTrue(MonoIconViewRules.isKeyguardRoot("com.oplus.keyguard.KeyguardScene"))
        // 息屏显示自己的容器：类名不分大小写含 aod
        assertTrue(MonoIconViewRules.isKeyguardRoot("com.oplus.systemui.aod.AodRootView"))
        assertTrue(MonoIconViewRules.isKeyguardRoot("com.android.systemui.AODContainer"))
        // 主状态栏窗口根与通知中心根都不算
        assertFalse(MonoIconViewRules.isKeyguardRoot("com.android.systemui.statusbar.phone.StatusBarWindowView"))
        assertFalse(MonoIconViewRules.isKeyguardRoot("com.android.systemui.shade.NotificationShadeWindowView"))
    }

    @Test
    fun systemSourceAppNeedsSystemFlagOrSystemUid() {
        assertTrue(MonoIconViewRules.isSystemSourceApp(hasSystemFlag = true, uid = 10123))
        assertTrue(MonoIconViewRules.isSystemSourceApp(hasSystemFlag = false, uid = 9999))
        assertFalse(MonoIconViewRules.isSystemSourceApp(hasSystemFlag = false, uid = 10000))
        assertFalse(MonoIconViewRules.isSystemSourceApp(hasSystemFlag = false, uid = 10234))
    }

    @Test
    fun colorIsUsableOnlyWithAlpha() {
        assertFalse(MonoIconViewRules.hasAlpha(0))
        assertFalse(MonoIconViewRules.hasAlpha(0x00FFFFFF))
        assertTrue(MonoIconViewRules.hasAlpha(0x01000000))
        assertFalse(MonoIconViewRules.hasStatusBarColor(MonoIconViewRules.COLOR_UNSET))
        assertFalse(MonoIconViewRules.hasStatusBarColor(0))
        assertTrue(MonoIconViewRules.hasStatusBarColor(0xFF000000.toInt()))
    }

    @Test
    fun aodIconRowIsFullFromSixthIcon() {
        assertFalse(MonoIconViewRules.isAodIconRowFull(0))
        assertFalse(MonoIconViewRules.isAodIconRowFull(5))
        assertTrue(MonoIconViewRules.isAodIconRowFull(6))
    }

    @Test
    fun aodColorFallbackOrderIsStable() {
        assertEquals(
            listOf("mIconColor", "mDrawableColor", "mDecorColor", "mStaticDrawableColor"),
            MonoIconViewRules.COLOR_FIELDS.toList(),
        )
    }
}
