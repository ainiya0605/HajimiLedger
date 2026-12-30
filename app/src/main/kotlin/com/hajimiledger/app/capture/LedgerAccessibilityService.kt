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
    private var lastActiveActivityClass: String? = null
    private var lastDiagTextKey: String? = null
    private var lastDiagTextElapsedMs: Long = 0L
    private var lastProbeKey: String? = null
    private var lastProbeElapsedMs: Long = 0L
    private var lastProbeAnyElapsedMs: Long = 0L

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
                lastActiveActivityClass = null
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
                if (looksLikeActivityClass(className)) {
                    lastActiveActivityClass = className
                }
                app?.container?.diagnosticLogger?.log("ACC_WIN", "pkg=$pkg cls=$className win=$windowId")
            }
        } else {
            lastContentScanPkg = pkg
            lastContentScanElapsedMs = elapsedMs
        }

        val effectiveClass = if (!className.isNullOrBlank() && looksLikeActivityClass(className)) {
            className
        } else {
            lastActiveActivityClass ?: className.orEmpty()
        }

        val extracted = extractFromCandidateRoots(pkg, effectiveClass, event, app, elapsedMs)
        val screenText = extracted.paymentScreenText

        if (screenText == null) {
            if (extracted.paymentHintSample != null && app != null) {
                logSampledDiagnosticText(app, pkg, effectiveClass, extracted.paymentHintSample, elapsedMs, matched = false)
            }
            sessionTracker.onNonPaymentContent(pkg)
            return
        }

        if (app != null) {
            logSampledDiagnosticText(app, pkg, effectiveClass, screenText, elapsedMs, matched = true)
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

    private fun extractFromCandidateRoots(
        pkg: String,
        effectiveClass: String,
        event: AccessibilityEvent,
        app: HajimiLedgerApp?,
        elapsedMs: Long
    ): RootExtractionResult {
        var sample: String? = null
        val shouldProbe = app != null && isPaymentProbeClass(effectiveClass)

        val activeRoot = rootInActiveWindow
        if (activeRoot != null) {
            try {
                val rootCls = activeRoot.className?.toString().orEmpty()
                val rootKids = activeRoot.childCount
                val snapshot = AccessibilityNodeTextExtractor.probeScreenNodes(activeRoot)
                if (shouldProbe) {
                    logPaymentProbe(app, pkg, effectiveClass, src = "active(kids=$rootKids,rc=$rootCls)", rootNull = false, probe = snapshot, elapsedMs = elapsedMs)
                }
                val matched = AccessibilityNodeTextExtractor.extractPaymentScreenTextFromLines(snapshot.lines)
                if (matched != null) return RootExtractionResult(matched, matched)
                sample = AccessibilityNodeTextExtractor.extractPaymentHintSampleFromLines(snapshot.lines)
            } finally {
                AccessibilityNodeTextExtractor.recycleSafely(activeRoot)
            }
        } else if (shouldProbe) {
            logPaymentProbe(app, pkg, effectiveClass, src = "active", rootNull = true, probe = null, elapsedMs = elapsedMs)
        }

        // Some WeChat/Alipay transfer and red-packet confirmation sheets render in an overlay dialog
        // window separate from rootInActiveWindow. Inspect same-package interactive windows safely.
        val interactiveWindows = runCatching { windows }.getOrNull().orEmpty()
        for (win in interactiveWindows) {
            val winRoot = win.root ?: continue
            try {
                val winPkg = winRoot.packageName?.toString()
                if (winPkg != pkg) continue
                val snapshot = AccessibilityNodeTextExtractor.probeScreenNodes(winRoot)
                if (shouldProbe) {
                    logPaymentProbe(app, pkg, effectiveClass, src = "win:${win.id}", rootNull = false, probe = snapshot, elapsedMs = elapsedMs)
                }
                val matched = AccessibilityNodeTextExtractor.extractPaymentScreenTextFromLines(snapshot.lines)
                if (matched != null) return RootExtractionResult(matched, matched)
                if (sample == null) {
                    sample = AccessibilityNodeTextExtractor.extractPaymentHintSampleFromLines(snapshot.lines)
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
                    val snapshot = AccessibilityNodeTextExtractor.probeScreenNodes(srcNode)
                    val matched = AccessibilityNodeTextExtractor.extractPaymentScreenTextFromLines(snapshot.lines)
                    if (matched != null) return RootExtractionResult(matched, matched)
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

    private fun logPaymentProbe(
        app: HajimiLedgerApp,
        pkg: String,
        cls: String,
        src: String,
        rootNull: Boolean,
        probe: AccessibilityNodeTextExtractor.NodeProbeSnapshot?,
        elapsedMs: Long
    ) {
        val compactLines = probe?.lines
            ?.filter { it.length <= 32 }
            ?.take(16)
            ?.joinToString(" | ")
            .orEmpty()
        val key = "$pkg|$cls|$src|$rootNull|$compactLines"
        if (key == lastProbeKey && (elapsedMs - lastProbeElapsedMs) < PROBE_DEDUP_MS) {
            return
        }
        if ((elapsedMs - lastProbeAnyElapsedMs) < PROBE_GLOBAL_MIN_INTERVAL_MS && lastProbeAnyElapsedMs > 0L) {
            return
        }
        lastProbeKey = key
        lastProbeElapsedMs = elapsedMs
        lastProbeAnyElapsedMs = elapsedMs
        val nodes = probe?.visitedNodes ?: 0
        val pw = probe?.passwordNodesSkipped ?: 0
        val invis = probe?.invisibleNodes ?: 0
        val invisTxt = probe?.invisibleTextNodes ?: 0
        val count = probe?.lines?.size ?: 0
        app.container.diagnosticLogger.log(
            "ACC_PROBE",
            "pkg=$pkg cls=$cls src=$src rootNull=$rootNull nodes=$nodes pw=$pw invis=$invis invisTxt=$invisTxt lines=$count preview=$compactLines"
        )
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
        lastActiveActivityClass = null
    }

    override fun onDestroy() {
        isConnected = false
        (application as? HajimiLedgerApp)?.container?.diagnosticLogger?.log("ACC_SVC", "onDestroy")
        sessionTracker.reset()
        lastContentScanPkg = null
        lastContentScanElapsedMs = 0L
        lastActiveActivityClass = null
        eventQueue.close()
        serviceScope.cancel()
        super.onDestroy()
    }

    companion object {
        private const val TAG = "LedgerAccessibility"
        private const val EVENT_QUEUE_CAPACITY: Int = 32
        private const val DIAG_DEDUP_MS: Long = 2_000L
        private const val PROBE_DEDUP_MS: Long = 1_500L
        private const val PROBE_GLOBAL_MIN_INTERVAL_MS: Long = 400L
        const val CONTENT_SCAN_THROTTLE_MS: Long = 400L

        @Volatile
        var isConnected: Boolean = false
            private set

        private val NON_CHAT_PROBE_CLASSES: Set<String> = setOf(
            "com.tencent.mm.framework.app.UIPageFragmentActivity",
            "com.tencent.mm.plugin.remittance.ui.RemittanceUI",
            "com.tencent.mm.plugin.remittance.ui.RemittanceDetailUI",
            "com.tencent.mm.plugin.remittance.ui.RemittanceResultUI",
            "com.tencent.mm.plugin.luckymoney.ui.LuckyMoneyNewPrepareUI",
            "com.tencent.mm.plugin.luckymoney.ui.LuckyMoneyNewDetailUI",
            "com.tencent.mm.plugin.luckymoney.ui.LuckyMoneyNewReceiveUI",
            "com.tencent.mm.plugin.luckymoney.ui.LuckyMoneyDetailUI"
        )

        internal fun looksLikeActivityClass(cls: String): Boolean =
            cls.contains('.') && (cls.endsWith("UI") || cls.endsWith("Activity"))

        /**
         * Restricts diagnostic node-tree probing strictly to dedicated payment/transfer/red-packet
         * screens — NEVER LauncherUI, ChattingMainUI, or ordinary friend chat windows.
         */
        internal fun isPaymentProbeClass(cls: String): Boolean {
            if (cls in NON_CHAT_PROBE_CLASSES) return true
            if (cls.startsWith("com.tencent.mm.plugin.wallet")) return true
            if (cls.startsWith("com.eg.android.AlipayGphone") || cls.startsWith("com.alipay.")) {
                return cls.contains("Pay") || cls.contains("Cashier") || cls.contains("Result") ||
                    cls.contains("Bill") || cls.contains("Transfer")
            }
            return false
        }
    }
}
