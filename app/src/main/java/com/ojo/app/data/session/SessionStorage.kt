package com.ojo.app.data.session

import android.content.Context
import com.ojo.app.diagnostics.OjoAppLogger
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.io.File

/**
 * Stores dual-domain Weibo cookies (`m.weibo.cn` + `weibo.com`), write token `st` (`XSRF-TOKEN`),
 * and logged-in user profile encrypted via Android Keystore (AES-GCM).
 *
 * Strictly decoupled from Room database: signing out or expiring only touches encrypted credentials
 * and never deletes cached timeline posts or reading anchors.
 */
class SessionStorage(context: Context) {
    private val appContext = context.applicationContext
    private val secureDir = File(appContext.filesDir, "secure").apply { mkdirs() }
    private val sessionFile = File(secureDir, "session.enc")
    private val mutex = Mutex()

    private val json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
    }

    private val _currentSession = MutableStateFlow<WeiboSession?>(null)
    val currentSession: StateFlow<WeiboSession?> = _currentSession.asStateFlow()

    private val _authState = MutableStateFlow<AuthState>(AuthState.Unauthenticated)
    val authState: StateFlow<AuthState> = _authState.asStateFlow()

    init {
        loadFromDiskSync()
    }

    fun getSessionSnapshot(): WeiboSession? = _currentSession.value

    suspend fun saveSession(session: WeiboSession) = withContext(Dispatchers.IO) {
        mutex.withLock {
            val normalizedMobile = normalizeCookieHeader(session.mobileCookies)
            val normalizedDesktop = normalizeCookieHeader(session.desktopCookies)
            val resolvedToken = session.xsrfToken.ifBlank {
                extractCookieValue(normalizedMobile, "XSRF-TOKEN").orEmpty()
            }
            val updated = session.copy(
                mobileCookies = normalizedMobile,
                desktopCookies = normalizedDesktop,
                xsrfToken = resolvedToken,
                updatedAtMillis = System.currentTimeMillis(),
            )
            persistLocked(updated)
            _currentSession.value = updated
            _authState.value = if (updated.isUsable) {
                AuthState.Authenticated(updated)
            } else {
                AuthState.Unauthenticated
            }
            OjoAppLogger.i(
                "Session",
                "已加密保存登录凭证 (uid=${updated.userProfile.uid}, 昵称=${updated.userProfile.screenName}, 双域名=${normalizedDesktop.isNotBlank()}, st=${resolvedToken.isNotBlank()})",
            )
        }
    }

    suspend fun updateCookies(
        mobileCookies: String? = null,
        desktopCookies: String? = null,
        xsrfToken: String? = null,
        merge: Boolean = true,
        source: String = "network",
    ) = withContext(Dispatchers.IO) {
        mutex.withLock {
            val existing = _currentSession.value ?: return@withLock
            val nextMobile = when {
                mobileCookies.isNullOrBlank() -> existing.mobileCookies
                merge -> mergeCookieHeaders(existing.mobileCookies, mobileCookies)
                else -> normalizeCookieHeader(mobileCookies)
            }
            val nextDesktop = when {
                desktopCookies.isNullOrBlank() -> existing.desktopCookies
                merge -> mergeCookieHeaders(existing.desktopCookies, desktopCookies)
                else -> normalizeCookieHeader(desktopCookies)
            }
            val nextToken = xsrfToken?.takeIf { it.isNotBlank() }
                ?: extractCookieValue(nextMobile, "XSRF-TOKEN")
                ?: existing.xsrfToken

            if (
                nextMobile == existing.mobileCookies &&
                nextDesktop == existing.desktopCookies &&
                nextToken == existing.xsrfToken
            ) {
                return@withLock
            }

            val updated = existing.copy(
                mobileCookies = nextMobile,
                desktopCookies = nextDesktop,
                xsrfToken = nextToken,
                updatedAtMillis = System.currentTimeMillis(),
            )
            persistLocked(updated)
            _currentSession.value = updated
            if (updated.isUsable) {
                _authState.value = AuthState.Authenticated(updated)
            }
            OjoAppLogger.d(
                "Session",
                "已更新加密 Cookie ($source, mobile=${nextMobile.isNotBlank()}, desktop=${nextDesktop.isNotBlank()}, st=${nextToken.isNotBlank()})",
            )
        }
    }

    suspend fun updateUserProfile(profile: UserProfile) = withContext(Dispatchers.IO) {
        mutex.withLock {
            val existing = _currentSession.value ?: return@withLock
            val updated = existing.copy(
                userProfile = profile,
                updatedAtMillis = System.currentTimeMillis(),
            )
            persistLocked(updated)
            _currentSession.value = updated
            if (updated.isUsable) {
                _authState.value = AuthState.Authenticated(updated)
            }
        }
    }

    fun markExpired(reason: String = "登录凭证已失效，请重新登录") {
        _authState.value = AuthState.Expired(reason)
        OjoAppLogger.w("Session", "登录态标记为过期: $reason")
    }

    /**
     * Safe sign-out: removes only Keystore-encrypted session credentials.
     * Room timeline posts, feed groups, block rules, and reading anchors remain untouched.
     */
    suspend fun clearSessionSafely(reason: String = "用户安全退出") = withContext(Dispatchers.IO) {
        mutex.withLock {
            runCatching {
                if (sessionFile.exists()) {
                    sessionFile.delete()
                }
            }
            _currentSession.value = null
            _authState.value = AuthState.Unauthenticated
            OjoAppLogger.i("Session", "安全退出完成（仅清除 Keystore 凭证，Room 缓存与阅读锚点已保留）: $reason")
        }
    }

    private fun loadFromDiskSync() {
        if (!sessionFile.exists()) {
            _currentSession.value = null
            _authState.value = AuthState.Unauthenticated
            return
        }
        val decrypted = runCatching {
            KeystoreCrypto.decrypt(sessionFile.readText(Charsets.UTF_8))
        }.getOrNull()

        if (decrypted.isNullOrBlank()) {
            _currentSession.value = null
            _authState.value = AuthState.Unauthenticated
            return
        }

        val session = runCatching {
            json.decodeFromString<WeiboSession>(decrypted)
        }.onFailure { throwable ->
            OjoAppLogger.e("Session", "会话反序列化失败", throwable)
        }.getOrNull()

        if (session != null && session.isUsable) {
            _currentSession.value = session
            _authState.value = AuthState.Authenticated(session)
            OjoAppLogger.i(
                "Session",
                "已恢复本地加密会话 (uid=${session.userProfile.uid}, 昵称=${session.userProfile.screenName})",
            )
        } else {
            _currentSession.value = null
            _authState.value = AuthState.Unauthenticated
        }
    }

    private fun persistLocked(session: WeiboSession) {
        val rawJson = json.encodeToString(session)
        val encrypted = KeystoreCrypto.encrypt(rawJson)
        val tempFile = File(secureDir, "session.enc.tmp")
        tempFile.writeText(encrypted, Charsets.UTF_8)
        if (!tempFile.renameTo(sessionFile)) {
            sessionFile.writeText(encrypted, Charsets.UTF_8)
            tempFile.delete()
        }
    }

    companion object {
        fun normalizeCookieHeader(raw: String): String {
            if (raw.isBlank()) return ""
            val map = LinkedHashMap<String, String>()
            raw.replace("\r", "")
                .replace("\n", ";")
                .split(";")
                .forEach { part ->
                    val trimmed = part.trim()
                    val idx = trimmed.indexOf('=')
                    if (idx > 0) {
                        val key = trimmed.substring(0, idx).trim()
                        val value = trimmed.substring(idx + 1).trim()
                        if (key.isNotEmpty()) {
                            map[key] = value
                        }
                    }
                }
            return map.entries.joinToString("; ") { "${it.key}=${it.value}" }
        }

        fun mergeCookieHeaders(existing: String, incoming: String): String {
            val map = LinkedHashMap<String, String>()
            fun ingest(raw: String) {
                raw.replace("\r", "")
                    .replace("\n", ";")
                    .split(";")
                    .forEach { part ->
                        val trimmed = part.trim()
                        val idx = trimmed.indexOf('=')
                        if (idx > 0) {
                            val key = trimmed.substring(0, idx).trim()
                            val value = trimmed.substring(idx + 1).trim()
                            if (key.isNotEmpty()) {
                                map[key] = value
                            }
                        }
                    }
            }
            ingest(existing)
            ingest(incoming)
            return map.entries.joinToString("; ") { "${it.key}=${it.value}" }
        }

        fun extractCookieValue(cookieHeader: String, key: String): String? {
            if (cookieHeader.isBlank()) return null
            return cookieHeader.split(";")
                .map { it.trim() }
                .firstOrNull { it.startsWith("$key=", ignoreCase = true) }
                ?.substringAfter("=")
                ?.trim()
                ?.takeIf { it.isNotBlank() }
        }

        fun mergeSetCookieHeaders(existing: String, setCookieHeaders: List<String>): String {
            if (setCookieHeaders.isEmpty()) return existing
            val pairs = setCookieHeaders.mapNotNull { header ->
                header.substringBefore(";").trim().takeIf { it.contains("=") }
            }
            if (pairs.isEmpty()) return existing
            return mergeCookieHeaders(existing, pairs.joinToString("; "))
        }
    }
}
