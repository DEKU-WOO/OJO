package com.ojo.app.data.cache

import android.content.Context
import coil3.EventListener
import coil3.ImageLoader
import coil3.SingletonImageLoader
import coil3.annotation.ExperimentalCoilApi
import coil3.decode.DataSource
import coil3.disk.DiskCache
import coil3.disk.directory
import coil3.memory.MemoryCache
import coil3.network.okhttp.OkHttpNetworkFetcherFactory
import coil3.request.ErrorResult
import coil3.request.ImageRequest
import coil3.request.SuccessResult
import coil3.request.allowRgb565
import coil3.request.crossfade
import com.ojo.app.data.db.OjoDatabase
import com.ojo.app.data.media.OjoPlayerPool
import com.ojo.app.data.network.WeiboHttpClient
import com.ojo.app.diagnostics.OjoAppLogger
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import java.io.File
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale
import java.util.concurrent.atomic.AtomicLong

data class CacheStatsSnapshot(
    val totalUsedBytes: Long = 0L,
    val totalLimitBytes: Long = MediaDiskCacheLimit.LIMIT_500M.bytes * 2L,
    val timelineItemCount: Int = 0,
    val timelineDbBytes: Long = 0L,
    val timelineTimeRange: String = "暂无缓存",
    val imageCacheBytes: Long = 0L,
    val imageCacheLimitBytes: Long = MediaDiskCacheLimit.LIMIT_500M.bytes,
    val imageCacheFileCount: Int = 0,
    val videoCacheBytes: Long = 0L,
    val videoCacheLimitBytes: Long = MediaDiskCacheLimit.LIMIT_500M.bytes,
    val videoCacheFileCount: Int = 0,
    val tempFileCount: Int = 0,
    val tempFileBytes: Long = 0L,
    val memoryCacheUsedBytes: Long = 0L,
    val memoryHits: Long = 0L,
    val diskHits: Long = 0L,
    val networkSuccess: Long = 0L,
    val networkFailure: Long = 0L,
    val lastAutoCleanAtMillis: Long = 0L,
    val lastAutoCleanRemovedPosts: Int = 0,
    val lastAutoCleanRemovedTempFiles: Int = 0,
) {
    val usageFraction: Float
        get() = if (totalLimitBytes > 0L) {
            (totalUsedBytes.toFloat() / totalLimitBytes.toFloat()).coerceIn(0f, 1f)
        } else {
            0f
        }

    fun formatLastAutoCleanLabel(): String {
        if (lastAutoCleanAtMillis <= 0L) return "尚未执行"
        val fmt = DateTimeFormatter.ofPattern("MM-dd HH:mm").withZone(ZoneId.systemDefault())
        val timeText = fmt.format(Instant.ofEpochMilli(lastAutoCleanAtMillis))
        return "$timeText（淘汰 ${lastAutoCleanRemovedPosts} 条 · 临时 ${lastAutoCleanRemovedTempFiles} 个）"
    }

    fun toSummaryText(): String = buildString {
        appendLine("总计占用: ${OjoCacheManager.formatBytes(totalUsedBytes)} / 上限 ${OjoCacheManager.formatBytes(totalLimitBytes)}")
        appendLine("时间线数据库: ${timelineItemCount} 条 / ${OjoCacheManager.formatBytes(timelineDbBytes)} ($timelineTimeRange)")
        appendLine("图片磁盘缓存: ${OjoCacheManager.formatBytes(imageCacheBytes)} / ${OjoCacheManager.formatBytes(imageCacheLimitBytes)} (${imageCacheFileCount} 文件)")
        appendLine("视频磁盘缓存: ${OjoCacheManager.formatBytes(videoCacheBytes)} / ${OjoCacheManager.formatBytes(videoCacheLimitBytes)} (${videoCacheFileCount} 文件)")
        appendLine("待清理临时文件: ${tempFileCount} 个 (${OjoCacheManager.formatBytes(tempFileBytes)})")
        appendLine("上次自动清理: ${formatLastAutoCleanLabel()}")
        append("本次运行命中: 内存=$memoryHits, 磁盘=$diskHits, 网络成功=$networkSuccess, 失败=$networkFailure, 内存占用=${OjoCacheManager.formatBytes(memoryCacheUsedBytes)}")
    }
}

/**
 * Coordinates Coil ImageLoader disk limit, runtime cache hit metrics,
 * real disk/database size scanning, and manual cache cleanup.
 */
object OjoCacheManager {
    const val IMAGE_CACHE_DIR = "image_cache"
    const val VIDEO_CACHE_DIR = "video_cache"
    const val LEGACY_MEDIA_CACHE_DIR = "media_cache"
    private const val SHARE_CACHE_DIR = "share"
    private const val LONG_SHARE_TMP_DIR = "long_share_tmp"
    private const val AI_SHARE_DIR = "ai_share"
    private const val UPDATES_CACHE_DIR = "updates"
    private const val STALE_APK_TTL_MILLIS = 24L * 60L * 60L * 1000L
    private const val SHARE_GRACE_PERIOD_MILLIS = 60L * 1000L
    private val TEMP_SUBDIRS = listOf(
        SHARE_CACHE_DIR,
        LONG_SHARE_TMP_DIR,
        AI_SHARE_DIR,
        UPDATES_CACHE_DIR,
        "temp_share",
        "ai_collage",
        "share_cards",
        "ojo_temp_media",
    )

    fun videoCacheDir(context: Context): File =
        File(context.applicationContext.cacheDir, VIDEO_CACHE_DIR).apply {
            if (!exists()) mkdirs()
        }

    fun cleanupLegacyMediaCacheDir(context: Context) {
        val legacyDir = File(context.applicationContext.cacheDir, LEGACY_MEDIA_CACHE_DIR)
        if (legacyDir.exists()) {
            val deleted = runCatching { legacyDir.deleteRecursively() }.getOrDefault(false)
            OjoAppLogger.i("CacheManager", "清理旧版残留视频缓存目录 media_cache: deleted=$deleted")
        }
    }

    private val memoryHitCount = AtomicLong(0L)
    private val diskHitCount = AtomicLong(0L)
    private val networkSuccessCount = AtomicLong(0L)
    private val networkFailureCount = AtomicLong(0L)

    private val metricsEventListener = object : EventListener() {
        override fun onSuccess(request: ImageRequest, result: SuccessResult) {
            when (result.dataSource) {
                DataSource.MEMORY_CACHE, DataSource.MEMORY -> memoryHitCount.incrementAndGet()
                DataSource.DISK -> diskHitCount.incrementAndGet()
                DataSource.NETWORK -> networkSuccessCount.incrementAndGet()
            }
        }

        override fun onError(request: ImageRequest, result: ErrorResult) {
            networkFailureCount.incrementAndGet()
        }
    }

    fun buildImageLoader(
        context: Context,
        diskLimit: MediaDiskCacheLimit = MediaDiskCacheLimit.LIMIT_500M,
    ): ImageLoader {
        val appContext = context.applicationContext
        val imageCacheDir = File(appContext.cacheDir, IMAGE_CACHE_DIR)
        val imageHttpClient = OkHttpClient.Builder()
            .addInterceptor { chain ->
                val original = chain.request()
                val reqBuilder = original.newBuilder()
                if (original.header("Referer").isNullOrBlank()) {
                    val urlLower = original.url.toString().lowercase()
                    val defaultReferer = if (urlLower.contains("sinajs.cn") || urlLower.contains("emoticon")) {
                        WeiboHttpClient.DESKTOP_ORIGIN_REFERER
                    } else {
                        WeiboHttpClient.MOBILE_ORIGIN_REFERER
                    }
                    reqBuilder.header("Referer", defaultReferer)
                }
                if (original.header("User-Agent").isNullOrBlank()) {
                    reqBuilder.header("User-Agent", WeiboHttpClient.MOBILE_USER_AGENT)
                }
                chain.proceed(reqBuilder.build())
            }
            .build()
        return ImageLoader.Builder(appContext)
            .components {
                add(OkHttpNetworkFetcherFactory(callFactory = { imageHttpClient }))
            }
            .memoryCache {
                MemoryCache.Builder()
                    .maxSizePercent(appContext, 0.20)
                    .build()
            }
            .diskCache {
                DiskCache.Builder()
                    .directory(imageCacheDir)
                    .maxSizeBytes(diskLimit.bytes)
                    .build()
            }
            .eventListener(metricsEventListener)
            .allowRgb565(false)
            .crossfade(false)
            .build()
    }

    fun applyDiskCacheLimit(context: Context, diskLimit: MediaDiskCacheLimit) {
        SingletonImageLoader.setUnsafe(buildImageLoader(context, diskLimit))
        OjoPlayerPool.applyDiskCacheLimit(context, diskLimit)
    }

    suspend fun applyDiskCacheLimitSuspend(context: Context, diskLimit: MediaDiskCacheLimit) {
        SingletonImageLoader.setUnsafe(buildImageLoader(context, diskLimit))
        OjoPlayerPool.applyDiskCacheLimitSuspend(context, diskLimit)
    }

    /**
     * Silent startup sweep for temporary artifacts:
     * - Recursively deletes stale files inside `cacheDir/share/` & `cacheDir/long_share_tmp/`
     * - Recursively deletes downloaded APK installers inside `cacheDir/updates/` older than 24 hours
     * - Cleans other temporary subdirectories older than 24 hours
     */
    suspend fun cleanAutoTempFiles(context: Context): Int = withContext(Dispatchers.IO) {
        val cacheDir = context.applicationContext.cacheDir
        val now = System.currentTimeMillis()
        var deletedCount = 0

        deletedCount += deleteFilesRecursively(
            dir = File(cacheDir, SHARE_CACHE_DIR),
            minAgeMillis = SHARE_GRACE_PERIOD_MILLIS,
            nowMillis = now,
        )
        deletedCount += deleteFilesRecursively(
            dir = File(cacheDir, LONG_SHARE_TMP_DIR),
            minAgeMillis = SHARE_GRACE_PERIOD_MILLIS,
            nowMillis = now,
        )
        deletedCount += deleteFilesRecursively(
            dir = File(cacheDir, AI_SHARE_DIR),
            minAgeMillis = SHARE_GRACE_PERIOD_MILLIS,
            nowMillis = now,
        )
        deletedCount += deleteFilesRecursively(
            dir = File(cacheDir, UPDATES_CACHE_DIR),
            minAgeMillis = STALE_APK_TTL_MILLIS,
            nowMillis = now,
        )
        listOf("temp_share", "ai_collage", "share_cards", "ojo_temp_media").forEach { dirName ->
            deletedCount += deleteFilesRecursively(
                dir = File(cacheDir, dirName),
                minAgeMillis = STALE_APK_TTL_MILLIS,
                nowMillis = now,
            )
        }
        cacheDir.listFiles()?.forEach { file ->
            if (file.isFile &&
                (file.name.endsWith(".tmp") || file.name.startsWith("ojo_temp_")) &&
                now - file.lastModified() >= STALE_APK_TTL_MILLIS
            ) {
                if (file.delete()) deletedCount++
            }
        }
        deletedCount
    }

    suspend fun scanStats(
        context: Context,
        config: CacheConfig,
    ): CacheStatsSnapshot = withContext(Dispatchers.IO) {
        val appContext = context.applicationContext
        val imageDir = File(appContext.cacheDir, IMAGE_CACHE_DIR)
        val videoDir = File(appContext.cacheDir, VIDEO_CACHE_DIR)

        val (imageBytes, imageFiles) = measureDirectory(imageDir)
        val (videoBytes, videoFiles) = measureDirectory(videoDir)
        val (tempBytes, tempFiles) = measureTempFiles(appContext.cacheDir)
        val dbBytes = measureTimelineDatabaseBytes(appContext)
        val db = runCatching { OjoDatabase.getInstance(appContext) }.getOrNull()
        val timelineCount = runCatching { db?.postDao()?.countAllRealPosts() ?: 0 }.getOrDefault(0)
        val timeRangeLabel = if (timelineCount > 0 && db != null) {
            runCatching {
                val oldest = db.postDao().getOldestTimestampMillis()
                val newest = db.postDao().getNewestTimestampMillis()
                if (oldest != null && newest != null) {
                    val fmt = DateTimeFormatter.ofPattern("MM-dd").withZone(ZoneId.systemDefault())
                    "${fmt.format(Instant.ofEpochMilli(oldest))} ~ ${fmt.format(Instant.ofEpochMilli(newest))}"
                } else {
                    "已缓存 $timelineCount 条"
                }
            }.getOrDefault("已缓存 $timelineCount 条")
        } else {
            "暂无缓存"
        }

        val memUsedBytes = runCatching {
            SingletonImageLoader.get(appContext).memoryCache?.size ?: 0L
        }.getOrDefault(0L)
        val autoCleanStatus = runCatching {
            CachePreferencesRepository(appContext).getAutoCleanStatus()
        }.getOrDefault(AutoCleanStatus())

        val totalUsed = dbBytes + imageBytes + videoBytes + tempBytes
        CacheStatsSnapshot(
            totalUsedBytes = totalUsed,
            totalLimitBytes = config.totalMediaLimitBytes,
            timelineItemCount = timelineCount,
            timelineDbBytes = dbBytes,
            timelineTimeRange = timeRangeLabel,
            imageCacheBytes = imageBytes,
            imageCacheLimitBytes = config.mediaDiskCacheLimit.bytes,
            imageCacheFileCount = imageFiles,
            videoCacheBytes = videoBytes,
            videoCacheLimitBytes = config.mediaDiskCacheLimit.bytes,
            videoCacheFileCount = videoFiles,
            tempFileCount = tempFiles,
            tempFileBytes = tempBytes,
            memoryCacheUsedBytes = memUsedBytes,
            memoryHits = memoryHitCount.get(),
            diskHits = diskHitCount.get(),
            networkSuccess = networkSuccessCount.get(),
            networkFailure = networkFailureCount.get(),
            lastAutoCleanAtMillis = autoCleanStatus.lastRunAtMillis,
            lastAutoCleanRemovedPosts = autoCleanStatus.removedPostsCount,
            lastAutoCleanRemovedTempFiles = autoCleanStatus.removedTempFilesCount,
        )
    }

    @OptIn(ExperimentalCoilApi::class)
    suspend fun clearMediaCache(context: Context) {
        val appContext = context.applicationContext
        withContext(Dispatchers.Main) {
            OjoPlayerPool.releaseForCacheClear()
        }
        withContext(Dispatchers.IO) {
            runCatching {
                val loader = SingletonImageLoader.get(appContext)
                loader.memoryCache?.clear()
                loader.diskCache?.clear()
            }
            OjoPlayerPool.releaseAndDeleteVideoCache(appContext)
            deleteDirectoryContents(File(appContext.cacheDir, IMAGE_CACHE_DIR))
            deleteDirectoryContents(File(appContext.cacheDir, VIDEO_CACHE_DIR))
            val legacyDir = File(appContext.cacheDir, LEGACY_MEDIA_CACHE_DIR)
            if (legacyDir.exists()) {
                runCatching { legacyDir.deleteRecursively() }
            }
            TEMP_SUBDIRS.forEach { dirName ->
                deleteDirectoryContents(File(appContext.cacheDir, dirName))
            }
            appContext.cacheDir.listFiles()?.forEach { file ->
                if (file.isFile && (file.name.endsWith(".tmp") || file.name.startsWith("ojo_temp_"))) {
                    file.delete()
                }
            }
            OjoAppLogger.i("CacheManager", "已清空图片/视频磁盘缓存、内存缓存及临时文件")
        }
    }

    suspend fun clearTimelineCache(context: Context) = withContext(Dispatchers.IO) {
        val appContext = context.applicationContext
        runCatching {
            val db = OjoDatabase.getInstance(appContext)
            db.postDao().clearAllPosts()
            db.readingAnchorDao().clearAll()
        }
        OjoAppLogger.i("CacheManager", "已清空时间线本地缓存（保留设置、屏蔽词与关注分组）")
    }

    fun formatBytes(bytes: Long): String {
        if (bytes <= 0L) return "0 KB"
        val kb = bytes / 1024.0
        if (kb < 1024.0) {
            return String.format(Locale.US, "%.1f KB", kb)
        }
        val mb = kb / 1024.0
        if (mb < 1024.0) {
            return String.format(Locale.US, "%.1f MB", mb)
        }
        val gb = mb / 1024.0
        return String.format(Locale.US, "%.2f GB", gb)
    }

    private fun measureDirectory(dir: File): Pair<Long, Int> {
        if (!dir.exists() || !dir.isDirectory) return 0L to 0
        var totalBytes = 0L
        var fileCount = 0
        dir.walkTopDown().forEach { file ->
            if (file.isFile) {
                totalBytes += file.length()
                fileCount++
            }
        }
        return totalBytes to fileCount
    }

    private fun measureTempFiles(cacheDir: File): Pair<Long, Int> {
        var totalBytes = 0L
        var fileCount = 0
        TEMP_SUBDIRS.forEach { name ->
            val (b, c) = measureDirectory(File(cacheDir, name))
            totalBytes += b
            fileCount += c
        }
        cacheDir.listFiles()?.forEach { file ->
            if (file.isFile && (file.name.endsWith(".tmp") || file.name.startsWith("ojo_temp_"))) {
                totalBytes += file.length()
                fileCount++
            }
        }
        return totalBytes to fileCount
    }

    private fun measureTimelineDatabaseBytes(context: Context): Long {
        val dbDir = File(context.applicationInfo.dataDir, "databases")
        if (!dbDir.exists() || !dbDir.isDirectory) return 0L
        return dbDir.listFiles()
            ?.filter { it.isFile && (it.name.endsWith(".db") || it.name.endsWith("-wal") || it.name.endsWith("-shm")) }
            ?.sumOf { it.length() }
            ?: 0L
    }

    private fun deleteDirectoryContents(dir: File) {
        if (!dir.exists() || !dir.isDirectory) return
        dir.listFiles()?.forEach { child ->
            child.deleteRecursively()
        }
    }

    private fun deleteFilesRecursively(
        dir: File,
        minAgeMillis: Long,
        nowMillis: Long,
    ): Int {
        if (!dir.exists() || !dir.isDirectory) return 0
        var removed = 0
        dir.walkBottomUp().forEach { entry ->
            if (entry == dir) return@forEach
            if (entry.isFile) {
                if (nowMillis - entry.lastModified() >= minAgeMillis) {
                    if (runCatching { entry.delete() }.getOrDefault(false)) {
                        removed++
                    }
                }
            } else if (entry.isDirectory && entry.listFiles().isNullOrEmpty()) {
                runCatching { entry.delete() }
            }
        }
        return removed
    }
}
