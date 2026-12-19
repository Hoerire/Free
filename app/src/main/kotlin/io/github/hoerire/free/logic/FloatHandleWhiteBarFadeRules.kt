package io.github.hoerire.free.logic

/** 一次空闲淡出的起止 alpha。 */
internal data class FloatHandleWhiteBarFadeRange(val from: Float, val to: Float)

/**
 * 贴边白条的透明度判定：各模式下容器的 alpha、空闲淡出的执行条件与起止值。
 *
 * 贴边白条生效时，半隐藏态容器的 alpha 只由空闲淡出负责：刚出现时为不透明，空闲一段时间后淡到「透明程度」设置值。
 * 系统按模式算出的 alpha（半隐藏态为 50%）在这一形态被替换为不透明，否则两处会交替写入同一个值。
 */
internal object FloatHandleWhiteBarFadeRules {
    /** 不透明：白条刚出现或刚刷新时的 alpha。 */
    const val ALPHA_OPAQUE = 1.0f

    /** 系统半隐藏态的 alpha：贴边白条未生效、恢复原生外观时写入。 */
    const val ALPHA_HALF_MODE = 0.5f

    /** 白条出现后保持不透明的时长（毫秒）：用于确认贴边浮标刚落在屏幕边缘。 */
    const val FADE_DELAY_MS = 2000L

    /** 从不透明淡到「透明程度」设置值的时长（毫秒）。 */
    const val FADE_DURATION_MS = 350L

    /**
     * 系统按模式计算 alpha 的结果在贴边白条下的取值：半隐藏态为不透明，其余模式沿用系统返回值。
     *
     * @param mode 系统传入的模式；读取不到时沿用系统返回值。
     */
    fun alphaByMode(mode: Int?, systemAlpha: Any?): Any? =
        if (mode == FloatHandleWhiteBarRules.MODE_HALF) ALPHA_OPAQUE else systemAlpha

    /**
     * 空闲淡出是否执行：贴边白条生效、未在拖动、且贴边浮标处于半隐藏态。
     *
     * 三个条件依次判定，前一个不成立时后一个不读取。
     *
     * @param dragging 是否正在拖动；贴边白条生效时才读取。
     * @param mode 贴边浮标当前所处的系统模式；未在拖动时才读取。
     */
    fun shouldFade(active: Boolean, dragging: () -> Boolean, mode: () -> Int): Boolean =
        active && !dragging() && mode() == FloatHandleWhiteBarRules.MODE_HALF

    /**
     * 淡出的起止 alpha：从容器当前值淡到「透明程度」设置值。
     *
     * 当前值不高于设置值时返回 null：淡出只让白条变得更透明，当前值已经等于或低于设置值时不需要淡出。
     */
    fun range(from: Float, restAlpha: Float): FloatHandleWhiteBarFadeRange? =
        if (from <= restAlpha) null else FloatHandleWhiteBarFadeRange(from, restAlpha)
}
