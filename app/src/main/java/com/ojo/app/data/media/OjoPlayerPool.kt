package com.ojo.app.data.media

import android.content.Context
import android.net.Uri
import androidx.annotation.OptIn
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.VideoSize
import androidx.media3.common.util.UnstableApi
import androidx.media3.database.StandaloneDatabaseProvider
import androidx.media3.datasource.DefaultHttpDataSource
import androidx.media3.datasource.HttpDataSource
import androidx.media3.datasource.cache.CacheDataSource
import androidx.media3.datasource.cache.CacheKeyFactory
import androidx.media3.datasource.cache.LeastRecentlyUsedCacheEvictor
import androidx.media3.datasource.cache.SimpleCache
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.SeekParameters
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import com.ojo.app.data.cache.MediaDiskCacheLimit
import com.ojo.app.data.cache.OjoCacheManager
import com.ojo.app.data.db.model.PostMediaItem
import com.ojo.app.data.db.model.VideoQualityVariant
import com.ojo.app.data.feed.WeiboFeedParser
import com.ojo.app.data.network.WeiboHttpClient
import com.ojo.app.diagnostics.OjoAppLogger
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.util.Locale

data class OjoPlayerState(
    val activePostId: String? = null,
    val variants: List<VideoQualityVariant> = emptyList(),
    val activeVariant: VideoQualityVariant? = null,
    val refreshedMedia: PostMediaItem? = null,
    val isMuted: Boolean = true,
    val playbackSpeed: Float = 1.0f,
    val isFirstFrameRendered: Boolean = false,
    val isPlaying: Boolean = false,
    val isEnded: Boolean = false,
    val isBuffering: Boolean = false,
    val isRefreshingStream: Boolean = false,
    val durationMs: Long = 0L,
    val videoWidth: Int = 0,
    val videoHeight: Int = 0,
    val errorMessage: String? = null,
    val pendingSeekPositionMs: Long? = null,
) {
    val isLandscapeVideo: Boolean
        get() = videoWidth > 0 && videoHeight > 0 && videoWidth > videoHeight
}

/**
 * Global single-instance ExoPlayer pool.
 * Guarantees at most 1 active ExoPlayer across the entire app, allowing zero-black-screen
 * Surface handoff between inline feed cards and the fullscreen player, plus single-shot
 * silent stream refresh when legacy/expired Weibo video URLs return 403/410 or expire.
 */
@OptIn(UnstableApi::class)
object OjoPlayerPool {

    private const val TAG = "PlayerPool"
    private const val STARTUP_QUALITY_MATCH_TIMEOUT_MS = 900L
    private const val HOST_LOCAL_LIMIT = "locallimit.us.sinaimg.cn"
    private const val HOST_WEIBO_CDN_VIDEO = "f.video.weibocdn.com"
    private const val GENERIC_PLAYBACK_ERROR_MSG = "视频播放失败，请稍后重试"
    private const val REGION_LIMITED_ERROR_MSG = "该视频仅限中国大陆境内网络播放（地区受限）"
    private const val EXPIRED_403_ERROR_MSG = "视频签名已过期且自动刷新失败，请稍后重试"
    private const val MISSING_REFERER_403_ERROR_MSG = "视频防盗链拦截 (HTTP 403，缺少或无效 Referer)，请刷新后重试"

    private data class VideoErrorDiagnosis(
        val userMessage: String,
        val logDetail: String,
        val httpCode: Int? = null,
        val isRegionLimited: Boolean = false,
        val isExpired403: Boolean = false,
        val isMissingReferer403: Boolean = false,
    )

    private val cacheLock = Any()
    @Volatile
    private var currentCacheLimitBytes: Long = MediaDiskCacheLimit.LIMIT_500M.bytes
    @Volatile
    private var sharedCache: SimpleCache? = null
    @Volatile
    private var sharedCacheDataSourceFactory: CacheDataSource.Factory? = null

    private var exoPlayer: ExoPlayer? = null
    private val failedUrls = mutableSetOf<String>()
    private var defaultPlaybackSpeed: Float = 1.0f
    private var lastValidPositionMs: Long = 0L

    // At most 1 silent auto-refresh per postId per app session to prevent retry loops
    private val autoRefreshedPostIds = mutableSetOf<String>()
    private val refreshInFlightPostIds = mutableSetOf<String>()
    private val menuEnrichedPostIds = mutableSetOf<String>()
    private var activeRefreshJob: Job? = null
    private var startupMatchJob: Job? = null
    private var menuEnrichJob: Job? = null

    private var refreshScope: CoroutineScope? = null
    private var videoRefresher: (suspend (postId: String) -> PostMediaItem?)? = null
    private var preferredVariantSelector: ((List<VideoQualityVariant>) -> VideoQualityVariant?)? = null

    private val _state = MutableStateFlow(OjoPlayerState())
    val state: StateFlow<OjoPlayerState> = _state.asStateFlow()

    val currentPlayer: ExoPlayer?
        get() = exoPlayer

    fun configure(
        scope: CoroutineScope,
        refresher: suspend (postId: String) -> PostMediaItem?,
        variantSelector: (List<VideoQualityVariant>) -> VideoQualityVariant?,
    ) {
        refreshScope = scope
        videoRefresher = refresher
        preferredVariantSelector = variantSelector
    }

    private val playerListener = object : Player.Listener {
        override fun onRenderedFirstFrame() {
            _state.value = _state.value.copy(
                isFirstFrameRendered = true,
                isRefreshingStream = false,
                errorMessage = null,
                pendingSeekPositionMs = null,
            )
        }

        override fun onIsPlayingChanged(isPlaying: Boolean) {
            _state.value = _state.value.copy(isPlaying = isPlaying)
        }

        override fun onPlaybackStateChanged(playbackState: Int) {
            val player = exoPlayer
            val current = _state.value
            val rawDuration = player?.duration?.takeIf { it > 0L } ?: 0L
            val knownDuration = current.durationMs
            val currentPos = player?.currentPosition?.coerceAtLeast(0L) ?: 0L

            if (playbackState == Player.STATE_READY && rawDuration > 1_000L && currentPos > 500L) {
                lastValidPositionMs = currentPos
            }

            if (playbackState == Player.STATE_ENDED) {
                val pendingSeek = current.pendingSeekPositionMs
                val looksLikeCorruptShortEnd = rawDuration <= 0L ||
                    (knownDuration > 3_000L && rawDuration in 1L..1_500L) ||
                    (pendingSeek != null && pendingSeek > 1_500L && currentPos < 1_000L && knownDuration > 3_000L)
                if (looksLikeCorruptShortEnd && player != null) {
                    val badVariant = current.activeVariant
                    val badUrl = badVariant?.url.orEmpty()
                    if (badUrl.isNotBlank()) {
                        failedUrls += badUrl
                    }
                    val recoverPos = maxOf(pendingSeek ?: 0L, lastValidPositionMs).coerceAtLeast(0L)
                    OjoAppLogger.w(
                        TAG,
                        "检测到异常视频流提前结束，拦截假重播态 postId=${current.activePostId}, " +
                            "label=${badVariant?.label}, dur=${rawDuration}ms, pos=${currentPos}ms, recoverPos=${recoverPos}ms",
                    )
                    val fallback = current.variants.firstOrNull {
                        it.url.isNotBlank() && it.url !in failedUrls && it.url != badUrl
                    }
                    if (fallback != null) {
                        _state.value = current.copy(
                            activeVariant = fallback,
                            isEnded = false,
                            isBuffering = true,
                            errorMessage = null,
                            pendingSeekPositionMs = recoverPos.takeIf { it > 0L },
                        )
                        startPlaybackAtPosition(
                            player = player,
                            url = fallback.url,
                            startPositionMs = recoverPos,
                            playWhenReady = true,
                        )
                        OjoAppLogger.i(
                            TAG,
                            "异常流自动回退健康清晰度 -> ${fallback.label} @ ${recoverPos}ms (host=${sanitizeVideoHost(fallback.url)})",
                        )
                        return
                    }
                    _state.value = current.copy(
                        isPlaying = false,
                        isBuffering = false,
                        isEnded = false,
                        isRefreshingStream = false,
                        pendingSeekPositionMs = null,
                        errorMessage = "当前清晰度视频流异常，请切换其他清晰度或重试",
                    )
                    return
                }
            }

            val resolvedDuration = when {
                rawDuration > 1_000L -> rawDuration
                knownDuration > 1_000L -> knownDuration
                rawDuration > 0L -> rawDuration
                else -> knownDuration
            }
            val clearPendingSeek = playbackState == Player.STATE_READY || playbackState == Player.STATE_ENDED
            _state.value = current.copy(
                isBuffering = playbackState == Player.STATE_BUFFERING || current.isRefreshingStream,
                isEnded = playbackState == Player.STATE_ENDED && resolvedDuration > 0L,
                durationMs = resolvedDuration,
                pendingSeekPositionMs = if (clearPendingSeek) null else current.pendingSeekPositionMs,
            )
        }

        override fun onVideoSizeChanged(videoSize: VideoSize) {
            if (videoSize.width > 0 && videoSize.height > 0) {
                _state.value = _state.value.copy(
                    videoWidth = videoSize.width,
                    videoHeight = videoSize.height,
                )
            }
        }

        override fun onPlayerError(error: PlaybackException) {
            val current = _state.value
            val failingUrl = current.activeVariant?.url
            if (!failingUrl.isNullOrBlank()) {
                failedUrls += failingUrl
            }
            val isExpired = failingUrl.isNullOrBlank() || WeiboFeedParser.isVideoUrlExpired(failingUrl)
            val diagnosis = diagnosePlaybackError(error, failingUrl, isExpired)
            val httpCode = diagnosis.httpCode
            val isAuthOrGone = httpCode == 403 || httpCode == 410
            OjoAppLogger.w(
                TAG,
                "播放失败(${current.activeVariant?.label}, expired=$isExpired): ${diagnosis.logDetail}",
            )

            val postId = current.activePostId
            val playerPos = exoPlayer?.currentPosition?.coerceAtLeast(0L) ?: 0L
            val resumePos = if (playerPos > 500L) playerPos else maxOf(current.pendingSeekPositionMs ?: 0L, lastValidPositionMs)

            // On HTTP 403/410 or expired URL, immediately try silent single-shot stream refresh
            if (!diagnosis.isRegionLimited && (isAuthOrGone || isExpired) && !postId.isNullOrBlank()) {
                val triggered = tryAutoRefreshStream(
                    postId = postId,
                    reason = when {
                        diagnosis.isExpired403 -> "expired HTTP 403"
                        diagnosis.isMissingReferer403 -> "f.video.weibocdn.com HTTP 403"
                        else -> "http=${httpCode ?: error.errorCodeName}"
                    },
                    preservePosition = true,
                    resumePositionMs = resumePos,
                    fallbackErrorMessage = diagnosis.userMessage,
                )
                if (triggered) return
            }

            // Automatic fallback to next untried quality variant (preferring non-region-limited host when region-blocked)
            val fallback = if (diagnosis.isRegionLimited) {
                current.variants.firstOrNull {
                    it.url.isNotBlank() &&
                        it.url !in failedUrls &&
                        !it.url.contains(HOST_LOCAL_LIMIT, ignoreCase = true)
                }
            } else {
                current.variants.firstOrNull { it.url.isNotBlank() && it.url !in failedUrls }
            }
            val player = exoPlayer
            if (fallback != null && player != null) {
                OjoAppLogger.i(TAG, "自动回退清晰度 -> ${fallback.label}")
                _state.value = current.copy(
                    activeVariant = fallback,
                    errorMessage = null,
                    pendingSeekPositionMs = resumePos.takeIf { it > 0L },
                )
                startPlaybackAtPosition(
                    player = player,
                    url = fallback.url,
                    startPositionMs = resumePos,
                    playWhenReady = true,
                )
                return
            }

            // No untried variant remaining — try one silent refresh for any PlaybackException
            if (!diagnosis.isRegionLimited && !postId.isNullOrBlank()) {
                val triggered = tryAutoRefreshStream(
                    postId = postId,
                    reason = "PlaybackException/${error.errorCodeName}",
                    preservePosition = true,
                    resumePositionMs = resumePos,
                    fallbackErrorMessage = diagnosis.userMessage,
                )
                if (triggered) return
            }

            _state.value = current.copy(
                isPlaying = false,
                isBuffering = false,
                isRefreshingStream = false,
                errorMessage = diagnosis.userMessage,
                pendingSeekPositionMs = null,
            )
        }
    }

    private fun findHttpInvalidResponseException(error: Throwable?): HttpDataSource.InvalidResponseCodeException? {
        var current: Throwable? = error
        var depth = 0
        while (current != null && depth < 8) {
            if (current is HttpDataSource.InvalidResponseCodeException) {
                return current
            }
            current = current.cause
            depth++
        }
        return null
    }

    private fun sanitizeVideoUrlForLog(rawUrl: String?): String {
        val trimmed = rawUrl?.trim().orEmpty()
        if (trimmed.isBlank()) return "unknown"
        val clean = trimmed.substringBefore('?').substringBefore('#')
        val withoutScheme = clean.removePrefix("https://").removePrefix("http://")
        return OjoAppLogger.redact(withoutScheme.take(96).ifBlank { "unknown" })
    }

    private fun sanitizeVideoHost(rawUrl: String?): String {
        val trimmed = rawUrl?.trim().orEmpty()
        if (trimmed.isBlank()) return "unknown"
        val clean = trimmed.substringBefore('?').substringBefore('#')
        val host = clean.substringAfter("://", missingDelimiterValue = clean)
            .substringBefore('/')
            .substringBefore(':')
            .trim()
        return OjoAppLogger.redact(host.ifBlank { "unknown" })
    }

    private fun diagnosePlaybackError(
        error: PlaybackException,
        activeUrl: String?,
        isExpired: Boolean,
    ): VideoErrorDiagnosis {
        val httpEx = findHttpInvalidResponseException(error)
        val httpCode = httpEx?.responseCode
        val dataSpecUrl = httpEx?.dataSpec?.uri?.toString()
        val urlsToInspect = listOfNotNull(dataSpecUrl, activeUrl).filter { it.isNotBlank() }

        val isRegionLimited = urlsToInspect.any { it.contains(HOST_LOCAL_LIMIT, ignoreCase = true) } ||
            error.message.orEmpty().contains(HOST_LOCAL_LIMIT, ignoreCase = true) ||
            httpEx?.message.orEmpty().contains(HOST_LOCAL_LIMIT, ignoreCase = true)

        val isWeiboCdn = urlsToInspect.any { it.contains(HOST_WEIBO_CDN_VIDEO, ignoreCase = true) }
        val isExpired403 = httpCode == 403 && isExpired
        val isMissingReferer403 = httpCode == 403 && !isExpired && isWeiboCdn

        val targetForLog = sanitizeVideoUrlForLog(dataSpecUrl ?: activeUrl)
        return when {
            isRegionLimited -> VideoErrorDiagnosis(
                userMessage = REGION_LIMITED_ERROR_MSG,
                logDetail = "命中仅大陆可播域名($HOST_LOCAL_LIMIT) http=$httpCode code=${error.errorCodeName} url=$targetForLog",
                httpCode = httpCode,
                isRegionLimited = true,
            )

            isExpired403 -> VideoErrorDiagnosis(
                userMessage = EXPIRED_403_ERROR_MSG,
                logDetail = "视频签名已过期(HTTP 403)且自动刷新未恢复 url=$targetForLog",
                httpCode = httpCode,
                isExpired403 = true,
            )

            isMissingReferer403 -> VideoErrorDiagnosis(
                userMessage = MISSING_REFERER_403_ERROR_MSG,
                logDetail = "命中 $HOST_WEIBO_CDN_VIDEO HTTP 403（缺少或无效 Referer） url=$targetForLog",
                httpCode = httpCode,
                isMissingReferer403 = true,
            )

            else -> VideoErrorDiagnosis(
                userMessage = GENERIC_PLAYBACK_ERROR_MSG,
                logDetail = "http=$httpCode code=${error.errorCodeName} url=$targetForLog",
                httpCode = httpCode,
            )
        }
    }

    private fun tryAutoRefreshStream(
        postId: String,
        reason: String,
        preservePosition: Boolean,
        resumePositionMs: Long = 0L,
        fallbackVariantIfFailed: VideoQualityVariant? = null,
        fallbackErrorMessage: String = GENERIC_PLAYBACK_ERROR_MSG,
    ): Boolean {
        val refresher = videoRefresher ?: return false
        if (postId.isBlank()) return false
        if (postId in autoRefreshedPostIds || postId in refreshInFlightPostIds) return false

        autoRefreshedPostIds += postId
        refreshInFlightPostIds += postId
        OjoAppLogger.i(TAG, "触发视频流静默刷新 postId=$postId, reason=$reason")

        _state.value = _state.value.copy(
            isBuffering = true,
            isRefreshingStream = true,
            errorMessage = null,
        )

        activeRefreshJob?.cancel()
        val scope = refreshScope ?: CoroutineScope(SupervisorJob() + Dispatchers.IO)
        activeRefreshJob = scope.launch {
            val freshMedia = runCatching { refresher(postId) }.getOrNull()
            val freshVariants = freshMedia?.videoVariants
                ?.let(WeiboFeedParser::dedupeVideoVariants)
                .orEmpty()
                .filter { it.url.isNotBlank() }

            withContext(Dispatchers.Main) {
                refreshInFlightPostIds -= postId
                val current = _state.value
                if (current.activePostId != postId) return@withContext
                val player = exoPlayer ?: return@withContext

                if (freshMedia != null && freshVariants.isNotEmpty()) {
                    val nextPreferred = preferredVariantSelector?.invoke(freshVariants)
                        ?: freshVariants.firstOrNull { !it.isHls }
                        ?: freshVariants.first()
                    val pos = if (preservePosition) {
                        maxOf(resumePositionMs, player.currentPosition.coerceAtLeast(0L))
                    } else {
                        0L
                    }
                    failedUrls.clear()
                    _state.value = current.copy(
                        variants = freshVariants,
                        activeVariant = nextPreferred,
                        refreshedMedia = freshMedia.copy(videoVariants = freshVariants),
                        isBuffering = true,
                        isRefreshingStream = false,
                        errorMessage = null,
                        pendingSeekPositionMs = pos.takeIf { it > 0L },
                        videoWidth = if (freshMedia.width > 0) freshMedia.width else current.videoWidth,
                        videoHeight = if (freshMedia.height > 0) freshMedia.height else current.videoHeight,
                        durationMs = (freshMedia.videoDurationSeconds * 1000L).takeIf { it > 0L } ?: current.durationMs,
                    )
                    menuEnrichedPostIds += postId
                    startPlaybackAtPosition(
                        player = player,
                        url = nextPreferred.url,
                        startPositionMs = pos,
                        playWhenReady = true,
                    )
                    OjoAppLogger.i(TAG, "视频流刷新成功并重载 -> ${nextPreferred.label} @ ${pos}ms")
                } else if (fallbackVariantIfFailed != null && fallbackVariantIfFailed.url.isNotBlank() && fallbackVariantIfFailed.url !in failedUrls) {
                    // Refresh failed; still try the provided URL once as last resort
                    _state.value = current.copy(
                        isRefreshingStream = false,
                        isBuffering = true,
                        errorMessage = null,
                        pendingSeekPositionMs = null,
                    )
                    startPlaybackAtPosition(
                        player = player,
                        url = fallbackVariantIfFailed.url,
                        startPositionMs = 0L,
                        playWhenReady = true,
                    )
                } else {
                    _state.value = current.copy(
                        isPlaying = false,
                        isBuffering = false,
                        isRefreshingStream = false,
                        errorMessage = fallbackErrorMessage,
                        pendingSeekPositionMs = null,
                    )
                }
            }
        }
        return true
    }

    private val weiboVideoCacheKeyFactory = CacheKeyFactory { dataSpec ->
        normalizeVideoCacheKey(dataSpec.uri)
    }

    /**
     * Strips dynamic Weibo CDN signature query parameters (such as `Expires`, `ssig`, `KID`, `template`)
     * so refreshed signed URLs for the same video asset hit the exact same SimpleCache entry.
     */
    internal fun normalizeVideoCacheKey(uri: Uri): String {
        val host = uri.host?.trim()?.lowercase(Locale.ROOT).orEmpty()
        if (host.isEmpty()) return uri.toString()
        val path = uri.path?.trim().orEmpty().ifEmpty { "/" }.let { p ->
            if (p.length > 1) p.trimEnd('/') else p
        }
        return "$host$path"
    }

    /**
     * Update the SimpleCache LRU capacity limit from user preferences (500M / 1G / 2G).
     * Rebuilds the cache lazily on the next playback if it was already initialized with a different limit.
     */
    fun applyDiskCacheLimit(context: Context, diskLimit: MediaDiskCacheLimit) {
        synchronized(cacheLock) {
            val newBytes = diskLimit.bytes
            if (currentCacheLimitBytes == newBytes) return
            currentCacheLimitBytes = newBytes
            val existing = sharedCache
            if (existing != null) {
                runCatching { existing.release() }
                    .onFailure { err -> OjoAppLogger.w(TAG, "释放旧视频缓存以应用新上限失败: ${err.message}") }
                sharedCache = null
                sharedCacheDataSourceFactory = null
            }
            OjoAppLogger.i(TAG, "已更新视频磁盘缓存上限 -> ${diskLimit.label}")
        }
    }

    /**
     * Coroutine-safe cache limit update that releases any active ExoPlayer on Main before
     * rebuilding the shared SimpleCache on IO.
     */
    suspend fun applyDiskCacheLimitSuspend(context: Context, diskLimit: MediaDiskCacheLimit) {
        if (currentCacheLimitBytes == diskLimit.bytes) return
        withContext(Dispatchers.Main) {
            releaseForCacheClear()
        }
        withContext(Dispatchers.IO) {
            applyDiskCacheLimit(context, diskLimit)
        }
    }

    /**
     * Safely stop and release the active ExoPlayer on the Main thread before clearing video disk cache.
     */
    fun releaseForCacheClear() {
        release()
    }

    /**
     * Safely release the shared SimpleCache and wipe all cached video files on an IO thread.
     */
    fun releaseAndDeleteVideoCache(context: Context) {
        val appContext = context.applicationContext
        synchronized(cacheLock) {
            sharedCache?.let { cache ->
                runCatching { cache.release() }
                    .onFailure { err -> OjoAppLogger.w(TAG, "释放视频缓存失败: ${err.message}") }
            }
            sharedCache = null
            sharedCacheDataSourceFactory = null
            val videoDir = OjoCacheManager.videoCacheDir(appContext)
            videoDir.listFiles()?.forEach { child ->
                runCatching { child.deleteRecursively() }
            }
            OjoCacheManager.cleanupLegacyMediaCacheDir(appContext)
        }
    }

    fun getOrCreateCacheDataSourceFactory(context: Context): CacheDataSource.Factory {
        sharedCacheDataSourceFactory?.let { return it }
        synchronized(cacheLock) {
            sharedCacheDataSourceFactory?.let { return it }
            val appContext = context.applicationContext
            val upstreamFactory = DefaultHttpDataSource.Factory()
                .setUserAgent(WeiboHttpClient.MOBILE_USER_AGENT)
                .setDefaultRequestProperties(
                    mapOf("Referer" to WeiboHttpClient.DESKTOP_ORIGIN_REFERER),
                )
                .setAllowCrossProtocolRedirects(true)

            val cache = sharedCache ?: runCatching {
                OjoCacheManager.cleanupLegacyMediaCacheDir(appContext)
                val cacheDir = OjoCacheManager.videoCacheDir(appContext)
                val evictor = LeastRecentlyUsedCacheEvictor(currentCacheLimitBytes)
                val databaseProvider = StandaloneDatabaseProvider(appContext)
                SimpleCache(cacheDir, evictor, databaseProvider)
            }.onFailure { err ->
                OjoAppLogger.w(TAG, "初始化共享视频缓存失败: ${err.message}")
            }.getOrNull()?.also { sharedCache = it }

            return if (cache != null) {
                CacheDataSource.Factory()
                    .setCache(cache)
                    .setCacheKeyFactory(weiboVideoCacheKeyFactory)
                    .setUpstreamDataSourceFactory(upstreamFactory)
                    .setFlags(CacheDataSource.FLAG_IGNORE_CACHE_ON_ERROR)
            } else {
                CacheDataSource.Factory()
                    .setCacheKeyFactory(weiboVideoCacheKeyFactory)
                    .setUpstreamDataSourceFactory(upstreamFactory)
                    .setFlags(CacheDataSource.FLAG_IGNORE_CACHE_ON_ERROR)
            }.also { sharedCacheDataSourceFactory = it }
        }
    }

    /**
     * Build a muted secondary ExoPlayer for fullscreen scrubbing preview, sharing the exact
     * same [SimpleCache] and Weibo request headers as the main player for 0ms local cache hits.
     */
    fun createPreviewPlayer(context: Context): ExoPlayer {
        val appContext = context.applicationContext
        val cacheFactory = getOrCreateCacheDataSourceFactory(appContext)
        return ExoPlayer.Builder(appContext)
            .setMediaSourceFactory(DefaultMediaSourceFactory(cacheFactory))
            .build()
            .apply {
                setSeekParameters(SeekParameters.CLOSEST_SYNC)
                repeatMode = Player.REPEAT_MODE_OFF
                volume = 0f
                playWhenReady = false
            }
    }

    private fun ensurePlayer(context: Context): ExoPlayer {
        exoPlayer?.let { return it }
        val appContext = context.applicationContext
        val cacheFactory = getOrCreateCacheDataSourceFactory(appContext)

        return ExoPlayer.Builder(appContext)
            .setMediaSourceFactory(DefaultMediaSourceFactory(cacheFactory))
            .build()
            .apply {
                repeatMode = Player.REPEAT_MODE_OFF
                setPlaybackSpeed(defaultPlaybackSpeed)
                addListener(playerListener)
                exoPlayer = this
            }
    }

    /**
     * Trigger stream refresh for a post that has no cached video URLs yet (e.g. clicking a legacy
     * video card with empty `videoVariants`).
     */
    fun triggerRefreshForMissingStream(
        context: Context,
        postId: String,
        muted: Boolean,
        fallbackWidth: Int = 0,
        fallbackHeight: Int = 0,
    ): ExoPlayer {
        val player = ensurePlayer(context)
        val current = _state.value
        if (current.activePostId == postId && current.isRefreshingStream) {
            player.volume = if (muted) 0f else 1f
            _state.value = current.copy(isMuted = muted)
            return player
        }
        player.stop()
        player.clearMediaItems()
        player.volume = if (muted) 0f else 1f
        _state.value = OjoPlayerState(
            activePostId = postId,
            isMuted = muted,
            isBuffering = true,
            videoWidth = fallbackWidth,
            videoHeight = fallbackHeight,
        )
        val triggered = tryAutoRefreshStream(
            postId = postId,
            reason = "清晰度列表缺失",
            preservePosition = false,
        )
        if (!triggered) {
            _state.value = _state.value.copy(
                isBuffering = false,
                isRefreshingStream = false,
                errorMessage = "暂未获取到可用视频地址",
            )
        }
        return player
    }

    private fun startPlaybackAtPosition(
        player: ExoPlayer,
        url: String,
        startPositionMs: Long,
        playWhenReady: Boolean = true,
    ) {
        if (url.contains(HOST_LOCAL_LIMIT, ignoreCase = true)) {
            OjoAppLogger.i(
                TAG,
                "视频源命中仅大陆可播域名($HOST_LOCAL_LIMIT): ${sanitizeVideoUrlForLog(url)}",
            )
        }
        val safeStartMs = startPositionMs.coerceAtLeast(0L)
        val mediaItem = MediaItem.fromUri(url)
        if (safeStartMs > 0L) {
            player.setMediaItem(mediaItem, safeStartMs)
        } else {
            player.setMediaItem(mediaItem)
        }
        player.prepare()
        player.playWhenReady = playWhenReady
    }

    private fun mergeVariantsPreservingCurrent(
        fetchedVariants: List<VideoQualityVariant>,
        currentVariants: List<VideoQualityVariant>,
        activeVariant: VideoQualityVariant?,
    ): Pair<List<VideoQualityVariant>, VideoQualityVariant?> {
        val freshClean = WeiboFeedParser.dedupeVideoVariants(
            fetchedVariants.filter { it.url.isNotBlank() && !WeiboFeedParser.isVideoUrlExpired(it.url) },
        )
        if (freshClean.isNotEmpty()) {
            if (activeVariant == null) return freshClean to null
            val activeKey = WeiboFeedParser.normalizeVideoDedupeKey(activeVariant.url)
            val matchedFresh = freshClean.firstOrNull { it.url == activeVariant.url }
                ?: freshClean.firstOrNull {
                    activeKey.isNotBlank() && WeiboFeedParser.normalizeVideoDedupeKey(it.url) == activeKey
                }
                ?: freshClean.firstOrNull { it.label == activeVariant.label }
            if (matchedFresh != null) {
                return freshClean to matchedFresh
            }
            // Keep currently playing variant ONLY if non-expired, playable, and not a generic dirty duplicate
            val isGenericDirty = activeVariant.isHls ||
                activeVariant.label in setOf("标清", "高清", "流畅", "HLS")
            val activeHealthy = activeVariant.url.isNotBlank() &&
                !WeiboFeedParser.isVideoUrlExpired(activeVariant.url) &&
                WeiboFeedParser.isPlayableVideoStreamUrl(activeVariant.url) &&
                activeVariant.url !in failedUrls
            return if (activeHealthy && !isGenericDirty) {
                val merged = WeiboFeedParser.dedupeVideoVariants(freshClean + activeVariant)
                merged to (merged.firstOrNull { it.url == activeVariant.url } ?: activeVariant)
            } else {
                freshClean to activeVariant
            }
        }

        val healthyCurrent = WeiboFeedParser.dedupeVideoVariants(
            currentVariants.filter {
                it.url.isNotBlank() &&
                    !WeiboFeedParser.isVideoUrlExpired(it.url) &&
                    it.url !in failedUrls
            },
        )
        val fallbackList = healthyCurrent.ifEmpty { WeiboFeedParser.dedupeVideoVariants(currentVariants) }
        val matched = activeVariant?.let { active ->
            val activeKey = WeiboFeedParser.normalizeVideoDedupeKey(active.url)
            fallbackList.firstOrNull { it.url == active.url }
                ?: fallbackList.firstOrNull {
                    activeKey.isNotBlank() && WeiboFeedParser.normalizeVideoDedupeKey(it.url) == activeKey
                }
                ?: active
        }
        return fallbackList to matched
    }

    private fun applyBackgroundQualityMenuUpdate(
        postId: String,
        freshMedia: PostMediaItem?,
    ) {
        menuEnrichedPostIds += postId
        val freshVariants = freshMedia?.videoVariants
            ?.let(WeiboFeedParser::dedupeVideoVariants)
            .orEmpty()
            .filter { it.url.isNotBlank() }
        if (freshMedia == null || freshVariants.isEmpty()) return

        val current = _state.value
        if (current.activePostId != postId) return

        val (mergedVariants, matchedActive) = mergeVariantsPreservingCurrent(
            fetchedVariants = freshVariants,
            currentVariants = current.variants,
            activeVariant = current.activeVariant,
        )
        _state.value = current.copy(
            variants = mergedVariants,
            activeVariant = matchedActive ?: current.activeVariant,
            refreshedMedia = freshMedia.copy(videoVariants = mergedVariants),
            videoWidth = if (current.videoWidth > 0) current.videoWidth else freshMedia.width,
            videoHeight = if (current.videoHeight > 0) current.videoHeight else freshMedia.height,
            durationMs = if (current.durationMs > 0L) {
                current.durationMs
            } else {
                (freshMedia.videoDurationSeconds * 1000L).coerceAtLeast(0L)
            },
        )
        OjoAppLogger.i(
            TAG,
            "后台补全清晰度菜单完成(不中断当前播放) postId=$postId, variants=${mergedVariants.joinToString { it.label }}",
        )
    }

    private fun launchBackgroundMenuEnrichment(postId: String) {
        val refresher = videoRefresher ?: return
        if (postId.isBlank() || postId in menuEnrichedPostIds || postId in refreshInFlightPostIds) return
        menuEnrichedPostIds += postId
        menuEnrichJob?.cancel()
        val scope = refreshScope ?: CoroutineScope(SupervisorJob() + Dispatchers.IO)
        menuEnrichJob = scope.launch {
            val freshMedia = runCatching { refresher(postId) }.getOrNull()
            withContext(Dispatchers.Main) {
                applyBackgroundQualityMenuUpdate(postId, freshMedia)
            }
        }
    }

    /**
     * Prepare a video for playback, or seamlessly reuse the active ExoPlayer if the same
     * [postId] is already loaded (used for inline -> fullscreen -> inline handoff).
     *
     * Startup quality matching policy:
     * - Under [VideoQualityPolicy.AUTO] (or same-post handoff), immediately continues playing the
     *   current direct stream and only enriches the quality menu in the background (no mid-play URL swap).
     * - Under fixed quality policies ([VideoQualityPolicy.HIGHEST] / [VideoQualityPolicy.DATA_SAVER])
     *   with an incomplete single-variant list, performs a time-bounded pre-play match (900ms);
     *   on timeout, starts the direct stream immediately and merges the menu in the background.
     */
    fun prepareOrReuse(
        context: Context,
        postId: String,
        variants: List<VideoQualityVariant>,
        preferredVariant: VideoQualityVariant,
        muted: Boolean,
        fallbackWidth: Int = 0,
        fallbackHeight: Int = 0,
        restartIfEnded: Boolean = false,
        qualityPolicy: VideoQualityPolicy = VideoQualityPolicy.AUTO,
    ): ExoPlayer {
        val player = ensurePlayer(context)
        val current = _state.value
        val cleanVariants = WeiboFeedParser.dedupeVideoVariants(variants)
        val resolvedPreferred = cleanVariants.firstOrNull { it.label == preferredVariant.label }
            ?: cleanVariants.firstOrNull { it.url == preferredVariant.url }
            ?: preferredVariant

        if (current.activePostId == postId && (current.activeVariant != null || current.isRefreshingStream)) {
            player.volume = if (muted) 0f else 1f
            val mergedVariants = if (current.refreshedMedia != null && current.variants.isNotEmpty()) {
                current.variants
            } else if (cleanVariants.isNotEmpty()) {
                cleanVariants
            } else {
                current.variants
            }
            val dur = player.duration.takeIf { it > 0L } ?: current.durationMs
            val reachedEnd = player.playbackState == Player.STATE_ENDED ||
                current.isEnded ||
                (dur > 0L && player.currentPosition >= dur - 300L)
            val shouldRestartFromZero = restartIfEnded && reachedEnd

            _state.value = current.copy(
                isMuted = muted,
                isEnded = if (shouldRestartFromZero) false else current.isEnded,
                variants = mergedVariants,
                videoWidth = if (current.videoWidth > 0) current.videoWidth else fallbackWidth,
                videoHeight = if (current.videoHeight > 0) current.videoHeight else fallbackHeight,
            )

            // Check if incoming variants are fresh replacements while active one is expired
            val activeUrl = current.activeVariant?.url.orEmpty()
            val activeExpired = activeUrl.isBlank() || WeiboFeedParser.isVideoUrlExpired(activeUrl)
            if (activeExpired && !current.isRefreshingStream) {
                if (!WeiboFeedParser.isVideoUrlExpired(resolvedPreferred.url)) {
                    val resumePos = if (shouldRestartFromZero) 0L else player.currentPosition.coerceAtLeast(0L)
                    failedUrls.clear()
                    _state.value = _state.value.copy(
                        activeVariant = resolvedPreferred,
                        isBuffering = true,
                        isEnded = false,
                        errorMessage = null,
                        pendingSeekPositionMs = resumePos.takeIf { it > 0L },
                    )
                    startPlaybackAtPosition(
                        player = player,
                        url = resolvedPreferred.url,
                        startPositionMs = resumePos,
                        playWhenReady = true,
                    )
                    player.play()
                    return player
                } else if (tryAutoRefreshStream(postId, "复播时链接已过期", preservePosition = !shouldRestartFromZero)) {
                    return player
                }
            }

            if (current.errorMessage != null && !current.isRefreshingStream) {
                if (tryAutoRefreshStream(postId, "错误态自动刷新", preservePosition = !shouldRestartFromZero)) {
                    return player
                }
            }

            // Enrich single-variant quality menu in background without interrupting active playback
            if (!current.isRefreshingStream && mergedVariants.size < 2 && activeUrl.isNotBlank() && !activeExpired) {
                launchBackgroundMenuEnrichment(postId)
            }

            if (player.playbackState == Player.STATE_IDLE && !current.isRefreshingStream && activeUrl.isNotBlank()) {
                player.prepare()
            }
            if (shouldRestartFromZero && !current.isRefreshingStream) {
                _state.value = _state.value.copy(isEnded = false)
                player.seekTo(0L)
                player.playWhenReady = true
                player.play()
            } else if (!player.isPlaying && player.playbackState != Player.STATE_ENDED && !current.isRefreshingStream) {
                player.playWhenReady = true
                player.play()
            }
            return player
        }

        startupMatchJob?.cancel()
        menuEnrichJob?.cancel()
        activeRefreshJob?.cancel()
        failedUrls.clear()
        lastValidPositionMs = 0L
        player.stop()
        player.clearMediaItems()
        player.setPlaybackSpeed(defaultPlaybackSpeed)
        player.volume = if (muted) 0f else 1f
        player.repeatMode = Player.REPEAT_MODE_OFF

        _state.value = OjoPlayerState(
            activePostId = postId,
            variants = cleanVariants,
            activeVariant = resolvedPreferred,
            refreshedMedia = null,
            isMuted = muted,
            playbackSpeed = defaultPlaybackSpeed,
            isFirstFrameRendered = false,
            isPlaying = false,
            isEnded = false,
            isBuffering = true,
            isRefreshingStream = false,
            durationMs = 0L,
            videoWidth = fallbackWidth,
            videoHeight = fallbackHeight,
            errorMessage = null,
            pendingSeekPositionMs = null,
        )

        // If URL is expired or quality list missing, silently refresh before hitting dead CDN link
        val isExpiredOrMissing = WeiboFeedParser.isVideoUrlExpired(resolvedPreferred.url) ||
            WeiboFeedParser.isVideoQualitiesMissingOrExpired(cleanVariants)
        if (isExpiredOrMissing && tryAutoRefreshStream(
                postId = postId,
                reason = "URL已过期(Expires)或缺失",
                preservePosition = false,
                fallbackVariantIfFailed = resolvedPreferred,
            )
        ) {
            return player
        }

        // Fixed quality policy with incomplete single-variant list: time-bounded pre-play match (900ms)
        val refresher = videoRefresher
        val shouldPreMatchStartupQuality = qualityPolicy != VideoQualityPolicy.AUTO &&
            cleanVariants.size < 2 &&
            refresher != null &&
            postId !in menuEnrichedPostIds
        if (shouldPreMatchStartupQuality) {
            val scope = refreshScope ?: CoroutineScope(SupervisorJob() + Dispatchers.IO)
            startupMatchJob = scope.launch {
                val fetchDeferred = async { runCatching { refresher(postId) }.getOrNull() }
                var completedInTime = false
                val inTimeMedia = withTimeoutOrNull(STARTUP_QUALITY_MATCH_TIMEOUT_MS) {
                    val result = fetchDeferred.await()
                    completedInTime = true
                    result
                }

                if (completedInTime) {
                    withContext(Dispatchers.Main) {
                        val latest = _state.value
                        if (latest.activePostId != postId) return@withContext
                        val activeExo = exoPlayer ?: return@withContext
                        menuEnrichedPostIds += postId
                        val freshVariants = inTimeMedia?.videoVariants
                            ?.let(WeiboFeedParser::dedupeVideoVariants)
                            .orEmpty()
                            .filter { it.url.isNotBlank() }
                        val (mergedVariants, _) = mergeVariantsPreservingCurrent(
                            fetchedVariants = freshVariants,
                            currentVariants = cleanVariants,
                            activeVariant = resolvedPreferred,
                        )
                        val targetVariant = if (freshVariants.isNotEmpty()) {
                            preferredVariantSelector?.invoke(mergedVariants)
                                ?: mergedVariants.firstOrNull { !it.isHls }
                                ?: resolvedPreferred
                        } else {
                            resolvedPreferred
                        }
                        _state.value = latest.copy(
                            variants = mergedVariants,
                            activeVariant = targetVariant,
                            refreshedMedia = inTimeMedia?.copy(videoVariants = mergedVariants) ?: latest.refreshedMedia,
                            videoWidth = if (inTimeMedia != null && inTimeMedia.width > 0) inTimeMedia.width else latest.videoWidth,
                            videoHeight = if (inTimeMedia != null && inTimeMedia.height > 0) inTimeMedia.height else latest.videoHeight,
                            durationMs = (inTimeMedia?.videoDurationSeconds?.times(1000L))?.takeIf { it > 0L } ?: latest.durationMs,
                        )
                        OjoAppLogger.i(
                            TAG,
                            "起播前清晰度限时匹配完成 -> ${targetVariant.label} (postId=$postId, variants=${mergedVariants.size})",
                        )
                        startPlaybackAtPosition(
                            player = activeExo,
                            url = targetVariant.url,
                            startPositionMs = 0L,
                            playWhenReady = true,
                        )
                    }
                } else {
                    withContext(Dispatchers.Main) {
                        val latest = _state.value
                        if (latest.activePostId != postId) return@withContext
                        val activeExo = exoPlayer ?: return@withContext
                        OjoAppLogger.i(
                            TAG,
                            "起播前清晰度匹配超时(${STARTUP_QUALITY_MATCH_TIMEOUT_MS}ms)，立即续播直链并后台补全菜单 (postId=$postId)",
                        )
                        startPlaybackAtPosition(
                            player = activeExo,
                            url = resolvedPreferred.url,
                            startPositionMs = 0L,
                            playWhenReady = true,
                        )
                    }
                    // Continue waiting in background to populate quality menu ONLY (never hot-switch running stream)
                    val lateMedia = runCatching { fetchDeferred.await() }.getOrNull()
                    withContext(Dispatchers.Main) {
                        applyBackgroundQualityMenuUpdate(postId, lateMedia)
                    }
                }
            }
            return player
        }

        // AUTO policy (or already complete quality list): start direct stream immediately & enrich menu in background
        startPlaybackAtPosition(
            player = player,
            url = resolvedPreferred.url,
            startPositionMs = 0L,
            playWhenReady = true,
        )
        if (cleanVariants.size < 2) {
            launchBackgroundMenuEnrichment(postId)
        }
        return player
    }

    /**
     * Manually switch video quality variant and start directly at [targetPositionMs]
     * (via `setMediaItem(item, startPosMs)` before `prepare()`) to avoid 00:00 flashback.
     */
    fun switchVariant(
        variant: VideoQualityVariant,
        targetPositionMs: Long? = null,
    ) {
        val player = exoPlayer ?: return
        val current = _state.value
        if (current.activeVariant?.url == variant.url) return

        startupMatchJob?.cancel()
        val livePos = player.currentPosition.coerceAtLeast(0L)
        val liveDur = player.duration.takeIf { it > 0L } ?: 0L
        if (player.playbackState == Player.STATE_READY && liveDur > 1_000L && livePos > 500L) {
            lastValidPositionMs = livePos
        }
        val resumePos = when {
            targetPositionMs != null && targetPositionMs > 500L -> targetPositionMs
            player.playbackState == Player.STATE_READY && liveDur > 1_000L && livePos > 500L -> livePos
            else -> maxOf(targetPositionMs ?: 0L, current.pendingSeekPositionMs ?: 0L, lastValidPositionMs)
        }.coerceAtLeast(0L)
        if (resumePos > 500L) {
            lastValidPositionMs = resumePos
        }
        val wasPlaying = player.playWhenReady && !current.isEnded
        failedUrls.remove(variant.url)

        _state.value = current.copy(
            activeVariant = variant,
            isBuffering = true,
            isEnded = false,
            errorMessage = null,
            pendingSeekPositionMs = resumePos.takeIf { it > 0L },
        )

        startPlaybackAtPosition(
            player = player,
            url = variant.url,
            startPositionMs = resumePos,
            playWhenReady = wasPlaying || true,
        )
        OjoAppLogger.i(
            TAG,
            "手动切换清晰度直达目标进度 postId=${current.activePostId}, label=${variant.label}, " +
                "type=${if (variant.isHls) "hls" else "mp4"}, host=${sanitizeVideoHost(variant.url)}, targetPos=${resumePos}ms",
        )
    }

    fun setMuted(muted: Boolean) {
        val player = exoPlayer ?: return
        player.volume = if (muted) 0f else 1f
        _state.value = _state.value.copy(isMuted = muted)
    }

    fun toggleMute() {
        setMuted(!_state.value.isMuted)
    }

    fun setDefaultPlaybackSpeed(speed: Float, applyToActivePlayer: Boolean = true) {
        val normalized = MediaQualityManager.normalizePlaybackSpeed(speed)
        defaultPlaybackSpeed = normalized
        if (applyToActivePlayer) {
            val player = exoPlayer
            if (player != null) {
                player.setPlaybackSpeed(normalized)
            }
            _state.value = _state.value.copy(playbackSpeed = normalized)
        }
    }

    fun setPlaybackSpeed(speed: Float) {
        val clamped = speed.coerceIn(0.5f, 3.0f)
        val player = exoPlayer ?: return
        player.setPlaybackSpeed(clamped)
        _state.value = _state.value.copy(playbackSpeed = clamped)
    }

    fun togglePlayPause() {
        val player = exoPlayer ?: return
        if (player.playbackState == Player.STATE_ENDED) {
            replay()
        } else if (player.isPlaying) {
            player.pause()
        } else {
            player.play()
        }
    }

    fun markNotEnded() {
        if (_state.value.isEnded) {
            _state.value = _state.value.copy(isEnded = false)
        }
    }

    fun replay() {
        val player = exoPlayer ?: return
        lastValidPositionMs = 0L
        player.seekTo(0L)
        player.playWhenReady = true
        player.play()
        _state.value = _state.value.copy(isEnded = false, pendingSeekPositionMs = null)
    }

    fun pause() {
        exoPlayer?.pause()
    }

    fun resume() {
        val player = exoPlayer ?: return
        if (player.playbackState != Player.STATE_ENDED && _state.value.activePostId != null) {
            player.playWhenReady = true
            player.play()
        }
    }

    fun seekTo(positionMs: Long) {
        val player = exoPlayer ?: return
        val maxDur = player.duration.takeIf { it > 0L } ?: Long.MAX_VALUE
        val clamped = positionMs.coerceIn(0L, maxDur)
        lastValidPositionMs = clamped
        player.seekTo(clamped)
        if (player.playbackState == Player.STATE_ENDED && clamped < maxDur) {
            _state.value = _state.value.copy(isEnded = false)
        }
    }

    fun stopAndClear(onlyIfPostId: String? = null) {
        if (onlyIfPostId != null && _state.value.activePostId != onlyIfPostId) return
        startupMatchJob?.cancel()
        menuEnrichJob?.cancel()
        activeRefreshJob?.cancel()
        exoPlayer?.stop()
        exoPlayer?.clearMediaItems()
        failedUrls.clear()
        lastValidPositionMs = 0L
        _state.value = OjoPlayerState()
    }

    fun release() {
        startupMatchJob?.cancel()
        menuEnrichJob?.cancel()
        activeRefreshJob?.cancel()
        exoPlayer?.let { player ->
            runCatching {
                player.removeListener(playerListener)
                player.stop()
                player.release()
            }
        }
        exoPlayer = null
        failedUrls.clear()
        autoRefreshedPostIds.clear()
        refreshInFlightPostIds.clear()
        menuEnrichedPostIds.clear()
        lastValidPositionMs = 0L
        _state.value = OjoPlayerState()
    }
}
