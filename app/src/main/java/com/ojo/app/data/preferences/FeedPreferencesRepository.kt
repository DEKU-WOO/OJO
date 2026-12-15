package com.ojo.app.data.preferences

import android.content.Context
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import com.ojo.app.data.db.entity.PostEntity
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map

/**
 * Persists lightweight feed UI preferences (e.g., last selected following group) via DataStore.
 */
class FeedPreferencesRepository(private val context: Context) {

    private object Keys {
        val LAST_SELECTED_GROUP_ID = stringPreferencesKey("feed_last_selected_group_id")
    }

    val lastSelectedGroupId: Flow<String> = context.ojoDataStore.data.map { prefs ->
        prefs[Keys.LAST_SELECTED_GROUP_ID]?.takeIf { it.isNotBlank() }
            ?: PostEntity.GROUP_ALL_FOLLOWING
    }

    suspend fun getLastSelectedGroupId(): String = lastSelectedGroupId.first()

    suspend fun setLastSelectedGroupId(groupId: String) {
        val target = groupId.trim().ifBlank { PostEntity.GROUP_ALL_FOLLOWING }
        context.ojoDataStore.edit { prefs ->
            prefs[Keys.LAST_SELECTED_GROUP_ID] = target
        }
    }
}
