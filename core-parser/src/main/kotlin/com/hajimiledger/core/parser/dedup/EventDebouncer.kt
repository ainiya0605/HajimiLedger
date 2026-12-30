package com.hajimiledger.core.parser.dedup

import com.hajimiledger.core.model.CaptureChannel
import com.hajimiledger.core.parser.RawCaptureEvent
import java.security.MessageDigest

/**
 * L1 in-memory burst debouncer (1500ms sliding window, SPEC.md §4.4.2).
 * Only suppresses identical (channel, packageName, sourceInstanceKey, contentSha256) bursts;
 * distinct notification postTimes, distinct accessibility sessions, or null instance keys are NEVER dropped.
 */
class EventDebouncer(
    private val windowMs: Long = DEFAULT_WINDOW_MS,
    private val maxEntries: Int = DEFAULT_MAX_ENTRIES
) {
    init {
        require(windowMs > 0L) { "windowMs must be positive: $windowMs" }
        require(maxEntries > 0) { "maxEntries must be positive: $maxEntries" }
    }

    private data class DebounceKey(
        val channel: CaptureChannel,
        val packageName: String,
        val sourceInstanceKey: String,
        val contentDigestHex: String
    )

    private val seenTimestamps = LinkedHashMap<DebounceKey, Long>()

    @Synchronized
    fun shouldDrop(event: RawCaptureEvent): Boolean {
        val instanceKey = event.sourceInstanceKey ?: return false
        val nowMs = event.occurredAtEpochMs
        pruneExpiredLocked(nowMs)

        val key = DebounceKey(
            channel = event.channel,
            packageName = event.packageName,
            sourceInstanceKey = instanceKey,
            contentDigestHex = sha256Hex("${event.title}\u0000${event.text}")
        )

        val previousMs = seenTimestamps[key]
        if (previousMs != null && TimeWindowMath.isWithinWindow(previousMs, nowMs, windowMs)) {
            return true
        }

        seenTimestamps[key] = nowMs
        while (seenTimestamps.size > maxEntries) {
            val oldestKey = seenTimestamps.entries.first().key
            seenTimestamps.remove(oldestKey)
        }
        return false
    }

    @Synchronized
    fun clear() {
        seenTimestamps.clear()
    }

    private fun pruneExpiredLocked(nowMs: Long) {
        val iterator = seenTimestamps.entries.iterator()
        while (iterator.hasNext()) {
            val entry = iterator.next()
            if (nowMs >= entry.value && !TimeWindowMath.isWithinWindow(entry.value, nowMs, windowMs)) {
                iterator.remove()
            }
        }
    }

    private fun sha256Hex(input: String): String {
        val digest = MessageDigest.getInstance("SHA-256").digest(input.toByteArray(Charsets.UTF_8))
        return buildString(digest.size * 2) {
            for (b in digest) {
                val i = b.toInt() and 0xFF
                append(HEX_CHARS[i ushr 4])
                append(HEX_CHARS[i and 0x0F])
            }
        }
    }

    companion object {
        const val DEFAULT_WINDOW_MS: Long = 1_500L
        const val DEFAULT_MAX_ENTRIES: Int = 256
        private val HEX_CHARS = "0123456789abcdef".toCharArray()
    }
}

object TimeWindowMath {
    fun isWithinWindow(timeA: Long, timeB: Long, windowMs: Long): Boolean {
        require(windowMs >= 0L) { "windowMs must be non-negative: $windowMs" }
        val min = minOf(timeA, timeB)
        val max = maxOf(timeA, timeB)
        return if (min > Long.MAX_VALUE - windowMs) true else max <= min + windowMs
    }

    fun absDistanceSaturating(timeA: Long, timeB: Long): Long {
        val min = minOf(timeA, timeB)
        val max = maxOf(timeA, timeB)
        return try {
            Math.subtractExact(max, min)
        } catch (_: ArithmeticException) {
            Long.MAX_VALUE
        }
    }
}
