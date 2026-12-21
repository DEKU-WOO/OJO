package com.ojo.app.data.ai

import com.ojo.app.diagnostics.OjoAppLogger
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject

data class AiParsedError(
    val code: String = "",
    val type: String = "",
    val message: String = "",
)

data class AiFormattedHttpError(
    val displayMessage: String,
    val logSummary: String,
    val parsed: AiParsedError,
)

/**
 * Unified OpenAI-compatible error response parser & formatter shared by [AiHealthChecker]
 * and [AiChatEngine].
 *
 * - Extracts `error.code`, `error.type`, `error.message` (with fallback to top-level `code`/`type`/`msg`/`message`).
 * - Classifies HTTP `429` into rate-limit/concurrency vs quota/account-restricted while preserving
 *   provider code and concise message.
 * - Passes through real `HTTP <statusCode> <code>: <message>` for all other non-2xx responses.
 * - Truncates UI display text to [MAX_DISPLAY_LENGTH] (72 chars) and redacts sensitive fields everywhere.
 */
object AiErrorFormatter {
    const val MAX_DISPLAY_LENGTH = 72
    private const val MAX_LOG_BODY_LENGTH = 360

    private val json = Json {
        ignoreUnknownKeys = true
        isLenient = true
    }

    private val RATE_LIMIT_CODES = setOf(
        "1302",
        "1305",
        "rate_limit",
        "rate_limit_exceeded",
        "too_many_requests",
        "rpm_limit_exceeded",
        "tpm_limit_exceeded",
    )

    private val RATE_LIMIT_KEYWORDS = listOf(
        "rate_limit",
        "rate limit",
        "rpm",
        "tpm",
        "too many requests",
        "concurrenc",
        "per minute",
        "requests per",
        "tokens per",
        "限流",
        "并发",
        "频率",
        "过于频繁",
        "过快",
    )

    private val QUOTA_CODES = setOf(
        "1113",
        "insufficient_quota",
        "billing_hard_limit_reached",
        "quota_exceeded",
        "account_deactivated",
    )

    private val QUOTA_KEYWORDS = listOf(
        "insufficient_quota",
        "insufficient quota",
        "balance",
        "billing",
        "credit",
        "real-name",
        "real_name",
        "realname",
        "实名",
        "欠费",
        "余额",
        "额度",
        "配额",
        "充值",
        "套餐",
    )

    fun parseAndFormatHttpError(
        statusCode: Int,
        rawBody: String,
    ): AiFormattedHttpError {
        val safeRaw = sanitizeSingleLine(rawBody)
        val rootObj = runCatching {
            if (rawBody.isBlank()) null else json.parseToJsonElement(rawBody).jsonObject
        }.getOrNull()

        val parsed = if (rootObj != null) {
            extractErrorFromJson(rootObj)
        } else {
            val plainMessage = if (safeRaw.isNotBlank() && !safeRaw.startsWith("<")) {
                safeRaw
            } else {
                ""
            }
            AiParsedError(message = plainMessage)
        }

        val logSummary = buildLogSummary(statusCode, parsed, safeRaw)
        val displayMessage = formatDisplayMessage(statusCode, parsed)

        return AiFormattedHttpError(
            displayMessage = displayMessage,
            logSummary = logSummary,
            parsed = parsed,
        )
    }

    /**
     * Extracts and formats an inline error embedded inside an HTTP 200 JSON or SSE chunk.
     * Returns `null` when the payload does not represent an error.
     */
    fun parseInlineJsonError(root: JsonObject): AiFormattedHttpError? {
        val errorEl = root["error"]
        val hasNestedError = errorEl != null && errorEl !is JsonNull
        if (!hasNestedError) {
            return null
        }
        val parsed = extractErrorFromJson(root)
        if (parsed.code.isBlank() && parsed.type.isBlank() && parsed.message.isBlank()) {
            return null
        }
        val codeLabel = parsed.code.ifBlank { parsed.type }
        val detail = joinCodeAndMessage(codeLabel, parsed.message)
        val display = if (detail.isNotBlank()) {
            truncate(detail, MAX_DISPLAY_LENGTH)
        } else {
            "接口返回错误"
        }
        val logSummary = buildInlineLogSummary(parsed)
        return AiFormattedHttpError(
            displayMessage = display,
            logSummary = logSummary,
            parsed = parsed,
        )
    }

    fun extractErrorFromJson(root: JsonObject): AiParsedError {
        var code = ""
        var type = ""
        var message = ""

        val errorEl = root["error"]
        when (errorEl) {
            is JsonObject -> {
                code = errorEl["code"].asCleanString()
                type = errorEl["type"].asCleanString()
                message = errorEl["message"].asCleanString()
                    .ifBlank { errorEl["msg"].asCleanString() }
            }
            is JsonPrimitive -> {
                message = errorEl.asCleanString()
            }
            else -> Unit
        }

        if (code.isBlank()) {
            code = root["code"].asCleanString()
        }
        if (type.isBlank()) {
            type = root["type"].asCleanString()
        }
        if (message.isBlank()) {
            message = root["message"].asCleanString()
                .ifBlank { root["msg"].asCleanString() }
        }

        return AiParsedError(
            code = sanitizeSingleLine(code),
            type = sanitizeSingleLine(type),
            message = sanitizeSingleLine(message),
        )
    }

    private fun formatDisplayMessage(
        statusCode: Int,
        parsed: AiParsedError,
    ): String {
        val rawCode = parsed.code
        val rawType = parsed.type
        val rawMsg = parsed.message
        val displayCode = rawCode.ifBlank { rawType }

        if (statusCode == 429) {
            val detail = joinCodeAndMessage(displayCode, rawMsg)
            val categoryPrefix = classify429Prefix(rawCode, rawType, rawMsg)
            if (categoryPrefix != null) {
                return formatPrefixWithOptionalDetail(categoryPrefix, detail)
            }
            return if (detail.isNotBlank()) {
                truncate("HTTP 429 $detail", MAX_DISPLAY_LENGTH)
            } else {
                "HTTP 429 请求失败"
            }
        }

        val normalizedCodeForHttp = if (displayCode == statusCode.toString()) "" else displayCode
        val detail = joinCodeAndMessage(normalizedCodeForHttp, rawMsg)
        if (detail.isNotBlank()) {
            val separator = if (normalizedCodeForHttp.isBlank()) ": " else " "
            return truncate("HTTP $statusCode$separator$detail", MAX_DISPLAY_LENGTH)
        }

        return when (statusCode) {
            401 -> "HTTP 401 密钥无效或未授权"
            403 -> "HTTP 403 权限不足或被拒绝"
            404 -> "HTTP 404 模型或接口路径不存在"
            in 500..599 -> "HTTP $statusCode 服务异常"
            else -> "HTTP $statusCode 请求失败"
        }
    }

    private fun classify429Prefix(
        code: String,
        type: String,
        message: String,
    ): String? {
        val lowerCode = code.lowercase()
        val lowerType = type.lowercase()
        val lowerSearch = "$lowerCode $lowerType ${message.lowercase()}"

        val isRateLimit = lowerCode in RATE_LIMIT_CODES ||
            lowerType in RATE_LIMIT_CODES ||
            RATE_LIMIT_KEYWORDS.any { lowerSearch.contains(it) }
        if (isRateLimit) {
            return "429 请求限流/并发超限"
        }

        val isQuotaOrAccount = lowerCode in QUOTA_CODES ||
            lowerType in QUOTA_CODES ||
            QUOTA_KEYWORDS.any { lowerSearch.contains(it) }
        if (isQuotaOrAccount) {
            return "429 额度不足或账号受限"
        }

        return null
    }

    private fun formatPrefixWithOptionalDetail(prefix: String, detail: String): String {
        if (detail.isBlank()) {
            return truncate(prefix, MAX_DISPLAY_LENGTH)
        }
        val availableForDetail = MAX_DISPLAY_LENGTH - prefix.length - 2 // full-width （）
        if (availableForDetail < 4) {
            return truncate(prefix, MAX_DISPLAY_LENGTH)
        }
        return "$prefix（${truncate(detail, availableForDetail)}）"
    }

    private fun joinCodeAndMessage(code: String, message: String): String = when {
        code.isNotBlank() && message.isNotBlank() -> "$code: $message"
        code.isNotBlank() -> code
        message.isNotBlank() -> message
        else -> ""
    }

    private fun buildLogSummary(
        statusCode: Int,
        parsed: AiParsedError,
        safeRaw: String,
    ): String {
        val parts = buildList {
            add("HTTP $statusCode")
            if (parsed.code.isNotBlank()) add("code=${parsed.code}")
            if (parsed.type.isNotBlank()) add("type=${parsed.type}")
            if (parsed.message.isNotBlank()) add("msg=${parsed.message}")
        }
        val structured = parts.joinToString(" | ")
        val rawSnippet = if (safeRaw.isNotBlank()) {
            " | raw=${truncate(safeRaw, MAX_LOG_BODY_LENGTH)}"
        } else {
            ""
        }
        return truncate(OjoAppLogger.redact(structured + rawSnippet), MAX_LOG_BODY_LENGTH + 120)
    }

    private fun buildInlineLogSummary(parsed: AiParsedError): String {
        val parts = buildList {
            add("inline_error")
            if (parsed.code.isNotBlank()) add("code=${parsed.code}")
            if (parsed.type.isNotBlank()) add("type=${parsed.type}")
            if (parsed.message.isNotBlank()) add("msg=${parsed.message}")
        }
        return truncate(OjoAppLogger.redact(parts.joinToString(" | ")), MAX_LOG_BODY_LENGTH)
    }

    private fun sanitizeSingleLine(raw: String): String {
        if (raw.isBlank()) return ""
        return OjoAppLogger.redact(raw)
            .replace(WHITESPACE_REGEX, " ")
            .trim()
    }

    private fun truncate(text: String, maxLen: Int): String {
        if (maxLen <= 0) return ""
        return if (text.length <= maxLen) text else text.take((maxLen - 1).coerceAtLeast(1)) + "…"
    }

    private fun JsonElement?.asCleanString(): String {
        val p = this as? JsonPrimitive ?: return ""
        if (p is JsonNull) return ""
        val value = p.contentOrNull?.trim().orEmpty()
        return if (value.equals("null", ignoreCase = true)) "" else value
    }

    private val WHITESPACE_REGEX = Regex("""\s+""")
}
