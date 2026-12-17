package io.github.hoerire.free.platform.coloros

/**
 * ROM 世代判定。
 *
 * ColorOS 17 改了两处浮动窗口行为：
 *   1. 启动新窗口时会"避让"已有窗口（avoidOverlappingAreas），落点被推走；
 *   2. 迷你窗/贴边浮标改由状态机 switchState 恢复，toggleFlexibleWindow(包名) 为空调用。
 * 这些补丁只在 ColorOS 17 及以上启用；ColorOS 16 及更早保持模块原有逻辑，不做任何接管。
 *
 * 注意：不能按 Android SDK >= 37 判定——非 ColorOS 的 Android 17 设备也会是 API 37，
 * 但它们不属于支持系统。真正的判定统一交给 [ColorOsPlatform]（ROM 属性 + 指纹）。
 */
internal object RomFlavor {
    val isColorOs17OrNewer: Boolean
        get() = ColorOsPlatform.isColorOs17OrNewer
}
