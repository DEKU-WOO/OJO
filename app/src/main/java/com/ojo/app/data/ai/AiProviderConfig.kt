package com.ojo.app.data.ai

import com.ojo.app.data.backup.AiNodeBackupItem
import kotlinx.serialization.Serializable
import java.util.UUID

/**
 * Health check traffic-light status for a custom OpenAI-compatible AI node.
 */
@Serializable
enum class AiHealthStatus(
    val label: String,
    val colorHex: Long,
) {
    GREEN("畅通", 0xFF22C55E),
    YELLOW("高延迟", 0xFFF59E0B),
    RED("异常", 0xFFEF4444),
    UNTESTED("未检测", 0xFF9CA3AF),
}

/**
 * Routing strategy for selecting custom AI nodes.
 */
@Serializable
enum class AiRoutingMode(
    val storageValue: String,
    val label: String,
    val shortLabel: String,
    val description: String,
) {
    MANUAL_LOCK(
        storageValue = "manual_lock",
        label = "手动锁定单节点",
        shortLabel = "手动锁定",
        description = "仅调用当前锁定节点，不自动切换其他节点",
    ),
    AUTO_FAILOVER(
        storageValue = "auto_failover",
        label = "自动轮换 · 故障降级",
        shortLabel = "故障降级",
        description = "按健康度与优先级顺序调用，异常时无缝降级至下一节点",
    ),
    AUTO_ROUND_ROBIN(
        storageValue = "auto_round_robin",
        label = "自动轮换 · 负载均衡",
        shortLabel = "负载均衡",
        description = "在可用健康节点间均衡轮转，失败时自动降级兜底",
    );

    companion object {
        fun fromStorageValueOrNull(raw: String?): AiRoutingMode? =
            entries.firstOrNull { it.storageValue.equals(raw?.trim(), ignoreCase = true) }

        fun fromStorageValue(
            raw: String?,
            fallback: AiRoutingMode = AUTO_FAILOVER,
        ): AiRoutingMode = fromStorageValueOrNull(raw) ?: fallback
    }
}

/**
 * Runtime representation of a custom OpenAI-compatible API node.
 *
 * Security note: [apiKey] is kept in plaintext only in memory; persistence inside
 * [AiPreferencesRepository] encrypts it via Android Keystore (`KeystoreCrypto.encryptSecret`).
 */
@Serializable
data class AiProviderConfig(
    val id: String = newId(),
    val name: String = "",
    val baseUrl: String = "",
    val apiKey: String = "",
    val modelName: String = "",
    val supportsVision: Boolean = false,
    val visionManuallySet: Boolean = false,
    val healthStatus: AiHealthStatus = AiHealthStatus.UNTESTED,
    val latencyMs: Long? = null,
    val lastError: String? = null,
    val priority: Int = 0,
    val isEnabled: Boolean = true,
    val lastCheckedAt: Long? = null,
) {
    fun normalizedEndpoint(): String = AiHttpClient.normalizeChatCompletionsUrl(baseUrl)

    /**
     * Canonical key used for deduplication when merging backups (`baseUrl|modelName`).
     */
    fun dedupeSignature(): String {
        val cleanUrl = baseUrl.trim().trimEnd('/').lowercase()
        val cleanModel = modelName.trim().lowercase()
        return "$cleanUrl|$cleanModel"
    }

    fun toBackupItem(): AiNodeBackupItem = AiNodeBackupItem(
        id = id,
        name = name,
        baseUrl = baseUrl,
        model = modelName,
        apiKey = apiKey,
        supportsVision = supportsVision,
        visionManuallySet = visionManuallySet,
        priority = priority,
        isEnabled = isEnabled,
    )

    companion object {
        fun newId(): String = UUID.randomUUID().toString()

        fun fromBackupItem(item: AiNodeBackupItem, fallbackPriority: Int): AiProviderConfig =
            AiProviderConfig(
                id = item.id.trim().ifBlank { newId() },
                name = item.name.trim(),
                baseUrl = item.baseUrl.trim(),
                apiKey = item.apiKey.trim(),
                modelName = item.model.trim(),
                supportsVision = item.supportsVision,
                visionManuallySet = item.visionManuallySet,
                healthStatus = AiHealthStatus.UNTESTED,
                latencyMs = null,
                lastError = null,
                priority = if (item.priority >= 0) item.priority else fallbackPriority,
                isEnabled = item.isEnabled,
                lastCheckedAt = null,
            )
    }
}

/**
 * User-configurable quick instruction capsule shown above the input bar in [AiAssistantBottomSheet].
 */
@Serializable
data class AiQuickPrompt(
    val id: String = AiProviderConfig.newId(),
    val label: String = "",
    val prompt: String = "",
) {
    companion object {
        val defaults: List<AiQuickPrompt> = listOf(
            AiQuickPrompt(
                id = "default_summary",
                label = "📝 总结",
                prompt = "请用简洁清晰的要点总结这条微博的核心事件、各方立场与关键背景信息。",
            ),
            AiQuickPrompt(
                id = "default_wiki",
                label = "💡 科普",
                prompt = "请结合微博语境，用通俗易懂的方式科普这条内容涉及的背景知识、专业概念、网络热梗或事件脉络。",
            ),
            AiQuickPrompt(
                id = "default_fact_check",
                label = "🔍 求证",
                prompt = "请侧重信源核查与辟谣，客观分析这条微博中的关键陈述，指出可信度、可能存在的断章取义、旧闻翻炒或逻辑漏洞，并说明需要核实的要点。",
            ),
            AiQuickPrompt(
                id = "default_reply",
                label = "💬 神评",
                prompt = "请结合当前微博语境和热评氛围，给我 3 条自然、不油腻、有梗的高情商短评候选，统一放在【神评推荐】下按 1. 2. 3. 列出。",
            ),
        )
    }
}
