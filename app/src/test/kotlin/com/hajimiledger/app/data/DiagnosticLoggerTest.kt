package com.hajimiledger.app.data

import java.io.File
import java.time.LocalDate
import java.time.ZoneId
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class DiagnosticLoggerTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    @Test
    fun `suggestedExportFileName formats date range with log extension`() {
        val zone = ZoneId.of("Asia/Shanghai")
        val fixedDay = LocalDate.of(2026, 12, 31)
        val logger = DiagnosticLogger(
            logDir = File(tempFolder.root, "logs"),
            clockEpochMs = { fixedDay.atStartOfDay(zone).toInstant().toEpochMilli() },
            zoneId = zone,
            ioScope = null
        )

        assertEquals("2026-12-31_2026-12-31.log", logger.suggestedExportFileName(1))
        assertEquals("2026-12-29_2026-12-31.log", logger.suggestedExportFileName(3))
        assertEquals("2026-12-25_2026-12-31.log", logger.suggestedExportFileName(7))
        assertEquals("2026-12-18_2026-12-31.log", logger.suggestedExportFileName(14))
        assertEquals("2026-12-18_2026-12-31.log", logger.suggestedExportFileName(99))
    }

    @Test
    fun `writes daily logs, sanitizes long numbers, prunes old files, exports selected range, and clears`() {
        val zone = ZoneId.of("Asia/Shanghai")
        val logDir = File(tempFolder.root, "diag_logs")
        var currentMs = LocalDate.of(2026, 12, 10).atTime(12, 0).atZone(zone).toInstant().toEpochMilli()

        val logger = DiagnosticLogger(
            logDir = logDir,
            clockEpochMs = { currentMs },
            zoneId = zone,
            ioScope = null,
            headerProvider = { "应用版本: 基米记米 v0.3.3" }
        )

        // Day 1 (older than 14 days once we reach Dec 31 -> must be pruned!)
        logger.writeLineSync("ACC_SVC", "old entry")

        // Day Dec 29
        currentMs = LocalDate.of(2026, 12, 29).atTime(9, 15).atZone(zone).toInstant().toEpochMilli()
        logger.writeLineSync("NOTIF_IN", "card=6222021234567890123 paid 50.00")

        // Day Dec 31
        currentMs = LocalDate.of(2026, 12, 31).atTime(1, 45).atZone(zone).toInstant().toEpochMilli()
        logger.writeLineSync("ACC_TEXT", "已发起转账 ¥88.00")

        // Pruned old Dec 10 file
        assertFalse(File(logDir, "2026-12-10.log").exists())
        assertEquals(2, logger.summary().fileCount)

        val exported3Days = logger.exportRangeText(days = 3)
        assertTrue(exported3Days.contains("时间区间: 2026-12-29 ~ 2026-12-31"))
        assertTrue(exported3Days.contains("基米记米 v0.3.3"))
        assertTrue(exported3Days.contains("已发起转账 ¥88.00"))
        assertTrue(exported3Days.contains("--- 2026-12-29 ---"))
        assertTrue(exported3Days.contains("--- 2026-12-31 ---"))
        assertFalse("Long card number must be sanitized in logs", exported3Days.contains("6222021234567890123"))

        val exported1Day = logger.exportRangeText(days = 1)
        assertTrue(exported1Day.contains("--- 2026-12-31 ---"))
        assertFalse(exported1Day.contains("--- 2026-12-29 ---"))

        logger.clearAll()
        assertEquals(0, logger.summary().fileCount)
        assertTrue(logger.exportRangeText(days = 3).contains("暂无日志记录"))
    }
}
