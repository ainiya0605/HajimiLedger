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

private fun parseUnionPayEvent(event: RawCaptureEvent, ruleId: String, requireStrongHeader: Boolean): ParsedTransactionCandidate? {
    val combined = "${event.title}\n${event.text}"
    if (requireStrongHeader) {
        if (AccessibilityReceiptScreenGuard.isNonReceiptListOrChatScreen(
                bodyLines = event.text.lines(),
                title = event.title,
                packageName = event.packageName
            )
        ) return null
        val hasStrong = combined.contains("支付成功") ||
            combined.contains("付款成功") ||
            combined.contains("交易成功") ||
            combined.contains("消费成功") ||
            combined.contains("扣款成功") ||
            combined.contains("收款成功") ||
            combined.contains("退款成功") ||
            combined.contains("已退款") ||
            combined.contains("已原路退回")
        if (!hasStrong) return null
    }

    val type = when {
        combined.contains("退款") || combined.contains("退货") || combined.contains("退回") || combined.contains("撤销") ->
            TransactionType.REFUND
        combined.contains("入账") || combined.contains("收款") -> TransactionType.INCOME
        combined.contains("消费") || combined.contains("支付") || combined.contains("付款") || combined.contains("扣款") ->
            TransactionType.EXPENSE
        else -> return null
    }

    if (MoneyTextExtractor.isExplicitZeroAmountPayment(combined)) return null

    val money = if (type == TransactionType.REFUND) {
        MoneyTextExtractor.extractRefundForeignMoney(combined)
            ?: MoneyTextExtractor.extractRefundCnyMoney(combined)
            ?: return null
    } else {
        MoneyTextExtractor.extractForeignMoney(combined)
            ?: MoneyTextExtractor.extractPrimaryCnyMoney(combined)
            ?: return null
    }
    if (money.amountMinor <= 0L) return null
    val bankConfirmedCny = if (money.currency.code != "CNY") {
        MoneyTextExtractor.extractBankConfirmedCnyMinor(combined)
    } else {
        null
    }

    val rawMerchant = RuleExtractHelpers.extractLabeledMerchant(combined)
        ?: Regex("在([^\\s，,。消费]{2,30})消费").find(combined)?.groupValues?.get(1)
        ?: (if (requireStrongHeader) RuleExtractHelpers.extractSafeReceiptMerchant(event.text) else null)
        ?: "云闪付"
    val normalized = MerchantNormalizer.normalize(rawMerchant).ifEmpty { "云闪付" }
    val tradeNo = RuleExtractHelpers.extractTradeNo(combined)

    return ParsedTransactionCandidate(
        type = type,
        originalAmountMinor = money.amountMinor,
        originalCurrency = money.currency,
        bankConfirmedBaseMinor = bankConfirmedCny,
        merchantRaw = rawMerchant,
        merchantNormalized = normalized,
        accountHint = RuleExtractHelpers.extractPayMethod(combined) ?: "云闪付",
        sourceChannel = SourceChannel.UNIONPAY,
        captureChannel = event.channel,
        externalTradeNamespace = if (tradeNo != null) SourceChannel.UNIONPAY.name else null,
        externalTradeNo = tradeNo,
        sourceInstanceKey = event.sourceInstanceKey,
        occurredAtEpochMs = event.occurredAtEpochMs,
        matchedRuleId = ruleId
    )
}

class UnionPayAccessibilityRule : CaptureRule {
    override val ruleId: String = "unionpay_accessibility_v1"
    override val priority: Int = 12

    override fun supports(event: RawCaptureEvent): Boolean =
        event.channel == CaptureChannel.ACCESSIBILITY && event.packageName == SupportedPackages.UNIONPAY

    override fun parse(event: RawCaptureEvent): ParsedTransactionCandidate? =
        parseUnionPayEvent(event, ruleId, requireStrongHeader = true)
}

class UnionPayNotificationRule : CaptureRule {
    override val ruleId: String = "unionpay_notification_v1"
    override val priority: Int = 25

    override fun supports(event: RawCaptureEvent): Boolean =
        event.channel == CaptureChannel.NOTIFICATION && event.packageName == SupportedPackages.UNIONPAY

    override fun parse(event: RawCaptureEvent): ParsedTransactionCandidate? =
        parseUnionPayEvent(event, ruleId, requireStrongHeader = false)
}

private fun resolveEcommerceChannel(packageName: String): SourceChannel? = when {
    packageName in SupportedPackages.MEITUAN_PACKAGES -> SourceChannel.MEITUAN
    packageName == SupportedPackages.JD -> SourceChannel.JD
    packageName == SupportedPackages.PDD -> SourceChannel.PDD
    packageName in SupportedPackages.DOUYIN_PACKAGES -> SourceChannel.DOUYIN
    packageName in SupportedPackages.TAOBAO_PACKAGES -> SourceChannel.TAOBAO
    packageName in SupportedPackages.OTHER_ECOMMERCE_PACKAGES -> SourceChannel.ECOMMERCE
    else -> null
}

private fun defaultEcommerceMerchant(packageName: String, sourceChannel: SourceChannel): String = when (packageName) {
    SupportedPackages.TAOBAO -> "淘宝"
    SupportedPackages.TMALL -> "天猫"
    SupportedPackages.XIANYU -> "闲鱼"
    SupportedPackages.ELEME -> "饿了么"
    SupportedPackages.DIANPING -> "大众点评"
    SupportedPackages.DEWU -> "得物"
    SupportedPackages.XIAOHONGSHU -> "小红书"
    SupportedPackages.VIPSHOP -> "唯品会"
    else -> when (sourceChannel) {
        SourceChannel.MEITUAN -> "美团"
        SourceChannel.JD -> "京东"
        SourceChannel.PDD -> "拼多多"
        SourceChannel.DOUYIN -> "抖音"
        SourceChannel.TAOBAO -> "淘宝"
        else -> "电商消费"
    }
}

private fun parseEcommerceEvent(
    event: RawCaptureEvent,
    baseRuleId: String,
    requireStrongHeader: Boolean
): ParsedTransactionCandidate? {
    val sourceChannel = resolveEcommerceChannel(event.packageName) ?: return null
    val combined = "${event.title}\n${event.text}"

    val hasStrongRefundHeader = combined.contains("退款成功") ||
        combined.contains("退款已到账") ||
        combined.contains("已原路退回") ||
        combined.contains("退款完成")
    val hasStrongExpenseHeader = combined.contains("支付成功") ||
        combined.contains("付款成功") ||
        combined.contains("下单成功") ||
        combined.contains("扣款成功") ||
        combined.contains("买家已付款") ||
        combined.contains("交易成功") ||
        combined.contains("成功付款")

    if (requireStrongHeader) {
        // Guard against product listing, message center, chat feed, or order-list tabs.
        if (AccessibilityReceiptScreenGuard.isNonReceiptListOrChatScreen(
                bodyLines = event.text.lines(),
                title = event.title,
                packageName = event.packageName
            )
        ) return null
        if (!hasStrongRefundHeader && !hasStrongExpenseHeader) return null
    }

    val type = when {
        hasStrongRefundHeader || (!requireStrongHeader && combined.contains("已退款")) ->
            TransactionType.REFUND
        hasStrongExpenseHeader ||
            (!requireStrongHeader && (
                combined.contains("实付") ||
                    combined.contains("已支付") ||
                    combined.contains("已付款") ||
                    combined.contains("消费")
                )) ->
            TransactionType.EXPENSE
        else -> return null
    }

    if (MoneyTextExtractor.isExplicitZeroAmountPayment(combined)) return null

    val money = if (requireStrongHeader) {
        if (type == TransactionType.REFUND) {
            MoneyTextExtractor.extractStrictRefundCnyMoney(event.text) ?: return null
        } else {
            MoneyTextExtractor.extractStrictExpenseCnyMoney(event.text) ?: return null
        }
    } else if (type == TransactionType.REFUND) {
        MoneyTextExtractor.extractRefundCnyMoney(combined) ?: return null
    } else {
        MoneyTextExtractor.extractPrimaryCnyMoney(combined) ?: return null
    }
    if (money.amountMinor <= 0L) return null
    val defaultMerchant = defaultEcommerceMerchant(event.packageName, sourceChannel)

    // On ecommerce Accessibility screens, NEVER blind-scan the first arbitrary non-noise line
    // (avoids grabbing logistics messages like "您的商品已存放至菜鸟驿站代收点").
    val extractedMerchant = RuleExtractHelpers.extractLabeledMerchant(combined)
        ?: Regex("【([^】]{2,28})】").find(event.text)?.groupValues?.get(1)
        ?: Regex("您在([^\\s，,。下单]{2,28})(?:下单|购买|消费)").find(combined)?.groupValues?.get(1)
        ?: defaultMerchant

    val normalized = MerchantNormalizer.normalize(extractedMerchant).ifEmpty { defaultMerchant }
    val tradeNo = RuleExtractHelpers.extractTradeNo(combined)

    return ParsedTransactionCandidate(
        type = type,
        originalAmountMinor = money.amountMinor,
        originalCurrency = money.currency,
        merchantRaw = extractedMerchant,
        merchantNormalized = normalized,
        accountHint = RuleExtractHelpers.extractPayMethod(combined),
        sourceChannel = sourceChannel,
        captureChannel = event.channel,
        externalTradeNamespace = if (tradeNo != null) sourceChannel.name else null,
        externalTradeNo = tradeNo,
        sourceInstanceKey = event.sourceInstanceKey,
        occurredAtEpochMs = event.occurredAtEpochMs,
        matchedRuleId = "${baseRuleId}_${sourceChannel.name.lowercase()}"
    )
}

class EcommerceAccessibilityRule : CaptureRule {
    override val ruleId: String = "ecommerce_accessibility_v1"
    override val priority: Int = 13

    override fun supports(event: RawCaptureEvent): Boolean =
        event.channel == CaptureChannel.ACCESSIBILITY && resolveEcommerceChannel(event.packageName) != null

    override fun parse(event: RawCaptureEvent): ParsedTransactionCandidate? =
        parseEcommerceEvent(event, ruleId, requireStrongHeader = true)
}

class EcommerceNotificationRule : CaptureRule {
    override val ruleId: String = "ecommerce_notification_v1"
    override val priority: Int = 30

    override fun supports(event: RawCaptureEvent): Boolean =
        event.channel == CaptureChannel.NOTIFICATION && resolveEcommerceChannel(event.packageName) != null

    override fun parse(event: RawCaptureEvent): ParsedTransactionCandidate? =
        parseEcommerceEvent(event, ruleId, requireStrongHeader = false)
}
