package com.ojo.app.data.preferences

import android.content.Context
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import com.ojo.app.data.db.entity.PostEntity
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

/**
 * Persists lightweight feed & discovery UI preferences via DataStore
 * (last selected following group and recent 20 search queries).
 */
class FeedPreferencesRepository(private val context: Context) {

    private val historyJson = Json {
        ignoreUnknownKeys = true
    }

    private object Keys {
        val LAST_SELECTED_GROUP_ID = stringPreferencesKey("feed_last_selected_group_id")
        val SEARCH_HISTORY_JSON = stringPreferencesKey("discover_search_history_json")
    }

    val lastSelectedGroupId: Flow<String> = context.ojoDataStore.data.map { prefs ->
        prefs[Keys.LAST_SELECTED_GROUP_ID]?.takeIf { it.isNotBlank() }
            ?: PostEntity.GROUP_ALL_FOLLOWING
    }

    val searchHistory: Flow<List<String>> = context.ojoDataStore.data.map { prefs ->
        decodeHistory(prefs[Keys.SEARCH_HISTORY_JSON])
    }

    suspend fun getLastSelectedGroupId(): String = lastSelectedGroupId.first()

    suspend fun setLastSelectedGroupId(groupId: String) {
        val target = groupId.trim().ifBlank { PostEntity.GROUP_ALL_FOLLOWING }
        context.ojoDataStore.edit { prefs ->
            prefs[Keys.LAST_SELECTED_GROUP_ID] = target
        }
    }

    suspend fun addSearchHistory(query: String) {
        val clean = query.trim()
        if (clean.isBlank()) return
        context.ojoDataStore.edit { prefs ->
            val current = decodeHistory(prefs[Keys.SEARCH_HISTORY_JSON])
            val updated = buildList {
                add(clean)
                current.forEach { existing ->
                    if (!existing.equals(clean, ignoreCase = false) && size < MAX_SEARCH_HISTORY) {
                        add(existing)
                    }
                }
            }
            prefs[Keys.SEARCH_HISTORY_JSON] = historyJson.encodeToString(updated)
        }
    }

    suspend fun removeSearchHistory(query: String) {
        val clean = query.trim()
        context.ojoDataStore.edit { prefs ->
            val updated = decodeHistory(prefs[Keys.SEARCH_HISTORY_JSON]).filterNot { it == clean }
            prefs[Keys.SEARCH_HISTORY_JSON] = historyJson.encodeToString(updated)
        }
    }

    suspend fun clearSearchHistory() {
        context.ojoDataStore.edit { prefs ->
            prefs.remove(Keys.SEARCH_HISTORY_JSON)
        }
    }

    suspend fun replaceSearchHistory(items: List<String>) {
        val cleaned = items
            .map { it.trim() }
            .filter { it.isNotBlank() }
            .distinct()
            .take(MAX_SEARCH_HISTORY)
        context.ojoDataStore.edit { prefs ->
            if (cleaned.isEmpty()) {
                prefs.remove(Keys.SEARCH_HISTORY_JSON)
            } else {
                prefs[Keys.SEARCH_HISTORY_JSON] = historyJson.encodeToString(cleaned)
            }
        }
    }

    private fun decodeHistory(raw: String?): List<String> {
        if (raw.isNullOrBlank()) return emptyList()
        return runCatching { historyJson.decodeFromString<List<String>>(raw) }
            .getOrDefault(emptyList())
            .map { it.trim() }
            .filter { it.isNotBlank() }
            .distinct()
            .take(MAX_SEARCH_HISTORY)
    }

    companion object {
        const val MAX_SEARCH_HISTORY = 20
    }
}
