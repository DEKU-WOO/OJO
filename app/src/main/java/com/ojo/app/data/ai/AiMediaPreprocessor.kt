package com.ojo.app.data.ai

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.Typeface
import android.net.Uri
import androidx.core.content.FileProvider
import coil3.SingletonImageLoader
import coil3.network.NetworkHeaders
import coil3.network.httpHeaders
import coil3.request.ImageRequest
import coil3.request.SuccessResult
import coil3.request.allowHardware
import coil3.request.allowRgb565
import coil3.toBitmap
import com.ojo.app.data.db.model.MediaType
import com.ojo.app.data.db.model.PostMediaItem
import com.ojo.app.data.db.model.nonVideoImageUrl
import com.ojo.app.data.db.model.upgradeSinaImageToLarge
import com.ojo.app.data.db.model.upgradeSinaImageToMw1024
import com.ojo.app.data.network.WeiboHttpClient
import com.ojo.app.diagnostics.OjoAppLogger
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream
import kotlin.math.ceil
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

data class AiPreparedMedia(
    val file: File,
    val contentUri: Uri,
    val isCollage: Boolean,
    val imageCount: Int,
    val usedVideoCover: Boolean = false,
    val usedGifFrame: Boolean = false,
    val wasCompressedLongOrSingle: Boolean = false,
)

/**
 * Shared multimedia preprocessing pipeline for BOTH System AI (XiaoAI) and future Custom API mode.
 *
 * - Runs on [Dispatchers.Default], reusing Coil 3's [SingletonImageLoader] with `allowHardware(false)`
 *   and Weibo `Referer` headers so software `Canvas` drawing never crashes on `HARDWARE` bitmaps.
 * - 2–9 images: stitched into a single `ARGB_8888` grid (2 images: 1x2 or 2x1 by aspect ratio;
 *   3–4 images: 2x2; 5–9 images: 3x3) with light dividers (5px) and high-contrast top-left index badges (1..9),
 *   long edge capped at `<= 1536px`, saved as JPEG 82% into `cacheDir/ai_share/`.
 * - Fullscreen single image / ultra-long image (height > 3 * width): skip collage, cap long edge `<= 1536px`, JPEG 80%.
 * - Video posts: NEVER upload video stream or link; extract video cover image only.
 * - GIFs: extract static thumbnail / first frame bitmap.
 */
object AiMediaPreprocessor {
    const val AI_SHARE_DIR_NAME = "ai_share"
    private const val TAG = "AI"

    private const val MAX_LONG_EDGE_PX = 1536
    private const val COLLAGE_DIVIDER_PX = 5
    private const val COLLAGE_JPEG_QUALITY = 82
    private const val SINGLE_JPEG_QUALITY = 80
    private const val MAX_COLLAGE_IMAGES = 9

    private const val COLOR_DIVIDER_BG = 0xFFF3EEF8.toInt()
    private const val COLOR_PLACEHOLDER_TILE = 0xFFE9E0F2.toInt()
    private const val COLOR_BADGE_BG = 0xD92B1B3D.toInt()
    private const val COLOR_BADGE_BORDER = 0x66D4B8FF
    private const val COLOR_BADGE_TEXT = Color.WHITE

    private const val STALE_MAX_AGE_MILLIS = 60L * 60L * 1000L

    fun aiShareDir(context: Context): File =
        File(context.applicationContext.cacheDir, AI_SHARE_DIR_NAME).apply {
            if (!exists()) mkdirs()
        }

    fun cleanStaleFiles(context: Context, maxAgeMillis: Long = STALE_MAX_AGE_MILLIS): Int {
        val dir = File(context.applicationContext.cacheDir, AI_SHARE_DIR_NAME)
        if (!dir.exists() || !dir.isDirectory) return 0
        val cutoff = System.currentTimeMillis() - maxAgeMillis
        var removed = 0
        dir.listFiles()?.forEach { file ->
            if (file.isFile && file.lastModified() <= cutoff) {
                if (runCatching { file.delete() }.getOrDefault(false)) {
                    removed++
                }
            }
        }
        return removed
    }

    /**
     * Preprocesses post media or a single fullscreen viewer image into a local JPEG inside
     * `cacheDir/ai_share/` and exposes a `FileProvider` `content://` URI.
     *
     * Returns `null` when there is no usable visual media or all downloads fail.
     */
    suspend fun prepare(
        context: Context,
        mediaItems: List<PostMediaItem>,
        forceSingleMedia: Boolean = false,
    ): AiPreparedMedia? = withContext(Dispatchers.Default) {
        if (mediaItems.isEmpty()) return@withContext null

        val appContext = context.applicationContext
        val startMs = System.currentTimeMillis()

        // Best-effort opportunistic sweep of old files in ai_share/
        runCatching { cleanStaleFiles(appContext) }

        val imageCandidates = mediaItems.filter { it.type != MediaType.VIDEO }
        val videoItem = mediaItems.firstOrNull { it.type == MediaType.VIDEO }

        val targetItems = when {
            forceSingleMedia -> listOf(mediaItems.first())
            imageCandidates.isNotEmpty() -> imageCandidates.take(MAX_COLLAGE_IMAGES)
            videoItem != null -> listOf(videoItem)
            else -> emptyList()
        }
        if (targetItems.isEmpty()) return@withContext null

        val imageLoader = SingletonImageLoader.get(appContext)

        // Single-item branch (single image, ultra-long image, GIF frame, video cover, or fullscreen viewer)
        if (targetItems.size == 1) {
            val single = targetItems.first()
            val isVideo = single.type == MediaType.VIDEO
            val isGif = single.type == MediaType.GIF
            val urls = buildCandidateUrls(
                item = single,
                preferHighRes = forceSingleMedia || single.isUltraLongImage,
            )
            if (urls.isEmpty()) {
                OjoAppLogger.w(TAG, "预处理单图失败: 无可用图片 URL (type=${single.type})")
                return@withContext null
            }

            val loaded = loadSoftwareBitmap(
                context = appContext,
                imageLoader = imageLoader,
                candidateUrls = urls,
                maxEdgePx = MAX_LONG_EDGE_PX,
            ) ?: run {
                OjoAppLogger.w(TAG, "预处理单图失败: Coil 加载为空 (type=${single.type})")
                return@withContext null
            }

            val finalBitmap = scaleDownIfNeeded(loaded, MAX_LONG_EDGE_PX)
            val outFile = writeJpegToAiShare(
                context = appContext,
                bitmap = finalBitmap,
                quality = SINGLE_JPEG_QUALITY,
                prefix = if (isVideo) "ojo_ai_cover" else "ojo_ai_single",
            )
            if (finalBitmap !== loaded && !loaded.isRecycled) loaded.recycle()
            if (!finalBitmap.isRecycled) finalBitmap.recycle()

            if (outFile == null) return@withContext null
            val uri = buildFileProviderUri(appContext, outFile) ?: return@withContext null
            OjoAppLogger.i(
                TAG,
                "预处理完成(单图): type=${single.type}, videoCover=$isVideo, gifFrame=$isGif, size=${outFile.length() / 1024}KB, 耗时=${System.currentTimeMillis() - startMs}ms",
            )
            return@withContext AiPreparedMedia(
                file = outFile,
                contentUri = uri,
                isCollage = false,
                imageCount = 1,
                usedVideoCover = isVideo,
                usedGifFrame = isGif,
                wasCompressedLongOrSingle = true,
            )
        }

        // 2–9 image collage branch
        val loadedBitmaps = ArrayList<Bitmap>(targetItems.size)
        var anyGif = false
        try {
            val perTileDecodeMax = when (targetItems.size) {
                2 -> 960
                in 3..4 -> 768
                else -> 560
            }
            targetItems.forEach { item ->
                if (item.type == MediaType.GIF) anyGif = true
                val urls = buildCandidateUrls(item = item, preferHighRes = false)
                val bmp = if (urls.isNotEmpty()) {
                    loadSoftwareBitmap(
                        context = appContext,
                        imageLoader = imageLoader,
                        candidateUrls = urls,
                        maxEdgePx = perTileDecodeMax,
                    )
                } else {
                    null
                }
                if (bmp != null) {
                    loadedBitmaps.add(bmp)
                }
            }

            if (loadedBitmaps.isEmpty()) {
                OjoAppLogger.w(TAG, "拼图失败: 全部图片加载失败")
                return@withContext null
            }

            if (loadedBitmaps.size == 1) {
                val singleBmp = scaleDownIfNeeded(loadedBitmaps.first(), MAX_LONG_EDGE_PX)
                val outFile = writeJpegToAiShare(
                    context = appContext,
                    bitmap = singleBmp,
                    quality = SINGLE_JPEG_QUALITY,
                    prefix = "ojo_ai_single",
                )
                if (singleBmp !== loadedBitmaps.first() && !singleBmp.isRecycled) {
                    singleBmp.recycle()
                }
                if (outFile == null) return@withContext null
                val uri = buildFileProviderUri(appContext, outFile) ?: return@withContext null
                return@withContext AiPreparedMedia(
                    file = outFile,
                    contentUri = uri,
                    isCollage = false,
                    imageCount = 1,
                    usedGifFrame = anyGif,
                    wasCompressedLongOrSingle = true,
                )
            }

            val collage = renderGridCollage(loadedBitmaps)
            val finalCollage = scaleDownIfNeeded(collage, MAX_LONG_EDGE_PX)
            val outFile = writeJpegToAiShare(
                context = appContext,
                bitmap = finalCollage,
                quality = COLLAGE_JPEG_QUALITY,
                prefix = "ojo_ai_grid_${loadedBitmaps.size}",
            )
            if (finalCollage !== collage && !collage.isRecycled) collage.recycle()
            if (!finalCollage.isRecycled) finalCollage.recycle()

            if (outFile == null) return@withContext null
            val uri = buildFileProviderUri(appContext, outFile) ?: return@withContext null
            OjoAppLogger.i(
                TAG,
                "后台拼图完成: 张数=${loadedBitmaps.size}, 尺寸=${outFile.length() / 1024}KB, 耗时=${System.currentTimeMillis() - startMs}ms",
            )
            AiPreparedMedia(
                file = outFile,
                contentUri = uri,
                isCollage = true,
                imageCount = loadedBitmaps.size,
                usedGifFrame = anyGif,
            )
        } finally {
            loadedBitmaps.forEach { bmp ->
                if (!bmp.isRecycled) bmp.recycle()
            }
        }
    }

    private fun buildCandidateUrls(
        item: PostMediaItem,
        preferHighRes: Boolean,
    ): List<String> = buildList {
        fun addUnique(raw: String) {
            val safe = nonVideoImageUrl(raw)
            if (safe.isNotBlank() && safe !in this) add(safe)
        }

        if (preferHighRes) {
            val base = nonVideoImageUrl(item.largeUrl)
                .ifBlank { nonVideoImageUrl(item.bmiddleUrl) }
                .ifBlank { nonVideoImageUrl(item.thumbnailUrl) }
            addUnique(item.largeUrl)
            addUnique(upgradeSinaImageToLarge(base))
            addUnique(upgradeSinaImageToMw1024(base))
            addUnique(item.bmiddleUrl)
            addUnique(item.fallbackBmiddleUrl)
            addUnique(item.thumbnailUrl)
        } else {
            // Prefer cached bmiddle/mw1024 for ultra-fast collage rendering
            addUnique(item.bmiddleUrl)
            addUnique(item.fallbackBmiddleUrl)
            addUnique(upgradeSinaImageToMw1024(item.bmiddleUrl))
            addUnique(item.thumbnailUrl)
            addUnique(item.largeUrl)
        }
    }

    private suspend fun loadSoftwareBitmap(
        context: Context,
        imageLoader: coil3.ImageLoader,
        candidateUrls: List<String>,
        maxEdgePx: Int,
    ): Bitmap? {
        val headers = NetworkHeaders.Builder()
            .set("Referer", WeiboHttpClient.MOBILE_ORIGIN_REFERER)
            .set("User-Agent", WeiboHttpClient.MOBILE_USER_AGENT)
            .build()

        for (url in candidateUrls) {
            val request = ImageRequest.Builder(context)
                .data(url)
                .httpHeaders(headers)
                .size(maxEdgePx)
                .allowHardware(false)
                .allowRgb565(false)
                .build()

            val result = runCatching { imageLoader.execute(request) }.getOrNull()
            if (result is SuccessResult) {
                val bmp = runCatching { result.image.toBitmap() }.getOrNull() ?: continue
                if (bmp.width <= 2 || bmp.height <= 2) {
                    continue
                }
                return ensureSoftwareArgb8888(bmp)
            }
        }
        return null
    }

    private fun ensureSoftwareArgb8888(source: Bitmap): Bitmap {
        val isHardware = source.config == Bitmap.Config.HARDWARE
        if (!isHardware && source.config == Bitmap.Config.ARGB_8888) {
            return source.copy(Bitmap.Config.ARGB_8888, false)
        }
        return source.copy(Bitmap.Config.ARGB_8888, false)
    }

    private fun renderGridCollage(bitmaps: List<Bitmap>): Bitmap {
        val count = bitmaps.size
        val (cols, rows) = when (count) {
            2 -> {
                val avgRatio = bitmaps.map { it.width.toFloat() / max(1, it.height).toFloat() }
                    .average()
                // Landscape pair stacks top-bottom (2 rows x 1 col); portrait/square goes side-by-side (1 row x 2 cols)
                if (avgRatio >= 1.15) 1 to 2 else 2 to 1
            }
            in 3..4 -> 2 to 2
            else -> 3 to ceil(count / 3.0).toInt().coerceAtMost(3)
        }

        val canvasWidth: Int
        val canvasHeight: Int
        if (count == 2) {
            if (cols == 1 && rows == 2) {
                // 2x1 vertical stack
                canvasWidth = 1080
                canvasHeight = 1440
            } else {
                // 1x2 horizontal split
                canvasWidth = 1440
                canvasHeight = 1080
            }
        } else if (rows == 2 && cols == 2) {
            canvasWidth = MAX_LONG_EDGE_PX
            canvasHeight = MAX_LONG_EDGE_PX
        } else {
            canvasWidth = MAX_LONG_EDGE_PX
            val cellApprox = (MAX_LONG_EDGE_PX - COLLAGE_DIVIDER_PX * (cols + 1)) / cols
            canvasHeight = (cellApprox * rows + COLLAGE_DIVIDER_PX * (rows + 1))
                .coerceAtMost(MAX_LONG_EDGE_PX)
        }

        val out = Bitmap.createBitmap(canvasWidth, canvasHeight, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(out)
        canvas.drawColor(COLOR_DIVIDER_BG)

        val cellW = (canvasWidth - COLLAGE_DIVIDER_PX * (cols + 1)).toFloat() / cols.toFloat()
        val cellH = (canvasHeight - COLLAGE_DIVIDER_PX * (rows + 1)).toFloat() / rows.toFloat()

        val tilePaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
        val placeholderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = COLOR_PLACEHOLDER_TILE
        }
        val badgeBgPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = COLOR_BADGE_BG
            style = Paint.Style.FILL
        }
        val badgeBorderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = COLOR_BADGE_BORDER
            style = Paint.Style.STROKE
            strokeWidth = 2f
        }
        val badgeTextSize = when {
            count <= 2 -> 42f
            count <= 4 -> 38f
            else -> 32f
        }
        val badgeTextPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = COLOR_BADGE_TEXT
            textSize = badgeTextSize
            typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
            textAlign = Paint.Align.CENTER
        }
        val badgeSize = badgeTextSize * 1.48f
        val badgeMargin = (min(cellW, cellH) * 0.045f).coerceIn(12f, 22f)
        val badgeCorner = badgeSize * 0.30f

        for (index in 0 until count) {
            val row = index / cols
            val col = index % cols
            val left = COLLAGE_DIVIDER_PX + col * (cellW + COLLAGE_DIVIDER_PX)
            val top = COLLAGE_DIVIDER_PX + row * (cellH + COLLAGE_DIVIDER_PX)
            val dstRect = RectF(left, top, left + cellW, top + cellH)

            val bmp = bitmaps[index]
            if (!bmp.isRecycled && bmp.width > 0 && bmp.height > 0) {
                val srcRect = computeCenterCropRect(bmp.width, bmp.height, cellW, cellH)
                canvas.drawBitmap(bmp, srcRect, dstRect, tilePaint)
            } else {
                canvas.drawRect(dstRect, placeholderPaint)
            }

            // Draw high-contrast rounded index badge (1..9) at top-left corner of each tile
            val badgeRect = RectF(
                left + badgeMargin,
                top + badgeMargin,
                left + badgeMargin + badgeSize,
                top + badgeMargin + badgeSize,
            )
            canvas.drawRoundRect(badgeRect, badgeCorner, badgeCorner, badgeBgPaint)
            canvas.drawRoundRect(badgeRect, badgeCorner, badgeCorner, badgeBorderPaint)

            val label = (index + 1).toString()
            val fontMetrics = badgeTextPaint.fontMetrics
            val textBaseline = badgeRect.centerY() - (fontMetrics.ascent + fontMetrics.descent) / 2f
            canvas.drawText(label, badgeRect.centerX(), textBaseline, badgeTextPaint)
        }

        return out
    }

    private fun computeCenterCropRect(
        srcW: Int,
        srcH: Int,
        dstW: Float,
        dstH: Float,
    ): Rect {
        val srcRatio = srcW.toFloat() / srcH.toFloat()
        val dstRatio = dstW / dstH
        return if (srcRatio > dstRatio) {
            val cropW = (srcH * dstRatio).roundToInt().coerceIn(1, srcW)
            val left = (srcW - cropW) / 2
            Rect(left, 0, left + cropW, srcH)
        } else {
            val cropH = (srcW / dstRatio).roundToInt().coerceIn(1, srcH)
            val top = (srcH - cropH) / 2
            Rect(0, top, srcW, top + cropH)
        }
    }

    private fun scaleDownIfNeeded(source: Bitmap, maxEdgePx: Int): Bitmap {
        val w = source.width
        val h = source.height
        val longest = max(w, h)
        if (longest <= maxEdgePx || longest <= 0) return source

        val scale = maxEdgePx.toFloat() / longest.toFloat()
        val targetW = (w * scale).roundToInt().coerceAtLeast(1)
        val targetH = (h * scale).roundToInt().coerceAtLeast(1)
        return Bitmap.createScaledBitmap(source, targetW, targetH, true)
    }

    private fun writeJpegToAiShare(
        context: Context,
        bitmap: Bitmap,
        quality: Int,
        prefix: String,
    ): File? = runCatching {
        val dir = aiShareDir(context)
        val outFile = File(dir, "${prefix}_${System.currentTimeMillis()}.jpg")
        FileOutputStream(outFile).use { fos ->
            bitmap.compress(Bitmap.CompressFormat.JPEG, quality, fos)
            fos.flush()
        }
        outFile
    }.onFailure { err ->
        OjoAppLogger.w(TAG, "写入 AI 临时图片失败: ${err.message}")
    }.getOrNull()

    private fun buildFileProviderUri(context: Context, file: File): Uri? =
        runCatching {
            FileProvider.getUriForFile(
                context,
                "${context.packageName}.fileprovider",
                file,
            )
        }.onFailure { err ->
            OjoAppLogger.w(TAG, "生成 AI FileProvider Uri 失败: ${err.message}")
        }.getOrNull()
}
