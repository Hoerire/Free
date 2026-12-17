package io.github.hoerire.free.agreement

/**
 * 首次启动用户协议的判定逻辑（纯 Kotlin，无 Android 依赖，便于单测）。
 *
 * 约定：协议只在「从未同意过」时展示；用户同意一次后，之后打开应用或升级版本都不再展示，
 * 因此这里不比较版本号。同意时记下的版本仅作留档，不参与展示判定。
 */
internal object AgreementGate {
    /** 同意记录所在的应用私有偏好文件；与 hook 配置（module_runtime）分开存放。 */
    const val PREFERENCES_NAME = "user_agreement"

    const val KEY_ACCEPTED = "accepted_v1"
    const val KEY_ACCEPTED_AT = "accepted_at_v1"
    const val KEY_ACCEPTED_VERSION_CODE = "accepted_version_code_v1"
    const val KEY_ACCEPTED_VERSION_NAME = "accepted_version_name_v1"

    /** 「已滚到底」允许的像素误差：文本布局取整或惯性回弹可能停在距末尾几个像素处。 */
    const val DEFAULT_BOTTOM_TOLERANCE_PX = 2

    /** 只有从未同意过才需要展示协议。 */
    fun shouldShow(accepted: Boolean): Boolean = !accepted

    /**
     * 协议文本是否已滚动到最底部。
     *
     * @param scrollOffsetPx 当前滚动偏移（`ScrollState.value`）
     * @param maxScrollPx 当前最大可滚动距离；内容不足一屏时为 0
     * @param tolerancePx 容错距离，负数按 0 处理
     */
    fun isAtBottom(
        scrollOffsetPx: Int,
        maxScrollPx: Int,
        tolerancePx: Int = DEFAULT_BOTTOM_TOLERANCE_PX,
    ): Boolean {
        if (maxScrollPx <= 0) return true
        val tolerance = tolerancePx.coerceAtLeast(0)
        return scrollOffsetPx.coerceAtLeast(0) >= (maxScrollPx - tolerance).coerceAtLeast(0)
    }

    /** 「同意并继续」按钮是否可用：内容已加载并完成测量，且已滚动到底部。 */
    fun canAccept(
        contentLoaded: Boolean,
        scrollOffsetPx: Int,
        maxScrollPx: Int,
        tolerancePx: Int = DEFAULT_BOTTOM_TOLERANCE_PX,
    ): Boolean = contentLoaded && isAtBottom(scrollOffsetPx, maxScrollPx, tolerancePx)
}
