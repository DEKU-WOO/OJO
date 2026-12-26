package com.ojo.app.data.backup

import android.content.Context
import android.net.Uri
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.room.withTransaction
import com.ojo.app.BuildConfig
import com.ojo.app.data.ai.AiPreferencesRepository
import com.ojo.app.data.cache.AutoCleanDays
import com.ojo.app.data.cache.CachePreferencesRepository
import com.ojo.app.data.cache.MediaDiskCacheLimit
import com.ojo.app.data.cache.TimelineMaxCount
import com.ojo.app.data.db.OjoDatabase
import com.ojo.app.data.db.entity.FeedGroupEntity
import com.ojo.app.data.db.entity.PostEntity
import com.ojo.app.data.preferences.FeedPreferencesRepository
import com.ojo.app.data.preferences.ThemeMode
import com.ojo.app.data.preferences.ThemePreferencesRepository
import com.ojo.app.data.preferences.ojoDataStore
import com.ojo.app.data.session.KeystoreCrypto
import com.ojo.app.data.update.UpdateMirrorOption
import com.ojo.app.data.update.UpdatePreferencesRepository
import com.ojo.app.diagnostics.OjoAppLogger
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.withContext
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import okhttp3.OkHttpClient
import java.io.IOException
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter

/**
 * Coordinates unified backup creation, optional AES-256-GCM encryption,
 * SAF single-file JSON import/export, manual WebDAV sync, and MERGE/OVERWRITE restoration.
 *
 * Strictly NEVER exports or modifies Weibo login cookies, Keystore session credentials,
 * `st`/`XSRF-TOKEN`, or local reading anchors.
 */
class BackupRepository(
    private val context: Context,
    private val database: OjoDatabase,
    private val themePreferences: ThemePreferencesRepository,
    private val cachePreferences: CachePreferencesRepository,
    private val feedPreferences: FeedPreferencesRepository,
    private val updatePreferences: UpdatePreferencesRepository,
    private val aiPreferences: AiPreferencesRepository,
    okHttpClient: OkHttpClient,
) {
    private val appContext = context.applicationContext
    private val blockRuleDao = database.blockRuleDao()
    private val groupDao = database.feedGroupDao()

    val webDavClient = WebDavClient(okHttpClient)

    private val json = Json {
        prettyPrint = true
        ignoreUnknownKeys = true
        isLenient = true
        encodeDefaults = true
    }

    private object Keys {
        val BACKUP_ENCRYPTION_ENABLED = booleanPreferencesKey("backup_encryption_enabled")
        val BACKUP_ENCRYPTION_PASSWORD_ENC = stringPreferencesKey("backup_encryption_password_enc")

        val WEBDAV_SERVER_URL = stringPreferencesKey("backup_webdav_server_url")
        val WEBDAV_USERNAME = stringPreferencesKey("backup_webdav_username")
        val WEBDAV_PASSWORD_ENC = stringPreferencesKey("backup_webdav_password_enc")
        val WEBDAV_REMOTE_DIR = stringPreferencesKey("backup_webdav_remote_dir")

        val LAST_LOCAL_EXPORT_AT = longPreferencesKey("backup_last_local_export_at")
        val LAST_WEBDAV_SYNC_AT = longPreferencesKey("backup_last_webdav_sync_at")
    }

    val settingsState: Flow<BackupSettingsState> = appContext.ojoDataStore.data.map { prefs ->
        val encBackupPwd = prefs[Keys.BACKUP_ENCRYPTION_PASSWORD_ENC].orEmpty()
        val decryptedBackupPwd = if (encBackupPwd.isNotBlank()) {
            KeystoreCrypto.decryptSecret(encBackupPwd).orEmpty()
        } else {
            ""
        }

        val encWebDavPwd = prefs[Keys.WEBDAV_PASSWORD_ENC].orEmpty()
        val decryptedWebDavPwd = if (encWebDavPwd.isNotBlank()) {
            KeystoreCrypto.decryptSecret(encWebDavPwd).orEmpty()
        } else {
            ""
        }

        BackupSettingsState(
            encryptionEnabled = prefs[Keys.BACKUP_ENCRYPTION_ENABLED] ?: false,
            hasEncryptionPassword = decryptedBackupPwd.isNotBlank(),
            encryptionPassword = decryptedBackupPwd,
            webDavConfig = WebDavConfig(
                serverUrl = prefs[Keys.WEBDAV_SERVER_URL].orEmpty(),
                username = prefs[Keys.WEBDAV_USERNAME].orEmpty(),
                appPassword = decryptedWebDavPwd,
                remoteDir = prefs[Keys.WEBDAV_REMOTE_DIR]
                    ?.takeIf { it.isNotBlank() }
                    ?: WebDavConfig.DEFAULT_REMOTE_DIR,
            ),
            lastLocalExportAtMillis = prefs[Keys.LAST_LOCAL_EXPORT_AT] ?: 0L,
            lastWebDavSyncAtMillis = prefs[Keys.LAST_WEBDAV_SYNC_AT] ?: 0L,
        )
    }.flowOn(Dispatchers.IO)

    suspend fun loadWebDavConfig(): WebDavConfig = settingsState.first().webDavConfig

    suspend fun setEncryptionEnabled(enabled: Boolean) {
        appContext.ojoDataStore.edit { prefs ->
            prefs[Keys.BACKUP_ENCRYPTION_ENABLED] = enabled
        }
        OjoAppLogger.i(TAG, "备份加密开关 -> $enabled")
    }

    suspend fun saveEncryptionPassword(password: String) = withContext(Dispatchers.IO) {
        val clean = password
        appContext.ojoDataStore.edit { prefs ->
            if (clean.isBlank()) {
                prefs.remove(Keys.BACKUP_ENCRYPTION_PASSWORD_ENC)
            } else {
                prefs[Keys.BACKUP_ENCRYPTION_PASSWORD_ENC] = KeystoreCrypto.encryptSecret(clean)
            }
        }
        OjoAppLogger.i(TAG, if (clean.isBlank()) "已清除备份加密密码" else "已更新备份加密密码（Keystore 加密落盘）")
    }

    suspend fun saveWebDavConfig(config: WebDavConfig) = withContext(Dispatchers.IO) {
        val normalizedUrl = WebDavClient.normalizeServerUrl(config.serverUrl)
        val normalizedDir = WebDavClient.normalizeRemoteDir(config.remoteDir)
        val username = config.username.trim()
        appContext.ojoDataStore.edit { prefs ->
            prefs[Keys.WEBDAV_SERVER_URL] = normalizedUrl
            prefs[Keys.WEBDAV_USERNAME] = username
            prefs[Keys.WEBDAV_REMOTE_DIR] = normalizedDir
            if (config.appPassword.isBlank()) {
                prefs.remove(Keys.WEBDAV_PASSWORD_ENC)
            } else {
                prefs[Keys.WEBDAV_PASSWORD_ENC] = KeystoreCrypto.encryptSecret(config.appPassword)
            }
        }
        OjoAppLogger.i(TAG, "已保存 WebDAV 配置（目录=$normalizedDir，密码已通过 Keystore 加密存储）")
    }

    suspend fun buildBackupJson(
        encryptionEnabledOverride: Boolean? = null,
        passwordOverride: String? = null,
    ): Result<String> = withContext(Dispatchers.IO) {
        runCatching {
            val settings = settingsState.first()
            val shouldEncrypt = encryptionEnabledOverride ?: settings.encryptionEnabled
            val effectivePassword = passwordOverride ?: settings.encryptionPassword

            if (shouldEncrypt && effectivePassword.isBlank()) {
                throw BackupCryptoException("已开启备份加密，请先设置备份加密密码")
            }

            val payload = collectPayload()
            val now = System.currentTimeMillis()
            val envelope = if (shouldEncrypt) {
                val plainPayloadJson = json.encodeToString(payload)
                val encrypted = BackupCrypto.encrypt(plainPayloadJson, effectivePassword)
                OjoBackupEnvelope(
                    schemaVersion = OjoBackupEnvelope.CURRENT_SCHEMA_VERSION,
                    appVersion = BuildConfig.VERSION_NAME,
                    exportedAt = now,
                    encrypted = true,
                    payload = null,
                    saltBase64 = encrypted.saltBase64,
                    ivBase64 = encrypted.ivBase64,
                    ciphertextBase64 = encrypted.ciphertextBase64,
                )
            } else {
                OjoBackupEnvelope(
                    schemaVersion = OjoBackupEnvelope.CURRENT_SCHEMA_VERSION,
                    appVersion = BuildConfig.VERSION_NAME,
                    exportedAt = now,
                    encrypted = false,
                    payload = payload,
                )
            }

            val encoded = json.encodeToString(envelope)
            OjoAppLogger.i(
                TAG,
                "已生成备份载荷: 加密=$shouldEncrypt, 屏蔽规则=${payload.blockRules.size}, 分组=${payload.groupPreferences.size}, 搜索历史=${payload.appPreferences.searchHistory.size}, AI节点=${payload.aiNodes.size}",
            )
            encoded
        }
    }

    suspend fun exportToSafUri(uri: Uri): Result<String> = withContext(Dispatchers.IO) {
        val jsonContent = buildBackupJson().getOrElse { return@withContext Result.failure(it) }
        runCatching {
            val outStream = runCatching {
                appContext.contentResolver.openOutputStream(uri, "wt")
            }.getOrNull() ?: appContext.contentResolver.openOutputStream(uri)
            outStream?.use { out ->
                out.write(jsonContent.toByteArray(Charsets.UTF_8))
                out.flush()
            } ?: throw IOException("无法打开目标文件输出流")

            val now = System.currentTimeMillis()
            appContext.ojoDataStore.edit { prefs ->
                prefs[Keys.LAST_LOCAL_EXPORT_AT] = now
            }
            OjoAppLogger.i(TAG, "本地 SAF 备份导出成功 (${jsonContent.length} chars)")
            "已导出备份文件"
        }.onFailure { err ->
            OjoAppLogger.w(TAG, "本地 SAF 备份导出失败: ${err.message}")
        }
    }

    suspend fun readAndParseSafUri(uri: Uri): Result<ParsedBackupEnvelope> = withContext(Dispatchers.IO) {
        runCatching {
            val raw = appContext.contentResolver.openInputStream(uri)?.use { input ->
                input.bufferedReader(Charsets.UTF_8).readText()
            } ?: throw IOException("无法读取所选备份文件")
            parseEnvelope(raw)
        }.onFailure { err ->
            OjoAppLogger.w(TAG, "读取本地备份文件失败: ${err.message}")
        }
    }

    suspend fun uploadToWebDav(config: WebDavConfig): Result<String> = withContext(Dispatchers.IO) {
        val jsonContent = buildBackupJson().getOrElse { return@withContext Result.failure(it) }
        saveWebDavConfig(config)
        webDavClient.uploadBackup(config, jsonContent).map {
            val now = System.currentTimeMillis()
            appContext.ojoDataStore.edit { prefs ->
                prefs[Keys.LAST_WEBDAV_SYNC_AT] = now
            }
            "已上传备份至 WebDAV（${WebDavClient.normalizeRemoteDir(config.remoteDir)}${WebDavConfig.BACKUP_FILE_NAME}）"
        }
    }

    suspend fun downloadAndParseFromWebDav(config: WebDavConfig): Result<ParsedBackupEnvelope> =
        withContext(Dispatchers.IO) {
            saveWebDavConfig(config)
            webDavClient.downloadBackup(config).mapCatching { raw ->
                parseEnvelope(raw)
            }
        }

    fun parseEnvelope(rawJson: String): ParsedBackupEnvelope {
        val trimmed = rawJson.trim()
        if (trimmed.isBlank()) {
            throw IOException("备份文件内容为空")
        }
        val envelope = runCatching {
            json.decodeFromString<OjoBackupEnvelope>(trimmed)
        }.getOrElse { err ->
            throw IOException("备份文件格式无效或已损坏", err)
        }

        if (envelope.schemaVersion > OjoBackupEnvelope.CURRENT_SCHEMA_VERSION) {
            throw IOException("备份文件版本（v${envelope.schemaVersion}）高于当前应用支持版本，请先更新 OJO")
        }
        if (envelope.encrypted) {
            if (envelope.saltBase64.isNullOrBlank() ||
                envelope.ivBase64.isNullOrBlank() ||
                envelope.ciphertextBase64.isNullOrBlank()
            ) {
                throw BackupCryptoException("密码错误或备份文件已损坏")
            }
        } else if (envelope.payload == null) {
            throw IOException("备份文件缺少数据载荷，可能已损坏")
        }
        return ParsedBackupEnvelope(envelope = envelope, rawJson = trimmed)
    }

    suspend fun restoreFromEnvelope(
        parsed: ParsedBackupEnvelope,
        mode: RestoreMode,
        decryptionPassword: String? = null,
        fromWebDav: Boolean = false,
    ): Result<BackupRestoreSummary> = withContext(Dispatchers.IO) {
        runCatching {
            val envelope = parsed.envelope
            val payload = if (envelope.encrypted) {
                val pwd = decryptionPassword.orEmpty()
                val decryptedJson = BackupCrypto.decrypt(
                    saltBase64 = envelope.saltBase64,
                    ivBase64 = envelope.ivBase64,
                    ciphertextBase64 = envelope.ciphertextBase64,
                    password = pwd,
                )
                runCatching {
                    json.decodeFromString<OjoBackupPayload>(decryptedJson)
                }.getOrElse { err ->
                    throw BackupCryptoException("密码错误或备份文件已损坏", err)
                }
            } else {
                envelope.payload ?: throw IOException("备份文件缺少数据载荷")
            }

            applyPayload(payload, mode, envelope.schemaVersion, envelope.exportedAt).also { summary ->
                if (fromWebDav) {
                    appContext.ojoDataStore.edit { prefs ->
                        prefs[Keys.LAST_WEBDAV_SYNC_AT] = System.currentTimeMillis()
                    }
                }
                OjoAppLogger.i(TAG, summary.toUserMessage())
            }
        }.onFailure { err ->
            OjoAppLogger.w(TAG, "恢复备份失败: ${err.message}")
        }
    }

    private suspend fun collectPayload(): OjoBackupPayload {
        val blockRules = blockRuleDao.getAllRules()
            .map { BlockRuleBackupItem.fromEntity(it) }

        val groupPrefs = groupDao.getGroups()
            .map { group ->
                GroupPreferenceBackupItem(
                    groupId = group.gid,
                    title = group.title,
                    isVisible = group.isVisible,
                    sortOrder = group.sortOrder,
                    userCustomized = group.userCustomized,
                )
            }

        val themeMode = themePreferences.themeMode.first()
        val cacheConfig = cachePreferences.cacheConfig.first()
        val updateConfig = updatePreferences.updateConfig.first()
        val searchHistory = feedPreferences.searchHistory.first()
        val aiPrefs = aiPreferences.state.first()

        val appPrefs = AppPreferencesBackup(
            themeMode = themeMode.storageValue,
            autoCleanDays = cacheConfig.autoCleanDays.days,
            timelineMaxCount = cacheConfig.timelineMaxCount.count,
            mediaDiskCacheLimitMb = cacheConfig.mediaDiskCacheLimit.megabytes,
            autoCheckUpdate = updateConfig.autoCheckUpdate,
            useMirror = updateConfig.useMirror,
            selectedMirrorId = updateConfig.selectedMirror.id,
            customMirrorPrefix = updateConfig.customMirrorPrefix,
            searchHistory = searchHistory,
            aiEnabled = aiPrefs.aiEnabled,
            aiEngineMode = if (aiPrefs.hasExplicitEngineMode) aiPrefs.aiEngineMode.storageValue else "",
            aiIncludeTopComments = aiPrefs.includeTopComments,
            aiRoutingMode = aiPrefs.routingMode.storageValue,
            aiLockedNodeId = aiPrefs.lockedNodeId.orEmpty(),
        )

        return OjoBackupPayload(
            blockRules = blockRules,
            groupPreferences = groupPrefs,
            appPreferences = appPrefs,
            aiNodes = aiPrefs.customApiNodes.map { it.toBackupItem() },
            aiQuickPrompts = aiPrefs.quickPrompts.map {
                AiQuickPromptBackupItem(id = it.id, label = it.label, prompt = it.prompt)
            },
        )
    }

    private suspend fun applyPayload(
        payload: OjoBackupPayload,
        mode: RestoreMode,
        schemaVersion: Int,
        exportedAt: Long,
    ): BackupRestoreSummary {
        // 1. Block rules (Room transaction, NEVER touches posts, reading anchors, or session cookies)
        val cleanRules = payload.blockRules
            .filter { it.type.isNotBlank() && it.value.isNotBlank() }
            .distinctBy { it.type.trim() to it.value.trim() }
            .map { it.toEntity() }

        var appliedBlockRules = 0
        var appliedGroups = 0

        database.withTransaction {
            when (mode) {
                RestoreMode.MERGE -> {
                    if (cleanRules.isNotEmpty()) {
                        blockRuleDao.insertAll(cleanRules)
                    }
                    appliedBlockRules = blockRuleDao.getAllRules().size
                }

                RestoreMode.OVERWRITE -> {
                    blockRuleDao.clearAll()
                    if (cleanRules.isNotEmpty()) {
                        blockRuleDao.insertAll(cleanRules)
                    }
                    appliedBlockRules = cleanRules.size
                }
            }

            // 2. Group preferences (visibility & sort order overwritten from backup; at least 1 group stays visible)
            val existingGroups = groupDao.getGroups().associateBy { it.gid }
            val now = System.currentTimeMillis()
            val updatedGroupsRaw = payload.groupPreferences
                .filter { it.groupId.isNotBlank() }
                .distinctBy { it.groupId }
                .map { item ->
                    val isDefault = item.groupId == PostEntity.GROUP_ALL_FOLLOWING
                    val existing = existingGroups[item.groupId]
                    if (existing != null) {
                        existing.copy(
                            title = if (isDefault) existing.title else item.title.ifBlank { existing.title },
                            isVisible = item.isVisible,
                            sortOrder = item.sortOrder.coerceAtLeast(0),
                            userCustomized = item.userCustomized,
                            updatedAtMillis = now,
                        )
                    } else {
                        FeedGroupEntity(
                            gid = item.groupId,
                            title = if (isDefault) "全部关注" else item.title.ifBlank { item.groupId },
                            containerId = "",
                            sortOrder = item.sortOrder.coerceAtLeast(0),
                            isDefault = isDefault,
                            isCustom = !isDefault,
                            isVisible = item.isVisible,
                            userCustomized = item.userCustomized,
                            updatedAtMillis = now,
                        )
                    }
                }
            val updatedGroups = if (updatedGroupsRaw.isNotEmpty() && updatedGroupsRaw.none { it.isVisible }) {
                val firstGid = updatedGroupsRaw.minWith(compareBy<FeedGroupEntity> { it.sortOrder }.thenBy { it.gid }).gid
                updatedGroupsRaw.map { if (it.gid == firstGid) it.copy(isVisible = true) else it }
            } else {
                updatedGroupsRaw
            }
            if (updatedGroups.isNotEmpty()) {
                groupDao.upsertAll(updatedGroups)
                appliedGroups = updatedGroups.size
            }
        }

        // 3. App preferences (DataStore)
        val appPrefs = payload.appPreferences
        themePreferences.setThemeMode(ThemeMode.fromStorageValue(appPrefs.themeMode))
        cachePreferences.setAutoCleanDays(AutoCleanDays.fromDays(appPrefs.autoCleanDays))
        cachePreferences.setTimelineMaxCount(TimelineMaxCount.fromCount(appPrefs.timelineMaxCount))
        cachePreferences.setMediaDiskCacheLimit(
            MediaDiskCacheLimit.fromMegabytes(appPrefs.mediaDiskCacheLimitMb),
        )
        updatePreferences.setAutoCheckUpdate(appPrefs.autoCheckUpdate)
        updatePreferences.setUseMirror(appPrefs.useMirror)
        updatePreferences.setSelectedMirror(UpdateMirrorOption.fromId(appPrefs.selectedMirrorId))
        updatePreferences.setCustomMirrorPrefix(appPrefs.customMirrorPrefix)

        // Replace recent search history with backup list
        val cleanHistory = appPrefs.searchHistory
            .map { it.trim() }
            .filter { it.isNotBlank() }
            .distinct()
            .take(FeedPreferencesRepository.MAX_SEARCH_HISTORY)
        feedPreferences.replaceSearchHistory(cleanHistory)

        // Restore AI preferences & custom API nodes (strictly excludes Weibo cookies)
        aiPreferences.restoreFromBackup(
            mode = mode,
            aiEnabled = appPrefs.aiEnabled,
            aiEngineModeStorage = appPrefs.aiEngineMode,
            includeTopComments = appPrefs.aiIncludeTopComments,
            routingModeStorage = appPrefs.aiRoutingMode,
            lockedNodeId = appPrefs.aiLockedNodeId,
            aiNodes = payload.aiNodes,
            quickPromptsBackup = payload.aiQuickPrompts,
        )

        return BackupRestoreSummary(
            mode = mode,
            schemaVersion = schemaVersion,
            exportedAt = exportedAt,
            totalBlockRulesInBackup = cleanRules.size,
            appliedBlockRules = appliedBlockRules,
            appliedGroups = appliedGroups,
            appliedSearchHistory = cleanHistory.size,
            aiNodeCount = payload.aiNodes.size,
        )
    }

    companion object {
        private const val TAG = "Backup"
        private val fileNameFormatter = DateTimeFormatter.ofPattern("yyyyMMdd_HHmm")
            .withZone(ZoneId.systemDefault())
        private val displayTimeFormatter = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm")
            .withZone(ZoneId.systemDefault())

        fun suggestedBackupFileName(): String =
            "OJO_backup_${fileNameFormatter.format(Instant.now())}.json"

        fun formatTimestamp(millis: Long): String {
            if (millis <= 0L) return "尚未记录"
            return displayTimeFormatter.format(Instant.ofEpochMilli(millis))
        }
    }
}
