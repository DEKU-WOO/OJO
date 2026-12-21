package com.ojo.app.data.ai

import kotlinx.coroutines.suspendCancellableCoroutine
import okhttp3.Call
import okhttp3.Callback
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import java.io.IOException
import java.net.URI
import java.util.concurrent.TimeUnit
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

data class AiHttpResponse(
    val code: Int,
    val body: String,
    val isSuccessful: Boolean,
)

/**
 * Clean standalone OkHttpClient dedicated to custom OpenAI-compatible AI requests.
 *
 * Design redlines:
 * - Strictly NEVER reuses `WeiboHttpClient` (no Weibo cookies, UA, Referer, XSRF, or Captcha interceptor).
 * - Configures NO internal proxy (relies on external V2RayNG per-app / rule-based routing).
 * - 15s connect timeout / 60s read timeout (ready for Phase 4C slow-thinking SSE streaming).
 */
class AiHttpClient {
    val okHttpClient: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(15L, TimeUnit.SECONDS)
        .readTimeout(60L, TimeUnit.SECONDS)
        .writeTimeout(30L, TimeUnit.SECONDS)
        .retryOnConnectionFailure(true)
        .build()

    suspend fun postChatCompletions(
        endpointUrl: String,
        apiKey: String,
        requestBodyJson: String,
    ): AiHttpResponse {
        val requestBuilder = Request.Builder()
            .url(endpointUrl)
            .header("Accept", "application/json")
            .header("Content-Type", "application/json; charset=utf-8")
            .post(requestBodyJson.toRequestBody(JSON_MEDIA_TYPE))

        val cleanKey = apiKey.trim()
        if (cleanKey.isNotEmpty()) {
            requestBuilder.header("Authorization", "Bearer $cleanKey")
        }

        val call = okHttpClient.newCall(requestBuilder.build())
        return suspendCancellableCoroutine { continuation ->
            continuation.invokeOnCancellation {
                runCatching { call.cancel() }
            }
            call.enqueue(object : Callback {
                override fun onFailure(call: Call, e: IOException) {
                    if (continuation.isActive) {
                        continuation.resumeWithException(e)
                    }
                }

                override fun onResponse(call: Call, response: Response) {
                    response.use { resp ->
                        val bodyText = runCatching { resp.body?.string().orEmpty() }.getOrDefault("")
                        if (continuation.isActive) {
                            continuation.resume(
                                AiHttpResponse(
                                    code = resp.code,
                                    body = bodyText,
                                    isSuccessful = resp.isSuccessful,
                                ),
                            )
                        }
                    }
                }
            })
        }
    }

    companion object {
        private val JSON_MEDIA_TYPE = "application/json; charset=utf-8".toMediaType()
        private val VERSIONED_PATH_REGEX = Regex(""".*/v\d+(?:[a-z0-9_-]*)?$""", RegexOption.IGNORE_CASE)
        private const val CHAT_COMPLETIONS_SUFFIX = "/chat/completions"

        /**
         * Normalizes user-entered base URLs into a valid OpenAI-compatible `/chat/completions` endpoint.
         *
         * Examples:
         * - `https://api.deepseek.com` -> `https://api.deepseek.com/v1/chat/completions`
         * - `https://api.deepseek.com/v1/` -> `https://api.deepseek.com/v1/chat/completions`
         * - `https://api.deepseek.com/v1/chat/completions` -> unchanged
         * - `https://generativelanguage.googleapis.com/v1beta/openai`
         *   -> `https://generativelanguage.googleapis.com/v1beta/openai/chat/completions`
         * - `https://open.bigmodel.cn/api/paas/v4`
         *   -> `https://open.bigmodel.cn/api/paas/v4/chat/completions`
         * - `https://dashscope.aliyuncs.com/compatible-mode/v1`
         *   -> `https://dashscope.aliyuncs.com/compatible-mode/v1/chat/completions`
         */
        fun normalizeChatCompletionsUrl(rawBaseUrl: String): String {
            var clean = rawBaseUrl.trim().trimEnd('/')
            if (clean.isBlank()) return ""

            if (!clean.startsWith("http://", ignoreCase = true) &&
                !clean.startsWith("https://", ignoreCase = true)
            ) {
                clean = "https://$clean"
            }

            if (clean.endsWith(CHAT_COMPLETIONS_SUFFIX, ignoreCase = true)) {
                return clean
            }

            if (clean.endsWith("/v1beta/openai", ignoreCase = true) ||
                clean.endsWith("/v1/openai", ignoreCase = true) ||
                clean.endsWith("/compatible-mode/v1", ignoreCase = true) ||
                clean.endsWith("/api/paas/v4", ignoreCase = true) ||
                VERSIONED_PATH_REGEX.matches(clean)
            ) {
                return "$clean$CHAT_COMPLETIONS_SUFFIX"
            }

            val path = runCatching { URI(clean).path.orEmpty() }.getOrDefault("")
            return if (path.isBlank() || path == "/") {
                "$clean/v1$CHAT_COMPLETIONS_SUFFIX"
            } else {
                "$clean$CHAT_COMPLETIONS_SUFFIX"
            }
        }
    }
}
