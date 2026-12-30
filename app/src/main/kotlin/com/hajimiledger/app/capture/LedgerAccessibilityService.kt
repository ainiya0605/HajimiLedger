package com.hajimiledger.app.capture

import android.accessibilityservice.AccessibilityService
import android.content.Intent
import android.os.SystemClock
import android.util.Log
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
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
 * Also tracks live [isConnected] state so ColorOS "fake enabled / unbound after upgrade" states
 * are immediately visible in diagnostics, and records sanitized payment-related diagnostic entries
 * (never ordinary friend chats) into [com.hajimiledger.app.data.DiagnosticLogger].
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
    private var lastDiagTextKey: String? = null
    private var lastDiagTextElapsedMs: Long = 0L

    override fun onCreate() {
        super.onCreate()
        serviceScope.launch {
            for (rawEvent in eventQueue) {
                val app = application as? HajimiLedgerApp ?: continue
                runCatching {
                    app.container.captureOrchestrator.process(rawEvent)
                }.onFailure { err ->
                    Log.w(TAG, "Failed to process accessibility capture event", err)
                    app.container.diagnosticLogger.log(
                        "ACC_ERR",
                        "pkg=${rawEvent.packageName} err=${err.javaClass.simpleName}:${err.message}"
                    )
                }
            }
        }
    }

    override fun onServiceConnected() {
        super.onServiceConnected()
        isConnected = true
        (application as? HajimiLedgerApp)?.container?.diagnosticLogger?.log("ACC_SVC", "onServiceConnected")
    }

    override fun onUnbind(intent: Intent?): Boolean {
        isConnected = false
        (application as? HajimiLedgerApp)?.container?.diagnosticLogger?.log("ACC_SVC", "onUnbind")
        return super.onUnbind(intent)
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        if (event == null) return
        val app = application as? HajimiLedgerApp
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
            if (!className.isNullOrBlank()) {
                app?.container?.diagnosticLogger?.log("ACC_WIN", "pkg=$pkg cls=$className win=$windowId")
            }
        } else {
            lastContentScanPkg = pkg
            lastContentScanElapsedMs = elapsedMs
        }

        val extracted = extractFromCandidateRoots(pkg, event)
        val screenText = extracted.paymentScreenText

        if (screenText == null) {
            if (extracted.paymentHintSample != null && app != null) {
                logSampledDiagnosticText(app, pkg, className.orEmpty(), extracted.paymentHintSample, elapsedMs, matched = false)
            }
            sessionTracker.onNonPaymentContent(pkg)
            return
        }

        if (app != null) {
            logSampledDiagnosticText(app, pkg, className.orEmpty(), screenText, elapsedMs, matched = true)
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
            app?.container?.diagnosticLogger?.log("ACC_DROP", "pkg=$pkg closed=${sendResult.isClosed}")
        }
    }

    private data class RootExtractionResult(
        val paymentScreenText: String?,
        val paymentHintSample: String?
    )

    private fun extractFromCandidateRoots(pkg: String, event: AccessibilityEvent): RootExtractionResult {
        var sample: String? = null

        val activeRoot = rootInActiveWindow
        if (activeRoot != null) {
            try {
                val matched = AccessibilityNodeTextExtractor.extractPaymentScreenText(activeRoot)
                if (matched != null) return RootExtractionResult(matched, matched)
                sample = AccessibilityNodeTextExtractor.extractPaymentHintSample(activeRoot)
            } finally {
                AccessibilityNodeTextExtractor.recycleSafely(activeRoot)
            }
        }

        // Some WeChat/Alipay transfer and red-packet confirmation sheets render in an overlay dialog
        // window separate from rootInActiveWindow. Inspect same-package interactive windows safely.
        val interactiveWindows = runCatching { windows }.getOrNull().orEmpty()
        for (win in interactiveWindows) {
            val winRoot = win.root ?: continue
            try {
                val winPkg = winRoot.packageName?.toString()
                if (winPkg != pkg) continue
                val matched = AccessibilityNodeTextExtractor.extractPaymentScreenText(winRoot)
                if (matched != null) return RootExtractionResult(matched, matched)
                if (sample == null) {
                    sample = AccessibilityNodeTextExtractor.extractPaymentHintSample(winRoot)
                }
            } finally {
                AccessibilityNodeTextExtractor.recycleSafely(winRoot)
            }
        }

        // Last resort: check event.source root if it belongs to the whitelisted package.
        val srcNode: AccessibilityNodeInfo? = runCatching { event.source }.getOrNull()
        if (srcNode != null) {
            try {
                val srcPkg = srcNode.packageName?.toString()
                if (srcPkg == pkg) {
                    val matched = AccessibilityNodeTextExtractor.extractPaymentScreenText(srcNode)
                    if (matched != null) return RootExtractionResult(matched, matched)
                    if (sample == null) {
                        sample = AccessibilityNodeTextExtractor.extractPaymentHintSample(srcNode)
                    }
                }
            } finally {
                AccessibilityNodeTextExtractor.recycleSafely(srcNode)
            }
        }

        return RootExtractionResult(paymentScreenText = null, paymentHintSample = sample)
    }

    private fun logSampledDiagnosticText(
        app: HajimiLedgerApp,
        pkg: String,
        cls: String,
        text: String,
        elapsedMs: Long,
        matched: Boolean
    ) {
        val compact = text.lineSequence().map { it.trim() }.filter { it.isNotEmpty() }.take(18).joinToString(" | ")
        val dedupKey = "$matched|$pkg|$compact"
        if (dedupKey == lastDiagTextKey && (elapsedMs - lastDiagTextElapsedMs) < DIAG_DEDUP_MS) {
            return
        }
        lastDiagTextKey = dedupKey
        lastDiagTextElapsedMs = elapsedMs
        val tag = if (matched) "ACC_TEXT" else "ACC_MISS"
        app.container.diagnosticLogger.log(tag, "pkg=$pkg cls=$cls lines=$compact")
    }

    override fun onInterrupt() {
        (application as? HajimiLedgerApp)?.container?.diagnosticLogger?.log("ACC_SVC", "onInterrupt")
        sessionTracker.reset()
        lastContentScanPkg = null
        lastContentScanElapsedMs = 0L
    }

    override fun onDestroy() {
        isConnected = false
        (application as? HajimiLedgerApp)?.container?.diagnosticLogger?.log("ACC_SVC", "onDestroy")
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
        private const val DIAG_DEDUP_MS: Long = 2_000L
        const val CONTENT_SCAN_THROTTLE_MS: Long = 400L

        @Volatile
        var isConnected: Boolean = false
            private set
    }
}
