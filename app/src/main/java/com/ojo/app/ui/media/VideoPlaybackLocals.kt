package com.ojo.app.ui.media

import androidx.compose.runtime.staticCompositionLocalOf
import com.ojo.app.data.db.model.PostMediaItem
import com.ojo.app.data.media.MediaQualityConfig
import com.ojo.app.data.media.OjoNetworkType

data class VideoPlayerRequest(
    val postId: String,
    val media: PostMediaItem,
)

val LocalMediaQualityConfig = staticCompositionLocalOf { MediaQualityConfig() }
val LocalDefaultPlaybackSpeed = staticCompositionLocalOf { 1.0f }
val LocalOjoNetworkType = staticCompositionLocalOf { OjoNetworkType.WIFI }
val LocalActiveInlineVideoPostId = staticCompositionLocalOf<String?> { null }
val LocalFullscreenVideoActive = staticCompositionLocalOf { false }
val LocalOnOpenFullscreenVideo = staticCompositionLocalOf<((VideoPlayerRequest) -> Unit)?> { null }
val LocalOnDownloadVideo = staticCompositionLocalOf<((postId: String, video: PostMediaItem) -> Unit)?> { null }
