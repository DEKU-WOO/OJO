package com.ojo.app.data.ai

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Rect
import android.graphics.drawable.AdaptiveIconDrawable
import android.graphics.drawable.Drawable
import android.os.Build
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import com.ojo.app.diagnostics.OjoAppLogger
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference
import kotlin.math.max
import kotlin.math.roundToInt

/**
 * Asynchronously loads and trims Xiaomi XiaoAI's native launcher/component icon
 * onto a transparent background (stripping any white AdaptiveIconDrawable background layer).
 */
object XiaoAiIconLoader {
    private const val TAG = "AI"
    private const val ALPHA_THRESHOLD = 16
    private const val RENDER_RAW_SIZE_PX = 192
    private const val OUTPUT_SIZE_PX = 128

    private val cachedIcon = AtomicReference<ImageBitmap?>(null)
    private val attemptedAndMissing = AtomicBoolean(false)

    suspend fun loadIcon(context: Context): ImageBitmap? {
        cachedIcon.get()?.let { return it }
        if (attemptedAndMissing.get()) return null

        return withContext(Dispatchers.Default) {
            cachedIcon.get()?.let { return@withContext it }

            val appContext = context.applicationContext
            val pm = appContext.packageManager
            val drawable = runCatching {
                val info = XiaoAiDispatcher.resolvePreferredResolveInfo(appContext)
                info?.loadIcon(pm)
            }.getOrNull() ?: runCatching {
                pm.getApplicationIcon(XiaoAiDispatcher.PKG_VOICE_ASSIST)
            }.getOrNull()

            if (drawable == null) {
                attemptedAndMissing.set(true)
                return@withContext null
            }

            val bitmap = runCatching {
                renderTransparentTrimmedBitmap(drawable)
            }.onFailure { err ->
                OjoAppLogger.w(TAG, "渲染小爱去白底图标失败: ${err.message}")
            }.getOrNull()

            if (bitmap == null) {
                attemptedAndMissing.set(true)
                return@withContext null
            }

            val imageBitmap = bitmap.asImageBitmap()
            cachedIcon.set(imageBitmap)
            imageBitmap
        }
    }

    private fun renderTransparentTrimmedBitmap(drawable: Drawable): Bitmap? {
        val layerDrawable: Drawable = if (
            Build.VERSION.SDK_INT >= Build.VERSION_CODES.O &&
            drawable is AdaptiveIconDrawable
        ) {
            drawable.foreground ?: return null
        } else {
            drawable
        }

        val rawBitmap = Bitmap.createBitmap(
            RENDER_RAW_SIZE_PX,
            RENDER_RAW_SIZE_PX,
            Bitmap.Config.ARGB_8888,
        )
        val rawCanvas = Canvas(rawBitmap)
        layerDrawable.setBounds(0, 0, RENDER_RAW_SIZE_PX, RENDER_RAW_SIZE_PX)
        layerDrawable.draw(rawCanvas)

        val bounds = findOpaqueBoundingRect(rawBitmap)
        if (bounds == null) {
            rawBitmap.recycle()
            return null
        }

        val cropW = bounds.width().coerceAtLeast(1)
        val cropH = bounds.height().coerceAtLeast(1)
        val cropped = Bitmap.createBitmap(rawBitmap, bounds.left, bounds.top, cropW, cropH)
        if (cropped !== rawBitmap) {
            rawBitmap.recycle()
        }

        val outBitmap = Bitmap.createBitmap(
            OUTPUT_SIZE_PX,
            OUTPUT_SIZE_PX,
            Bitmap.Config.ARGB_8888,
        )
        val outCanvas = Canvas(outBitmap)

        // Fit centered with a subtle 6% breathing margin so edges never clip
        val targetMax = OUTPUT_SIZE_PX * 0.88f
        val scale = targetMax / max(cropW, cropH).toFloat()
        val drawW = (cropW * scale).roundToInt().coerceAtLeast(1)
        val drawH = (cropH * scale).roundToInt().coerceAtLeast(1)
        val left = (OUTPUT_SIZE_PX - drawW) / 2
        val top = (OUTPUT_SIZE_PX - drawH) / 2

        val scaled = if (drawW != cropW || drawH != cropH) {
            Bitmap.createScaledBitmap(cropped, drawW, drawH, true).also {
                if (it !== cropped) cropped.recycle()
            }
        } else {
            cropped
        }
        outCanvas.drawBitmap(scaled, left.toFloat(), top.toFloat(), null)
        if (scaled !== outBitmap) {
            scaled.recycle()
        }
        return outBitmap
    }

    private fun findOpaqueBoundingRect(bitmap: Bitmap): Rect? {
        val width = bitmap.width
        val height = bitmap.height
        val pixels = IntArray(width * height)
        bitmap.getPixels(pixels, 0, width, 0, 0, width, height)

        var minX = width
        var minY = height
        var maxX = -1
        var maxY = -1

        for (y in 0 until height) {
            val rowOffset = y * width
            for (x in 0 until width) {
                val alpha = (pixels[rowOffset + x] ushr 24) and 0xFF
                if (alpha > ALPHA_THRESHOLD) {
                    if (x < minX) minX = x
                    if (x > maxX) maxX = x
                    if (y < minY) minY = y
                    if (y > maxY) maxY = y
                }
            }
        }

        if (maxX < minX || maxY < minY) return null
        return Rect(minX, minY, maxX + 1, maxY + 1)
    }
}
