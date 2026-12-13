package io.github.hoerire.free.config

/** 「轻量打开」的启动场景；存储值参与 `场景:包名` 名单编码。 */
internal enum class ZoomScenario(val storedValue: String) {
    Notice("notice"),
    HeadsUp("heads_up"),
    ControlCenter("control_center"),
    InterApp("inter_app"),
    Clipboard("clipboard"),
}
