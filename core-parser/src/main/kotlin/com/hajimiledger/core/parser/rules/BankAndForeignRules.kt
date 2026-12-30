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

internal object BankNameDictionary {
    private val BANKS: List<String> = listOf(
        "招商银行", "招行", "掌上生活",
        "中国工商银行", "工商银行", "工行", "工银e生活",
        "中国农业银行", "农业银行", "农行",
        "中国银行", "中行", "缤纷生活",
        "中国建设银行", "建设银行", "建行",
        "交通银行", "交行", "买单吧",
        "邮储银行", "邮政储蓄银行",
        "中信银行", "动卡空间",
        "浦发银行", "浦大喜奔",
        "广发银行", "发现精彩",
        "平安银行", "平安口袋银行",
        "兴业银行", "兴业生活",
        "民生银行", "全民生活",
        "光大银行", "阳光惠生活",
        "华夏银行", "北京银行", "上海银行",
        "宁波银行", "南京银行", "微众银行", "网商银行"
    )

    private val GROUP_COUNT_SUFFIX = Regex("[（(]\\d+[）)]$")
    private val NON_OFFICIAL_TITLE_CUE = Regex("群|经理|顾问|专员|同事|老师|朋友|老板|家族|交流|讨论|互助|拼单")
    private val OFFICIAL_BANK_TITLE_SUFFIX = Regex(
        "^(?:中国)?(?:招商|工商|农业|中国|建设|交通|邮储|邮政储蓄|中信|浦发|广发|平安|兴业|民生|光大|华夏|北京|上海|宁波|南京|微众|网商)银行(?:信用卡|信用卡中心|微银行|客户服务|个人银行|手机银行|金融|生活|卡中心|动账提醒|电子银行)?$"
    )
    private val EXACT_OFFICIAL_CARD_TITLES: Set<String> = setOf(
        "掌上生活", "工银e生活", "缤纷生活", "买单吧", "动卡空间",
        "浦大喜奔", "发现精彩", "平安口袋银行", "兴业生活", "全民生活", "阳光惠生活"
    )
    private val BANK_ALERT_TEMPLATE_CUE = Regex(
        "尾号\\s*\\d{4}|(?:账户|账号|卡号)\\s*\\*?\\d{4}|交易提醒|动账提醒|消费提醒|账户变动|入账提醒|支出提醒|刷卡提醒|交易金额|记账金额"
    )
    private val CASUAL_CHAT_CUE = Regex("^(?:我|你|他|她|咱|大家).{0,8}(?:刚|今天|昨天|明天|帮我|请)")
    private val ALLOWED_ALERT_PREFIX = Regex(
        "^(?:【[^】]{2,16}】)?(?:交易提醒|动账提醒|消费提醒|账户变动提醒|账户变动|信用卡交易提醒|入账提醒|支出提醒|通知|提醒|金额|交易金额)\\s*[:：]"
    )
    private val CHAT_SENDER_PREFIX = Regex("^[^\\n:：]{1,16}[:：]")

    fun findBankName(text: String): String? = BANKS.firstOrNull { text.contains(it) }

    /**
     * Identifies free bank/credit-card official account notifications pushed inside WeChat
     * (useful when paid bank SMS is disabled or for PC web credit card payments).
     * Hardened against false positives from ordinary WeChat private/group chats:
     * 1) Title must strictly match an official bank/credit-card account pattern (no personal/group suffixes).
     * 2) Body must not look like a group-chat `Sender: message` line or casual first-person chat.
     * 3) Body must contain strict card-tail (`尾号xxxx` / `账户xxxx`) or formal bank alert template markers.
     */
    fun isWeChatBankOfficialNotification(event: RawCaptureEvent): Boolean {
        if (event.channel != CaptureChannel.NOTIFICATION || event.packageName != SupportedPackages.WECHAT) {
            return false
        }
        val title = event.title.trim()
        if (title.isEmpty()) return false
        if (title.contains("微信支付") || title.contains("收款助手") || title.contains("微信团队")) {
            return false
        }
        if (GROUP_COUNT_SUFFIX.containsMatchIn(title) || NON_OFFICIAL_TITLE_CUE.containsMatchIn(title)) {
            return false
        }
        val titleLooksOfficial = title in EXACT_OFFICIAL_CARD_TITLES ||
            OFFICIAL_BANK_TITLE_SUFFIX.matches(title)
        if (!titleLooksOfficial) return false

        val body = event.text.trim()
        if (body.isEmpty()) return false
        if (CASUAL_CHAT_CUE.containsMatchIn(body)) return false
        if (CHAT_SENDER_PREFIX.containsMatchIn(body) && !ALLOWED_ALERT_PREFIX.containsMatchIn(body)) {
            return false
        }
        return BANK_ALERT_TEMPLATE_CUE.containsMatchIn(body)
    }
}

/**
 * Priority P2 rule for foreign-currency & AI subscription charges (USD/EUR/JPY/HKD/GBP/SGD/KRW)
 * arriving via Bank SMS or Bank App notifications.
 */
class ForeignCurrencyBankRule : CaptureRule {
    override val ruleId: String = "foreign_currency_bank_v1"
    override val priority: Int = 40

    private val REFUND_CUE = Regex("退款|退货|退回|撤销|冲正|refund|reversal", RegexOption.IGNORE_CASE)
    private val INCOME_CUE = Regex("入账收入|收款|汇入|转入|credit\\s+received", RegexOption.IGNORE_CASE)
    private val EXPENSE_CUE = Regex(
        "消费|支出|扣款|刷卡|支付|付款|境外|预授权|网上支付|代扣|charged|spent|purchase|billed|debited",
        RegexOption.IGNORE_CASE
    )

    private val MERCHANT_AT_REGEX = Regex(
        "(?:商户|于|在|\\bat\\b)\\s*[:：]?\\s*([A-Za-z0-9][A-Za-z0-9 .*_/-]{2,42})",
        RegexOption.IGNORE_CASE
    )

    override fun supports(event: RawCaptureEvent): Boolean {
        if (event.channel != CaptureChannel.NOTIFICATION) return false
        return event.packageName in SupportedPackages.SMS_PACKAGES ||
            event.packageName in SupportedPackages.BANK_APP_PACKAGES ||
            BankNameDictionary.isWeChatBankOfficialNotification(event)
    }

    override fun parse(event: RawCaptureEvent): ParsedTransactionCandidate? {
        val combined = "${event.title}\n${event.text}"
        val foreignMoney = MoneyTextExtractor.extractForeignMoney(combined) ?: return null

        val type = when {
            REFUND_CUE.containsMatchIn(combined) -> TransactionType.REFUND
            EXPENSE_CUE.containsMatchIn(combined) -> TransactionType.EXPENSE
            INCOME_CUE.containsMatchIn(combined) -> TransactionType.INCOME
            else -> return null
        }

        val bankConfirmedCny = MoneyTextExtractor.extractBankConfirmedCnyMinor(combined)
        val explicitAccountCharge = MoneyTextExtractor.extractExplicitAccountCharge(combined)
            ?.takeIf { it.currency != foreignMoney.currency && it.currency.code != "CNY" }

        val rawMerchant = extractOverseasMerchant(combined)
        val normalized = MerchantNormalizer.normalize(rawMerchant).ifEmpty { "境外消费" }
        val cardTail = MerchantNormalizer.extractCardLast4(combined)
        val bankName = BankNameDictionary.findBankName(combined)
        val accountHint = buildAccountHint(bankName, cardTail)
        val tradeNo = RuleExtractHelpers.extractTradeNo(combined)

        return ParsedTransactionCandidate(
            type = type,
            originalAmountMinor = foreignMoney.amountMinor,
            originalCurrency = foreignMoney.currency,
            bankConfirmedBaseMinor = bankConfirmedCny,
            accountCurrencyConfirmedMinor = explicitAccountCharge?.amountMinor,
            accountCurrencyCode = explicitAccountCharge?.currency?.code,
            merchantRaw = rawMerchant,
            merchantNormalized = normalized,
            accountHint = accountHint,
            sourceChannel = SourceChannel.FOREIGN_CARD,
            captureChannel = event.channel,
            externalTradeNamespace = if (tradeNo != null) SourceChannel.FOREIGN_CARD.name else null,
            externalTradeNo = tradeNo,
            sourceInstanceKey = event.sourceInstanceKey,
            occurredAtEpochMs = event.occurredAtEpochMs,
            matchedRuleId = ruleId
        )
    }

    private fun extractOverseasMerchant(text: String): String {
        // First check if a well-known overseas/AI descriptor appears anywhere in the notification
        val normalizedWhole = MerchantNormalizer.normalize(text)
        if (normalizedWhole != text.trim() && normalizedWhole.length <= 32) {
            return normalizedWhole
        }
        RuleExtractHelpers.extractLabeledMerchant(text)?.let { return it }
        MERCHANT_AT_REGEX.find(text)?.groupValues?.get(1)?.trim()?.takeIf { it.length >= 2 }?.let { return it }
        return "境外消费"
    }

    private fun buildAccountHint(bankName: String?, cardTail: String?): String? = when {
        bankName != null && cardTail != null -> "$bankName($cardTail)"
        cardTail != null -> cardTail
        bankName != null -> bankName
        else -> null
    }
}

/**
 * Priority P2 rule for domestic Chinese bank SMS & App CNY transaction notifications.
 */
class DomesticBankRule : CaptureRule {
    override val ruleId: String = "domestic_bank_v1"
    override val priority: Int = 50

    private val REFUND_CUE = Regex("退款|退货|退回|冲正|撤销")
    private val INCOME_CUE = Regex("收入|入账|到账|转入|存入|代发工资|工资|结息|收款|向您?转账|收到.{0,12}转账")
    private val EXPENSE_CUE = Regex(
        "支出|消费|扣款|转出|支取|刷卡|快捷支付|网上支付|代扣|付款|支付|转账成功|已转账|转账支出|转账支取|转账扣款|汇款成功|已汇款|汇出|跨行转出|网银转出|向(?!您|你)[^\\s，,。]{1,20}转账"
    )
    private val PENDING_TRANSFER_CUE = Regex("(?:转账|汇款).{0,16}(?:处理中|待确认|待审核|受理中|提交成功)|(?:处理中|待确认|待审核).{0,12}(?:转账|汇款)")

    private val SUMMARY_MERCHANT_REGEX = Regex(
        "(?:摘要|商户|交易商户|对方|附言|在)\\s*[:：]?\\s*([^\\n，,。；;()（）]{2,28})"
    )

    override fun supports(event: RawCaptureEvent): Boolean {
        if (event.channel != CaptureChannel.NOTIFICATION) return false
        return event.packageName in SupportedPackages.SMS_PACKAGES ||
            event.packageName in SupportedPackages.BANK_APP_PACKAGES ||
            BankNameDictionary.isWeChatBankOfficialNotification(event)
    }

    override fun parse(event: RawCaptureEvent): ParsedTransactionCandidate? {
        val combined = "${event.title}\n${event.text}"
        val bankName = BankNameDictionary.findBankName(combined)
        val cardTail = MerchantNormalizer.extractCardLast4(combined)
        val isBankAppOrWeChatBank = event.packageName in SupportedPackages.BANK_APP_PACKAGES ||
            BankNameDictionary.isWeChatBankOfficialNotification(event)

        // For SMS notifications, require bank name or card-tail cue so non-bank SMS texts are ignored
        if (!isBankAppOrWeChatBank && bankName == null && cardTail == null) {
            return null
        }

        if (PENDING_TRANSFER_CUE.containsMatchIn(combined)) {
            return null
        }
        val incomingTransferToSelf = Regex("向您?转账|收到.{0,12}转账").containsMatchIn(combined)
        val type = when {
            REFUND_CUE.containsMatchIn(combined) -> TransactionType.REFUND
            incomingTransferToSelf -> TransactionType.INCOME
            EXPENSE_CUE.containsMatchIn(combined) -> TransactionType.EXPENSE
            INCOME_CUE.containsMatchIn(combined) -> TransactionType.INCOME
            else -> return null
        }

        val money = MoneyTextExtractor.extractPrimaryCnyMoney(combined) ?: return null
        if (money.amountMinor <= 0L) return null
        val rawMerchant = extractDomesticMerchant(combined)
        val normalized = MerchantNormalizer.normalize(rawMerchant).ifEmpty { bankName ?: "银行交易" }
        val accountHint = when {
            bankName != null && cardTail != null -> "$bankName($cardTail)"
            cardTail != null -> cardTail
            bankName != null -> bankName
            else -> null
        }
        // Business-origin channel: bank push notifications (native Bank App or official WeChat bank account)
        // map to BANK_APP so they stay distinct from WECHAT_PAY and participate in L3 cross-channel enrichment.
        val sourceChannel = if (isBankAppOrWeChatBank) SourceChannel.BANK_APP else SourceChannel.BANK_SMS
        val tradeNo = RuleExtractHelpers.extractTradeNo(combined)

        return ParsedTransactionCandidate(
            type = type,
            originalAmountMinor = money.amountMinor,
            originalCurrency = money.currency,
            merchantRaw = rawMerchant,
            merchantNormalized = normalized,
            accountHint = accountHint,
            sourceChannel = sourceChannel,
            captureChannel = event.channel,
            externalTradeNamespace = if (tradeNo != null) sourceChannel.name else null,
            externalTradeNo = tradeNo,
            sourceInstanceKey = event.sourceInstanceKey,
            occurredAtEpochMs = event.occurredAtEpochMs,
            matchedRuleId = ruleId
        )
    }

    private fun extractDomesticMerchant(text: String): String {
        val channelMerchant = when {
            text.contains("财付通") -> "财付通"
            text.contains("支付宝") -> "支付宝"
            text.contains("美团") -> "美团"
            text.contains("京东") -> "京东"
            text.contains("拼多多") -> "拼多多"
            text.contains("抖音") -> "抖音"
            else -> null
        }
        SUMMARY_MERCHANT_REGEX.find(text)?.groupValues?.get(1)?.trim()?.let { candidate ->
            if (!candidate.contains("余额") && !candidate.matches(Regex("^[\\d.,]+元?$"))) {
                return candidate
            }
        }
        return channelMerchant ?: "银行交易"
    }
}
