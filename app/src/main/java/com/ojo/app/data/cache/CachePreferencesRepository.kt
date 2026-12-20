package com.ojo.app.data.cache

import android.content.Context
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.longPreferencesKey
import com.ojo.app.data.preferences.ojoDataStore
import com.ojo.app.diagnostics.OjoAppLogger
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map

enum class AutoCleanDays(val days: Int, val label: String) {
    DAYS_30(30, "30 天"),
    DAYS_60(60, "60 天"),
    DAYS_90(90, "90 天"),
    ;

    companion object {
        fun fromDays(days: Int?): AutoCleanDays =
            entries.firstOrNull { it.days == days } ?: DAYS_60
    }
}

enum class TimelineMaxCount(val count: Int, val label: String) {
    COUNT_5000(5_000, "5,000 条"),
    COUNT_10000(10_000, "1 万条"),
    COUNT_20000(20_000, "2 万条"),
    ;

    companion object {
        fun fromCount(count: Int?): TimelineMaxCount =
            entries.firstOrNull { it.count == count } ?: COUNT_10000
    }
}

enum class MediaDiskCacheLimit(val megabytes: Int, val label: String) {
    LIMIT_500M(500, "500M"),
    LIMIT_1G(1024, "1G"),
    LIMIT_2G(2048, "2G"),
    ;

    val bytes: Long
        get() = megabytes.toLong() * 1024L * 1024L

    companion object {
        fun fromMegabytes(mb: Int?): MediaDiskCacheLimit =
            entries.firstOrNull { it.megabytes == mb } ?: LIMIT_500M
    }
}

data class CacheConfig(
    val autoCleanDays: AutoCleanDays = AutoCleanDays.DAYS_60,
    val timelineMaxCount: TimelineMaxCount = TimelineMaxCount.COUNT_10000,
    val mediaDiskCacheLimit: MediaDiskCacheLimit = MediaDiskCacheLimit.LIMIT_500M,
) {
    val totalMediaLimitBytes: Long
        get() = mediaDiskCacheLimit.bytes * 2L

    fun toSummaryLine(): String =
        "自动清理=${autoCleanDays.label} | 时间线上限=${timelineMaxCount.label} | 单池媒体上限=${mediaDiskCacheLimit.label} (双池总上限 ${OjoCacheManager.formatBytes(totalMediaLimitBytes)})"
}

data class AutoCleanStatus(
    val lastRunAtMillis: Long = 0L,
    val removedPostsCount: Int = 0,
    val removedTempFilesCount: Int = 0,
)

class CachePreferencesRepository(private val context: Context) {

    private object Keys {
        val AUTO_CLEAN_DAYS = intPreferencesKey("cache_auto_clean_days")
        val TIMELINE_MAX_COUNT = intPreferencesKey("cache_timeline_max_count")
        val MEDIA_DISK_LIMIT_MB = intPreferencesKey("cache_media_disk_limit_mb")
        val LAST_AUTO_CLEAN_AT = longPreferencesKey("cache_last_auto_clean_at")
        val LAST_AUTO_CLEAN_REMOVED_POSTS = intPreferencesKey("cache_last_auto_clean_removed_posts")
        val LAST_AUTO_CLEAN_REMOVED_TEMP = intPreferencesKey("cache_last_auto_clean_removed_temp")
    }

    val cacheConfig: Flow<CacheConfig> = context.ojoDataStore.data.map { prefs ->
        CacheConfig(
            autoCleanDays = AutoCleanDays.fromDays(prefs[Keys.AUTO_CLEAN_DAYS]),
            timelineMaxCount = TimelineMaxCount.fromCount(prefs[Keys.TIMELINE_MAX_COUNT]),
            mediaDiskCacheLimit = MediaDiskCacheLimit.fromMegabytes(prefs[Keys.MEDIA_DISK_LIMIT_MB]),
        )
    }

    val autoCleanStatus: Flow<AutoCleanStatus> = context.ojoDataStore.data.map { prefs ->
        AutoCleanStatus(
            lastRunAtMillis = prefs[Keys.LAST_AUTO_CLEAN_AT] ?: 0L,
            removedPostsCount = prefs[Keys.LAST_AUTO_CLEAN_REMOVED_POSTS] ?: 0,
            removedTempFilesCount = prefs[Keys.LAST_AUTO_CLEAN_REMOVED_TEMP] ?: 0,
        )
    }

    suspend fun getAutoCleanStatus(): AutoCleanStatus = autoCleanStatus.first()

    suspend fun recordAutoCleanResult(
        removedPostsCount: Int,
        removedTempFilesCount: Int,
        timestampMillis: Long = System.currentTimeMillis(),
    ) {
        context.ojoDataStore.edit { prefs ->
            prefs[Keys.LAST_AUTO_CLEAN_AT] = timestampMillis
            prefs[Keys.LAST_AUTO_CLEAN_REMOVED_POSTS] = removedPostsCount.coerceAtLeast(0)
            prefs[Keys.LAST_AUTO_CLEAN_REMOVED_TEMP] = removedTempFilesCount.coerceAtLeast(0)
        }
    }

    suspend fun setAutoCleanDays(option: AutoCleanDays) {
        context.ojoDataStore.edit { prefs ->
            prefs[Keys.AUTO_CLEAN_DAYS] = option.days
        }
        OjoAppLogger.i("CacheConfig", "更新自动清理周期 -> ${option.label}")
    }

    suspend fun setTimelineMaxCount(option: TimelineMaxCount) {
        context.ojoDataStore.edit { prefs ->
            prefs[Keys.TIMELINE_MAX_COUNT] = option.count
        }
        OjoAppLogger.i("CacheConfig", "更新时间线保留上限 -> ${option.label}")
    }

    suspend fun setMediaDiskCacheLimit(option: MediaDiskCacheLimit) {
        context.ojoDataStore.edit { prefs ->
            prefs[Keys.MEDIA_DISK_LIMIT_MB] = option.megabytes
        }
        OjoCacheManager.applyDiskCacheLimitSuspend(context, option)
        OjoAppLogger.i("CacheConfig", "更新媒体磁盘缓存上限 -> ${option.label}")
    }
}
