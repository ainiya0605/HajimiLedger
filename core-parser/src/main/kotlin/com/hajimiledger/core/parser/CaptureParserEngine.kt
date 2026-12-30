package com.hajimiledger.core.parser

import com.hajimiledger.core.parser.rules.AlipayAccessibilityRule
import com.hajimiledger.core.parser.rules.AlipayNotificationRule
import com.hajimiledger.core.parser.rules.DomesticBankRule
import com.hajimiledger.core.parser.rules.EcommerceAccessibilityRule
import com.hajimiledger.core.parser.rules.EcommerceNotificationRule
import com.hajimiledger.core.parser.rules.ForeignCurrencyBankRule
import com.hajimiledger.core.parser.rules.UnionPayAccessibilityRule
import com.hajimiledger.core.parser.rules.UnionPayNotificationRule
import com.hajimiledger.core.parser.rules.WeChatAccessibilityRule
import com.hajimiledger.core.parser.rules.WeChatNotificationRule

/**
 * Stateless rule orchestrator: Whitelist -> Negative Filter -> Priority-ordered CaptureRules.
 */
class CaptureParserEngine(
    rules: List<CaptureRule> = defaultRules()
) {
    private val orderedRules: List<CaptureRule> = rules.sortedBy { it.priority }

    fun parse(event: RawCaptureEvent): ParseOutcome {
        val rejectionReason = CaptureFilter.checkRejectionReason(event)
        if (rejectionReason != null) {
            return ParseOutcome.IgnoredByFilter(rejectionReason)
        }

        for (rule in orderedRules) {
            if (!rule.supports(event)) continue
            val candidate = rule.parse(event)
            if (candidate != null) {
                return ParseOutcome.Matched(candidate)
            }
        }
        return ParseOutcome.Unmatched("NO_RULE_MATCHED")
    }

    companion object {
        fun defaultRules(): List<CaptureRule> = listOf(
            WeChatAccessibilityRule(),
            AlipayAccessibilityRule(),
            UnionPayAccessibilityRule(),
            EcommerceAccessibilityRule(),
            WeChatNotificationRule(),
            AlipayNotificationRule(),
            UnionPayNotificationRule(),
            EcommerceNotificationRule(),
            ForeignCurrencyBankRule(),
            DomesticBankRule()
        )
    }
}
