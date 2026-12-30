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
        // Avoid mis-parsing Alipay mini-program order/coupon list tabs as completed payments
        val hasStrongCompletionHeader = combined.contains("支付成功") ||
            combined.contains("付款成功") ||
            combined.contains("收款成功") ||
            combined.contains("退款成功") ||
            combined.contains("到账成功") ||
            combined.contains("转账成功") ||
            combined.contains("已发起转账") ||
            combined.contains("转账已发起") ||
            combined.contains("已转账") ||
            combined.contains("已转给") ||
            combined.contains("红包已发出") ||
            combined.contains("已发出红包") ||
            combined.contains("塞钱成功") ||
            combined.contains("交易成功")
        if (!hasStrongCompletionHeader &&
            (combined.contains("我的订单") || combined.contains("全部订单"))
        ) {
            return null
        }
        val type = when {
            combined.contains("退款成功") || combined.contains("已退款") -> TransactionType.REFUND
            combined.contains("收款成功") || combined.contains("到账成功") -> TransactionType.INCOME
            combined.contains("支付成功") || combined.contains("付款成功") ||
                combined.contains("已付款") || combined.contains("转账成功") ||
                combined.contains("已转账") || combined.contains("已发起转账") ||
                combined.contains("转账已发起") || combined.contains("已转给") ||
                combined.contains("等待对方收款") || combined.contains("等待对方确认收款") ||
                combined.contains("红包已发出") || combined.contains("已发出红包") ||
                combined.contains("塞钱成功") || combined.contains("交易成功") ->
                TransactionType.EXPENSE
            else -> return null
        }

        val money = MoneyTextExtractor.extractForeignMoney(combined)
            ?: MoneyTextExtractor.extractPrimaryCnyMoney(combined)
            ?: return null
        if (money.amountMinor <= 0L) return null
        val bankConfirmedCny = if (money.currency.code != "CNY") {
            MoneyTextExtractor.extractBankConfirmedCnyMinor(combined)
        } else {
            null
        }

        val rawMerchant = RuleExtractHelpers.extractLabeledMerchant(combined)
            ?: extractTransferRecipient(combined)
            ?: RuleExtractHelpers.extractSafeReceiptMerchant(event.text)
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

private fun extractTransferRecipient(text: String): String? {
    val direct = Regex("(?:已转给|转账给)([^\\s，,。转账付款¥￥]{1,24})").find(text)?.groupValues?.get(1)
    if (!direct.isNullOrBlank()) return direct
    val toTarget = Regex("(?:已成功向|向)(?!你|您)([^\\s，,。转账付款¥￥]{1,24})(?:转账|付款)").find(text)?.groupValues?.get(1)
    return toTarget?.takeIf { it.isNotBlank() }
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
                combined.contains("交易成功") ||
                combined.contains("成功付款") || (combined.contains("成功向") && combined.contains("付款")) ||
                combined.contains("转账成功") || combined.contains("已转账") ||
                combined.contains("已发起转账") || combined.contains("已转给") ||
                Regex("(?:成功)?向(?!你|您)[^\\s，,。]{1,24}转账").containsMatchIn(combined) ||
                combined.contains("支出") || combined.contains("扣款") || combined.contains("已支付") ||
                combined.contains("消费") || combined.contains("已付款") ->
                TransactionType.EXPENSE
            else -> return null
        }

        val money = MoneyTextExtractor.extractForeignMoney(combined)
            ?: MoneyTextExtractor.extractPrimaryCnyMoney(combined)
            ?: return null
        if (money.amountMinor <= 0L) return null
        val bankConfirmedCny = if (money.currency.code != "CNY") {
            MoneyTextExtractor.extractBankConfirmedCnyMinor(combined)
        } else {
            null
        }

        val rawMerchant = RuleExtractHelpers.extractLabeledMerchant(combined)
            ?: Regex("你已成功向([^\\s，,。付款]{2,30})付款").find(combined)?.groupValues?.get(1)
            ?: extractTransferRecipient(combined)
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
