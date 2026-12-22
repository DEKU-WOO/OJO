package com.ojo.app.diagnostics

import android.content.Context
import android.net.Uri
import android.os.Build
import com.ojo.app.BuildConfig
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicLong

enum class LogLevel(val code: String) {
    DEBUG("D"),
    INFO("I"),
    WARN("W"),
    ERROR("E"),
}

enum class LogFilterCategory(val label: String) {
    ALL("全部"),
    ERROR_WARN("异常(E+W)"),
    HTTP("网络(HTTP)"),
    ROUTE("路由(Route)"),
    BUSINESS("业务"),
}

data class LogEntry(
    val id: Long,
    val formatted: String,
    val level: LogLevel,
    val tag: String = "",
) {
    fun matches(filter: LogFilterCategory): Boolean = when (filter) {
        LogFilterCategory.ALL -> true
        LogFilterCategory.ERROR_WARN -> level == LogLevel.ERROR || level == LogLevel.WARN
        LogFilterCategory.HTTP -> tag.equals("HTTP", ignoreCase = true)
        LogFilterCategory.ROUTE -> tag.equals("Route", ignoreCase = true)
        LogFilterCategory.BUSINESS ->
            !tag.equals("HTTP", ignoreCase = true) && !tag.equals("Route", ignoreCase = true)
    }
}

data class CrashReportInfo(
    val timestampShort: String,
    val summary: String,
    val fullText: String,
)

/**
 * Thread-safe 500-entry ring buffer runtime logger with:
 * - Millisecond timestamps (`MM-dd HH:mm:ss.SSS`)
 * - Single-threaded async rolling disk persistence (`ojo_current.log` + `ojo_prev.log`, 1 MB each / ~2 MB total)
 * - Mandatory regex credential redaction at the log entry point (`Cookie`, `SUB`, `SUBP`, `WBPSESS`, `XSRF-TOKEN`, `st`, `Bearer`, `sk-`, `api_key`, etc.)
 * - Screen-internal filtering support without restricting the full 200-entry chronological clipboard export
 */
object OjoAppLogger {
    const val MAX_LOG_ENTRIES = 500
    const val MAX_COPY_LOG_ENTRIES = 200
    const val MAX_CLIPBOARD_CHARS = 32_000
    const val MAX_LOG_FILE_BYTES = 1L * 1024L * 1024L

    const val CURRENT_LOG_FILE = "ojo_current.log"
    const val PREV_LOG_FILE = "ojo_prev.log"
    private const val LEGACY_LOG_FILE = "runtime_logs.txt"

    private val timeFormatter: DateTimeFormatter = DateTimeFormatter.ofPattern("MM-dd HH:mm:ss.SSS")
    private val fileTimeFormatter: DateTimeFormatter = DateTimeFormatter.ofPattern("yyyyMMdd_HHmmss")
    private val fullTimeFormatter: DateTimeFormatter = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss.SSS")

    private val lock = Any()
    private val idCounter = AtomicLong(1L)
    private val ringBuffer = ArrayDeque<LogEntry>(MAX_LOG_ENTRIES)

    // Dedicated single-thread IO dispatcher keeps disk appends & rotations strictly ordered
    private val fileWriteDispatcher = Executors.newSingleThreadExecutor { runnable ->
        Thread(runnable, "ojo-logger-io").apply { isDaemon = true }
    }.asCoroutineDispatcher()
    private val ioScope = CoroutineScope(SupervisorJob() + fileWriteDispatcher)

    private val TAG_PARSE_REGEX = Regex("""\[[DIWE]/([^\]]+)]""")

    // Unified sensitive-credential redaction rules (applied to every entry before buffering & persistence)
    private val REDACT_AUTH_BEARER = Regex("""(?i)(Authorization\s*[:=]\s*(?:Bearer|Basic)\s+)[^\s"',;]+""")
    private val REDACT_COOKIE_HEADER = Regex(
        """(?i)(cookie\s*[:=]\s*)[A-Za-z0-9_\-.%=~+/]+(?:;\s*[A-Za-z0-9_\-.]+=[^;\s\r\n"']+)*""",
    )
    private val REDACT_KV_PARAMS = Regex(
        """(?i)\b(SUB|SUBP|WBPSESS|XSRF-TOKEN|_T_WM|ALC|SCF|SSOLoginState|st|api[_-]?key|apiKey|access_token|secret|password|appPassword)\s*[:=]\s*(?:Bearer\s+)?[^;&\s"',}\]]+""",
    )
    private val REDACT_JSON_KEYS = Regex(
        """(?i)("?(?:cookie|api[_-]?key|apiKey|access_token|token|password|appPassword|st|SUB|SUBP|WBPSESS|XSRF-TOKEN)"?\s*:\s*")[^"]*(")""",
    )
    private val REDACT_SK_KEY = Regex("""\bsk-[A-Za-z0-9_\-]{8,}\b""")
    private val REDACT_GEMINI_KEY = Regex("""\bAIza[0-9A-Za-z_\-]{20,}\b""")

    @Volatile
    private var logsDir: File? = null

    @Volatile
    var currentRoute: String = "home/feed"
        private set

    private val _logs = MutableStateFlow<List<LogEntry>>(emptyList())
    val logs: StateFlow<List<LogEntry>> = _logs.asStateFlow()

    private val _lastCrash = MutableStateFlow<CrashReportInfo?>(null)
    val lastCrash: StateFlow<CrashReportInfo?> = _lastCrash.asStateFlow()

    fun init(context: Context) {
        val dir = File(context.applicationContext.filesDir, "logs").apply { mkdirs() }
        logsDir = dir

        // Load tail history from rolling logs (stored chronologically oldest -> newest on disk)
        runCatching {
            val prevFile = File(dir, PREV_LOG_FILE)
            val currentFile = File(dir, CURRENT_LOG_FILE)
            val legacyFile = File(dir, LEGACY_LOG_FILE)

            val loadedChronological: List<String> = when {
                currentFile.exists() || prevFile.exists() -> buildList {
                    if (prevFile.exists()) addAll(readTailLines(prevFile, MAX_LOG_ENTRIES))
                    if (currentFile.exists()) addAll(readTailLines(currentFile, MAX_LOG_ENTRIES))
                }.takeLast(MAX_LOG_ENTRIES)
                legacyFile.exists() -> {
                    // Legacy file stored newest first; reverse into chronological order
                    legacyFile.readLines(Charsets.UTF_8)
                        .filter { it.isNotBlank() }
                        .take(MAX_LOG_ENTRIES)
                        .reversed()
                }
                else -> emptyList()
            }

            if (loadedChronological.isNotEmpty()) {
                synchronized(lock) {
                    ringBuffer.clear()
                    // ringBuffer keeps index 0 = newest for fast UI rendering
                    loadedChronological.asReversed().forEach { rawLine ->
                        val safeLine = redact(rawLine)
                        ringBuffer.addLast(
                            LogEntry(
                                id = idCounter.getAndIncrement(),
                                formatted = safeLine,
                                level = parseLevelFromLine(safeLine),
                                tag = parseTagFromLine(safeLine),
                            ),
                        )
                    }
                    _logs.value = ringBuffer.toList()
                }
            }
        }

        refreshLastCrash()
    }

    /**
     * Masks cookies, session tokens, bearer headers, and API keys using lightweight regex passes.
     */
    fun redact(raw: String): String {
        if (raw.isEmpty()) return raw
        var out = raw
        out = REDACT_AUTH_BEARER.replace(out) { "${it.groupValues[1]}***" }
        out = REDACT_JSON_KEYS.replace(out) { "${it.groupValues[1]}***${it.groupValues[2]}" }
        out = REDACT_COOKIE_HEADER.replace(out) { "${it.groupValues[1]}***" }
        out = REDACT_KV_PARAMS.replace(out) { "${it.groupValues[1]}=***" }
        out = REDACT_SK_KEY.replace(out, "***")
        out = REDACT_GEMINI_KEY.replace(out, "***")
        return out
    }

    fun setCurrentRoute(route: String, logTransition: Boolean = true) {
        if (route == currentRoute) return
        currentRoute = route
        if (logTransition) {
            i("Route", "切换页面 -> $route")
        }
    }

    fun d(tag: String, message: String) = log(LogLevel.DEBUG, tag, message)
    fun i(tag: String, message: String) = log(LogLevel.INFO, tag, message)
    fun w(tag: String, message: String) = log(LogLevel.WARN, tag, message)
    fun e(tag: String, message: String, throwable: Throwable? = null) {
        val fullMsg = if (throwable != null) {
            "$message: ${throwable.javaClass.simpleName}(${throwable.message})"
        } else {
            message
        }
        log(LogLevel.ERROR, tag, fullMsg)
    }

    private fun log(level: LogLevel, tag: String, message: String) {
        val timestamp = LocalDateTime.now().format(timeFormatter)
        val flattened = message.replace('\r', ' ').replace('\n', ' ').trim()
        val safeMsg = redact(flattened)
        val line = "$timestamp [${level.code}/$tag] $safeMsg"
        val entry = LogEntry(
            id = idCounter.getAndIncrement(),
            formatted = line,
            level = level,
            tag = tag,
        )

        synchronized(lock) {
            ringBuffer.addFirst(entry)
            while (ringBuffer.size > MAX_LOG_ENTRIES) {
                ringBuffer.removeLast()
            }
            _logs.value = ringBuffer.toList()
        }

        appendDiskAsync(line)
    }

    fun refreshLastCrash() {
        val dir = logsDir ?: return
        val crashFile = File(dir, "last_crash.txt")
        if (!crashFile.exists()) {
            _lastCrash.value = null
            return
        }
        val outdatedVersionCode = OjoCrashHandler.deleteIfOutdated(crashFile)
        if (outdatedVersionCode != null) {
            _lastCrash.value = null
            i(
                "CrashHandler",
                "已自动清理旧版本崩溃记录 (oldVersionCode=$outdatedVersionCode, currentVersionCode=${BuildConfig.VERSION_CODE})",
            )
            return
        }
        runCatching {
            val content = redact(crashFile.readText(Charsets.UTF_8).trim())
            if (content.isBlank()) {
                _lastCrash.value = null
            } else {
                val lines = content.lines()
                val shortTime = lines.firstOrNull { it.startsWith("CrashTimeShort:") }
                    ?.substringAfter("CrashTimeShort:")
                    ?.trim()
                    .orEmpty()
                    .ifBlank { "未知时间" }
                val exceptionSummary = lines.firstOrNull { it.startsWith("Exception:") }
                    ?.substringAfter("Exception:")
                    ?.trim()
                    .orEmpty()
                    .ifBlank { lines.firstOrNull().orEmpty() }
                _lastCrash.value = CrashReportInfo(
                    timestampShort = shortTime,
                    summary = exceptionSummary,
                    fullText = content,
                )
            }
        }.onFailure {
            _lastCrash.value = null
        }
    }

    fun clearAllLogs() {
        synchronized(lock) {
            ringBuffer.clear()
            _logs.value = emptyList()
        }
        _lastCrash.value = null

        val dir = logsDir ?: return
        ioScope.launch {
            runCatching { File(dir, CURRENT_LOG_FILE).delete() }
            runCatching { File(dir, PREV_LOG_FILE).delete() }
            runCatching { File(dir, LEGACY_LOG_FILE).delete() }
            runCatching { File(dir, "last_crash.txt").delete() }
        }
    }

    fun suggestedExportFileName(): String =
        "OJO_logs_${LocalDateTime.now().format(fileTimeFormatter)}.txt"

    /**
     * Builds clipboard debug payload: header + last crash stack trace (if present) +
     * latest 200 runtime logs in strict **chronological order** (oldest -> newest),
     * unaffected by screen-internal filter chips.
     */
    fun buildClipboardPayload(): String {
        val sb = StringBuilder()
        sb.appendLine("=== OJO 调试日志 ===")
        sb.appendLine("版本: ${BuildConfig.VERSION_NAME} (${BuildConfig.VERSION_CODE})")
        sb.appendLine("设备: ${Build.MANUFACTURER} ${Build.MODEL} / Android ${Build.VERSION.RELEASE} (API ${Build.VERSION.SDK_INT})")
        sb.appendLine("路由: $currentRoute")
        sb.appendLine()

        val crash = _lastCrash.value
        if (crash != null) {
            sb.appendLine("--- 最近一次崩溃堆栈 ---")
            sb.appendLine(crash.fullText)
            sb.appendLine()
        }

        // `_logs.value` is newest-first; take newest 200 then reverse to chronological order
        val recentChronological = _logs.value.take(MAX_COPY_LOG_ENTRIES).asReversed()
        sb.appendLine("--- 最近运行日志 (${recentChronological.size}/${MAX_LOG_ENTRIES}，时间正序) ---")
        recentChronological.forEach { entry ->
            sb.appendLine(entry.formatted)
        }

        val raw = sb.toString()
        return if (raw.length <= MAX_CLIPBOARD_CHARS) {
            raw
        } else {
            val suffix = "\n... [已截断至 $MAX_CLIPBOARD_CHARS 字符上限]"
            raw.take(MAX_CLIPBOARD_CHARS - suffix.length) + suffix
        }
    }

    /**
     * Merges device header, crash stack, cache summaries, `ojo_prev.log`, and `ojo_current.log`
     * into one complete chronological UTF-8 text report for SAF export.
     */
    suspend fun buildMergedDiskExportText(
        cacheConfigSummary: String,
        cacheStatsSummary: String,
    ): String = withContext(fileWriteDispatcher) {
        val sb = StringBuilder()
        sb.appendLine("========================================")
        sb.appendLine("OJO（大眼仔）完整诊断日志")
        sb.appendLine("导出时间: ${LocalDateTime.now().format(fullTimeFormatter)}")
        sb.appendLine("应用版本: ${BuildConfig.VERSION_NAME} (versionCode=${BuildConfig.VERSION_CODE})")
        sb.appendLine("设备信息: ${Build.MANUFACTURER} ${Build.MODEL}")
        sb.appendLine("系统版本: Android ${Build.VERSION.RELEASE} (API ${Build.VERSION.SDK_INT})")
        sb.appendLine("当前页面: $currentRoute")
        sb.appendLine("========================================")
        sb.appendLine()
        sb.appendLine("[缓存配置]")
        sb.appendLine(cacheConfigSummary)
        sb.appendLine()
        sb.appendLine("[缓存统计]")
        sb.appendLine(cacheStatsSummary)
        sb.appendLine()

        val crash = _lastCrash.value
        sb.appendLine("[最近一次崩溃记录]")
        sb.appendLine(crash?.fullText ?: "无崩溃记录")
        sb.appendLine()

        val dir = logsDir
        val prevFile = dir?.let { File(it, PREV_LOG_FILE) }
        val currentFile = dir?.let { File(it, CURRENT_LOG_FILE) }
        var hasDiskLines = false

        sb.appendLine("[滚动磁盘日志 (ojo_prev.log + ojo_current.log，时间正序)]")
        if (prevFile != null && prevFile.exists() && prevFile.length() > 0L) {
            sb.appendLine("--- ojo_prev.log (${prevFile.length()} bytes) ---")
            sb.appendLine(redact(prevFile.readText(Charsets.UTF_8)).trimEnd())
            hasDiskLines = true
        }
        if (currentFile != null && currentFile.exists() && currentFile.length() > 0L) {
            sb.appendLine("--- ojo_current.log (${currentFile.length()} bytes) ---")
            sb.appendLine(redact(currentFile.readText(Charsets.UTF_8)).trimEnd())
            hasDiskLines = true
        }
        if (!hasDiskLines) {
            val memoryChronological = _logs.value.asReversed()
            if (memoryChronological.isEmpty()) {
                sb.appendLine("暂无运行日志")
            } else {
                memoryChronological.forEach { sb.appendLine(it.formatted) }
            }
        }
        sb.toString()
    }

    suspend fun writeTextToUri(
        context: Context,
        uri: Uri,
        content: String,
    ): Result<Unit> = withContext(Dispatchers.IO) {
        runCatching {
            context.contentResolver.openOutputStream(uri)?.use { out ->
                out.write(content.toByteArray(Charsets.UTF_8))
                out.flush()
            } ?: error("无法打开目标文件输出流")
        }
    }

    private fun appendDiskAsync(line: String) {
        val dir = logsDir ?: return
        ioScope.launch {
            runCatching {
                val currentFile = File(dir, CURRENT_LOG_FILE)
                if (currentFile.exists() && currentFile.length() >= MAX_LOG_FILE_BYTES) {
                    val prevFile = File(dir, PREV_LOG_FILE)
                    if (prevFile.exists()) {
                        prevFile.delete()
                    }
                    currentFile.renameTo(prevFile)
                }
                currentFile.appendText(line + "\n", Charsets.UTF_8)
            }
        }
    }

    private fun readTailLines(file: File, maxLines: Int): List<String> {
        val all = file.readLines(Charsets.UTF_8).filter { it.isNotBlank() }
        return if (all.size <= maxLines) all else all.takeLast(maxLines)
    }

    private fun parseLevelFromLine(line: String): LogLevel = when {
        line.contains("[E/") -> LogLevel.ERROR
        line.contains("[W/") -> LogLevel.WARN
        line.contains("[D/") -> LogLevel.DEBUG
        else -> LogLevel.INFO
    }

    private fun parseTagFromLine(line: String): String =
        TAG_PARSE_REGEX.find(line)?.groupValues?.getOrNull(1).orEmpty()
}
