package com.ojo.app.diagnostics

import android.content.Context
import android.os.Build
import com.ojo.app.BuildConfig
import java.io.File
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter

/**
 * Global uncaught exception handler mounted at the earliest stage of [com.ojo.app.OjoApplication.onCreate].
 * Synchronously writes full crash metadata and stack trace to `filesDir/logs/last_crash.txt`
 * before delegating to the previous default handler.
 */
class OjoCrashHandler private constructor(
    private val appContext: Context,
    private val previousHandler: Thread.UncaughtExceptionHandler?,
) : Thread.UncaughtExceptionHandler {

    override fun uncaughtException(thread: Thread, throwable: Throwable) {
        writeCrashReportSync(thread, throwable)
        previousHandler?.uncaughtException(thread, throwable)
    }

    private fun writeCrashReportSync(thread: Thread, throwable: Throwable) {
        runCatching {
            val now = LocalDateTime.now()
            val fullTime = now.format(DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss"))
            val shortTime = now.format(DateTimeFormatter.ofPattern("MM-dd HH:mm"))

            val logsDir = File(appContext.filesDir, "logs").apply { mkdirs() }
            val crashFile = File(logsDir, "last_crash.txt")

            val report = buildString {
                appendLine("CrashTime: $fullTime")
                appendLine("CrashTimeShort: $shortTime")
                appendLine("Version: ${BuildConfig.VERSION_NAME} (versionCode=${BuildConfig.VERSION_CODE})")
                appendLine("Device: ${Build.MANUFACTURER} ${Build.MODEL}")
                appendLine("Android: ${Build.VERSION.RELEASE} (API ${Build.VERSION.SDK_INT})")
                appendLine("Route: ${OjoAppLogger.currentRoute}")
                appendLine("Thread: ${thread.name}")
                appendLine("Exception: ${throwable.javaClass.name}: ${throwable.message.orEmpty()}")
                appendLine("----------------------------------------")
                appendLine(throwable.stackTraceToString())
            }

            crashFile.writeText(report, Charsets.UTF_8)
        }
    }

    companion object {
        private val VERSION_CODE_REGEX = Regex("versionCode=(\\d+)")

        @Volatile
        private var installed = false

        fun install(appContext: Context) {
            if (installed) return
            installed = true
            val previous = Thread.getDefaultUncaughtExceptionHandler()
            Thread.setDefaultUncaughtExceptionHandler(
                OjoCrashHandler(appContext.applicationContext, previous),
            )
            OjoAppLogger.i("CrashHandler", "全局崩溃捕获钩子已挂载")
            cleanupOutdatedCrashIfNeeded(appContext.applicationContext)
        }

        /**
         * Deletes `filesDir/logs/last_crash.txt` automatically if its recorded `versionCode`
         * is strictly lower than [BuildConfig.VERSION_CODE]. Same-version crashes remain intact.
         */
        fun cleanupOutdatedCrashIfNeeded(appContext: Context): Boolean {
            val crashFile = File(File(appContext.filesDir, "logs"), "last_crash.txt")
            val deletedOldVersion = deleteIfOutdated(crashFile) ?: return false
            OjoAppLogger.i(
                "CrashHandler",
                "已自动清理旧版本崩溃记录 (oldVersionCode=$deletedOldVersion, currentVersionCode=${BuildConfig.VERSION_CODE})",
            )
            return true
        }

        /**
         * Checks [crashFile] and deletes it when its recorded `versionCode` is strictly lower than
         * [BuildConfig.VERSION_CODE]. Returns the deleted old versionCode, or `null` if kept.
         */
        internal fun deleteIfOutdated(crashFile: File): Int? {
            if (!crashFile.exists()) return null
            val recordedVersionCode = runCatching {
                val head = crashFile.bufferedReader(Charsets.UTF_8).use { reader ->
                    buildString {
                        repeat(6) {
                            val line = reader.readLine() ?: return@repeat
                            appendLine(line)
                        }
                    }
                }
                VERSION_CODE_REGEX.find(head)?.groupValues?.getOrNull(1)?.toIntOrNull()
            }.getOrNull() ?: return null

            if (recordedVersionCode < BuildConfig.VERSION_CODE) {
                val deleted = runCatching { crashFile.delete() }.getOrDefault(false)
                if (deleted || !crashFile.exists()) {
                    return recordedVersionCode
                }
            }
            return null
        }
    }
}
