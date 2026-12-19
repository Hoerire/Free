package io.github.hoerire.free.hook

import io.github.hoerire.free.logic.icon.StatusIconSlotMatch
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 隐藏图标捕获分支顺序的纯逻辑回归（不实例化 View / XposedModule）。
 *
 * 根因：WiFi 在 ColorOS 新状态栏管线里是非 Compose 的 SingleBindableStatusBarIconView
 * （或独立 ModernStatusBarWifiView），继承 ModernStatusBarView / FrameLayout，自身不是
 * StatusBarIconView，但类名含「StatusBarIconView」子串，会被 sweep 的通用 slot 分支抢先
 * 命中；真正带 slot 的是内部 dotView。必须把这类绑定包装在通用 slot 分支之前分流到
 * 「自身 slot 失败回退子树 dot」的分支，WiFi 才能随「信号」整组隐藏。
 *
 * 蜂窝 Compose 包装类名不含「StatusBarIconView」（中间隔着 Compose），仍走 Compose 分支；
 * 老 StatusBarIconView / StatIconView 自身 getSlot 可用，均不应被本判定抢走，以免破坏既有隐藏。
 */
class StatusIconCaptureBranchTest {

    @Test
    fun nonComposeWifiWrappersAreRecognized() {
        // 堆叠管线里 WiFi 的实际绘制者（本机 StatusIconContainer index18）
        assertTrue(
            StatusIconSlotMatch.isBindableStatusIconWrapper(
                "com.android.systemui.statusbar.pipeline.shared.ui.view.SingleBindableStatusBarIconView",
            ),
        )
        // 个别配置使用的独立 WiFi 视图（new_status_bar_wifi_group）
        assertTrue(
            StatusIconSlotMatch.isBindableStatusIconWrapper(
                "com.android.systemui.statusbar.pipeline.wifi.ui.view.ModernStatusBarWifiView",
            ),
        )
        assertTrue(
            StatusIconSlotMatch.isBindableStatusIconWrapper(
                "com.oplus.systemui.statusbar.phone.signal.widget.OplusModernStatusBarWifiView",
            ),
        )
        // AOSP 命名的绑定基类（ColorOS 15/16 兼容）
        assertTrue(
            StatusIconSlotMatch.isBindableStatusIconWrapper(
                "com.android.systemui.statusbar.pipeline.shared.ui.view.BindableStatusBarIconView",
            ),
        )
    }

    @Test
    fun composeCellularWrappersStayOnComposeBranch() {
        // 蜂窝 Compose 包装不能被本判定抢走，否则改变其既有 nestedSlotKey 归属路径
        assertFalse(
            StatusIconSlotMatch.isBindableStatusIconWrapper(
                "com.android.systemui.statusbar.pipeline.shared.ui.view.SingleBindableStatusBarComposeIconView",
            ),
        )
        assertFalse(
            StatusIconSlotMatch.isBindableStatusIconWrapper(
                "com.oplus.systemui.statusbar.pipeline.shared.ui.view.OplusSingleBindableStatusBarComposeIconView",
            ),
        )
    }

    @Test
    fun legacySlotAndIndependentViewsUnaffected() {
        // 老 slot 图标自身 getSlot 可用，仍走通用 slot 分支
        assertFalse(
            StatusIconSlotMatch.isBindableStatusIconWrapper(
                "com.android.systemui.statusbar.StatusBarIconView",
            ),
        )
        assertFalse(
            StatusIconSlotMatch.isBindableStatusIconWrapper(
                "com.oplus.systemui.statusbar.phone.dynamic.icon.OplusStatusBarIconView",
            ),
        )
        // StatIconView 包装走自己的分支（slotOf ?: nestedSlotKey）
        assertFalse(
            StatusIconSlotMatch.isBindableStatusIconWrapper("com.oplus.systemui.statusbar.widget.StatIconView"),
        )
        // 时钟 / 网速独立视图不受影响
        assertFalse(
            StatusIconSlotMatch.isBindableStatusIconWrapper("com.android.systemui.statusbar.phone.StatClock"),
        )
        assertFalse(
            StatusIconSlotMatch.isBindableStatusIconWrapper("com.oplus.systemui.statusbar.widget.NetworkSpeedView"),
        )
    }
}
