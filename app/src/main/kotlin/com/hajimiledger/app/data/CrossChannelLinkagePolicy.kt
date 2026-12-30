package com.hajimiledger.app.data

import com.hajimiledger.app.data.db.TransactionEntity
import com.hajimiledger.core.model.CaptureChannel
import com.hajimiledger.core.model.CurrencyConverter
import com.hajimiledger.core.model.CurrencySpec
import com.hajimiledger.core.model.RateSource
import com.hajimiledger.core.model.SourceChannel
import com.hajimiledger.core.model.SourceType
import com.hajimiledger.core.model.TransactionType
import com.hajimiledger.core.parser.MerchantNormalizer
import com.hajimiledger.core.parser.dedup.DedupDecisionEngine

/**
 * Executable, overflow-safe L3 cross-channel linkage & ambiguity rules strictly implementing SPEC.md §4.4.2.
 */
object CrossChannelLinkagePolicy {

    const val CROSS_CHANNEL_WINDOW_MS: Long = 120_000L

    /** Single source of truth shared with :core-parser MerchantNormalizer. */
    val GENERIC_MERCHANTS: Set<String>
        get() = MerchantNormalizer.GENERIC_MERCHANTS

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

    /**
     * Overflow-safe inclusive bounds [centerMs - windowMs, centerMs + windowMs] clamped to Long range.
     */
    fun windowBounds(centerMs: Long, windowMs: Long = CROSS_CHANNEL_WINDOW_MS): Pair<Long, Long> {
        require(windowMs >= 0L) { "windowMs must be non-negative: $windowMs" }
        val start = if (centerMs < Long.MIN_VALUE + windowMs) Long.MIN_VALUE else centerMs - windowMs
        val end = if (centerMs > Long.MAX_VALUE - windowMs) Long.MAX_VALUE else centerMs + windowMs
        return start to end
    }

    /**
     * Overflow-safe check for |timeA - timeB| <= windowMs (never calls abs(timeA - timeB)).
     */
    fun isWithinWindow(timeA: Long, timeB: Long, windowMs: Long = CROSS_CHANNEL_WINDOW_MS): Boolean {
        require(windowMs >= 0L) { "windowMs must be non-negative: $windowMs" }
        val min = minOf(timeA, timeB)
        val max = maxOf(timeA, timeB)
        return if (min > Long.MAX_VALUE - windowMs) true else max <= min + windowMs
    }

    /**
     * Checks whether [incomingSourceType]/[incomingCaptureChannel]/[incomingSourceChannel] may L3-merge
     * into an existing record of [existingSourceType]/[existingSourceChannel].
     *
     * Rules:
     * - Incoming events MUST be raw single-channel captures (NOTIFICATION or ACCESSIBILITY) matching captureChannel;
     *   MANUAL or MERGED incoming requests are strictly rejected.
     * - Existing MANUAL records never participate in L3 auto-merge.
     * - Existing MERGED records are intentionally allowed to accept a 3rd distinct compatible business channel
     *   (e.g. Meituan -> WeChat -> Bank SMS, or Foreign Card -> Bank CNY -> Bank HKD), while refusing same-channel re-merge.
     */
    fun isCompatibleLinkage(
        existingSourceType: SourceType,
        existingSourceChannel: SourceChannel,
        incomingSourceType: SourceType,
        incomingCaptureChannel: CaptureChannel,
        incomingSourceChannel: SourceChannel
    ): Boolean {
        if (existingSourceType == SourceType.MANUAL || incomingSourceChannel == SourceChannel.MANUAL) {
            return false
        }
        val incomingTypeValid = when (incomingCaptureChannel) {
            CaptureChannel.NOTIFICATION -> incomingSourceType == SourceType.NOTIFICATION
            CaptureChannel.ACCESSIBILITY -> incomingSourceType == SourceType.ACCESSIBILITY
        }
        if (!incomingTypeValid) {
            return false
        }

        // Same business channel: allow silent cross-capture-channel L3 merge only for wallet
        // channels (shared single source of truth with DedupDecisionEngine). Shopping/delivery/UnionPay
        // require a matching externalTradeNo (L2) or route to POSSIBLE_DUPLICATE review.
        if (existingSourceChannel == incomingSourceChannel) {
            if (existingSourceChannel !in DedupDecisionEngine.WALLET_DUAL_CAPTURE_CHANNELS) {
                return false
            }
            return when (existingSourceType) {
                SourceType.NOTIFICATION -> incomingCaptureChannel == CaptureChannel.ACCESSIBILITY
                SourceType.ACCESSIBILITY -> incomingCaptureChannel == CaptureChannel.NOTIFICATION
                SourceType.MERGED -> false
                SourceType.MANUAL -> false
            }
        }

        return (existingSourceChannel to incomingSourceChannel) in ALLOWED_CROSS_BUSINESS_PAIRS
    }

    fun isGenericMerchant(merchantNormalized: String): Boolean =
        MerchantNormalizer.isGeneric(merchantNormalized)

    fun merchantsMatch(a: String, b: String): Boolean {
        val left = a.trim().lowercase()
        val right = b.trim().lowercase()
        if (left.isEmpty() || right.isEmpty()) return false
        return left == right || left.contains(right) || right.contains(left)
    }

    fun merchantsConflict(a: String, b: String): Boolean {
        if (isGenericMerchant(a) || isGenericMerchant(b)) return false
        return !merchantsMatch(a, b)
    }

    /**
     * Evaluates whether [candidate] is a valid L3 cross-channel match for [request].
     */
    fun isEligibleMatch(
        candidate: TransactionEntity,
        request: AutoCaptureCommitRequest,
        incomingEstimatedOrConfirmedBaseMinor: Long?
    ): Boolean {
        if (candidate.isDeleted) return false
        if (request.type == TransactionType.TRANSFER || candidate.type == TransactionType.TRANSFER.name) {
            return false
        }
        if (candidate.type != request.type.name) return false
        if (!isWithinWindow(candidate.occurredAtEpochMs, request.occurredAtEpochMs, CROSS_CHANNEL_WINDOW_MS)) {
            return false
        }

        val candidateSourceType = SourceType.entries.firstOrNull { it.name == candidate.sourceType } ?: return false
        val candidateSourceChannel = SourceChannel.entries.firstOrNull { it.name == candidate.sourceChannel } ?: return false
        if (!isCompatibleLinkage(
                existingSourceType = candidateSourceType,
                existingSourceChannel = candidateSourceChannel,
                incomingSourceType = request.sourceType,
                incomingCaptureChannel = request.captureChannel,
                incomingSourceChannel = request.sourceChannel
            )
        ) {
            return false
        }

        if (merchantsConflict(candidate.merchantNormalized, request.merchantNormalized)) {
            return false
        }

        val sameCurrency = candidate.originalCurrency == request.originalCurrency.code
        if (sameCurrency) {
            return candidate.originalAmountMinor == request.originalAmountMinor
        }

        // Cross-currency linkage requires at least one clue (matching non-generic merchant, generic channel merchant,
        // or same account) AND exact integer ±5% tolerance against bank-confirmed CNY denominator.
        val hasClue = candidate.accountId == request.accountId ||
            isGenericMerchant(candidate.merchantNormalized) ||
            isGenericMerchant(request.merchantNormalized) ||
            merchantsMatch(candidate.merchantNormalized, request.merchantNormalized)
        if (!hasClue) return false

        val candidateOrigIsCny = candidate.originalCurrency == CurrencySpec.CNY.code
        val incomingOrigIsCny = request.originalCurrency == CurrencySpec.CNY

        val estimatedBaseMinor: Long
        val bankConfirmedBaseMinor: Long

        when {
            !candidateOrigIsCny && incomingOrigIsCny -> {
                estimatedBaseMinor = candidate.bookedAmountMinor
                bankConfirmedBaseMinor = request.originalAmountMinor
            }
            candidateOrigIsCny && !incomingOrigIsCny -> {
                estimatedBaseMinor = incomingEstimatedOrConfirmedBaseMinor ?: return false
                bankConfirmedBaseMinor = candidate.bookedAmountMinor
            }
            !candidateOrigIsCny && !incomingOrigIsCny &&
                candidate.rateSource == RateSource.ESTIMATED_LOCAL_RATE.name &&
                request.bankConfirmedBaseMinor != null -> {
                estimatedBaseMinor = candidate.bookedAmountMinor
                bankConfirmedBaseMinor = request.bankConfirmedBaseMinor
            }
            else -> return false
        }

        if (bankConfirmedBaseMinor <= 0L) return false
        return CurrencyConverter.isWithinCrossCurrencyTolerance(
            estimatedBaseMinor = estimatedBaseMinor,
            bankConfirmedBaseMinor = bankConfirmedBaseMinor
        )
    }

    /**
     * Evaluates whether [target] is a valid merge target for a NEEDS_REVIEW [source] transaction
     * (used by BOTH `findMergeCandidatesForReview` and atomically inside `mergeReviewTransactionInto`).
     * Enforces time window, channel compatibility (allowing same-channel POSSIBLE_DUPLICATE or
     * ALLOWED_CROSS_BUSINESS_PAIRS while blocking incompatible pairs like WECHAT_PAY <-> ALIPAY),
     * non-conflicting merchants, and exact same-currency amount or ±5% cross-currency tolerance.
     */
    fun isEligibleManualReviewMerge(
        source: TransactionEntity,
        target: TransactionEntity
    ): Boolean {
        if (source.id == target.id || source.isDeleted || target.isDeleted) return false
        if (source.type != target.type || source.type == TransactionType.TRANSFER.name) return false
        if (!isWithinWindow(source.occurredAtEpochMs, target.occurredAtEpochMs, CROSS_CHANNEL_WINDOW_MS)) {
            return false
        }

        val sourceChannel = SourceChannel.entries.firstOrNull { it.name == source.sourceChannel } ?: return false
        val targetChannel = SourceChannel.entries.firstOrNull { it.name == target.sourceChannel } ?: return false
        val channelCompatible = sourceChannel == targetChannel ||
            (sourceChannel to targetChannel) in ALLOWED_CROSS_BUSINESS_PAIRS
        if (!channelCompatible) return false

        if (merchantsConflict(source.merchantNormalized, target.merchantNormalized)) {
            return false
        }

        if (source.originalCurrency == target.originalCurrency) {
            return source.originalAmountMinor == target.originalAmountMinor
        }

        val hasClue = source.accountId == target.accountId ||
            isGenericMerchant(source.merchantNormalized) ||
            isGenericMerchant(target.merchantNormalized) ||
            merchantsMatch(source.merchantNormalized, target.merchantNormalized)
        if (!hasClue) return false

        val sourceIsCny = source.originalCurrency == CurrencySpec.CNY.code
        val targetIsCny = target.originalCurrency == CurrencySpec.CNY.code
        val (estimatedBaseMinor, bankConfirmedBaseMinor) = when {
            !targetIsCny && sourceIsCny -> target.bookedAmountMinor to source.originalAmountMinor
            targetIsCny && !sourceIsCny -> source.bookedAmountMinor to target.originalAmountMinor
            else -> return false
        }
        if (bankConfirmedBaseMinor <= 0L) return false
        return CurrencyConverter.isWithinCrossCurrencyTolerance(
            estimatedBaseMinor = estimatedBaseMinor,
            bankConfirmedBaseMinor = bankConfirmedBaseMinor
        )
    }
}
