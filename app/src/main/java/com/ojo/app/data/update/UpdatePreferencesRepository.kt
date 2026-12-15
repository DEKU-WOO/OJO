package com.ojo.app.data.update

import android.content.Context
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import com.ojo.app.data.preferences.ojoDataStore
import com.ojo.app.diagnostics.OjoAppLogger
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

class UpdatePreferencesRepository(private val context: Context) {

    private object Keys {
        val AUTO_CHECK_UPDATE = booleanPreferencesKey("update_auto_check")
        val USE_MIRROR = booleanPreferencesKey("update_use_mirror")
        val SELECTED_MIRROR_ID = stringPreferencesKey("update_selected_mirror_id")
        val CUSTOM_MIRROR_PREFIX = stringPreferencesKey("update_custom_mirror_prefix")
    }

    val updateConfig: Flow<UpdateConfig> = context.ojoDataStore.data.map { prefs ->
        UpdateConfig(
            autoCheckUpdate = prefs[Keys.AUTO_CHECK_UPDATE] ?: true,
            useMirror = prefs[Keys.USE_MIRROR] ?: true,
            selectedMirror = UpdateMirrorOption.fromId(prefs[Keys.SELECTED_MIRROR_ID]),
            customMirrorPrefix = prefs[Keys.CUSTOM_MIRROR_PREFIX].orEmpty(),
        )
    }

    suspend fun setAutoCheckUpdate(enabled: Boolean) {
        context.ojoDataStore.edit { prefs ->
            prefs[Keys.AUTO_CHECK_UPDATE] = enabled
        }
        OjoAppLogger.i("Update", "自动检查更新 -> $enabled")
    }

    suspend fun setUseMirror(enabled: Boolean) {
        context.ojoDataStore.edit { prefs ->
            prefs[Keys.USE_MIRROR] = enabled
        }
        OjoAppLogger.i("Update", "使用镜像源加速 -> $enabled")
    }

    suspend fun setSelectedMirror(option: UpdateMirrorOption) {
        context.ojoDataStore.edit { prefs ->
            prefs[Keys.SELECTED_MIRROR_ID] = option.id
        }
        OjoAppLogger.i("Update", "切换更新镜像源 -> ${option.label}")
    }

    suspend fun setCustomMirrorPrefix(prefix: String) {
        val cleaned = prefix.trim()
        context.ojoDataStore.edit { prefs ->
            prefs[Keys.CUSTOM_MIRROR_PREFIX] = cleaned
        }
        OjoAppLogger.i("Update", "保存自定义更新镜像前缀 -> $cleaned")
    }
}
