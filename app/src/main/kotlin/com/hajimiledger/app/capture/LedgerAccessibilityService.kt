package com.hajimiledger.app.capture

import android.accessibilityservice.AccessibilityService
import android.view.accessibility.AccessibilityEvent
import com.hajimiledger.app.HajimiLedgerApp
import com.hajimiledger.core.model.CaptureChannel
import com.hajimiledger.core.parser.RawCaptureEvent
import com.hajimiledger.core.parser.SupportedPackages
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch

/**
 * Minimal-privilege AccessibilityService restricted strictly to WeChat & Alipay payment-completion
 * screens (SPEC.md §4.1 & §6.2). Password nodes are always skipped, and all acquired
 * AccessibilityNodeInfo handles are deterministically recycled.
 */
class LedgerAccessibilityService : AccessibilityService() {

    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val sessionTracker = AccessibilitySessionTracker()

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        if (event == null) return
        val pkg = event.packageName?.toString()?.trim().orEmpty()
        if (pkg.isEmpty() || !SupportedPackages.isAllowed(CaptureChannel.ACCESSIBILITY, pkg)) {
            if (event.eventType == AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED) {
                // Leaving payment app resets session so returning starts a fresh session ID
                sessionTracker.reset()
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
        val className = event.className?.toString()
        val windowId = event.windowId
        if (eventType == AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED) {
            sessionTracker.onWindowStateChanged(pkg, className, windowId, nowEpochMs = nowMs)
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

        val app = application as? HajimiLedgerApp ?: return
        serviceScope.launch {
            runCatching {
                app.container.captureOrchestrator.process(rawEvent)
            }
        }
    }

    override fun onInterrupt() {
        sessionTracker.reset()
    }

    override fun onDestroy() {
        sessionTracker.reset()
        serviceScope.cancel()
        super.onDestroy()
    }
}
