package io.github.hoerire.free.logic

/**
 * 即时建议各场景的类型标识与停留时间取值。
 *
 * 类型标识有三处用途，取值必须一致：建议气泡的建议 id、气泡队列键的后缀（`suggestion:<id>`）、
 * 设置界面按类型选择对应的开关。SystemUI 侧的入口类以同名常量转出这些取值，定义只保留在这一处。
 */
internal object ImmediateSuggestionTypes {
    /** 打开手电：手电筒持续开启时建议关闭。 */
    const val FLASHLIGHT = "flashlight"

    /** 耳机音乐：耳机接入且没有音乐在播放时建议打开音乐应用。 */
    const val MUSIC = "music"

    /** 应用安装：新装应用后建议打开。 */
    const val APP_INSTALL = "app_install"

    /** 复制内容：剪贴板文本可执行时按类目给出建议。 */
    const val CLIPBOARD = "clipboard"

    /** 保持常亮：屏幕即将变暗时建议保持常亮。 */
    const val KEEP_AWAKE = "keep_awake"

    /** 文件保存：文件保存后建议用 MT管理器打开。 */
    const val FILE_SAVE = "file_save"

    /** 建议停留时间：0 = 跟随「气泡停留」设置，停留多久由用户决定，到时自行消失。 */
    const val USE_BUBBLE_TIMEOUT = 0

    /** 建议停留时间：-1 = 不按「气泡停留」计时，一直保留到场景结束或用户操作（仅「打开手电」建议）。 */
    const val KEEP_UNTIL_DISMISSED = -1

    /** 建议弹出后的停留秒数；取值非 0，即覆盖「气泡停留」设置。 */
    const val FIXED_TIMEOUT_SECONDS = 10
}
