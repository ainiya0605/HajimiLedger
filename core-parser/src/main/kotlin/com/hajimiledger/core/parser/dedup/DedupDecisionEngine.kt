package com.hajimiledger.core.parser.dedup

import com.hajimiledger.core.model.CaptureChannel
import com.hajimiledger.core.model.CurrencyConverter
import com.hajimiledger.core.model.CurrencySpec
import com.hajimiledger.core.model.RateSource
import com.hajimiledger.core.model.ReviewReason
import com.hajimiledger.core.model.SourceChannel
import com.hajimiledger.core.model.SourceType
import com.hajimiledger.core.model.TransactionType
import com.hajimiledger.core.parser.MerchantNormalizer
import com.hajimiledger.core.parser.ParsedTransactionCandidate
import com.hajimiledger.core.parser.classify.AccountMatchConfidence

/**
 * Pure JVM snapshot of an existing persisted transaction supplied to DedupDecisionEngine
 * inside the repository write transaction.
 */
data class ExistingTransactionSnapshot(
    val id: Long,
    val type: TransactionType,
    val originalAmountMinor: Long,
    val originalCurrency: CurrencySpec,
    val bookedAmountMinor: Long,
    val rateSource: RateSource,
    val accountId: Long,
    val merchantNormalized: String,
    val occurredAtEpochMs: Long,
    val sourceType: SourceType,
    val sourceChannel: SourceChannel,
    val externalTradeNamespace: String?,
    val externalTradeNo: String?,
    val sourceInstanceKey: String?,
    val accountMatchConfidence: AccountMatchConfidence = AccountMatchConfidence.FALLBACK_DEFAULT,
    val isUserEdited: Boolean,
    val isDeleted: Boolean
)

sealed interface DedupDecision {
    data class IgnoreDeletedTrade(val existingTransactionId: Long, val reason: String) : DedupDecision
    data class IgnoreDuplicate(val existingTransactionId: Long, val reason: String) : DedupDecision
    data class MergeInto(
        val targetTransactionId: Long,
        val upgradeMerchant: Boolean,
        val upgradeAccount: Boolean
    ) : DedupDecision
    data class BookNeedsReview(
        val reason: ReviewReason,
        val duplicateCandidateOfId: Long? = null,
        val candidateIds: List<Long> = emptyList()
    ) : DedupDecision
    data object BookConfirmed : DedupDecision
}

/**
 * Pure L2/L3 deduplication & cross-channel enrichment decision planner strictly implementing SPEC.md §4.4.2.
 */
object DedupDecisionEngine {

    const val SAME_SOURCE_CANDIDATE_WINDOW_MS: Long = 60_000L
    const val CROSS_CHANNEL_WINDOW_MS: Long = 120_000L

    /**
     * Wallet channels where same-business-channel NOTIFICATION <-> ACCESSIBILITY captures
     * may silently L3-merge without a shared external trade number.
     */
    val WALLET_DUAL_CAPTURE_CHANNELS: Set<SourceChannel> = setOf(
        SourceChannel.WECHAT_PAY,
        SourceChannel.ALIPAY
    )

    /**
     * Newly enabled shopping/delivery/UnionPay dual-capture channels.
     * Same-business-channel NOTIFICATION <-> ACCESSIBILITY captures without a matching
     * external trade number MUST route to POSSIBLE_DUPLICATE review instead of silent L3 merge
     * so two distinct same-amount orders are never swallowed.
     */
    val STRICT_DUAL_CAPTURE_CHANNELS: Set<SourceChannel> = setOf(
        SourceChannel.UNIONPAY,
        SourceChannel.MEITUAN,
        SourceChannel.JD,
        SourceChannel.PDD,
        SourceChannel.DOUYIN,
        SourceChannel.TAOBAO,
        SourceChannel.ECOMMERCE
    )

    private val ALLOWED_CROSS_BUSINESS_PAIRS: Set<Pair<SourceChannel, SourceChannel>> = buildSet {
        fun link(a: SourceChannel, b: SourceChannel) {
            add(a to b)
            add(b to a)
        }
        val ecommerce = listOf(
            SourceChannel.MEITUAN,
            SourceChannel.JD,
            SourceChannel.PDD,
            SourceChannel.DOUYIN,
            SourceChannel.TAOBAO,
            SourceChannel.ECOMMERCE
        )
        val bankAndForeign = listOf(SourceChannel.BANK_SMS, SourceChannel.BANK_APP, SourceChannel.FOREIGN_CARD)

        for (b in bankAndForeign) {
            link(SourceChannel.WECHAT_PAY, b)
            link(SourceChannel.ALIPAY, b)
        }
        for (e in ecommerce) {
            link(SourceChannel.WECHAT_PAY, e)
            link(SourceChannel.ALIPAY, e)
            link(SourceChannel.UNIONPAY, e)
        }
        link(SourceChannel.UNIONPAY, SourceChannel.BANK_SMS)
        link(SourceChannel.UNIONPAY, SourceChannel.BANK_APP)
        link(SourceChannel.FOREIGN_CARD, SourceChannel.BANK_SMS)
        link(SourceChannel.FOREIGN_CARD, SourceChannel.BANK_APP)
        link(SourceChannel.BANK_APP, SourceChannel.BANK_SMS)
    }

    fun decide(
        incoming: ParsedTransactionCandidate,
        incomingAccountId: Long,
        incomingAccountConfidence: AccountMatchConfidence,
        incomingBaseEstimateOrConfirmedMinor: Long?,
        existingRecords: List<ExistingTransactionSnapshot>
    ): DedupDecision {
        // 1. L2 Strong Evidence #1: (externalTradeNamespace, externalTradeNo) across active & soft-deleted
        if (incoming.externalTradeNamespace != null && incoming.externalTradeNo != null) {
            val matchedTrade = existingRecords.firstOrNull {
                it.externalTradeNamespace == incoming.externalTradeNamespace &&
                    it.externalTradeNo == incoming.externalTradeNo
            }
            if (matchedTrade != null) {
                return if (matchedTrade.isDeleted) {
                    DedupDecision.IgnoreDeletedTrade(matchedTrade.id, "MATCHED_DELETED_EXTERNAL_TRADE")
                } else {
                    DedupDecision.IgnoreDuplicate(matchedTrade.id, "MATCHED_EXTERNAL_TRADE")
                }
            }
        }

        // 2. L2 Strong Evidence #2: exact sourceInstanceKey (same notification instance / unexited accessibility session)
        if (incoming.sourceInstanceKey != null) {
            val matchedInstance = existingRecords.firstOrNull {
                it.sourceChannel == incoming.sourceChannel &&
                    it.sourceInstanceKey == incoming.sourceInstanceKey
            }
            if (matchedInstance != null) {
                return if (matchedInstance.isDeleted) {
                    DedupDecision.IgnoreDeletedTrade(matchedInstance.id, "MATCHED_DELETED_INSTANCE_KEY")
                } else {
                    DedupDecision.IgnoreDuplicate(matchedInstance.id, "MATCHED_SOURCE_INSTANCE_KEY")
                }
            }
        }

        val activeRecords = existingRecords.filter { !it.isDeleted }

        // 3. L3 Cross-channel / Cross-capture-channel linkage (120s window, excluding TRANSFER)
        if (incoming.type != TransactionType.TRANSFER) {
            val l3Candidates = activeRecords.filter { existing ->
                isEligibleL3Match(
                    existing = existing,
                    incoming = incoming,
                    incomingAccountId = incomingAccountId,
                    incomingBaseEstimateOrConfirmedMinor = incomingBaseEstimateOrConfirmedMinor
                )
            }
            when {
                l3Candidates.size == 1 -> {
                    val target = l3Candidates.single()
                    val upgradeMerchant = !target.isUserEdited &&
                        merchantPriority(incoming.captureChannel, incoming.sourceChannel, incoming.merchantNormalized) >
                        merchantPriority(target.sourceType, target.sourceChannel, target.merchantNormalized)
                    val upgradeAccount = !target.isUserEdited &&
                        incomingAccountConfidence.rank > target.accountMatchConfidence.rank
                    return DedupDecision.MergeInto(
                        targetTransactionId = target.id,
                        upgradeMerchant = upgradeMerchant,
                        upgradeAccount = upgradeAccount
                    )
                }
                l3Candidates.size > 1 -> {
                    val orderedIds = l3Candidates
                        .sortedBy { TimeWindowMath.absDistanceSaturating(it.occurredAtEpochMs, incoming.occurredAtEpochMs) }
                        .map { it.id }
                    return DedupDecision.BookNeedsReview(
                        reason = ReviewReason.AMBIGUOUS_MERGE_CANDIDATE,
                        duplicateCandidateOfId = orderedIds.first(),
                        candidateIds = orderedIds
                    )
                }
            }
        }

        // 4. L2 Weak Same-Channel Same-Amount Candidate (60s window): NEVER drop silently; preserve with NEEDS_REVIEW!
        val incomingSourceType = when (incoming.captureChannel) {
            CaptureChannel.NOTIFICATION -> SourceType.NOTIFICATION
            CaptureChannel.ACCESSIBILITY -> SourceType.ACCESSIBILITY
        }
        val sameSourceWeakMatches = activeRecords.filter { existing ->
            val crossCaptureStrictMatch = incoming.sourceChannel in STRICT_DUAL_CAPTURE_CHANNELS &&
                existing.sourceType != incomingSourceType &&
                (existing.sourceType == SourceType.NOTIFICATION || existing.sourceType == SourceType.ACCESSIBILITY)
            existing.sourceChannel == incoming.sourceChannel &&
                (existing.sourceType == incomingSourceType ||
                    existing.sourceType == SourceType.MERGED ||
                    crossCaptureStrictMatch) &&
                existing.type == incoming.type &&
                existing.originalAmountMinor == incoming.originalAmountMinor &&
                existing.originalCurrency == incoming.originalCurrency &&
                (if (crossCaptureStrictMatch) {
                    existing.merchantNormalized.equals(incoming.merchantNormalized, ignoreCase = true) ||
                        MerchantNormalizer.isGeneric(existing.merchantNormalized) ||
                        MerchantNormalizer.isGeneric(incoming.merchantNormalized)
                } else {
                    existing.merchantNormalized.equals(incoming.merchantNormalized, ignoreCase = true)
                }) &&
                TimeWindowMath.isWithinWindow(
                    existing.occurredAtEpochMs,
                    incoming.occurredAtEpochMs,
                    SAME_SOURCE_CANDIDATE_WINDOW_MS
                )
        }
        if (sameSourceWeakMatches.isNotEmpty()) {
            val closest = sameSourceWeakMatches.minBy {
                TimeWindowMath.absDistanceSaturating(it.occurredAtEpochMs, incoming.occurredAtEpochMs)
            }
            return DedupDecision.BookNeedsReview(
                reason = ReviewReason.POSSIBLE_DUPLICATE,
                duplicateCandidateOfId = closest.id,
                candidateIds = sameSourceWeakMatches.map { it.id }
            )
        }

        return DedupDecision.BookConfirmed
    }

    private fun isEligibleL3Match(
        existing: ExistingTransactionSnapshot,
        incoming: ParsedTransactionCandidate,
        incomingAccountId: Long,
        incomingBaseEstimateOrConfirmedMinor: Long?
    ): Boolean {
        if (existing.type != incoming.type) return false
        if (existing.type == TransactionType.TRANSFER) return false
        if (!TimeWindowMath.isWithinWindow(existing.occurredAtEpochMs, incoming.occurredAtEpochMs, CROSS_CHANNEL_WINDOW_MS)) {
            return false
        }
        if (!isCompatibleLinkage(existing.sourceType, existing.sourceChannel, incoming.captureChannel, incoming.sourceChannel)) {
            return false
        }
        if (merchantsConflict(existing.merchantNormalized, incoming.merchantNormalized)) {
            return false
        }

        if (existing.originalCurrency == incoming.originalCurrency) {
            return existing.originalAmountMinor == incoming.originalAmountMinor
        }

        // Cross-currency linkage requires at least one clue + exact integer ±5% tolerance
        val hasClue = existing.accountId == incomingAccountId ||
            MerchantNormalizer.isGeneric(existing.merchantNormalized) ||
            MerchantNormalizer.isGeneric(incoming.merchantNormalized) ||
            merchantsMatch(existing.merchantNormalized, incoming.merchantNormalized)
        if (!hasClue) return false

        val existingIsCny = existing.originalCurrency == CurrencySpec.CNY
        val incomingIsCny = incoming.originalCurrency == CurrencySpec.CNY

        val estimatedBaseMinor: Long
        val bankConfirmedBaseMinor: Long
        when {
            !existingIsCny && incomingIsCny -> {
                estimatedBaseMinor = existing.bookedAmountMinor
                bankConfirmedBaseMinor = incoming.originalAmountMinor
            }
            existingIsCny && !incomingIsCny -> {
                estimatedBaseMinor = incomingBaseEstimateOrConfirmedMinor ?: return false
                bankConfirmedBaseMinor = existing.bookedAmountMinor
            }
            !existingIsCny && !incomingIsCny &&
                existing.rateSource == RateSource.ESTIMATED_LOCAL_RATE &&
                incoming.bankConfirmedBaseMinor != null -> {
                estimatedBaseMinor = existing.bookedAmountMinor
                bankConfirmedBaseMinor = incoming.bankConfirmedBaseMinor
            }
            else -> return false
        }

        if (bankConfirmedBaseMinor <= 0L) return false
        return CurrencyConverter.isWithinCrossCurrencyTolerance(estimatedBaseMinor, bankConfirmedBaseMinor)
    }

    private fun isCompatibleLinkage(
        existingSourceType: SourceType,
        existingSourceChannel: SourceChannel,
        incomingCaptureChannel: CaptureChannel,
        incomingSourceChannel: SourceChannel
    ): Boolean {
        if (existingSourceType == SourceType.MANUAL || incomingSourceChannel == SourceChannel.MANUAL) {
            return false
        }
        if (existingSourceChannel == incomingSourceChannel) {
            if (existingSourceChannel !in WALLET_DUAL_CAPTURE_CHANNELS) {
                return false
            }
            return when (existingSourceType) {
                SourceType.NOTIFICATION -> incomingCaptureChannel == CaptureChannel.ACCESSIBILITY
                SourceType.ACCESSIBILITY -> incomingCaptureChannel == CaptureChannel.NOTIFICATION
                SourceType.MERGED, SourceType.MANUAL -> false
            }
        }
        return (existingSourceChannel to incomingSourceChannel) in ALLOWED_CROSS_BUSINESS_PAIRS
    }

    private fun merchantsMatch(a: String, b: String): Boolean {
        val left = a.trim().lowercase()
        val right = b.trim().lowercase()
        if (left.isEmpty() || right.isEmpty()) return false
        return left == right || left.contains(right) || right.contains(left)
    }

    private fun merchantsConflict(a: String, b: String): Boolean {
        if (MerchantNormalizer.isGeneric(a) || MerchantNormalizer.isGeneric(b)) return false
        return !merchantsMatch(a, b)
    }

    private fun merchantPriority(
        captureChannel: CaptureChannel,
        sourceChannel: SourceChannel,
        merchantNormalized: String
    ): Int {
        if (MerchantNormalizer.isGeneric(merchantNormalized)) return 0
        if (captureChannel == CaptureChannel.ACCESSIBILITY) return 4
        return channelMerchantRank(sourceChannel)
    }

    private fun merchantPriority(
        sourceType: SourceType,
        sourceChannel: SourceChannel,
        merchantNormalized: String
    ): Int {
        if (MerchantNormalizer.isGeneric(merchantNormalized)) return 0
        if (sourceType == SourceType.ACCESSIBILITY) return 4
        return channelMerchantRank(sourceChannel)
    }

    private fun channelMerchantRank(sourceChannel: SourceChannel): Int = when (sourceChannel) {
        SourceChannel.MEITUAN, SourceChannel.JD, SourceChannel.PDD, SourceChannel.DOUYIN,
        SourceChannel.TAOBAO, SourceChannel.ECOMMERCE -> 3
        SourceChannel.WECHAT_PAY, SourceChannel.ALIPAY, SourceChannel.UNIONPAY -> 2
        SourceChannel.BANK_APP, SourceChannel.BANK_SMS, SourceChannel.FOREIGN_CARD -> 1
        SourceChannel.MANUAL -> 5
    }
}
