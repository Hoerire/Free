package io.github.hoerire.free.logic

/**
 * 「更多」面板摆放姿态的纯逻辑：按优先级取第一个能判定的姿态来源。
 *
 * 优先级：桌平姿态，其次是本进程 Configuration 的横竖屏，最后才是宿主的横竖屏判定方法。
 * 宿主的 isLandscape / isPortrait 反射调用在横屏下会给出竖屏结果，面板按竖屏高度展开后底部会被屏幕截断，
 * 因此 Configuration 已经给出横竖屏时不再调用宿主判定。
 */
internal object AllAppsPanelPosture {
    /** 面板的摆放姿态，与窗口层的摆放模式一一对应。 */
    enum class Posture { TABLETOP, LANDSCAPE, PORTRAIT, LARGE_PORTRAIT }

    /**
     * @param tabletop 宿主的桌平判定；调用失败或取不到值时为 null。
     * @param configurationLandscape 本进程 Configuration 是否为横屏；桌平判定成立时不读取。
     * @param configurationPortrait 本进程 Configuration 是否为竖屏；Configuration 已判定为横屏时不读取。
     * @param landscape 宿主的横屏判定；只在 Configuration 没有给出横竖屏时调用。
     * @param portrait 宿主的竖屏判定；只在横屏判定没有成立时调用。
     */
    fun decide(
        tabletop: () -> Boolean?,
        configurationLandscape: () -> Boolean,
        configurationPortrait: () -> Boolean,
        landscape: () -> Boolean?,
        portrait: () -> Boolean?,
    ): Posture {
        if (tabletop() == true) return Posture.TABLETOP
        if (configurationLandscape()) return Posture.LANDSCAPE
        if (configurationPortrait()) return Posture.PORTRAIT
        if (landscape() == true) return Posture.LANDSCAPE
        if (portrait() == true) return Posture.PORTRAIT
        return Posture.LARGE_PORTRAIT
    }
}
