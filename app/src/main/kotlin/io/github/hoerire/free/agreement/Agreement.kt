package io.github.hoerire.free.agreement

import android.content.Context
import android.content.SharedPreferences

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

/** 同意协议时留下的记录。[versionCode] / [versionName] 仅作留档，后续版本是否重新弹出只看是否已同意。 */
internal data class AgreementRecord(
    val acceptedAtMs: Long,
    val versionCode: Long,
    val versionName: String,
)

/**
 * 用户协议同意记录的持久化。
 *
 * 使用应用私有的独立 SharedPreferences（[AgreementGate.PREFERENCES_NAME]），不写入 hook 使用的
 * 配置协议，也不改动任何已有设置键。同意一次后永久视为已同意（直到卸载清除应用数据）。
 */
internal class AgreementStore(
    private val preferences: SharedPreferences,
    private val nowMs: () -> Long = System::currentTimeMillis,
) {
    /** 是否还需要展示协议：从未同意过，或同意时的正文指纹与 [currentRevision] 不一致。 */
    fun shouldShow(currentRevision: String): Boolean =
        AgreementGate.shouldShow(
            accepted = preferences.getBoolean(AgreementGate.KEY_ACCEPTED, false),
            acceptedRevision =
                preferences.getString(AgreementGate.KEY_ACCEPTED_REVISION, "").orEmpty(),
            currentRevision = currentRevision,
        )

    fun acceptedAtMs(): Long = preferences.getLong(AgreementGate.KEY_ACCEPTED_AT, 0L)

    /** 读取已保存的同意记录；未同意时返回 null。 */
    fun acceptedRecord(): AgreementRecord? {
        if (!preferences.getBoolean(AgreementGate.KEY_ACCEPTED, false)) return null
        return AgreementRecord(
            acceptedAtMs = preferences.getLong(AgreementGate.KEY_ACCEPTED_AT, 0L),
            versionCode = preferences.getLong(AgreementGate.KEY_ACCEPTED_VERSION_CODE, 0L),
            versionName =
                preferences.getString(AgreementGate.KEY_ACCEPTED_VERSION_NAME, "").orEmpty(),
        )
    }

    /** 记录用户同意：写入已同意标记、同意时间、当时的版本信息与协议正文指纹。 */
    fun accept(versionCode: Long, versionName: String, revision: String): AgreementRecord {
        val acceptedAt = nowMs()
        preferences
            .edit()
            .putBoolean(AgreementGate.KEY_ACCEPTED, true)
            .putLong(AgreementGate.KEY_ACCEPTED_AT, acceptedAt)
            .putLong(AgreementGate.KEY_ACCEPTED_VERSION_CODE, versionCode)
            .putString(AgreementGate.KEY_ACCEPTED_VERSION_NAME, versionName)
            .putString(AgreementGate.KEY_ACCEPTED_REVISION, revision)
            .apply()
        return AgreementRecord(
            acceptedAtMs = acceptedAt,
            versionCode = versionCode,
            versionName = versionName,
        )
    }

    companion object {
        /** 当前协议正文的指纹：正文一改，应用就会重新弹出协议。 */
        fun revisionFrom(context: Context): String =
            runCatching {
                context.resources
                    .openRawResource(io.github.hoerire.free.R.raw.user_agreement)
                    .bufferedReader(Charsets.UTF_8)
                    .use { AgreementGate.revisionOf(it.readText()) }
            }.getOrElse { AgreementGate.revisionOf("") }

        fun from(context: Context): AgreementStore =
            AgreementStore(
                context.applicationContext.getSharedPreferences(
                    AgreementGate.PREFERENCES_NAME,
                    Context.MODE_PRIVATE,
                ),
            )
    }
}

/** 协议正文的一个排版块。 */
internal data class AgreementBlock(
    /** true 表示章节标题（原始文本中以 `## ` 开头）。 */
    val heading: Boolean,
    val text: String,
)

/**
 * 把随 APK 分发的纯文本协议解析成可逐块排版的段落。
 *
 * 段落之间用空行分隔；以 `## ` 开头的一段视为章节标题，其余按正文排版。
 * 把长文本拆成多块交给 Compose，既方便区分标题层级，也避免整篇协议成为单个超高文本节点。
 */
internal object AgreementText {
    private val BLANK_LINE = Regex("\\n\\s*\\n")

    fun parse(raw: String): List<AgreementBlock> =
        raw.replace("\r\n", "\n")
            .replace('\r', '\n')
            .split(BLANK_LINE)
            .map { it.trim() }
            .filter { it.isNotEmpty() }
            .map { block ->
                if (block.startsWith("## ")) {
                    AgreementBlock(heading = true, text = block.removePrefix("## ").trim())
                } else {
                    AgreementBlock(heading = false, text = block)
                }
            }
}
