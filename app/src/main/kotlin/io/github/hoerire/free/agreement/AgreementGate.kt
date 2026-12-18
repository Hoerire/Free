package io.github.hoerire.free.agreement

/**
 * 用户协议的判定逻辑（纯 Kotlin，无 Android 依赖，便于单测）。
 *
 * 约定：协议在「从未同意过」或「协议正文改过」时展示。正文指纹由 [revisionOf] 算出，
 * 同意时一并记录；只要正文有任何改动（追加条款、改措辞），指纹就变，应用会重新弹出协议。
 * 应用版本号不参与判定：只升级版本、正文没变时不重复打扰。
 */
internal object AgreementGate {
    /** 同意记录所在的应用私有偏好文件；与 hook 配置（module_runtime）分开存放。 */
    const val PREFERENCES_NAME = "user_agreement"

    const val KEY_ACCEPTED = "accepted_v1"
    const val KEY_ACCEPTED_AT = "accepted_at_v1"
    const val KEY_ACCEPTED_VERSION_CODE = "accepted_version_code_v1"
    const val KEY_ACCEPTED_VERSION_NAME = "accepted_version_name_v1"
    const val KEY_ACCEPTED_REVISION = "accepted_revision_v1"

    /** 「已滚到底」允许的像素误差：文本布局取整或惯性回弹可能停在距末尾几个像素处。 */
    const val DEFAULT_BOTTOM_TOLERANCE_PX = 2

    /**
     * 是否需要展示协议：从未同意过，或同意时的正文指纹与当前正文不一致。
     *
     * @param acceptedRevision 同意时记录的正文指纹；旧版本没有记录时为空串
     * @param currentRevision  当前正文的指纹
     */
    fun shouldShow(
        accepted: Boolean,
        acceptedRevision: String = "",
        currentRevision: String = "",
    ): Boolean = !accepted || acceptedRevision != currentRevision

    /** 协议正文的版本指纹：SHA-256 前 16 位，正文改一个字就会变。 */
    fun revisionOf(text: String): String {
        val digest =
            java.security.MessageDigest.getInstance("SHA-256")
                .digest(text.toByteArray(Charsets.UTF_8))
        val hex = StringBuilder(16)
        for (index in 0 until 8) {
            hex.append(String.format("%02x", digest[index]))
        }
        return hex.toString()
    }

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
