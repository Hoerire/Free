package io.github.hoerire.free.logic

import io.github.hoerire.free.config.StatusIconOption
import io.github.hoerire.free.logic.icon.StatusIconSlotMatch.CaptureBranch
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import io.github.hoerire.free.logic.icon.StatusIconSlotMatch

/**
 * 状态图标归属的纯逻辑回归：slot → 选项 key，以及窗口扫描的归属分支顺序。
 *
 * 两处都按关键字包含匹配，判定顺序即优先级；调整顺序会改变既有图标的归属。
 */
class StatusIconSlotMatchTest {

    private fun key(slot: String): String? = StatusIconSlotMatch.matchKey(slot)

    @Test
    fun `每个选项的关键字都归属到对应选项`() {
        assertEquals(StatusIconOption.Signal.key, key("mobile"))
        assertEquals(StatusIconOption.Signal.key, key("stacked_mobile"))
        assertEquals(StatusIconSlotMatch.WIFI_KEY, key("wifi"))
        assertEquals(StatusIconOption.Bluetooth.key, key("bluetooth"))
        assertEquals(StatusIconOption.Bluetooth.key, key("bt_tether"))
        assertEquals(StatusIconOption.Hd.key, key("hd"))
        assertEquals(StatusIconOption.Hd.key, key("volte"))
        assertEquals(StatusIconOption.Hd.key, key("ims"))
        assertEquals(StatusIconOption.Nfc.key, key("nfc"))
        assertEquals(StatusIconOption.Headset.key, key("headset"))
        assertEquals(StatusIconOption.Headset.key, key("headphone"))
        assertEquals(StatusIconOption.Alarm.key, key("alarm"))
        assertEquals(StatusIconOption.Clock.key, key("clock"))
        assertEquals(StatusIconOption.Battery.key, key("battery"))
        assertEquals(StatusIconOption.Saver.key, key("saver"))
        assertEquals(StatusIconOption.Saver.key, key("powersave"))
        assertEquals(StatusIconOption.Performance.key, key("performance"))
        assertEquals(StatusIconOption.Performance.key, key("high_perf"))
        assertEquals(StatusIconOption.Zen.key, key("zen"))
        assertEquals(StatusIconOption.Zen.key, key("dnd"))
        assertEquals(StatusIconOption.Vpn.key, key("vpn"))
        assertEquals(StatusIconOption.Location.key, key("location"))
        assertEquals(StatusIconOption.Location.key, key("gps"))
        assertEquals(StatusIconOption.Volume.key, key("volume"))
        assertEquals(StatusIconOption.Volume.key, key("mute"))
        assertEquals(StatusIconOption.Volume.key, key("speakerphone"))
    }

    @Test
    fun `WiFi 的 key 固定为 wifi 且不单独成项`() {
        // WiFi 不单独占一个选项：该 key 只用于 slot 归属，不在选项列表里。
        assertEquals("wifi", StatusIconSlotMatch.WIFI_KEY)
        assertNull(StatusIconOption.entries.firstOrNull { it.key == "wifi" })
    }

    @Test
    fun `slot 大小写不影响归属`() {
        assertEquals(StatusIconSlotMatch.WIFI_KEY, key("WIFI"))
        assertEquals(StatusIconOption.Bluetooth.key, key("Bluetooth"))
        assertEquals(StatusIconOption.Clock.key, key("CLOCK"))
    }

    @Test
    fun `vowifi 不归入 WiFi`() {
        // vowifi 是 Wi-Fi 通话，含 wifi 子串；归入 WiFi 会被「信号」整组一起隐藏。
        assertNull(key("vowifi"))
    }

    @Test
    fun `通知小图标的 slot 不参与归属`() {
        // 通知小图标的 slot 形如「包名/0x…」；包名含 mobile 时不得被误判为「信号」。
        assertNull(key("app.dsh.mobile/0x1f"))
        assertNull(key("com.tencent.mobileqq/0x7f"))
        assertNull(key("com.android.systemui/0x1"))
    }

    @Test
    fun `同时命中多个关键字时按判定顺序归属`() {
        // alarm 先于 clock，mobile 先于 wifi。
        assertEquals(StatusIconOption.Alarm.key, key("alarm_clock"))
        assertEquals(StatusIconOption.Signal.key, key("wifi_mobile"))
    }

    @Test
    fun `未知 slot 不归属任何选项`() {
        assertNull(key(""))
        assertNull(key("airplane_mode"))
        assertNull(key("secure"))
    }

    @Test
    fun `扫描分支按类名归属`() {
        fun branch(className: String) = StatusIconSlotMatch.captureBranch(className)

        assertEquals(CaptureBranch.CLOCK, branch("com.android.systemui.statusbar.phone.StatClock"))
        assertEquals(
            CaptureBranch.NETWORK_SPEED,
            branch("com.oplus.systemui.statusbar.widget.NetworkSpeedView"),
        )
        assertEquals(
            CaptureBranch.SLOT_VIEW,
            branch("com.android.systemui.statusbar.StatusBarIconView"),
        )
        assertEquals(
            CaptureBranch.SLOT_VIEW,
            branch("com.oplus.systemui.statusbar.phone.dynamic.icon.OplusStatusBarIconView"),
        )
        assertEquals(
            CaptureBranch.COMPOSE_WRAPPER,
            branch("com.android.systemui.statusbar.pipeline.shared.ui.view.ComposeIconView"),
        )
        assertEquals(
            CaptureBranch.STAT_ICON_WRAPPER,
            branch("com.oplus.systemui.statusbar.widget.StatIconView"),
        )
        assertEquals(CaptureBranch.NONE, branch("android.widget.FrameLayout"))
        assertEquals(
            CaptureBranch.NONE,
            branch("com.android.systemui.statusbar.phone.StatusIconContainer"),
        )
    }

    @Test
    fun `非 Compose 的 WiFi 绑定包装先于通用 slot 分支`() {
        // 这类包装的类名含「StatusBarIconView」子串但自身不带 slot，排在通用分支之后会被抢先命中。
        assertEquals(
            CaptureBranch.BINDABLE_WRAPPER,
            StatusIconSlotMatch.captureBranch(
                "com.android.systemui.statusbar.pipeline.shared.ui.view.SingleBindableStatusBarIconView",
            ),
        )
        assertEquals(
            CaptureBranch.BINDABLE_WRAPPER,
            StatusIconSlotMatch.captureBranch(
                "com.android.systemui.statusbar.pipeline.wifi.ui.view.ModernStatusBarWifiView",
            ),
        )
        assertEquals(
            CaptureBranch.BINDABLE_WRAPPER,
            StatusIconSlotMatch.captureBranch(
                "com.oplus.systemui.statusbar.phone.signal.widget.OplusModernStatusBarWifiView",
            ),
        )
    }

    @Test
    fun `蜂窝的 Compose 包装走 Compose 分支`() {
        assertEquals(
            CaptureBranch.COMPOSE_WRAPPER,
            StatusIconSlotMatch.captureBranch(
                "com.android.systemui.statusbar.pipeline.shared.ui.view.SingleBindableStatusBarComposeIconView",
            ),
        )
        assertEquals(
            CaptureBranch.COMPOSE_WRAPPER,
            StatusIconSlotMatch.captureBranch(
                "com.oplus.systemui.statusbar.pipeline.shared.ui.view.OplusSingleBindableStatusBarComposeIconView",
            ),
        )
    }
}
