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

internal object RuleExtractHelpers {
    private val TRADE_NO_REGEX = Regex(
        "(?:交易单号|订单号|订单编号|流水号|商户单号)\\s*[:：]?\\s*([A-Za-z0-9_-]{8,40})"
    )

    private val PAY_METHOD_REGEX = Regex(
        "(?:支付方式|付款方式|扣款账户|扣款方式)\\s*[:：]?\\s*([^\\n，,。；;]{2,28})"
    )

    private val MERCHANT_LABEL_REGEX = Regex(
        "(?:收款方|收款人|收款账户|对方账户|商户全称|商户名称|商户|商品|对方)\\s*[:：]\\s*([^\\n，,。；;¥￥$]{2,40})|(?:付款给|转账给|转给)\\s*[:：]?\\s*([^\\n，,。；;¥￥$]{2,40})"
    )

    fun extractTradeNo(text: String): String? =
        TRADE_NO_REGEX.find(text)?.groupValues?.get(1)?.trim()?.takeIf { it.isNotEmpty() }

    fun extractPayMethod(text: String): String? {
        PAY_METHOD_REGEX.find(text)?.groupValues?.get(1)?.trim()?.takeIf { it.isNotEmpty() }?.let { return it }
        val cardTail = MerchantNormalizer.extractCardLast4(text)
        if (cardTail != null) {
            val bankPrefix = BankNameDictionary.findBankName(text)
            return if (bankPrefix != null) "$bankPrefix($cardTail)" else cardTail
        }
        return when {
            text.contains("零钱通") -> "零钱通"
            text.contains("零钱") -> "微信零钱"
            text.contains("花呗") -> "花呗"
            text.contains("余额宝") -> "余额宝"
            text.contains("支付宝余额") -> "支付宝"
            text.contains("多多支付") -> "多多支付"
            text.contains("多多钱包") -> "多多钱包"
            text.contains("抖音月付") -> "抖音月付"
            text.contains("抖音支付") -> "抖音支付"
            text.contains("美团月付") -> "美团月付"
            text.contains("美团支付") -> "美团支付"
            text.contains("先用后付") -> "先用后付"
            else -> null
        }
    }

    fun extractLabeledMerchant(text: String): String? {
        val m = MERCHANT_LABEL_REGEX.find(text) ?: return null
        return m.groupValues[1].ifEmpty { m.groupValues[2] }.trim().takeIf { it.isNotEmpty() }
    }

    private val COMMON_UI_IGNORE_TOKENS: Set<String> = setOf(
        "支付成功", "付款成功", "收款成功", "退款成功", "交易成功", "到账成功",
        "下单成功", "买家已付款", "扣款成功", "成功付款", "退款已到账", "退款完成", "已原路退回",
        "转账成功", "已转账", "已发起转账", "转账已发起", "等待朋友确认收款", "等待对方确认收款",
        "待朋友收款", "待对方收款", "待对方确认收款", "已转出",
        "红包已发出", "已发出红包", "已发红包", "塞钱成功", "微信红包",
        "已支付", "已付款", "已退款", "已完成", "完成", "确定", "取消", "关闭",
        "返回", "回首页", "回到首页", "返回首页", "回到桌面", "去首页", "再付一笔", "再扫一扫", "继续付款",
        "碰一碰", "支付宝碰一碰", "查看我的订单", "去看看",
        "我知道了", "好的", "开启", "立即开启", "暂不开启", "去开启",
        "立即使用", "去使用", "查看", "查看详情", "查看账单", "账单详情", "订单详情",
        "去查看", "领取", "立即领取", "分享", "评价", "立即评价", "客服", "更多",
        "推荐", "广告", "免密支付", "支付宝", "微信支付", "微信", "商家", "商品",
        "付款方式", "支付方式", "扣款方式", "订单", "账单", "券", "红包", "待使用",
        "零钱", "零钱通", "微信零钱", "余额宝", "支付宝余额", "花呗",
        "转账金额", "转账说明", "对方已收款", "朋友已收款", "确认收款", "提醒对方收款",
        "收款人", "收款账户", "微信转账",
        "交易通知", "服务通知", "物流通知", "系统消息", "官方通知", "全部消息", "历史消息",
        "拍照搜索", "扫一扫", "搜索", "消息", "聊天", "首页", "多多视频", "分类", "个人中心",
        "白色", "黑色", "红色", "蓝色", "绿色", "黄色", "粉色", "紫色", "灰色", "均码", "默认",
        "已发货", "已签收", "去评价", "申请售后", "联系商家", "联系客服", "再来一单",
        "删除订单", "查看物流", "确认收货", "已收货"
    )

    private val UI_NOISE_SUBSTRINGS: List<String> = listOf(
        "支付成功", "付款成功", "收款成功", "退款成功", "交易成功", "到账成功",
        "下单成功", "买家已付款", "扣款成功", "成功付款", "退款已到账", "退款完成", "已原路退回",
        "转账成功", "已转账", "已发起转账", "转账已发起", "等待朋友确认收款", "等待对方确认收款",
        "待朋友收款", "待对方收款", "待对方确认收款", "已转出",
        "红包已发出", "已发出红包", "已发红包", "塞钱成功",
        "转账金额", "转账说明", "对方已收款", "朋友已收款", "确认收款", "提醒对方收款",
        "已支付", "已付款", "已退款", "付款方式", "支付方式", "扣款方式", "扣款账户",
        "交易单号", "订单号", "订单编号", "流水号", "商户单号", "交易时间", "付款时间",
        "免密", "优惠", "折扣", "立减", "红包", "卡券", "代金券", "团购券", "已抵扣",
        "余额", "花呗", "储蓄卡", "信用卡", "借记卡", "银行卡", "自动扣款", "付款给",
        "立即", "前往", "点击", "查看", "详情", "活动", "广告", "推荐", "客服",
        "评价", "领取", "分享", "待使用", "账单", "订单",
        "交易通知", "服务通知", "物流通知", "拍照搜索", "历史消息", "消息列表",
        "回首页", "回到首页", "返回首页", "倒计时"
    )

    private val MONEY_OR_PRICE_LINE_REGEX = Regex("[¥￥$€£₩]|\\d\\s*元")
    private val NON_MERCHANT_NUMERIC_LINE_REGEX = Regex("^[\\d.,:/\\-+\\s年月日时分秒]+$")
    private val STANDALONE_CITY_SHORT_REGEX = Regex(
        "^(?:北京|上海|天津|重庆|广州|深圳|成都|杭州|武汉|西安|南京|苏州|郑州|长沙|沈阳|青岛|宁波|东莞|无锡|佛山|合肥|福州|厦门|济南|哈尔滨|长春|大连|昆明|贵阳|南宁|南昌|太原|石家庄|兰州|海口|乌鲁木齐|呼和浩特|银川|西宁|拉萨|珠海|常州|温州|泉州|嘉兴|徐州|烟台|惠州)$"
    )

    fun extractSafeReceiptMerchant(text: String): String? {
        return text.lines()
            .map { it.trim() }
            .firstOrNull { line ->
                line.length in 2..36 &&
                    line !in COMMON_UI_IGNORE_TOKENS &&
                    !STANDALONE_CITY_SHORT_REGEX.matches(line) &&
                    !MONEY_OR_PRICE_LINE_REGEX.containsMatchIn(line) &&
                    !NON_MERCHANT_NUMERIC_LINE_REGEX.matches(line) &&
                    UI_NOISE_SUBSTRINGS.none { line.contains(it) }
            }
    }
}

class WeChatAccessibilityRule : CaptureRule {
    override val ruleId: String = "wechat_accessibility_v1"
    override val priority: Int = 10

    override fun supports(event: RawCaptureEvent): Boolean =
        event.channel == CaptureChannel.ACCESSIBILITY && event.packageName == SupportedPackages.WECHAT

    override fun parse(event: RawCaptureEvent): ParsedTransactionCandidate? {
        val combined = "${event.title}\n${event.text}"
        val type = when {
            combined.contains("退款成功") || combined.contains("已退回") -> TransactionType.REFUND
            combined.contains("收款成功") || combined.contains("已收钱") -> TransactionType.INCOME
            combined.contains("支付成功") || combined.contains("付款成功") ||
                combined.contains("转账成功") || combined.contains("已发起转账") ||
                combined.contains("转账已发起") || combined.contains("已转账") ||
                combined.contains("等待朋友确认收款") || combined.contains("等待对方确认收款") ||
                combined.contains("待朋友收款") || combined.contains("待对方收款") ||
                combined.contains("待对方确认收款") || combined.contains("已转出") ||
                combined.contains("红包已发出") || combined.contains("已发出红包") ||
                combined.contains("已发红包") || combined.contains("塞钱成功") ||
                combined.contains("交易成功") ||
                Regex("你?已向[^\\s，,。]{1,20}(?:发起)?转账").containsMatchIn(combined) -> TransactionType.EXPENSE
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
            ?: Regex("你?已(?:成功)?向([^\\s，,。转账付款发起]{1,24})(?:发起)?转账").find(combined)?.groupValues?.get(1)
            ?: RuleExtractHelpers.extractSafeReceiptMerchant(event.text)
            ?: if (combined.contains("红包")) "微信红包" else "微信支付"
        val normalized = MerchantNormalizer.normalize(rawMerchant).ifEmpty { "微信支付" }
        val tradeNo = RuleExtractHelpers.extractTradeNo(combined)

        return ParsedTransactionCandidate(
            type = type,
            originalAmountMinor = money.amountMinor,
            originalCurrency = money.currency,
            bankConfirmedBaseMinor = bankConfirmedCny,
            merchantRaw = rawMerchant,
            merchantNormalized = normalized,
            accountHint = RuleExtractHelpers.extractPayMethod(combined) ?: "微信零钱",
            sourceChannel = SourceChannel.WECHAT_PAY,
            captureChannel = event.channel,
            externalTradeNamespace = if (tradeNo != null) SourceChannel.WECHAT_PAY.name else null,
            externalTradeNo = tradeNo,
            sourceInstanceKey = event.sourceInstanceKey,
            occurredAtEpochMs = event.occurredAtEpochMs,
            matchedRuleId = ruleId
        )
    }
}

class WeChatNotificationRule : CaptureRule {
    override val ruleId: String = "wechat_notification_v1"
    override val priority: Int = 20

    private val OFFICIAL_WECHAT_PAY_CUE = Regex(
        "微信支付|微信收款助手|微信支付凭证|微信转账凭证|微信红包凭证|已支付|付款成功|支付成功|收款到账|二维码收款|已收款|退款成功|原路退回|已退回|转账成功|已发起转账|转账已发起|已转账|等待朋友确认收款|等待对方确认收款|待朋友收款|待对方收款|待对方确认收款|已转出|红包已发出|已发出红包|已发红包|塞钱成功|你已向[^\\n，,。]{1,20}(?:发起)?转账"
    )

    override fun supports(event: RawCaptureEvent): Boolean =
        event.channel == CaptureChannel.NOTIFICATION && event.packageName == SupportedPackages.WECHAT

    override fun parse(event: RawCaptureEvent): ParsedTransactionCandidate? {
        // Defer official bank/credit-card account notifications inside WeChat to BankAndForeignRules
        if (BankNameDictionary.isWeChatBankOfficialNotification(event)) {
            return null
        }
        val combined = "${event.title}\n${event.text}"
        // Guard against ordinary WeChat friend chat messages that happen to mention yuan amounts
        if (!OFFICIAL_WECHAT_PAY_CUE.containsMatchIn(combined)) {
            return null
        }

        val type = when {
            combined.contains("退款") || combined.contains("原路退回") || combined.contains("已退回") ->
                TransactionType.REFUND
            combined.contains("收款到账") || combined.contains("二维码收款") ||
                combined.contains("已收款") || combined.contains("收款成功") ->
                TransactionType.INCOME
            combined.contains("微信支付凭证") || combined.contains("微信转账凭证") ||
                combined.contains("微信红包凭证") ||
                combined.contains("已支付") || combined.contains("付款成功") ||
                combined.contains("支付成功") || combined.contains("扣款") ||
                combined.contains("付款") || combined.contains("转账成功") ||
                combined.contains("已发起转账") || combined.contains("转账已发起") ||
                combined.contains("已转账") || combined.contains("已转出") ||
                combined.contains("等待朋友确认收款") || combined.contains("等待对方确认收款") ||
                combined.contains("待朋友收款") || combined.contains("待对方收款") ||
                combined.contains("待对方确认收款") ||
                combined.contains("红包已发出") || combined.contains("已发出红包") ||
                combined.contains("已发红包") || combined.contains("塞钱成功") ||
                Regex("你?已(?:成功)?向[^\\s，,。]{1,20}(?:发起)?转账").containsMatchIn(combined) ||
                (combined.contains("微信支付") && (combined.contains("转账") || combined.contains("红包"))) ->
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
            ?: Regex("你?已(?:成功)?向([^\\s，,。转账付款发起]{1,24})(?:发起)?转账").find(combined)?.groupValues?.get(1)
            ?: Regex("(?:付款给|向)\\s*([^\\s，,。¥￥]{2,30})").find(combined)?.groupValues?.get(1)
            ?: if (combined.contains("红包")) "微信红包" else "微信支付"
        val normalized = MerchantNormalizer.normalize(rawMerchant).ifEmpty { "微信支付" }
        val tradeNo = RuleExtractHelpers.extractTradeNo(combined)

        return ParsedTransactionCandidate(
            type = type,
            originalAmountMinor = money.amountMinor,
            originalCurrency = money.currency,
            bankConfirmedBaseMinor = bankConfirmedCny,
            merchantRaw = rawMerchant,
            merchantNormalized = normalized,
            accountHint = RuleExtractHelpers.extractPayMethod(combined) ?: "微信零钱",
            sourceChannel = SourceChannel.WECHAT_PAY,
            captureChannel = event.channel,
            externalTradeNamespace = if (tradeNo != null) SourceChannel.WECHAT_PAY.name else null,
            externalTradeNo = tradeNo,
            sourceInstanceKey = event.sourceInstanceKey,
            occurredAtEpochMs = event.occurredAtEpochMs,
            matchedRuleId = ruleId
        )
    }
}
