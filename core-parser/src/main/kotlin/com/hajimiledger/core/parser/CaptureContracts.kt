package com.hajimiledger.core.parser

import com.hajimiledger.core.model.CaptureChannel
import com.hajimiledger.core.model.CurrencySpec
import com.hajimiledger.core.model.MoneyConstants
import com.hajimiledger.core.model.SourceChannel
import com.hajimiledger.core.model.TransactionType

data class ParsedTransactionCandidate(
    val type: TransactionType,
    val originalAmountMinor: Long,
    val originalCurrency: CurrencySpec,
    val bankConfirmedBaseMinor: Long? = null,
    val accountCurrencyConfirmedMinor: Long? = null,
    val accountCurrencyCode: String? = null,
    val merchantRaw: String,
    val merchantNormalized: String,
    val accountHint: String? = null,
    val sourceChannel: SourceChannel,
    val captureChannel: CaptureChannel,
    val externalTradeNamespace: String? = null,
    val externalTradeNo: String? = null,
    val sourceInstanceKey: String? = null,
    val occurredAtEpochMs: Long,
    val matchedRuleId: String
) {
    init {
        require(originalAmountMinor in 1L..MoneyConstants.MAX_AMOUNT_MINOR) {
            "originalAmountMinor must be within 1..${MoneyConstants.MAX_AMOUNT_MINOR}, got $originalAmountMinor"
        }
        if (bankConfirmedBaseMinor != null) {
            require(bankConfirmedBaseMinor in 1L..MoneyConstants.MAX_AMOUNT_MINOR) {
                "bankConfirmedBaseMinor must be within 1..${MoneyConstants.MAX_AMOUNT_MINOR}, got $bankConfirmedBaseMinor"
            }
        }
        val hasAccountConfirmedMinor = accountCurrencyConfirmedMinor != null
        val hasAccountCurrencyCode = accountCurrencyCode != null
        require(hasAccountConfirmedMinor == hasAccountCurrencyCode) {
            "accountCurrencyConfirmedMinor and accountCurrencyCode must both be provided or both null"
        }
        if (accountCurrencyConfirmedMinor != null && accountCurrencyCode != null) {
            require(accountCurrencyConfirmedMinor in 1L..MoneyConstants.MAX_AMOUNT_MINOR) {
                "accountCurrencyConfirmedMinor must be within 1..${MoneyConstants.MAX_AMOUNT_MINOR}"
            }
            CurrencySpec.of(accountCurrencyCode)
        }
        val hasNamespace = externalTradeNamespace != null
        val hasTradeNo = externalTradeNo != null
        require(hasNamespace == hasTradeNo) {
            "externalTradeNamespace and externalTradeNo must both be non-null or both null"
        }
        if (externalTradeNamespace != null && externalTradeNo != null) {
            require(externalTradeNamespace.isNotBlank() && externalTradeNo.isNotBlank()) {
                "externalTradeNamespace and externalTradeNo must not be blank"
            }
        }
        require(occurredAtEpochMs >= 0L) { "occurredAtEpochMs must be non-negative" }
        require(matchedRuleId.isNotBlank()) { "matchedRuleId must not be blank" }
    }
}

sealed interface ParseOutcome {
    data class Matched(val candidate: ParsedTransactionCandidate) : ParseOutcome
    data class IgnoredByFilter(val reason: String) : ParseOutcome
    data class Unmatched(val reason: String) : ParseOutcome
}

interface CaptureRule {
    val ruleId: String
    val priority: Int
    fun supports(event: RawCaptureEvent): Boolean
    fun parse(event: RawCaptureEvent): ParsedTransactionCandidate?
}
