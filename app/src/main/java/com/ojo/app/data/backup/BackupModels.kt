package com.ojo.app.data.backup

import com.ojo.app.BuildConfig
import com.ojo.app.data.db.entity.BlockRuleEntity
import kotlinx.serialization.Serializable

/**
 * Unified, versioned backup envelope for OJO.
 *
 * PRIVACY REDLINE:
 * This schema must NEVER store Weibo login cookies, Keystore session credentials,
 * `st` / `XSRF-TOKEN`, or the user's WebDAV password.
 */
@Serializable
data class OjoBackupEnvelope(
    val schemaVersion: Int = CURRENT_SCHEMA_VERSION,
    val appVersion: String = BuildConfig.VERSION_NAME,
    val exportedAt: Long = System.currentTimeMillis(),
    val encrypted: Boolean = false,
    val payload: OjoBackupPayload? = null,
    val saltBase64: String? = null,
    val ivBase64: String? = null,
    val ciphertextBase64: String? = null,
) {
    companion object {
        const val CURRENT_SCHEMA_VERSION = 1
    }
}

@Serializable
data class OjoBackupPayload(
    val blockRules: List<BlockRuleBackupItem> = emptyList(),
    val groupPreferences: List<GroupPreferenceBackupItem> = emptyList(),
    val appPreferences: AppPreferencesBackup = AppPreferencesBackup(),
    val aiNodes: List<AiNodeBackupItem> = emptyList(),
    val aiQuickPrompts: List<AiQuickPromptBackupItem> = emptyList(),
)

@Serializable
data class AiQuickPromptBackupItem(
    val id: String = "",
    val label: String = "",
    val prompt: String = "",
)

@Serializable
data class BlockRuleBackupItem(
    val type: String,
    val value: String,
    val caseSensitive: Boolean = false,
    val createdAtMillis: Long = System.currentTimeMillis(),
) {
    fun toEntity(): BlockRuleEntity = BlockRuleEntity(
        id = 0L,
        type = type.trim(),
        value = value.trim(),
        caseSensitive = caseSensitive,
        createdAtMillis = createdAtMillis,
    )

    companion object {
        fun fromEntity(entity: BlockRuleEntity): BlockRuleBackupItem = BlockRuleBackupItem(
            type = entity.type,
            value = entity.value,
            caseSensitive = entity.caseSensitive,
            createdAtMillis = entity.createdAtMillis,
        )
    }
}

@Serializable
data class GroupPreferenceBackupItem(
    val groupId: String,
    val title: String,
    val isVisible: Boolean = true,
    val sortOrder: Int = 0,
    val userCustomized: Boolean = true,
)

@Serializable
data class AppPreferencesBackup(
    val themeMode: String = "system",
    val autoCleanDays: Int = 60,
    val timelineMaxCount: Int = 10_000,
    val mediaDiskCacheLimitMb: Int = 500,
    val autoCheckUpdate: Boolean = true,
    val useMirror: Boolean = true,
    val selectedMirrorId: String = "cf_proxy",
    val customMirrorPrefix: String = "",
    val searchHistory: List<String> = emptyList(),
    val aiEnabled: Boolean = true,
    val aiEngineMode: String = "",
    val aiIncludeTopComments: Boolean = true,
    val aiRoutingMode: String = "",
    val aiLockedNodeId: String = "",
)

/**
 * Schema for custom AI nodes (OpenAI-compatible).
 * New fields carry defaults so Phase 3C/4A backups remain 100% backward compatible.
 */
@Serializable
data class AiNodeBackupItem(
    val id: String = "",
    val name: String = "",
    val baseUrl: String = "",
    val model: String = "",
    val apiKey: String = "",
    val supportsVision: Boolean = false,
    val visionManuallySet: Boolean = false,
    val priority: Int = 0,
    val isEnabled: Boolean = true,
)

enum class RestoreMode(val label: String, val description: String) {
    MERGE(
        label = "合并恢复（推荐）",
        description = "屏蔽词与黑名单去重合并并保留原有项，分组顺序与偏好按备份覆盖",
    ),
    OVERWRITE(
        label = "完全覆盖",
        description = "清空本地屏蔽词库后按备份全量重建，同步覆盖分组显隐排序与偏好设置",
    ),
}

data class WebDavConfig(
    val serverUrl: String = "",
    val username: String = "",
    val appPassword: String = "",
    val remoteDir: String = DEFAULT_REMOTE_DIR,
) {
    val isConfigured: Boolean
        get() = serverUrl.isNotBlank() && username.isNotBlank() && appPassword.isNotBlank()

    companion object {
        const val DEFAULT_REMOTE_DIR = "/OJO/"
        const val BACKUP_FILE_NAME = "ojo_backup.json"
    }
}

data class BackupSettingsState(
    val encryptionEnabled: Boolean = false,
    val hasEncryptionPassword: Boolean = false,
    val encryptionPassword: String = "",
    val webDavConfig: WebDavConfig = WebDavConfig(),
    val lastLocalExportAtMillis: Long = 0L,
    val lastWebDavSyncAtMillis: Long = 0L,
)

data class BackupRestoreSummary(
    val mode: RestoreMode,
    val schemaVersion: Int,
    val exportedAt: Long,
    val totalBlockRulesInBackup: Int,
    val appliedBlockRules: Int,
    val appliedGroups: Int,
    val appliedSearchHistory: Int,
    val aiNodeCount: Int,
) {
    fun toUserMessage(): String = buildString {
        append("恢复成功（${if (mode == RestoreMode.MERGE) "合并模式" else "覆盖模式"}）：")
        append("屏蔽规则 $appliedBlockRules 条")
        if (appliedGroups > 0) append("，分组配置 $appliedGroups 项")
        if (appliedSearchHistory > 0) append("，搜索历史 $appliedSearchHistory 条")
        if (aiNodeCount > 0) append("，AI 节点 $aiNodeCount 个")
    }
}

data class ParsedBackupEnvelope(
    val envelope: OjoBackupEnvelope,
    val rawJson: String,
) {
    val isEncrypted: Boolean
        get() = envelope.encrypted
}
