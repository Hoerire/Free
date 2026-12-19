package io.github.hoerire.free.logic

/**
 * 滚动通知前景色（文字与单色图标共用）的取色顺序。
 *
 * 不能只看系统夜间模式：状态栏明暗由当前窗口与壁纸决定（深色应用、深色壁纸会把时钟和图标刷成白色），
 * 与夜间模式不一定同步；只按夜间模式取色会出现「文字为白色、滚动通知图标仍为黑色」。
 */
internal object StatusScrollForeground {
    /** 尚未取到颜色的标记。 */
    const val UNSET = Int.MIN_VALUE

    /** 不透明白（同 Color.WHITE）。 */
    const val WHITE = -1

    /** 不透明黑（同 Color.BLACK）。 */
    const val BLACK = -0x1000000

    /** 颜色是否可用作前景色：alpha 不为 0，完全透明的颜色不可用。 */
    fun hasAlpha(color: Int): Boolean = (color ushr 24) != 0

    /** 时钟与状态栏图标色都拿不到时的兜底：按系统夜间模式推测。 */
    fun nightGuess(nightMode: Boolean): Int = if (nightMode) WHITE else BLACK

    /**
     * 依次取：时钟当前文字色 → 上次同步的样式色 → 状态栏图标色（宿主下发）→ 夜间模式推测。
     *
     * [clockColor] 与 [statusBarIconColor] 是宿主读取，按需调用：前一项命中时不再读取后一项。
     */
    fun resolve(
        clockColor: () -> Int?,
        styleColor: Int,
        statusBarIconColor: () -> Int?,
        nightMode: () -> Boolean,
    ): Int {
        val fromClock = clockColor()
        if (fromClock != null && hasAlpha(fromClock)) return fromClock
        if (styleColor != UNSET && hasAlpha(styleColor)) return styleColor
        val bar = statusBarIconColor() ?: UNSET
        if (bar != UNSET && hasAlpha(bar)) return bar
        return nightGuess(nightMode())
    }
}
