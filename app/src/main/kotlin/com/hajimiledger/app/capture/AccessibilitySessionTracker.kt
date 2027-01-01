package com.hajimiledger.app.capture

import java.util.concurrent.atomic.AtomicLong

/**
 * Tracks active payment completion page sessions for AccessibilityService (SPEC.md §4.4.2).
 * - Repeated redraws on the SAME unexited completion page (same package, window class, windowId,
 *   and normalized completion content within [SAME_CONTENT_REENTRY_GAP_MS]) reuse the same
 *   session key so L1/L2 suppresses redraw storms.
 * - Navigating to a non-payment screen ([onNonPaymentContent]), switching window/class/windowId,
 *   receiving a new `TYPE_WINDOW_STATE_CHANGED` relaunch after [WINDOW_STATE_RELAUNCH_GUARD_MS],
 *   leaving the app ([reset]), observing different payment text under the same class, OR seeing
 *   even identical payment text after a quiet gap >= [SAME_CONTENT_REENTRY_GAP_MS] increments
 *   the session counter so consecutive transactions are never silently collapsed into one key.
 */
class AccessibilitySessionTracker {
    private val sequence = AtomicLong(0L)
    private var currentPackage: String? = null
    private var currentWindowClass: String? = null
    private var currentWindowId: Int = UNSET_WINDOW_ID
    private var currentCompletionFingerprint: String? = null
    private var lastCompletionEpochMs: Long = 0L
    private var currentSessionKey: String? = null
    private val alipayWindowReceipts = LinkedHashMap<String, Long>()

    /**
     * Suppresses revisiting the exact same unclosed Alipay result window (e.g. switching back
     * 41 minutes later to the same `MspContainerActivity win=1914` still on the back stack).
     * Allows redraws/frame-2 enrichment within [SAME_CONTENT_REENTRY_GAP_MS] (15s), and allows
     * brand-new transactions (which open a new `windowId`).
     */
    @Synchronized
    fun shouldSuppressRevisitedAlipayWindow(
        packageName: String,
        windowId: Int,
        completionText: String,
        nowEpochMs: Long = System.currentTimeMillis()
    ): Boolean {
        if (packageName != "com.eg.android.AlipayGphone" || windowId < 0) return false
        val fingerprint = normalizeFingerprint(completionText)
        if (fingerprint.isEmpty()) return false
        // Prune entries older than TTL
        val it = alipayWindowReceipts.entries.iterator()
        while (it.hasNext()) {
            val age = nowEpochMs - it.next().value
            if (age < 0L || age > ALIPAY_WINDOW_REVISIT_TTL_MS) {
                it.remove()
            }
        }
        val key = "$windowId|$fingerprint"
        val firstSeenMs = alipayWindowReceipts[key]
        if (firstSeenMs == null) {
            alipayWindowReceipts[key] = nowEpochMs
            while (alipayWindowReceipts.size > MAX_TRACKED_ALIPAY_WINDOWS) {
                alipayWindowReceipts.remove(alipayWindowReceipts.entries.first().key)
            }
            return false
        }
        val elapsed = nowEpochMs - firstSeenMs
        // Within 15s: allow frame #2 / ENRICHED_BURST updates. Beyond 15s: revisited stale window -> suppress!
        return elapsed >= SAME_CONTENT_REENTRY_GAP_MS
    }

    @Synchronized
    fun onWindowStateChanged(
        packageName: String,
        windowClassName: String?,
        windowId: Int = UNSET_WINDOW_ID,
        nowEpochMs: Long = System.currentTimeMillis()
    ): String {
        val normalizedClass = windowClassName?.trim().orEmpty()
        val windowIdChanged = windowId != UNSET_WINDOW_ID &&
            currentWindowId != UNSET_WINDOW_ID &&
            windowId != currentWindowId
        val relaunchedSameClassAfterCompletion = currentCompletionFingerprint != null &&
            (nowEpochMs - lastCompletionEpochMs) >= WINDOW_STATE_RELAUNCH_GUARD_MS
        if (packageName != currentPackage ||
            normalizedClass != currentWindowClass ||
            windowIdChanged ||
            relaunchedSameClassAfterCompletion ||
            currentSessionKey == null
        ) {
            return startNewSessionLocked(packageName, normalizedClass, windowId, fingerprint = null, nowEpochMs = 0L)
        }
        return currentSessionKey!!
    }

    @Synchronized
    fun currentOrNewSessionKey(packageName: String): String {
        if (packageName != currentPackage || currentSessionKey == null) {
            return startNewSessionLocked(packageName, "", UNSET_WINDOW_ID, fingerprint = null, nowEpochMs = 0L)
        }
        return currentSessionKey!!
    }

    /**
     * Called when the foreground Accessibility content in [packageName] is NOT a payment
     * completion screen (e.g., user dismissed the payment receipt back to chat/home inside the
     * same single-Activity host). Ends any active completion session so the next payment receipt
     * is guaranteed a fresh session key.
     */
    @Synchronized
    fun onNonPaymentContent(packageName: String) {
        if (currentPackage == packageName && currentCompletionFingerprint != null) {
            currentCompletionFingerprint = null
            lastCompletionEpochMs = 0L
            currentSessionKey = null
        }
    }

    /**
     * Resolves the session key for an extracted payment completion screen.
     * Reuses the active session key ONLY when the package, window class, windowId (if known),
     * and completion screen fingerprint all match within [SAME_CONTENT_REENTRY_GAP_MS].
     */
    @Synchronized
    fun resolveCompletionSessionKey(
        packageName: String,
        windowClassName: String?,
        windowId: Int = UNSET_WINDOW_ID,
        completionText: String,
        nowEpochMs: Long = System.currentTimeMillis()
    ): String {
        val normalizedClass = windowClassName?.trim().orEmpty()
        val fingerprint = normalizeFingerprint(completionText)
        val classMismatch = normalizedClass.isNotEmpty() &&
            !currentWindowClass.isNullOrEmpty() &&
            normalizedClass != currentWindowClass
        val windowIdChanged = windowId != UNSET_WINDOW_ID &&
            currentWindowId != UNSET_WINDOW_ID &&
            windowId != currentWindowId
        val fingerprintChanged = currentCompletionFingerprint != null &&
            currentCompletionFingerprint != fingerprint
        val clockMovedBackward = currentCompletionFingerprint != null &&
            lastCompletionEpochMs > 0L &&
            nowEpochMs < lastCompletionEpochMs
        val idleGapElapsed = currentCompletionFingerprint != null &&
            lastCompletionEpochMs > 0L &&
            (nowEpochMs - lastCompletionEpochMs) >= SAME_CONTENT_REENTRY_GAP_MS

        if (currentSessionKey == null ||
            packageName != currentPackage ||
            classMismatch ||
            windowIdChanged ||
            fingerprintChanged ||
            clockMovedBackward ||
            idleGapElapsed
        ) {
            return startNewSessionLocked(packageName, normalizedClass, windowId, fingerprint, nowEpochMs)
        }

        if (currentWindowClass.isNullOrEmpty() && normalizedClass.isNotEmpty()) {
            currentWindowClass = normalizedClass
        }
        if (currentWindowId == UNSET_WINDOW_ID && windowId != UNSET_WINDOW_ID) {
            currentWindowId = windowId
        }
        currentCompletionFingerprint = fingerprint
        lastCompletionEpochMs = nowEpochMs
        return currentSessionKey!!
    }

    @Synchronized
    fun reset() {
        currentPackage = null
        currentWindowClass = null
        currentWindowId = UNSET_WINDOW_ID
        currentCompletionFingerprint = null
        lastCompletionEpochMs = 0L
        currentSessionKey = null
    }

    private fun startNewSessionLocked(
        packageName: String,
        windowClass: String,
        windowId: Int,
        fingerprint: String?,
        nowEpochMs: Long
    ): String {
        currentPackage = packageName
        currentWindowClass = windowClass
        currentWindowId = windowId
        currentCompletionFingerprint = fingerprint
        lastCompletionEpochMs = if (fingerprint != null) nowEpochMs else 0L
        val id = sequence.incrementAndGet()
        val key = "acc:$packageName#$id"
        currentSessionKey = key
        return key
    }

    private val COMPLETION_MARKER_REGEX = Regex(
        "支付成功|付款成功|收款成功|退款成功|已收钱|已付款|到账成功|转账成功|已转账|已发起转账|转账已发起|等待朋友确认收款|等待对方确认收款|待朋友收款|待对方收款|待对方确认收款|已转给|已转出|红包已发出|已发出红包|已发红包|塞钱成功|下单成功|买家已付款|消费成功|扣款成功|成功付款|退款已到账|退款完成|已原路退回|交易成功"
    )
    private val PRIMARY_AMOUNT_REGEX = Regex("[¥￥$€£₩]\\s*\\d[\\d,]*(?:\\.\\d{1,2})?|\\d[\\d,]*(?:\\.\\d{1,2})?\\s*元")

    private fun normalizeFingerprint(text: String): String {
        val nonEmptyLines = text.lineSequence()
            .map { it.trim() }
            .filter { it.isNotEmpty() }
            .toList()
        if (nonEmptyLines.isEmpty()) return ""

        // Build a compact core signature from the completion marker and primary amount token so
        // dynamic ad banners, coupon countdowns, or button label flips on the same receipt page
        // do not mint brand-new session keys and trigger duplicate-review storms.
        val marker = nonEmptyLines.firstNotNullOfOrNull { COMPLETION_MARKER_REGEX.find(it)?.value }
        val primaryAmount = nonEmptyLines.firstNotNullOfOrNull {
            PRIMARY_AMOUNT_REGEX.find(it)?.value?.replace(Regex("\\s+"), "")
        }
        if (marker != null && primaryAmount != null) {
            return "core|$marker|$primaryAmount"
        }
        return nonEmptyLines.joinToString("|")
    }

    companion object {
        const val UNSET_WINDOW_ID: Int = -1
        const val WINDOW_STATE_RELAUNCH_GUARD_MS: Long = 1_500L
        const val SAME_CONTENT_REENTRY_GAP_MS: Long = 15_000L
        const val ALIPAY_WINDOW_REVISIT_TTL_MS: Long = 24L * 60L * 60L * 1000L
        private const val MAX_TRACKED_ALIPAY_WINDOWS: Int = 64
    }
}
