package io.github.hoerire.free.config

/**
 * 「隐藏图标」里可选的图标项，列表与 ColorOS 自带的「状态栏图标」页对齐。
 *
 * key 会写进 [ModulePreferences.KEY_HIDDEN_STATUS_ICONS]；key 一旦发布就不能改，
 * 否则已保存的选择会失效。状态栏视图归属到哪个选项，由 `logic/StatusIconSlotMatch.kt` 按 slot 关键字匹配。
 */
internal enum class StatusIconOption(val key: String) {
    StatusBar("statusbar"),
    Signal("signal"),
    NetworkActivity("activity"),
    NetworkType("type"),
    NetSpeed("netspeed"),
    Battery("battery"),
    Clock("clock"),
    Bluetooth("bluetooth"),
    Hd("hd"),
    Volume("volume"),
    Nfc("nfc"),
    Headset("headset"),
    Alarm("alarm"),
    Saver("saver"),
    Performance("performance"),
    Zen("zen"),
    Vpn("vpn"),
    Location("location"),
    ;

    companion object {
        /** 「信号」打开时整套一起隐藏的网络图标（含信号本身）。 */
        val SIGNAL_GROUP: Set<StatusIconOption> = setOf(Signal, NetworkType, NetworkActivity)

        fun ofKey(key: String): StatusIconOption? = entries.firstOrNull { it.key == key }
    }
}
