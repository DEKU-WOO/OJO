package com.ojo.app.data.ai

import android.util.Base64
import com.ojo.app.diagnostics.OjoAppLogger
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import okhttp3.Call
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.io.File
import java.io.InterruptedIOException
import java.net.ConnectException
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import javax.net.ssl.SSLException

enum class AiChatRole(val wireValue: String) {
    SYSTEM("system"),
    USER("user"),
    ASSISTANT("assistant"),
}

data class AiWireMessage(
    val role: AiChatRole,
    val text: String,
    val imageDataUri: String? = null,
)

data class AiParsedReply(
    val bodyText: String,
    val recommendedComments: List<String>,
)

/**
 * OpenAI-compatible SSE streaming chat engine with automatic pre-first-byte failover.
 *
 * - Strictly reuses the standalone [AiHttpClient] (no Weibo cookies, headers, captcha, or proxy).
 * - Converts local preprocessed JPEG files (`AiMediaPreprocessor`) into Base64 `data:image/jpeg;base64,...`
 *   payloads; never sends Sina anti-hotlink URLs.
 * - Parses SSE `data: {...}` chunks line-by-line via Okio `BufferedSource` until `data: [DONE]`.
 * - Surfaces both `delta.reasoning_content` (DeepSeek-R1 / thinking models) and `delta.content`.
 * - Automatically fails over to the next candidate in [AiRoutingEngine.selectCandidateChain]
 *   whenever a node times out or returns non-2xx BEFORE emitting any byte.
 * - Supports instant stop via coroutine `Job.cancel()` + OkHttp `Call.cancel()`.
 */
class AiChatEngine(
    private val aiHttpClient: AiHttpClient,
    private val aiRoutingEngine: AiRoutingEngine,
) {
    private val json = Json {
        ignoreUnknownKeys = true
        isLenient = true
    }

    suspend fun encodeImageFileToDataUri(file: File?): String? = withContext(Dispatchers.IO) {
        if (file == null || !file.exists() || !file.isFile || file.length() <= 0L) {
            return@withContext null
        }
        runCatching {
            val bytes = file.readBytes()
            val b64 = Base64.encodeToString(bytes, Base64.NO_WRAP)
            "data:image/jpeg;base64,$b64"
        }.onFailure { t ->
            OjoAppLogger.w(TAG, "AI 图片 Base64 编码失败: ${t.message}")
        }.getOrNull()
    }

    suspend fun resolveCandidates(
        requiresVision: Boolean,
        overrideNodeId: String? = null,
        allNodes: List<AiProviderConfig>,
    ): List<AiProviderConfig> {
        val routed = aiRoutingEngine.selectCandidateChain(requiresVision = requiresVision)
        if (overrideNodeId.isNullOrBlank()) {
            return routed
        }
        val locked = allNodes.firstOrNull { it.id == overrideNodeId } ?: return routed
        if (requiresVision && !locked.supportsVision) {
            // Respect explicit user choice if they deliberately switched, while keeping vision nodes as fallback
            return listOf(locked) + routed.filterNot { it.id == locked.id }
        }
        return listOf(locked) + routed.filterNot { it.id == locked.id }
    }

    suspend fun streamChat(
        candidates: List<AiProviderConfig>,
        messages: List<AiWireMessage>,
        onNodeSelected: suspend (AiProviderConfig) -> Unit,
        onFailover: suspend (from: AiProviderConfig, to: AiProviderConfig, reason: String) -> Unit,
        onReasoningDelta: suspend (String) -> Unit,
        onContentDelta: suspend (String) -> Unit,
        onCompleted: suspend (node: AiProviderConfig) -> Unit,
        onError: suspend (message: String, lastNode: AiProviderConfig?) -> Unit,
    ) = withContext(Dispatchers.IO) {
        if (candidates.isEmpty()) {
            onError("没有可用的自定义 API 节点，请先前往 AI 助手设置添加并启用节点", null)
            return@withContext
        }

        var lastErrorMsg = "连接失败"
        var lastNode: AiProviderConfig? = null

        for (index in candidates.indices) {
            currentCoroutineContext().ensureActive()
            val node = candidates[index]
            lastNode = node
            onNodeSelected(node)

            val endpoint = AiHttpClient.normalizeChatCompletionsUrl(node.baseUrl)
            if (endpoint.isBlank() || node.modelName.isBlank()) {
                lastErrorMsg = "节点配置不完整（缺少 Base URL 或模型名）"
                if (index < candidates.lastIndex) {
                    onFailover(node, candidates[index + 1], lastErrorMsg)
                }
                continue
            }

            val payloadJson = buildChatRequestJson(
                model = node.modelName.trim(),
                messages = messages,
                stream = true,
            )
            val reqBuilder = Request.Builder()
                .url(endpoint)
                .header("Accept", "text/event-stream, application/json")
                .header("Content-Type", "application/json; charset=utf-8")
                .header("Cache-Control", "no-cache")
                .post(payloadJson.toRequestBody(JSON_MEDIA_TYPE))

            val cleanKey = node.apiKey.trim()
            if (cleanKey.isNotEmpty()) {
                reqBuilder.header("Authorization", "Bearer $cleanKey")
            }

            val call = aiHttpClient.okHttpClient.newCall(reqBuilder.build())
            val jobHandle = currentCoroutineContext().let { ctx ->
                ctx[kotlinx.coroutines.Job]?.invokeOnCompletion { cause ->
                    if (cause is CancellationException) {
                        runCatching { call.cancel() }
                    }
                }
            }

            var emittedAnyByte = false
            try {
                val result = executeAndParseStream(
                    call = call,
                    onFirstByte = { emittedAnyByte = true },
                    onReasoningDelta = onReasoningDelta,
                    onContentDelta = onContentDelta,
                )
                if (result == null) {
                    OjoAppLogger.i(TAG, "AI 流式输出完成: ${node.name} (${node.modelName})")
                    onCompleted(node)
                    return@withContext
                } else {
                    lastErrorMsg = result
                    OjoAppLogger.w(TAG, "AI 节点响应异常(${node.name}): $result")
                    if (!emittedAnyByte && index < candidates.lastIndex) {
                        onFailover(node, candidates[index + 1], result)
                        continue
                    }
                    onError(result, node)
                    return@withContext
                }
            } catch (cancel: CancellationException) {
                runCatching { call.cancel() }
                throw cancel
            } catch (t: Throwable) {
                if (!currentCoroutineContext().let { it[kotlinx.coroutines.Job]?.isActive ?: true }) {
                    throw CancellationException("AI stream cancelled", t)
                }
                val friendlyErr = formatNetworkError(t)
                lastErrorMsg = friendlyErr
                OjoAppLogger.w(TAG, "AI 节点流式请求失败(${node.name}): $friendlyErr")
                if (!emittedAnyByte && index < candidates.lastIndex) {
                    onFailover(node, candidates[index + 1], friendlyErr)
                    continue
                }
                onError(friendlyErr, node)
                return@withContext
            } finally {
                jobHandle?.dispose()
            }
        }

        onError("所有候选节点均不可用（最后错误：$lastErrorMsg）", lastNode)
    }

    /**
     * Returns `null` on clean stream completion, or a concise Chinese error message on HTTP/body failure.
     */
    private suspend fun executeAndParseStream(
        call: Call,
        onFirstByte: () -> Unit,
        onReasoningDelta: suspend (String) -> Unit,
        onContentDelta: suspend (String) -> Unit,
    ): String? {
        call.execute().use { response ->
            if (!response.isSuccessful) {
                val errBody = runCatching { response.body.string() }.getOrDefault("")
                return extractConciseHttpError(response.code, errBody)
            }

            val contentType = response.header("Content-Type").orEmpty().lowercase()
            if (contentType.contains("application/json") && !contentType.contains("event-stream")) {
                val bodyText = runCatching { response.body.string() }.getOrDefault("")
                return parseNonStreamJsonReply(bodyText, onFirstByte, onReasoningDelta, onContentDelta)
            }

            val source = response.body.source()
            var receivedDone = false
            while (true) {
                currentCoroutineContext().ensureActive()
                val rawLine = source.readUtf8Line() ?: break
                val line = rawLine.trim()
                if (line.isEmpty() || line.startsWith(":")) continue

                if (line.startsWith("data:")) {
                    val data = line.removePrefix("data:").trim()
                    if (data == "[DONE]") {
                        receivedDone = true
                        break
                    }
                    if (data.isEmpty()) continue
                    val parsed = parseSseChunk(data)
                    if (parsed.errorMessage != null) {
                        return parsed.errorMessage
                    }
                    if (!parsed.reasoning.isNullOrEmpty()) {
                        onFirstByte()
                        onReasoningDelta(parsed.reasoning)
                    }
                    if (!parsed.content.isNullOrEmpty()) {
                        onFirstByte()
                        onContentDelta(parsed.content)
                    }
                } else if (line.startsWith("{") && !receivedDone) {
                    // Some proxies emit plain JSON error body without SSE prefix
                    val parsed = parseSseChunk(line)
                    if (parsed.errorMessage != null) {
                        return parsed.errorMessage
                    }
                    if (!parsed.content.isNullOrEmpty()) {
                        onFirstByte()
                        onContentDelta(parsed.content)
                    }
                }
            }
            return null
        }
    }

    private suspend fun parseNonStreamJsonReply(
        bodyText: String,
        onFirstByte: () -> Unit,
        onReasoningDelta: suspend (String) -> Unit,
        onContentDelta: suspend (String) -> Unit,
    ): String? {
        if (bodyText.isBlank()) return "接口返回空响应"
        val root = runCatching { json.parseToJsonElement(bodyText).jsonObject }.getOrNull()
            ?: return "响应格式无效"
        val errMsg = extractJsonErrorMessage(root)
        if (errMsg.isNotBlank()) return errMsg

        val choices = root["choices"] as? JsonArray ?: return "响应缺少 choices 字段"
        val first = choices.firstOrNull() as? JsonObject ?: return "模型未返回内容"
        val message = first["message"] as? JsonObject ?: first["delta"] as? JsonObject
        val reasoning = message?.get("reasoning_content")?.let { it as? JsonPrimitive }?.contentOrNull
            ?: message?.get("reasoning")?.let { it as? JsonPrimitive }?.contentOrNull
        val content = message?.get("content")?.let { it as? JsonPrimitive }?.contentOrNull

        if (!reasoning.isNullOrEmpty()) {
            onFirstByte()
            onReasoningDelta(reasoning)
        }
        if (!content.isNullOrEmpty()) {
            onFirstByte()
            onContentDelta(content)
        }
        return null
    }

    private data class SseDelta(
        val reasoning: String? = null,
        val content: String? = null,
        val errorMessage: String? = null,
    )

    private fun parseSseChunk(jsonPayload: String): SseDelta {
        val root = runCatching { json.parseToJsonElement(jsonPayload).jsonObject }.getOrNull()
            ?: return SseDelta()
        val err = extractJsonErrorMessage(root)
        if (err.isNotBlank()) {
            return SseDelta(errorMessage = err)
        }
        val choices = root["choices"] as? JsonArray ?: return SseDelta()
        val first = choices.firstOrNull() as? JsonObject ?: return SseDelta()
        val delta = first["delta"] as? JsonObject ?: first["message"] as? JsonObject ?: return SseDelta()

        val reasoning = (delta["reasoning_content"] as? JsonPrimitive)?.contentOrNull
            ?: (delta["reasoning"] as? JsonPrimitive)?.contentOrNull
        val content = (delta["content"] as? JsonPrimitive)?.contentOrNull
        return SseDelta(reasoning = reasoning, content = content)
    }

    private fun buildChatRequestJson(
        model: String,
        messages: List<AiWireMessage>,
        stream: Boolean,
    ): String = buildJsonObject {
        put("model", model)
        put("stream", stream)
        put(
            "messages",
            buildJsonArray {
                messages.forEach { msg ->
                    add(
                        buildJsonObject {
                            put("role", msg.role.wireValue)
                            if (!msg.imageDataUri.isNullOrBlank()) {
                                put(
                                    "content",
                                    buildJsonArray {
                                        add(
                                            buildJsonObject {
                                                put("type", "text")
                                                put("text", msg.text)
                                            },
                                        )
                                        add(
                                            buildJsonObject {
                                                put("type", "image_url")
                                                put(
                                                    "image_url",
                                                    buildJsonObject {
                                                        put("url", msg.imageDataUri)
                                                    },
                                                )
                                            },
                                        )
                                    },
                                )
                            } else {
                                put("content", msg.text)
                            }
                        },
                    )
                }
            },
        )
    }.toString()

    private fun formatNetworkError(t: Throwable): String = when (t) {
        is UnknownHostException -> "域名无法解析"
        is SocketTimeoutException, is InterruptedIOException -> "连接超时"
        is ConnectException -> "连接被拒绝"
        is SSLException -> "SSL 握手失败"
        else -> OjoAppLogger.redact(t.message.orEmpty()).take(40).ifBlank { "网络异常" }
    }

    private fun extractConciseHttpError(code: Int, body: String): String = when (code) {
        401 -> "401 密钥无效"
        403 -> "403 权限不足"
        404 -> "404 模型或路径不存在"
        429 -> "429 额度不足或限流"
        in 500..599 -> "$code 服务暂时异常"
        else -> {
            val detail = runCatching { json.parseToJsonElement(body).jsonObject }
                .getOrNull()
                ?.let { extractJsonErrorMessage(it) }
                .orEmpty()
            if (detail.isNotBlank()) {
                val safe = OjoAppLogger.redact(detail).replace('\n', ' ').trim()
                "$code ${if (safe.length > 42) safe.take(42) + "…" else safe}"
            } else {
                "$code 请求失败"
            }
        }
    }

    private fun extractJsonErrorMessage(root: JsonObject): String {
        val errEl = root["error"] ?: return ""
        return when (errEl) {
            is JsonObject -> errEl["message"]?.jsonPrimitive?.contentOrNull.orEmpty()
            is JsonPrimitive -> errEl.contentOrNull.orEmpty()
            else -> ""
        }
    }

    companion object {
        private const val TAG = "AI"
        private val JSON_MEDIA_TYPE = "application/json; charset=utf-8".toMediaType()

        const val COMMENT_SECTION_MARKER = "【神评推荐】"

        const val DEFAULT_POST_SYSTEM_PROMPT =
            "你是 OJO（大眼仔）微博阅读客户端内置的 AI 吃瓜助手。回答保持简洁、克制、可读，使用简体中文与轻量 Markdown 要点。" +
                "首轮分析请先快速总结核心事件与关键看点，并在回答最末尾另起一行严格使用 `【神评推荐】` 作为标题，" +
                "在下面按 `1. `、`2. `、`3. ` 列出 2~3 条不同风格、自然不油腻、可直接发送的短评（不要加多余引号）。"

        const val DEFAULT_IMAGE_SYSTEM_PROMPT =
            "你是 OJO（大眼仔）微博阅读客户端内置的多模态识图助手。请用简体中文简洁准确解读图片里的文字、主体与背景语境。" +
                "如果适合互动评论，请在回答末尾另起一行使用 `【神评推荐】` 并列出 2~3 条 `1. `、`2. ` 短评候选。"

        const val DEFAULT_SELECTION_SYSTEM_PROMPT =
            "你是 OJO（大眼仔）微博阅读客户端内置的 AI 助手。用户长按选中了微博或评论中的一段文字进行提问。" +
                "请用简洁清晰的简体中文直接解释其含义、背景语境、出处或网络梗，不要啰嗦套话。"

        private val MARKER_REGEX = Regex("""(?:#{1,4}\s*|\*{1,2})?【神评推荐】(?:\*{1,2})?\s*""")
        private val LIST_PREFIX_REGEX = Regex("""^(?:\d+[.、)）]\s*|[-*•]\s*)""")
        private val STYLE_LABEL_PREFIX_REGEX = Regex("""^(?:\*{1,2})?[^：:]{1,10}(?:\*{1,2})?[：:]\s*""")

        /**
         * Splits an AI reply into main body Markdown and structured recommended comment candidates
         * whenever the model emits a `【神评推荐】` block.
         */
        fun parseReplyWithComments(rawText: String): AiParsedReply {
            val match = MARKER_REGEX.find(rawText) ?: return AiParsedReply(
                bodyText = rawText.trim(),
                recommendedComments = emptyList(),
            )
            val before = rawText.substring(0, match.range.first).trimEnd()
            val after = rawText.substring(match.range.last + 1).trim()
            if (after.isBlank()) {
                return AiParsedReply(bodyText = before, recommendedComments = emptyList())
            }

            val candidates = after
                .lineSequence()
                .map { it.trim() }
                .filter { it.isNotBlank() && !it.startsWith("#") && !it.startsWith("---") }
                .mapNotNull { line ->
                    var cleaned = LIST_PREFIX_REGEX.replace(line, "").trim()
                    // Only strip short style tags like `幽默吐槽：` or `**理性吃瓜：**`
                    if (STYLE_LABEL_PREFIX_REGEX.containsMatchIn(cleaned) &&
                        !cleaned.startsWith("http") &&
                        cleaned.length > 10
                    ) {
                        val candidateWithoutLabel = STYLE_LABEL_PREFIX_REGEX.replaceFirst(cleaned, "").trim()
                        if (candidateWithoutLabel.length >= 4) {
                            cleaned = candidateWithoutLabel
                        }
                    }
                    cleaned = cleaned
                        .replace("**", "")
                        .trim()
                        .removeSurrounding("“", "”")
                        .removeSurrounding("\"", "\"")
                        .removeSurrounding("「", "」")
                        .trim()
                    cleaned.takeIf { it.length >= 2 }
                }
                .take(4)
                .toList()

            return AiParsedReply(
                bodyText = before,
                recommendedComments = candidates,
            )
        }
    }
}
