package com.ojo.app.data.media

import android.content.Context
import androidx.annotation.OptIn
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.PlaybackParameters
import androidx.media3.common.Player
import androidx.media3.common.VideoSize
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DefaultHttpDataSource
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import com.ojo.app.data.db.model.VideoQualityVariant
import com.ojo.app.data.network.WeiboHttpClient
import com.ojo.app.diagnostics.OjoAppLogger
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

data class OjoPlayerState(
    val activePostId: String? = null,
    val variants: List<VideoQualityVariant> = emptyList(),
    val activeVariant: VideoQualityVariant? = null,
    val isMuted: Boolean = true,
    val playbackSpeed: Float = 1.0f,
    val isFirstFrameRendered: Boolean = false,
    val isPlaying: Boolean = false,
    val isEnded: Boolean = false,
    val isBuffering: Boolean = false,
    val durationMs: Long = 0L,
    val videoWidth: Int = 0,
    val videoHeight: Int = 0,
    val errorMessage: String? = null,
) {
    val isLandscapeVideo: Boolean
        get() = videoWidth > 0 && videoHeight > 0 && videoWidth > videoHeight
}

/**
 * Global single-instance ExoPlayer pool.
 * Guarantees at most 1 active ExoPlayer across the entire app, allowing zero-black-screen
 * Surface handoff between inline feed cards and the fullscreen player.
 */
@OptIn(UnstableApi::class)
object OjoPlayerPool {

    private const val TAG = "PlayerPool"

    private var exoPlayer: ExoPlayer? = null
    private val failedUrls = mutableSetOf<String>()

    private val _state = MutableStateFlow(OjoPlayerState())
    val state: StateFlow<OjoPlayerState> = _state.asStateFlow()

    val currentPlayer: ExoPlayer?
        get() = exoPlayer

    private val playerListener = object : Player.Listener {
        override fun onRenderedFirstFrame() {
            _state.value = _state.value.copy(
                isFirstFrameRendered = true,
                errorMessage = null,
            )
        }

        override fun onIsPlayingChanged(isPlaying: Boolean) {
            _state.value = _state.value.copy(isPlaying = isPlaying)
        }

        override fun onPlaybackStateChanged(playbackState: Int) {
            val player = exoPlayer
            val duration = player?.duration?.takeIf { it > 0L } ?: _state.value.durationMs
            _state.value = _state.value.copy(
                isBuffering = playbackState == Player.STATE_BUFFERING,
                isEnded = playbackState == Player.STATE_ENDED,
                durationMs = duration,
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
            OjoAppLogger.w(TAG, "播放失败(${current.activeVariant?.label}): ${error.message}")

            // Automatic fallback to next untried quality variant
            val fallback = current.variants.firstOrNull { it.url.isNotBlank() && it.url !in failedUrls }
            val player = exoPlayer
            if (fallback != null && player != null) {
                val resumePos = player.currentPosition.coerceAtLeast(0L)
                OjoAppLogger.i(TAG, "自动回退清晰度 -> ${fallback.label}")
                _state.value = current.copy(
                    activeVariant = fallback,
                    errorMessage = null,
                )
                player.setMediaItem(MediaItem.fromUri(fallback.url))
                player.prepare()
                if (resumePos > 0L) player.seekTo(resumePos)
                player.playWhenReady = true
            } else {
                _state.value = current.copy(
                    isPlaying = false,
                    isBuffering = false,
                    errorMessage = "视频播放失败，请稍后重试",
                )
            }
        }
    }

    private fun ensurePlayer(context: Context): ExoPlayer {
        exoPlayer?.let { return it }
        val appContext = context.applicationContext
        val httpFactory = DefaultHttpDataSource.Factory()
            .setUserAgent(WeiboHttpClient.MOBILE_USER_AGENT)
            .setDefaultRequestProperties(
                mapOf("Referer" to WeiboHttpClient.MOBILE_ORIGIN_REFERER),
            )
            .setAllowCrossProtocolRedirects(true)

        return ExoPlayer.Builder(appContext)
            .setMediaSourceFactory(DefaultMediaSourceFactory(httpFactory))
            .build()
            .apply {
                repeatMode = Player.REPEAT_MODE_OFF
                addListener(playerListener)
                exoPlayer = this
            }
    }

    /**
     * Prepare a video for playback, or seamlessly reuse the active ExoPlayer if the same
     * [postId] is already loaded (used for inline -> fullscreen -> inline handoff).
     */
    fun prepareOrReuse(
        context: Context,
        postId: String,
        variants: List<VideoQualityVariant>,
        preferredVariant: VideoQualityVariant,
        muted: Boolean,
        fallbackWidth: Int = 0,
        fallbackHeight: Int = 0,
    ): ExoPlayer {
        val player = ensurePlayer(context)
        val current = _state.value

        if (current.activePostId == postId && current.activeVariant != null) {
            player.volume = if (muted) 0f else 1f
            _state.value = current.copy(
                isMuted = muted,
                variants = if (variants.isNotEmpty()) variants else current.variants,
                videoWidth = if (current.videoWidth > 0) current.videoWidth else fallbackWidth,
                videoHeight = if (current.videoHeight > 0) current.videoHeight else fallbackHeight,
            )
            if (player.playbackState == Player.STATE_IDLE) {
                player.prepare()
            }
            if (!player.isPlaying && player.playbackState != Player.STATE_ENDED) {
                player.playWhenReady = true
            }
            return player
        }

        failedUrls.clear()
        player.stop()
        player.clearMediaItems()
        player.playbackParameters = PlaybackParameters(1.0f)
        player.volume = if (muted) 0f else 1f
        player.repeatMode = Player.REPEAT_MODE_OFF

        _state.value = OjoPlayerState(
            activePostId = postId,
            variants = variants,
            activeVariant = preferredVariant,
            isMuted = muted,
            playbackSpeed = 1.0f,
            isFirstFrameRendered = false,
            isPlaying = false,
            isEnded = false,
            isBuffering = true,
            durationMs = 0L,
            videoWidth = fallbackWidth,
            videoHeight = fallbackHeight,
            errorMessage = null,
        )

        player.setMediaItem(MediaItem.fromUri(preferredVariant.url))
        player.prepare()
        player.playWhenReady = true
        return player
    }

    /**
     * Switch video quality variant seamlessly while preserving current playback position.
     */
    fun switchVariant(variant: VideoQualityVariant) {
        val player = exoPlayer ?: return
        val current = _state.value
        if (current.activeVariant?.url == variant.url) return

        val resumePos = player.currentPosition.coerceAtLeast(0L)
        val wasPlaying = player.playWhenReady && !current.isEnded
        failedUrls.remove(variant.url)

        _state.value = current.copy(
            activeVariant = variant,
            isBuffering = true,
            errorMessage = null,
        )

        player.setMediaItem(MediaItem.fromUri(variant.url))
        player.prepare()
        if (resumePos > 0L) player.seekTo(resumePos)
        player.playWhenReady = wasPlaying || true
        OjoAppLogger.i(TAG, "无缝切换清晰度 -> ${variant.label} @ ${resumePos}ms")
    }

    fun setMuted(muted: Boolean) {
        val player = exoPlayer ?: return
        player.volume = if (muted) 0f else 1f
        _state.value = _state.value.copy(isMuted = muted)
    }

    fun toggleMute() {
        setMuted(!_state.value.isMuted)
    }

    fun setPlaybackSpeed(speed: Float) {
        val clamped = speed.coerceIn(0.5f, 3.0f)
        val player = exoPlayer ?: return
        player.playbackParameters = PlaybackParameters(clamped)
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

    fun replay() {
        val player = exoPlayer ?: return
        player.seekTo(0L)
        player.playWhenReady = true
        player.play()
        _state.value = _state.value.copy(isEnded = false)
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
        player.seekTo(positionMs.coerceIn(0L, maxDur))
        if (player.playbackState == Player.STATE_ENDED && positionMs < maxDur) {
            _state.value = _state.value.copy(isEnded = false)
        }
    }

    fun stopAndClear(onlyIfPostId: String? = null) {
        if (onlyIfPostId != null && _state.value.activePostId != onlyIfPostId) return
        exoPlayer?.stop()
        exoPlayer?.clearMediaItems()
        failedUrls.clear()
        _state.value = OjoPlayerState()
    }

    fun release() {
        exoPlayer?.let { player ->
            runCatching {
                player.removeListener(playerListener)
                player.stop()
                player.release()
            }
        }
        exoPlayer = null
        failedUrls.clear()
        _state.value = OjoPlayerState()
    }
}
