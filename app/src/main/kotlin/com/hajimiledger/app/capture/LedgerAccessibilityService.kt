package com.hajimiledger.app.capture

import android.accessibilityservice.AccessibilityService
import android.os.SystemClock
import android.util.Log
import android.view.accessibility.AccessibilityEvent
import com.hajimiledger.app.HajimiLedgerApp
import com.hajimiledger.core.model.CaptureChannel
import com.hajimiledger.core.parser.RawCaptureEvent
import com.hajimiledger.core.parser.SupportedPackages
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.launch

/**
 * Minimal-privilege AccessibilityService restricted strictly to WeChat & Alipay payment-completion
 * screens (SPEC.md §4.1 & §6.2). Password nodes are always skipped, and all acquired
 * AccessibilityNodeInfo handles are deterministically recycled.
 *
 * Events are throttled per package for rapid `TYPE_WINDOW_CONTENT_CHANGED` redraws using a
 * monotonic clock and processed strictly sequentially through a single consumer coroutine so
 * Event #1 finishes committing before Event #2 runs deduplication.
 */
class LedgerAccessibilityService : AccessibilityService() {

    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val sessionTracker = AccessibilitySessionTracker()
    private val eventQueue = Channel<RawCaptureEvent>(
        capacity = EVENT_QUEUE_CAPACITY,
        onBufferOverflow = BufferOverflow.DROP_OLDEST
    )
    private var lastContentScanPkg: String? = null
    private var lastContentScanElapsedMs: Long = 0L

    override fun onCreate() {
        super.onCreate()
        serviceScope.launch {
            for (rawEvent in eventQueue) {
                val app = application as? HajimiLedgerApp ?: continue
                runCatching {
                    app.container.captureOrchestrator.process(rawEvent)
                }.onFailure { err ->
                    Log.w(TAG, "Failed to process accessibility capture event", err)
                }
            }
        }
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        if (event == null) return
        val pkg = event.packageName?.toString()?.trim().orEmpty()
        if (pkg.isEmpty() || !SupportedPackages.isAllowed(CaptureChannel.ACCESSIBILITY, pkg)) {
            if (event.eventType == AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED) {
                // Leaving payment app resets session so returning starts a fresh session ID
                sessionTracker.reset()
                lastContentScanPkg = null
                lastContentScanElapsedMs = 0L
            }
            return
        }

        val eventType = event.eventType
        if (eventType != AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED &&
            eventType != AccessibilityEvent.TYPE_WINDOW_CONTENT_CHANGED
        ) {
            return
        }

        val nowMs = System.currentTimeMillis()
        val elapsedMs = SystemClock.elapsedRealtime()
        if (eventType == AccessibilityEvent.TYPE_WINDOW_CONTENT_CHANGED &&
            pkg == lastContentScanPkg &&
            (elapsedMs - lastContentScanElapsedMs) < CONTENT_SCAN_THROTTLE_MS
        ) {
            return
        }

        val className = event.className?.toString()
        val windowId = event.windowId
        if (eventType == AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED) {
            sessionTracker.onWindowStateChanged(pkg, className, windowId, nowEpochMs = nowMs)
            lastContentScanPkg = null
            lastContentScanElapsedMs = 0L
        } else {
            lastContentScanPkg = pkg
            lastContentScanElapsedMs = elapsedMs
        }

        val root = rootInActiveWindow ?: return
        val screenText = try {
            AccessibilityNodeTextExtractor.extractPaymentScreenText(root)
        } finally {
            AccessibilityNodeTextExtractor.recycleSafely(root)
        }

        if (screenText == null) {
            sessionTracker.onNonPaymentContent(pkg)
            return
        }

        val sessionKey = sessionTracker.resolveCompletionSessionKey(
            packageName = pkg,
            windowClassName = className,
            windowId = windowId,
            completionText = screenText,
            nowEpochMs = nowMs
        )

        val rawEvent = RawCaptureEvent(
            channel = CaptureChannel.ACCESSIBILITY,
            packageName = pkg,
            title = className.orEmpty(),
            text = screenText,
            occurredAtEpochMs = nowMs,
            sourceInstanceKey = sessionKey,
            windowHint = className
        )

        val sendResult = eventQueue.trySend(rawEvent)
        if (!sendResult.isSuccess) {
            Log.w(TAG, "Accessibility capture event enqueue failed: closed=${sendResult.isClosed}")
        }
    }

    override fun onInterrupt() {
        sessionTracker.reset()
        lastContentScanPkg = null
        lastContentScanElapsedMs = 0L
    }

    override fun onDestroy() {
        sessionTracker.reset()
        lastContentScanPkg = null
        lastContentScanElapsedMs = 0L
        eventQueue.close()
        serviceScope.cancel()
        super.onDestroy()
    }

    companion object {
        private const val TAG = "LedgerAccessibility"
        private const val EVENT_QUEUE_CAPACITY: Int = 32
        const val CONTENT_SCAN_THROTTLE_MS: Long = 400L
    }
}
