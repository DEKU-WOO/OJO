package com.ojo.app.data.emoji

import android.content.Context
import android.os.SystemClock
import coil3.network.NetworkHeaders
import com.ojo.app.data.network.WeiboHttpClient
import com.ojo.app.data.session.SessionStorage
import com.ojo.app.diagnostics.OjoAppLogger
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.intOrNull
import okhttp3.Request
import java.io.File

@Serializable
data class WeiboEmojiItem(
    val phrase: String,
    val url: String,
    val category: String = "",
    val hot: Boolean = false,
    val common: Boolean = false,
)

@Serializable
data class WeiboEmojiSection(
    val label: String,
    val items: List<WeiboEmojiItem>,
)

@Serializable
private data class WeiboEmojiCachePayload(
    val updatedAtMillis: Long = 0L,
    val urlMap: Map<String, String> = emptyMap(),
    val sections: List<WeiboEmojiSection> = emptyList(),
)

data class WeiboEmojiState(
    val emojiMap: Map<String, String> = emptyMap(),
    val sections: List<WeiboEmojiSection> = emptyList(),
    val failedPhrases: Set<String> = emptySet(),
    val isRefreshing: Boolean = false,
    val hasLoadedCache: Boolean = false,
    val lastUpdatedAtMillis: Long = 0L,
    val version: Int = 0,
)

/**
 * Fetches, normalizes, and caches Weibo official emoji shortcode -> CDN image URL mappings
 * with zero hardcoded emoji tables.
 *
 * Priority channels:
 * 1. `GET https://weibo.com/ajax/statuses/config` (desktop cookie + Referer, parses `data.emoticon.ZH_CN`)
 * 2. `GET https://m.weibo.cn/api/config/list` (mobile cookie + Referer, low-priority fallback)
 *
 * Persisted to `filesDir/cache/weibo_emotions.json` with a 7-day TTL.
 * Uses `httpClient.okHttpClient` directly so silent background refreshes never pop captcha
 * dialogs or falsely expire user login state.
 */
object WeiboEmojiRepository {
    private const val TAG = "WeiboEmoji"
    private const val CACHE_DIR_NAME = "cache"
    private const val CACHE_FILE_NAME = "weibo_emotions.json"
    private const val CACHE_TTL_MILLIS = 7L * 24L * 60L * 60L * 1000L
    private const val RETRY_COOLDOWN_MILLIS = 60_000L

    private const val PRIMARY_URL = "https://weibo.com/ajax/statuses/config"
    private const val FALLBACK_MOBILE_CONFIG_URL = "https://m.weibo.cn/api/config/list"

    private val json = Json {
        ignoreUnknownKeys = true
        isLenient = true
    }

    private val refreshMutex = Mutex()

    @Volatile
    private var appContext: Context? = null

    @Volatile
    private var weiboHttpClient: WeiboHttpClient? = null

    @Volatile
    private var sessionStorage: SessionStorage? = null

    @Volatile
    private var appScope: CoroutineScope? = null

    @Volatile
    private var lastFailedAttemptElapsedMs: Long = 0L

    @Volatile
    private var initialized: Boolean = false

    private val _state = MutableStateFlow(WeiboEmojiState())
    val state: StateFlow<WeiboEmojiState> = _state.asStateFlow()

    val emojiImageHeaders: NetworkHeaders by lazy {
        NetworkHeaders.Builder()
            .set("Referer", WeiboHttpClient.DESKTOP_ORIGIN_REFERER)
            .set("User-Agent", WeiboHttpClient.DESKTOP_USER_AGENT)
            .build()
    }

    fun init(
        context: Context,
        httpClient: WeiboHttpClient,
        sessionStorage: SessionStorage,
        scope: CoroutineScope,
    ) {
        if (initialized) return
        synchronized(this) {
            if (initialized) return
            this.appContext = context.applicationContext
            this.weiboHttpClient = httpClient
            this.sessionStorage = sessionStorage
            this.appScope = scope
            initialized = true
        }

        scope.launch(Dispatchers.IO) {
            val cached = loadCacheFromDisk()
            if (cached != null && cached.urlMap.isNotEmpty()) {
                _state.update { current ->
                    current.copy(
                        emojiMap = cached.urlMap,
                        sections = cached.sections,
                        hasLoadedCache = true,
                        lastUpdatedAtMillis = cached.updatedAtMillis,
                        version = current.version + 1,
                    )
                }
                val ageHours = ((System.currentTimeMillis() - cached.updatedAtMillis) / 3_600_000L).coerceAtLeast(0L)
                OjoAppLogger.i(
                    TAG,
                    "冷启动秒读官方表情缓存: ${cached.urlMap.size} 个, ${cached.sections.size} 个分类, 缓存时长 ${ageHours}h",
                )
            } else {
                _state.update { it.copy(hasLoadedCache = true) }
            }
            refreshIfNeeded(force = false)
        }
    }

    fun refreshIfNeeded(force: Boolean = false) {
        val scope = appScope ?: return
        val current = _state.value
        val now = System.currentTimeMillis()
        val hasValidFreshCache = current.emojiMap.isNotEmpty() &&
            current.sections.isNotEmpty() &&
            (now - current.lastUpdatedAtMillis) in 0L until CACHE_TTL_MILLIS

        if (!force && hasValidFreshCache) return

        val elapsed = SystemClock.elapsedRealtime()
        if (!force && lastFailedAttemptElapsedMs > 0L && (elapsed - lastFailedAttemptElapsedMs) < RETRY_COOLDOWN_MILLIS) {
            return
        }

        scope.launch(Dispatchers.IO) {
            refreshMutex.withLock {
                val snapshot = _state.value
                val lockedNow = System.currentTimeMillis()
                val stillFresh = snapshot.emojiMap.isNotEmpty() &&
                    snapshot.sections.isNotEmpty() &&
                    (lockedNow - snapshot.lastUpdatedAtMillis) in 0L until CACHE_TTL_MILLIS
                if (!force && stillFresh) return@withLock

                val lockedElapsed = SystemClock.elapsedRealtime()
                if (!force && lastFailedAttemptElapsedMs > 0L && (lockedElapsed - lastFailedAttemptElapsedMs) < RETRY_COOLDOWN_MILLIS) {
                    return@withLock
                }

                _state.update { it.copy(isRefreshing = true) }
                try {
                    val fetched = fetchFromChannels()
                    if (fetched != null && fetched.urlMap.isNotEmpty()) {
                        val payload = WeiboEmojiCachePayload(
                            updatedAtMillis = System.currentTimeMillis(),
                            urlMap = fetched.urlMap,
                            sections = fetched.sections,
                        )
                        saveCacheToDisk(payload)
                        lastFailedAttemptElapsedMs = 0L
                        _state.update { prev ->
                            prev.copy(
                                emojiMap = payload.urlMap,
                                sections = payload.sections,
                                failedPhrases = emptySet(),
                                isRefreshing = false,
                                hasLoadedCache = true,
                                lastUpdatedAtMillis = payload.updatedAtMillis,
                                version = prev.version + 1,
                            )
                        }
                        OjoAppLogger.i(
                            TAG,
                            "官方表情包刷新成功: ${payload.urlMap.size} 个, ${payload.sections.size} 个分类 (source=${fetched.sourceName})",
                        )
                    } else {
                        lastFailedAttemptElapsedMs = SystemClock.elapsedRealtime()
                        _state.update { it.copy(isRefreshing = false) }
                        OjoAppLogger.w(TAG, "所有官方表情接口均未返回有效映射，保持当前缓存 (${snapshot.emojiMap.size} 个)")
                    }
                } catch (t: Throwable) {
                    lastFailedAttemptElapsedMs = SystemClock.elapsedRealtime()
                    _state.update { it.copy(isRefreshing = false) }
                    OjoAppLogger.w(TAG, "刷新官方表情包失败: ${t.message}")
                }
            }
        }
    }

    fun markEmojiFailed(phrase: String) {
        val normalized = phrase.trim()
        if (normalized.isEmpty()) return
        _state.update { current ->
            if (normalized in current.failedPhrases) {
                current
            } else {
                current.copy(
                    failedPhrases = current.failedPhrases + normalized,
                    version = current.version + 1,
                )
            }
        }
    }

    private data class FetchedEmotions(
        val sourceName: String,
        val urlMap: Map<String, String>,
        val sections: List<WeiboEmojiSection>,
    )

    private suspend fun fetchFromChannels(): FetchedEmotions? = withContext(Dispatchers.IO) {
        val http = weiboHttpClient ?: return@withContext null
        val session = sessionStorage?.getSessionSnapshot()

        // Channel 1 (primary): desktop statuses/config endpoint (`data.emoticon.ZH_CN`)
        val desktopCookies = SessionStorage.normalizeCookieHeader(
            session?.desktopCookies?.takeIf { it.isNotBlank() }
                ?: session?.mobileCookies.orEmpty(),
        )
        val desktopXsrf = SessionStorage.extractCookieValue(desktopCookies, "XSRF-TOKEN").orEmpty()
            .ifBlank { session?.xsrfToken.orEmpty() }
        val primaryCookieHeader = if (
            desktopXsrf.isNotBlank() &&
            SessionStorage.extractCookieValue(desktopCookies, "XSRF-TOKEN") == null
        ) {
            SessionStorage.mergeCookieHeaders(desktopCookies, "XSRF-TOKEN=$desktopXsrf")
        } else {
            desktopCookies
        }

        val primaryReq = Request.Builder()
            .url(PRIMARY_URL)
            .get()
            .header("User-Agent", WeiboHttpClient.DESKTOP_USER_AGENT)
            .header("Accept", WeiboHttpClient.ACCEPT_JSON)
            .header("Accept-Language", WeiboHttpClient.ACCEPT_LANGUAGE)
            .header("Referer", WeiboHttpClient.DESKTOP_ORIGIN_REFERER)
            .header("X-Requested-With", WeiboHttpClient.X_REQUESTED_WITH)
            .apply {
                if (primaryCookieHeader.isNotBlank()) header("Cookie", primaryCookieHeader)
                if (desktopXsrf.isNotBlank()) header("X-XSRF-TOKEN", desktopXsrf)
            }
            .build()

        executeAndParse(http, primaryReq, "weibo.com/ajax/statuses/config")?.let { return@withContext it }

        // Channel 2 (low-priority fallback): mobile config/list endpoint
        val mobileCookies = SessionStorage.normalizeCookieHeader(session?.mobileCookies.orEmpty())
        val mobileXsrf = session?.xsrfToken?.takeIf { it.isNotBlank() }
            ?: SessionStorage.extractCookieValue(mobileCookies, "XSRF-TOKEN").orEmpty()
        val mobileCookieHeader = if (
            mobileXsrf.isNotBlank() &&
            SessionStorage.extractCookieValue(mobileCookies, "XSRF-TOKEN") == null
        ) {
            SessionStorage.mergeCookieHeaders(mobileCookies, "XSRF-TOKEN=$mobileXsrf")
        } else {
            mobileCookies
        }

        val mobileReq = Request.Builder()
            .url(FALLBACK_MOBILE_CONFIG_URL)
            .get()
            .header("User-Agent", WeiboHttpClient.MOBILE_USER_AGENT)
            .header("Accept", WeiboHttpClient.ACCEPT_JSON)
            .header("Accept-Language", WeiboHttpClient.ACCEPT_LANGUAGE)
            .header("Referer", WeiboHttpClient.MOBILE_ORIGIN_REFERER)
            .header("Origin", WeiboHttpClient.MOBILE_ORIGIN)
            .header("X-Requested-With", WeiboHttpClient.X_REQUESTED_WITH)
            .header("MWeibo-Pwa", "1")
            .apply {
                if (mobileCookieHeader.isNotBlank()) header("Cookie", mobileCookieHeader)
                if (mobileXsrf.isNotBlank()) header("X-XSRF-TOKEN", mobileXsrf)
            }
            .build()

        executeAndParse(http, mobileReq, "m.weibo.cn/api/config/list")
    }

    private fun executeAndParse(
        http: WeiboHttpClient,
        request: Request,
        sourceName: String,
    ): FetchedEmotions? {
        return runCatching {
            val startMs = SystemClock.elapsedRealtime()
            val (code, body) = http.okHttpClient.newCall(request).execute().use { resp ->
                resp.code to resp.body?.string().orEmpty()
            }
            val costMs = SystemClock.elapsedRealtime() - startMs
            if (code !in 200..299) {
                OjoAppLogger.d(
                    TAG,
                    "表情通道 $sourceName 返回 HTTP $code (${costMs}ms) resp=${sanitizeSnippet(body)}",
                )
                return@runCatching null
            }
            val trimmed = body.trim()
            if (trimmed.isEmpty() || trimmed.startsWith("<")) {
                OjoAppLogger.d(
                    TAG,
                    "表情通道 $sourceName 返回非 JSON 内容 (${costMs}ms) resp=${sanitizeSnippet(trimmed)}",
                )
                return@runCatching null
            }
            val root = json.parseToJsonElement(trimmed)
            val parsed = parseEmotionsResponse(root)
            if (parsed == null || parsed.first.isEmpty()) {
                OjoAppLogger.d(
                    TAG,
                    "表情通道 $sourceName 未解析出有效表情数据 (${costMs}ms) resp=${sanitizeSnippet(trimmed)}",
                )
                return@runCatching null
            }
            OjoAppLogger.d(
                TAG,
                "表情通道 $sourceName 命中: ${parsed.second.size} 个分类, ${parsed.first.size} 条表情 (${costMs}ms)",
            )
            FetchedEmotions(
                sourceName = sourceName,
                urlMap = parsed.first,
                sections = parsed.second,
            )
        }.onFailure { t ->
            OjoAppLogger.d(TAG, "表情通道 $sourceName 异常: ${t.message}")
        }.getOrNull()
    }

    internal fun parseEmotionsResponse(
        root: JsonElement,
    ): Pair<Map<String, String>, List<WeiboEmojiSection>>? {
        // 1. Direct JsonArray response (e.g. api.weibo.com/2/emotions.json or some ajax responses)
        if (root is JsonArray) {
            return buildFromFlatArray(root)
        }
        val rootObj = root as? JsonObject ?: return null

        // 2. Check common envelope shapes
        val dataElem = rootObj["data"]
        if (dataElem is JsonArray) {
            buildFromFlatArray(dataElem)?.let { return it }
        }
        if (dataElem is JsonObject) {
            // Shape: data.emoticon.ZH_CN.{category: [...]} or data.emoticon.{category: [...]}
            (dataElem["emoticon"] as? JsonObject)?.let { emoticonObj ->
                buildFromEmoticonObject(emoticonObj)?.let { return it }
            }
            // Shape: data.emoticon as flat array
            (dataElem["emoticon"] as? JsonArray)?.let { emoticonArr ->
                buildFromFlatArray(emoticonArr)?.let { return it }
            }
            // Shape: data.{category: [...]}
            buildFromCategoryObject(dataElem)?.let { return it }
        }

        // 3. Direct root.emoticon
        (rootObj["emoticon"] as? JsonObject)?.let { emoticonObj ->
            buildFromEmoticonObject(emoticonObj)?.let { return it }
        }
        (rootObj["emoticon"] as? JsonArray)?.let { emoticonArr ->
            buildFromFlatArray(emoticonArr)?.let { return it }
        }

        // 4. Direct root.emotions array
        (rootObj["emotions"] as? JsonArray)?.let { emotionsArr ->
            buildFromFlatArray(emotionsArr)?.let { return it }
        }

        return null
    }

    private fun buildFromEmoticonObject(
        emoticonObj: JsonObject,
    ): Pair<Map<String, String>, List<WeiboEmojiSection>>? {
        val zhCnObj = (emoticonObj["ZH_CN"] as? JsonObject)
            ?: (emoticonObj["zh_cn"] as? JsonObject)
            ?: (emoticonObj["zh_CN"] as? JsonObject)
        if (zhCnObj != null) {
            buildFromCategoryObject(zhCnObj, preserveOrder = true)?.let { return it }
        }
        // Sometimes emoticon maps categories directly
        buildFromCategoryObject(emoticonObj, preserveOrder = true)?.let { return it }
        // Sometimes emoticon wraps another locale object containing category arrays
        for ((_, value) in emoticonObj) {
            if (value is JsonObject) {
                buildFromCategoryObject(value, preserveOrder = true)?.let { return it }
            }
        }
        return null
    }

    private fun buildFromCategoryObject(
        categoryObj: JsonObject,
        preserveOrder: Boolean = false,
    ): Pair<Map<String, String>, List<WeiboEmojiSection>>? {
        val urlMap = LinkedHashMap<String, String>()
        val rawSections = mutableListOf<WeiboEmojiSection>()

        for ((rawKey, value) in categoryObj) {
            val arr = value as? JsonArray ?: continue
            val displayLabel = if (preserveOrder) {
                rawKey.trim().ifEmpty { "默认" }
            } else {
                normalizeSectionLabel(rawKey)
            }
            val seen = HashSet<String>()
            val sectionItems = mutableListOf<WeiboEmojiItem>()

            for (elem in arr) {
                val item = parseEmotionObject(elem as? JsonObject ?: continue, fallbackCategory = displayLabel)
                    ?: continue
                urlMap.putIfAbsent(item.phrase, item.url)
                if (seen.add(item.phrase)) {
                    sectionItems += item
                }
            }

            if (sectionItems.isNotEmpty()) {
                rawSections += WeiboEmojiSection(label = displayLabel, items = sectionItems)
            }
        }

        if (urlMap.isEmpty() || rawSections.isEmpty()) return null
        val finalSections = if (preserveOrder) {
            rawSections
        } else {
            mergeAndOrderSections(rawSections)
        }
        return urlMap to finalSections
    }

    private fun buildFromFlatArray(
        arr: JsonArray,
    ): Pair<Map<String, String>, List<WeiboEmojiSection>>? {
        val urlMap = LinkedHashMap<String, String>()
        val allItems = mutableListOf<WeiboEmojiItem>()
        val seenAll = HashSet<String>()

        for (elem in arr) {
            val item = parseEmotionObject(elem as? JsonObject ?: continue) ?: continue
            urlMap.putIfAbsent(item.phrase, item.url)
            if (seenAll.add(item.phrase)) {
                allItems += item
            }
        }

        if (urlMap.isEmpty() || allItems.isEmpty()) return null

        val commonItems = allItems.filter { it.common }
        val hotItems = allItems.filter { it.hot }
        val groupedByCategory = LinkedHashMap<String, MutableList<WeiboEmojiItem>>()
        allItems.forEach { item ->
            val label = normalizeSectionLabel(item.category.ifBlank { "默认" })
            groupedByCategory.getOrPut(label) { mutableListOf() }.add(item)
        }

        val sections = mutableListOf<WeiboEmojiSection>()
        if (commonItems.isNotEmpty()) {
            sections += WeiboEmojiSection(label = "常用", items = commonItems)
        } else if (groupedByCategory.size > 1 && allItems.size > 40) {
            sections += WeiboEmojiSection(label = "常用", items = allItems.take(56))
        }
        if (hotItems.isNotEmpty() && hotItems != commonItems) {
            sections += WeiboEmojiSection(label = "热门", items = hotItems)
        }
        groupedByCategory.forEach { (label, items) ->
            if (items.isNotEmpty() && sections.none { it.label == label }) {
                sections += WeiboEmojiSection(label = label, items = items)
            }
        }
        if (sections.isEmpty()) {
            sections += WeiboEmojiSection(label = "默认", items = allItems)
        }

        return urlMap to mergeAndOrderSections(sections)
    }

    private fun parseEmotionObject(
        obj: JsonObject,
        fallbackCategory: String = "",
    ): WeiboEmojiItem? {
        val rawPhrase = obj.strField("phrase", "value")
        val phrase = normalizePhrase(rawPhrase) ?: return null
        val rawUrl = obj.strField("url", "icon")
        val normalizedUrl = normalizeEmojiUrl(rawUrl) ?: return null
        val category = obj.strField("category").ifBlank { fallbackCategory }
        val hot = obj.boolField("hot") == true
        val common = obj.boolField("common") == true
        return WeiboEmojiItem(
            phrase = phrase,
            url = normalizedUrl,
            category = category,
            hot = hot,
            common = common,
        )
    }

    private fun mergeAndOrderSections(raw: List<WeiboEmojiSection>): List<WeiboEmojiSection> {
        val merged = LinkedHashMap<String, MutableList<WeiboEmojiItem>>()
        raw.forEach { section ->
            val bucket = merged.getOrPut(section.label) { mutableListOf() }
            val existing = bucket.mapTo(HashSet()) { it.phrase }
            section.items.forEach { item ->
                if (existing.add(item.phrase)) {
                    bucket += item
                }
            }
        }
        val priority = listOf("常用", "默认", "热门")
        val sorted = mutableListOf<WeiboEmojiSection>()
        priority.forEach { key ->
            val list = merged.remove(key)
            if (!list.isNullOrEmpty()) {
                sorted += WeiboEmojiSection(label = key, items = list)
            }
        }
        merged.forEach { (label, list) ->
            if (list.isNotEmpty()) {
                sorted += WeiboEmojiSection(label = label, items = list)
            }
        }
        return sorted
    }

    private fun normalizeSectionLabel(raw: String): String {
        val trimmed = raw.trim()
        return when {
            trimmed.isEmpty() -> "默认"
            trimmed.equals("default", ignoreCase = true) || trimmed == "默认表情" || trimmed == "经典" -> "默认"
            trimmed == "PC热门表情" || trimmed.equals("hot", ignoreCase = true) || trimmed == "热门表情" -> "热门"
            trimmed.equals("common", ignoreCase = true) || trimmed == "常用表情" -> "常用"
            else -> trimmed
        }
    }

    private fun normalizePhrase(raw: String): String? {
        val trimmed = raw.trim()
        if (trimmed.isEmpty() || trimmed.contains('\n') || trimmed.contains('\r')) return null
        return if (trimmed.startsWith("[") && trimmed.endsWith("]") && trimmed.length >= 3) {
            trimmed
        } else {
            val inner = trimmed.trim('[', ']').trim()
            if (inner.isEmpty()) null else "[$inner]"
        }
    }

    private fun normalizeEmojiUrl(raw: String): String? {
        val trimmed = raw.trim()
        if (trimmed.isEmpty()) return null
        val normalized = when {
            trimmed.startsWith("//") -> "https:$trimmed"
            trimmed.startsWith("http://") -> "https://" + trimmed.removePrefix("http://")
            trimmed.startsWith("https://") -> trimmed
            else -> return null
        }
        return normalized.takeIf { it.length > 10 }
    }

    private fun sanitizeSnippet(raw: String, maxLen: Int = 200): String {
        if (raw.isBlank()) return "<empty>"
        val flattened = raw.replace(Regex("""[\r\n\t]+"""), " ").trim()
        return OjoAppLogger.redact(flattened.take(maxLen))
    }

    private fun cacheFile(): File? {
        val ctx = appContext ?: return null
        val dir = File(ctx.filesDir, CACHE_DIR_NAME)
        if (!dir.exists()) {
            dir.mkdirs()
        }
        return File(dir, CACHE_FILE_NAME)
    }

    private fun loadCacheFromDisk(): WeiboEmojiCachePayload? {
        return runCatching {
            val file = cacheFile() ?: return@runCatching null
            if (!file.exists() || !file.isFile || file.length() <= 0L) return@runCatching null
            val raw = file.readText(Charsets.UTF_8)
            json.decodeFromString(WeiboEmojiCachePayload.serializer(), raw)
        }.onFailure { t ->
            OjoAppLogger.w(TAG, "读取本地表情缓存失败，将重新拉取: ${t.message}")
        }.getOrNull()
    }

    private fun saveCacheToDisk(payload: WeiboEmojiCachePayload) {
        runCatching {
            val file = cacheFile() ?: return@runCatching
            val parent = file.parentFile ?: return@runCatching
            if (!parent.exists()) parent.mkdirs()
            val encoded = json.encodeToString(WeiboEmojiCachePayload.serializer(), payload)
            val tmpFile = File(parent, "$CACHE_FILE_NAME.tmp")
            tmpFile.writeText(encoded, Charsets.UTF_8)
            if (!tmpFile.renameTo(file)) {
                tmpFile.copyTo(file, overwrite = true)
                tmpFile.delete()
            }
        }.onFailure { t ->
            OjoAppLogger.w(TAG, "写入本地表情缓存失败: ${t.message}")
        }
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

private fun JsonObject.boolField(vararg keys: String): Boolean? {
    for (key in keys) {
        val primitive = this[key] as? JsonPrimitive ?: continue
        primitive.booleanOrNull?.let { return it }
        primitive.intOrNull?.let { return it != 0 }
        when (primitive.content.trim().lowercase()) {
            "true", "1" -> return true
            "false", "0" -> return false
        }
    }
    return null
}
