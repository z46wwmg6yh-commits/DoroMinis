package com.openminis.app.accessibility

/** Best-effort field recognition, not a general PII scrubber or banking policy. */
internal object ScreenPrivacy {
    const val REDACTED = "[REDACTED]"
    private val sensitive = Regex(
        "password|passwd|passcode|pwd|otp|one[ _-]*time[ _-]*(password|code)|verification[ _-]*code|验证码|校验码|动态码|密码|口令",
        RegexOption.IGNORE_CASE,
    )

    fun isSensitive(password: Boolean, vararg labels: String?): Boolean =
        password || labels.any { it != null && sensitive.containsMatchIn(it) }

    fun redact(value: String?, sensitive: Boolean): String? = if (sensitive) REDACTED else value
}
