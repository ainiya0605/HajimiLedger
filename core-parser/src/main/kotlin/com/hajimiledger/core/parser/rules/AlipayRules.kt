package com.hajimiledger.core.parser.rules

import com.hajimiledger.core.model.CaptureChannel
import com.hajimiledger.core.model.SourceChannel
import com.hajimiledger.core.model.TransactionType
import com.hajimiledger.core.parser.CaptureRule
import com.hajimiledger.core.parser.MerchantNormalizer
import com.hajimiledger.core.parser.MoneyTextExtractor
import com.hajimiledger.core.parser.ParsedTransactionCandidate
import com.hajimiledger.core.parser.RawCaptureEvent
import com.hajimiledger.core.parser.SupportedPackages

class AlipayAccessibilityRule : CaptureRule {
    override val ruleId: String = "alipay_accessibility_v1"
    override val priority: Int = 11

    override fun supports(event: RawCaptureEvent): Boolean =
        event.channel == CaptureChannel.ACCESSIBILITY && event.packageName == SupportedPackages.ALIPAY

    override fun parse(event: RawCaptureEvent): ParsedTransactionCandidate? {
        val combined = "${event.title}\n${event.text}"
        val type = when {
            combined.contains("退款成功") || combined.contains("已退款") -> TransactionType.REFUND
            combined.contains("收款成功") || combined.contains("到账成功") -> TransactionType.INCOME
            combined.contains("支付成功") || combined.contains("付款成功") || combined.contains("已付款") ->
                TransactionType.EXPENSE
            else -> return null
        }

        val money = MoneyTextExtractor.extractForeignMoney(combined)
            ?: MoneyTextExtractor.extractPrimaryCnyMoney(combined)
            ?: return null
        val bankConfirmedCny = if (money.currency.code != "CNY") {
            MoneyTextExtractor.extractBankConfirmedCnyMinor(combined)
        } else {
            null
        }

        val rawMerchant = RuleExtractHelpers.extractLabeledMerchant(combined)
            ?: extractLineMerchant(event.text)
            ?: "支付宝"
        val normalized = MerchantNormalizer.normalize(rawMerchant).ifEmpty { "支付宝" }
        val tradeNo = RuleExtractHelpers.extractTradeNo(combined)

        return ParsedTransactionCandidate(
            type = type,
            originalAmountMinor = money.amountMinor,
            originalCurrency = money.currency,
            bankConfirmedBaseMinor = bankConfirmedCny,
            merchantRaw = rawMerchant,
            merchantNormalized = normalized,
            accountHint = RuleExtractHelpers.extractPayMethod(combined) ?: "支付宝",
            sourceChannel = SourceChannel.ALIPAY,
            captureChannel = event.channel,
            externalTradeNamespace = if (tradeNo != null) SourceChannel.ALIPAY.name else null,
            externalTradeNo = tradeNo,
            sourceInstanceKey = event.sourceInstanceKey,
            occurredAtEpochMs = event.occurredAtEpochMs,
            matchedRuleId = ruleId
        )
    }

    private fun extractLineMerchant(text: String): String? {
        val ignoreTokens = setOf("支付成功", "付款成功", "完成", "收款成功", "退款成功", "支付宝", "账单详情")
        return text.lines()
            .map { it.trim() }
            .firstOrNull { line ->
                line.length in 2..36 &&
                    line !in ignoreTokens &&
                    !line.startsWith("¥") &&
                    !line.startsWith("￥") &&
                    !line.startsWith("$") &&
                    !line.contains("付款方式") &&
                    !line.contains("支付方式") &&
                    !line.contains("交易单号") &&
                    !line.matches(Regex("^[\\d.,\\s]+$"))
            }
    }
}

class AlipayNotificationRule : CaptureRule {
    override val ruleId: String = "alipay_notification_v1"
    override val priority: Int = 21

    override fun supports(event: RawCaptureEvent): Boolean =
        event.channel == CaptureChannel.NOTIFICATION && event.packageName == SupportedPackages.ALIPAY

    override fun parse(event: RawCaptureEvent): ParsedTransactionCandidate? {
        val combined = "${event.title}\n${event.text}"
        val type = when {
            combined.contains("退款") || combined.contains("退回") -> TransactionType.REFUND
            combined.contains("收款") || combined.contains("向你转账") ||
                combined.contains("已到账") || combined.contains("转入成功") ->
                TransactionType.INCOME
            combined.contains("付款成功") || combined.contains("支付成功") ||
                combined.contains("成功付款") || (combined.contains("成功向") && combined.contains("付款")) ||
                combined.contains("支出") || combined.contains("扣款") || combined.contains("已支付") ||
                combined.contains("消费") ->
                TransactionType.EXPENSE
            else -> return null
        }

        val money = MoneyTextExtractor.extractForeignMoney(combined)
            ?: MoneyTextExtractor.extractPrimaryCnyMoney(combined)
            ?: return null
        val bankConfirmedCny = if (money.currency.code != "CNY") {
            MoneyTextExtractor.extractBankConfirmedCnyMinor(combined)
        } else {
            null
        }

        val rawMerchant = RuleExtractHelpers.extractLabeledMerchant(combined)
            ?: Regex("你已成功向([^\\s，,。付款]{2,30})付款").find(combined)?.groupValues?.get(1)
            ?: Regex("在([^\\s，,。消费]{2,30})(?:消费|支付|付款)").find(combined)?.groupValues?.get(1)
            ?: "支付宝"
        val normalized = MerchantNormalizer.normalize(rawMerchant).ifEmpty { "支付宝" }
        val tradeNo = RuleExtractHelpers.extractTradeNo(combined)

        return ParsedTransactionCandidate(
            type = type,
            originalAmountMinor = money.amountMinor,
            originalCurrency = money.currency,
            bankConfirmedBaseMinor = bankConfirmedCny,
            merchantRaw = rawMerchant,
            merchantNormalized = normalized,
            accountHint = RuleExtractHelpers.extractPayMethod(combined) ?: "支付宝",
            sourceChannel = SourceChannel.ALIPAY,
            captureChannel = event.channel,
            externalTradeNamespace = if (tradeNo != null) SourceChannel.ALIPAY.name else null,
            externalTradeNo = tradeNo,
            sourceInstanceKey = event.sourceInstanceKey,
            occurredAtEpochMs = event.occurredAtEpochMs,
            matchedRuleId = ruleId
        )
    }
}
