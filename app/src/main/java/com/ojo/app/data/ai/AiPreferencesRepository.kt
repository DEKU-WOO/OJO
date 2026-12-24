package com.ojo.app.data.ai

import android.content.Context
import androidx.datastore.preferences.core.MutablePreferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import com.ojo.app.data.backup.AiNodeBackupItem
import com.ojo.app.data.backup.AiQuickPromptBackupItem
import com.ojo.app.data.backup.RestoreMode
import com.ojo.app.data.preferences.ojoDataStore
import com.ojo.app.data.session.KeystoreCrypto
import com.ojo.app.diagnostics.OjoAppLogger
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

enum class AiEngineMode(
    val storageValue: String,
    val label: String,
) {
    SYSTEM_AI("system_ai", "系统 AI"),
    CUSTOM_API("custom_api", "自定义 API");

    companion object {
        fun fromStorageValueOrNull(raw: String?): AiEngineMode? =
            entries.firstOrNull { it.storageValue.equals(raw?.trim(), ignoreCase = true) }

        fun fromStorageValue(raw: String?, fallback: AiEngineMode = SYSTEM_AI): AiEngineMode =
            fromStorageValueOrNull(raw) ?: fallback
    }
}

data class AiPreferencesState(
    val aiEnabled: Boolean = true,
    val aiEngineMode: AiEngineMode = AiEngineMode.SYSTEM_AI,
    val includeTopComments: Boolean = true,
    val hasExplicitEngineMode: Boolean = false,
    val customApiNodes: List<AiProviderConfig> = emptyList(),
    val routingMode: AiRoutingMode = AiRoutingMode.AUTO_FAILOVER,
    val lockedNodeId: String? = null,
    val lastHealthCheckDate: String = "",
    val hasSeenCustomApiGuide: Boolean = false,
    val quickPrompts: List<AiQuickPrompt> = AiQuickPrompt.defaults,
    val isHydrated: Boolean = false,
)

/**
 * Persisted wire format stored inside DataStore.
 * `apiKeyEncrypted` holds the Base64 AES-256-GCM ciphertext produced by [KeystoreCrypto].
 */
@Serializable
private data class PersistedAiProviderConfig(
    val id: String = "",
    val name: String = "",
    val baseUrl: String = "",
    val apiKeyEncrypted: String = "",
    val modelName: String = "",
    val supportsVision: Boolean = false,
    val visionManuallySet: Boolean = false,
    val healthStatus: AiHealthStatus = AiHealthStatus.UNTESTED,
    val latencyMs: Long? = null,
    val lastError: String? = null,
    val priority: Int = 0,
    val isEnabled: Boolean = true,
    val lastCheckedAt: Long? = null,
)

/**
 * DataStore-backed persistence for AI assistant preferences and custom OpenAI-compatible nodes.
 *
 * Security:
 * - Every node's `apiKey` is encrypted via Android Keystore (`KeystoreCrypto.encryptSecret`)
 *   under a dedicated alias before being written to DataStore.
 * - Never writes plaintext API keys to DataStore or logs.
 */
class AiPreferencesRepository(private val context: Context) {
    private val appContext = context.applicationContext

    private val json = Json {
        ignoreUnknownKeys = true
        isLenient = true
        encodeDefaults = true
    }

    private object Keys {
        val AI_ENABLED = booleanPreferencesKey("ai_enabled")
        val AI_ENGINE_MODE = stringPreferencesKey("ai_engine_mode")
        val INCLUDE_TOP_COMMENTS = booleanPreferencesKey("ai_include_top_comments")
        val CUSTOM_API_NODES_JSON = stringPreferencesKey("ai_custom_api_nodes_json")
        val ROUTING_MODE = stringPreferencesKey("ai_routing_mode")
        val LOCKED_NODE_ID = stringPreferencesKey("ai_locked_node_id")
        val LAST_HEALTH_CHECK_DATE = stringPreferencesKey("ai_last_health_check_date")
        val HAS_SEEN_CUSTOM_API_GUIDE = booleanPreferencesKey("ai_has_seen_custom_api_guide")
        val QUICK_PROMPTS_JSON = stringPreferencesKey("ai_quick_prompts_json")
    }

    val state: Flow<AiPreferencesState> = appContext.ojoDataStore.data.map { prefs ->
        val rawMode = prefs[Keys.AI_ENGINE_MODE]
        val parsedMode = AiEngineMode.fromStorageValueOrNull(rawMode)
        val parsedNodes = decodeNodes(prefs[Keys.CUSTOM_API_NODES_JSON].orEmpty())
        val parsedRouting = AiRoutingMode.fromStorageValue(
            raw = prefs[Keys.ROUTING_MODE],
            fallback = AiRoutingMode.AUTO_FAILOVER,
        )
        val lockedId = prefs[Keys.LOCKED_NODE_ID]?.takeIf { it.isNotBlank() }
        val parsedPrompts = decodeQuickPrompts(prefs[Keys.QUICK_PROMPTS_JSON].orEmpty())

        AiPreferencesState(
            aiEnabled = prefs[Keys.AI_ENABLED] ?: true,
            aiEngineMode = parsedMode ?: AiEngineMode.SYSTEM_AI,
            includeTopComments = prefs[Keys.INCLUDE_TOP_COMMENTS] ?: true,
            hasExplicitEngineMode = parsedMode != null,
            customApiNodes = parsedNodes,
            routingMode = parsedRouting,
            lockedNodeId = lockedId,
            lastHealthCheckDate = prefs[Keys.LAST_HEALTH_CHECK_DATE].orEmpty(),
            hasSeenCustomApiGuide = prefs[Keys.HAS_SEEN_CUSTOM_API_GUIDE] ?: false,
            quickPrompts = parsedPrompts,
            isHydrated = true,
        )
    }.flowOn(Dispatchers.IO)

    /**
     * Ensures first-launch users automatically default to [AiEngineMode.SYSTEM_AI]
     * when a supported system AI (e.g., Xiaomi XiaoAI) is detected, or
     * [AiEngineMode.CUSTOM_API] otherwise.
     */
    suspend fun ensureDefaultEngineModeInitialized(): AiEngineMode = withContext(Dispatchers.IO) {
        val current = state.first()
        if (current.hasExplicitEngineMode) return@withContext current.aiEngineMode

        val detected = SystemAiDispatcherRegistry.resolve(appContext)
        val initialMode = if (detected != null) AiEngineMode.SYSTEM_AI else AiEngineMode.CUSTOM_API
        appContext.ojoDataStore.edit { prefs ->
            if (prefs[Keys.AI_ENGINE_MODE] == null) {
                prefs[Keys.AI_ENGINE_MODE] = initialMode.storageValue
            }
        }
        OjoAppLogger.i(
            TAG,
            "首次启动初始化 AI 引擎模式 -> ${initialMode.label} (系统AI=${detected?.displayName ?: "未检测到"})",
        )
        initialMode
    }

    suspend fun setAiEnabled(enabled: Boolean) {
        appContext.ojoDataStore.edit { prefs ->
            prefs[Keys.AI_ENABLED] = enabled
        }
        OjoAppLogger.i(TAG, "AI 助手总开关 -> $enabled")
    }

    suspend fun setAiEngineMode(mode: AiEngineMode) {
        appContext.ojoDataStore.edit { prefs ->
            prefs[Keys.AI_ENGINE_MODE] = mode.storageValue
        }
        OjoAppLogger.i(TAG, "AI 引擎模式切换 -> ${mode.label}")
    }

    suspend fun setIncludeTopComments(enabled: Boolean) {
        appContext.ojoDataStore.edit { prefs ->
            prefs[Keys.INCLUDE_TOP_COMMENTS] = enabled
        }
        OjoAppLogger.i(TAG, "解析附带前 5 条高赞评论 -> $enabled")
    }

    suspend fun setRoutingMode(mode: AiRoutingMode) = withContext(Dispatchers.IO) {
        appContext.ojoDataStore.edit { prefs ->
            prefs[Keys.ROUTING_MODE] = mode.storageValue
            if (mode == AiRoutingMode.MANUAL_LOCK) {
                val nodes = decodeNodes(prefs[Keys.CUSTOM_API_NODES_JSON].orEmpty())
                val currentLocked = prefs[Keys.LOCKED_NODE_ID]
                if (nodes.isNotEmpty() && nodes.none { it.id == currentLocked }) {
                    val fallback = nodes.firstOrNull { it.isEnabled } ?: nodes.first()
                    prefs[Keys.LOCKED_NODE_ID] = fallback.id
                }
            }
        }
        OjoAppLogger.i(TAG, "自定义 API 路由模式切换 -> ${mode.label}")
    }

    suspend fun setLockedNodeId(nodeId: String?) = withContext(Dispatchers.IO) {
        appContext.ojoDataStore.edit { prefs ->
            if (nodeId.isNullOrBlank()) {
                prefs.remove(Keys.LOCKED_NODE_ID)
            } else {
                prefs[Keys.LOCKED_NODE_ID] = nodeId
                val nodes = decodeNodes(prefs[Keys.CUSTOM_API_NODES_JSON].orEmpty())
                val updated = nodes.map { node ->
                    if (node.id == nodeId && !node.isEnabled) node.copy(isEnabled = true) else node
                }
                if (updated != nodes) {
                    writeNodes(prefs, updated)
                }
            }
        }
    }

    suspend fun setLastHealthCheckDate(dateIso: String) = withContext(Dispatchers.IO) {
        appContext.ojoDataStore.edit { prefs ->
            prefs[Keys.LAST_HEALTH_CHECK_DATE] = dateIso
        }
    }

    suspend fun setHasSeenCustomApiGuide(seen: Boolean) = withContext(Dispatchers.IO) {
        appContext.ojoDataStore.edit { prefs ->
            prefs[Keys.HAS_SEEN_CUSTOM_API_GUIDE] = seen
        }
    }

    suspend fun upsertQuickPrompt(prompt: AiQuickPrompt) = withContext(Dispatchers.IO) {
        val clean = prompt.copy(
            id = prompt.id.ifBlank { AiProviderConfig.newId() },
            label = prompt.label.trim().ifBlank { "自定义指令" },
            prompt = prompt.prompt.trim(),
        )
        if (clean.prompt.isBlank()) return@withContext
        appContext.ojoDataStore.edit { prefs ->
            val current = decodeQuickPrompts(prefs[Keys.QUICK_PROMPTS_JSON].orEmpty()).toMutableList()
            val idx = current.indexOfFirst { it.id == clean.id }
            if (idx >= 0) {
                current[idx] = clean
            } else {
                current.add(clean)
            }
            prefs[Keys.QUICK_PROMPTS_JSON] = json.encodeToString(current)
        }
        OjoAppLogger.i(TAG, "已保存快捷指令: ${clean.label}")
    }

    suspend fun deleteQuickPrompt(promptId: String) = withContext(Dispatchers.IO) {
        appContext.ojoDataStore.edit { prefs ->
            val current = decodeQuickPrompts(prefs[Keys.QUICK_PROMPTS_JSON].orEmpty())
            val remaining = current.filterNot { it.id == promptId }
            prefs[Keys.QUICK_PROMPTS_JSON] = json.encodeToString(remaining)
        }
    }

    suspend fun resetQuickPromptsToDefault() = withContext(Dispatchers.IO) {
        appContext.ojoDataStore.edit { prefs ->
            prefs[Keys.QUICK_PROMPTS_JSON] = json.encodeToString(AiQuickPrompt.defaults)
        }
        OjoAppLogger.i(TAG, "已恢复默认 4 条 AI 快捷指令")
    }

    suspend fun upsertNode(node: AiProviderConfig) = withContext(Dispatchers.IO) {
        val trimmed = node.copy(
            id = node.id.ifBlank { AiProviderConfig.newId() },
            name = node.name.trim().ifBlank { node.modelName.trim().ifBlank { "未命名节点" } },
            baseUrl = node.baseUrl.trim(),
            apiKey = node.apiKey.trim(),
            modelName = node.modelName.trim(),
        )
        appContext.ojoDataStore.edit { prefs ->
            val existing = decodeNodes(prefs[Keys.CUSTOM_API_NODES_JSON].orEmpty()).toMutableList()
            val idx = existing.indexOfFirst { it.id == trimmed.id }
            if (idx >= 0) {
                val prev = existing[idx]
                existing[idx] = trimmed.copy(priority = prev.priority)
            } else {
                existing.add(trimmed.copy(priority = existing.size))
            }
            val normalized = normalizePriorities(existing)
            writeNodes(prefs, normalized)

            // Ensure MANUAL_LOCK always points to a valid node when adding the first node
            val routing = AiRoutingMode.fromStorageValue(prefs[Keys.ROUTING_MODE])
            val currentLocked = prefs[Keys.LOCKED_NODE_ID]
            if (routing == AiRoutingMode.MANUAL_LOCK &&
                (currentLocked.isNullOrBlank() || normalized.none { it.id == currentLocked })
            ) {
                prefs[Keys.LOCKED_NODE_ID] = trimmed.id
            }
        }
        OjoAppLogger.i(TAG, "已保存自定义 AI 节点: ${trimmed.name} (${trimmed.modelName})")
    }

    suspend fun updateNodeHealth(
        nodeId: String,
        status: AiHealthStatus,
        latencyMs: Long?,
        error: String?,
        detectedVision: Boolean?,
        checkedAt: Long,
    ) = withContext(Dispatchers.IO) {
        appContext.ojoDataStore.edit { prefs ->
            val nodes = decodeNodes(prefs[Keys.CUSTOM_API_NODES_JSON].orEmpty())
            var changed = false
            val updated = nodes.map { node ->
                if (node.id != nodeId) {
                    node
                } else {
                    changed = true
                    val nextVision = if (!node.visionManuallySet && detectedVision != null) {
                        detectedVision
                    } else {
                        node.supportsVision
                    }
                    node.copy(
                        supportsVision = nextVision,
                        healthStatus = status,
                        latencyMs = latencyMs,
                        lastError = error?.take(120),
                        lastCheckedAt = checkedAt,
                    )
                }
            }
            if (changed) {
                writeNodes(prefs, updated)
            }
        }
    }

    suspend fun toggleNodeEnabled(nodeId: String, enabled: Boolean) = withContext(Dispatchers.IO) {
        appContext.ojoDataStore.edit { prefs ->
            val nodes = decodeNodes(prefs[Keys.CUSTOM_API_NODES_JSON].orEmpty())
            val updated = nodes.map { node ->
                if (node.id == nodeId) node.copy(isEnabled = enabled) else node
            }
            writeNodes(prefs, updated)
        }
    }

    suspend fun toggleNodeVision(nodeId: String) = withContext(Dispatchers.IO) {
        var nextLabel = ""
        appContext.ojoDataStore.edit { prefs ->
            val nodes = decodeNodes(prefs[Keys.CUSTOM_API_NODES_JSON].orEmpty())
            val updated = nodes.map { node ->
                if (node.id == nodeId) {
                    val flipped = !node.supportsVision
                    nextLabel = "${node.name} -> ${if (flipped) "多模态" else "纯文字"} (手动覆盖)"
                    node.copy(supportsVision = flipped, visionManuallySet = true)
                } else {
                    node
                }
            }
            writeNodes(prefs, updated)
        }
        if (nextLabel.isNotBlank()) {
            OjoAppLogger.i(TAG, "节点模态手动切换: $nextLabel")
        }
    }

    suspend fun deleteNode(nodeId: String) = withContext(Dispatchers.IO) {
        var deletedName = ""
        appContext.ojoDataStore.edit { prefs ->
            val existing = decodeNodes(prefs[Keys.CUSTOM_API_NODES_JSON].orEmpty())
            deletedName = existing.firstOrNull { it.id == nodeId }?.name.orEmpty()
            val remaining = normalizePriorities(existing.filterNot { it.id == nodeId })
            writeNodes(prefs, remaining)
            if (prefs[Keys.LOCKED_NODE_ID] == nodeId) {
                val fallback = remaining.firstOrNull { it.isEnabled } ?: remaining.firstOrNull()
                if (fallback != null) {
                    prefs[Keys.LOCKED_NODE_ID] = fallback.id
                } else {
                    prefs.remove(Keys.LOCKED_NODE_ID)
                }
            }
        }
        if (deletedName.isNotBlank()) {
            OjoAppLogger.i(TAG, "已删除自定义 AI 节点: $deletedName")
        }
    }

    suspend fun moveNode(nodeId: String, moveUp: Boolean) = withContext(Dispatchers.IO) {
        appContext.ojoDataStore.edit { prefs ->
            val list = decodeNodes(prefs[Keys.CUSTOM_API_NODES_JSON].orEmpty()).toMutableList()
            val idx = list.indexOfFirst { it.id == nodeId }
            if (idx < 0) return@edit
            val targetIdx = if (moveUp) idx - 1 else idx + 1
            if (targetIdx !in list.indices) return@edit
            val moved = list.removeAt(idx)
            list.add(targetIdx, moved)
            writeNodes(prefs, normalizePriorities(list))
        }
    }

    suspend fun restoreFromBackup(
        mode: RestoreMode,
        aiEnabled: Boolean,
        aiEngineModeStorage: String,
        includeTopComments: Boolean,
        routingModeStorage: String,
        lockedNodeId: String,
        aiNodes: List<AiNodeBackupItem>,
        quickPromptsBackup: List<AiQuickPromptBackupItem> = emptyList(),
    ) = withContext(Dispatchers.IO) {
        val incomingNodes = aiNodes
            .filter { it.baseUrl.isNotBlank() || it.model.isNotBlank() || it.name.isNotBlank() }
            .mapIndexed { index, item -> AiProviderConfig.fromBackupItem(item, fallbackPriority = index) }

        appContext.ojoDataStore.edit { prefs ->
            prefs[Keys.AI_ENABLED] = aiEnabled
            AiEngineMode.fromStorageValueOrNull(aiEngineModeStorage)?.let { engine ->
                prefs[Keys.AI_ENGINE_MODE] = engine.storageValue
            }
            prefs[Keys.INCLUDE_TOP_COMMENTS] = includeTopComments

            val existing = decodeNodes(prefs[Keys.CUSTOM_API_NODES_JSON].orEmpty())
            val finalNodes: List<AiProviderConfig> = when (mode) {
                RestoreMode.OVERWRITE -> {
                    normalizePriorities(incomingNodes.sortedBy { it.priority })
                }

                RestoreMode.MERGE -> {
                    if (incomingNodes.isEmpty()) {
                        existing
                    } else {
                        val merged = existing.toMutableList()
                        for (incoming in incomingNodes.sortedBy { it.priority }) {
                            val matchIdx = merged.indexOfFirst { curr ->
                                (incoming.id.isNotBlank() && curr.id == incoming.id) ||
                                    (incoming.baseUrl.isNotBlank() &&
                                        incoming.modelName.isNotBlank() &&
                                        curr.dedupeSignature() == incoming.dedupeSignature())
                            }
                            if (matchIdx >= 0) {
                                val curr = merged[matchIdx]
                                val effectiveApiKey = incoming.apiKey.ifBlank { curr.apiKey }
                                val endpointChanged =
                                    !curr.baseUrl.equals(incoming.baseUrl, ignoreCase = true) ||
                                        !curr.modelName.equals(incoming.modelName, ignoreCase = true) ||
                                        curr.apiKey != effectiveApiKey
                                merged[matchIdx] = curr.copy(
                                    name = incoming.name.ifBlank { curr.name },
                                    baseUrl = incoming.baseUrl.ifBlank { curr.baseUrl },
                                    modelName = incoming.modelName.ifBlank { curr.modelName },
                                    apiKey = effectiveApiKey,
                                    supportsVision = incoming.supportsVision,
                                    visionManuallySet = incoming.visionManuallySet,
                                    isEnabled = incoming.isEnabled,
                                    healthStatus = if (endpointChanged) AiHealthStatus.UNTESTED else curr.healthStatus,
                                    latencyMs = if (endpointChanged) null else curr.latencyMs,
                                    lastError = if (endpointChanged) null else curr.lastError,
                                    lastCheckedAt = if (endpointChanged) null else curr.lastCheckedAt,
                                )
                            } else {
                                merged.add(incoming.copy(priority = merged.size))
                            }
                        }
                        normalizePriorities(merged)
                    }
                }
            }

            writeNodes(prefs, finalNodes)

            val parsedRouting = AiRoutingMode.fromStorageValueOrNull(routingModeStorage)
            if (parsedRouting != null) {
                prefs[Keys.ROUTING_MODE] = parsedRouting.storageValue
            } else if (mode == RestoreMode.OVERWRITE) {
                prefs[Keys.ROUTING_MODE] = AiRoutingMode.AUTO_FAILOVER.storageValue
            }

            val currentLocked = prefs[Keys.LOCKED_NODE_ID].orEmpty()
            val candidateLocked = when (mode) {
                RestoreMode.OVERWRITE -> lockedNodeId.takeIf { id ->
                    id.isNotBlank() && finalNodes.any { it.id == id }
                }
                RestoreMode.MERGE -> when {
                    currentLocked.isNotBlank() && finalNodes.any { it.id == currentLocked } -> currentLocked
                    lockedNodeId.isNotBlank() && finalNodes.any { it.id == lockedNodeId } -> lockedNodeId
                    else -> null
                }
            }
            if (candidateLocked != null) {
                prefs[Keys.LOCKED_NODE_ID] = candidateLocked
            } else {
                prefs.remove(Keys.LOCKED_NODE_ID)
            }

            // Restore quick prompt templates
            val incomingPrompts = quickPromptsBackup
                .filter { it.label.isNotBlank() && it.prompt.isNotBlank() }
                .map {
                    AiQuickPrompt(
                        id = it.id.trim().ifBlank { AiProviderConfig.newId() },
                        label = it.label.trim(),
                        prompt = it.prompt.trim(),
                    )
                }
            when (mode) {
                RestoreMode.OVERWRITE -> {
                    prefs[Keys.QUICK_PROMPTS_JSON] = json.encodeToString(
                        incomingPrompts.ifEmpty { AiQuickPrompt.defaults },
                    )
                }
                RestoreMode.MERGE -> {
                    if (incomingPrompts.isNotEmpty()) {
                        val existingPrompts = decodeQuickPrompts(
                            prefs[Keys.QUICK_PROMPTS_JSON].orEmpty(),
                        ).toMutableList()
                        for (incoming in incomingPrompts) {
                            val matchIdx = existingPrompts.indexOfFirst { curr ->
                                curr.id == incoming.id || curr.label == incoming.label
                            }
                            if (matchIdx >= 0) {
                                existingPrompts[matchIdx] = incoming
                            } else {
                                existingPrompts.add(incoming)
                            }
                        }
                        prefs[Keys.QUICK_PROMPTS_JSON] = json.encodeToString(existingPrompts)
                    }
                }
            }
        }
        OjoAppLogger.i(
            TAG,
            "已从备份恢复 AI 配置 (${mode.name}): 传入节点=${incomingNodes.size}",
        )
    }

    private fun writeNodes(prefs: MutablePreferences, nodes: List<AiProviderConfig>) {
        val persisted = nodes.map { node ->
            val encKey = if (node.apiKey.isBlank()) {
                ""
            } else {
                runCatching { KeystoreCrypto.encryptSecret(node.apiKey, AI_KEYSTORE_ALIAS) }
                    .onFailure { t -> OjoAppLogger.e(TAG, "AI API Key 加密失败(${node.name})", t) }
                    .getOrDefault("")
            }
            PersistedAiProviderConfig(
                id = node.id,
                name = node.name,
                baseUrl = node.baseUrl,
                apiKeyEncrypted = encKey,
                modelName = node.modelName,
                supportsVision = node.supportsVision,
                visionManuallySet = node.visionManuallySet,
                healthStatus = node.healthStatus,
                latencyMs = node.latencyMs,
                lastError = node.lastError,
                priority = node.priority,
                isEnabled = node.isEnabled,
                lastCheckedAt = node.lastCheckedAt,
            )
        }
        prefs[Keys.CUSTOM_API_NODES_JSON] = json.encodeToString(persisted)
    }

    private fun decodeNodes(raw: String): List<AiProviderConfig> {
        if (raw.isBlank()) return emptyList()
        val persistedList = runCatching {
            json.decodeFromString<List<PersistedAiProviderConfig>>(raw)
        }.getOrNull()

        if (persistedList != null) {
            // Distinguish legacy Phase 4A AiNodeBackupItem JSON (uses "model"/"apiKey") from new format
            val looksLegacy = persistedList.isNotEmpty() &&
                raw.contains("\"model\"") &&
                !raw.contains("\"modelName\"") &&
                !raw.contains("\"apiKeyEncrypted\"")
            if (!looksLegacy) {
                return persistedList.mapIndexed { idx, item ->
                    val decryptedKey = if (item.apiKeyEncrypted.isBlank()) {
                        ""
                    } else {
                        KeystoreCrypto.decryptSecret(item.apiKeyEncrypted, AI_KEYSTORE_ALIAS).orEmpty()
                    }
                    AiProviderConfig(
                        id = item.id.ifBlank { AiProviderConfig.newId() },
                        name = item.name,
                        baseUrl = item.baseUrl,
                        apiKey = decryptedKey,
                        modelName = item.modelName,
                        supportsVision = item.supportsVision,
                        visionManuallySet = item.visionManuallySet,
                        healthStatus = item.healthStatus,
                        latencyMs = item.latencyMs,
                        lastError = item.lastError,
                        priority = if (item.priority >= 0) item.priority else idx,
                        isEnabled = item.isEnabled,
                        lastCheckedAt = item.lastCheckedAt,
                    )
                }.sortedBy { it.priority }
            }
        }

        // Graceful migration from legacy Phase 4A AiNodeBackupItem list
        val legacy = runCatching {
            json.decodeFromString<List<AiNodeBackupItem>>(raw)
        }.getOrDefault(emptyList())
        return legacy.mapIndexed { idx, item ->
            AiProviderConfig.fromBackupItem(item, fallbackPriority = idx)
        }.sortedBy { it.priority }
    }

    private fun normalizePriorities(nodes: List<AiProviderConfig>): List<AiProviderConfig> =
        nodes.mapIndexed { index, node -> node.copy(priority = index) }

    private fun decodeQuickPrompts(raw: String): List<AiQuickPrompt> {
        if (raw.isBlank()) return AiQuickPrompt.defaults
        val parsed = runCatching {
            json.decodeFromString<List<AiQuickPrompt>>(raw)
        }.getOrNull() ?: return AiQuickPrompt.defaults
        val valid = parsed.filter { it.label.isNotBlank() && it.prompt.isNotBlank() }
        if (valid.isEmpty()) return AiQuickPrompt.defaults
        // Migrate untouched legacy default quick prompts seamlessly to the new concise 4-chip preset
        val legacyDefaultIds = setOf(
            "default_summary",
            "default_reply",
            "default_fact_check",
            "default_translate",
        )
        val isLegacyDefaults = valid.size == 4 &&
            valid.all { it.id in legacyDefaultIds } &&
            valid.any { it.id == "default_translate" }
        if (isLegacyDefaults) return AiQuickPrompt.defaults
        return valid
    }

    companion object {
        private const val TAG = "AI"
        private const val AI_KEYSTORE_ALIAS = "ojo_ai_api_key_aes_gcm_key"
    }
}
