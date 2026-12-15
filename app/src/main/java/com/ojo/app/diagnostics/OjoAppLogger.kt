package com.ojo.app.diagnostics

import android.content.ContentValues
import android.content.Context
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import com.ojo.app.BuildConfig
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter
import java.util.concurrent.atomic.AtomicLong

enum class LogLevel(val code: String) {
    DEBUG("D"),
    INFO("I"),
    WARN("W"),
    ERROR("E"),
}

data class LogEntry(
    val id: Long,
    val formatted: String,
    val level: LogLevel,
)

data class CrashReportInfo(
    val timestampShort: String,
    val summary: String,
    val fullText: String,
)

/**
 * Thread-safe 200-entry ring buffer runtime logger.
 * - Index 0 is always the newest log entry.
 * - Persists asynchronously to `filesDir/logs/runtime_logs.txt`.
 * - Tracks current screen route for crash reports.
 */
object OjoAppLogger {
    const val MAX_LOG_ENTRIES = 200
    const val MAX_COPY_LOG_ENTRIES = 120
    const val MAX_CLIPBOARD_CHARS = 25_000

    private val timeFormatter: DateTimeFormatter = DateTimeFormatter.ofPattern("MM-dd HH:mm:ss")
    private val fileTimeFormatter: DateTimeFormatter = DateTimeFormatter.ofPattern("yyyyMMdd_HHmmss")
    private val fullTimeFormatter: DateTimeFormatter = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss")

    private val lock = Any()
    private val idCounter = AtomicLong(1L)
    private val ringBuffer = ArrayDeque<LogEntry>(MAX_LOG_ENTRIES)
    private val ioScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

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

        // Load persisted runtime logs (file stores newest first)
        val runtimeFile = File(dir, "runtime_logs.txt")
        if (runtimeFile.exists()) {
            runCatching {
                val lines = runtimeFile.readLines(Charsets.UTF_8)
                    .filter { it.isNotBlank() }
                    .take(MAX_LOG_ENTRIES)
                synchronized(lock) {
                    ringBuffer.clear()
                    lines.forEach { line ->
                        ringBuffer.addLast(
                            LogEntry(
                                id = idCounter.getAndIncrement(),
                                formatted = line,
                                level = parseLevelFromLine(line),
                            ),
                        )
                    }
                    _logs.value = ringBuffer.toList()
                }
            }
        }

        refreshLastCrash()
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
        val cleanMsg = message.replace('\n', ' ').trim()
        val line = "$timestamp [${level.code}/$tag] $cleanMsg"
        val entry = LogEntry(
            id = idCounter.getAndIncrement(),
            formatted = line,
            level = level,
        )

        val snapshot: List<LogEntry>
        synchronized(lock) {
            ringBuffer.addFirst(entry)
            while (ringBuffer.size > MAX_LOG_ENTRIES) {
                ringBuffer.removeLast()
            }
            snapshot = ringBuffer.toList()
            _logs.value = snapshot
        }

        persistAsync(snapshot)
    }

    fun refreshLastCrash() {
        val dir = logsDir ?: return
        val crashFile = File(dir, "last_crash.txt")
        if (!crashFile.exists()) {
            _lastCrash.value = null
            return
        }
        runCatching {
            val content = crashFile.readText(Charsets.UTF_8).trim()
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
            runCatching { File(dir, "runtime_logs.txt").delete() }
            runCatching { File(dir, "last_crash.txt").delete() }
        }
    }

    /**
     * Builds clipboard debug payload: last crash stack trace (if present) + latest 120 runtime logs,
     * strictly capped at [MAX_CLIPBOARD_CHARS] (25,000 chars) to avoid Android 1MB Binder overflow.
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

        val recentLogs = _logs.value.take(MAX_COPY_LOG_ENTRIES)
        sb.appendLine("--- 最近运行日志 (${recentLogs.size}/${MAX_LOG_ENTRIES}) ---")
        recentLogs.forEach { entry ->
            sb.appendLine(entry.formatted)
        }

        val raw = sb.toString()
        return if (raw.length <= MAX_CLIPBOARD_CHARS) {
            raw
        } else {
            val suffix = "\n... [已截断至 25,000 字符上限]"
            raw.take(MAX_CLIPBOARD_CHARS - suffix.length) + suffix
        }
    }

    fun buildFullExportText(
        cacheConfigSummary: String,
        cacheStatsSummary: String,
    ): String {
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
        if (crash != null) {
            sb.appendLine(crash.fullText)
        } else {
            sb.appendLine("无崩溃记录")
        }
        sb.appendLine()

        val allLogs = _logs.value
        sb.appendLine("[运行日志 (${allLogs.size}/${MAX_LOG_ENTRIES}，最新置顶)]")
        if (allLogs.isEmpty()) {
            sb.appendLine("暂无运行日志")
        } else {
            allLogs.forEach { entry ->
                sb.appendLine(entry.formatted)
            }
        }
        return sb.toString()
    }

    /**
     * Exports full diagnostic text to public Download/OJO/logs/OJO_log_yyyyMMdd_HHmmss.txt
     * via MediaStore.Downloads on Android 10+ (zero storage permission required).
     */
    suspend fun exportLogsToDownloads(
        context: Context,
        content: String,
    ): Result<String> = withContext(Dispatchers.IO) {
        runCatching {
            val fileName = "OJO_log_${LocalDateTime.now().format(fileTimeFormatter)}.txt"
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                val relativePath = "${Environment.DIRECTORY_DOWNLOADS}/OJO/logs"
                val values = ContentValues().apply {
                    put(MediaStore.Downloads.DISPLAY_NAME, fileName)
                    put(MediaStore.Downloads.MIME_TYPE, "text/plain")
                    put(MediaStore.Downloads.RELATIVE_PATH, relativePath)
                    put(MediaStore.Downloads.IS_PENDING, 1)
                }
                val resolver = context.contentResolver
                val uri = resolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values)
                    ?: error("无法创建 MediaStore 下载条目")
                try {
                    resolver.openOutputStream(uri)?.use { out ->
                        out.write(content.toByteArray(Charsets.UTF_8))
                        out.flush()
                    } ?: error("无法打开输出流")
                    values.clear()
                    values.put(MediaStore.Downloads.IS_PENDING, 0)
                    resolver.update(uri, values, null, null)
                } catch (t: Throwable) {
                    resolver.delete(uri, null, null)
                    throw t
                }
                "Download/OJO/logs/$fileName"
            } else {
                val targetDir = File(
                    context.getExternalFilesDir(Environment.DIRECTORY_DOWNLOADS) ?: context.filesDir,
                    "OJO/logs",
                ).apply { mkdirs() }
                val targetFile = File(targetDir, fileName)
                targetFile.writeText(content, Charsets.UTF_8)
                targetFile.absolutePath
            }
        }
    }

    private fun persistAsync(snapshot: List<LogEntry>) {
        val dir = logsDir ?: return
        ioScope.launch {
            runCatching {
                val file = File(dir, "runtime_logs.txt")
                file.writeText(
                    text = snapshot.joinToString(separator = "\n") { it.formatted },
                    charset = Charsets.UTF_8,
                )
            }
        }
    }

    private fun parseLevelFromLine(line: String): LogLevel = when {
        line.contains("[E/") -> LogLevel.ERROR
        line.contains("[W/") -> LogLevel.WARN
        line.contains("[D/") -> LogLevel.DEBUG
        else -> LogLevel.INFO
    }
}
