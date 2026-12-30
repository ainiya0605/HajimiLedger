package com.hajimiledger.app.data

import com.hajimiledger.core.model.CaptureChannel
import com.hajimiledger.core.model.CurrencySpec
import com.hajimiledger.core.model.ReviewReason
import com.hajimiledger.core.model.ReviewState
import com.hajimiledger.core.model.SourceChannel
import com.hajimiledger.core.model.SourceType
import com.hajimiledger.core.model.TransactionType
import com.hajimiledger.core.parser.ParsedTransactionCandidate
import com.hajimiledger.core.parser.RawCaptureEvent
import com.hajimiledger.core.parser.classify.AccountMatchConfidence
import com.hajimiledger.core.parser.classify.AccountMatchResult
import com.hajimiledger.core.parser.classify.DiscoveredBankCard

enum class InteractionMode {
    SILENT_AUTO_BOOK,
    FLOATING_CONFIRM_POPUP
}

enum class AppThemeStyle(
    val displayName: String,
    val subtitle: String,
    val isDark: Boolean
) {
    WARM_CREAM("温柔奶油猫猫", "暖杏米白 · 温和护眼", false),
    MATERIAL_YOU("原生 Material You", "淡紫轻盈 · 支持系统动态取色", false),
    MINIMAL_WHITE("极简纯净白", "石墨黑与翡翠绿 · 高效清晰", false),
    AMOLED_DARK("极客暗夜深色", "深邃暗黑 · OLED 省电护眼", true)
}

enum class BackgroundScaleMode(val displayName: String) {
    FIT("完整显示"),
    CROP("铺满屏幕")
}

data class AppPreferences(
    val autoCaptureEnabled: Boolean = true,
    val interactionMode: InteractionMode = InteractionMode.SILENT_AUTO_BOOK,
    val floatingCountdownSeconds: Int = DEFAULT_FLOATING_COUNTDOWN_SECONDS,
    val themeStyle: AppThemeStyle = AppThemeStyle.WARM_CREAM,
    val useDynamicColor: Boolean = false,
    val customBackgroundPath: String? = null,
    val customBackgroundOverlayPercent: Int = DEFAULT_BG_OVERLAY_PERCENT,
    val customBackgroundScaleMode: BackgroundScaleMode = BackgroundScaleMode.FIT,
    val customBackgroundCardOpacityPercent: Int = DEFAULT_CARD_OPACITY_PERCENT,
    val bankDiscoveryTipDismissed: Boolean = false,
    val appLockEnabled: Boolean = false,
    val appLockUseBiometric: Boolean = true,
    val appLockPinHash: String? = null,
    val appLockTimeoutMinutes: Int = 0,
    val appLockSecureRecents: Boolean = true
) {
    companion object {
        const val MIN_FLOATING_COUNTDOWN_SECONDS: Int = 3
        const val MAX_FLOATING_COUNTDOWN_SECONDS: Int = 30
        const val DEFAULT_FLOATING_COUNTDOWN_SECONDS: Int = 8
        const val MIN_BG_OVERLAY_PERCENT: Int = 0
        const val MAX_BG_OVERLAY_PERCENT: Int = 90
        const val DEFAULT_BG_OVERLAY_PERCENT: Int = 45
        const val MIN_CARD_OPACITY_PERCENT: Int = 40
        const val MAX_CARD_OPACITY_PERCENT: Int = 96
        const val DEFAULT_CARD_OPACITY_PERCENT: Int = 85
    }
}

data class ManualTransactionRequest(
    val type: TransactionType,
    val originalAmountMinor: Long,
    val originalCurrency: CurrencySpec,
    val accountId: Long,
    val categoryId: Long? = null,
    val targetAccountId: Long? = null,
    val targetAmountMinor: Long? = null,
    val userConfirmedBaseMinor: Long? = null,
    val explicitAccountDeltaMinor: Long? = null,
    val merchantRaw: String = "",
    val merchantNormalized: String = "",
    val note: String = "",
    val occurredAtEpochMs: Long,
    val learnCategoryRule: Boolean = false
)

data class UpdateTransactionRequest(
    val transactionId: Long,
    val type: TransactionType,
    val originalAmountMinor: Long,
    val originalCurrency: CurrencySpec,
    val accountId: Long,
    val categoryId: Long? = null,
    val targetAccountId: Long? = null,
    val targetAmountMinor: Long? = null,
    val userConfirmedBaseMinor: Long? = null,
    val explicitAccountDeltaMinor: Long? = null,
    val merchantRaw: String,
    val merchantNormalized: String,
    val note: String,
    val occurredAtEpochMs: Long
)

data class AutoCaptureCommitRequest(
    val type: TransactionType,
    val originalAmountMinor: Long,
    val originalCurrency: CurrencySpec,
    val bankConfirmedBaseMinor: Long? = null,
    val explicitAccountDeltaMinor: Long? = null,
    val explicitAccountCurrency: CurrencySpec? = null,
    val accountId: Long,
    val targetAccountId: Long? = null,
    val targetAmountMinor: Long? = null,
    val categoryId: Long? = null,
    val merchantRaw: String,
    val merchantNormalized: String,
    val note: String = "",
    val occurredAtEpochMs: Long,
    val sourceType: SourceType,
    val sourceChannel: SourceChannel,
    val captureChannel: CaptureChannel,
    val packageName: String,
    val rawTitle: String,
    val rawContent: String,
    val matchedRuleId: String,
    val externalTradeNamespace: String? = null,
    val externalTradeNo: String? = null,
    val sourceInstanceKey: String? = null,
    val dedupKey: String? = null,
    val reviewState: ReviewState = ReviewState.CONFIRMED,
    val reviewReason: ReviewReason? = null,
    val duplicateCandidateOfId: Long? = null,
    val enrichTargetTransactionId: Long? = null,
    val accountMatchConfidence: AccountMatchConfidence = AccountMatchConfidence.FALLBACK_DEFAULT,
    val upgradeMerchantIfBetter: Boolean = false,
    val upgradeAccountIfBetter: Boolean = false,
    val markUserEdited: Boolean = false,
    val discoveredBankCard: DiscoveredBankCard? = null
)

sealed interface AutoCommitResult {
    data class Booked(val transactionId: Long, val reviewState: ReviewState) : AutoCommitResult
    data class Merged(val transactionId: Long) : AutoCommitResult
    data class IgnoredDuplicate(val existingTransactionId: Long) : AutoCommitResult
    data class IgnoredDeletedTrade(val deletedTransactionId: Long) : AutoCommitResult
    data class PendingUserInput(val reason: String) : AutoCommitResult
}

data class PendingCaptureDraft(
    val candidate: ParsedTransactionCandidate,
    val rawEvent: RawCaptureEvent,
    val suggestedAccountId: Long,
    val suggestedAccountName: String,
    val accountMatch: AccountMatchResult,
    val suggestedCategoryId: Long?,
    val suggestedCategoryName: String?,
    val estimatedBaseMinor: Long?,
    val reviewState: ReviewState,
    val reviewReason: ReviewReason?,
    val mergeCandidateTransactionId: Long?,
    val isMissingRequiredRate: Boolean = false
) {
    /**
     * Per SPEC.md §5.1, floating popup MUST disable automatic countdown for any NEEDS_REVIEW,
     * ambiguous account match, or missing-rate draft so the user confirms explicitly.
     */
    val disableAutoCountdown: Boolean
        get() = reviewState == ReviewState.NEEDS_REVIEW ||
            isMissingRequiredRate ||
            accountMatch.isAmbiguous
}

sealed interface AutoCapturePreview {
    data class SkipDuplicate(val existingTransactionId: Long, val isDeletedTrade: Boolean) : AutoCapturePreview
    data class ShowDraft(val draft: PendingCaptureDraft) : AutoCapturePreview
}

data class FloatingUserConfirmation(
    val accountId: Long,
    val categoryId: Long?,
    val note: String,
    val userModified: Boolean,
    val mergeIntoTransactionId: Long? = null
)

data class TransactionDisplayInfo(
    val transactionId: Long,
    val type: TransactionType,
    val originalAmountMinor: Long,
    val originalCurrency: CurrencySpec,
    val bookedAmountMinor: Long,
    val merchantDisplay: String,
    val categoryName: String,
    val accountName: String,
    val reviewState: ReviewState,
    val reviewReason: ReviewReason?
)
