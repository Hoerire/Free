package io.github.hoerire.free.log

/**
 * 日志脱敏：日志会落盘并可能被用户分享，常见凭据字段统一替换为 ***。
 *
 * 只在发送端与落盘端各做一次轻量正则替换，不改变正常诊断码的可读性。
 */
internal object LogRedactor {
    private val SECRET_PAIR_EN = Regex(
        "(?i)\\b(password|passwd|pwd|secret|token|access_token|refresh_token|api_key|api-key|apikey|authorization|cookie|credential|private_key|private-key)\\b(\\s*[:=]\\s*)(\"[^\"]*\"|'[^']*'|[^\\s,;]+)",
    )
    private val SECRET_PAIR_ZH = Regex(
        "(密码|口令|密钥|令牌)(\\s*[:=：]\\s*)(\"[^\"]*\"|'[^']*'|[^\\s,;，；]+)",
    )
    private val BEARER = Regex("(?i)\\bBearer\\s+[A-Za-z0-9._~+/=-]{8,}")
    private val URL_CREDENTIALS = Regex("(?i)(https?://)[^\\s/@]+:[^\\s/@]+@")

    fun redact(input: String): String {
        if (input.isEmpty()) return input
        var out = SECRET_PAIR_EN.replace(input) { match ->
            match.groupValues[1] + match.groupValues[2] + "***"
        }
        out = SECRET_PAIR_ZH.replace(out) { match ->
            match.groupValues[1] + match.groupValues[2] + "***"
        }
        out = BEARER.replace(out, "Bearer ***")
        out = URL_CREDENTIALS.replace(out) { match -> match.groupValues[1] + "***@" }
        return out
    }
}
