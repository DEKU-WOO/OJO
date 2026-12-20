package com.ojo.app.data.ai

import android.content.Context
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import com.ojo.app.data.backup.AiNodeBackupItem
import com.ojo.app.data.preferences.ojoDataStore
import com.ojo.app.diagnostics.OjoAppLogger
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.withContext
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
    // Reserved for Phase 4B custom OpenAI-compatible API nodes
    val customApiNodes: List<AiNodeBackupItem> = emptyList(),
)

/**
 * DataStore-backed persistence for AI assistant preferences.
 * Automatically resolves first-launch default [AiEngineMode] by probing
 * [SystemAiDispatcherRegistry.resolve].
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
    }

    val state: Flow<AiPreferencesState> = appContext.ojoDataStore.data.map { prefs ->
        val rawMode = prefs[Keys.AI_ENGINE_MODE]
        val parsedMode = AiEngineMode.fromStorageValueOrNull(rawMode)
        val rawNodes = prefs[Keys.CUSTOM_API_NODES_JSON].orEmpty()
        val parsedNodes = if (rawNodes.isNotBlank()) {
            runCatching { json.decodeFromString<List<AiNodeBackupItem>>(rawNodes) }
                .getOrDefault(emptyList())
        } else {
            emptyList()
        }
        AiPreferencesState(
            aiEnabled = prefs[Keys.AI_ENABLED] ?: true,
            aiEngineMode = parsedMode ?: AiEngineMode.SYSTEM_AI,
            includeTopComments = prefs[Keys.INCLUDE_TOP_COMMENTS] ?: true,
            hasExplicitEngineMode = parsedMode != null,
            customApiNodes = parsedNodes,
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
            "AI",
            "首次启动初始化 AI 引擎模式 -> ${initialMode.label} (系统AI=${detected?.displayName ?: "未检测到"})",
        )
        initialMode
    }

    suspend fun setAiEnabled(enabled: Boolean) {
        appContext.ojoDataStore.edit { prefs ->
            prefs[Keys.AI_ENABLED] = enabled
        }
        OjoAppLogger.i("AI", "AI 助手总开关 -> $enabled")
    }

    suspend fun setAiEngineMode(mode: AiEngineMode) {
        appContext.ojoDataStore.edit { prefs ->
            prefs[Keys.AI_ENGINE_MODE] = mode.storageValue
        }
        OjoAppLogger.i("AI", "AI 引擎模式切换 -> ${mode.label}")
    }

    suspend fun setIncludeTopComments(enabled: Boolean) {
        appContext.ojoDataStore.edit { prefs ->
            prefs[Keys.INCLUDE_TOP_COMMENTS] = enabled
        }
        OjoAppLogger.i("AI", "解析附带前 5 条高赞评论 -> $enabled")
    }

    suspend fun replaceCustomApiNodes(nodes: List<AiNodeBackupItem>) {
        val clean = nodes.filter { it.baseUrl.isNotBlank() || it.name.isNotBlank() }
        appContext.ojoDataStore.edit { prefs ->
            prefs[Keys.CUSTOM_API_NODES_JSON] = json.encodeToString(clean)
        }
    }

    suspend fun restoreFromBackup(
        aiEnabled: Boolean,
        aiEngineModeStorage: String,
        includeTopComments: Boolean,
        aiNodes: List<AiNodeBackupItem>,
    ) {
        appContext.ojoDataStore.edit { prefs ->
            prefs[Keys.AI_ENABLED] = aiEnabled
            AiEngineMode.fromStorageValueOrNull(aiEngineModeStorage)?.let { mode ->
                prefs[Keys.AI_ENGINE_MODE] = mode.storageValue
            }
            prefs[Keys.INCLUDE_TOP_COMMENTS] = includeTopComments
            if (aiNodes.isNotEmpty()) {
                prefs[Keys.CUSTOM_API_NODES_JSON] = json.encodeToString(aiNodes)
            }
        }
    }
}
