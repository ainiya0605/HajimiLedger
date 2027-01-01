package com.hajimiledger.app.capture

import android.accessibilityservice.AccessibilityService
import android.content.Intent
import android.os.SystemClock
import android.util.Log
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import com.hajimiledger.app.HajimiLedgerApp
import com.hajimiledger.core.model.CaptureChannel
import com.hajimiledger.core.model.TransactionType
import com.hajimiledger.core.parser.RawCaptureEvent
import com.hajimiledger.core.parser.SupportedPackages
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * AccessibilityService restricted strictly to payment, wallet, and shopping/food-delivery apps
 * ([SupportedPackages.ACCESSIBILITY_WHITELIST]); bank and SMS apps are deliberately excluded.
 *
 * Tracks live [isConnected] state so ColorOS "fake enabled / unbound after upgrade" states are
 * immediately visible in diagnostics. Traverses each candidate root once per event and recycles
 * all acquired AccessibilityNodeInfo handles deterministically in `finally` blocks.
 */
class LedgerAccessibilityService : AccessibilityService() {

    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val sessionTracker = AccessibilitySessionTracker()
    private val weChatPromptTracker = WeChatActionPromptTracker()
    private val eventQueue = Channel<RawCaptureEvent>(
        capacity = EVENT_QUEUE_CAPACITY,
        onBufferOverflow = BufferOverflow.DROP_OLDEST
    )
    private var lastContentScanPkg: String? = null
    private var lastContentScanElapsedMs: Long = 0L
    private var lastDiagTextKey: String? = null
    private var lastDiagTextElapsedMs: Long = 0L

    @Volatile
    private var enabledOptionalPackages: Set<String> = emptySet()

    override fun onCreate() {
        super.onCreate()
        (application as? HajimiLedgerApp)?.let { app ->
            serviceScope.launch {
                app.container.preferencesStore.preferencesFlow.collect { prefs ->
                    enabledOptionalPackages = prefs.enabledOptionalAccessibilityPackages
                }
            }
        }
        serviceScope.launch {
            for (rawEvent in eventQueue) {
                val app = application as? HajimiLedgerApp ?: continue
                if (!isPackageEnabledForAccessibility(rawEvent.packageName, enabledOptionalPackages)) {
                    continue
                }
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
        if (pkg.isEmpty() || !isPackageEnabledForAccessibility(pkg, enabledOptionalPackages)) {
            if (event.eventType == AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED) {
                sessionTracker.reset()
                weChatPromptTracker.reset()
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
            if (app != null && pkg == SupportedPackages.WECHAT) {
                val actionKind = weChatPromptTracker.onWindowStateChanged(pkg, className, nowMs)
                if (actionKind != null) {
                    val completedAtMs = nowMs
                    serviceScope.launch {
                        delay(WECHAT_MANUAL_PROMPT_DELAY_MS)
                        val alreadyBooked = runCatching {
                            app.container.repository.hasRecentAutoTransactionSince(completedAtMs - 5_000L)
                        }.getOrDefault(false)
                        if (!alreadyBooked) {
                            app.container.diagnosticLogger.log("WX_PROMPT", "kind=${actionKind.name}")
                            val title = when (actionKind) {
                                WeChatActionPromptTracker.ActionKind.RED_PACKET -> "刚发了微信红包"
                                WeChatActionPromptTracker.ActionKind.TRANSFER -> "刚发起微信转账"
                            }
                            app.container.postManualEntryReminder(
                                title = title,
                                detail = "没法直接看到金额，点这里补记一下",
                                initialType = TransactionType.EXPENSE,
                                accountKeyword = "微信",
                                merchantHint = "",
                                noteHint = actionKind.label
                            )
                        }
                    }
                }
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

        val resolvedWindowId = if (extracted.windowId >= 0) extracted.windowId else windowId
        if (sessionTracker.shouldSuppressRevisitedAlipayWindow(pkg, resolvedWindowId, screenText, nowMs)) {
            app?.container?.diagnosticLogger?.log("ACC_WIN_DEDUP", "pkg=$pkg win=$resolvedWindowId")
            return
        }

        if (app != null) {
            logSampledDiagnosticText(app, pkg, className.orEmpty(), screenText, elapsedMs, matched = true)
        }

        val sessionKey = sessionTracker.resolveCompletionSessionKey(
            packageName = pkg,
            windowClassName = className,
            windowId = resolvedWindowId,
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
        val paymentHintSample: String?,
        val windowId: Int = AccessibilitySessionTracker.UNSET_WINDOW_ID
    )

    private fun extractFromCandidateRoots(pkg: String, event: AccessibilityEvent): RootExtractionResult {
        var sample: String? = null
        val seenWindowIds = HashSet<Int>(4)

        val activeRoot = rootInActiveWindow
        if (activeRoot != null) {
            try {
                val activeWinId = activeRoot.windowId
                if (activeWinId >= 0) seenWindowIds.add(activeWinId)
                val snapshot = AccessibilityNodeTextExtractor.probeScreenNodes(activeRoot)
                val matched = AccessibilityNodeTextExtractor.extractPaymentScreenTextFromLines(snapshot.lines, pkg)
                if (matched != null) return RootExtractionResult(matched, matched, activeWinId)
                sample = AccessibilityNodeTextExtractor.extractPaymentHintSampleFromLines(snapshot.lines)
            } finally {
                AccessibilityNodeTextExtractor.recycleSafely(activeRoot)
            }
        }

        // Check same-package interactive windows when completion sheets render in an overlay dialog.
        val interactiveWindows = runCatching { windows }.getOrNull().orEmpty()
        for (win in interactiveWindows) {
            val winId = win.id
            if (winId >= 0 && winId in seenWindowIds) continue
            val winRoot = win.root ?: continue
            try {
                val rootWinId = winRoot.windowId
                if (rootWinId >= 0 && !seenWindowIds.add(rootWinId)) continue
                if (winId >= 0) seenWindowIds.add(winId)
                val winPkg = winRoot.packageName?.toString()
                if (winPkg != pkg) continue
                val snapshot = AccessibilityNodeTextExtractor.probeScreenNodes(winRoot)
                val matched = AccessibilityNodeTextExtractor.extractPaymentScreenTextFromLines(snapshot.lines, pkg)
                if (matched != null) return RootExtractionResult(matched, matched, if (rootWinId >= 0) rootWinId else winId)
                if (sample == null) {
                    sample = AccessibilityNodeTextExtractor.extractPaymentHintSampleFromLines(snapshot.lines)
                }
            } finally {
                AccessibilityNodeTextExtractor.recycleSafely(winRoot)
            }
        }

        // Last resort: check event.source root if it belongs to a window not yet scanned.
        val srcNode: AccessibilityNodeInfo? = runCatching { event.source }.getOrNull()
        if (srcNode != null) {
            try {
                val srcWinId = srcNode.windowId
                val alreadyScanned = srcWinId >= 0 && srcWinId in seenWindowIds
                val srcPkg = srcNode.packageName?.toString()
                if (!alreadyScanned && srcPkg == pkg) {
                    val snapshot = AccessibilityNodeTextExtractor.probeScreenNodes(srcNode)
                    val matched = AccessibilityNodeTextExtractor.extractPaymentScreenTextFromLines(snapshot.lines, pkg)
                    if (matched != null) return RootExtractionResult(matched, matched, srcWinId)
                    if (sample == null) {
                        sample = AccessibilityNodeTextExtractor.extractPaymentHintSampleFromLines(snapshot.lines)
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
        weChatPromptTracker.reset()
        lastContentScanPkg = null
        lastContentScanElapsedMs = 0L
    }

    override fun onDestroy() {
        isConnected = false
        (application as? HajimiLedgerApp)?.container?.diagnosticLogger?.log("ACC_SVC", "onDestroy")
        sessionTracker.reset()
        weChatPromptTracker.reset()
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
        private const val WECHAT_MANUAL_PROMPT_DELAY_MS: Long = 5_000L
        const val CONTENT_SCAN_THROTTLE_MS: Long = 400L

        @Volatile
        var isConnected: Boolean = false
            private set

        /**
         * Core wallet apps (WeChat, Alipay, UnionPay) are always active when Accessibility is
         * enabled. Shopping/food-delivery apps are strictly opt-in via [enabledOptional] so
         * noisy chat/feed screens never trigger surprise captures unless the user opts in.
         * Bank and SMS apps are always excluded.
         */
        fun isPackageEnabledForAccessibility(
            packageName: String,
            enabledOptional: Set<String>
        ): Boolean = when (packageName) {
            in SupportedPackages.DEFAULT_ACCESSIBILITY_PACKAGES -> true
            in SupportedPackages.OPTIONAL_ECOMMERCE_ACCESSIBILITY_PACKAGES -> packageName in enabledOptional
            else -> false
        }
    }
}
