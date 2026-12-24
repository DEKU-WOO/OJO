package com.ojo.app.data.update

import android.content.Context
import android.content.Intent
import android.os.SystemClock
import androidx.core.content.FileProvider
import com.ojo.app.BuildConfig
import com.ojo.app.diagnostics.OjoAppLogger
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.job
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.longOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.net.URLDecoder
import java.util.concurrent.TimeUnit

data class ReleaseInfo(
    val tagName: String,
    val title: String,
    val releaseNotes: String,
    val publishedAt: String,
    val apkFileName: String,
    val apkDownloadUrl: String,
    val apkSizeBytes: Long,
)

data class UpdateCheckResult(
    val latestRelease: ReleaseInfo,
    val hasNewVersion: Boolean,
    val checkedVia: String,
)

data class DownloadProgress(
    val downloadedBytes: Long,
    val totalBytes: Long,
    val sourceLabel: String,
) {
    val fraction: Float
        get() = if (totalBytes > 0L) {
            (downloadedBytes.toFloat() / totalBytes.toFloat()).coerceIn(0f, 1f)
        } else {
            -1f
        }
}

/**
 * In-app updater backed by GitHub Releases with Cloudflare proxy acceleration,
 * redirect-based rate-limit fallback, and automatic direct GitHub fallback.
 */
class AppUpdateManager(
    private val okHttpClient: OkHttpClient = defaultUpdateClient(),
) {
    private val noRedirectClient: OkHttpClient by lazy {
        okHttpClient.newBuilder()
            .followRedirects(false)
            .followSslRedirects(false)
            .build()
    }

    private val json = Json {
        ignoreUnknownKeys = true
        isLenient = true
    }

    private enum class CheckMode {
        API_JSON,
        WEB_REDIRECT,
    }

    private data class MetadataCandidate(
        val label: String,
        val url: String,
        val mode: CheckMode,
    )

    suspend fun checkLatestRelease(config: UpdateConfig): Result<UpdateCheckResult> =
        withContext(Dispatchers.IO) {
            runCatching {
                val startMs = SystemClock.elapsedRealtime()
                val candidates = buildMetadataCandidates(config)
                var lastError: Throwable? = null

                for (candidate in candidates) {
                    val attempt = runCatching {
                        when (candidate.mode) {
                            CheckMode.API_JSON -> fetchLatestReleaseFromApi(candidate.url)
                            CheckMode.WEB_REDIRECT -> fetchLatestReleaseFromRedirect(candidate.url)
                        }
                    }

                    if (attempt.isSuccess) {
                        val release = attempt.getOrThrow()
                        val hasNew = isRemoteNewer(
                            remoteTag = release.tagName,
                            currentVersionName = BuildConfig.VERSION_NAME,
                            currentVersionCode = BuildConfig.VERSION_CODE,
                        )
                        val costMs = SystemClock.elapsedRealtime() - startMs
                        OjoAppLogger.i(
                            "Update",
                            "检查更新完成 (${candidate.label}, ${costMs}ms): 当前=${BuildConfig.VERSION_NAME}, 最新=${release.tagName}, 有更新=$hasNew",
                        )
                        return@runCatching UpdateCheckResult(
                            latestRelease = release,
                            hasNewVersion = hasNew,
                            checkedVia = candidate.label,
                        )
                    } else {
                        lastError = attempt.exceptionOrNull()
                        val msg = lastError?.message.orEmpty()
                        if (candidate.mode == CheckMode.API_JSON &&
                            (msg.contains("HTTP 403") || msg.contains("HTTP 429"))
                        ) {
                            OjoAppLogger.w("Update", "检查更新触发 API 限流 (${candidate.label}: $msg)，自动回退无额度通道")
                        } else {
                            OjoAppLogger.d("Update", "检查更新通道失败 (${candidate.label}): $msg")
                        }
                    }
                }

                throw lastError ?: IOException("无法获取最新版本信息，请稍后重试")
            }
        }

    private fun fetchLatestReleaseFromApi(url: String): ReleaseInfo {
        val req = Request.Builder()
            .url(url)
            .get()
            .header("Accept", "application/vnd.github+json")
            .header("User-Agent", "OJO-Android/${BuildConfig.VERSION_NAME}")
            .build()
        okHttpClient.newCall(req).execute().use { resp ->
            if (!resp.isSuccessful) {
                throw IOException("HTTP ${resp.code}")
            }
            val body = resp.body?.string().orEmpty()
            return parseReleaseJson(body)
        }
    }

    private fun fetchLatestReleaseFromRedirect(url: String): ReleaseInfo {
        val req = Request.Builder()
            .url(url)
            .get()
            .header("User-Agent", "OJO-Android/${BuildConfig.VERSION_NAME}")
            .build()
        noRedirectClient.newCall(req).execute().use { resp ->
            val location = resp.header("Location").orEmpty()
            val rawTag = RELEASE_TAG_PATH_REGEX.find(location)?.groupValues?.getOrNull(1)
            if (rawTag.isNullOrBlank()) {
                throw IOException("重定向响应未包含有效版本标签 (HTTP ${resp.code})")
            }
            val tagName = runCatching { URLDecoder.decode(rawTag, "UTF-8") }
                .getOrDefault(rawTag)
                .trim()
            if (tagName.isBlank()) {
                throw IOException("解析最新版本号失败")
            }
            val apkFileName = "OJO-${tagName}-release.apk"
            return ReleaseInfo(
                tagName = tagName,
                title = tagName,
                releaseNotes = "检测到新版本 $tagName。\n\n（当前通过无 API 限流重定向通道检测，更新日志将在 API 恢复后自动显示。）",
                publishedAt = "",
                apkFileName = apkFileName,
                apkDownloadUrl = "https://github.com/$GITHUB_REPO/releases/download/$tagName/$apkFileName",
                apkSizeBytes = 0L,
            )
        }
    }

    suspend fun downloadApk(
        context: Context,
        release: ReleaseInfo,
        config: UpdateConfig,
        onProgress: (DownloadProgress) -> Unit,
    ): Result<File> = withContext(Dispatchers.IO) {
        runCatching {
            val updatesDir = File(context.applicationContext.cacheDir, "updates").apply { mkdirs() }
            // Clean up stale APK downloads before fetching new one
            updatesDir.listFiles()?.forEach { old ->
                if (old.isFile && old.name.endsWith(".apk")) {
                    old.delete()
                }
            }

            val targetFile = File(updatesDir, release.apkFileName.ifBlank { "OJO-${release.tagName}-release.apk" })
            val tempFile = File(updatesDir, "${targetFile.name}.part")
            val candidates = buildDownloadCandidates(release.apkDownloadUrl, config)
            var lastError: Throwable? = null

            for ((label, url) in candidates) {
                val attempt = runCatching {
                    OjoAppLogger.i("Update", "开始下载安装包 ($label): $url")
                    val req = Request.Builder()
                        .url(url)
                        .get()
                        .header("User-Agent", "OJO-Android/${BuildConfig.VERSION_NAME}")
                        .build()

                    val call = okHttpClient.newCall(req)
                    val cancelHandle = currentCoroutineContext().job.invokeOnCompletion { cause ->
                        if (cause is CancellationException) {
                            call.cancel()
                        }
                    }
                    try {
                        call.execute().use { resp ->
                            if (!resp.isSuccessful) {
                                throw IOException("HTTP ${resp.code}")
                            }
                            val body = resp.body ?: throw IOException("空响应体")
                            val totalBytes = body.contentLength().takeIf { it > 0L } ?: release.apkSizeBytes

                            body.byteStream().use { input ->
                                FileOutputStream(tempFile).use { output ->
                                    val buffer = ByteArray(16 * 1024)
                                    var downloaded = 0L
                                    var lastEmitMs = 0L
                                    while (true) {
                                        currentCoroutineContext().ensureActive()
                                        val read = input.read(buffer)
                                        if (read == -1) break
                                        output.write(buffer, 0, read)
                                        downloaded += read
                                        val now = SystemClock.elapsedRealtime()
                                        if (now - lastEmitMs >= 100L || downloaded == totalBytes) {
                                            lastEmitMs = now
                                            onProgress(
                                                DownloadProgress(
                                                    downloadedBytes = downloaded,
                                                    totalBytes = totalBytes,
                                                    sourceLabel = label,
                                                ),
                                            )
                                        }
                                    }
                                    output.flush()
                                }
                            }

                            if (!tempFile.exists() || tempFile.length() < 1024L * 100L) {
                                throw IOException("下载文件不完整 (${tempFile.length()} bytes)")
                            }
                            if (targetFile.exists()) targetFile.delete()
                            if (!tempFile.renameTo(targetFile)) {
                                tempFile.copyTo(targetFile, overwrite = true)
                                tempFile.delete()
                            }
                            OjoAppLogger.i("Update", "安装包下载完成 ($label): ${targetFile.name} (${targetFile.length()} bytes)")
                            targetFile
                        }
                    } finally {
                        cancelHandle.dispose()
                    }
                }

                if (attempt.isSuccess) {
                    return@runCatching attempt.getOrThrow()
                } else {
                    tempFile.delete()
                    val err = attempt.exceptionOrNull()
                    if (err is CancellationException || !currentCoroutineContext().job.isActive) {
                        throw (err as? CancellationException) ?: CancellationException("下载已取消")
                    }
                    lastError = err
                    OjoAppLogger.w("Update", "下载通道失败 ($label)，准备回退下一通道: ${lastError?.message}")
                }
            }

            throw lastError ?: IOException("安装包下载失败，请检查网络或切换镜像源")
        }
    }

    fun launchApkInstaller(context: Context, apkFile: File): Result<Unit> = runCatching {
        val uri = FileProvider.getUriForFile(
            context,
            "${context.packageName}.fileprovider",
            apkFile,
        )
        val intent = Intent(Intent.ACTION_VIEW).apply {
            setDataAndType(uri, "application/vnd.android.package-archive")
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        context.startActivity(intent)
        OjoAppLogger.i("Update", "已拉起系统安装器覆盖安装: ${apkFile.name}")
    }

    private fun buildMetadataCandidates(config: UpdateConfig): List<MetadataCandidate> {
        val list = mutableListOf<MetadataCandidate>()
        // Prefer configured mirror API, then mirror web redirect (avoids 403/429 API quota limits)
        if (config.useMirror) {
            val prefix = config.effectiveMirrorPrefix()
            if (prefix.isNotBlank()) {
                list += MetadataCandidate(
                    label = "${config.selectedMirror.label} API",
                    url = "${prefix}$LATEST_RELEASE_API_URL",
                    mode = CheckMode.API_JSON,
                )
                list += MetadataCandidate(
                    label = "${config.selectedMirror.label} 网页重定向",
                    url = "${prefix}$LATEST_RELEASE_WEB_URL",
                    mode = CheckMode.WEB_REDIRECT,
                )
            }
        }
        // Fallback to direct GitHub API and direct GitHub web redirect
        list += MetadataCandidate(
            label = "GitHub 直连 API",
            url = LATEST_RELEASE_API_URL,
            mode = CheckMode.API_JSON,
        )
        list += MetadataCandidate(
            label = "GitHub 直连重定向",
            url = LATEST_RELEASE_WEB_URL,
            mode = CheckMode.WEB_REDIRECT,
        )
        return list
    }

    private fun buildDownloadCandidates(rawUrl: String, config: UpdateConfig): List<Pair<String, String>> {
        val list = mutableListOf<Pair<String, String>>()
        if (config.useMirror) {
            val selectedPrefix = config.effectiveMirrorPrefix()
            if (selectedPrefix.isNotBlank()) {
                list += config.selectedMirror.label to "${selectedPrefix}$rawUrl"
            }
            // If using a custom mirror, keep the built-in Cloudflare proxy as secondary fallback before direct GitHub
            if (config.selectedMirror == UpdateMirrorOption.CUSTOM) {
                val defaultMirror = UpdateMirrorOption.CLOUDFLARE_PROXY
                list += "${defaultMirror.label} (备用)" to "${defaultMirror.defaultPrefix}$rawUrl"
            }
        }
        list += "GitHub 直连" to rawUrl
        return list
    }

    private fun parseReleaseJson(rawJson: String): ReleaseInfo {
        val root = json.parseToJsonElement(rawJson) as? JsonObject
            ?: throw IOException("Release 响应格式无效")

        val tagName = root.str("tag_name")
        if (tagName.isBlank()) throw IOException("未找到有效版本号 tag_name")

        val title = root.str("name").ifBlank { tagName }
        val body = root.str("body").ifBlank { "本次构建暂无额外更新说明。" }
        val publishedAt = root.str("published_at")

        val assets = root["assets"] as? JsonArray
        val apkAsset = assets
            ?.mapNotNull { it as? JsonObject }
            ?.firstOrNull { asset ->
                asset.str("name").endsWith(".apk", ignoreCase = true) &&
                    asset.str("browser_download_url").startsWith("http")
            }
            ?: throw IOException("最新 Release 中未找到 APK 安装包附件")

        return ReleaseInfo(
            tagName = tagName,
            title = title,
            releaseNotes = body,
            publishedAt = publishedAt,
            apkFileName = apkAsset.str("name"),
            apkDownloadUrl = apkAsset.str("browser_download_url"),
            apkSizeBytes = (apkAsset["size"] as? JsonPrimitive)?.longOrNull ?: 0L,
        )
    }

    private fun JsonObject.str(key: String): String =
        (this[key] as? JsonPrimitive)?.content?.trim().orEmpty()

    companion object {
        const val GITHUB_REPO = "DEKU-WOO/OJO"
        const val LATEST_RELEASE_API_URL = "https://api.github.com/repos/$GITHUB_REPO/releases/latest"
        const val LATEST_RELEASE_WEB_URL = "https://github.com/$GITHUB_REPO/releases/latest"

        private val RELEASE_TAG_PATH_REGEX = Regex("/releases/tag/([^/?#]+)")
        private val RUN_NUMBER_REGEX = Regex("-r(\\d+)$", RegexOption.IGNORE_CASE)
        private val SEMVER_REGEX = Regex("v?(\\d+)\\.(\\d+)\\.(\\d+)")

        fun isRemoteNewer(
            remoteTag: String,
            currentVersionName: String,
            currentVersionCode: Int,
        ): Boolean {
            val remoteRun = RUN_NUMBER_REGEX.find(remoteTag.trim())?.groupValues?.getOrNull(1)?.toIntOrNull()
            val localRun = RUN_NUMBER_REGEX.find(currentVersionName.trim())?.groupValues?.getOrNull(1)?.toIntOrNull()
                ?: currentVersionCode
            if (remoteRun != null) {
                return remoteRun > localRun
            }

            val remoteSem = SEMVER_REGEX.find(remoteTag)?.groupValues?.drop(1)?.mapNotNull { it.toIntOrNull() }
            val localSem = SEMVER_REGEX.find(currentVersionName)?.groupValues?.drop(1)?.mapNotNull { it.toIntOrNull() }
            if (remoteSem != null && localSem != null && remoteSem.size == 3 && localSem.size == 3) {
                for (i in 0..2) {
                    if (remoteSem[i] != localSem[i]) return remoteSem[i] > localSem[i]
                }
                return false
            }
            return remoteTag.trim() != currentVersionName.trim()
        }

        fun defaultUpdateClient(): OkHttpClient = OkHttpClient.Builder()
            .connectTimeout(12, TimeUnit.SECONDS)
            .readTimeout(30, TimeUnit.SECONDS)
            .writeTimeout(20, TimeUnit.SECONDS)
            .followRedirects(true)
            .build()
    }
}
