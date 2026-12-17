package io.github.hoerire.free.config

/**
 * 读取/监听 ColorOS 系统设置时用到的键名（单一来源）。
 *
 * 这些键由系统或其他进程写入，不是模块配置，不能随意改名；集中登记避免各进程写错字符串。
 */
internal object ColorOsSystemSettings {
    /** 游戏模式开关（Settings.Global）：游戏空间内为 1。 */
    const val GAME_MODE = "debug_gamemode_value"

    /** 导航方式（Settings.Secure）：2 = 手势导航，0 = 三键导航。 */
    const val NAVIGATION_MODE = "navigation_mode"

    /** 侧边栏总开关（Settings.Secure）：1 = 开启。 */
    const val EDGE_PANEL_TOGGLE = "edge_panel_toggle"
}
