package com.ojo.app.data.backup

import com.ojo.app.diagnostics.OjoAppLogger
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.Credentials
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.io.IOException
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import javax.net.ssl.SSLException

/**
 * Lightweight manual WebDAV client inspired by weiboX's WebDavService.
 *
 * Reuses the app's clean [OkHttpClient] (with zero Weibo cookie/header injection)
 * and supports Jianguoyun, Alist, Nextcloud, and self-hosted NAS servers.
 * Never logs credentials, passwords, or Authorization headers.
 */
class WebDavClient(
    private val okHttpClient: OkHttpClient,
) {

    suspend fun testConnection(config: WebDavConfig): Result<String> = withContext(Dispatchers.IO) {
        runCatching {
            val validated = validateConfig(config)
            val baseUrl = buildBaseUrl(validated)
            val authHeader = Credentials.basic(validated.username, validated.appPassword, Charsets.UTF_8)

            // 1. Verify authentication & endpoint reachability via PROPFIND Depth: 0
            val propfindBody = PROPFIND_MINIMAL_XML.toRequestBody(XML_MEDIA_TYPE)
            val request = Request.Builder()
                .url(baseUrl)
                .method("PROPFIND", propfindBody)
                .header("Authorization", authHeader)
                .header("Depth", "0")
                .header("User-Agent", WEBDAV_USER_AGENT)
                .build()

            val code = okHttpClient.newCall(request).execute().use { it.code }
            OjoAppLogger.i(TAG, "WebDAV 测试连接 PROPFIND ${safeEndpointLabel(baseUrl)} -> HTTP $code")

            when {
                code in 200..299 -> Unit
                code == 405 || code == 501 -> {
                    // Some lightweight servers reject PROPFIND; fall back to OPTIONS
                    val fallbackReq = Request.Builder()
                        .url(baseUrl)
                        .method("OPTIONS", null)
                        .header("Authorization", authHeader)
                        .header("User-Agent", WEBDAV_USER_AGENT)
                        .build()
                    val fallbackCode = okHttpClient.newCall(fallbackReq).execute().use { it.code }
                    OjoAppLogger.i(TAG, "WebDAV OPTIONS 回退检测 ${safeEndpointLabel(baseUrl)} -> HTTP $fallbackCode")
                    if (fallbackCode !in 200..299) {
                        throw IOException(diagnoseHttpError(fallbackCode, isDownload = false))
                    }
                }
                else -> throw IOException(diagnoseHttpError(code, isDownload = false))
            }

            // 2. Ensure target remote directory exists (e.g. /OJO/)
            ensureDirectoryInternal(validated, authHeader)
            val dirDisplay = normalizeRemoteDir(validated.remoteDir)
            "连接成功（HTTP $code），远端目录 $dirDisplay 已就绪"
        }.recoverCatching { throwable ->
            val msg = diagnoseException(throwable)
            OjoAppLogger.w(TAG, "WebDAV 测试连接失败: $msg")
            throw IOException(msg, throwable)
        }
    }

    suspend fun ensureDirectory(config: WebDavConfig): Result<Unit> = withContext(Dispatchers.IO) {
        runCatching {
            val validated = validateConfig(config)
            val authHeader = Credentials.basic(validated.username, validated.appPassword, Charsets.UTF_8)
            ensureDirectoryInternal(validated, authHeader)
        }.recoverCatching { throwable ->
            val msg = diagnoseException(throwable)
            OjoAppLogger.w(TAG, "WebDAV 创建/检查目录失败: $msg")
            throw IOException(msg, throwable)
        }
    }

    suspend fun uploadBackup(
        config: WebDavConfig,
        jsonContent: String,
    ): Result<Unit> = withContext(Dispatchers.IO) {
        runCatching {
            val validated = validateConfig(config)
            val authHeader = Credentials.basic(validated.username, validated.appPassword, Charsets.UTF_8)
            ensureDirectoryInternal(validated, authHeader)

            val fileUrl = buildFileUrl(validated, WebDavConfig.BACKUP_FILE_NAME)
            val bytes = jsonContent.toByteArray(Charsets.UTF_8)
            val request = Request.Builder()
                .url(fileUrl)
                .put(bytes.toRequestBody(JSON_MEDIA_TYPE))
                .header("Authorization", authHeader)
                .header("User-Agent", WEBDAV_USER_AGENT)
                .build()

            okHttpClient.newCall(request).execute().use { response ->
                val code = response.code
                if (code !in 200..299) {
                    val diag = diagnoseHttpError(code, isDownload = false)
                    OjoAppLogger.w(TAG, "WebDAV 上传失败 ${safeEndpointLabel(fileUrl)} -> HTTP $code")
                    throw IOException(diag)
                }
                OjoAppLogger.i(TAG, "WebDAV 上传成功 ${safeEndpointLabel(fileUrl)} (${bytes.size} bytes, HTTP $code)")
            }
        }.recoverCatching { throwable ->
            val msg = diagnoseException(throwable)
            throw IOException(msg, throwable)
        }
    }

    suspend fun downloadBackup(config: WebDavConfig): Result<String> = withContext(Dispatchers.IO) {
        runCatching {
            val validated = validateConfig(config)
            val authHeader = Credentials.basic(validated.username, validated.appPassword, Charsets.UTF_8)
            val fileUrl = buildFileUrl(validated, WebDavConfig.BACKUP_FILE_NAME)

            val request = Request.Builder()
                .url(fileUrl)
                .get()
                .header("Authorization", authHeader)
                .header("User-Agent", WEBDAV_USER_AGENT)
                .build()

            okHttpClient.newCall(request).execute().use { response ->
                val code = response.code
                if (code !in 200..299) {
                    val diag = diagnoseHttpError(code, isDownload = true)
                    OjoAppLogger.w(TAG, "WebDAV 下载失败 ${safeEndpointLabel(fileUrl)} -> HTTP $code")
                    throw IOException(diag)
                }
                val content = response.body.string()
                if (content.isBlank()) {
                    throw IOException("云端备份文件为空")
                }
                OjoAppLogger.i(TAG, "WebDAV 下载成功 ${safeEndpointLabel(fileUrl)} (${content.length} chars, HTTP $code)")
                content
            }
        }.recoverCatching { throwable ->
            val msg = diagnoseException(throwable)
            throw IOException(msg, throwable)
        }
    }

    private fun ensureDirectoryInternal(config: WebDavConfig, authHeader: String) {
        val rootUrl = buildBaseUrlWithoutTrailingSlash(config)
        val segments = normalizeRemoteDir(config.remoteDir)
            .split('/')
            .map { it.trim() }
            .filter { it.isNotEmpty() }

        if (segments.isEmpty()) return

        var pathBuilder = rootUrl.newBuilder()
        segments.forEach { segment ->
            pathBuilder = pathBuilder.addPathSegment(segment)
            // Keep trailing slash on a derived builder so subsequent segments never get double slashes
            val dirUrl = pathBuilder.build().newBuilder().addPathSegment("").build()
            val request = Request.Builder()
                .url(dirUrl)
                .method("MKCOL", ByteArray(0).toRequestBody(null))
                .header("Authorization", authHeader)
                .header("User-Agent", WEBDAV_USER_AGENT)
                .build()

            okHttpClient.newCall(request).execute().use { response ->
                val code = response.code
                when {
                    code in 200..299 -> {
                        OjoAppLogger.d(TAG, "WebDAV MKCOL 目录已创建/就绪 ${safeEndpointLabel(dirUrl)} -> HTTP $code")
                    }

                    code == 405 || code == 301 || code == 302 -> {
                        // Never treat 405/301/302 as "already exists" blindly: fnOS and read-only roots
                        // return 405 on MKCOL for nonexistent paths. Verify via PROPFIND Depth: 0.
                        verifyDirectoryExists(
                            dirUrl = dirUrl,
                            authHeader = authHeader,
                            mkcolCode = code,
                        )
                    }

                    else -> {
                        val diag = diagnoseHttpError(code, isDownload = false)
                        OjoAppLogger.w(TAG, "WebDAV MKCOL 失败 ${safeEndpointLabel(dirUrl)} -> HTTP $code")
                        throw IOException(diag)
                    }
                }
            }
        }
    }

    private fun verifyDirectoryExists(
        dirUrl: HttpUrl,
        authHeader: String,
        mkcolCode: Int,
    ) {
        val verifyReq = Request.Builder()
            .url(dirUrl)
            .method("PROPFIND", PROPFIND_MINIMAL_XML.toRequestBody(XML_MEDIA_TYPE))
            .header("Authorization", authHeader)
            .header("Depth", "0")
            .header("User-Agent", WEBDAV_USER_AGENT)
            .build()

        val verifyCode = okHttpClient.newCall(verifyReq).execute().use { it.code }
        if (verifyCode == 207 || verifyCode == 200) {
            OjoAppLogger.d(
                TAG,
                "WebDAV PROPFIND 确认目录真实存在 ${safeEndpointLabel(dirUrl)} -> HTTP $verifyCode (MKCOL=$mkcolCode)",
            )
            return
        }

        OjoAppLogger.w(
            TAG,
            "WebDAV 目录校验失败 ${safeEndpointLabel(dirUrl)} -> MKCOL=$mkcolCode, PROPFIND=$verifyCode",
        )
        throw IOException(
            "远端目录不存在且当前路径无权自动创建（HTTP $mkcolCode/$verifyCode），请确认共享目录路径是否正确",
        )
    }

    private fun validateConfig(config: WebDavConfig): WebDavConfig {
        val server = normalizeServerUrl(config.serverUrl)
        val username = config.username.trim()
        val password = config.appPassword
        if (server.isBlank()) {
            throw IOException("请填写 WebDAV 服务器地址")
        }
        if (server.toHttpUrlOrNull() == null) {
            throw IOException("WebDAV 服务器地址格式无效，请检查是否包含正确的域名或 IP")
        }
        if (username.isBlank()) {
            throw IOException("请填写 WebDAV 账号")
        }
        if (password.isBlank()) {
            throw IOException("请填写 WebDAV 应用密码")
        }
        return config.copy(
            serverUrl = server,
            username = username,
            remoteDir = normalizeRemoteDir(config.remoteDir),
        )
    }

    private fun buildBaseUrl(config: WebDavConfig): HttpUrl {
        val normalized = normalizeServerUrl(config.serverUrl)
        val withTrailingSlash = if (normalized.endsWith("/")) normalized else "$normalized/"
        return withTrailingSlash.toHttpUrlOrNull()
            ?: throw IOException("WebDAV 服务器地址格式无效")
    }

    private fun buildBaseUrlWithoutTrailingSlash(config: WebDavConfig): HttpUrl {
        val normalized = normalizeServerUrl(config.serverUrl).trimEnd('/')
        return normalized.toHttpUrlOrNull()
            ?: throw IOException("WebDAV 服务器地址格式无效")
    }

    private fun buildFileUrl(config: WebDavConfig, fileName: String): HttpUrl {
        val rootUrl = buildBaseUrlWithoutTrailingSlash(config)
        val builder = rootUrl.newBuilder()
        normalizeRemoteDir(config.remoteDir)
            .split('/')
            .map { it.trim() }
            .filter { it.isNotEmpty() }
            .forEach { builder.addPathSegment(it) }
        builder.addPathSegment(fileName)
        return builder.build()
    }

    private fun safeEndpointLabel(url: HttpUrl): String = "${url.host}${url.encodedPath}"

    private fun diagnoseHttpError(code: Int, isDownload: Boolean): String = when (code) {
        401 -> "认证失败，请检查账号与应用密码（坚果云需使用独立应用密码）"
        403 -> "无权限访问（HTTP 403），请检查账号权限或远端目录配置"
        404 -> if (isDownload) {
            "云端未找到备份文件（HTTP 404），请先执行一次手动上传"
        } else {
            "远端地址或目录不存在（HTTP 404），请检查 WebDAV 地址与目录"
        }
        409 -> "目录冲突或父目录不存在（HTTP 409），请检查远端目录路径"
        507 -> "WebDAV 存储空间不足（HTTP 507）"
        in 500..599 -> "WebDAV 服务器异常（HTTP $code），请稍后再试"
        else -> "WebDAV 请求失败（HTTP $code）"
    }

    private fun diagnoseException(throwable: Throwable): String {
        val msg = throwable.message.orEmpty()
        return when {
            throwable is UnknownHostException -> "无法解析服务器域名，请检查网络连接或服务器地址"
            throwable is SocketTimeoutException -> "连接 WebDAV 服务器超时，请检查网络或代理设置"
            throwable is SSLException -> "SSL/TLS 证书握手失败，请检查 HTTPS 地址或证书配置"
            msg.contains("认证失败") || msg.contains("HTTP ") || msg.contains("请填写") ||
                msg.contains("格式无效") || msg.contains("云端") -> msg
            else -> "网络请求失败：${msg.ifBlank { throwable.javaClass.simpleName }}"
        }
    }

    companion object {
        private const val TAG = "Backup"
        private const val WEBDAV_USER_AGENT = "OJO-Android-WebDAV/1.0"
        private val JSON_MEDIA_TYPE = "application/json; charset=utf-8".toMediaType()
        private val XML_MEDIA_TYPE = "application/xml; charset=utf-8".toMediaType()
        private const val PROPFIND_MINIMAL_XML =
            """<?xml version="1.0" encoding="utf-8"?><propfind xmlns="DAV:"><prop><resourcetype/></prop></propfind>"""

        fun normalizeServerUrl(raw: String): String {
            val trimmed = raw.trim()
            if (trimmed.isBlank()) return ""
            val withScheme = if (
                trimmed.startsWith("http://", ignoreCase = true) ||
                trimmed.startsWith("https://", ignoreCase = true)
            ) {
                trimmed
            } else {
                "https://$trimmed"
            }
            return withScheme.trimEnd('/')
        }

        fun normalizeRemoteDir(raw: String): String {
            val segments = raw.trim()
                .replace('\\', '/')
                .split('/')
                .map { it.trim() }
                .filter { it.isNotEmpty() }
            if (segments.isEmpty()) return WebDavConfig.DEFAULT_REMOTE_DIR
            return "/" + segments.joinToString("/") + "/"
        }
    }
}
