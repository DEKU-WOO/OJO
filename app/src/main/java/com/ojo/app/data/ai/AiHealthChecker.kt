package com.ojo.app.data.ai

import android.os.SystemClock
import com.ojo.app.diagnostics.OjoAppLogger
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import java.io.InterruptedIOException
import java.net.ConnectException
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import java.time.LocalDate
import java.util.concurrent.atomic.AtomicBoolean
import javax.net.ssl.SSLException

data class AiHealthCheckResult(
    val nodeId: String,
    val status: AiHealthStatus,
    val latencyMs: Long?,
    val detectedVision: Boolean?,
    val errorMessage: String?,
    val checkedAt: Long,
)

/**
 * Automated health & modality probe engine using a 1×1 pixel Base64 PNG payload.
 *
 * Probe sequence per node:
 * 1. Sends `max_tokens = 1` Chat Completions request with an embedded 1×1 PNG data URI.
 *    - HTTP 200 with valid JSON response body -> multimodal (`supportsVision = true`),
 *      GREEN (`< 2500ms`) or YELLOW (`>= 2500ms`).
 *    - Fatal non-modality error (401/403/404/429/5xx/timeout/DNS/SSL) -> immediate RED circuit break.
 * 2. If rejected due to unsupported image/vision input (HTTP 400/415/422 or modality error message),
 *    automatically retries once with a pure-text `max_tokens = 1` probe:
 *    - HTTP 200 with valid JSON response body -> text-only (`supportsVision = false`),
 *      GREEN (`< 2500ms`) or YELLOW (`>= 2500ms`).
 *    - Otherwise -> RED with concise Chinese diagnostic message.
 */
class AiHealthChecker(
    private val aiHttpClient: AiHttpClient,
    private val aiPreferences: AiPreferencesRepository,
) {
    private val json = Json {
        ignoreUnknownKeys = true
        isLenient = true
    }

    private val batchMutex = Mutex()
    private val coldStartAttempted = AtomicBoolean(false)

    private val _isCheckingAll = MutableStateFlow(false)
    val isCheckingAll: StateFlow<Boolean> = _isCheckingAll.asStateFlow()

    private val _checkingNodeIds = MutableStateFlow<Set<String>>(emptySet())
    val checkingNodeIds: StateFlow<Set<String>> = _checkingNodeIds.asStateFlow()

    suspend fun checkNode(
        node: AiProviderConfig,
        persistResult: Boolean = true,
    ): AiHealthCheckResult = withContext(Dispatchers.IO) {
        val checkedAt = System.currentTimeMillis()
        val endpoint = AiHttpClient.normalizeChatCompletionsUrl(node.baseUrl)
        val model = node.modelName.trim()
        val apiKey = node.apiKey.trim()

        if (endpoint.isBlank()) {
            return@withContext finishResult(
                node = node,
                persistResult = persistResult,
                result = AiHealthCheckResult(
                    nodeId = node.id,
                    status = AiHealthStatus.RED,
                    latencyMs = null,
                    detectedVision = null,
                    errorMessage = "Base URL 为空",
                    checkedAt = checkedAt,
                ),
            )
        }
        if (apiKey.isBlank()) {
            return@withContext finishResult(
                node = node,
                persistResult = persistResult,
                result = AiHealthCheckResult(
                    nodeId = node.id,
                    status = AiHealthStatus.RED,
                    latencyMs = null,
                    detectedVision = null,
                    errorMessage = "API Key 为空",
                    checkedAt = checkedAt,
                ),
            )
        }
        if (model.isBlank()) {
            return@withContext finishResult(
                nodeId = node.id,
                persistResult = persistResult,
                result = AiHealthCheckResult(
                    nodeId = node.id,
                    status = AiHealthStatus.RED,
                    latencyMs = null,
                    detectedVision = null,
                    errorMessage = "模型名称为空",
                    checkedAt = checkedAt,
                ),
            )
        }

        _checkingNodeIds.update { it + node.id }
        try {
            // Step 1: 1×1 PNG multimodal probe
            val visionPayload = buildVisionProbeJson(model)
            val visionStart = SystemClock.elapsedRealtime()
            val visionResp = try {
                aiHttpClient.postChatCompletions(
                    endpointUrl = endpoint,
                    apiKey = apiKey,
                    requestBodyJson = visionPayload,
                )
            } catch (t: Throwable) {
                val errMsg = formatNetworkError(t)
                OjoAppLogger.w(TAG, "节点体检失败(${node.name}): $errMsg")
                return@withContext finishResult(
                    nodeId = node.id,
                    persistResult = persistResult,
                    result = AiHealthCheckResult(
                        nodeId = node.id,
                        status = AiHealthStatus.RED,
                        latencyMs = null,
                        detectedVision = null,
                        errorMessage = errMsg,
                        checkedAt = checkedAt,
                    ),
                )
            }
            val visionLatency = (SystemClock.elapsedRealtime() - visionStart).coerceAtLeast(1L)

            if (visionResp.isSuccessful && isValidCompletionResponse(visionResp.body)) {
                val status = classifyLatency(visionLatency)
                return@withContext finishResult(
                    nodeId = node.id,
                    persistResult = persistResult,
                    result = AiHealthCheckResult(
                        nodeId = node.id,
                        status = status,
                        latencyMs = visionLatency,
                        detectedVision = true,
                        errorMessage = null,
                        checkedAt = checkedAt,
                    ),
                )
            }

            // Decide whether to fall back to text-only probe or fail fast
            if (!shouldFallbackToTextProbe(visionResp)) {
                val errMsg = extractConciseHttpError(visionResp.code, visionResp.body)
                OjoAppLogger.w(TAG, "节点体检熔断(${node.name}): $errMsg")
                return@withContext finishResult(
                    nodeId = node.id,
                    persistResult = persistResult,
                    result = AiHealthCheckResult(
                        nodeId = node.id,
                        status = AiHealthStatus.RED,
                        latencyMs = visionLatency,
                        detectedVision = null,
                        errorMessage = errMsg,
                        checkedAt = checkedAt,
                    ),
                )
            }

            // Step 2: Text-only fallback probe
            val textPayload = buildTextProbeJson(model)
            val textStart = SystemClock.elapsedRealtime()
            val textResp = try {
                aiHttpClient.postChatCompletions(
                    endpointUrl = endpoint,
                    apiKey = apiKey,
                    requestBodyJson = textPayload,
                )
            } catch (t: Throwable) {
                val errMsg = formatNetworkError(t)
                OjoAppLogger.w(TAG, "纯文本回退体检失败(${node.name}): $errMsg")
                return@withContext finishResult(
                    nodeId = node.id,
                    persistResult = persistResult,
                    result = AiHealthCheckResult(
                        nodeId = node.id,
                        status = AiHealthStatus.RED,
                        latencyMs = null,
                        detectedVision = null,
                        errorMessage = errMsg,
                        checkedAt = checkedAt,
                    ),
                )
            }
            val textLatency = (SystemClock.elapsedRealtime() - textStart).coerceAtLeast(1L)

            if (textResp.isSuccessful && isValidCompletionResponse(textResp.body)) {
                val status = classifyLatency(textLatency)
                return@withContext finishResult(
                    nodeId = node.id,
                    persistResult = persistResult,
                    result = AiHealthCheckResult(
                        nodeId = node.id,
                        status = status,
                        latencyMs = textLatency,
                        detectedVision = false,
                        errorMessage = null,
                        checkedAt = checkedAt,
                    ),
                )
            }

            val errMsg = extractConciseHttpError(textResp.code, textResp.body)
            OjoAppLogger.w(TAG, "纯文本回退体检仍失败(${node.name}): $errMsg")
            finishResult(
                nodeId = node.id,
                persistResult = persistResult,
                result = AiHealthCheckResult(
                    nodeId = node.id,
                    status = AiHealthStatus.RED,
                    latencyMs = textLatency,
                    detectedVision = null,
                    errorMessage = errMsg,
                    checkedAt = checkedAt,
                ),
            )
        } finally {
            _checkingNodeIds.update { it - node.id }
        }
    }

    /**
     * Checks all nodes (or only enabled nodes) sequentially with [delayBetweenMs] spacing.
     */
    suspend fun checkAllNodes(
        onlyEnabled: Boolean = false,
        delayBetweenMs: Long = SERIAL_INTERVAL_MS,
    ): List<AiHealthCheckResult> = withContext(Dispatchers.IO) {
        batchMutex.withLock {
            val prefs = aiPreferences.state.first()
            val targets = if (onlyEnabled) {
                prefs.customApiNodes.filter { it.isEnabled }
            } else {
                prefs.customApiNodes
            }
            if (targets.isEmpty()) return@withLock emptyList()

            _isCheckingAll.value = true
            val results = mutableListOf<AiHealthCheckResult>()
            try {
                targets.forEachIndexed { index, node ->
                    if (index > 0 && delayBetweenMs > 0L) {
                        delay(delayBetweenMs)
                    }
                    results += checkNode(node, persistResult = true)
                }
                val green = results.count { it.status == AiHealthStatus.GREEN }
                val yellow = results.count { it.status == AiHealthStatus.YELLOW }
                val red = results.count { it.status == AiHealthStatus.RED }
                aiPreferences.setLastHealthCheckDate(LocalDate.now().toString())
                OjoAppLogger.i(
                    TAG,
                    "AI 节点全部体检完成: 共 ${results.size} 个 (绿=$green, 黄=$yellow, 红=$red)",
                )
            } finally {
                _isCheckingAll.value = false
            }
            results
        }
    }

    /**
     * Runs the silent daily first cold-start health check strictly when:
     * - `aiEnabled == true`
     * - `aiEngineMode == CUSTOM_API`
     * - At least one node is enabled
     * - `lastHealthCheckDate != today (YYYY-MM-DD)`
     *
     * Never executes probes when in SYSTEM_AI mode.
     */
    suspend fun runDailyColdStartCheckIfNeeded(): Unit = withContext(Dispatchers.IO) {
        if (!coldStartAttempted.compareAndSet(false, true)) return@withContext

        val prefs = aiPreferences.state.first()
        if (!prefs.aiEnabled || prefs.aiEngineMode != AiEngineMode.CUSTOM_API) {
            return@withContext
        }
        val enabledNodes = prefs.customApiNodes.filter { it.isEnabled }
        if (enabledNodes.isEmpty()) {
            return@withContext
        }
        val today = LocalDate.now().toString()
        if (prefs.lastHealthCheckDate == today) {
            return@withContext
        }

        OjoAppLogger.i(TAG, "触发每日首次冷启动后台节点复测: 待测 ${enabledNodes.size} 个启用节点")
        val results = checkAllNodes(onlyEnabled = true, delayBetweenMs = SERIAL_INTERVAL_MS)
        if (results.isNotEmpty()) {
            val green = results.count { it.status == AiHealthStatus.GREEN }
            val yellow = results.count { it.status == AiHealthStatus.YELLOW }
            val red = results.count { it.status == AiHealthStatus.RED }
            OjoAppLogger.i(
                TAG,
                "每日首次冷启动后台复测摘要($today): 共 ${results.size} 个 (绿=$green, 黄=$yellow, 红=$red)",
            )
        }
    }

    private suspend fun finishResult(
        node: AiProviderConfig,
        persistResult: Boolean,
        result: AiHealthCheckResult,
    ): AiHealthCheckResult = finishResult(node.id, persistResult, result)

    private suspend fun finishResult(
        nodeId: String,
        persistResult: Boolean,
        result: AiHealthCheckResult,
    ): AiHealthCheckResult {
        if (persistResult) {
            aiPreferences.updateNodeHealth(
                nodeId = nodeId,
                status = result.status,
                latencyMs = result.latencyMs,
                error = result.errorMessage,
                detectedVision = result.detectedVision,
                checkedAt = result.checkedAt,
            )
        }
        return result
    }

    private fun classifyLatency(latencyMs: Long): AiHealthStatus =
        if (latencyMs < YELLOW_THRESHOLD_MS) AiHealthStatus.GREEN else AiHealthStatus.YELLOW

    private fun buildVisionProbeJson(model: String): String = buildJsonObject {
        put("model", model)
        put("max_tokens", 1)
        put(
            "messages",
            buildJsonArray {
                add(
                    buildJsonObject {
                        put("role", "user")
                        put(
                            "content",
                            buildJsonArray {
                                add(
                                    buildJsonObject {
                                        put("type", "text")
                                        put("text", "ok")
                                    },
                                )
                                add(
                                    buildJsonObject {
                                        put("type", "image_url")
                                        put(
                                            "image_url",
                                            buildJsonObject {
                                                put("url", PROBE_1X1_PNG_DATA_URI)
                                            },
                                        )
                                    },
                                )
                            },
                        )
                    },
                )
            },
        )
    }.toString()

    private fun buildTextProbeJson(model: String): String = buildJsonObject {
        put("model", model)
        put("max_tokens", 1)
        put(
            "messages",
            buildJsonArray {
                add(
                    buildJsonObject {
                        put("role", "user")
                        put("content", "ok")
                    },
                )
            },
        )
    }.toString()

    private fun isValidCompletionResponse(body: String): Boolean {
        if (body.isBlank()) return false
        val root = runCatching { json.parseToJsonElement(body).jsonObject }.getOrNull() ?: return false
        val errorEl = root["error"]
        if (errorEl != null && errorEl !is JsonNull) return false
        val choices = root["choices"] as? JsonArray
        if (choices != null && choices.isNotEmpty()) return true
        val id = (root["id"] as? JsonPrimitive)?.contentOrNull
        return !id.isNullOrBlank()
    }

    private fun shouldFallbackToTextProbe(response: AiHttpResponse): Boolean {
        val code = response.code
        // Auth, permission, not-found, quota, and server errors fail immediately
        if (code in setOf(401, 403, 404, 429) || code >= 500) {
            return false
        }
        val lower = response.body.lowercase()
        // If 400/422 explicitly complains about credentials/quota/missing model, do not waste a 2nd call
        val isFatalBusinessError = lower.contains("invalid api key") ||
            lower.contains("incorrect api key") ||
            lower.contains("authentication") ||
            lower.contains("unauthorized") ||
            lower.contains("insufficient_quota") ||
            lower.contains("quota exceeded") ||
            (lower.contains("model") && (lower.contains("not found") || lower.contains("does not exist")))
        if (isFatalBusinessError) {
            return false
        }
        if (code in setOf(400, 415, 422)) {
            return true
        }
        // Handle non-standard APIs returning HTTP 200 with an error JSON mentioning vision/image
        return lower.contains("image") ||
            lower.contains("vision") ||
            lower.contains("multimodal") ||
            lower.contains("image_url") ||
            lower.contains("content must be a string") ||
            lower.contains("expected string") ||
            lower.contains("unsupported")
    }

    private fun formatNetworkError(t: Throwable): String = when (t) {
        is UnknownHostException -> "域名无法解析"
        is SocketTimeoutException, is InterruptedIOException -> "连接超时"
        is ConnectException -> "连接被拒绝"
        is SSLException -> "SSL 握手失败"
        else -> t.message?.take(32)?.ifBlank { "网络异常" } ?: "网络异常"
    }

    private fun extractConciseHttpError(code: Int, body: String): String = when (code) {
        401 -> "401 密钥无效"
        403 -> "403 权限不足"
        404 -> "404 模型不存在"
        429 -> "429 额度不足"
        in 500..599 -> "$code 服务异常"
        else -> {
            val detail = extractJsonErrorMessage(body)
            if (detail.isNotBlank()) {
                val safeDetail = OjoAppLogger.redact(detail).replace('\n', ' ').trim()
                val short = if (safeDetail.length > 36) safeDetail.take(36) + "…" else safeDetail
                "$code $short"
            } else {
                "$code 请求失败"
            }
        }
    }

    private fun extractJsonErrorMessage(body: String): String {
        if (body.isBlank()) return ""
        val root = runCatching { json.parseToJsonElement(body).jsonObject }.getOrNull() ?: return ""
        val errEl = root["error"]
        return when (errEl) {
            is JsonObject -> errEl["message"]?.jsonPrimitive?.contentOrNull.orEmpty()
            is JsonPrimitive -> errEl.contentOrNull.orEmpty()
            else -> root["message"]?.jsonPrimitive?.contentOrNull.orEmpty()
        }
    }

    companion object {
        private const val TAG = "AI"
        private const val YELLOW_THRESHOLD_MS = 2_500L
        private const val SERIAL_INTERVAL_MS = 300L

        /**
         * Built-in 1×1 pixel solid PNG encoded as Base64 data URI for zero-cost vision probing.
         */
        const val PROBE_1X1_PNG_DATA_URI =
            "data:image/png;base64,iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAYAAAAfFcSJAAAADUlEQVR42mP8z8BQDwAEhQGAhKmMIQAAAABJRU5ErkJggg=="
    }
}
