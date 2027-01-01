package com.hajimiledger.core.parser.rules

import com.hajimiledger.core.model.CaptureChannel
import com.hajimiledger.core.model.CurrencySpec
import com.hajimiledger.core.model.SourceChannel
import com.hajimiledger.core.model.TransactionType
import com.hajimiledger.core.parser.CaptureRule
import com.hajimiledger.core.parser.MerchantNormalizer
import com.hajimiledger.core.parser.MoneyTextExtractor
import com.hajimiledger.core.parser.ParsedTransactionCandidate
import com.hajimiledger.core.parser.RawCaptureEvent
import com.hajimiledger.core.parser.SupportedPackages
import java.math.BigDecimal
import java.math.RoundingMode
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter

/**
 * Detects Alipay incoming transfer notifications that omit the amount
 * (e.g. title="你收到1笔转账", text="江海 已成功向你转了1笔钱，立即查看>>").
 */
object AlipayIncomingTransferNotice {
    private val INCOMING_TITLE_OR_BODY_REGEX = Regex(
        "你收到\\d+笔转账|已成功向你转了\\d+笔钱|向你转账"
    )
    private val SENDER_REGEX = Regex(
        "^\\s*([^\\s，,。]{1,24})\\s+已成功向你转了\\d+笔钱"
    )

    fun extractSenderIfNoAmount(event: RawCaptureEvent): String? {
        if (event.channel != CaptureChannel.NOTIFICATION || event.packageName != SupportedPackages.ALIPAY) {
            return null
        }
        val combined = "${event.title}\n${event.text}"
        if (!INCOMING_TITLE_OR_BODY_REGEX.containsMatchIn(combined)) return null
        // If an amount is already present, let AlipayNotificationRule auto-book it instead.
        if (MoneyTextExtractor.extractForeignMoney(combined) != null ||
            MoneyTextExtractor.extractPrimaryCnyMoney(combined) != null
        ) {
            return null
        }
        return SENDER_REGEX.find(event.text)?.groupValues?.get(1)?.trim()?.takeIf { it.isNotEmpty() } ?: ""
    }
}

class AlipayAccessibilityRule : CaptureRule {
    override val ruleId: String = "alipay_accessibility_v1"
    override val priority: Int = 11

    override fun supports(event: RawCaptureEvent): Boolean =
        event.channel == CaptureChannel.ACCESSIBILITY && event.packageName == SupportedPackages.ALIPAY

    override fun parse(event: RawCaptureEvent): ParsedTransactionCandidate? {
        // Block Alipay personal chat screens (e.g. PersonalChatMsgActivity_ showing historical
        // transfer bubbles like "转账成功，马上通知TA"). Note that TYPE_WINDOW_CONTENT_CHANGED
        // may report title/windowHint as FrameLayout, so check in-page chat markers too.
        val windowMeta = "${event.title} ${event.windowHint.orEmpty()}"
        val text = event.text
        val isPersonalChatScreen = windowMeta.contains("PersonalChatMsgActivity") ||
            text.contains("马上通知TA") ||
            text.contains("加为好友，转账、聊天更方便") ||
            (text.contains("资金往来记录") && text.contains("聊天设置"))
        if (isPersonalChatScreen) {
            return null
        }

        // Handle Alipay bill-detail incoming transfers (e.g. "江海\n+32.40\n交易成功\n创建时间\n...")
        // where the amount is signed "+" without a ¥/元 suffix.
        parseAlipayBillDetailIncome(event)?.let { return it }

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
            ?: extractNextLineLabeledRecipient(event.text)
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

private val SIGNED_PLUS_AMOUNT_LINE_REGEX = Regex("^\\+\\s*(\\d{1,3}(?:,\\d{3})*|\\d+)(?:\\.(\\d{1,2}))?$")
private val BILL_DATE_TIME_REGEX = Regex("(\\d{4}-\\d{2}-\\d{2}\\s+\\d{2}:\\d{2}:\\d{2})")
private val BILL_DATE_TIME_FMT = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss")

private fun parseAlipayBillDetailIncome(event: RawCaptureEvent): ParsedTransactionCandidate? {
    val lines = event.text.lines().map { it.trim() }.filter { it.isNotEmpty() }
    if (lines.size < 4) return null
    val text = event.text
    val isBillDetail = text.contains("交易成功") &&
        (text.contains("收款方式") || text.contains("对方账户")) &&
        (text.contains("创建时间") || text.contains("账单管理") || text.contains("账单分类"))
    if (!isBillDetail) return null

    val amountIdx = lines.indexOfFirst { SIGNED_PLUS_AMOUNT_LINE_REGEX.matches(it) }
    if (amountIdx < 0) return null
    val amountLine = lines[amountIdx].removePrefix("+").replace(",", "").trim()
    val amountMinor = runCatching {
        BigDecimal(amountLine).setScale(2, RoundingMode.HALF_UP).movePointRight(2).longValueExact()
    }.getOrNull() ?: return null
    if (amountMinor <= 0L) return null

    val senderBeforeAmount = lines.getOrNull(amountIdx - 1)
        ?.takeIf { it.length in 1..30 && it != "交易成功" && !it.startsWith("+") && !it.startsWith("-") }
    val senderFromCounterparty = lines.indexOfFirst { it == "对方账户" || it == "付款方" }
        .takeIf { it >= 0 }
        ?.let { idx -> lines.getOrNull(idx + 1) }
        ?.substringBefore(' ')
        ?.trim()
        ?.takeIf { it.isNotEmpty() }
    val rawMerchant = senderBeforeAmount ?: senderFromCounterparty ?: "支付宝"
    val normalized = MerchantNormalizer.normalize(rawMerchant).ifEmpty { "支付宝" }

    val parsedTimestamp = lines.indexOfFirst { it == "创建时间" || it == "支付时间" || it == "付款时间" }
        .takeIf { it >= 0 }
        ?.let { idx -> lines.getOrNull(idx + 1) }
        ?.let { BILL_DATE_TIME_REGEX.find(it)?.groupValues?.get(1) }
        ?.let { dt ->
            runCatching {
                LocalDateTime.parse(dt, BILL_DATE_TIME_FMT).atZone(ZoneId.systemDefault()).toInstant().toEpochMilli()
            }.getOrNull()
        }
    val occurredAt = parsedTimestamp ?: event.occurredAtEpochMs
    val tradeNo = RuleExtractHelpers.extractTradeNo(text)
    val instanceKey = if (parsedTimestamp != null) {
        "ali_bill_in:$parsedTimestamp#$amountMinor#$normalized"
    } else {
        event.sourceInstanceKey
    }

    return ParsedTransactionCandidate(
        type = TransactionType.INCOME,
        originalAmountMinor = amountMinor,
        originalCurrency = CurrencySpec.CNY,
        bankConfirmedBaseMinor = null,
        merchantRaw = rawMerchant,
        merchantNormalized = normalized,
        accountHint = "支付宝",
        sourceChannel = SourceChannel.ALIPAY,
        captureChannel = event.channel,
        externalTradeNamespace = if (tradeNo != null) SourceChannel.ALIPAY.name else null,
        externalTradeNo = tradeNo,
        sourceInstanceKey = instanceKey,
        occurredAtEpochMs = occurredAt,
        matchedRuleId = "alipay_bill_detail_income_v1"
    )
}

private fun extractNextLineLabeledRecipient(text: String): String? {
    val lines = text.lines().map { it.trim() }.filter { it.isNotEmpty() }
    for (i in 0 until lines.size - 1) {
        if (lines[i] == "收款方" || lines[i] == "收款人") {
            val candidate = lines[i + 1]
            if (candidate.length in 2..36 && candidate != "完成" && candidate != "回首页" && !candidate.startsWith("付款")) {
                return candidate
            }
        }
    }
    return null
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
