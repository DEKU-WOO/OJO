package com.ojo.app.data.media

import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.floatPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import com.ojo.app.data.db.model.VideoQualityVariant
import com.ojo.app.data.preferences.ojoDataStore
import com.ojo.app.diagnostics.OjoAppLogger
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.map
import java.util.Locale
import kotlin.math.abs

enum class OjoNetworkType(val label: String) {
    WIFI("WiFi"),
    CELLULAR("移动网络"),
    OFFLINE("离线"),
}

enum class FeedImageQualityPolicy(val label: String, val subtitle: String) {
    AUTO("自动", "WiFi 加载 mw1024 / 流量加载 bmiddle"),
    HIGH("始终高清", "始终加载 mw1024 高清大图"),
    DATA_SAVER("省流", "始终加载 bmiddle 省流图"),
    ;

    companion object {
        fun fromName(name: String?): FeedImageQualityPolicy =
            entries.firstOrNull { it.name == name } ?: AUTO
    }
}

enum class VideoQualityPolicy(val label: String, val subtitle: String) {
    AUTO("自动", "WiFi 优先 1080P/720P，流量优先 720P/480P"),
    HIGHEST("始终最高清", "始终优先选择最高清可用档位"),
    DATA_SAVER("省流标清", "始终优先选择 480P / 标清档位"),
    ;

    companion object {
        fun fromName(name: String?): VideoQualityPolicy =
            entries.firstOrNull { it.name == name } ?: AUTO
    }
}

enum class VideoAutoPlayPolicy(val label: String, val subtitle: String) {
    WIFI_ONLY("仅 WiFi", "WiFi 下信息流居中视频自动静音起播"),
    ALWAYS("始终自动", "WiFi 与流量下均自动静音起播"),
    NEVER("关闭", "信息流仅展示封面，点击播放"),
    ;

    companion object {
        fun fromName(name: String?): VideoAutoPlayPolicy =
            entries.firstOrNull { it.name == name } ?: WIFI_ONLY
    }
}

data class MediaQualityConfig(
    val feedImageQuality: FeedImageQualityPolicy = FeedImageQualityPolicy.AUTO,
    val videoQuality: VideoQualityPolicy = VideoQualityPolicy.AUTO,
    val videoAutoPlay: VideoAutoPlayPolicy = VideoAutoPlayPolicy.WIFI_ONLY,
    val defaultPlaybackSpeed: Float = 1.0f,
)

/**
 * Provides the resolved feed image mode to composables without threading parameters everywhere.
 * When true, feed thumbnails prefer `bmiddle` over `mw1024`. Fullscreen viewing & downloads
 * are never affected and always prefer `large`.
 */
val LocalPreferBmiddleFeedImages = staticCompositionLocalOf { false }

/**
 * Tracks real-time network type (WiFi / Cellular / Offline) via ConnectivityManager + NetworkCallback,
 * persists user media quality policies in DataStore, and resolves image/video quality decisions.
 */
class MediaQualityManager(private val context: Context) {

    private object Keys {
        val FEED_IMAGE_QUALITY = stringPreferencesKey("media_feed_image_quality")
        val VIDEO_QUALITY = stringPreferencesKey("media_video_quality")
        val VIDEO_AUTO_PLAY = stringPreferencesKey("media_video_auto_play")
        val DEFAULT_PLAYBACK_SPEED = floatPreferencesKey("media_default_playback_speed")
    }

    private val connectivityManager =
        context.applicationContext.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager

    private val _networkType = MutableStateFlow(queryCurrentNetworkType())
    val networkType: StateFlow<OjoNetworkType> = _networkType.asStateFlow()

    private val _defaultPlaybackSpeed = MutableStateFlow(1.0f)
    val defaultPlaybackSpeed: StateFlow<Float> = _defaultPlaybackSpeed.asStateFlow()

    val config: Flow<MediaQualityConfig> = context.ojoDataStore.data.map { prefs ->
        val resolvedSpeed = normalizePlaybackSpeed(prefs[Keys.DEFAULT_PLAYBACK_SPEED])
        _defaultPlaybackSpeed.value = resolvedSpeed
        MediaQualityConfig(
            feedImageQuality = FeedImageQualityPolicy.fromName(prefs[Keys.FEED_IMAGE_QUALITY]),
            videoQuality = VideoQualityPolicy.fromName(prefs[Keys.VIDEO_QUALITY]),
            videoAutoPlay = VideoAutoPlayPolicy.fromName(prefs[Keys.VIDEO_AUTO_PLAY]),
            defaultPlaybackSpeed = resolvedSpeed,
        )
    }

    private val networkCallback = object : ConnectivityManager.NetworkCallback() {
        override fun onAvailable(network: Network) {
            updateNetworkType()
        }

        override fun onLost(network: Network) {
            updateNetworkType()
        }

        override fun onCapabilitiesChanged(network: Network, networkCapabilities: NetworkCapabilities) {
            updateNetworkType()
        }
    }

    init {
        runCatching {
            connectivityManager?.registerDefaultNetworkCallback(networkCallback)
        }.onFailure { err ->
            OjoAppLogger.w("MediaQuality", "注册网络监听失败: ${err.message}")
        }
    }

    fun release() {
        runCatching {
            connectivityManager?.unregisterNetworkCallback(networkCallback)
        }.onFailure { err ->
            if (err !is IllegalArgumentException) {
                OjoAppLogger.w("MediaQuality", "注销网络监听失败: ${err.message}")
            }
        }
    }

    private fun updateNetworkType() {
        val next = queryCurrentNetworkType()
        if (_networkType.value != next) {
            _networkType.value = next
            OjoAppLogger.d("MediaQuality", "网络状态切换 -> ${next.label}")
        }
    }

    private fun queryCurrentNetworkType(): OjoNetworkType {
        val cm = connectivityManager ?: return OjoNetworkType.WIFI
        val active = cm.activeNetwork ?: return OjoNetworkType.OFFLINE
        val caps = cm.getNetworkCapabilities(active) ?: return OjoNetworkType.OFFLINE
        return when {
            caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) ||
                caps.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET) -> OjoNetworkType.WIFI
            caps.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR) -> OjoNetworkType.CELLULAR
            else -> OjoNetworkType.WIFI
        }
    }

    suspend fun setFeedImageQuality(policy: FeedImageQualityPolicy) {
        context.ojoDataStore.edit { prefs ->
            prefs[Keys.FEED_IMAGE_QUALITY] = policy.name
        }
        OjoAppLogger.i("MediaQuality", "信息流图片策略 -> ${policy.label}")
    }

    suspend fun setVideoQuality(policy: VideoQualityPolicy) {
        context.ojoDataStore.edit { prefs ->
            prefs[Keys.VIDEO_QUALITY] = policy.name
        }
        OjoAppLogger.i("MediaQuality", "视频清晰度策略 -> ${policy.label}")
    }

    suspend fun setVideoAutoPlay(policy: VideoAutoPlayPolicy) {
        context.ojoDataStore.edit { prefs ->
            prefs[Keys.VIDEO_AUTO_PLAY] = policy.name
        }
        OjoAppLogger.i("MediaQuality", "信息流视频自动播放 -> ${policy.label}")
    }

    suspend fun setDefaultPlaybackSpeed(speed: Float) {
        val normalized = normalizePlaybackSpeed(speed)
        _defaultPlaybackSpeed.value = normalized
        context.ojoDataStore.edit { prefs ->
            prefs[Keys.DEFAULT_PLAYBACK_SPEED] = normalized
        }
        OjoAppLogger.i("MediaQuality", "默认播放速度 -> ${formatPlaybackSpeed(normalized)}")
    }

    companion object {
        val PLAYBACK_SPEED_OPTIONS = listOf(0.75f, 1.0f, 1.25f, 1.5f, 2.0f, 3.0f)

        fun normalizePlaybackSpeed(speed: Float?): Float {
            if (speed == null) return 1.0f
            return PLAYBACK_SPEED_OPTIONS.firstOrNull { abs(it - speed) < 0.01f } ?: 1.0f
        }

        fun formatPlaybackSpeed(speed: Float): String =
            if (speed == speed.toInt().toFloat()) {
                "${speed.toInt()}.0x"
            } else {
                val text = String.format(Locale.US, "%.2f", speed).trimEnd('0').trimEnd('.')
                "${text}x"
            }
        fun preferBmiddleForFeed(
            config: MediaQualityConfig,
            networkType: OjoNetworkType,
        ): Boolean = when (config.feedImageQuality) {
            FeedImageQualityPolicy.HIGH -> false
            FeedImageQualityPolicy.DATA_SAVER -> true
            FeedImageQualityPolicy.AUTO -> networkType == OjoNetworkType.CELLULAR
        }

        fun shouldAutoPlayInlineVideo(
            config: MediaQualityConfig,
            networkType: OjoNetworkType,
        ): Boolean = when (config.videoAutoPlay) {
            VideoAutoPlayPolicy.NEVER -> false
            VideoAutoPlayPolicy.ALWAYS -> networkType != OjoNetworkType.OFFLINE
            VideoAutoPlayPolicy.WIFI_ONLY -> networkType == OjoNetworkType.WIFI
        }

        /**
         * Select preferred video variant based on user policy & network type.
         * Prefers progressive MP4 over HLS where equivalent height exists.
         */
        fun selectPreferredVideoVariant(
            variants: List<VideoQualityVariant>,
            config: MediaQualityConfig,
            networkType: OjoNetworkType,
        ): VideoQualityVariant? {
            if (variants.isEmpty()) return null
            val sortedDesc = variants.sortedWith(
                compareByDescending<VideoQualityVariant> { it.height }
                    .thenBy { if (it.isHls) 1 else 0 },
            )
            return when (config.videoQuality) {
                VideoQualityPolicy.HIGHEST -> sortedDesc.firstOrNull()
                VideoQualityPolicy.DATA_SAVER -> {
                    sortedDesc.firstOrNull { it.height in 1..480 && !it.isHls }
                        ?: sortedDesc.lastOrNull { !it.isHls }
                        ?: sortedDesc.lastOrNull()
                }
                VideoQualityPolicy.AUTO -> {
                    if (networkType == OjoNetworkType.CELLULAR) {
                        // Prefer 720P, then 540P/480P, else lowest available
                        sortedDesc.firstOrNull { it.height == 720 && !it.isHls }
                            ?: sortedDesc.firstOrNull { it.height in 1..720 && !it.isHls }
                            ?: sortedDesc.firstOrNull { it.height in 1..720 }
                            ?: sortedDesc.lastOrNull()
                    } else {
                        // WiFi: highest 1080P / 720P progressive MP4 first
                        sortedDesc.firstOrNull { !it.isHls } ?: sortedDesc.firstOrNull()
                    }
                }
            }
        }

        /**
         * Select the highest-resolution downloadable progressive MP4 variant (excludes HLS .m3u8).
         */
        fun selectHighestDownloadableMp4(variants: List<VideoQualityVariant>): VideoQualityVariant? =
            variants
                .filter { !it.isHls && !it.url.contains(".m3u8", ignoreCase = true) && it.url.isNotBlank() }
                .maxByOrNull { it.height }
    }
}
