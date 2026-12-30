package com.hajimiledger.core.parser.classify

import com.hajimiledger.core.model.AccountType
import com.hajimiledger.core.model.SourceChannel
import com.hajimiledger.core.parser.MerchantNormalizer

data class AccountDescriptor(
    val id: Long,
    val name: String,
    val type: AccountType,
    val matchKeywords: List<String>,
    val isDefault: Boolean
)

enum class AccountMatchConfidence(val rank: Int) {
    CARD_TAIL(3),
    PAYMENT_METHOD_KEYWORD(2),
    CHANNEL_DEFAULT(1),
    FALLBACK_DEFAULT(0)
}

data class AccountMatchResult(
    val accountId: Long,
    val confidence: AccountMatchConfidence,
    val isAmbiguous: Boolean = false,
    val ambiguousCandidateIds: List<Long> = emptyList()
)

/**
 * Pure JVM account matcher strictly implementing SPEC.md §4.5 priority:
 * 1) 4-digit card tail match (CARD_TAIL)
 * 2) Payment method / bank keyword match (PAYMENT_METHOD_KEYWORD)
 * 3) Source channel default account (CHANNEL_DEFAULT)
 * 4) Global default account fallback (FALLBACK_DEFAULT)
 *
 * Tie-breaking rule: If multiple active accounts tie at the same highest match tier (e.g., duplicate
 * card tails or identical longest keyword length), matching NEVER silently guesses list order;
 * it flags [AccountMatchResult.isAmbiguous] = true, reports deterministically sorted candidate IDs,
 * and downgrades confidence to [AccountMatchConfidence.FALLBACK_DEFAULT] (preferring the global
 * default or lowest ID) so downstream L3 enrichment will not overwrite a confident account.
 */
object AccountMatcher {

    private val PURE_FOUR_DIGITS = Regex("\\b(\\d{4})\\b")

    fun match(
        accountHint: String?,
        sourceChannel: SourceChannel,
        activeAccounts: List<AccountDescriptor>
    ): AccountMatchResult? {
        if (activeAccounts.isEmpty()) return null
        val sortedAccounts = activeAccounts.sortedBy { it.id }

        val hint = accountHint?.trim().orEmpty()
        if (hint.isNotEmpty()) {
            // P1: 4-digit card tail match
            val cardTail = MerchantNormalizer.extractCardLast4(hint)
                ?: PURE_FOUR_DIGITS.find(hint)?.groupValues?.get(1)
            if (cardTail != null) {
                val tailMatches = sortedAccounts.filter { account ->
                    account.matchKeywords.any { it.trim() == cardTail } || account.name.contains(cardTail)
                }
                if (tailMatches.size == 1) {
                    return AccountMatchResult(tailMatches.single().id, AccountMatchConfidence.CARD_TAIL)
                } else if (tailMatches.size > 1) {
                    val fallback = tailMatches.firstOrNull { it.isDefault } ?: tailMatches.first()
                    return AccountMatchResult(
                        accountId = fallback.id,
                        confidence = AccountMatchConfidence.FALLBACK_DEFAULT,
                        isAmbiguous = true,
                        ambiguousCandidateIds = tailMatches.map { it.id }
                    )
                }
            }

            // P2: Longest payment method / bank keyword match
            val lowerHint = hint.lowercase()
            val scored = mutableListOf<Pair<AccountDescriptor, Int>>()
            for (account in sortedAccounts) {
                val candidates = buildList {
                    add(account.name)
                    addAll(account.matchKeywords)
                }
                val bestForAccount = candidates
                    .map { it.trim() }
                    .filter { it.length >= 2 && lowerHint.contains(it.lowercase()) }
                    .maxOfOrNull { it.length }
                if (bestForAccount != null) {
                    scored.add(account to bestForAccount)
                }
            }
            if (scored.isNotEmpty()) {
                val maxLen = scored.maxOf { it.second }
                val bestMatches = scored.filter { it.second == maxLen }.map { it.first }
                if (bestMatches.size == 1) {
                    return AccountMatchResult(bestMatches.single().id, AccountMatchConfidence.PAYMENT_METHOD_KEYWORD)
                } else {
                    val fallback = bestMatches.firstOrNull { it.isDefault } ?: bestMatches.first()
                    return AccountMatchResult(
                        accountId = fallback.id,
                        confidence = AccountMatchConfidence.FALLBACK_DEFAULT,
                        isAmbiguous = true,
                        ambiguousCandidateIds = bestMatches.map { it.id }
                    )
                }
            }
        }

        // P3: Source channel default account
        val preferredType = when (sourceChannel) {
            SourceChannel.WECHAT_PAY -> AccountType.WECHAT
            SourceChannel.ALIPAY -> AccountType.ALIPAY
            else -> null
        }
        if (preferredType != null) {
            val channelMatches = sortedAccounts.filter { it.type == preferredType }
            if (channelMatches.size == 1) {
                return AccountMatchResult(channelMatches.single().id, AccountMatchConfidence.CHANNEL_DEFAULT)
            } else if (channelMatches.size > 1) {
                val fallback = channelMatches.firstOrNull { it.isDefault } ?: channelMatches.first()
                return AccountMatchResult(
                    accountId = fallback.id,
                    confidence = AccountMatchConfidence.FALLBACK_DEFAULT,
                    isAmbiguous = true,
                    ambiguousCandidateIds = channelMatches.map { it.id }
                )
            }
        }

        // P4: Global default account or lowest-ID active account
        val fallback = sortedAccounts.firstOrNull { it.isDefault } ?: sortedAccounts.first()
        return AccountMatchResult(fallback.id, AccountMatchConfidence.FALLBACK_DEFAULT)
    }
}
