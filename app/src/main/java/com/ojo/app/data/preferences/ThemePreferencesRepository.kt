package com.ojo.app.data.preferences

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

internal val Context.ojoDataStore: DataStore<Preferences> by preferencesDataStore(
    name = "ojo_preferences",
)

class ThemePreferencesRepository(private val context: Context) {

    private object Keys {
        val THEME_MODE = stringPreferencesKey("theme_mode")
        val USE_DYNAMIC_COLOR = booleanPreferencesKey("use_dynamic_color")
        val HAPTICS_ENABLED = booleanPreferencesKey("haptics_enabled")
    }

    val themeMode: Flow<ThemeMode> = context.ojoDataStore.data.map { prefs ->
        ThemeMode.fromStorageValue(prefs[Keys.THEME_MODE])
    }

    val useDynamicColor: Flow<Boolean> = context.ojoDataStore.data.map { prefs ->
        prefs[Keys.USE_DYNAMIC_COLOR] ?: false
    }

    val hapticsEnabled: Flow<Boolean> = context.ojoDataStore.data.map { prefs ->
        prefs[Keys.HAPTICS_ENABLED] ?: true
    }

    suspend fun setThemeMode(mode: ThemeMode) {
        context.ojoDataStore.edit { prefs ->
            prefs[Keys.THEME_MODE] = mode.storageValue
        }
    }

    suspend fun setUseDynamicColor(enabled: Boolean) {
        context.ojoDataStore.edit { prefs ->
            prefs[Keys.USE_DYNAMIC_COLOR] = enabled
        }
    }

    suspend fun setHapticsEnabled(enabled: Boolean) {
        context.ojoDataStore.edit { prefs ->
            prefs[Keys.HAPTICS_ENABLED] = enabled
        }
    }
}
