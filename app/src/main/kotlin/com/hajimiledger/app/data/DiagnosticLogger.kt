package com.hajimiledger.app.data

import android.content.Context
import android.os.Build
import androidx.core.content.pm.PackageInfoCompat
import com.hajimiledger.app.capture.PermissionHealthChecker
import java.io.File
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.launch

data class DiagnosticLogSummary(
    val fileCount: Int,
    val totalBytes: Long
) {
    fun formatHumanSize(): String = when {
        totalBytes < 1024L -> "${totalBytes} B"
        totalBytes < 1024L * 1024L -> String.format(Locale.US, "%.1f KB", totalBytes / 1024.0)
        else -> String.format(Locale.US, "%.2f MB", totalBytes / (1024.0 * 1024.0))
    }
}

/**
 * 100% offline, rotating daily diagnostic logger stored strictly inside app-private filesDir
 * (`diagnostic_logs/YYYY-MM-DD.log`).
 *
 * - Thread-safe async writes on a dedicated IO scope so callers (Accessibility / Notification
 *   services) are never blocked.
 * - Sanitizes sensitive numbers via [LogSanitizer] before persisting.
 * - Retains at most [RETENTION_DAYS] days and caps each daily file at [MAX_BYTES_PER_DAY].
 * - Exports a date range as plain text `.log` with suggested filename `YYYY-MM-DD_YYYY-MM-DD.log`.
 */
class DiagnosticLogger(
    private val logDir: File,
    private val clockEpochMs: () -> Long = { System.currentTimeMillis() },
    private val zoneId: ZoneId = ZoneId.systemDefault(),
    private val ioScope: CoroutineScope? = CoroutineScope(SupervisorJob() + Dispatchers.IO),
    private val headerProvider: () -> String = { "" }
) {
    constructor(context: Context, ioScope: CoroutineScope) : this(
        logDir = File(context.applicationContext.filesDir, LOG_DIR_NAME),
        ioScope = ioScope,
        headerProvider = { buildDeviceHeader(context.applicationContext) }
    )

    private val fileLock = Any()
    private val writeQueue = Channel<Pair<Long, String>>(
        capacity = WRITE_QUEUE_CAPACITY,
        onBufferOverflow = BufferOverflow.DROP_OLDEST
    )

    init {
        ioScope?.launch(Dispatchers.IO) {
            for ((epochMs, line) in writeQueue) {
                writeLineSafe(epochMs, line)
            }
        }
    }

    fun log(tag: String, message: String) {
        val nowMs = clockEpochMs()
        val sanitizedMsg = LogSanitizer.sanitize(message)
            .replace("\r\n", " | ")
            .replace('\n', ' ')
            .replace('\r', ' ')
            .let { if (it.length > MAX_MESSAGE_CHARS) it.take(MAX_MESSAGE_CHARS) + "...(truncated)" else it }
        val line = formatLine(nowMs, tag, sanitizedMsg)
        if (ioScope != null) {
            writeQueue.trySend(nowMs to line)
        } else {
            writeLineSafe(nowMs, line)
        }
    }

    fun writeLineSync(tag: String, message: String) {
        val nowMs = clockEpochMs()
        val sanitizedMsg = LogSanitizer.sanitize(message)
            .replace("\r\n", " | ")
            .replace('\n', ' ')
            .replace('\r', ' ')
            .let { if (it.length > MAX_MESSAGE_CHARS) it.take(MAX_MESSAGE_CHARS) + "...(truncated)" else it }
        writeLineSafe(nowMs, formatLine(nowMs, tag, sanitizedMsg))
    }

    fun suggestedExportFileName(days: Int, today: LocalDate = currentDate()): String {
        val safeDays = days.coerceIn(1, RETENTION_DAYS)
        val startDate = today.minusDays((safeDays - 1).toLong())
        return "${DATE_FMT.format(startDate)}_${DATE_FMT.format(today)}.log"
    }

    fun exportRangeText(days: Int, today: LocalDate = currentDate()): String {
        val safeDays = days.coerceIn(1, RETENTION_DAYS)
        val startDate = today.minusDays((safeDays - 1).toLong())
        val sb = StringBuilder(4096)
        val deviceHeader = headerProvider().trim()
        sb.appendLine("=== 基米记米 诊断日志 ===")
        sb.appendLine("时间区间: ${DATE_FMT.format(startDate)} ~ ${DATE_FMT.format(today)} (近 $safeDays 天)")
        if (deviceHeader.isNotEmpty()) {
            sb.appendLine(deviceHeader)
        }
        sb.appendLine("说明: 仅包含服务连接状态、白名单应用窗口/通知诊断信息与解析结果，长数字已脱敏。")
        sb.appendLine("======================================")

        synchronized(fileLock) {
            var cursor = startDate
            var wroteAnyDay = false
            while (!cursor.isAfter(today)) {
                val file = File(logDir, "${DATE_FMT.format(cursor)}.log")
                if (file.exists() && file.isFile && file.length() > 0L) {
                    wroteAnyDay = true
                    sb.appendLine()
                    sb.appendLine("--- ${DATE_FMT.format(cursor)} ---")
                    runCatching {
                        sb.append(file.readText(Charsets.UTF_8))
                        if (!sb.endsWith("\n")) sb.appendLine()
                    }.onFailure { err ->
                        sb.appendLine("[READ_ERROR] ${err.message}")
                    }
                }
                cursor = cursor.plusDays(1)
            }
            if (!wroteAnyDay) {
                sb.appendLine()
                sb.appendLine("(所选时间区间内暂无日志记录)")
            }
        }
        return sb.toString()
    }

    fun summary(): DiagnosticLogSummary = synchronized(fileLock) {
        if (!logDir.exists()) return DiagnosticLogSummary(0, 0L)
        val files = logDir.listFiles { f -> f.isFile && f.name.endsWith(".log") }.orEmpty()
        DiagnosticLogSummary(
            fileCount = files.size,
            totalBytes = files.sumOf { it.length() }
        )
    }

    fun clearAll() {
        synchronized(fileLock) {
            if (!logDir.exists()) return
            logDir.listFiles { f -> f.isFile && f.name.endsWith(".log") }?.forEach {
                runCatching { it.delete() }
            }
        }
    }

    private fun writeLineSafe(epochMs: Long, line: String) {
        synchronized(fileLock) {
            runCatching {
                if (!logDir.exists()) {
                    logDir.mkdirs()
                }
                val date = Instant.ofEpochMilli(epochMs).atZone(zoneId).toLocalDate()
                val file = File(logDir, "${DATE_FMT.format(date)}.log")
                val payload = (line + "\n").toByteArray(Charsets.UTF_8)
                val currentSize = if (file.exists()) file.length() else 0L
                if (currentSize + payload.size > MAX_BYTES_PER_DAY) {
                    return
                }
                file.appendBytes(payload)
                pruneExpiredLocked(today = date)
            }
        }
    }

    private fun pruneExpiredLocked(today: LocalDate) {
        val cutoff = today.minusDays((RETENTION_DAYS - 1).toLong())
        val files = logDir.listFiles { f -> f.isFile && f.name.endsWith(".log") }.orEmpty()
        for (file in files) {
            val datePart = file.name.removeSuffix(".log")
            val parsed = runCatching { LocalDate.parse(datePart, DATE_FMT) }.getOrNull() ?: continue
            if (parsed.isBefore(cutoff)) {
                runCatching { file.delete() }
            }
        }
    }

    private fun formatLine(epochMs: Long, tag: String, message: String): String {
        val ts = Instant.ofEpochMilli(epochMs).atZone(zoneId).format(TS_FMT)
        return "$ts [$tag] $message"
    }

    private fun currentDate(): LocalDate = Instant.ofEpochMilli(clockEpochMs()).atZone(zoneId).toLocalDate()

    companion object {
        const val LOG_DIR_NAME = "diagnostic_logs"
        const val RETENTION_DAYS = 14
        private const val WRITE_QUEUE_CAPACITY = 256
        private const val MAX_BYTES_PER_DAY = 2L * 1024L * 1024L
        private const val MAX_MESSAGE_CHARS = 900

        private val DATE_FMT: DateTimeFormatter = DateTimeFormatter.ofPattern("yyyy-MM-dd", Locale.US)
        private val TS_FMT: DateTimeFormatter = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss.SSS", Locale.US)

        private fun buildDeviceHeader(context: Context): String {
            val version = runCatching {
                val info = context.packageManager.getPackageInfo(context.packageName, 0)
                "${info.versionName} (code=${PackageInfoCompat.getLongVersionCode(info)})"
            }.getOrDefault("unknown")
            val health = PermissionHealthChecker.inspect(context)
            return buildString {
                appendLine("应用版本: 基米记米 v$version")
                appendLine("设备信息: ${Build.MANUFACTURER} ${Build.MODEL} / Android ${Build.VERSION.RELEASE} (API ${Build.VERSION.SDK_INT})")
                appendLine("通知权限: enabled=${health.notificationListenerGranted}, connected=${health.notificationListenerConnected}")
                appendLine("无障碍状态: enabled=${health.accessibilityServiceEnabled}, connected=${health.accessibilityServiceConnected}")
                appendLine("后台优化白名单: ignored=${health.batteryOptimizationIgnored}, postNotif=${health.postNotificationsGranted}, overlay=${health.overlayPermissionGranted}")
            }.trimEnd()
        }
    }
}
