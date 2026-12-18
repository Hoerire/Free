package io.github.hoerire.free.agreement

import android.content.Context
import android.content.SharedPreferences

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
