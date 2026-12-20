package com.ojo.app.data.ai

import android.app.Activity
import android.content.ActivityNotFoundException
import android.content.ClipData
import android.content.ClipboardManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ResolveInfo
import android.net.Uri
import android.os.Build
import com.ojo.app.diagnostics.OjoAppLogger
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * Minimal extension point for system-level AI assistants.
 * Phase 4A intentionally registers ONLY [XiaoAiDispatcher] for Xiaomi HyperOS.
 * Additional OEM dispatchers can be added later by implementing this interface
 * and registering them inside [SystemAiDispatcherRegistry].
 */
interface SystemAiDispatcher {
    val displayName: String

    suspend fun isAvailable(context: Context): Boolean

    suspend fun launchText(context: Context, text: String): Boolean

    suspend fun launchImageWithText(context: Context, imageUri: Uri, text: String): Boolean
}

object SystemAiDispatcherRegistry {
    private val dispatchers: List<SystemAiDispatcher> = listOf(
        XiaoAiDispatcher,
    )

    suspend fun resolve(context: Context): SystemAiDispatcher? = withContext(Dispatchers.IO) {
        val appContext = context.applicationContext
        dispatchers.firstOrNull { dispatcher ->
            runCatching { dispatcher.isAvailable(appContext) }.getOrDefault(false)
        }
    }
}

/**
 * Xiaomi HyperOS Super XiaoAI / XiaoAI direct launcher.
 *
 * Verified optimal channels on Xiaomi HyperOS (Android 17):
 * - Text: `ACTION_SEND (text/plain)` targeting `com.miui.voiceassist/com.xiaomi.voiceassistant.ShareReceiverActivity`
 *   (fallback: `ACTION_PROCESS_TEXT (text/plain)`).
 * - Image + Text: `ACTION_SEND (image/wildcard)` with `FileProvider` `Uri` + `FLAG_GRANT_READ_URI_PERMISSION`
 *   + `EXTRA_STREAM` + `EXTRA_TEXT` directly launching XiaoAI's image-understanding overlay;
 *   prompt text is silently copied to clipboard for instant follow-up pasting inside XiaoAI.
 */
object XiaoAiDispatcher : SystemAiDispatcher {
    private const val TAG = "AI"

    const val PKG_VOICE_ASSIST = "com.miui.voiceassist"
    const val PKG_XIAOMI_AICR = "com.xiaomi.aicr"
    const val PKG_CONTENT_EXTENSION = "com.miui.contentextension"

    private const val PREFERRED_SHARE_ACTIVITY = "com.xiaomi.voiceassistant.ShareReceiverActivity"

    private val TARGET_PACKAGES = setOf(
        PKG_VOICE_ASSIST,
        PKG_XIAOMI_AICR,
        PKG_CONTENT_EXTENSION,
    )

    private val LABEL_KEYWORDS = listOf("问小爱", "小爱")

    override val displayName: String = "超级小爱 / 小爱同学"

    override suspend fun isAvailable(context: Context): Boolean = withContext(Dispatchers.IO) {
        val pm = context.applicationContext.packageManager
        val matched = resolveBestTarget(
            pm = pm,
            intent = Intent(Intent.ACTION_SEND).setType("text/plain"),
        ) ?: resolveBestTarget(
            pm = pm,
            intent = Intent(Intent.ACTION_SEND).setType("image/*"),
        ) ?: resolveBestTarget(
            pm = pm,
            intent = Intent(Intent.ACTION_PROCESS_TEXT).setType("text/plain"),
        )
        val hasInstalledPkg = TARGET_PACKAGES.any { pkg ->
            isPackageInstalled(pm, pkg)
        }
        val available = matched != null || hasInstalledPkg
        if (matched != null) {
            OjoAppLogger.i(
                TAG,
                "探测到系统 AI: ${matched.activityInfo.packageName}/${matched.activityInfo.name}",
            )
        } else {
            OjoAppLogger.i(TAG, "系统 AI 探测结果: available=$available (仅包存在=$hasInstalledPkg)")
        }
        available
    }

    override suspend fun launchText(context: Context, text: String): Boolean {
        val trimmed = text.trim()
        if (trimmed.isBlank()) {
            OjoAppLogger.w(TAG, "纯文字直达小爱跳过: 文本为空")
            return false
        }
        val pm = context.applicationContext.packageManager

        val (targetInfo, channel) = withContext(Dispatchers.IO) {
            val sendTarget = resolveBestTarget(
                pm = pm,
                intent = Intent(Intent.ACTION_SEND).setType("text/plain"),
            )
            if (sendTarget != null) {
                return@withContext sendTarget to "ACTION_SEND(text/plain)"
            }
            val processTextTarget = resolveBestTarget(
                pm = pm,
                intent = Intent(Intent.ACTION_PROCESS_TEXT).setType("text/plain"),
            )
            processTextTarget to "ACTION_PROCESS_TEXT(text/plain)"
        }

        if (targetInfo == null) {
            OjoAppLogger.w(TAG, "未匹配到小爱纯文字接收组件")
            return false
        }

        val component = ComponentName(
            targetInfo.activityInfo.packageName,
            targetInfo.activityInfo.name,
        )
        val intent = if (channel.startsWith("ACTION_SEND")) {
            Intent(Intent.ACTION_SEND).apply {
                type = "text/plain"
                putExtra(Intent.EXTRA_TEXT, trimmed)
                this.component = component
            }
        } else {
            Intent(Intent.ACTION_PROCESS_TEXT).apply {
                type = "text/plain"
                putExtra(Intent.EXTRA_PROCESS_TEXT, trimmed)
                putExtra(Intent.EXTRA_PROCESS_TEXT_READONLY, true)
                putExtra(Intent.EXTRA_TEXT, trimmed)
                this.component = component
            }
        }
        if (context !is Activity) {
            intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }

        return withContext(Dispatchers.Main) {
            try {
                context.startActivity(intent)
                OjoAppLogger.i(TAG, "已拉起小爱[$channel]: ${component.flattenToShortString()}")
                true
            } catch (e: ActivityNotFoundException) {
                OjoAppLogger.w(TAG, "拉起小爱失败(ActivityNotFound): ${e.message}")
                false
            } catch (e: SecurityException) {
                OjoAppLogger.w(TAG, "拉起小爱失败(SecurityException): ${e.message}")
                false
            }
        }
    }

    override suspend fun launchImageWithText(
        context: Context,
        imageUri: Uri,
        text: String,
    ): Boolean {
        val trimmedText = text.trim()
        val pm = context.applicationContext.packageManager

        val imageTarget = withContext(Dispatchers.IO) {
            resolveBestTarget(
                pm = pm,
                intent = Intent(Intent.ACTION_SEND).setType("image/*"),
            )
        }

        // Silently copy post text & prompt so users can paste immediately inside XiaoAI
        if (trimmedText.isNotBlank()) {
            withContext(Dispatchers.Main) {
                copyTextSilently(context, trimmedText)
            }
        }

        if (imageTarget != null) {
            val pkg = imageTarget.activityInfo.packageName
            val component = ComponentName(pkg, imageTarget.activityInfo.name)
            val intent = Intent(Intent.ACTION_SEND).apply {
                type = "image/*"
                putExtra(Intent.EXTRA_STREAM, imageUri)
                if (trimmedText.isNotBlank()) {
                    putExtra(Intent.EXTRA_TEXT, trimmedText)
                }
                clipData = ClipData.newRawUri("OJO AI", imageUri)
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                if (context !is Activity) {
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                }
                this.component = component
            }
            val started = withContext(Dispatchers.Main) {
                runCatching {
                    context.grantUriPermission(pkg, imageUri, Intent.FLAG_GRANT_READ_URI_PERMISSION)
                }
                try {
                    context.startActivity(intent)
                    OjoAppLogger.i(TAG, "已直达小爱图文[ACTION_SEND(image/*)]: ${component.flattenToShortString()}")
                    true
                } catch (e: ActivityNotFoundException) {
                    OjoAppLogger.w(TAG, "拉起小爱图文失败(ActivityNotFound): ${e.message}")
                    false
                } catch (e: SecurityException) {
                    OjoAppLogger.w(TAG, "拉起小爱图文失败(SecurityException): ${e.message}")
                    false
                }
            }
            if (started) return true
        } else {
            OjoAppLogger.w(TAG, "未匹配到小爱图片接收组件，尝试降级走纯文字通道")
        }

        // Fallback 1: direct XiaoAI text channel
        if (trimmedText.isNotBlank() && launchText(context, trimmedText)) {
            return true
        }

        // Fallback 2: system share chooser with the prepared image + text
        return withContext(Dispatchers.Main) {
            val shareIntent = Intent(Intent.ACTION_SEND).apply {
                type = "image/*"
                putExtra(Intent.EXTRA_STREAM, imageUri)
                if (trimmedText.isNotBlank()) {
                    putExtra(Intent.EXTRA_TEXT, trimmedText)
                }
                clipData = ClipData.newRawUri("OJO AI", imageUri)
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
            val chooser = Intent.createChooser(shareIntent, "发送给 AI 助手").apply {
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                if (context !is Activity) {
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                }
            }
            try {
                context.startActivity(chooser)
                OjoAppLogger.i(TAG, "小爱直达未命中，已降级打开系统分享面板")
                true
            } catch (e: ActivityNotFoundException) {
                OjoAppLogger.w(TAG, "系统分享面板拉起失败(ActivityNotFound): ${e.message}")
                false
            } catch (e: SecurityException) {
                OjoAppLogger.w(TAG, "系统分享面板拉起失败(SecurityException): ${e.message}")
                false
            }
        }
    }

    /**
     * Resolves the highest-priority XiaoAI [ResolveInfo] so [XiaoAiIconLoader] can load
     * the exact component icon without hardcoding static assets.
     */
    fun resolvePreferredResolveInfo(context: Context): ResolveInfo? {
        val pm = context.applicationContext.packageManager
        return resolveBestTarget(pm, Intent(Intent.ACTION_SEND).setType("image/*"))
            ?: resolveBestTarget(pm, Intent(Intent.ACTION_SEND).setType("text/plain"))
            ?: resolveBestTarget(pm, Intent(Intent.ACTION_PROCESS_TEXT).setType("text/plain"))
    }

    private fun resolveBestTarget(pm: PackageManager, intent: Intent): ResolveInfo? {
        val candidates = queryActivitiesMatchAll(pm, intent)
        if (candidates.isEmpty()) return null

        val matched = candidates.mapNotNull { info ->
            val pkg = info.activityInfo?.packageName.orEmpty()
            val cls = info.activityInfo?.name.orEmpty()
            if (pkg.isBlank() || cls.isBlank()) return@mapNotNull null

            val label = runCatching { info.loadLabel(pm).toString() }.getOrDefault("")
            val score = when {
                pkg == PKG_VOICE_ASSIST && cls == PREFERRED_SHARE_ACTIVITY -> 100
                pkg == PKG_VOICE_ASSIST && cls.contains("Share", ignoreCase = true) -> 90
                pkg == PKG_VOICE_ASSIST -> 80
                pkg == PKG_XIAOMI_AICR && label.contains("小爱") -> 70
                pkg == PKG_XIAOMI_AICR -> 60
                pkg == PKG_CONTENT_EXTENSION && label.contains("小爱") -> 50
                pkg == PKG_CONTENT_EXTENSION -> 40
                LABEL_KEYWORDS.any { label.contains(it) } -> 30
                else -> 0
            }
            if (score > 0) info to score else null
        }

        return matched.maxByOrNull { it.second }?.first
    }

    private fun queryActivitiesMatchAll(pm: PackageManager, intent: Intent): List<ResolveInfo> =
        runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                pm.queryIntentActivities(
                    intent,
                    PackageManager.ResolveInfoFlags.of(PackageManager.MATCH_ALL.toLong()),
                )
            } else {
                @Suppress("DEPRECATION")
                pm.queryIntentActivities(intent, PackageManager.MATCH_ALL)
            }
        }.getOrDefault(emptyList())

    private fun isPackageInstalled(pm: PackageManager, packageName: String): Boolean =
        runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                pm.getPackageInfo(packageName, PackageManager.PackageInfoFlags.of(0L))
            } else {
                @Suppress("DEPRECATION")
                pm.getPackageInfo(packageName, 0)
            }
            true
        }.getOrDefault(false)

    private fun copyTextSilently(context: Context, text: String) {
        runCatching {
            val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
            clipboard?.setPrimaryClip(ClipData.newPlainText("OJO 微博 AI 提示词", text))
        }.onFailure { err ->
            OjoAppLogger.w(TAG, "静默复制微博正文至剪贴板失败: ${err.message}")
        }
    }
}
