package com.hajimiledger.app.capture

import com.hajimiledger.app.data.AppPreferencesStore
import com.hajimiledger.app.data.AutoCapturePreview
import com.hajimiledger.app.data.AutoCommitResult
import com.hajimiledger.app.data.FloatingUserConfirmation
import com.hajimiledger.app.data.InteractionMode
import com.hajimiledger.app.data.LedgerRepository
import com.hajimiledger.app.data.PendingCaptureDraft
import com.hajimiledger.app.data.TransactionDisplayInfo
import com.hajimiledger.core.model.CaptureChannel
import com.hajimiledger.core.model.CaptureStatus
import com.hajimiledger.core.model.CurrencySpec
import com.hajimiledger.core.model.ReviewState
import com.hajimiledger.core.model.TransactionType
import com.hajimiledger.core.parser.CaptureParserEngine
import com.hajimiledger.core.parser.MerchantNormalizer
import com.hajimiledger.core.parser.ParseOutcome
import com.hajimiledger.core.parser.RawCaptureEvent
import com.hajimiledger.core.parser.classify.AccountMatchConfidence
import com.hajimiledger.core.parser.classify.AccountMatcher
import com.hajimiledger.core.parser.classify.CategoryClassifier
import com.hajimiledger.core.parser.dedup.EventDebouncer
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

interface BookingNotifier {
    fun notifyBooked(info: TransactionDisplayInfo, isMergedUpdate: Boolean)
    fun notifyPendingUserInput(title: String, detail: String, reason: String)
    fun notifyOverlayFallback(info: TransactionDisplayInfo, isMergedUpdate: Boolean)
}

interface FloatingConfirmPresenter {
    fun enqueue(
        draft: PendingCaptureDraft,
        countdownSeconds: Int,
        onConfirm: (FloatingUserConfirmation) -> Unit,
        onIgnore: () -> Unit
    )
}

sealed interface CaptureProcessResult {
    data object Disabled : CaptureProcessResult
    data object Debounced : CaptureProcessResult
    data class IgnoredByFilter(val reason: String, val logged: Boolean) : CaptureProcessResult
    data class Unmatched(val reason: String) : CaptureProcessResult
    data class Committed(val commitResult: AutoCommitResult, val fellBackFromOverlay: Boolean = false) : CaptureProcessResult
    data class ShownInFloatingPopup(val draft: PendingCaptureDraft) : CaptureProcessResult
}

/**
 * Single unified capture pipeline connecting L1 EventDebouncer -> CaptureParserEngine ->
 * Accessibility burst guard -> AccountMatcher/CategoryClassifier -> atomic LedgerRepository
 * ingestion / Mode B floating confirmation.
 *
 * Processing is serialized via [processMutex] so rapid concurrent accessibility and notification
 * events cannot bypass L1/L2 deduplication by querying SQLite before the prior commit lands.
 */
class CaptureOrchestrator(
    private val repository: LedgerRepository,
    private val preferencesStore: AppPreferencesStore,
    private val parserEngine: CaptureParserEngine,
    private val debouncer: EventDebouncer,
    private val notifier: BookingNotifier,
    private val floatingPresenter: FloatingConfirmPresenter,
    private val canDrawOverlays: () -> Boolean,
    private val launchAsync: (suspend () -> Unit) -> Unit,
    private val accessibilityBurstWindowMs: Long = DEFAULT_ACCESSIBILITY_BURST_WINDOW_MS,
    private val burstClockMs: (RawCaptureEvent) -> Long = { it.occurredAtEpochMs },
    private val diagnosticLog: (String, String) -> Unit = { _, _ -> }
) {
    private val processMutex = Mutex()
    private val burstStateLock = Any()
    private var nextInFlightToken: Long = 0L
    private val recentAccessibilityCommits = LinkedHashMap<AccessibilityBurstKey, AccessibilityBurstEntry>()
    private val inFlightAccessibilityBursts = LinkedHashMap<Long, Pair<AccessibilityBurstKey, AccessibilityBurstEntry>>()

    private data class AccessibilityBurstKey(
        val packageName: String,
        val type: TransactionType,
        val currency: CurrencySpec,
        val amountMinor: Long
    )

    private data class AccessibilityBurstEntry(
        val recordedAtMs: Long,
        val merchantNormalized: String,
        val externalTradeNo: String?,
        val transactionId: Long? = null,
        val accountConfidence: AccountMatchConfidence = AccountMatchConfidence.FALLBACK_DEFAULT
    )

    suspend fun process(event: RawCaptureEvent): CaptureProcessResult = processMutex.withLock {
        val prefs = preferencesStore.preferencesFlow.first()
        if (!prefs.autoCaptureEnabled) {
            diagnosticLog("ORCH", "DISABLED pkg=${event.packageName} ch=${event.channel}")
            return@withLock CaptureProcessResult.Disabled
        }

        if (debouncer.shouldDrop(event)) {
            diagnosticLog("ORCH", "DEBOUNCED_L1 pkg=${event.packageName} ch=${event.channel}")
            return@withLock CaptureProcessResult.Debounced
        }

        val parseOutcome = parserEngine.parse(event)
        val candidate = when (parseOutcome) {
            is ParseOutcome.IgnoredByFilter -> {
                // Non-whitelisted packages are silently ignored without writing capture_logs (SPEC.md §4.2)
                val shouldLog = !parseOutcome.reason.startsWith("UNSUPPORTED_PACKAGE:")
                if (shouldLog) {
                    diagnosticLog("PARSE", "IGNORED ch=${event.channel} pkg=${event.packageName} reason=${parseOutcome.reason}")
                    repository.recordCaptureLog(
                        channel = event.channel,
                        packageName = event.packageName,
                        title = event.title,
                        content = event.text,
                        status = CaptureStatus.IGNORED_FILTER,
                        reason = parseOutcome.reason
                    )
                }
                return@withLock CaptureProcessResult.IgnoredByFilter(parseOutcome.reason, logged = shouldLog)
            }
            is ParseOutcome.Unmatched -> {
                diagnosticLog("PARSE", "UNMATCHED ch=${event.channel} pkg=${event.packageName} reason=${parseOutcome.reason}")
                repository.recordCaptureLog(
                    channel = event.channel,
                    packageName = event.packageName,
                    title = event.title,
                    content = event.text,
                    status = CaptureStatus.PARSE_FAILED,
                    reason = parseOutcome.reason
                )
                return@withLock CaptureProcessResult.Unmatched(parseOutcome.reason)
            }
            is ParseOutcome.Matched -> {
                val c = parseOutcome.candidate
                diagnosticLog(
                    "PARSE",
                    "MATCHED ch=${event.channel} pkg=${event.packageName} rule=${c.matchedRuleId} type=${c.type} amt=${c.originalCurrency.formatMinor(c.originalAmountMinor)} merchant=${c.merchantNormalized}"
                )
                c
            }
        }

        // Collapse rapid Accessibility redraw bursts with the same (package, type, currency, amount)
        // when neither side proves a distinct purchase via conflicting trade numbers or conflicting
        // specific merchants. NOTIFICATION events deliberately bypass this guard so real payment/bank
        // pushes still enrich via L3.
        val accBurstKey = if (event.channel == CaptureChannel.ACCESSIBILITY) {
            AccessibilityBurstKey(
                packageName = event.packageName,
                type = candidate.type,
                currency = candidate.originalCurrency,
                amountMinor = candidate.originalAmountMinor
            )
        } else {
            null
        }
        val burstNowMs = burstClockMs(event)
        val matchedBurst = if (accBurstKey != null) {
            findMatchingAccessibilityBurst(
                key = accBurstKey,
                nowMs = burstNowMs,
                incomingMerchant = candidate.merchantNormalized,
                incomingTradeNo = candidate.externalTradeNo
            )
        } else {
            null
        }
        if (accBurstKey != null && matchedBurst != null) {
            val committedTxId = matchedBurst.transactionId
            if (committedTxId != null) {
                // Follow-up Accessibility frame (e.g. Alipay tap-to-pay frame #2 revealing bank card
                // tail 1.5s later): enrich the already-booked record in place instead of discarding it.
                val activeAccounts = repository.getActiveAccountDescriptors()
                val enrichAccount = AccountMatcher.match(
                    accountHint = candidate.accountHint,
                    sourceChannel = candidate.sourceChannel,
                    activeAccounts = activeAccounts
                )
                if (enrichAccount != null) {
                    val categories = repository.getAllCategoryDescriptors()
                    val learnedRules = repository.getLearnedCategoryRuleMap()
                    val enrichCategoryId = CategoryClassifier.classify(
                        merchantNormalized = candidate.merchantNormalized,
                        merchantRaw = candidate.merchantRaw,
                        transactionType = candidate.type,
                        userLearnedRules = learnedRules,
                        availableCategories = categories
                    )
                    val enrichResult = repository.enrichAccessibilityBurstTransaction(
                        targetTransactionId = committedTxId,
                        candidate = candidate,
                        rawEvent = event,
                        accountMatch = enrichAccount,
                        categoryId = enrichCategoryId
                    )
                    if (enrichResult is AutoCommitResult.Merged) {
                        val updatedMerchant = if (MerchantNormalizer.isGeneric(matchedBurst.merchantNormalized) &&
                            !MerchantNormalizer.isGeneric(candidate.merchantNormalized)
                        ) {
                            candidate.merchantNormalized
                        } else {
                            matchedBurst.merchantNormalized
                        }
                        val updatedConf = if (enrichAccount.confidence.rank > matchedBurst.accountConfidence.rank) {
                            enrichAccount.confidence
                        } else {
                            matchedBurst.accountConfidence
                        }
                        recordAccessibilityCommit(
                            key = accBurstKey,
                            nowMs = matchedBurst.recordedAtMs,
                            merchantNormalized = updatedMerchant,
                            externalTradeNo = matchedBurst.externalTradeNo ?: candidate.externalTradeNo,
                            transactionId = committedTxId,
                            accountConfidence = updatedConf
                        )
                        dispatchNotificationForCommit(enrichResult, updatedMerchant, fellBackFromOverlay = false)
                        diagnosticLog("ORCH", "ENRICHED_BURST txId=$committedTxId pkg=${event.packageName} amt=${candidate.originalCurrency.formatMinor(candidate.originalAmountMinor)}")
                        return@withLock CaptureProcessResult.Committed(enrichResult)
                    }
                }
            }
            diagnosticLog("ORCH", "DEBOUNCED_BURST pkg=${event.packageName} type=${candidate.type} amt=${candidate.originalCurrency.formatMinor(candidate.originalAmountMinor)}")
            return@withLock CaptureProcessResult.Debounced
        }

        // Cold-boot safety: ensure categories, accounts, and default rates are seeded before booking
        repository.ensureSeeded()

        val activeAccounts = repository.getActiveAccountDescriptors()
        val accountMatch = AccountMatcher.match(
            accountHint = candidate.accountHint,
            sourceChannel = candidate.sourceChannel,
            activeAccounts = activeAccounts
        ) ?: return@withLock CaptureProcessResult.Unmatched("NO_ACTIVE_ACCOUNTS")

        val categories = repository.getAllCategoryDescriptors()
        val learnedRules = repository.getLearnedCategoryRuleMap()
        val categoryId = CategoryClassifier.classify(
            merchantNormalized = candidate.merchantNormalized,
            merchantRaw = candidate.merchantRaw,
            transactionType = candidate.type,
            userLearnedRules = learnedRules,
            availableCategories = categories
        )

        val wantsFloating = prefs.interactionMode == InteractionMode.FLOATING_CONFIRM_POPUP
        val overlayGranted = if (wantsFloating) canDrawOverlays() else false

        if (wantsFloating && overlayGranted) {
            val preview = repository.previewAutoCapture(
                candidate = candidate,
                rawEvent = event,
                accountMatch = accountMatch,
                categoryId = categoryId
            )
            return@withLock when (preview) {
                is AutoCapturePreview.SkipDuplicate -> {
                    val result = if (preview.isDeletedTrade) {
                        AutoCommitResult.IgnoredDeletedTrade(preview.existingTransactionId)
                    } else {
                        AutoCommitResult.IgnoredDuplicate(preview.existingTransactionId)
                    }
                    CaptureProcessResult.Committed(result)
                }
                is AutoCapturePreview.ShowDraft -> {
                    val draft = preview.draft
                    val inFlightToken = if (accBurstKey != null) {
                        markAccessibilityBurstInFlight(
                            key = accBurstKey,
                            nowMs = burstNowMs,
                            merchantNormalized = draft.candidate.merchantNormalized,
                            externalTradeNo = draft.candidate.externalTradeNo
                        )
                    } else {
                        null
                    }
                    floatingPresenter.enqueue(
                        draft = draft,
                        countdownSeconds = prefs.floatingCountdownSeconds,
                        onConfirm = { confirmation ->
                            launchAsync {
                                try {
                                    val commit = repository.ingestParsedCandidate(
                                        candidate = draft.candidate,
                                        rawEvent = draft.rawEvent,
                                        accountMatch = draft.accountMatch,
                                        categoryId = draft.suggestedCategoryId,
                                        userConfirmation = confirmation
                                    )
                                    if (accBurstKey != null &&
                                        (commit is AutoCommitResult.Booked || commit is AutoCommitResult.Merged)
                                    ) {
                                        val txId = when (commit) {
                                            is AutoCommitResult.Booked -> commit.transactionId
                                            is AutoCommitResult.Merged -> commit.transactionId
                                            else -> null
                                        }
                                        recordAccessibilityCommit(
                                            key = accBurstKey,
                                            nowMs = burstClockMs(draft.rawEvent),
                                            merchantNormalized = draft.candidate.merchantNormalized,
                                            externalTradeNo = draft.candidate.externalTradeNo,
                                            transactionId = txId,
                                            accountConfidence = draft.accountMatch.confidence
                                        )
                                    }
                                    dispatchNotificationForCommit(commit, draft.candidate.merchantNormalized, fellBackFromOverlay = false)
                                } finally {
                                    if (inFlightToken != null) {
                                        clearAccessibilityBurstInFlight(inFlightToken)
                                    }
                                }
                            }
                        },
                        onIgnore = {
                            if (inFlightToken != null) {
                                clearAccessibilityBurstInFlight(inFlightToken)
                            }
                            launchAsync {
                                repository.recordCaptureLog(
                                    channel = draft.rawEvent.channel,
                                    packageName = draft.rawEvent.packageName,
                                    title = draft.rawEvent.title,
                                    content = draft.rawEvent.text,
                                    status = CaptureStatus.IGNORED_BY_USER,
                                    matchedRuleId = draft.candidate.matchedRuleId,
                                    reason = "User cancelled in floating confirmation popup"
                                )
                            }
                        }
                    )
                    CaptureProcessResult.ShownInFloatingPopup(draft)
                }
            }
        }

        // Mode A (SILENT_AUTO_BOOK) or graceful fallback from Mode B when overlay permission is missing
        val fellBack = wantsFloating && !overlayGranted
        val commitResult = repository.ingestParsedCandidate(
            candidate = candidate,
            rawEvent = event,
            accountMatch = accountMatch,
            categoryId = categoryId
        )
        if (accBurstKey != null &&
            (commitResult is AutoCommitResult.Booked || commitResult is AutoCommitResult.Merged)
        ) {
            val txId = when (commitResult) {
                is AutoCommitResult.Booked -> commitResult.transactionId
                is AutoCommitResult.Merged -> commitResult.transactionId
                else -> null
            }
            recordAccessibilityCommit(
                key = accBurstKey,
                nowMs = burstNowMs,
                merchantNormalized = candidate.merchantNormalized,
                externalTradeNo = candidate.externalTradeNo,
                transactionId = txId,
                accountConfidence = accountMatch.confidence
            )
        }
        dispatchNotificationForCommit(commitResult, candidate.merchantNormalized, fellBackFromOverlay = fellBack)
        diagnosticLog("COMMIT", "result=$commitResult fellBack=$fellBack")
        CaptureProcessResult.Committed(commitResult, fellBackFromOverlay = fellBack)
    }

    private fun findMatchingAccessibilityBurst(
        key: AccessibilityBurstKey,
        nowMs: Long,
        incomingMerchant: String,
        incomingTradeNo: String?
    ): AccessibilityBurstEntry? {
        synchronized(burstStateLock) {
            pruneMapLocked(recentAccessibilityCommits, nowMs, accessibilityBurstWindowMs)
            pruneInFlightLocked(nowMs, IN_FLIGHT_POPUP_TTL_MS)

            val hasMatchingInFlight = inFlightAccessibilityBursts.values.any { (entryKey, entry) ->
                entryKey == key && isSameBurstPurchase(entry, incomingMerchant, incomingTradeNo)
            }
            if (hasMatchingInFlight) {
                return AccessibilityBurstEntry(nowMs, incomingMerchant, incomingTradeNo, transactionId = null)
            }
            val committed = recentAccessibilityCommits[key] ?: return null
            val elapsed = nowMs - committed.recordedAtMs
            if (elapsed < 0L || elapsed >= accessibilityBurstWindowMs) {
                return null
            }
            return if (isSameBurstPurchase(committed, incomingMerchant, incomingTradeNo)) committed else null
        }
    }

    private fun isSameBurstPurchase(
        existing: AccessibilityBurstEntry,
        incomingMerchant: String,
        incomingTradeNo: String?
    ): Boolean {
        // Conflicting non-null trade numbers prove two distinct transactions.
        if (existing.externalTradeNo != null && incomingTradeNo != null &&
            existing.externalTradeNo != incomingTradeNo
        ) {
            return false
        }
        // Conflicting specific (non-generic) merchants prove two distinct transactions.
        val existingGeneric = MerchantNormalizer.isGeneric(existing.merchantNormalized)
        val incomingGeneric = MerchantNormalizer.isGeneric(incomingMerchant)
        if (!existingGeneric && !incomingGeneric &&
            !existing.merchantNormalized.equals(incomingMerchant, ignoreCase = true)
        ) {
            return false
        }
        return true
    }

    private fun markAccessibilityBurstInFlight(
        key: AccessibilityBurstKey,
        nowMs: Long,
        merchantNormalized: String,
        externalTradeNo: String?
    ): Long {
        synchronized(burstStateLock) {
            pruneInFlightLocked(nowMs, IN_FLIGHT_POPUP_TTL_MS)
            val token = ++nextInFlightToken
            inFlightAccessibilityBursts[token] = key to AccessibilityBurstEntry(nowMs, merchantNormalized, externalTradeNo)
            while (inFlightAccessibilityBursts.size > MAX_ACCESSIBILITY_BURST_ENTRIES) {
                val oldest = inFlightAccessibilityBursts.entries.first().key
                inFlightAccessibilityBursts.remove(oldest)
            }
            return token
        }
    }

    private fun clearAccessibilityBurstInFlight(token: Long) {
        synchronized(burstStateLock) {
            inFlightAccessibilityBursts.remove(token)
        }
    }

    private fun pruneInFlightLocked(nowMs: Long, windowMs: Long) {
        val it = inFlightAccessibilityBursts.entries.iterator()
        while (it.hasNext()) {
            val entry = it.next().value.second
            val elapsed = nowMs - entry.recordedAtMs
            if (elapsed < 0L || elapsed >= windowMs) {
                it.remove()
            }
        }
    }

    private fun recordAccessibilityCommit(
        key: AccessibilityBurstKey,
        nowMs: Long,
        merchantNormalized: String,
        externalTradeNo: String?,
        transactionId: Long? = null,
        accountConfidence: AccountMatchConfidence = AccountMatchConfidence.FALLBACK_DEFAULT
    ) {
        synchronized(burstStateLock) {
            pruneMapLocked(recentAccessibilityCommits, nowMs, accessibilityBurstWindowMs)
            recentAccessibilityCommits[key] = AccessibilityBurstEntry(
                recordedAtMs = nowMs,
                merchantNormalized = merchantNormalized,
                externalTradeNo = externalTradeNo,
                transactionId = transactionId,
                accountConfidence = accountConfidence
            )
            trimMapLocked(recentAccessibilityCommits)
        }
    }

    private fun pruneMapLocked(
        map: LinkedHashMap<AccessibilityBurstKey, AccessibilityBurstEntry>,
        nowMs: Long,
        windowMs: Long
    ) {
        val it = map.entries.iterator()
        while (it.hasNext()) {
            val entry = it.next()
            val elapsed = nowMs - entry.value.recordedAtMs
            if (elapsed < 0L || elapsed >= windowMs) {
                it.remove()
            }
        }
    }

    private fun trimMapLocked(map: LinkedHashMap<AccessibilityBurstKey, AccessibilityBurstEntry>) {
        while (map.size > MAX_ACCESSIBILITY_BURST_ENTRIES) {
            val oldest = map.entries.first().key
            map.remove(oldest)
        }
    }

    companion object {
        const val DEFAULT_ACCESSIBILITY_BURST_WINDOW_MS: Long = 20_000L
        private const val IN_FLIGHT_POPUP_TTL_MS: Long = 120_000L
        private const val MAX_ACCESSIBILITY_BURST_ENTRIES: Int = 128
    }

    private suspend fun dispatchNotificationForCommit(
        commitResult: AutoCommitResult,
        merchantFallback: String,
        fellBackFromOverlay: Boolean
    ) {
        when (commitResult) {
            is AutoCommitResult.Booked -> {
                val display = repository.getTransactionDisplayInfo(commitResult.transactionId) ?: return
                if (fellBackFromOverlay) {
                    notifier.notifyOverlayFallback(display, isMergedUpdate = false)
                } else {
                    notifier.notifyBooked(display, isMergedUpdate = false)
                }
            }
            is AutoCommitResult.Merged -> {
                val display = repository.getTransactionDisplayInfo(commitResult.transactionId) ?: return
                if (fellBackFromOverlay) {
                    notifier.notifyOverlayFallback(display, isMergedUpdate = true)
                } else {
                    notifier.notifyBooked(display, isMergedUpdate = true)
                }
            }
            is AutoCommitResult.PendingUserInput -> {
                notifier.notifyPendingUserInput(
                    title = "待补全记账 · $merchantFallback",
                    detail = "缺少必要汇率或跨币种目标金额，请打开应用核对补全。",
                    reason = commitResult.reason
                )
            }
            is AutoCommitResult.IgnoredDuplicate,
            is AutoCommitResult.IgnoredDeletedTrade -> {
                // Silent skip
            }
        }
    }
}
