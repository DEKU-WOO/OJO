package com.ojo.app.data.media

import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.BitmapRegionDecoder
import android.graphics.BitmapShader
import android.graphics.Canvas
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.Typeface
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import android.text.Layout
import android.text.StaticLayout
import android.text.TextPaint
import androidx.core.content.FileProvider
import coil3.SingletonImageLoader
import coil3.annotation.ExperimentalCoilApi
import com.google.zxing.BarcodeFormat
import com.google.zxing.EncodeHintType
import com.google.zxing.qrcode.QRCodeWriter
import com.google.zxing.qrcode.decoder.ErrorCorrectionLevel
import com.ojo.app.data.db.entity.PostEntity
import com.ojo.app.data.db.model.MediaType
import com.ojo.app.data.db.model.PostMediaItem
import com.ojo.app.data.db.model.RetweetedPostPayload
import com.ojo.app.data.feed.WeiboFeedParser
import com.ojo.app.diagnostics.OjoAppLogger
import com.ojo.app.ui.components.formatRelativeTime
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.io.FileOutputStream
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.roundToInt
import kotlin.math.sin

data class GeneratedLongImage(
    val file: File,
    val postId: String,
    val width: Int,
    val height: Int,
    val wasTruncated: Boolean,
    val omittedImageCount: Int = 0,
)

object LongImageShareGenerator {

    private const val CANVAS_WIDTH = 1080
    private const val MAX_CANVAS_HEIGHT = 16_000
    private const val MAX_SHARED_IMAGES = 2
    private const val MAX_SINGLE_IMAGE_HEIGHT = 2_200
    private const val TALL_CROP_FADE_HEIGHT = 180f
    private const val OMITTED_BANNER_HEIGHT = 76
    private const val OMITTED_BANNER_GAP = 16
    private const val OUTER_PADDING = 56
    private const val CONTENT_WIDTH = CANVAS_WIDTH - OUTER_PADDING * 2
    private const val REPOST_INNER_PADDING = 36
    private const val REPOST_CONTENT_WIDTH = CONTENT_WIDTH - REPOST_INNER_PADDING * 2
    private const val IMAGE_GAP = 24
    private const val AVATAR_SIZE = 96
    private const val QR_SIZE = 180
    private const val FOOTER_HEIGHT = 250

    // Light Dreamy Purple palette aligned with Blueprint Ch. 2.2
    private const val COLOR_BG = 0xFFFFF7FC.toInt()
    private const val COLOR_SURFACE_LOW = 0xFFF8ECFA.toInt()
    private const val COLOR_PRIMARY = 0xFFAF52DE.toInt()
    private const val COLOR_ON_SURFACE = 0xFF3F2A49.toInt()
    private const val COLOR_ON_SURFACE_VARIANT = 0xFF6E5778.toInt()
    private const val COLOR_DIVIDER = 0x246E5778
    private const val COLOR_PLACEHOLDER = 0xFFECD5F2.toInt()
    private const val COLOR_WHITE = 0xFFFFFFFF.toInt()
    private const val COLOR_TRANSPARENT_WHITE = 0x00FFFFFF
    private const val COLOR_WHITE_FADE_MID = 0xE6FFFFFF.toInt()
    private const val COLOR_PLAY_SCRIM = 0x66000000
    private const val COLOR_OMITTED_BANNER_BG = 0xFFF3E8FF.toInt()
    private const val COLOR_OMITTED_BANNER_TEXT = 0xFF7C3AED.toInt()

    private val shareJson = Json {
        ignoreUnknownKeys = true
        isLenient = true
    }

    private data class PreparedImage(
        val file: File,
        val targetWidth: Int,
        val targetHeight: Int,
        val isVideoCover: Boolean,
        val isTallCropped: Boolean,
    )

    suspend fun generate(
        context: Context,
        post: PostEntity,
        okHttpClient: OkHttpClient,
        fetchFullText: suspend (String) -> Result<String>,
    ): Result<GeneratedLongImage> = withContext(Dispatchers.Default) {
        val tempFiles = mutableListOf<File>()
        try {
            val tmpDir = File(context.cacheDir, "long_share_tmp").apply { mkdirs() }
            val shareDir = File(context.cacheDir, "share").apply { mkdirs() }
            // Best-effort cleanup of stale share files older than 1 hour
            val cutoff = System.currentTimeMillis() - 3_600_000L
            shareDir.listFiles()?.forEach { f ->
                if (f.lastModified() < cutoff) f.delete()
            }

            // 1) Resolve full body text (auto-fetch /statuses/extend when long text is missing)
            val fullBodyRaw = if (post.isLongText && post.longText.isNullOrBlank()) {
                fetchFullText(post.id).getOrNull()?.takeIf { it.isNotBlank() } ?: post.textPlain
            } else {
                post.longText?.takeIf { it.isNotBlank() } ?: post.textPlain
            }

            val mediaItems = runCatching {
                shareJson.decodeFromString<List<PostMediaItem>>(post.mediaJson)
            }.getOrDefault(emptyList())
            val videoItem = mediaItems.firstOrNull { it.type == MediaType.VIDEO }
            val bodyText = WeiboFeedParser.stripTrailingFullTextSuffix(fullBodyRaw, false).let {
                if (videoItem != null) WeiboFeedParser.stripTrailingVideoLinkSuffix(it) else it
            }.trim()

            // 2) Resolve retweeted post payload & full text if available
            val baseRetweet = post.retweetedJson?.takeIf { it.isNotBlank() }?.let { raw ->
                runCatching { shareJson.decodeFromString<RetweetedPostPayload>(raw) }.getOrNull()
            }
            val retweetFullText = if (baseRetweet != null) {
                val rtRaw = if (baseRetweet.isLongText && baseRetweet.longText.isNullOrBlank() && baseRetweet.id.isNotBlank()) {
                    fetchFullText(baseRetweet.id).getOrNull()?.takeIf { it.isNotBlank() } ?: baseRetweet.textPlain
                } else {
                    baseRetweet.longText?.takeIf { it.isNotBlank() } ?: baseRetweet.textPlain
                }
                val hasRtVideo = baseRetweet.media.any { it.type == MediaType.VIDEO }
                WeiboFeedParser.stripTrailingFullTextSuffix(rtRaw, false).let {
                    if (hasRtVideo) WeiboFeedParser.stripTrailingVideoLinkSuffix(it) else it
                }.trim()
            } else {
                ""
            }

            // 3) Hard-limit to at most 2 images total across main post and retweeted post.
            //    If main post has no images, take up to 2 from the retweeted post.
            val repostMediaItems = baseRetweet?.media.orEmpty()
            val totalImageCount = mediaItems.size + repostMediaItems.size
            val mainMediaToDraw = mediaItems.take(MAX_SHARED_IMAGES)
            val remainingQuota = (MAX_SHARED_IMAGES - mainMediaToDraw.size).coerceAtLeast(0)
            val repostMediaToDraw = if (remainingQuota > 0) repostMediaItems.take(remainingQuota) else emptyList()
            val omittedImageCount = (totalImageCount - MAX_SHARED_IMAGES).coerceAtLeast(0)

            // Download avatar & probe selected image bytes to temp files (OOM-safe)
            val avatarFile = downloadImageToTemp(
                context = context,
                candidates = listOf(post.authorAvatarUrl),
                okHttpClient = okHttpClient,
                tmpDir = tmpDir,
                prefix = "avatar_${post.id}",
            )?.also(tempFiles::add)

            val mainPreparedImages = prepareMediaList(
                context = context,
                mediaItems = mainMediaToDraw,
                targetWidth = CONTENT_WIDTH,
                okHttpClient = okHttpClient,
                tmpDir = tmpDir,
                prefix = "main_${post.id}",
                tempFiles = tempFiles,
            )
            val repostPreparedImages = if (baseRetweet != null && repostMediaToDraw.isNotEmpty()) {
                prepareMediaList(
                    context = context,
                    mediaItems = repostMediaToDraw,
                    targetWidth = REPOST_CONTENT_WIDTH,
                    okHttpClient = okHttpClient,
                    tmpDir = tmpDir,
                    prefix = "rt_${post.id}",
                    tempFiles = tempFiles,
                )
            } else {
                emptyList()
            }

            // 4) Build text layouts & measure exact canvas height
            val namePaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
                color = COLOR_ON_SURFACE
                textSize = 42f
                typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
            }
            val metaPaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
                color = COLOR_ON_SURFACE_VARIANT
                textSize = 30f
            }
            val bodyPaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
                color = COLOR_ON_SURFACE
                textSize = 40f
            }
            val repostAuthorPaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
                color = COLOR_PRIMARY
                textSize = 36f
                typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
            }
            val repostBodyPaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
                color = COLOR_ON_SURFACE
                textSize = 36f
            }

            val bodyLayout = if (bodyText.isNotBlank()) {
                buildStaticLayout(bodyText, bodyPaint, CONTENT_WIDTH, lineSpacingMult = 1.42f)
            } else {
                null
            }
            val repostBodyLayout = if (baseRetweet != null && retweetFullText.isNotBlank()) {
                buildStaticLayout(retweetFullText, repostBodyPaint, REPOST_CONTENT_WIDTH, lineSpacingMult = 1.40f)
            } else {
                null
            }

            var cursorY = OUTER_PADDING + AVATAR_SIZE + 36
            if (bodyLayout != null) {
                cursorY += bodyLayout.height + 34
            }

            val showOmittedBannerInRepost = omittedImageCount > 0 && repostPreparedImages.isNotEmpty()
            val showOmittedBannerInMain = omittedImageCount > 0 && !showOmittedBannerInRepost && mainPreparedImages.isNotEmpty()

            // Reserve space for main images respecting MAX_CANVAS_HEIGHT
            val maxBodyEndY = MAX_CANVAS_HEIGHT - FOOTER_HEIGHT - 36
            var wasTruncated = false
            val drawnMainImages = mutableListOf<PreparedImage>()
            for (img in mainPreparedImages) {
                if (cursorY + img.targetHeight > maxBodyEndY) {
                    val remaining = maxBodyEndY - cursorY
                    if (remaining >= 260) {
                        drawnMainImages += img.copy(targetHeight = remaining, isTallCropped = true)
                        cursorY += remaining + IMAGE_GAP
                    }
                    wasTruncated = true
                    break
                }
                drawnMainImages += img
                cursorY += img.targetHeight + IMAGE_GAP
            }
            if (drawnMainImages.isNotEmpty()) {
                cursorY -= IMAGE_GAP
                if (showOmittedBannerInMain) {
                    cursorY += OMITTED_BANNER_GAP + OMITTED_BANNER_HEIGHT
                }
                cursorY += 36
            }

            // Measure repost card
            val drawnRepostImages = mutableListOf<PreparedImage>()
            var repostCardTop = 0
            var repostCardBottom = 0
            if (baseRetweet != null && !wasTruncated) {
                repostCardTop = cursorY
                var ry = cursorY + REPOST_INNER_PADDING + 48
                if (repostBodyLayout != null) {
                    ry += 16 + repostBodyLayout.height
                }
                if (repostPreparedImages.isNotEmpty()) {
                    ry += 24
                    for (img in repostPreparedImages) {
                        if (ry + img.targetHeight + REPOST_INNER_PADDING > maxBodyEndY) {
                            wasTruncated = true
                            break
                        }
                        drawnRepostImages += img
                        ry += img.targetHeight + IMAGE_GAP
                    }
                    if (drawnRepostImages.isNotEmpty()) {
                        ry -= IMAGE_GAP
                        if (showOmittedBannerInRepost) {
                            ry += OMITTED_BANNER_GAP + OMITTED_BANNER_HEIGHT
                        }
                    }
                }
                repostCardBottom = (ry + REPOST_INNER_PADDING).coerceAtMost(maxBodyEndY)
                cursorY = repostCardBottom + 36
            }

            val totalHeight = (cursorY + FOOTER_HEIGHT).coerceIn(480, MAX_CANVAS_HEIGHT)

            // 5) Draw onto a single ARGB_8888 bitmap, decoding & recycling each image strictly one at a time
            val outputBitmap = Bitmap.createBitmap(CANVAS_WIDTH, totalHeight, Bitmap.Config.ARGB_8888)
            val canvas = Canvas(outputBitmap)
            canvas.drawColor(COLOR_BG)

            val paint = Paint(Paint.ANTI_ALIAS_FLAG)

            // Header: circular avatar + author name + verified badge + time/source
            val avatarRect = RectF(
                OUTER_PADDING.toFloat(),
                OUTER_PADDING.toFloat(),
                (OUTER_PADDING + AVATAR_SIZE).toFloat(),
                (OUTER_PADDING + AVATAR_SIZE).toFloat(),
            )
            val avatarBmp = avatarFile?.let { decodeSampledBitmap(it, AVATAR_SIZE * 2, AVATAR_SIZE * 2) }
            if (avatarBmp != null) {
                drawCircularBitmap(canvas, avatarBmp, avatarRect)
                avatarBmp.recycle()
            } else {
                paint.color = COLOR_PLACEHOLDER
                canvas.drawOval(avatarRect, paint)
                val initialPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                    color = COLOR_PRIMARY
                    textSize = 40f
                    typeface = Typeface.DEFAULT_BOLD
                    textAlign = Paint.Align.CENTER
                }
                val initial = post.authorName.firstOrNull()?.toString() ?: "微"
                canvas.drawText(
                    initial,
                    avatarRect.centerX(),
                    avatarRect.centerY() - (initialPaint.descent() + initialPaint.ascent()) / 2f,
                    initialPaint,
                )
            }

            val textStartX = OUTER_PADDING + AVATAR_SIZE + 28f
            val authorDisplay = post.authorName.ifBlank { "微博用户" }
            val maxNameWidth = CANVAS_WIDTH - textStartX - OUTER_PADDING - 56f
            val truncatedName = ellipsizeText(authorDisplay, namePaint, maxNameWidth)
            val nameBaseline = OUTER_PADDING + 42f
            canvas.drawText(truncatedName, textStartX, nameBaseline, namePaint)
            if (post.authorVerified) {
                val badgeCenterX = textStartX + namePaint.measureText(truncatedName) + 26f
                drawVerifiedBadge(canvas, badgeCenterX, nameBaseline - 14f, 18f)
            }

            val timeText = formatRelativeTime(post.createdAtMillis, post.createdAtRaw)
            val metaLine = if (post.source.isNotBlank()) "$timeText · 来自 ${post.source}" else timeText
            canvas.drawText(
                ellipsizeText(metaLine, metaPaint, CANVAS_WIDTH - textStartX - OUTER_PADDING),
                textStartX,
                OUTER_PADDING + 82f,
                metaPaint,
            )

            // Main body text
            var drawY = (OUTER_PADDING + AVATAR_SIZE + 36).toFloat()
            if (bodyLayout != null) {
                canvas.save()
                canvas.translate(OUTER_PADDING.toFloat(), drawY)
                bodyLayout.draw(canvas)
                canvas.restore()
                drawY += bodyLayout.height + 34f
            }

            // Main images (decoded one at a time & recycled immediately)
            for ((index, img) in drawnMainImages.withIndex()) {
                val dstRect = RectF(
                    OUTER_PADDING.toFloat(),
                    drawY,
                    (OUTER_PADDING + img.targetWidth).toFloat(),
                    drawY + img.targetHeight,
                )
                drawRoundedImageFile(canvas, img, dstRect, radius = 22f)
                drawY += img.targetHeight
                if (index < drawnMainImages.lastIndex) {
                    drawY += IMAGE_GAP
                }
            }
            if (drawnMainImages.isNotEmpty()) {
                if (showOmittedBannerInMain) {
                    drawY += OMITTED_BANNER_GAP
                    drawOmittedImagesBanner(
                        canvas = canvas,
                        left = OUTER_PADDING.toFloat(),
                        top = drawY,
                        width = CONTENT_WIDTH.toFloat(),
                        omittedCount = omittedImageCount,
                    )
                    drawY += OMITTED_BANNER_HEIGHT
                }
                drawY += 36f
            }

            // Repost card
            if (baseRetweet != null && repostCardBottom > repostCardTop) {
                val cardRect = RectF(
                    OUTER_PADDING.toFloat(),
                    repostCardTop.toFloat(),
                    (CANVAS_WIDTH - OUTER_PADDING).toFloat(),
                    repostCardBottom.toFloat(),
                )
                paint.color = COLOR_SURFACE_LOW
                canvas.drawRoundRect(cardRect, 24f, 24f, paint)

                val rtLeft = (OUTER_PADDING + REPOST_INNER_PADDING).toFloat()
                var ry = (repostCardTop + REPOST_INNER_PADDING).toFloat()
                val rtAuthorText = "@${baseRetweet.authorName}"
                val rtNameTrunc = ellipsizeText(rtAuthorText, repostAuthorPaint, REPOST_CONTENT_WIDTH - 48f)
                val rtBaseline = ry + 34f
                canvas.drawText(rtNameTrunc, rtLeft, rtBaseline, repostAuthorPaint)
                if (baseRetweet.authorVerified) {
                    val badgeX = rtLeft + repostAuthorPaint.measureText(rtNameTrunc) + 22f
                    drawVerifiedBadge(canvas, badgeX, rtBaseline - 12f, 15f)
                }
                ry += 48f
                if (repostBodyLayout != null) {
                    ry += 16f
                    canvas.save()
                    canvas.translate(rtLeft, ry)
                    repostBodyLayout.draw(canvas)
                    canvas.restore()
                    ry += repostBodyLayout.height
                }
                if (drawnRepostImages.isNotEmpty()) {
                    ry += 24f
                    for ((index, img) in drawnRepostImages.withIndex()) {
                        val dstRect = RectF(
                            rtLeft,
                            ry,
                            rtLeft + img.targetWidth,
                            ry + img.targetHeight,
                        )
                        drawRoundedImageFile(canvas, img, dstRect, radius = 18f)
                        ry += img.targetHeight
                        if (index < drawnRepostImages.lastIndex) {
                            ry += IMAGE_GAP
                        }
                    }
                    if (showOmittedBannerInRepost) {
                        ry += OMITTED_BANNER_GAP
                        drawOmittedImagesBanner(
                            canvas = canvas,
                            left = rtLeft,
                            top = ry,
                            width = REPOST_CONTENT_WIDTH.toFloat(),
                            omittedCount = omittedImageCount,
                        )
                    }
                }
            }

            // Subtle truncation note if canvas capped at 16000px
            val footerTop = (totalHeight - FOOTER_HEIGHT).toFloat()
            if (wasTruncated) {
                val notePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                    color = COLOR_ON_SURFACE_VARIANT
                    textSize = 26f
                    textAlign = Paint.Align.CENTER
                }
                canvas.drawText("图片较多，已按高清长图上限截取 · 扫码查看完整原微博", CANVAS_WIDTH / 2f, footerTop - 16f, notePaint)
            }

            // Footer divider + OJO brand + QR code linking to original Weibo
            paint.color = COLOR_DIVIDER
            paint.strokeWidth = 2f
            canvas.drawLine(
                OUTER_PADDING.toFloat(),
                footerTop,
                (CANVAS_WIDTH - OUTER_PADDING).toFloat(),
                footerTop,
                paint,
            )

            val brandTitlePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = COLOR_PRIMARY
                textSize = 40f
                typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
            }
            val brandSubPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = COLOR_ON_SURFACE_VARIANT
                textSize = 28f
            }
            val dateText = SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.CHINA).format(
                Date(if (post.createdAtMillis > 0L) post.createdAtMillis else System.currentTimeMillis()),
            )
            canvas.drawText("OJO · 大眼仔", OUTER_PADDING.toFloat(), footerTop + 98f, brandTitlePaint)
            canvas.drawText("生成于 $dateText", OUTER_PADDING.toFloat(), footerTop + 148f, brandSubPaint)
            if (wasTruncated) {
                canvas.drawText("超长内容已优雅截断", OUTER_PADDING.toFloat(), footerTop + 190f, brandSubPaint)
            }

            val qrUrl = "https://m.weibo.cn/detail/${post.id}"
            val qrLeft = (CANVAS_WIDTH - OUTER_PADDING - QR_SIZE).toFloat()
            val qrTop = footerTop + 26f
            val qrBitmap = createQrBitmap(qrUrl, QR_SIZE)
            if (qrBitmap != null) {
                val qrBgRect = RectF(qrLeft - 8f, qrTop - 8f, qrLeft + QR_SIZE + 8f, qrTop + QR_SIZE + 8f)
                paint.color = COLOR_WHITE
                canvas.drawRoundRect(qrBgRect, 14f, 14f, paint)
                canvas.drawBitmap(qrBitmap, qrLeft, qrTop, null)
                qrBitmap.recycle()
            }
            val qrCaptionPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = COLOR_ON_SURFACE_VARIANT
                textSize = 22f
                textAlign = Paint.Align.CENTER
            }
            canvas.drawText("扫码查看原微博", qrLeft + QR_SIZE / 2f, qrTop + QR_SIZE + 30f, qrCaptionPaint)

            // 6) Compress & persist output JPEG to cacheDir/share/
            val timestamp = SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(Date())
            val outputFile = File(shareDir, "OJO_share_${post.id}_$timestamp.jpg")
            FileOutputStream(outputFile).use { fos ->
                outputBitmap.compress(Bitmap.CompressFormat.JPEG, 92, fos)
            }
            outputBitmap.recycle()

            Result.success(
                GeneratedLongImage(
                    file = outputFile,
                    postId = post.id,
                    width = CANVAS_WIDTH,
                    height = totalHeight,
                    wasTruncated = wasTruncated,
                    omittedImageCount = omittedImageCount,
                ),
            )
        } catch (t: Throwable) {
            OjoAppLogger.e("LongImage", "生成长图失败 postId=${post.id}", t)
            Result.failure(t)
        } finally {
            tempFiles.forEach { runCatching { it.delete() } }
        }
    }

    suspend fun saveToGalleryDownloads(
        context: Context,
        image: GeneratedLongImage,
    ): Result<String> = withContext(Dispatchers.IO) {
        runCatching {
            val timestamp = SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(Date())
            val displayName = "OJO_share_${image.postId}_$timestamp.jpg"
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                val values = ContentValues().apply {
                    put(MediaStore.Downloads.DISPLAY_NAME, displayName)
                    put(MediaStore.Downloads.MIME_TYPE, "image/jpeg")
                    put(
                        MediaStore.Downloads.RELATIVE_PATH,
                        "${Environment.DIRECTORY_DOWNLOADS}/OJO/Images",
                    )
                    put(MediaStore.Downloads.IS_PENDING, 1)
                }
                val resolver = context.contentResolver
                val uri = resolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values)
                    ?: error("无法创建下载目录文件")
                resolver.openOutputStream(uri)?.use { out ->
                    image.file.inputStream().use { input -> input.copyTo(out) }
                } ?: error("无法写入图片文件")
                values.clear()
                values.put(MediaStore.Downloads.IS_PENDING, 0)
                resolver.update(uri, values, null, null)
                "Download/OJO/Images/$displayName"
            } else {
                val dir = File(
                    Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS),
                    "OJO/Images",
                ).apply { mkdirs() }
                val target = File(dir, displayName)
                image.file.copyTo(target, overwrite = true)
                "Download/OJO/Images/$displayName"
            }
        }
    }

    fun launchSystemShare(
        context: Context,
        image: GeneratedLongImage,
    ): Result<Unit> = runCatching {
        val uri = FileProvider.getUriForFile(
            context,
            "${context.packageName}.fileprovider",
            image.file,
        )
        val shareIntent = Intent(Intent.ACTION_SEND).apply {
            type = "image/jpeg"
            putExtra(Intent.EXTRA_STREAM, uri)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        val chooser = Intent.createChooser(shareIntent, "分享长图").apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        context.startActivity(chooser)
    }

    private fun prepareMediaList(
        context: Context,
        mediaItems: List<PostMediaItem>,
        targetWidth: Int,
        okHttpClient: OkHttpClient,
        tmpDir: File,
        prefix: String,
        tempFiles: MutableList<File>,
    ): List<PreparedImage> {
        val prepared = mutableListOf<PreparedImage>()
        mediaItems.forEachIndexed { idx, media ->
            val isVideo = media.type == MediaType.VIDEO
            val candidates = if (isVideo) {
                listOfNotNull(
                    media.largeUrl.takeIf { it.isNotBlank() },
                    media.bmiddleUrl.takeIf { it.isNotBlank() },
                    media.thumbnailUrl.takeIf { it.isNotBlank() },
                )
            } else {
                media.feedImageCandidates()
            }
            val file = downloadImageToTemp(
                context = context,
                candidates = candidates,
                okHttpClient = okHttpClient,
                tmpDir = tmpDir,
                prefix = "${prefix}_$idx",
            ) ?: return@forEachIndexed
            tempFiles += file

            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeFile(file.absolutePath, bounds)
            if (bounds.outWidth <= 2 || bounds.outHeight <= 2) return@forEachIndexed

            val aspect = bounds.outHeight.toFloat() / bounds.outWidth.toFloat()
            val naturalHeight = (targetWidth * aspect).roundToInt()
            val isTallCropped = !isVideo && naturalHeight > MAX_SINGLE_IMAGE_HEIGHT
            val targetHeight = if (isVideo) {
                naturalHeight.coerceIn(220, 680)
            } else {
                naturalHeight.coerceIn(220, MAX_SINGLE_IMAGE_HEIGHT)
            }
            prepared += PreparedImage(
                file = file,
                targetWidth = targetWidth,
                targetHeight = targetHeight,
                isVideoCover = isVideo,
                isTallCropped = isTallCropped,
            )
        }
        return prepared
    }

    @OptIn(ExperimentalCoilApi::class)
    private fun downloadImageToTemp(
        context: Context,
        candidates: List<String>,
        okHttpClient: OkHttpClient,
        tmpDir: File,
        prefix: String,
    ): File? {
        val diskCache = runCatching { SingletonImageLoader.get(context).diskCache }.getOrNull()
        for (url in candidates) {
            if (url.isBlank()) continue
            val outFile = File(tmpDir, "${prefix}_${url.hashCode()}.bin")
            // 1) Try Coil disk cache first
            val fromCache = runCatching {
                diskCache?.openSnapshot(url)?.use { snapshot ->
                    snapshot.data.toFile().copyTo(outFile, overwrite = true)
                    outFile.length() > 100L
                } ?: false
            }.getOrDefault(false)
            if (fromCache) return outFile

            // 2) Fallback to OkHttp with sinaimg Referer header
            val downloaded = runCatching {
                val request = Request.Builder()
                    .url(url)
                    .get()
                    .header("Referer", "https://weibo.com/")
                    .header("User-Agent", "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36")
                    .build()
                okHttpClient.newCall(request).execute().use { resp ->
                    if (!resp.isSuccessful) return@use false
                    val body = resp.body ?: return@use false
                    FileOutputStream(outFile).use { fos ->
                        body.byteStream().use { input -> input.copyTo(fos) }
                    }
                    outFile.length() > 100L
                }
            }.getOrDefault(false)
            if (downloaded) return outFile
            runCatching { outFile.delete() }
        }
        return null
    }

    private fun decodeSampledBitmap(
        file: File,
        reqWidth: Int,
        @Suppress("UNUSED_PARAMETER")
        reqHeight: Int,
    ): Bitmap? {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(file.absolutePath, bounds)
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null

        // Only downsample when the source width is at least 2x the target draw width
        // to keep text and fine details crisp inside the 1080px share canvas.
        var inSampleSize = 1
        while (bounds.outWidth / (inSampleSize * 2) >= reqWidth) {
            inSampleSize *= 2
        }
        val opts = BitmapFactory.Options().apply {
            this.inSampleSize = inSampleSize
            inPreferredConfig = Bitmap.Config.ARGB_8888
        }
        return runCatching { BitmapFactory.decodeFile(file.absolutePath, opts) }.getOrNull()
    }

    @Suppress("DEPRECATION")
    private fun decodeTopRegionBitmap(
        file: File,
        targetWidth: Int,
        targetHeight: Int,
    ): Bitmap? {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(file.absolutePath, bounds)
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null

        val dstRatio = targetHeight.toFloat() / targetWidth.toFloat()
        val cropHeightPx = (bounds.outWidth * dstRatio).roundToInt().coerceIn(1, bounds.outHeight)
        var inSampleSize = 1
        while (bounds.outWidth / (inSampleSize * 2) >= targetWidth) {
            inSampleSize *= 2
        }
        val opts = BitmapFactory.Options().apply {
            this.inSampleSize = inSampleSize
            inPreferredConfig = Bitmap.Config.ARGB_8888
        }
        val regionBmp = runCatching {
            val decoder = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                BitmapRegionDecoder.newInstance(file.absolutePath)
            } else {
                BitmapRegionDecoder.newInstance(file.absolutePath, false)
            }
            try {
                decoder.decodeRegion(Rect(0, 0, bounds.outWidth, cropHeightPx), opts)
            } finally {
                decoder.recycle()
            }
        }.getOrNull()
        return regionBmp ?: decodeSampledBitmap(file, targetWidth, targetHeight)
    }

    private fun drawRoundedImageFile(
        canvas: Canvas,
        item: PreparedImage,
        dstRect: RectF,
        radius: Float,
    ) {
        val bmp = if (item.isTallCropped) {
            decodeTopRegionBitmap(item.file, item.targetWidth, item.targetHeight)
        } else {
            decodeSampledBitmap(item.file, item.targetWidth, item.targetHeight)
        } ?: return
        try {
            val clipPath = Path().apply { addRoundRect(dstRect, radius, radius, Path.Direction.CW) }
            canvas.save()
            canvas.clipPath(clipPath)

            val dstRatio = dstRect.width() / dstRect.height()
            val srcRatio = bmp.width.toFloat() / bmp.height.toFloat()
            val srcRect = if (item.isTallCropped) {
                // Anchor strictly to the top edge for tall image excerpts.
                val cropH = (bmp.width / dstRatio).roundToInt().coerceIn(1, bmp.height)
                Rect(0, 0, bmp.width, cropH)
            } else if (srcRatio > dstRatio) {
                val cropW = bmp.height * dstRatio
                val left = ((bmp.width - cropW) / 2f).roundToInt()
                Rect(left, 0, (left + cropW).roundToInt(), bmp.height)
            } else {
                val cropH = bmp.width / dstRatio
                val top = ((bmp.height - cropH) / 2f).roundToInt()
                Rect(0, top, bmp.width, (top + cropH).roundToInt())
            }
            val bitmapPaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG or Paint.DITHER_FLAG)
            canvas.drawBitmap(bmp, srcRect, dstRect, bitmapPaint)

            if (item.isTallCropped) {
                val fadeTop = (dstRect.bottom - TALL_CROP_FADE_HEIGHT).coerceAtLeast(dstRect.top)
                val fadePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                    shader = LinearGradient(
                        0f,
                        fadeTop,
                        0f,
                        dstRect.bottom,
                        intArrayOf(COLOR_TRANSPARENT_WHITE, COLOR_WHITE_FADE_MID, COLOR_WHITE),
                        floatArrayOf(0f, 0.58f, 1f),
                        Shader.TileMode.CLAMP,
                    )
                }
                canvas.drawRect(dstRect.left, fadeTop, dstRect.right, dstRect.bottom, fadePaint)
                val excerptPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                    color = COLOR_ON_SURFACE_VARIANT
                    textSize = 24f
                    textAlign = Paint.Align.CENTER
                    typeface = Typeface.create(Typeface.DEFAULT, Typeface.NORMAL)
                }
                canvas.drawText(
                    "超长图片已节选",
                    dstRect.centerX(),
                    dstRect.bottom - 26f,
                    excerptPaint,
                )
            }

            if (item.isVideoCover) {
                val scrimPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = COLOR_PLAY_SCRIM }
                val cx = dstRect.centerX()
                val cy = dstRect.centerY()
                canvas.drawCircle(cx, cy, 56f, scrimPaint)
                val triPath = Path().apply {
                    moveTo(cx - 16f, cy - 26f)
                    lineTo(cx + 28f, cy)
                    lineTo(cx - 16f, cy + 26f)
                    close()
                }
                val triPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = COLOR_WHITE }
                canvas.drawPath(triPath, triPaint)
            }
            canvas.restore()
        } finally {
            bmp.recycle()
        }
    }

    private fun drawOmittedImagesBanner(
        canvas: Canvas,
        left: Float,
        top: Float,
        width: Float,
        omittedCount: Int,
    ) {
        val bannerRect = RectF(left, top, left + width, top + OMITTED_BANNER_HEIGHT)
        val bgPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = COLOR_OMITTED_BANNER_BG
        }
        canvas.drawRoundRect(bannerRect, 18f, 18f, bgPaint)

        val textPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = COLOR_OMITTED_BANNER_TEXT
            textSize = 28f
            typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
            textAlign = Paint.Align.CENTER
        }
        val text = "还有 $omittedCount 张图片未展示 · 扫码查看原微博"
        val baseline = bannerRect.centerY() - (textPaint.descent() + textPaint.ascent()) / 2f
        canvas.drawText(text, bannerRect.centerX(), baseline, textPaint)
    }

    private fun drawCircularBitmap(canvas: Canvas, bitmap: Bitmap, dstRect: RectF) {
        val shader = BitmapShader(bitmap, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP)
        val matrix = android.graphics.Matrix()
        val scale = maxOf(dstRect.width() / bitmap.width.toFloat(), dstRect.height() / bitmap.height.toFloat())
        val dx = (dstRect.width() - bitmap.width * scale) / 2f + dstRect.left
        val dy = (dstRect.height() - bitmap.height * scale) / 2f + dstRect.top
        matrix.setScale(scale, scale)
        matrix.postTranslate(dx, dy)
        shader.setLocalMatrix(matrix)
        val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply { this.shader = shader }
        canvas.drawOval(dstRect, paint)
    }

    private fun drawVerifiedBadge(canvas: Canvas, cx: Float, cy: Float, maxRadius: Float) {
        val lobes = 8
        val baseRadius = maxRadius * 0.95f
        val waveAmp = maxRadius * 0.05f
        val steps = 96
        val path = Path().apply {
            for (i in 0..steps) {
                val theta = (2.0 * PI * i) / steps
                val r = baseRadius + waveAmp * cos(lobes * theta).toFloat()
                val x = cx + r * cos(theta).toFloat()
                val y = cy + r * sin(theta).toFloat()
                if (i == 0) moveTo(x, y) else lineTo(x, y)
            }
            close()
        }
        canvas.drawPath(path, Paint(Paint.ANTI_ALIAS_FLAG).apply { color = COLOR_PRIMARY })
        val vPath = Path().apply {
            moveTo(cx - maxRadius * 0.34f, cy - maxRadius * 0.22f)
            lineTo(cx, cy + maxRadius * 0.34f)
            lineTo(cx + maxRadius * 0.34f, cy - maxRadius * 0.22f)
        }
        canvas.drawPath(
            vPath,
            Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = COLOR_WHITE
                style = Paint.Style.STROKE
                strokeWidth = maxRadius * 0.34f
                strokeCap = Paint.Cap.ROUND
                strokeJoin = Paint.Join.ROUND
            },
        )
    }

    private fun createQrBitmap(content: String, sizePx: Int): Bitmap? = runCatching {
        val hints = mapOf(
            EncodeHintType.CHARACTER_SET to "UTF-8",
            EncodeHintType.ERROR_CORRECTION to ErrorCorrectionLevel.M,
            EncodeHintType.MARGIN to 1,
        )
        val matrix = QRCodeWriter().encode(content, BarcodeFormat.QR_CODE, sizePx, sizePx, hints)
        val pixels = IntArray(sizePx * sizePx)
        for (y in 0 until sizePx) {
            val offset = y * sizePx
            for (x in 0 until sizePx) {
                pixels[offset + x] = if (matrix.get(x, y)) COLOR_ON_SURFACE else COLOR_WHITE
            }
        }
        Bitmap.createBitmap(sizePx, sizePx, Bitmap.Config.ARGB_8888).apply {
            setPixels(pixels, 0, sizePx, 0, 0, sizePx, sizePx)
        }
    }.getOrNull()

    private fun buildStaticLayout(
        text: CharSequence,
        paint: TextPaint,
        width: Int,
        lineSpacingMult: Float,
    ): StaticLayout = StaticLayout.Builder.obtain(text, 0, text.length, paint, width.coerceAtLeast(100))
        .setAlignment(Layout.Alignment.ALIGN_NORMAL)
        .setLineSpacing(0f, lineSpacingMult)
        .setIncludePad(false)
        .build()

    private fun ellipsizeText(text: String, paint: TextPaint, maxWidth: Float): String {
        if (paint.measureText(text) <= maxWidth) return text
        var end = text.length
        while (end > 0 && paint.measureText(text.substring(0, end) + "…") > maxWidth) {
            end--
        }
        return if (end > 0) text.substring(0, end) + "…" else "…"
    }
}
