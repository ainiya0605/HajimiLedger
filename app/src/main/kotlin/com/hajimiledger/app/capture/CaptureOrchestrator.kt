package com.hajimiledger.app.capture

import com.hajimiledger.app.data.AppPreferencesStore
import com.hajimiledger.app.data.AutoCapturePreview
import com.hajimiledger.app.data.AutoCommitResult
import com.hajimiledger.app.data.FloatingUserConfirmation
import com.hajimiledger.app.data.InteractionMode
import com.hajimiledger.app.data.LedgerRepository
import com.hajimiledger.app.data.PendingCaptureDraft
import com.hajimiledger.app.data.TransactionDisplayInfo
import com.hajimiledger.core.model.CaptureStatus
import com.hajimiledger.core.model.ReviewState
import com.hajimiledger.core.parser.CaptureParserEngine
import com.hajimiledger.core.parser.ParseOutcome
import com.hajimiledger.core.parser.RawCaptureEvent
import com.hajimiledger.core.parser.classify.AccountMatcher
import com.hajimiledger.core.parser.classify.CategoryClassifier
import com.hajimiledger.core.parser.dedup.EventDebouncer
import kotlinx.coroutines.flow.first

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
 * AccountMatcher/CategoryClassifier -> atomic LedgerRepository ingestion / Mode B floating confirmation.
 */
class CaptureOrchestrator(
    private val repository: LedgerRepository,
    private val preferencesStore: AppPreferencesStore,
    private val parserEngine: CaptureParserEngine,
    private val debouncer: EventDebouncer,
    private val notifier: BookingNotifier,
    private val floatingPresenter: FloatingConfirmPresenter,
    private val canDrawOverlays: () -> Boolean,
    private val launchAsync: (suspend () -> Unit) -> Unit
) {
    suspend fun process(event: RawCaptureEvent): CaptureProcessResult {
        val prefs = preferencesStore.preferencesFlow.first()
        if (!prefs.autoCaptureEnabled) {
            return CaptureProcessResult.Disabled
        }

        if (debouncer.shouldDrop(event)) {
            return CaptureProcessResult.Debounced
        }

        val parseOutcome = parserEngine.parse(event)
        val candidate = when (parseOutcome) {
            is ParseOutcome.IgnoredByFilter -> {
                // Non-whitelisted packages are silently ignored without writing capture_logs (SPEC.md §4.2)
                val shouldLog = !parseOutcome.reason.startsWith("UNSUPPORTED_PACKAGE:")
                if (shouldLog) {
                    repository.recordCaptureLog(
                        channel = event.channel,
                        packageName = event.packageName,
                        title = event.title,
                        content = event.text,
                        status = CaptureStatus.IGNORED_FILTER,
                        reason = parseOutcome.reason
                    )
                }
                return CaptureProcessResult.IgnoredByFilter(parseOutcome.reason, logged = shouldLog)
            }
            is ParseOutcome.Unmatched -> {
                repository.recordCaptureLog(
                    channel = event.channel,
                    packageName = event.packageName,
                    title = event.title,
                    content = event.text,
                    status = CaptureStatus.PARSE_FAILED,
                    reason = parseOutcome.reason
                )
                return CaptureProcessResult.Unmatched(parseOutcome.reason)
            }
            is ParseOutcome.Matched -> parseOutcome.candidate
        }

        // Cold-boot safety: ensure categories, accounts, and default rates are seeded before booking
        repository.ensureSeeded()

        val activeAccounts = repository.getActiveAccountDescriptors()
        val accountMatch = AccountMatcher.match(
            accountHint = candidate.accountHint,
            sourceChannel = candidate.sourceChannel,
            activeAccounts = activeAccounts
        ) ?: return CaptureProcessResult.Unmatched("NO_ACTIVE_ACCOUNTS")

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
            return when (preview) {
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
                    floatingPresenter.enqueue(
                        draft = draft,
                        countdownSeconds = prefs.floatingCountdownSeconds,
                        onConfirm = { confirmation ->
                            launchAsync {
                                val commit = repository.ingestParsedCandidate(
                                    candidate = draft.candidate,
                                    rawEvent = draft.rawEvent,
                                    accountMatch = draft.accountMatch,
                                    categoryId = draft.suggestedCategoryId,
                                    userConfirmation = confirmation
                                )
                                dispatchNotificationForCommit(commit, draft.candidate.merchantNormalized, fellBackFromOverlay = false)
                            }
                        },
                        onIgnore = {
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
        dispatchNotificationForCommit(commitResult, candidate.merchantNormalized, fellBackFromOverlay = fellBack)
        return CaptureProcessResult.Committed(commitResult, fellBackFromOverlay = fellBack)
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
