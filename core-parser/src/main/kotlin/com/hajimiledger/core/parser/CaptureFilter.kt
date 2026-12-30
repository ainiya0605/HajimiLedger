package com.hajimiledger.core.parser

/**
 * Negative keyword & whitelist gatekeeper preventing OTPs, failed payments, reminders,
 * and pure promotional notifications from ever entering ledger rules (SPEC.md §4.2).
 */
object CaptureFilter {

    private val HARD_BLOCK_KEYWORDS: List<String> = listOf(
        "验证码",
        "动态码",
        "校验码",
        "动态密码",
        "安全码",
        "verification code",
        "security code",
        "passcode",
        "支付失败",
        "付款失败",
        "扣款失败",
        "交易失败",
        "余额不足",
        "交易关闭",
        "订单已取消",
        "支付已取消",
        "待支付",
        "待付款",
        "去支付",
        "尚未支付",
        "转账处理中",
        "转账待确认",
        "转账待审核",
        "汇款处理中",
        "汇款待确认",
        "汇款待审核",
        "即将到期",
        "还款提醒",
        "账单已出",
        "出账通知",
        "登录提醒",
        "异地登录",
        "登录确认",
        "拼单中",
        "邀请好友",
        "payment failed",
        "transaction failed",
        "charge failed",
        "purchase failed",
        "insufficient funds",
        "not enough balance",
        "pending payment",
        "awaiting payment",
        "statement ready"
    )

    private val HARD_BLOCK_WORD_REGEXES: List<Regex> = listOf(
        Regex("\\botp\\b", RegexOption.IGNORE_CASE),
        Regex("\\bdeclined\\b", RegexOption.IGNORE_CASE),
        Regex("\\bfailed\\b", RegexOption.IGNORE_CASE),
        Regex("\\brejected\\b", RegexOption.IGNORE_CASE),
        Regex("\\bunsuccessful\\b", RegexOption.IGNORE_CASE),
        Regex("\\bcancelled\\b", RegexOption.IGNORE_CASE),
        Regex("\\bcanceled\\b", RegexOption.IGNORE_CASE)
    )

    private val NON_TERMINAL_REFUND_KEYWORDS: List<String> = listOf(
        "退款受理中",
        "退款处理中",
        "退款审核中",
        "退款申请中",
        "退款申请已提交",
        "已申请退款",
        "待商家处理退款",
        "等待商家处理",
        "退货申请中",
        "售后处理中",
        "refund pending",
        "refund processing"
    )

    private val TERMINAL_REFUND_KEYWORDS: List<String> = listOf(
        "退款成功",
        "退款已到账",
        "退款完成",
        "已原路退回",
        "已退款",
        "原路退回",
        "refunded",
        "refund completed"
    )

    /**
     * Promo terms that must block pure marketing pushes, while NOT blocking real payment receipts
     * that mention a discount/coupon alongside a confirmed payment (e.g. "优惠券抵扣5元，实付¥23.50").
     */
    private val SOFT_PROMO_KEYWORDS: List<String> = listOf(
        "优惠券",
        "立减金",
        "满减",
        "红包待领取",
        "领券",
        "广告",
        "限时特惠",
        "提醒您"
    )

    private val COMPLETED_ACTION_KEYWORDS: List<String> = listOf(
        "支付成功",
        "付款成功",
        "交易成功",
        "下单成功",
        "扣款成功",
        "买家已付款",
        "转账成功",
        "已转账",
        "已发起转账",
        "转账已发起",
        "等待朋友确认收款",
        "等待对方确认收款",
        "待朋友收款",
        "待对方收款",
        "待对方确认收款",
        "已转给",
        "已转出",
        "红包已发出",
        "已发出红包",
        "已发红包",
        "塞钱成功",
        "微信支付凭证",
        "成功付款",
        "已付款",
        "已支付",
        "实付",
        "实际支付",
        "消费",
        "扣款",
        "支出",
        "转出",
        "收款",
        "到账",
        "入账",
        "退款",
        "退回",
        "退货",
        "charged",
        "spent",
        "purchase",
        "refund"
    )

    /**
     * Returns null if event passes the filter, or a non-empty rejection reason string if blocked.
     */
    fun checkRejectionReason(event: RawCaptureEvent): String? {
        if (!SupportedPackages.isAllowed(event.channel, event.packageName)) {
            return "UNSUPPORTED_PACKAGE:${event.packageName}"
        }
        val combined = "${event.title}\n${event.text}"
        if (combined.isBlank()) {
            return "EMPTY_CONTENT"
        }
        val lower = combined.lowercase()

        for (keyword in HARD_BLOCK_KEYWORDS) {
            if (lower.contains(keyword)) {
                return "HARD_BLOCK_KEYWORD:$keyword"
            }
        }
        for (regex in HARD_BLOCK_WORD_REGEXES) {
            val match = regex.find(lower)
            if (match != null) {
                return "HARD_BLOCK_KEYWORD:${match.value}"
            }
        }

        val hitPendingRefund = NON_TERMINAL_REFUND_KEYWORDS.firstOrNull { lower.contains(it) }
        if (hitPendingRefund != null && TERMINAL_REFUND_KEYWORDS.none { lower.contains(it) }) {
            return "NON_TERMINAL_REFUND:$hitPendingRefund"
        }

        val hitPromo = SOFT_PROMO_KEYWORDS.firstOrNull { lower.contains(it) }
        if (hitPromo != null) {
            val hasCompletedPayment = COMPLETED_ACTION_KEYWORDS.any { lower.contains(it) }
            if (!hasCompletedPayment) {
                return "PROMO_OR_REMINDER:$hitPromo"
            }
        }

        // Zero-yuan voucher redemptions / free receipts must never fall back to stale or coupon amounts
        if (MoneyTextExtractor.isExplicitZeroAmountPayment(combined)) {
            return "ZERO_AMOUNT_PAYMENT"
        }

        return null
    }
}
