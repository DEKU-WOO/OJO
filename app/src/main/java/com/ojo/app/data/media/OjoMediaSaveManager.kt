package com.ojo.app.data.media

import android.content.ContentValues
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.media.AudioFormat
import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaExtractor
import android.media.MediaFormat
import android.media.MediaMetadataRetriever
import android.media.MediaMuxer
import android.media.MediaScannerConnection
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import com.ojo.app.data.db.model.MediaType
import com.ojo.app.data.db.model.PostMediaItem
import com.ojo.app.data.db.model.VideoQualityVariant
import com.ojo.app.data.db.model.nonVideoImageUrl
import com.ojo.app.data.db.model.upgradeSinaImageToLarge
import com.ojo.app.data.db.model.upgradeSinaImageToMw1024
import com.ojo.app.data.feed.WeiboFeedParser
import com.ojo.app.data.network.WeiboHttpClient
import com.ojo.app.diagnostics.OjoAppLogger
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.net.URLDecoder
import java.net.URLEncoder
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.charset.StandardCharsets
import java.security.MessageDigest
import java.util.Locale

sealed interface MediaSaveResult {
    data class Success(
        val fileName: String,
        val uri: Uri?,
        val savedAsMotionPhoto: Boolean = false,
        val notice: String? = null,
    ) : MediaSaveResult

    data class Failure(
        val reason: String,
    ) : MediaSaveResult
}

data class BatchMediaSaveResult(
    val totalCount: Int,
    val successCount: Int,
    val motionPhotoCount: Int,
    val failureCount: Int,
    val fallbackStaticCount: Int,
) {
    fun toSummaryMessage(): String = when {
        totalCount == 0 -> "没有可保存的图片"
        failureCount == 0 && fallbackStaticCount > 0 ->
            "已保存 $successCount/$totalCount 张（$fallbackStaticCount 张实况降级为静态原图）"
        failureCount == 0 && motionPhotoCount > 0 ->
            "已保存 $successCount/$totalCount 张（含 $motionPhotoCount 张实况动态照片）"
        failureCount == 0 -> "已全部保存（$successCount 张）至 Download/OJO/Images"
        successCount == 0 -> "保存失败，请检查网络或稍后重试"
        else -> "已保存 $successCount/$totalCount 张，失败 $failureCount 张"
    }
}

/**
 * Unified image / GIF / Live Photo (MotionPhoto) exporter writing to Download/OJO/Images
 * via MediaStore.Downloads (Android 10+) with IS_PENDING atomic commit and MediaScanner refresh.
 */
object OjoMediaSaveManager {

    private const val TAG = "MediaSave"
    private const val RELATIVE_IMAGES_DIR = "OJO/Images"
    private const val RELATIVE_VIDEOS_DIR = "OJO/Videos"
    private const val TEMP_DIR_NAME = "ojo_temp_media"
    private const val LIVE_CACHE_SUBDIR = "live_preview"
    private const val DEFAULT_SAMPLE_BUFFER_BYTES = 2 * 1024 * 1024
    private const val MAX_SAMPLE_BUFFER_BYTES = 16 * 1024 * 1024
    private const val AAC_MIME = MediaFormat.MIMETYPE_AUDIO_AAC
    private const val AAC_BITRATE = 128_000
    private const val CODEC_TIMEOUT_US = 10_000L

    private val XMP_HEADER = "http://ns.adobe.com/xap/1.0/\u0000".toByteArray(StandardCharsets.US_ASCII)
    private val MPF_PREFIX = "MPF\u0000".toByteArray(StandardCharsets.US_ASCII)
    private val FTYP_BYTES = "ftyp".toByteArray(StandardCharsets.US_ASCII)

    private val cleanMp4Brands = setOf("isom", "iso2", "mp41", "mp42", "avc1", "mp4v", "M4V ")
    private val mp4VideoMimes = setOf(
        MediaFormat.MIMETYPE_VIDEO_AVC,
        MediaFormat.MIMETYPE_VIDEO_HEVC,
        MediaFormat.MIMETYPE_VIDEO_MPEG4,
        "video/dolby-vision",
        "video/av01",
        MediaFormat.MIMETYPE_VIDEO_VP9,
    )
    private val mp4PassthroughAudioMimes = setOf(
        MediaFormat.MIMETYPE_AUDIO_AAC,
        MediaFormat.MIMETYPE_AUDIO_AMR_NB,
        MediaFormat.MIMETYPE_AUDIO_AMR_WB,
        MediaFormat.MIMETYPE_AUDIO_MPEG,
    )

    @Volatile
    private var livePhotoUrlRefresher: (suspend (item: PostMediaItem, fallbackPostId: String?) -> String?)? = null

    fun configureLivePhotoRefresher(
        refresher: suspend (item: PostMediaItem, fallbackPostId: String?) -> String?,
    ) {
        livePhotoUrlRefresher = refresher
    }

    /**
     * Picks the appropriate Weibo Referer header for media CDN hosts:
     * `weibocdn.com` / `video.weibo.com` / `weibo.com` require `https://weibo.com/`,
     * while mobile image/livephoto hosts accept `https://m.weibo.cn/`.
     */
    fun resolveWeiboMediaReferer(url: String): String {
        val host = url.trim()
            .substringAfter("://", missingDelimiterValue = url.trim())
            .substringBefore('/')
            .substringBefore(':')
            .lowercase(Locale.ROOT)
        return if (host.contains("weibocdn.com") || host.contains("video.weibo.com") || host.contains("weibo.com")) {
            WeiboHttpClient.DESKTOP_ORIGIN_REFERER
        } else {
            WeiboHttpClient.MOBILE_ORIGIN_REFERER
        }
    }

    /**
     * Build ordered high-res candidate list prioritizing large original quality,
     * falling back to mw1024 / bmiddle / thumbnail.
     */
    fun buildDownloadCandidates(item: PostMediaItem): List<String> = buildList {
        fun addUnique(url: String) {
            val safe = nonVideoImageUrl(url)
            if (safe.isNotBlank() && safe !in this) add(safe)
        }
        val base = nonVideoImageUrl(item.largeUrl)
            .ifBlank { nonVideoImageUrl(item.bmiddleUrl) }
            .ifBlank { nonVideoImageUrl(item.fallbackBmiddleUrl) }
            .ifBlank { nonVideoImageUrl(item.thumbnailUrl) }
        addUnique(item.largeUrl)
        addUnique(upgradeSinaImageToLarge(base))
        addUnique(upgradeSinaImageToMw1024(base))
        addUnique(item.bmiddleUrl)
        addUnique(item.fallbackBmiddleUrl)
        addUnique(item.thumbnailUrl)
    }

    /**
     * Save a single image, GIF, or Live Photo (MotionPhoto).
     */
    suspend fun saveMedia(
        context: Context,
        item: PostMediaItem,
        okHttpClient: OkHttpClient,
        fileNameSuffix: String = "",
        cachedLiveVideoFile: File? = null,
        fallbackPostId: String? = null,
    ): MediaSaveResult = withContext(Dispatchers.IO) {
        val appContext = context.applicationContext
        val tempDir = File(appContext.cacheDir, TEMP_DIR_NAME).apply { mkdirs() }
        val token = "${System.currentTimeMillis()}_${System.nanoTime() and 0xFFFF}"
        val tempFiles = mutableListOf<File>()

        try {
            val candidates = buildDownloadCandidates(item)
            if (candidates.isEmpty()) {
                return@withContext MediaSaveResult.Failure("图片地址无效")
            }

            val rawImageFile = File(tempDir, "ojo_temp_img_$token.bin").also { tempFiles += it }
            val imageDownloaded = downloadFirstAvailable(okHttpClient, candidates, rawImageFile)
            if (!imageDownloaded) {
                return@withContext MediaSaveResult.Failure("原图下载失败，请稍后重试")
            }

            val liveVideoUrl = item.livePhotoVideoUrl.trim()
            val isLivePhoto = item.type == MediaType.LIVE_PHOTO && liveVideoUrl.isNotBlank()

            if (isLivePhoto) {
                val motionResult = tryBuildAndSaveMotionPhoto(
                    context = appContext,
                    tempDir = tempDir,
                    token = token,
                    rawImageFile = rawImageFile,
                    item = item,
                    liveVideoUrl = liveVideoUrl,
                    okHttpClient = okHttpClient,
                    tempFiles = tempFiles,
                    cachedLiveVideoFile = cachedLiveVideoFile,
                    fallbackPostId = fallbackPostId,
                )
                if (motionResult != null) {
                    return@withContext motionResult
                }
                // Graceful fallback: save high-res static original image
                OjoAppLogger.w(TAG, "实况视频封装失败，自动降级保存静态原图")
                val fallback = saveStaticFileToMediaStore(
                    context = appContext,
                    sourceFile = rawImageFile,
                    timestampMs = System.currentTimeMillis(),
                    suffix = fileNameSuffix,
                )
                return@withContext when (fallback) {
                    is MediaSaveResult.Success -> fallback.copy(
                        savedAsMotionPhoto = false,
                        notice = "实况视频获取失败，已保存静态原图",
                    )
                    is MediaSaveResult.Failure -> fallback
                }
            }

            saveStaticFileToMediaStore(
                context = appContext,
                sourceFile = rawImageFile,
                timestampMs = System.currentTimeMillis(),
                suffix = fileNameSuffix,
            )
        } catch (t: Throwable) {
            OjoAppLogger.e(TAG, "保存媒体异常: ${t.message}", t)
            MediaSaveResult.Failure(t.message ?: "保存失败")
        } finally {
            tempFiles.forEach { file ->
                runCatching { if (file.exists()) file.delete() }
            }
        }
    }

    /**
     * Normalize a Weibo Live Photo video URL: upgrades HTTP to HTTPS on Sina/Weibo domains and
     * wraps unsigned `.mov` URLs through `video.weibo.com/media/play?livephoto=...`.
     */
    fun normalizeLivePlayUrl(rawUrl: String): String {
        val trimmed = rawUrl.trim()
        if (trimmed.isBlank()) return ""
        val normalized = upgradeWeiboMediaScheme(trimmed)
        if (normalized.contains("livephoto=", ignoreCase = true)) {
            val rawParam = normalized.substringAfter("livephoto=").substringBefore('&')
            val decoded = runCatching { URLDecoder.decode(rawParam, "UTF-8") }.getOrDefault(rawParam)
            val upgradedInner = upgradeWeiboMediaScheme(decoded)
            if (upgradedInner.isNotBlank() && upgradedInner != decoded) {
                return "https://video.weibo.com/media/play?livephoto=" +
                    URLEncoder.encode(upgradedInner, "UTF-8")
            }
            return normalized
        }
        if (normalized.contains("Expires=", ignoreCase = true) ||
            normalized.contains("ssig=", ignoreCase = true)
        ) {
            return normalized
        }
        val path = normalized.substringBefore('?').substringBefore('#').lowercase(Locale.ROOT)
        if (!normalized.contains("sinaimg.cn", ignoreCase = true) || !path.endsWith(".mov")) {
            return normalized
        }
        return "https://video.weibo.com/media/play?livephoto=" +
            URLEncoder.encode(normalized, "UTF-8")
    }

    /**
     * Build ordered Live Photo video candidates: primary normalized URL first, then re-signable
     * `video.weibo.com/media/play?livephoto=...` fallbacks (with `livephoto.us.sinaimg.cn` <->
     * `us.sinaimg.cn` host swap) for recovering from expired 403 signatures.
     */
    fun buildRefreshableLiveVideoUrls(rawUrl: String): List<String> {
        val trimmed = rawUrl.trim()
        if (trimmed.isBlank()) return emptyList()
        val out = LinkedHashSet<String>()
        val primary = normalizeLivePlayUrl(trimmed)
        if (primary.isNotBlank()) out.add(primary)

        val innerRaw = if (primary.contains("livephoto=", ignoreCase = true)) {
            val param = primary.substringAfter("livephoto=").substringBefore('&')
            runCatching { URLDecoder.decode(param, "UTF-8") }.getOrDefault(param)
        } else {
            primary
        }
        val cleanInner = upgradeWeiboMediaScheme(innerRaw).substringBefore('?').substringBefore('#')
        if (cleanInner.contains("sinaimg.cn", ignoreCase = true) &&
            cleanInner.endsWith(".mov", ignoreCase = true)
        ) {
            out.add(
                "https://video.weibo.com/media/play?livephoto=" +
                    URLEncoder.encode(cleanInner, "UTF-8"),
            )
            val altHost = when {
                cleanInner.contains("://livephoto.us.sinaimg.cn/", ignoreCase = true) ->
                    cleanInner.replace("://livephoto.us.sinaimg.cn/", "://us.sinaimg.cn/", ignoreCase = true)
                cleanInner.contains("://us.sinaimg.cn/", ignoreCase = true) ->
                    cleanInner.replace("://us.sinaimg.cn/", "://livephoto.us.sinaimg.cn/", ignoreCase = true)
                else -> ""
            }
            if (altHost.isNotBlank()) {
                out.add(
                    "https://video.weibo.com/media/play?livephoto=" +
                        URLEncoder.encode(altHost, "UTF-8"),
                )
            }
        }
        return out.toList()
    }

    /**
     * Reuse a validated (`ftyp` ISO-BMFF) locally cached Live Photo video if available; otherwise
     * download via [buildRefreshableLiveVideoUrls] with pre-write ISO-BMFF header validation,
     * `video.weibo.com/media/play` re-signing for `.mov`, and `statuses/show` refresh fallback
     * for expired/403 `f.video.weibocdn.com` companion videos.
     */
    suspend fun resolveOrDownloadLiveVideo(
        context: Context,
        liveVideoUrl: String,
        okHttpClient: OkHttpClient,
        cachedVideoFile: File? = null,
        item: PostMediaItem? = null,
        fallbackPostId: String? = null,
    ): File? = withContext(Dispatchers.IO) {
        resolveOrDownloadLiveVideoInternal(
            context = context.applicationContext,
            liveVideoUrl = liveVideoUrl,
            okHttpClient = okHttpClient,
            cachedVideoFile = cachedVideoFile,
            item = item,
            fallbackPostId = fallbackPostId,
        )
    }

    /**
     * Sequentially save multiple images with progress callback to avoid OOM or CDN throttling.
     */
    suspend fun saveAllMediaSequentially(
        context: Context,
        items: List<PostMediaItem>,
        okHttpClient: OkHttpClient,
        onProgress: (current: Int, total: Int) -> Unit,
        cachedLiveVideoFiles: Map<String, File> = emptyMap(),
        fallbackPostId: String? = null,
    ): BatchMediaSaveResult = withContext(Dispatchers.IO) {
        val validItems = items.filter { it.type != MediaType.VIDEO }
        if (validItems.isEmpty()) {
            return@withContext BatchMediaSaveResult(
                totalCount = 0,
                successCount = 0,
                motionPhotoCount = 0,
                failureCount = 0,
                fallbackStaticCount = 0,
            )
        }

        var successCount = 0
        var motionPhotoCount = 0
        var failureCount = 0
        var fallbackStaticCount = 0

        validItems.forEachIndexed { index, item ->
            withContext(Dispatchers.Main) {
                onProgress(index + 1, validItems.size)
            }
            val result = saveMedia(
                context = context,
                item = item,
                okHttpClient = okHttpClient,
                fileNameSuffix = "_${index + 1}",
                cachedLiveVideoFile = cachedLiveVideoFiles[item.livePhotoVideoUrl.trim()],
                fallbackPostId = fallbackPostId,
            )
            when (result) {
                is MediaSaveResult.Success -> {
                    successCount++
                    if (result.savedAsMotionPhoto) {
                        motionPhotoCount++
                    } else if (result.notice != null) {
                        fallbackStaticCount++
                    }
                }
                is MediaSaveResult.Failure -> {
                    failureCount++
                }
            }
        }

        BatchMediaSaveResult(
            totalCount = validItems.size,
            successCount = successCount,
            motionPhotoCount = motionPhotoCount,
            failureCount = failureCount,
            fallbackStaticCount = fallbackStaticCount,
        )
    }

    /**
     * Download the highest-resolution progressive MP4 variant and export it atomically
     * to Download/OJO/Videos/OJO_${postId}_${timestamp}.mp4 via MediaStore.Downloads.
     */
    suspend fun saveVideoToDownloads(
        context: Context,
        videoQualities: List<VideoQualityVariant>,
        postId: String,
        okHttpClient: OkHttpClient,
        onProgress: ((percent: Int) -> Unit)? = null,
    ): MediaSaveResult = withContext(Dispatchers.IO) {
        val candidates = videoQualities
            .filter { !it.isHls && !it.url.contains(".m3u8", ignoreCase = true) && it.url.isNotBlank() }
            .sortedByDescending { it.height }
        if (candidates.isEmpty()) {
            val hasHls = videoQualities.any { it.isHls || it.url.contains(".m3u8", ignoreCase = true) }
            return@withContext MediaSaveResult.Failure(
                if (hasHls) "该视频仅提供 HLS 切片流，暂不支持离线保存" else "未找到可下载的视频源",
            )
        }

        val appContext = context.applicationContext
        val tempDir = File(appContext.cacheDir, TEMP_DIR_NAME).apply { mkdirs() }
        val safePostId = postId.replace(Regex("[^A-Za-z0-9_-]"), "").ifBlank { "video" }
        val tempFile = File(tempDir, "ojo_temp_vid_${safePostId}_${System.currentTimeMillis()}.mp4")
        try {
            var downloadedVariant: VideoQualityVariant? = null
            for (variant in candidates) {
                val ok = downloadToFileWithProgress(okHttpClient, variant.url, tempFile, onProgress)
                if (ok && tempFile.length() > 1024L) {
                    downloadedVariant = variant
                    break
                }
            }
            if (downloadedVariant == null) {
                return@withContext MediaSaveResult.Failure("视频下载失败，请稍后重试")
            }

            val fileName = "OJO_${safePostId}_${System.currentTimeMillis()}.mp4"
            val uri = writeFileToDownloads(
                context = appContext,
                sourceFile = tempFile,
                fileName = fileName,
                mimeType = "video/mp4",
                relativeDir = RELATIVE_VIDEOS_DIR,
            ) ?: return@withContext MediaSaveResult.Failure("写入 Download/$RELATIVE_VIDEOS_DIR 失败")

            OjoAppLogger.i(TAG, "视频已保存: $fileName (${downloadedVariant.label}, ${tempFile.length()}B)")
            MediaSaveResult.Success(
                fileName = fileName,
                uri = uri,
                savedAsMotionPhoto = false,
                notice = "已保存 ${downloadedVariant.label} 视频至 Download/OJO/Videos",
            )
        } catch (t: Throwable) {
            OjoAppLogger.e(TAG, "视频下载异常: ${t.message}", t)
            MediaSaveResult.Failure(t.message ?: "视频下载失败")
        } finally {
            runCatching { if (tempFile.exists()) tempFile.delete() }
        }
    }

    private suspend fun tryBuildAndSaveMotionPhoto(
        context: Context,
        tempDir: File,
        token: String,
        rawImageFile: File,
        item: PostMediaItem,
        liveVideoUrl: String,
        okHttpClient: OkHttpClient,
        tempFiles: MutableList<File>,
        cachedLiveVideoFile: File? = null,
        fallbackPostId: String? = null,
    ): MediaSaveResult? = runCatching {
        val rawVideoFile = resolveOrDownloadLiveVideoInternal(
            context = context,
            liveVideoUrl = liveVideoUrl,
            okHttpClient = okHttpClient,
            cachedVideoFile = cachedLiveVideoFile,
            item = item,
            fallbackPostId = fallbackPostId,
        )
        if (rawVideoFile == null || !isIsoBmff(rawVideoFile)) {
            OjoAppLogger.w(TAG, "实况伴生视频最终获取失败: host=${sanitizeUrlHost(liveVideoUrl)}")
            return null
        }

        val jpegTemp = File(tempDir, "ojo_temp_jpg_$token.jpg").also { tempFiles += it }
        val jpegFile = ensureJpeg(rawImageFile, jpegTemp)

        val remuxedMp4 = File(tempDir, "ojo_temp_remux_$token.mp4").also { tempFiles += it }
        val finalMp4File = runCatching {
            prepareMp4(rawVideoFile, remuxedMp4)
        }.onFailure { err ->
            OjoAppLogger.w(TAG, "实况视频重封装 MP4 失败，尝试直接使用原视频流: ${err.message}")
        }.getOrElse { rawVideoFile }
        val videoLength = finalMp4File.length()
        if (videoLength <= 0L) {
            OjoAppLogger.w(TAG, "重封装后伴生 MP4 为空")
            return null
        }

        val originalJpegBytes = jpegFile.readBytes()
        if (!hasJpegHeader(originalJpegBytes)) {
            OjoAppLogger.w(TAG, "实况封面图非有效 JPEG")
            return null
        }

        val patchedJpegBytes = injectMotionPhotoXmp(
            jpegBytes = originalJpegBytes,
            videoLength = videoLength,
        )

        val mergedFile = File(tempDir, "ojo_temp_live_$token.jpg").also { tempFiles += it }
        BufferedOutputStream(FileOutputStream(mergedFile)).use { out ->
            out.write(patchedJpegBytes)
            BufferedInputStream(FileInputStream(finalMp4File)).use { vidIn ->
                val buffer = ByteArray(64 * 1024)
                while (true) {
                    val read = vidIn.read(buffer)
                    if (read <= 0) break
                    out.write(buffer, 0, read)
                }
            }
            out.flush()
        }

        val fileName = "OJO_LIVE_${System.currentTimeMillis()}.jpg"
        val saved = writeFileToDownloads(
            context = context,
            sourceFile = mergedFile,
            fileName = fileName,
            mimeType = "image/jpeg",
        )
        if (saved != null) {
            OjoAppLogger.i(TAG, "实况图 MotionPhoto 已保存: $fileName (mp4=${videoLength}B)")
            MediaSaveResult.Success(
                fileName = fileName,
                uri = saved,
                savedAsMotionPhoto = true,
            )
        } else {
            null
        }
    }.onFailure { err ->
        OjoAppLogger.w(TAG, "MotionPhoto 封装失败: ${err.message}")
    }.getOrNull()

    private fun saveStaticFileToMediaStore(
        context: Context,
        sourceFile: File,
        timestampMs: Long,
        suffix: String,
    ): MediaSaveResult {
        val (extension, mimeType) = detectImageFormat(sourceFile)
        val fileName = "OJO_${timestampMs}${suffix}.$extension"
        val uri = writeFileToDownloads(
            context = context,
            sourceFile = sourceFile,
            fileName = fileName,
            mimeType = mimeType,
        ) ?: return MediaSaveResult.Failure("写入 Download/$RELATIVE_IMAGES_DIR 失败")
        OjoAppLogger.i(TAG, "已保存图片: $fileName ($mimeType)")
        return MediaSaveResult.Success(
            fileName = fileName,
            uri = uri,
            savedAsMotionPhoto = false,
        )
    }

    private fun writeFileToDownloads(
        context: Context,
        sourceFile: File,
        fileName: String,
        mimeType: String,
        relativeDir: String = RELATIVE_IMAGES_DIR,
    ): Uri? {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            val resolver = context.contentResolver
            val values = ContentValues().apply {
                put(MediaStore.Downloads.DISPLAY_NAME, fileName)
                put(MediaStore.Downloads.MIME_TYPE, mimeType)
                put(MediaStore.Downloads.RELATIVE_PATH, "${Environment.DIRECTORY_DOWNLOADS}/$relativeDir")
                put(MediaStore.Downloads.IS_PENDING, 1)
            }
            val uri = resolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values) ?: return null
            return try {
                resolver.openOutputStream(uri)?.use { out ->
                    BufferedInputStream(FileInputStream(sourceFile)).use { input ->
                        input.copyTo(out, bufferSize = 64 * 1024)
                    }
                    out.flush()
                } ?: throw IllegalStateException("无法打开 MediaStore 输出流")

                val doneValues = ContentValues().apply {
                    put(MediaStore.Downloads.IS_PENDING, 0)
                }
                resolver.update(uri, doneValues, null, null)

                // Explicitly trigger MediaScanner so MIUI/HyperOS Gallery indexes the file immediately
                val scanPath = resolveMediaStoreFilePath(context, uri)
                    ?: File(
                        Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS),
                        "$relativeDir/$fileName",
                    ).absolutePath
                runCatching {
                    MediaScannerConnection.scanFile(
                        context,
                        arrayOf(scanPath),
                        arrayOf(mimeType),
                        null,
                    )
                }
                uri
            } catch (t: Throwable) {
                runCatching { resolver.delete(uri, null, null) }
                OjoAppLogger.e(TAG, "MediaStore 写入失败: $fileName", t)
                null
            }
        } else {
            val dir = File(
                Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS),
                relativeDir,
            ).apply { mkdirs() }
            val dest = File(dir, fileName)
            return runCatching {
                sourceFile.copyTo(dest, overwrite = true)
                MediaScannerConnection.scanFile(
                    context,
                    arrayOf(dest.absolutePath),
                    arrayOf(mimeType),
                    null,
                )
                Uri.fromFile(dest)
            }.getOrNull()
        }
    }

    @Suppress("DEPRECATION")
    private fun resolveMediaStoreFilePath(context: Context, uri: Uri): String? = runCatching {
        context.contentResolver.query(
            uri,
            arrayOf(MediaStore.MediaColumns.DATA),
            null,
            null,
            null,
        )?.use { cursor ->
            if (cursor.moveToFirst()) {
                val idx = cursor.getColumnIndex(MediaStore.MediaColumns.DATA)
                if (idx >= 0) cursor.getString(idx)?.takeIf { it.isNotBlank() } else null
            } else {
                null
            }
        }
    }.getOrNull()

    private data class LiveVideoDownloadAttempt(
        val success: Boolean,
        val httpCode: Int = 0,
        val contentType: String = "",
        val invalidHeader: Boolean = false,
        val headerSummary: String = "",
        val errorKind: String = "",
    )

    private fun summarizeHeaderBytes(bytes: ByteArray, length: Int): String {
        if (length <= 0) return "empty(0B)"
        val hexLen = minOf(length, 12)
        val hex = (0 until hexLen).joinToString("") { idx ->
            String.format(Locale.ROOT, "%02x", bytes[idx])
        }
        val asciiTag = if (length >= 8) {
            val tagBytes = bytes.copyOfRange(4, 8)
            val printable = tagBytes.all { b -> val c = b.toInt() and 0xFF; c in 0x20..0x7E }
            if (printable) String(tagBytes, StandardCharsets.US_ASCII) else "bin"
        } else {
            "short(${length}B)"
        }
        val looksHtml = bytes[0] == '<'.code.toByte() || bytes[0] == '{'.code.toByte()
        return if (looksHtml) "head12=$hex(text/html)" else "head12=$hex(box=$asciiTag)"
    }

    private suspend fun resolveOrDownloadLiveVideoInternal(
        context: Context,
        liveVideoUrl: String,
        okHttpClient: OkHttpClient,
        cachedVideoFile: File? = null,
        item: PostMediaItem? = null,
        fallbackPostId: String? = null,
    ): File? {
        val trimmed = liveVideoUrl.trim()
        if (trimmed.isBlank()) return null

        if (cachedVideoFile != null && cachedVideoFile.isFile && cachedVideoFile.length() > 256L) {
            if (isIsoBmff(cachedVideoFile)) {
                OjoAppLogger.d(TAG, "复用看图器已缓存的实况视频文件 (${cachedVideoFile.length()}B)")
                return cachedVideoFile
            }
        }

        val cacheFile = liveVideoCacheFile(context, trimmed)
        if (cacheFile.isFile && cacheFile.length() > 256L) {
            if (isIsoBmff(cacheFile)) {
                OjoAppLogger.d(TAG, "命中本地实况视频缓存 (${cacheFile.length()}B)")
                return cacheFile
            }
            runCatching { cacheFile.delete() }
        }

        var lastAttempt: LiveVideoDownloadAttempt? = null
        var lastHost = sanitizeUrlHost(trimmed)

        suspend fun tryDownloadCandidates(urlToTry: String, targetFile: File): Boolean {
            val candidates = buildRefreshableLiveVideoUrls(urlToTry)
            candidates.forEachIndexed { index, candidate ->
                lastHost = sanitizeUrlHost(candidate)
                val attempt = downloadIsoBmffVideoToFile(okHttpClient, candidate, targetFile)
                lastAttempt = attempt
                if (attempt.success) {
                    if (index > 0) {
                        OjoAppLogger.i(
                            TAG,
                            "实况视频经重签候选下载成功 (attempt=${index + 1}, host=$lastHost)",
                        )
                    }
                    return true
                }
                if (attempt.httpCode == 403 && index + 1 < candidates.size) {
                    OjoAppLogger.w(
                        TAG,
                        "实况视频返回 HTTP 403 签名可能已过期，自动切换重签候选 (host=$lastHost, ct=${attempt.contentType})",
                    )
                }
            }
            return false
        }

        val initialExpired = WeiboFeedParser.isVideoUrlExpired(trimmed)
        if (!initialExpired && tryDownloadCandidates(trimmed, cacheFile)) {
            return cacheFile
        }

        // If expired or failed with 403 / non-ISO-BMFF (especially for f.video.weibocdn.com),
        // query statuses/show (incl. mix_media_info & pic_infos) to obtain a freshly signed companion video URL.
        val refresher = livePhotoUrlRefresher
        val lookupItem = item ?: PostMediaItem(
            type = MediaType.LIVE_PHOTO,
            livePhotoVideoUrl = trimmed,
            sourcePostId = fallbackPostId.orEmpty(),
        )
        val shouldTryStatusRefresh = refresher != null && (
            initialExpired ||
                lastAttempt == null ||
                lastAttempt?.httpCode == 403 ||
                lastAttempt?.httpCode == 410 ||
                lastAttempt?.invalidHeader == true
            )
        if (shouldTryStatusRefresh) {
            OjoAppLogger.i(
                TAG,
                "实况伴生视频尝试回查 statuses/show 刷新签名 (expired=$initialExpired, prevHttp=${lastAttempt?.httpCode ?: 0}, host=$lastHost)",
            )
            val refreshedUrl = runCatching {
                refresher.invoke(lookupItem, fallbackPostId ?: lookupItem.sourcePostId)
            }.getOrNull()?.trim().orEmpty()

            if (refreshedUrl.isNotBlank() && refreshedUrl != trimmed) {
                val refreshedCacheFile = liveVideoCacheFile(context, refreshedUrl)
                if (tryDownloadCandidates(refreshedUrl, refreshedCacheFile)) {
                    // Mirror into the original cache slot so subsequent lookups with the old URL also hit cache
                    if (refreshedCacheFile != cacheFile) {
                        runCatching { refreshedCacheFile.copyTo(cacheFile, overwrite = true) }
                    }
                    OjoAppLogger.i(
                        TAG,
                        "实况伴生视频经 statuses/show 刷新后下载成功 (host=${sanitizeUrlHost(refreshedUrl)})",
                    )
                    return refreshedCacheFile
                }
            }
        }

        // If initial URL was marked expired and status refresh didn't return a new URL, try original once as last resort
        if (initialExpired && lastAttempt == null && tryDownloadCandidates(trimmed, cacheFile)) {
            return cacheFile
        }

        val finalErr = lastAttempt
        OjoAppLogger.w(
            TAG,
            "实况伴生视频下载失败 (host=$lastHost, kind=${finalErr?.errorKind ?: "unknown"}, " +
                "http=${finalErr?.httpCode ?: 0}, ct=${finalErr?.contentType?.ifBlank { "none" } ?: "none"}, " +
                "hdr=${finalErr?.headerSummary?.ifBlank { "none" } ?: "none"}, expired=$initialExpired)",
        )
        return null
    }

    private fun downloadIsoBmffVideoToFile(
        client: OkHttpClient,
        url: String,
        target: File,
    ): LiveVideoDownloadAttempt {
        val primaryReferer = resolveWeiboMediaReferer(url)
        val firstAttempt = executeIsoBmffDownloadOnce(
            client = client,
            url = url,
            target = target,
            referer = primaryReferer,
            userAgent = if (primaryReferer == WeiboHttpClient.DESKTOP_ORIGIN_REFERER) {
                WeiboHttpClient.DESKTOP_USER_AGENT
            } else {
                WeiboHttpClient.MOBILE_USER_AGENT
            },
        )
        if (firstAttempt.success || firstAttempt.httpCode != 403) {
            return firstAttempt
        }
        // On 403, retry once with alternate Referer/UA pair before declaring 403 failure
        val altReferer = if (primaryReferer == WeiboHttpClient.DESKTOP_ORIGIN_REFERER) {
            WeiboHttpClient.MOBILE_ORIGIN_REFERER
        } else {
            WeiboHttpClient.DESKTOP_ORIGIN_REFERER
        }
        val altUa = if (altReferer == WeiboHttpClient.DESKTOP_ORIGIN_REFERER) {
            WeiboHttpClient.DESKTOP_USER_AGENT
        } else {
            WeiboHttpClient.MOBILE_USER_AGENT
        }
        return executeIsoBmffDownloadOnce(
            client = client,
            url = url,
            target = target,
            referer = altReferer,
            userAgent = altUa,
        )
    }

    private fun executeIsoBmffDownloadOnce(
        client: OkHttpClient,
        url: String,
        target: File,
        referer: String,
        userAgent: String,
    ): LiveVideoDownloadAttempt {
        val partFile = File(target.parentFile, "${target.name}.${System.nanoTime()}.part")
        return try {
            val request = Request.Builder()
                .url(url)
                .header("Referer", referer)
                .header("User-Agent", userAgent)
                .get()
                .build()
            client.newCall(request).execute().use { response ->
                val code = response.code
                val contentType = response.header("Content-Type").orEmpty().substringBefore(';').trim()
                if (!response.isSuccessful) {
                    return LiveVideoDownloadAttempt(
                        success = false,
                        httpCode = code,
                        contentType = contentType,
                        errorKind = if (code == 403) "http_403" else "http_error",
                    )
                }
                val body = response.body ?: return LiveVideoDownloadAttempt(
                    success = false,
                    httpCode = code,
                    contentType = contentType,
                    errorKind = "empty_body",
                )
                body.byteStream().use { input ->
                    val header = ByteArray(12)
                    var headerRead = 0
                    while (headerRead < header.size) {
                        val n = input.read(header, headerRead, header.size - headerRead)
                        if (n <= 0) break
                        headerRead += n
                    }
                    if (!isIsoBmffBytes(header, headerRead)) {
                        return LiveVideoDownloadAttempt(
                            success = false,
                            httpCode = code,
                            contentType = contentType,
                            invalidHeader = true,
                            headerSummary = summarizeHeaderBytes(header, headerRead),
                            errorKind = "non_isobmff",
                        )
                    }
                    target.parentFile?.mkdirs()
                    BufferedOutputStream(FileOutputStream(partFile)).use { out ->
                        out.write(header, 0, headerRead)
                        val buffer = ByteArray(64 * 1024)
                        while (true) {
                            val read = input.read(buffer)
                            if (read <= 0) break
                            out.write(buffer, 0, read)
                        }
                        out.flush()
                    }
                }
                if (!partFile.isFile || partFile.length() <= 256L || !isIsoBmff(partFile)) {
                    return LiveVideoDownloadAttempt(
                        success = false,
                        httpCode = code,
                        contentType = contentType,
                        invalidHeader = true,
                        headerSummary = "size=${partFile.length()}B",
                        errorKind = "non_isobmff",
                    )
                }
                if (target.exists()) target.delete()
                val committed = partFile.renameTo(target) || runCatching {
                    partFile.copyTo(target, overwrite = true)
                    partFile.delete()
                    true
                }.getOrDefault(false)
                LiveVideoDownloadAttempt(
                    success = committed && target.isFile,
                    httpCode = code,
                    contentType = contentType,
                    errorKind = if (committed && target.isFile) "" else "commit_failed",
                )
            }
        } catch (err: Throwable) {
            OjoAppLogger.d(TAG, "实况视频下载异常(host=${sanitizeUrlHost(url)}): ${err.javaClass.simpleName}")
            LiveVideoDownloadAttempt(
                success = false,
                errorKind = "network_${err.javaClass.simpleName}",
            )
        } finally {
            runCatching { if (partFile.exists()) partFile.delete() }
        }
    }

    private fun liveVideoCacheFile(context: Context, liveVideoUrl: String): File {
        val dir = File(File(context.applicationContext.cacheDir, TEMP_DIR_NAME), LIVE_CACHE_SUBDIR)
            .apply { mkdirs() }
        val key = canonicalLiveCacheKey(liveVideoUrl)
        val digest = MessageDigest.getInstance("SHA-256")
            .digest(key.toByteArray(StandardCharsets.UTF_8))
        val hex = digest.take(16).joinToString("") { String.format(Locale.ROOT, "%02x", it) }
        return File(dir, "live_$hex.mov")
    }

    private fun canonicalLiveCacheKey(rawUrl: String): String {
        val normalized = upgradeWeiboMediaScheme(rawUrl.trim())
        val inner = if (normalized.contains("livephoto=", ignoreCase = true)) {
            val param = normalized.substringAfter("livephoto=").substringBefore('&')
            runCatching { URLDecoder.decode(param, "UTF-8") }.getOrDefault(param)
        } else {
            normalized
        }
        return upgradeWeiboMediaScheme(inner)
            .substringBefore('?')
            .substringBefore('#')
            .lowercase(Locale.ROOT)
    }

    private fun upgradeWeiboMediaScheme(url: String): String {
        val trimmed = url.trim()
        if (trimmed.isBlank()) return ""
        val absolute = if (trimmed.startsWith("//")) "https:$trimmed" else trimmed
        if (!absolute.startsWith("http://", ignoreCase = true)) return absolute
        val host = absolute.substringAfter("://").substringBefore('/').substringBefore(':').lowercase(Locale.ROOT)
        return if (
            host.endsWith("sinaimg.cn") ||
            host.endsWith("sinaimg.com") ||
            host.endsWith("weibo.com") ||
            host.endsWith("weibo.cn") ||
            host.endsWith("weibocdn.com")
        ) {
            "https://" + absolute.substring("http://".length)
        } else {
            absolute
        }
    }

    private fun sanitizeUrlHost(url: String): String {
        val clean = url.trim().substringBefore('?').substringBefore('#')
        val host = clean.substringAfter("://", missingDelimiterValue = clean)
            .substringBefore('/')
            .trim()
        return OjoAppLogger.redact(host.ifBlank { "unknown" })
    }

    private fun isIsoBmffBytes(bytes: ByteArray, length: Int = bytes.size): Boolean =
        length >= 12 &&
            bytes[4] == FTYP_BYTES[0] &&
            bytes[5] == FTYP_BYTES[1] &&
            bytes[6] == FTYP_BYTES[2] &&
            bytes[7] == FTYP_BYTES[3]

    private fun downloadFirstAvailable(
        client: OkHttpClient,
        candidates: List<String>,
        target: File,
    ): Boolean {
        for (url in candidates) {
            if (downloadToFile(client, url, target)) {
                return true
            }
        }
        return false
    }

    private fun downloadToFile(
        client: OkHttpClient,
        url: String,
        target: File,
    ): Boolean = downloadToFileWithProgress(client, url, target, onProgress = null)

    private fun downloadToFileWithProgress(
        client: OkHttpClient,
        url: String,
        target: File,
        onProgress: ((percent: Int) -> Unit)?,
    ): Boolean = runCatching {
        val request = Request.Builder()
            .url(url)
            .header("Referer", resolveWeiboMediaReferer(url))
            .header("User-Agent", WeiboHttpClient.MOBILE_USER_AGENT)
            .get()
            .build()
        client.newCall(request).execute().use { response ->
            if (!response.isSuccessful) return false
            val body = response.body ?: return false
            val contentLength = body.contentLength()
            var totalRead = 0L
            var lastPercent = -1
            BufferedOutputStream(FileOutputStream(target)).use { out ->
                val buffer = ByteArray(64 * 1024)
                body.byteStream().use { input ->
                    while (true) {
                        val read = input.read(buffer)
                        if (read <= 0) break
                        out.write(buffer, 0, read)
                        totalRead += read
                        if (onProgress != null && contentLength > 0L) {
                            val pct = ((totalRead * 100L) / contentLength).toInt().coerceIn(0, 100)
                            if (pct != lastPercent && (pct - lastPercent >= 5 || pct == 100)) {
                                lastPercent = pct
                                onProgress(pct)
                            }
                        }
                    }
                }
                out.flush()
            }
            target.isFile && target.length() > 256L
        }
    }.onFailure { err ->
        OjoAppLogger.d(TAG, "下载失败(host=${sanitizeUrlHost(url)}): ${err.javaClass.simpleName}")
    }.getOrDefault(false)

    private fun detectImageFormat(file: File): Pair<String, String> = runCatching {
        val header = ByteArray(12)
        val read = file.inputStream().use { it.read(header) }
        if (read >= 6 &&
            header[0] == 'G'.code.toByte() &&
            header[1] == 'I'.code.toByte() &&
            header[2] == 'F'.code.toByte() &&
            header[3] == '8'.code.toByte()
        ) {
            return "gif" to "image/gif"
        }
        if (read >= 8 &&
            (header[0].toInt() and 0xFF) == 0x89 &&
            header[1] == 'P'.code.toByte() &&
            header[2] == 'N'.code.toByte() &&
            header[3] == 'G'.code.toByte()
        ) {
            return "png" to "image/png"
        }
        if (read >= 12 &&
            header[0] == 'R'.code.toByte() &&
            header[1] == 'I'.code.toByte() &&
            header[2] == 'F'.code.toByte() &&
            header[3] == 'F'.code.toByte() &&
            header[8] == 'W'.code.toByte() &&
            header[9] == 'E'.code.toByte() &&
            header[10] == 'B'.code.toByte() &&
            header[11] == 'P'.code.toByte()
        ) {
            return "webp" to "image/webp"
        }
        if (read >= 2 &&
            (header[0].toInt() and 0xFF) == 0xFF &&
            (header[1].toInt() and 0xFF) == 0xD8
        ) {
            return "jpg" to "image/jpeg"
        }
        "jpg" to "image/jpeg"
    }.getOrDefault("jpg" to "image/jpeg")

    private fun hasJpegHeader(bytes: ByteArray): Boolean =
        bytes.size >= 4 &&
            (bytes[0].toInt() and 0xFF) == 0xFF &&
            (bytes[1].toInt() and 0xFF) == 0xD8

    private fun hasJpegHeader(file: File): Boolean = runCatching {
        if (!file.isFile || file.length() < 4L) return false
        file.inputStream().use { input ->
            input.read() == 0xFF && input.read() == 0xD8
        }
    }.getOrDefault(false)

    private fun isIsoBmff(file: File): Boolean = runCatching {
        if (!file.isFile || file.length() < 12L) return false
        file.inputStream().use { input ->
            val header = ByteArray(8)
            input.read(header) == header.size &&
                header.copyOfRange(4, 8).contentEquals(FTYP_BYTES)
        }
    }.getOrDefault(false)

    private fun ftypMajorBrand(file: File): String? = runCatching {
        if (!file.isFile || file.length() < 12L) return null
        file.inputStream().use { input ->
            val header = ByteArray(12)
            if (input.read(header) != header.size) return null
            if (!header.copyOfRange(4, 8).contentEquals(FTYP_BYTES)) return null
            String(header, 8, 4, StandardCharsets.US_ASCII)
        }
    }.getOrNull()

    private fun ensureJpeg(source: File, tempJpeg: File): File {
        if (hasJpegHeader(source)) return source
        val bitmap = BitmapFactory.decodeFile(source.absolutePath)
            ?: throw IllegalStateException("无法解码实况静态图")
        try {
            tempJpeg.parentFile?.mkdirs()
            FileOutputStream(tempJpeg).use { out ->
                check(bitmap.compress(Bitmap.CompressFormat.JPEG, 95, out)) {
                    "静态封面转码 JPEG 失败"
                }
            }
            return tempJpeg
        } finally {
            bitmap.recycle()
        }
    }

    /**
     * Inject standard Google + Xiaomi compatible MotionPhoto XMP segment into JPEG APP1
     * right after SOI, stripping conflicting old MPF/MotionPhoto XMP segments while preserving EXIF.
     */
    private fun injectMotionPhotoXmp(
        jpegBytes: ByteArray,
        videoLength: Long,
    ): ByteArray {
        val xmpXml = buildMotionPhotoXmp(videoLength)
        val xmpBytes = xmpXml.toByteArray(StandardCharsets.UTF_8)
        val app1PayloadSize = XMP_HEADER.size + xmpBytes.size
        val app1SegLen = app1PayloadSize + 2
        check(app1SegLen <= 0xFFFF) { "MotionPhoto XMP 超出 APP1 段上限" }

        val out = ByteArrayOutputStream(jpegBytes.size + app1SegLen + 16)
        // SOI
        out.write(0xFF)
        out.write(0xD8)

        // Write our MotionPhoto XMP APP1 segment first so gallery scanners detect it immediately
        out.write(0xFF)
        out.write(0xE1)
        out.write((app1SegLen ushr 8) and 0xFF)
        out.write(app1SegLen and 0xFF)
        out.write(XMP_HEADER)
        out.write(xmpBytes)

        // Copy remaining JPEG segments, dropping old XMP MotionPhoto/MicroVideo or MPF APP2 segments
        var pos = 2
        while (pos + 1 < jpegBytes.size) {
            if ((jpegBytes[pos].toInt() and 0xFF) != 0xFF) {
                out.write(jpegBytes, pos, jpegBytes.size - pos)
                break
            }
            var mPos = pos + 1
            while (mPos < jpegBytes.size && (jpegBytes[mPos].toInt() and 0xFF) == 0xFF) mPos++
            if (mPos >= jpegBytes.size) break
            val marker = jpegBytes[mPos].toInt() and 0xFF

            // Start of scan or EOI: copy rest verbatim
            if (marker == 0xDA || marker == 0xD9) {
                out.write(jpegBytes, pos, jpegBytes.size - pos)
                break
            }
            if (marker == 0x01 || marker in 0xD0..0xD8) {
                out.write(jpegBytes, pos, mPos + 1 - pos)
                pos = mPos + 1
                continue
            }
            if (mPos + 2 >= jpegBytes.size) {
                out.write(jpegBytes, pos, jpegBytes.size - pos)
                break
            }
            val segLen = ((jpegBytes[mPos + 1].toInt() and 0xFF) shl 8) or (jpegBytes[mPos + 2].toInt() and 0xFF)
            if (segLen < 2) {
                out.write(jpegBytes, pos, jpegBytes.size - pos)
                break
            }
            val segEnd = (mPos + 1 + segLen).coerceAtMost(jpegBytes.size)
            val payloadStart = mPos + 3
            val payloadLen = (segEnd - payloadStart).coerceAtLeast(0)

            val isExistingXmp = marker == 0xE1 &&
                payloadLen >= XMP_HEADER.size &&
                matchesBytes(jpegBytes, payloadStart, XMP_HEADER)
            val isMpfApp2 = marker == 0xE2 &&
                payloadLen >= MPF_PREFIX.size &&
                matchesBytes(jpegBytes, payloadStart, MPF_PREFIX)

            if (!isExistingXmp && !isMpfApp2) {
                out.write(jpegBytes, pos, segEnd - pos)
            }
            pos = segEnd
        }

        return out.toByteArray()
    }

    private fun buildMotionPhotoXmp(videoLength: Long): String = """
        <x:xmpmeta xmlns:x="adobe:ns:meta/" x:xmptk="Adobe XMP Core 5.1.0-jc003">
          <rdf:RDF xmlns:rdf="http://www.w3.org/1999/02/22-rdf-syntax-ns#">
            <rdf:Description rdf:about=""
                xmlns:GCamera="http://ns.google.com/photos/1.0/camera/"
                xmlns:Container="http://ns.google.com/photos/1.0/container/"
                xmlns:Item="http://ns.google.com/photos/1.0/container/item/"
                GCamera:MotionPhoto="1"
                GCamera:MotionPhotoVersion="1"
                GCamera:MotionPhotoPresentationTimestampUs="0"
                GCamera:MicroVideo="1"
                GCamera:MicroVideoVersion="1"
                GCamera:MicroVideoOffset="$videoLength"
                GCamera:MicroVideoPresentationTimestampUs="0">
              <Container:Directory>
                <rdf:Seq>
                  <rdf:li rdf:parseType="Resource">
                    <Container:Item Item:Mime="image/jpeg" Item:Semantic="Primary" Item:Length="0" Item:Padding="0"/>
                  </rdf:li>
                  <rdf:li rdf:parseType="Resource">
                    <Container:Item Item:Mime="video/mp4" Item:Semantic="MotionPhoto" Item:Length="$videoLength" Item:Padding="0"/>
                  </rdf:li>
                </rdf:Seq>
              </Container:Directory>
            </rdf:Description>
          </rdf:RDF>
        </x:xmpmeta>
    """.trimIndent()

    private fun matchesBytes(data: ByteArray, offset: Int, prefix: ByteArray): Boolean {
        if (offset < 0 || offset + prefix.size > data.size) return false
        for (i in prefix.indices) {
            if (data[offset + i] != prefix[i]) return false
        }
        return true
    }

    private data class TrackChoice(
        val videoIndex: Int,
        val videoFormat: MediaFormat,
        val audioIndex: Int?,
        val audioFormat: MediaFormat?,
        val totalTracks: Int,
    )

    private data class EncodedSample(
        val data: ByteArray,
        val presentationTimeUs: Long,
        val flags: Int,
    )

    private data class EncodedAudioTrack(
        val format: MediaFormat,
        val samples: List<EncodedSample>,
    )

    /**
     * Reuse clean single-video MP4 directly; otherwise remux primary video track +
     * compatible/transcoded AAC audio track into a standard MP4 via MediaExtractor + MediaMuxer.
     */
    private fun prepareMp4(input: File, output: File): File {
        val choice = inspectTracks(input)
        val audioMime = choice.audioFormat?.getString(MediaFormat.KEY_MIME)
        val expectedTracks = 1 + if (choice.audioIndex != null) 1 else 0
        val brand = ftypMajorBrand(input)
        val alreadyCleanMp4 = brand in cleanMp4Brands &&
            choice.totalTracks == expectedTracks &&
            (audioMime == null || audioMime in mp4PassthroughAudioMimes)
        if (alreadyCleanMp4) return input

        try {
            remuxToMp4(input, output, choice, includeAudio = true)
        } catch (err: Throwable) {
            if (choice.audioIndex != null) {
                OjoAppLogger.w(TAG, "带音轨重封装失败，降级为纯视频轨重封装: ${err.message}")
                remuxToMp4(input, output, choice, includeAudio = false)
            } else {
                throw err
            }
        }
        check(output.isFile && output.length() > 0L && isIsoBmff(output)) {
            "重封装后的实况 MP4 不可用"
        }
        return output
    }

    private fun inspectTracks(input: File): TrackChoice {
        val extractor = MediaExtractor()
        try {
            extractor.setDataSource(input.absolutePath)
            var bestVideoIndex = -1
            var bestVideoFormat: MediaFormat? = null
            var bestVideoArea = -1L
            var bestVideoSupported = false
            var audioIndex: Int? = null
            var audioFormat: MediaFormat? = null

            for (index in 0 until extractor.trackCount) {
                val format = extractor.getTrackFormat(index)
                val mime = format.getString(MediaFormat.KEY_MIME).orEmpty()
                if (mime.startsWith("video/")) {
                    val supported = mime in mp4VideoMimes
                    val width = format.intOrZero(MediaFormat.KEY_WIDTH).toLong()
                    val height = format.intOrZero(MediaFormat.KEY_HEIGHT).toLong()
                    val area = (width * height).coerceAtLeast(0L)
                    val better = bestVideoIndex < 0 ||
                        (supported && !bestVideoSupported) ||
                        (supported == bestVideoSupported && area > bestVideoArea)
                    if (better) {
                        bestVideoIndex = index
                        bestVideoFormat = format
                        bestVideoArea = area
                        bestVideoSupported = supported
                    }
                } else if (mime.startsWith("audio/") && audioIndex == null) {
                    audioIndex = index
                    audioFormat = format
                }
            }

            check(bestVideoIndex >= 0 && bestVideoFormat != null && bestVideoSupported) {
                "实况视频不包含 MP4 兼容的视频轨"
            }
            return TrackChoice(
                videoIndex = bestVideoIndex,
                videoFormat = bestVideoFormat,
                audioIndex = audioIndex,
                audioFormat = audioFormat,
                totalTracks = extractor.trackCount,
            )
        } finally {
            extractor.release()
        }
    }

    private fun remuxToMp4(
        input: File,
        output: File,
        choice: TrackChoice,
        includeAudio: Boolean = true,
    ) {
        output.parentFile?.mkdirs()
        if (output.exists()) output.delete()

        val audioFormat = if (includeAudio) choice.audioFormat else null
        val audioMime = audioFormat?.getString(MediaFormat.KEY_MIME)
        val passthroughAudio = includeAudio &&
            audioMime != null &&
            audioMime in mp4PassthroughAudioMimes
        val encodedAudio = if (includeAudio && !passthroughAudio && choice.audioIndex != null && audioFormat != null) {
            runCatching {
                encodePcmAudioToAac(input, choice.audioIndex, audioFormat)
            }.onFailure { err ->
                OjoAppLogger.d(TAG, "PCM 音频转码 AAC 跳过: ${err.message}")
            }.getOrNull()
        } else {
            null
        }

        val passthroughTrackIndices = buildList {
            add(choice.videoIndex)
            if (passthroughAudio && choice.audioIndex != null) add(choice.audioIndex)
        }
        val minPtsUs = findMinPresentationTimeUs(
            input = input,
            trackIndices = passthroughTrackIndices,
            extraAudioMinPtsUs = encodedAudio?.samples?.firstOrNull()?.presentationTimeUs,
        )

        val muxer = MediaMuxer(output.absolutePath, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)
        val extractor = MediaExtractor()
        var muxerStarted = false
        try {
            val rotation = resolveRotation(input, choice.videoFormat)
            if (rotation != 0) {
                muxer.setOrientationHint(rotation)
            }

            val trackMap = mutableMapOf<Int, Int>()
            val outVideoTrack = muxer.addTrack(choice.videoFormat)
            trackMap[choice.videoIndex] = outVideoTrack

            if (passthroughAudio && choice.audioIndex != null && audioFormat != null) {
                val outAudioTrack = muxer.addTrack(audioFormat)
                trackMap[choice.audioIndex] = outAudioTrack
            }

            val outEncodedAudioTrack = encodedAudio?.let { muxer.addTrack(it.format) }

            extractor.setDataSource(input.absolutePath)
            passthroughTrackIndices.forEach(extractor::selectTrack)

            muxer.start()
            muxerStarted = true

            var buffer = ByteBuffer.allocateDirect(DEFAULT_SAMPLE_BUFFER_BYTES)
            val info = MediaCodec.BufferInfo()
            while (true) {
                val trackIndex = extractor.sampleTrackIndex
                if (trackIndex < 0) break
                val targetTrack = trackMap[trackIndex]
                if (targetTrack != null) {
                    val (sampleSize, nextBuffer) = readSampleWithGrow(extractor, buffer)
                    buffer = nextBuffer
                    if (sampleSize < 0) break
                    info.offset = 0
                    info.size = sampleSize
                    info.presentationTimeUs = (extractor.sampleTime - minPtsUs).coerceAtLeast(0L)
                    info.flags = mapExtractorFlags(extractor.sampleFlags)
                    muxer.writeSampleData(targetTrack, buffer, info)
                }
                extractor.advance()
            }

            if (encodedAudio != null && outEncodedAudioTrack != null) {
                for (sample in encodedAudio.samples) {
                    val audioBuf = ByteBuffer.wrap(sample.data)
                    info.offset = 0
                    info.size = sample.data.size
                    info.presentationTimeUs = (sample.presentationTimeUs - minPtsUs).coerceAtLeast(0L)
                    info.flags = sample.flags
                    muxer.writeSampleData(outEncodedAudioTrack, audioBuf, info)
                }
            }
        } finally {
            extractor.release()
            if (muxerStarted) {
                runCatching { muxer.stop() }
            }
            runCatching { muxer.release() }
        }
    }

    private fun encodePcmAudioToAac(
        input: File,
        audioIndex: Int,
        audioFormat: MediaFormat,
    ): EncodedAudioTrack? {
        val mime = audioFormat.getString(MediaFormat.KEY_MIME) ?: return null
        if (mime != MediaFormat.MIMETYPE_AUDIO_RAW) return null

        val sampleRate = audioFormat.intOrZero(MediaFormat.KEY_SAMPLE_RATE).takeIf { it > 0 } ?: return null
        val channelCount = audioFormat.intOrZero(MediaFormat.KEY_CHANNEL_COUNT).takeIf { it > 0 } ?: return null
        val pcmEncoding = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N &&
            audioFormat.containsKey(MediaFormat.KEY_PCM_ENCODING)
        ) {
            audioFormat.getInteger(MediaFormat.KEY_PCM_ENCODING)
        } else {
            AudioFormat.ENCODING_PCM_16BIT
        }
        val bytesPerSample = when (pcmEncoding) {
            AudioFormat.ENCODING_PCM_8BIT -> 1
            AudioFormat.ENCODING_PCM_FLOAT, AudioFormat.ENCODING_PCM_32BIT -> 4
            AudioFormat.ENCODING_PCM_24BIT_PACKED -> 3
            else -> 2
        }

        val extractor = MediaExtractor()
        val encoder = MediaCodec.createEncoderByType(AAC_MIME)
        var encoderStarted = false
        try {
            extractor.setDataSource(input.absolutePath)
            extractor.selectTrack(audioIndex)

            val outFormatConfig = MediaFormat.createAudioFormat(AAC_MIME, sampleRate, channelCount).apply {
                setInteger(MediaFormat.KEY_AAC_PROFILE, MediaCodecInfo.CodecProfileLevel.AACObjectLC)
                setInteger(MediaFormat.KEY_BIT_RATE, AAC_BITRATE)
                setInteger(MediaFormat.KEY_MAX_INPUT_SIZE, 256 * 1024)
            }
            encoder.configure(outFormatConfig, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
            encoder.start()
            encoderStarted = true

            val bufferInfo = MediaCodec.BufferInfo()
            val samples = mutableListOf<EncodedSample>()
            var outputFormat: MediaFormat? = null
            var inputDone = false
            var outputDone = false
            var readBuffer = ByteBuffer.allocateDirect(512 * 1024)

            while (!outputDone) {
                if (!inputDone) {
                    val inIndex = encoder.dequeueInputBuffer(CODEC_TIMEOUT_US)
                    if (inIndex >= 0) {
                        val inBuf = encoder.getInputBuffer(inIndex) ?: continue
                        inBuf.clear()
                        val (size, grownBuf) = readSampleWithGrow(extractor, readBuffer)
                        readBuffer = grownBuf
                        if (size < 0) {
                            encoder.queueInputBuffer(
                                inIndex,
                                0,
                                0,
                                0L,
                                MediaCodec.BUFFER_FLAG_END_OF_STREAM,
                            )
                            inputDone = true
                        } else {
                            val raw = ByteArray(size)
                            readBuffer.position(0)
                            readBuffer.limit(size)
                            readBuffer.get(raw)
                            val pcm16 = convertToPcm16Le(raw, pcmEncoding, bytesPerSample)
                            val copySize = minOf(pcm16.size, inBuf.remaining())
                            inBuf.put(pcm16, 0, copySize)
                            encoder.queueInputBuffer(
                                inIndex,
                                0,
                                copySize,
                                extractor.sampleTime.coerceAtLeast(0L),
                                0,
                            )
                            extractor.advance()
                        }
                    }
                }

                while (true) {
                    val outIndex = encoder.dequeueOutputBuffer(bufferInfo, CODEC_TIMEOUT_US)
                    when {
                        outIndex == MediaCodec.INFO_TRY_AGAIN_LATER -> break
                        outIndex == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED -> {
                            outputFormat = encoder.outputFormat
                        }
                        outIndex >= 0 -> {
                            val outBuf = encoder.getOutputBuffer(outIndex)
                            val isConfig = (bufferInfo.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG) != 0
                            if (!isConfig && outBuf != null && bufferInfo.size > 0) {
                                val data = ByteArray(bufferInfo.size)
                                outBuf.position(bufferInfo.offset)
                                outBuf.limit(bufferInfo.offset + bufferInfo.size)
                                outBuf.get(data)
                                samples += EncodedSample(
                                    data = data,
                                    presentationTimeUs = bufferInfo.presentationTimeUs,
                                    flags = bufferInfo.flags and MediaCodec.BUFFER_FLAG_KEY_FRAME,
                                )
                            }
                            encoder.releaseOutputBuffer(outIndex, false)
                            if ((bufferInfo.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0) {
                                outputDone = true
                                break
                            }
                        }
                    }
                }
            }

            val finalFormat = outputFormat ?: return null
            if (samples.isEmpty()) return null
            return EncodedAudioTrack(finalFormat, samples)
        } finally {
            extractor.release()
            if (encoderStarted) runCatching { encoder.stop() }
            runCatching { encoder.release() }
        }
    }

    private fun convertToPcm16Le(raw: ByteArray, pcmEncoding: Int, bytesPerSample: Int): ByteArray {
        if (pcmEncoding == AudioFormat.ENCODING_PCM_16BIT) return raw
        val sampleCount = raw.size / bytesPerSample
        val out = ByteBuffer.allocate(sampleCount * 2).order(ByteOrder.LITTLE_ENDIAN)
        val input = ByteBuffer.wrap(raw).order(ByteOrder.LITTLE_ENDIAN)
        when (pcmEncoding) {
            AudioFormat.ENCODING_PCM_8BIT -> {
                for (i in 0 until sampleCount) {
                    val v = ((raw[i].toInt() and 0xFF) - 128) shl 8
                    out.putShort(v.toShort())
                }
            }
            AudioFormat.ENCODING_PCM_FLOAT -> {
                for (i in 0 until sampleCount) {
                    val f = input.float.coerceIn(-1f, 1f)
                    out.putShort((f * 32767f).toInt().toShort())
                }
            }
            AudioFormat.ENCODING_PCM_24BIT_PACKED -> {
                for (i in 0 until sampleCount) {
                    val base = i * 3
                    val s = (raw[base + 2].toInt() shl 8) or (raw[base + 1].toInt() and 0xFF)
                    out.putShort(s.toShort())
                }
            }
            AudioFormat.ENCODING_PCM_32BIT -> {
                for (i in 0 until sampleCount) {
                    val s = input.int shr 16
                    out.putShort(s.toShort())
                }
            }
            else -> return raw
        }
        return out.array()
    }

    private fun resolveRotation(input: File, videoFormat: MediaFormat): Int {
        val fromFormat = if (videoFormat.containsKey(MediaFormat.KEY_ROTATION)) {
            videoFormat.getInteger(MediaFormat.KEY_ROTATION)
        } else {
            null
        }
        val raw = fromFormat ?: runCatching {
            val retriever = MediaMetadataRetriever()
            try {
                retriever.setDataSource(input.absolutePath)
                retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_ROTATION)?.toIntOrNull()
            } finally {
                retriever.release()
            }
        }.getOrNull() ?: 0
        return ((raw % 360) + 360) % 360
    }

    private fun findMinPresentationTimeUs(
        input: File,
        trackIndices: List<Int>,
        extraAudioMinPtsUs: Long?,
    ): Long {
        var minPts = extraAudioMinPtsUs ?: Long.MAX_VALUE
        val extractor = MediaExtractor()
        try {
            extractor.setDataSource(input.absolutePath)
            trackIndices.forEach(extractor::selectTrack)
            var checked = 0
            while (checked < 32) {
                val track = extractor.sampleTrackIndex
                if (track < 0) break
                val pts = extractor.sampleTime
                if (pts < minPts) minPts = pts
                extractor.advance()
                checked++
            }
        } finally {
            extractor.release()
        }
        return if (minPts == Long.MAX_VALUE) 0L else minPts
    }

    private fun readSampleWithGrow(
        extractor: MediaExtractor,
        initial: ByteBuffer,
    ): Pair<Int, ByteBuffer> {
        var current = initial
        while (true) {
            current.clear()
            try {
                val size = extractor.readSampleData(current, 0)
                return size to current
            } catch (err: IllegalArgumentException) {
                val nextCapacity = current.capacity() * 2
                if (nextCapacity > MAX_SAMPLE_BUFFER_BYTES) throw err
                current = ByteBuffer.allocateDirect(nextCapacity)
            }
        }
    }

    private fun mapExtractorFlags(extractorFlags: Int): Int {
        var flags = 0
        if ((extractorFlags and MediaExtractor.SAMPLE_FLAG_SYNC) != 0) {
            flags = flags or MediaCodec.BUFFER_FLAG_KEY_FRAME
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O &&
            (extractorFlags and MediaExtractor.SAMPLE_FLAG_PARTIAL_FRAME) != 0
        ) {
            flags = flags or MediaCodec.BUFFER_FLAG_PARTIAL_FRAME
        }
        return flags
    }

    private fun MediaFormat.intOrZero(key: String): Int =
        if (containsKey(key)) getInteger(key) else 0
}
