package com.ojo.app.data.network

import android.os.SystemClock
import com.ojo.app.data.session.SessionStorage
import com.ojo.app.data.session.UserProfile
import com.ojo.app.data.session.WeiboSession
import com.ojo.app.diagnostics.OjoAppLogger
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.longOrNull
import okhttp3.FormBody
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.MultipartBody
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.io.IOException
import java.util.concurrent.TimeUnit

/**
 * Unified Weibo OkHttp client with:
 * - Dual-domain Cookie (`m.weibo.cn` + `weibo.com`) & `X-XSRF-TOKEN` (`st`) injection
 * - Mobile (`MWeibo-Pwa: 1`, mobile UA, Referer) & Desktop headers verified against OpenWeibo / weiboX
 * - Automatic `Set-Cookie` harvesting back into Keystore-encrypted [SessionStorage]
 * - Global risk-control / slider-captcha interception via [CaptchaManager] with suspend & auto-retry
 * - Structured request latency / failure / risk-control logging via [OjoAppLogger]
 */
class WeiboHttpClient(
    private val sessionStorage: SessionStorage,
    val captchaManager: CaptchaManager,
    val postChangeBus: PostChangeBus = PostChangeBus(),
    val okHttpClient: OkHttpClient = defaultOkHttpClient(),
) {
    val json: Json = Json {
        ignoreUnknownKeys = true
        isLenient = true
    }

    suspend fun getMobileJson(
        pathOrUrl: String,
        referer: String = MOBILE_ORIGIN_REFERER,
        overrideCookies: String? = null,
        allowCaptchaRetry: Boolean = true,
    ): JsonElement = executeWithRiskRetry(
        domain = WeiboDomain.MOBILE,
        url = resolveMobileUrl(pathOrUrl),
        allowCaptchaRetry = allowCaptchaRetry,
    ) {
        val session = sessionStorage.getSessionSnapshot()
        val cookies = SessionStorage.normalizeCookieHeader(
            overrideCookies ?: session?.mobileCookies.orEmpty(),
        )
        val xsrf = session?.xsrfToken?.takeIf { it.isNotBlank() }
            ?: SessionStorage.extractCookieValue(cookies, "XSRF-TOKEN").orEmpty()
        val cookieHeader = if (xsrf.isNotBlank() && SessionStorage.extractCookieValue(cookies, "XSRF-TOKEN") == null) {
            SessionStorage.mergeCookieHeaders(cookies, "XSRF-TOKEN=$xsrf")
        } else {
            cookies
        }

        Request.Builder()
            .url(resolveMobileUrl(pathOrUrl))
            .get()
            .header("User-Agent", MOBILE_USER_AGENT)
            .header("Accept", ACCEPT_JSON)
            .header("Accept-Language", ACCEPT_LANGUAGE)
            .header("Referer", referer)
            .header("Origin", MOBILE_ORIGIN)
            .header("X-Requested-With", X_REQUESTED_WITH)
            .header("MWeibo-Pwa", "1")
            .apply {
                if (cookieHeader.isNotBlank()) {
                    header("Cookie", cookieHeader)
                }
                if (xsrf.isNotBlank()) {
                    header("X-XSRF-TOKEN", xsrf)
                }
            }
            .build()
    }

    suspend fun postMobileForm(
        pathOrUrl: String,
        params: Map<String, String>,
        referer: String = MOBILE_ORIGIN_REFERER,
        requireWriteToken: Boolean = true,
        allowCaptchaRetry: Boolean = true,
    ): JsonElement {
        var token = if (requireWriteToken) {
            ensureWriteToken(forceRefresh = false)
        } else {
            sessionStorage.getSessionSnapshot()?.xsrfToken.orEmpty()
        }

        suspend fun executeOnce(activeToken: String): JsonElement = executeWithRiskRetry(
            domain = WeiboDomain.MOBILE,
            url = resolveMobileUrl(pathOrUrl),
            allowCaptchaRetry = allowCaptchaRetry,
        ) {
            val session = sessionStorage.getSessionSnapshot()
            val cookies = SessionStorage.normalizeCookieHeader(session?.mobileCookies.orEmpty())
            val effectiveToken = activeToken.ifBlank {
                SessionStorage.extractCookieValue(cookies, "XSRF-TOKEN").orEmpty()
            }
            val cookieHeader = if (effectiveToken.isNotBlank()) {
                SessionStorage.mergeCookieHeaders(cookies, "XSRF-TOKEN=$effectiveToken")
            } else {
                cookies
            }
            val formBuilder = FormBody.Builder()
            params.forEach { (k, v) -> formBuilder.add(k, v) }
            if (requireWriteToken && effectiveToken.isNotBlank() && !params.containsKey("st")) {
                formBuilder.add("st", effectiveToken)
            }

            Request.Builder()
                .url(resolveMobileUrl(pathOrUrl))
                .post(formBuilder.build())
                .header("User-Agent", MOBILE_USER_AGENT)
                .header("Accept", ACCEPT_JSON)
                .header("Accept-Language", ACCEPT_LANGUAGE)
                .header("Referer", referer)
                .header("Origin", MOBILE_ORIGIN)
                .header("X-Requested-With", X_REQUESTED_WITH)
                .header("MWeibo-Pwa", "1")
                .apply {
                    if (cookieHeader.isNotBlank()) {
                        header("Cookie", cookieHeader)
                    }
                    if (effectiveToken.isNotBlank()) {
                        header("X-XSRF-TOKEN", effectiveToken)
                    }
                }
                .build()
        }

        val firstResult = executeOnce(token)
        if (!requireWriteToken) return firstResult

        val rootObj = firstResult as? JsonObject
        val ok = rootObj?.intField("ok")
        val msg = rootObj?.strField("msg", "message").orEmpty()
        val looksLikeStaleToken = ok == 0 && (
            msg.contains("st", ignoreCase = true) ||
                msg.contains("token", ignoreCase = true) ||
                msg.contains("验证") ||
                msg.contains("非法") ||
                msg.contains("过期") ||
                msg.contains("参数")
            )
        if (looksLikeStaleToken) {
            OjoAppLogger.w("HTTP", "写操作令牌可能已失效 ($msg)，正在刷新 /api/config 后重试")
            token = ensureWriteToken(forceRefresh = true)
            return executeOnce(token)
        }
        return firstResult
    }

    suspend fun getDesktopJson(
        pathOrUrl: String,
        referer: String = DESKTOP_ORIGIN_REFERER,
        overrideCookies: String? = null,
        allowCaptchaRetry: Boolean = true,
    ): JsonElement {
        val prewarmedXsrf = if (overrideCookies.isNullOrBlank()) {
            ensureDesktopXsrfToken(forceRefresh = false)
        } else {
            SessionStorage.extractCookieValue(overrideCookies, "XSRF-TOKEN").orEmpty()
        }
        return executeWithRiskRetry(
            domain = WeiboDomain.DESKTOP,
            url = resolveDesktopUrl(pathOrUrl),
            allowCaptchaRetry = allowCaptchaRetry,
        ) {
            val session = sessionStorage.getSessionSnapshot()
            val rawCookies = overrideCookies
                ?: session?.desktopCookies?.takeIf { it.isNotBlank() }
                ?: session?.mobileCookies.orEmpty()
            val normalized = SessionStorage.normalizeCookieHeader(rawCookies)
            val xsrf = prewarmedXsrf.ifBlank {
                SessionStorage.extractCookieValue(normalized, "XSRF-TOKEN").orEmpty()
            }
            val cookies = if (
                xsrf.isNotBlank() &&
                SessionStorage.extractCookieValue(normalized, "XSRF-TOKEN") == null
            ) {
                SessionStorage.mergeCookieHeaders(normalized, "XSRF-TOKEN=$xsrf")
            } else {
                normalized
            }

            Request.Builder()
                .url(resolveDesktopUrl(pathOrUrl))
                .get()
                .header("User-Agent", DESKTOP_USER_AGENT)
                .header("Accept", ACCEPT_JSON)
                .header("Accept-Language", ACCEPT_LANGUAGE)
                .header("Referer", referer)
                .header("X-Requested-With", X_REQUESTED_WITH)
                .apply {
                    if (cookies.isNotBlank()) {
                        header("Cookie", cookies)
                    }
                    if (xsrf.isNotBlank()) {
                        header("X-XSRF-TOKEN", xsrf)
                    }
                }
                .build()
        }
    }

    suspend fun postDesktopJson(
        pathOrUrl: String,
        jsonBody: String,
        referer: String = DESKTOP_ORIGIN_REFERER,
        requireXsrf: Boolean = true,
        allowCaptchaRetry: Boolean = true,
    ): JsonElement {
        var xsrfToken = if (requireXsrf) ensureDesktopXsrfToken(forceRefresh = false) else ""

        suspend fun executeOnce(activeXsrf: String): JsonElement = executeWithRiskRetry(
            domain = WeiboDomain.DESKTOP,
            url = resolveDesktopUrl(pathOrUrl),
            allowCaptchaRetry = allowCaptchaRetry,
        ) {
            val session = sessionStorage.getSessionSnapshot()
            val rawCookies = session?.desktopCookies?.takeIf { it.isNotBlank() }
                ?: session?.mobileCookies.orEmpty()
            val normalized = SessionStorage.normalizeCookieHeader(rawCookies)
            val effectiveXsrf = activeXsrf.ifBlank {
                SessionStorage.extractCookieValue(normalized, "XSRF-TOKEN").orEmpty()
            }
            val cookieHeader = if (
                effectiveXsrf.isNotBlank() &&
                SessionStorage.extractCookieValue(normalized, "XSRF-TOKEN") == null
            ) {
                SessionStorage.mergeCookieHeaders(normalized, "XSRF-TOKEN=$effectiveXsrf")
            } else {
                normalized
            }

            Request.Builder()
                .url(resolveDesktopUrl(pathOrUrl))
                .post(jsonBody.toRequestBody(JSON_MEDIA_TYPE))
                .header("User-Agent", DESKTOP_USER_AGENT)
                .header("Accept", ACCEPT_JSON)
                .header("Accept-Language", ACCEPT_LANGUAGE)
                .header("Referer", referer)
                .header("Origin", DESKTOP_ORIGIN)
                .header("X-Requested-With", X_REQUESTED_WITH)
                .apply {
                    if (cookieHeader.isNotBlank()) {
                        header("Cookie", cookieHeader)
                    }
                    if (effectiveXsrf.isNotBlank()) {
                        header("X-XSRF-TOKEN", effectiveXsrf)
                    }
                }
                .build()
        }

        val first = executeOnce(xsrfToken)
        if (!requireXsrf) return first

        val rootObj = first as? JsonObject
        val ok = rootObj?.intField("ok")
        val msg = rootObj?.strField("msg", "message").orEmpty()
        val staleToken = ok == 0 && (
            msg.contains("token", ignoreCase = true) ||
                msg.contains("xsrf", ignoreCase = true) ||
                msg.contains("验证") ||
                msg.contains("非法") ||
                msg.contains("过期")
            )
        if (staleToken) {
            OjoAppLogger.w("HTTP", "桌面端 XSRF-TOKEN 可能失效 ($msg)，自动刷新后重试")
            xsrfToken = ensureDesktopXsrfToken(forceRefresh = true)
            return executeOnce(xsrfToken)
        }
        return first
    }

    suspend fun postDesktopForm(
        pathOrUrl: String,
        params: Map<String, String>,
        referer: String = DESKTOP_ORIGIN_REFERER,
        requireXsrf: Boolean = true,
        allowCaptchaRetry: Boolean = true,
    ): JsonElement {
        var xsrfToken = if (requireXsrf) ensureDesktopXsrfToken(forceRefresh = false) else ""

        suspend fun executeOnce(activeXsrf: String): JsonElement = executeWithRiskRetry(
            domain = WeiboDomain.DESKTOP,
            url = resolveDesktopUrl(pathOrUrl),
            allowCaptchaRetry = allowCaptchaRetry,
        ) {
            val session = sessionStorage.getSessionSnapshot()
            val rawCookies = session?.desktopCookies?.takeIf { it.isNotBlank() }
                ?: session?.mobileCookies.orEmpty()
            val normalized = SessionStorage.normalizeCookieHeader(rawCookies)
            val effectiveXsrf = activeXsrf.ifBlank {
                SessionStorage.extractCookieValue(normalized, "XSRF-TOKEN").orEmpty()
            }
            val cookieHeader = if (
                effectiveXsrf.isNotBlank() &&
                SessionStorage.extractCookieValue(normalized, "XSRF-TOKEN") == null
            ) {
                SessionStorage.mergeCookieHeaders(normalized, "XSRF-TOKEN=$effectiveXsrf")
            } else {
                normalized
            }
            val formBuilder = FormBody.Builder()
            params.forEach { (k, v) -> formBuilder.add(k, v) }

            Request.Builder()
                .url(resolveDesktopUrl(pathOrUrl))
                .post(formBuilder.build())
                .header("User-Agent", DESKTOP_USER_AGENT)
                .header("Accept", ACCEPT_JSON)
                .header("Accept-Language", ACCEPT_LANGUAGE)
                .header("Referer", referer)
                .header("Origin", DESKTOP_ORIGIN)
                .header("X-Requested-With", X_REQUESTED_WITH)
                .apply {
                    if (cookieHeader.isNotBlank()) {
                        header("Cookie", cookieHeader)
                    }
                    if (effectiveXsrf.isNotBlank()) {
                        header("X-XSRF-TOKEN", effectiveXsrf)
                    }
                }
                .build()
        }

        val first = executeOnce(xsrfToken)
        if (!requireXsrf) return first

        val rootObj = first as? JsonObject
        val ok = rootObj?.intField("ok")
        val msg = rootObj?.strField("msg", "message").orEmpty()
        val staleToken = ok == 0 && (
            msg.contains("token", ignoreCase = true) ||
                msg.contains("xsrf", ignoreCase = true) ||
                msg.contains("验证") ||
                msg.contains("非法") ||
                msg.contains("过期")
            )
        if (staleToken) {
            OjoAppLogger.w("HTTP", "桌面端 XSRF-TOKEN 可能失效 ($msg)，自动刷新后重试")
            xsrfToken = ensureDesktopXsrfToken(forceRefresh = true)
            return executeOnce(xsrfToken)
        }
        return first
    }

    suspend fun ensureDesktopXsrfToken(forceRefresh: Boolean = false): String = withContext(Dispatchers.IO) {
        val current = sessionStorage.getSessionSnapshot()
        val existingCookies = current?.desktopCookies?.takeIf { it.isNotBlank() }
            ?: current?.mobileCookies.orEmpty()
        if (!forceRefresh) {
            val cached = SessionStorage.extractCookieValue(existingCookies, "XSRF-TOKEN")
            if (!cached.isNullOrBlank()) return@withContext cached
        }

        // Warm up weibo.com session to harvest a fresh XSRF-TOKEN via Set-Cookie
        runCatching {
            val req = Request.Builder()
                .url(DESKTOP_ORIGIN_REFERER)
                .get()
                .header("User-Agent", DESKTOP_USER_AGENT)
                .header("Accept", "text/html,application/xhtml+xml,application/xml;q=0.9,*/*;q=0.8")
                .header("Accept-Language", ACCEPT_LANGUAGE)
                .apply {
                    if (existingCookies.isNotBlank()) {
                        header("Cookie", existingCookies)
                    }
                }
                .build()
            okHttpClient.newCall(req).execute().use { resp ->
                val setCookies = resp.headers.values("Set-Cookie")
                if (setCookies.isNotEmpty()) {
                    harvestResponseCookies(WeiboDomain.DESKTOP, setCookies)
                }
            }
        }.onFailure { t ->
            OjoAppLogger.d("HTTP", "预热 weibo.com XSRF-TOKEN 失败: ${t.message}")
        }

        val refreshed = sessionStorage.getSessionSnapshot()?.desktopCookies.orEmpty()
        SessionStorage.extractCookieValue(refreshed, "XSRF-TOKEN")
            ?: SessionStorage.extractCookieValue(existingCookies, "XSRF-TOKEN")
            ?: current?.xsrfToken.orEmpty()
    }

    fun getCachedUid(): String =
        sessionStorage.getSessionSnapshot()?.userProfile?.uid?.trim().orEmpty()

    /**
     * Resolves the currently logged-in user's UID from local session cache,
     * falling back to `GET /api/config` and persisting it back into [SessionStorage] if absent.
     */
    suspend fun resolveCurrentUid(): String {
        val current = sessionStorage.getSessionSnapshot()
        val cachedUid = current?.userProfile?.uid?.trim().orEmpty()
        if (cachedUid.isNotBlank()) return cachedUid

        val configRoot = getMobileJson("/api/config")
        val data = (configRoot as? JsonObject)?.get("data") as? JsonObject
        val userObj = data?.get("user") as? JsonObject
        val resolvedUid = data?.strField("uid").orEmpty().ifBlank {
            userObj?.strField("idstr", "id").orEmpty()
        }
        if (resolvedUid.isNotBlank() && current != null) {
            sessionStorage.updateUserProfile(current.userProfile.copy(uid = resolvedUid))
            OjoAppLogger.i("Session", "通过 /api/config 补全并缓存当前账号 uid=$resolvedUid")
        }
        return resolvedUid
    }

    /**
     * Validates harvested dual-domain cookies via `https://m.weibo.cn/api/config` and
     * builds a full [WeiboSession] including write token `st` and basic [UserProfile].
     */
    suspend fun validateLogin(
        rawMobileCookies: String,
        rawDesktopCookies: String = "",
    ): WeiboSession = withContext(Dispatchers.IO) {
        val mobileCookies = SessionStorage.normalizeCookieHeader(rawMobileCookies)
        val desktopCookies = SessionStorage.normalizeCookieHeader(rawDesktopCookies)
        if (mobileCookies.isBlank()) {
            throw WeiboAuthExpiredException("Cookie 不能为空")
        }

        val configRoot = getMobileJson(
            pathOrUrl = "/api/config",
            overrideCookies = mobileCookies,
            allowCaptchaRetry = false,
        )
        val data = (configRoot as? JsonObject)?.get("data") as? JsonObject
            ?: throw WeiboAuthExpiredException("微博未返回登录配置信息，请重试")

        val isLoggedIn = data.boolField("login") == true ||
            data.strField("login").equals("true", ignoreCase = true)
        if (!isLoggedIn) {
            throw WeiboAuthExpiredException("当前 Cookie 未处于登录状态，请重新登录")
        }

        val userObj = data["user"] as? JsonObject
        val uid = data.strField("uid").ifBlank {
            userObj?.strField("idstr", "id").orEmpty()
        }
        if (uid.isBlank()) {
            throw WeiboAuthExpiredException("未能读取微博 UID，请重试")
        }

        val stToken = data.strField("st", "stoken").ifBlank {
            SessionStorage.extractCookieValue(mobileCookies, "XSRF-TOKEN").orEmpty()
        }

        val detailedUser = if (userObj == null || userObj.strField("screen_name").isBlank()) {
            fetchUserProfileObject(uid, mobileCookies) ?: userObj
        } else {
            userObj
        }

        val profile = UserProfile(
            uid = uid,
            screenName = detailedUser?.strField("screen_name", "name").orEmpty().ifBlank { "微博用户" },
            avatarUrl = normalizeMediaUrl(
                detailedUser?.strField("avatar_hd", "avatar_large", "profile_image_url").orEmpty(),
            ),
            description = detailedUser?.strField("description").orEmpty(),
            followingCount = detailedUser?.longField("follow_count", "following_count", "friends_count") ?: 0L,
            followersCount = detailedUser?.longField("followers_count") ?: 0L,
            statusesCount = detailedUser?.longField("statuses_count") ?: 0L,
            verified = detailedUser?.boolField("verified") == true,
            verifiedReason = detailedUser?.strField("verified_reason").orEmpty(),
        )

        WeiboSession(
            mobileCookies = mobileCookies,
            desktopCookies = desktopCookies,
            xsrfToken = stToken,
            userProfile = profile,
            updatedAtMillis = System.currentTimeMillis(),
        )
    }

    suspend fun ensureWriteToken(forceRefresh: Boolean = false): String {
        val current = sessionStorage.getSessionSnapshot()
        if (!forceRefresh && current != null && current.xsrfToken.isNotBlank()) {
            return current.xsrfToken
        }
        val configRoot = getMobileJson("/api/config")
        val data = (configRoot as? JsonObject)?.get("data") as? JsonObject
        val login = data?.boolField("login") == true ||
            data?.strField("login").equals("true", ignoreCase = true) ||
            data?.strField("uid").orEmpty().isNotBlank()
        if (!login) {
            sessionStorage.markExpired("写入令牌校验失败，登录状态已过期")
            throw WeiboAuthExpiredException()
        }
        val freshToken = data?.strField("st", "stoken").orEmpty()
        if (freshToken.isNotBlank()) {
            sessionStorage.updateCookies(xsrfToken = freshToken, source = "api/config")
            return freshToken
        }
        val cookieToken = current?.mobileCookies?.let { SessionStorage.extractCookieValue(it, "XSRF-TOKEN") }
        if (!cookieToken.isNullOrBlank()) {
            sessionStorage.updateCookies(xsrfToken = cookieToken, source = "cookie_fallback")
            return cookieToken
        }
        throw WeiboAuthExpiredException("缺少写操作令牌 st，请重新登录")
    }

    suspend fun createComment(
        postId: String,
        content: String,
        mid: String = postId,
        picId: String? = null,
    ): JsonObject {
        val safeMid = mid.ifBlank { postId }
        val params = buildMap {
            put("id", postId)
            put("mid", safeMid)
            put("content", content)
            if (!picId.isNullOrBlank()) {
                put("pic_id", picId)
            }
        }
        val root = postMobileForm(
            pathOrUrl = "https://m.weibo.cn/api/comments/create",
            params = params,
            referer = "https://m.weibo.cn/detail/$safeMid",
            requireWriteToken = true,
            allowCaptchaRetry = true,
        )
        return requireSuccessWriteResponse(root, "发表评论失败")
    }

    suspend fun replyComment(
        postId: String,
        cid: String,
        content: String,
        mid: String = postId,
        withoutMention: Boolean = false,
        picId: String? = null,
    ): JsonObject {
        val safeMid = mid.ifBlank { postId }
        val params = buildMap {
            put("id", postId)
            put("mid", safeMid)
            put("cid", cid)
            put("reply", cid)
            put("content", content)
            if (withoutMention) {
                put("without_mention", "1")
            }
            if (!picId.isNullOrBlank()) {
                put("pic_id", picId)
            }
        }
        val root = postMobileForm(
            pathOrUrl = "https://m.weibo.cn/api/comments/reply",
            params = params,
            referer = "https://m.weibo.cn/detail/$safeMid",
            requireWriteToken = true,
            allowCaptchaRetry = true,
        )
        return requireSuccessWriteResponse(root, "回复评论失败")
    }

    suspend fun uploadCommentPic(imageBytes: ByteArray): String {
        val uploadUrl = "https://m.weibo.cn/api/statuses/uploadPic"
        var token = ensureWriteToken(forceRefresh = false)

        suspend fun executeOnce(activeToken: String): JsonElement = executeWithRiskRetry(
            domain = WeiboDomain.MOBILE,
            url = uploadUrl,
            allowCaptchaRetry = true,
        ) {
            val session = sessionStorage.getSessionSnapshot()
            val cookies = SessionStorage.normalizeCookieHeader(session?.mobileCookies.orEmpty())
            val effectiveToken = activeToken.ifBlank {
                SessionStorage.extractCookieValue(cookies, "XSRF-TOKEN").orEmpty()
            }
            val cookieHeader = if (effectiveToken.isNotBlank()) {
                SessionStorage.mergeCookieHeaders(cookies, "XSRF-TOKEN=$effectiveToken")
            } else {
                cookies
            }
            val bodyBuilder = MultipartBody.Builder()
                .setType(MultipartBody.FORM)
                .addFormDataPart("type", "json")
                .addFormDataPart(
                    "pic",
                    "comment_pic.jpg",
                    imageBytes.toRequestBody("image/jpeg".toMediaType()),
                )
            if (effectiveToken.isNotBlank()) {
                bodyBuilder.addFormDataPart("st", effectiveToken)
            }

            Request.Builder()
                .url(uploadUrl)
                .post(bodyBuilder.build())
                .header("User-Agent", MOBILE_USER_AGENT)
                .header("Accept", ACCEPT_JSON)
                .header("Accept-Language", ACCEPT_LANGUAGE)
                .header("Referer", MOBILE_ORIGIN_REFERER)
                .header("Origin", MOBILE_ORIGIN)
                .header("X-Requested-With", X_REQUESTED_WITH)
                .header("MWeibo-Pwa", "1")
                .apply {
                    if (cookieHeader.isNotBlank()) {
                        header("Cookie", cookieHeader)
                    }
                    if (effectiveToken.isNotBlank()) {
                        header("X-XSRF-TOKEN", effectiveToken)
                    }
                }
                .build()
        }

        val firstResult = executeOnce(token)
        val firstObj = firstResult as? JsonObject
        val firstOk = firstObj?.intField("ok")
        val firstMsg = firstObj?.strField("msg", "message").orEmpty()
        val staleToken = firstOk == 0 && (
            firstMsg.contains("st", ignoreCase = true) ||
                firstMsg.contains("token", ignoreCase = true) ||
                firstMsg.contains("验证") ||
                firstMsg.contains("非法") ||
                firstMsg.contains("过期")
            )
        val finalResult = if (staleToken) {
            token = ensureWriteToken(forceRefresh = true)
            executeOnce(token)
        } else {
            firstResult
        }

        val obj = finalResult as? JsonObject ?: error("评论配图上传失败")
        val picId = obj.strField("pic_id").ifBlank {
            (obj["data"] as? JsonObject)?.strField("pic_id").orEmpty()
        }
        if (picId.isBlank()) {
            val msg = obj.strField("msg", "message")
            error(msg.ifBlank { "未返回图片 pic_id，上传失败" })
        }
        return picId
    }

    suspend fun repostPost(
        postId: String,
        content: String,
        dualComment: Boolean = false,
        mid: String = postId,
    ): JsonObject {
        val safeMid = mid.ifBlank { postId }
        val root = postMobileForm(
            pathOrUrl = "https://m.weibo.cn/api/statuses/repost",
            params = mapOf(
                "id" to postId,
                "mid" to safeMid,
                "content" to content,
                "is_comment" to if (dualComment) "1" else "0",
            ),
            referer = "https://m.weibo.cn/detail/$safeMid",
            requireWriteToken = true,
            allowCaptchaRetry = true,
        )
        return requireSuccessWriteResponse(root, "转发微博失败")
    }

    suspend fun setAttitude(
        postId: String,
        like: Boolean,
        mid: String = postId,
    ): JsonObject {
        val safeMid = mid.ifBlank { postId }
        val endpoint = if (like) {
            "https://m.weibo.cn/api/attitudes/create"
        } else {
            "https://m.weibo.cn/api/attitudes/destroy"
        }
        val root = postMobileForm(
            pathOrUrl = endpoint,
            params = mapOf(
                "id" to postId,
                "attitude" to "heart",
            ),
            referer = "https://m.weibo.cn/detail/$safeMid",
            requireWriteToken = true,
            allowCaptchaRetry = true,
        )
        val obj = root as? JsonObject ?: error(if (like) "点赞失败" else "取消点赞失败")
        val ok = obj.intField("ok")
        val msg = obj.strField("msg", "message")
        val alreadyDone = (like && msg.contains("已赞")) || (!like && msg.contains("未赞"))
        if (ok != 1 && !alreadyDone) {
            error(msg.ifBlank { if (like) "点赞失败" else "取消点赞失败" })
        }
        return obj
    }

    suspend fun likeComment(
        commentId: String,
        postId: String,
        like: Boolean,
        mid: String = postId,
    ): JsonObject {
        val safeMid = mid.ifBlank { postId }
        val mobileAttempt = runCatching {
            val root = postMobileForm(
                pathOrUrl = "https://m.weibo.cn/api/comments/like",
                params = mapOf(
                    "id" to commentId,
                    "type" to "comment",
                ),
                referer = "https://m.weibo.cn/detail/$safeMid",
                requireWriteToken = true,
                allowCaptchaRetry = true,
            )
            val obj = root as? JsonObject ?: error(if (like) "评论点赞失败" else "取消评论赞失败")
            val ok = obj.intField("ok")
            val msg = obj.strField("msg", "message")
            val alreadyDone = (like && msg.contains("已赞")) || (!like && msg.contains("未赞"))
            if (ok != 1 && !alreadyDone) {
                error(msg.ifBlank { if (like) "评论点赞失败" else "取消评论赞失败" })
            }
            obj
        }
        if (mobileAttempt.isSuccess) return mobileAttempt.getOrThrow()

        val desktopRoot = postDesktopJson(
            pathOrUrl = "https://weibo.com/ajax/statuses/likeComment",
            jsonBody = """{"id":"$commentId","type":"comment"}""",
            referer = DESKTOP_ORIGIN_REFERER,
            requireXsrf = true,
            allowCaptchaRetry = true,
        )
        val obj = desktopRoot as? JsonObject
            ?: throw (mobileAttempt.exceptionOrNull() ?: IllegalStateException("评论点赞失败"))
        val ok = obj.intField("ok")
        val msg = obj.strField("msg", "message")
        val alreadyDone = (like && msg.contains("已赞")) || (!like && msg.contains("未赞"))
        if (ok != 1 && !alreadyDone) {
            error(msg.ifBlank { mobileAttempt.exceptionOrNull()?.message ?: "评论点赞失败" })
        }
        return obj
    }

    suspend fun followUser(uid: String): JsonObject = setFriendship(uid = uid, follow = true)

    suspend fun unfollowUser(uid: String): JsonObject = setFriendship(uid = uid, follow = false)

    /**
     * Deletes a user-created custom following group via `POST https://weibo.com/ajax/profile/destroyGroup`.
     * Sends both `list_id` and `id` fields for compatibility and validates `ok == 1` strictly.
     */
    suspend fun destroyUserGroup(listId: String): JsonObject = withContext(Dispatchers.IO) {
        val safeListId = listId.trim()
        require(safeListId.isNotBlank()) { "分组 ID 不能为空" }

        val endpoint = "https://weibo.com/ajax/profile/destroyGroup"
        val jsonBody = """{"list_id":"$safeListId","id":"$safeListId"}"""

        var xsrfToken = ensureDesktopXsrfToken(forceRefresh = false)
        var lastErrorMsg = ""

        for (attempt in 0..1) {
            val session = sessionStorage.getSessionSnapshot()
            val rawCookies = session?.desktopCookies?.takeIf { it.isNotBlank() }
                ?: session?.mobileCookies.orEmpty()
            val normalized = SessionStorage.normalizeCookieHeader(rawCookies)
            val effectiveXsrf = xsrfToken.ifBlank {
                SessionStorage.extractCookieValue(normalized, "XSRF-TOKEN").orEmpty()
            }
            val cookieHeader = if (
                effectiveXsrf.isNotBlank() &&
                SessionStorage.extractCookieValue(normalized, "XSRF-TOKEN") == null
            ) {
                SessionStorage.mergeCookieHeaders(normalized, "XSRF-TOKEN=$effectiveXsrf")
            } else {
                normalized
            }

            val req = Request.Builder()
                .url(endpoint)
                .post(jsonBody.toRequestBody(JSON_MEDIA_TYPE))
                .header("User-Agent", DESKTOP_USER_AGENT)
                .header("Accept", ACCEPT_JSON)
                .header("Accept-Language", ACCEPT_LANGUAGE)
                .header("Referer", DESKTOP_ORIGIN_REFERER)
                .header("Origin", DESKTOP_ORIGIN)
                .header("X-Requested-With", X_REQUESTED_WITH)
                .apply {
                    if (cookieHeader.isNotBlank()) header("Cookie", cookieHeader)
                    if (effectiveXsrf.isNotBlank()) header("X-XSRF-TOKEN", effectiveXsrf)
                }
                .build()

            val startMs = SystemClock.elapsedRealtime()
            val (statusCode, setCookies, bodyText) = okHttpClient.newCall(req).execute().use { resp ->
                Triple(resp.code, resp.headers.values("Set-Cookie"), resp.body?.string().orEmpty())
            }
            val costMs = SystemClock.elapsedRealtime() - startMs

            if (setCookies.isNotEmpty()) {
                harvestResponseCookies(WeiboDomain.DESKTOP, setCookies)
            }

            if (statusCode !in 200..299) {
                val snippet = sanitizeResponseSnippet(bodyText)
                OjoAppLogger.w(
                    "FeedGroup",
                    "删除自定义分组失败: listId=$safeListId HTTP=$statusCode (${costMs}ms) resp=$snippet",
                )
                error("删除分组失败 (HTTP $statusCode)")
            }

            val obj = runCatching { json.parseToJsonElement(bodyText.trim()) as? JsonObject }.getOrNull()
            if (obj == null) {
                val snippet = sanitizeResponseSnippet(bodyText)
                OjoAppLogger.w(
                    "FeedGroup",
                    "删除自定义分组响应解析失败: listId=$safeListId HTTP=$statusCode (${costMs}ms) resp=$snippet",
                )
                error("删除分组失败：返回数据异常")
            }

            val ok = obj.intField("ok")
            val msg = obj.strField("msg", "message")
            if (ok == 1) {
                OjoAppLogger.i(
                    "FeedGroup",
                    "删除自定义分组成功: listId=$safeListId HTTP=$statusCode (${costMs}ms)",
                )
                return@withContext obj
            }

            lastErrorMsg = msg.ifBlank { "删除分组失败 (ok=${ok ?: "null"})" }
            val staleToken = attempt == 0 && (
                msg.contains("token", ignoreCase = true) ||
                    msg.contains("xsrf", ignoreCase = true) ||
                    msg.contains("验证") ||
                    msg.contains("非法") ||
                    msg.contains("过期")
                )
            if (staleToken) {
                OjoAppLogger.w(
                    "FeedGroup",
                    "删除自定义分组 XSRF-TOKEN 可能失效，刷新后重试: listId=$safeListId HTTP=$statusCode msg=$msg",
                )
                xsrfToken = ensureDesktopXsrfToken(forceRefresh = true)
                continue
            }

            OjoAppLogger.w(
                "FeedGroup",
                "删除自定义分组失败: listId=$safeListId HTTP=$statusCode ok=$ok msg=$msg (${costMs}ms)",
            )
            error(lastErrorMsg)
        }

        error(lastErrorMsg.ifBlank { "删除分组失败" })
    }

    private suspend fun setFriendship(
        uid: String,
        follow: Boolean,
    ): JsonObject {
        val safeUid = uid.trim()
        require(safeUid.isNotBlank()) { "目标用户 UID 不能为空" }
        val desktopEndpoint = if (follow) {
            "https://weibo.com/ajax/friendships/create"
        } else {
            "https://weibo.com/ajax/friendships/destory"
        }
        val desktopAttempt = runCatching {
            val root = postDesktopJson(
                pathOrUrl = desktopEndpoint,
                jsonBody = """{"friend_uid":"$safeUid"}""",
                referer = "https://weibo.com/u/$safeUid",
                requireXsrf = true,
                allowCaptchaRetry = true,
            )
            val obj = root as? JsonObject ?: error(if (follow) "关注失败" else "取消关注失败")
            val ok = obj.intField("ok")
            val msg = obj.strField("msg", "message")
            val alreadyDone = (follow && msg.contains("已关注")) || (!follow && msg.contains("未关注"))
            if (ok != null && ok != 1 && !alreadyDone) {
                error(msg.ifBlank { if (follow) "关注失败" else "取消关注失败" })
            }
            if (ok == null && obj["id"] == null && obj["idstr"] == null && obj["screen_name"] == null && !alreadyDone) {
                error(msg.ifBlank { if (follow) "关注失败" else "取消关注失败" })
            }
            obj
        }
        if (desktopAttempt.isSuccess) return desktopAttempt.getOrThrow()

        OjoAppLogger.w(
            "HTTP",
            "桌面端关注接口失败，回退移动端 uid=$safeUid follow=$follow: ${desktopAttempt.exceptionOrNull()?.message}",
        )
        val mobileEndpoint = if (follow) {
            "https://m.weibo.cn/api/friendships/create"
        } else {
            "https://m.weibo.cn/api/friendships/destory"
        }
        val mobileRoot = postMobileForm(
            pathOrUrl = mobileEndpoint,
            params = mapOf("uid" to safeUid),
            referer = "https://m.weibo.cn/u/$safeUid",
            requireWriteToken = true,
            allowCaptchaRetry = true,
        )
        val obj = mobileRoot as? JsonObject
            ?: throw (desktopAttempt.exceptionOrNull() ?: IllegalStateException(if (follow) "关注失败" else "取消关注失败"))
        val ok = obj.intField("ok")
        val msg = obj.strField("msg", "message")
        val alreadyDone = (follow && msg.contains("已关注")) || (!follow && msg.contains("未关注"))
        if (ok != 1 && !alreadyDone) {
            error(msg.ifBlank { desktopAttempt.exceptionOrNull()?.message ?: if (follow) "关注失败" else "取消关注失败" })
        }
        return obj
    }

    // --------------------------------------------------------- Personal Message Center & DM

    suspend fun fetchMessageComments(page: Int): JsonElement = getMobileJson(
        pathOrUrl = "https://m.weibo.cn/message/cmt?page=${page.coerceAtLeast(1)}",
        referer = "https://m.weibo.cn/message/cmt",
    )

    suspend fun fetchMessageLikes(page: Int): JsonElement = getMobileJson(
        pathOrUrl = "https://m.weibo.cn/message/attitude?page=${page.coerceAtLeast(1)}",
        referer = "https://m.weibo.cn/message/attitude",
    )

    suspend fun fetchMessageConversations(page: Int): JsonElement = getMobileJson(
        pathOrUrl = "https://m.weibo.cn/message/msglist?page=${page.coerceAtLeast(1)}",
        referer = "https://m.weibo.cn/message/msglist",
    )

    suspend fun fetchMessageMentions(page: Int): JsonElement = getMobileJson(
        pathOrUrl = "https://m.weibo.cn/message/mentionsAt?page=${page.coerceAtLeast(1)}",
        referer = "https://m.weibo.cn/message/mentionsAt",
    )

    suspend fun fetchChatHistory(
        targetUid: String,
        count: Int = 20,
        sinceId: String? = null,
    ): JsonElement {
        val safeUid = targetUid.trim()
        require(safeUid.isNotBlank()) { "私信对象 UID 不能为空" }
        val url = buildString {
            append("https://m.weibo.cn/api/chat/list?uid=").append(safeUid)
            append("&count=").append(count.coerceIn(1, 50))
            append("&unfollowing=0")
            val cleanSince = sinceId?.trim().orEmpty()
            if (cleanSince.isNotBlank() && cleanSince != "0") {
                append("&since_id=").append(cleanSince)
            }
        }
        return getMobileJson(
            pathOrUrl = url,
            referer = "https://m.weibo.cn/message/chat?uid=$safeUid",
        )
    }

    suspend fun sendDirectMessage(
        targetUid: String,
        content: String,
    ): JsonObject {
        val safeUid = targetUid.trim()
        val cleanContent = content.trim()
        require(safeUid.isNotBlank()) { "私信对象 UID 不能为空" }
        require(cleanContent.isNotEmpty()) { "私信内容不能为空" }

        val referer = "https://m.weibo.cn/message/chat?uid=$safeUid"
        val firstRoot = postMobileForm(
            pathOrUrl = "https://m.weibo.cn/api/chat/send",
            params = mapOf(
                "uid" to safeUid,
                "content" to cleanContent,
            ),
            referer = referer,
            requireWriteToken = true,
            allowCaptchaRetry = true,
        )

        val firstObj = firstRoot as? JsonObject
        val firstErrno = firstObj?.strField("errno").orEmpty()
        val finalRoot = if (firstErrno == "100006") {
            OjoAppLogger.w("Message", "私信发送返回 errno=100006，自动刷新 /api/config st 后重试")
            val freshSt = ensureWriteToken(forceRefresh = true)
            postMobileForm(
                pathOrUrl = "https://m.weibo.cn/api/chat/send",
                params = mapOf(
                    "uid" to safeUid,
                    "content" to cleanContent,
                    "st" to freshSt,
                ),
                referer = referer,
                requireWriteToken = true,
                allowCaptchaRetry = true,
            )
        } else {
            firstRoot
        }

        val obj = finalRoot as? JsonObject ?: error("私信发送失败，返回数据异常")
        val errno = obj.strField("errno")
        if (errno.isNotBlank() && errno != "0") {
            val msg = obj.strField("msg", "message", "extra")
            error(msg.ifBlank { "私信发送失败 ($errno)" })
        }
        val ok = obj.intField("ok")
        if (ok != 1) {
            val msg = obj.strField("msg", "message", "extra")
            error(msg.ifBlank { "私信发送失败" })
        }
        return obj
    }

    private fun requireSuccessWriteResponse(
        root: JsonElement,
        fallbackError: String,
    ): JsonObject {
        val obj = root as? JsonObject ?: error(fallbackError)
        val ok = obj.intField("ok")
        if (ok != 1) {
            val msg = obj.strField("msg", "message")
            error(msg.ifBlank { fallbackError })
        }
        return obj
    }

    private suspend fun fetchUserProfileObject(uid: String, mobileCookies: String): JsonObject? {
        return runCatching {
            val root = getMobileJson(
                pathOrUrl = "https://m.weibo.cn/api/container/getIndex?type=uid&value=$uid",
                overrideCookies = mobileCookies,
                allowCaptchaRetry = false,
            )
            ((root as? JsonObject)?.get("data") as? JsonObject)?.get("userInfo") as? JsonObject
        }.getOrNull()
    }

    private suspend fun executeWithRiskRetry(
        domain: WeiboDomain,
        url: String,
        allowCaptchaRetry: Boolean,
        buildRequest: () -> Request,
    ): JsonElement = withContext(Dispatchers.IO) {
        for (attempt in 0..1) {
            val request = buildRequest()
            val startMs = SystemClock.elapsedRealtime()
            val response = try {
                okHttpClient.newCall(request).execute()
            } catch (io: IOException) {
                val costMs = SystemClock.elapsedRealtime() - startMs
                OjoAppLogger.e("HTTP", "请求异常 (${costMs}ms) ${request.method} ${shortUrl(url)}", io)
                throw io
            }

            val costMs = SystemClock.elapsedRealtime() - startMs
            val statusCode = response.code
            val setCookies = response.headers.values("Set-Cookie")
            val bodyText = response.use { it.body?.string().orEmpty() }

            if (setCookies.isNotEmpty()) {
                harvestResponseCookies(domain, setCookies)
            }

            if (statusCode == 418 || statusCode == 432) {
                val captchaUrl = "https://m.weibo.cn/"
                OjoAppLogger.w("HTTP", "命中风控状态码 HTTP $statusCode (${costMs}ms) ${shortUrl(url)}")
                if (allowCaptchaRetry && attempt == 0) {
                    handleCaptchaAndRetry(captchaUrl, url, "触发微博频率/风控拦截 (HTTP $statusCode)")
                    continue
                }
                throw WeiboCaptchaRequiredException(captchaUrl, "触发微博风控拦截 (HTTP $statusCode)")
            }

            if (statusCode !in 200..299) {
                val snippet = sanitizeResponseSnippet(bodyText)
                OjoAppLogger.w(
                    "HTTP",
                    "HTTP $statusCode (${costMs}ms) ${request.method} ${shortUrl(url)} resp=$snippet",
                )
                throw WeiboApiException(statusCode, "网络请求失败 (HTTP $statusCode)")
            }

            val trimmed = bodyText.trim()
            if (trimmed.startsWith("<")) {
                val isCaptchaHtml = trimmed.contains("captcha", ignoreCase = true) ||
                    trimmed.contains("geetest", ignoreCase = true) ||
                    trimmed.contains("passport.weibo", ignoreCase = true)
                OjoAppLogger.w("HTTP", "返回非 JSON 网页内容 (${costMs}ms) ${shortUrl(url)} captcha=$isCaptchaHtml")
                if (isCaptchaHtml && allowCaptchaRetry && attempt == 0) {
                    handleCaptchaAndRetry(url, url, "接口返回安全验证页面")
                    continue
                }
                if (isCaptchaHtml) {
                    throw WeiboCaptchaRequiredException(url, "接口返回安全验证页面")
                }
                throw WeiboApiException(-1, "微博返回了非 JSON 数据，请稍后重试")
            }

            val element = try {
                json.parseToJsonElement(trimmed)
            } catch (t: Throwable) {
                OjoAppLogger.e("HTTP", "JSON 解析失败 (${costMs}ms) ${shortUrl(url)}", t)
                throw WeiboApiException(-1, "微博响应数据解析失败", t)
            }

            val rootObj = element as? JsonObject
            val ok = rootObj?.intField("ok")
            val code = rootObj?.intField("code")
            val resultFlag = rootObj?.boolField("result")
            val msg = rootObj?.strField("msg", "message").orEmpty()
            val redirectUrl = extractRiskUrl(rootObj)

            val isCaptchaSignal = isCaptchaRedirectUrl(redirectUrl) ||
                ((ok == -100 || code == -100) && redirectUrl.isNotBlank() && !isPureLoginUrl(redirectUrl))

            if (isCaptchaSignal) {
                val targetCaptchaUrl = redirectUrl.ifBlank { url }
                OjoAppLogger.w(
                    "HTTP",
                    "拦截风控验证 ok=$ok code=$code (${costMs}ms) ${shortUrl(url)} -> ${shortUrl(targetCaptchaUrl)}",
                )
                if (allowCaptchaRetry && attempt == 0) {
                    handleCaptchaAndRetry(
                        captchaUrl = targetCaptchaUrl,
                        triggerUrl = url,
                        message = msg.ifBlank { "触发微博安全验证 (ok=$ok)" },
                    )
                    continue
                }
                throw WeiboCaptchaRequiredException(targetCaptchaUrl, msg.ifBlank { "需要完成微博安全验证" })
            }

            if (ok == -100 || code == -100 || (ok == 0 && msg.contains("登录"))) {
                val reason = msg.ifBlank { "登录状态已过期，请重新登录" }
                OjoAppLogger.w("HTTP", "检测到登录态失效 ok=$ok code=$code (${costMs}ms) ${shortUrl(url)}: $reason")
                sessionStorage.markExpired(reason)
                throw WeiboAuthExpiredException(reason)
            }

            if ((ok != null && ok != 1) || resultFlag == false) {
                val snippet = sanitizeResponseSnippet(trimmed)
                OjoAppLogger.w(
                    "HTTP",
                    "${request.method} ${shortUrl(url)} -> $statusCode ok=$ok result=$resultFlag (${costMs}ms) resp=$snippet",
                )
            } else {
                OjoAppLogger.d("HTTP", "${request.method} ${shortUrl(url)} -> $statusCode (${costMs}ms)")
            }
            return@withContext element
        }
        throw WeiboApiException(-1, "请求重试已达上限")
    }

    private suspend fun handleCaptchaAndRetry(
        captchaUrl: String,
        triggerUrl: String,
        message: String,
    ) {
        when (val result = captchaManager.awaitVerification(captchaUrl, triggerUrl, message)) {
            is CaptchaResult.Resolved -> {
                if (
                    !result.updatedMobileCookies.isNullOrBlank() ||
                    !result.updatedDesktopCookies.isNullOrBlank() ||
                    !result.updatedXsrfToken.isNullOrBlank()
                ) {
                    sessionStorage.updateCookies(
                        mobileCookies = result.updatedMobileCookies,
                        desktopCookies = result.updatedDesktopCookies,
                        xsrfToken = result.updatedXsrfToken,
                        merge = true,
                        source = "captcha_resolved",
                    )
                }
            }

            CaptchaResult.Cancelled -> {
                throw WeiboCaptchaRequiredException(captchaUrl, "已取消安全验证")
            }

            is CaptchaResult.RetryLimitExceeded -> {
                throw WeiboCaptchaRequiredException(captchaUrl, result.reason)
            }
        }
    }

    private suspend fun harvestResponseCookies(
        domain: WeiboDomain,
        setCookies: List<String>,
    ) {
        val current = sessionStorage.getSessionSnapshot() ?: return
        when (domain) {
            WeiboDomain.MOBILE -> {
                val merged = SessionStorage.mergeSetCookieHeaders(current.mobileCookies, setCookies)
                val newXsrf = SessionStorage.extractCookieValue(merged, "XSRF-TOKEN")
                if (merged != current.mobileCookies || (!newXsrf.isNullOrBlank() && newXsrf != current.xsrfToken)) {
                    sessionStorage.updateCookies(
                        mobileCookies = merged,
                        xsrfToken = newXsrf,
                        merge = false,
                        source = "set_cookie_mobile",
                    )
                }
            }

            WeiboDomain.DESKTOP -> {
                val merged = SessionStorage.mergeSetCookieHeaders(current.desktopCookies, setCookies)
                if (merged != current.desktopCookies) {
                    sessionStorage.updateCookies(
                        desktopCookies = merged,
                        merge = false,
                        source = "set_cookie_desktop",
                    )
                }
            }
        }
    }

    private fun extractRiskUrl(root: JsonObject?): String {
        if (root == null) return ""
        val direct = root.strField("url")
        if (direct.isNotBlank()) return direct
        val data = root["data"] as? JsonObject
        return data?.strField("url").orEmpty()
    }

    private fun isCaptchaRedirectUrl(url: String): Boolean {
        if (url.isBlank()) return false
        val lower = url.lowercase()
        return lower.contains("captcha") ||
            lower.contains("verify") ||
            lower.contains("security") ||
            lower.contains("geetest") ||
            lower.contains("visitor")
    }

    private fun isPureLoginUrl(url: String): Boolean {
        val lower = url.lowercase()
        return lower.contains("passport.weibo.cn/signin/login") ||
            lower.contains("login.sina.com.cn")
    }

    private fun resolveMobileUrl(pathOrUrl: String): String {
        if (pathOrUrl.startsWith("http://") || pathOrUrl.startsWith("https://")) {
            return pathOrUrl
        }
        val normalizedPath = if (pathOrUrl.startsWith("/")) pathOrUrl else "/$pathOrUrl"
        return "$MOBILE_ORIGIN$normalizedPath"
    }

    private fun resolveDesktopUrl(pathOrUrl: String): String {
        if (pathOrUrl.startsWith("http://") || pathOrUrl.startsWith("https://")) {
            return pathOrUrl
        }
        val normalizedPath = if (pathOrUrl.startsWith("/")) pathOrUrl else "/$pathOrUrl"
        return "$DESKTOP_ORIGIN$normalizedPath"
    }

    private fun shortUrl(url: String): String =
        OjoAppLogger.redact(url.removePrefix("https://").removePrefix("http://").take(110))

    private fun sanitizeResponseSnippet(raw: String, maxLen: Int = 300): String {
        if (raw.isBlank()) return "<empty>"
        val flattened = raw.replace(Regex("""[\r\n\t]+"""), " ").trim()
        return OjoAppLogger.redact(flattened.take(maxLen))
    }

    private fun normalizeMediaUrl(raw: String): String {
        val trimmed = raw.trim()
        return when {
            trimmed.isBlank() -> ""
            trimmed.startsWith("//") -> "https:$trimmed"
            trimmed.startsWith("http://") -> trimmed.replaceFirst("http://", "https://")
            else -> trimmed
        }
    }

    private enum class WeiboDomain {
        MOBILE,
        DESKTOP,
    }

    companion object {
        const val MOBILE_ORIGIN = "https://m.weibo.cn"
        const val MOBILE_ORIGIN_REFERER = "https://m.weibo.cn/"
        const val DESKTOP_ORIGIN = "https://weibo.com"
        const val DESKTOP_ORIGIN_REFERER = "https://weibo.com/"
        const val ACCEPT_JSON = "application/json, text/plain, */*"
        const val ACCEPT_LANGUAGE = "zh-CN,zh;q=0.9,en;q=0.8"
        const val X_REQUESTED_WITH = "XMLHttpRequest"
        private val JSON_MEDIA_TYPE = "application/json; charset=utf-8".toMediaType()

        const val MOBILE_USER_AGENT =
            "Mozilla/5.0 (Linux; Android 14; Pixel 7) AppleWebKit/537.36 " +
                "(KHTML, like Gecko) Chrome/124.0.0.0 Mobile Safari/537.36"

        const val DESKTOP_USER_AGENT =
            "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 " +
                "(KHTML, like Gecko) Chrome/124.0.0.0 Safari/537.36"

        fun defaultOkHttpClient(): OkHttpClient = OkHttpClient.Builder()
            .connectTimeout(20, TimeUnit.SECONDS)
            .readTimeout(30, TimeUnit.SECONDS)
            .writeTimeout(30, TimeUnit.SECONDS)
            .retryOnConnectionFailure(true)
            .build()
    }
}

private fun JsonObject.strField(vararg keys: String): String {
    for (key in keys) {
        val primitive = this[key] as? JsonPrimitive ?: continue
        val content = primitive.content.trim()
        if (content.isNotEmpty() && content != "null") return content
    }
    return ""
}

private fun JsonObject.intField(vararg keys: String): Int? {
    for (key in keys) {
        val primitive = this[key] as? JsonPrimitive ?: continue
        primitive.intOrNull?.let { return it }
        primitive.content.trim().toIntOrNull()?.let { return it }
    }
    return null
}

private fun JsonObject.longField(vararg keys: String): Long? {
    for (key in keys) {
        val primitive = this[key] as? JsonPrimitive ?: continue
        primitive.longOrNull?.let { return it }
        primitive.content.trim().toLongOrNull()?.let { return it }
    }
    return null
}

private fun JsonObject.boolField(vararg keys: String): Boolean? {
    for (key in keys) {
        val primitive = this[key] as? JsonPrimitive ?: continue
        primitive.booleanOrNull?.let { return it }
        when (primitive.content.trim().lowercase()) {
            "true", "1" -> return true
            "false", "0" -> return false
        }
    }
    return null
}
