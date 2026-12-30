package com.hajimiledger.core.parser.rules

import com.hajimiledger.core.parser.SupportedPackages

/**
 * Single source of truth used by both AccessibilityNodeTextExtractor (:app) and
 * UnionPayAccessibilityRule / EcommerceAccessibilityRule (:core-parser) to reject
 * non-receipt list, message-center, search, and chat-history screens without blocking
 * genuine single payment/refund completion pages (even when they contain CTA buttons
 * like "查看我的订单" or "申请退款/售后").
 */
object AccessibilityReceiptScreenGuard {

    private val EXACT_NON_RECEIPT_HEADER_TOKENS: Set<String> = setOf(
        "交易通知", "服务通知", "物流通知", "全部消息", "历史消息", "消息列表",
        "系统消息", "官方通知", "消息提醒", "我的订单", "全部订单", "退款/售后",
        "售后列表", "订单列表"
    )

    private val SUBSTRING_NON_RECEIPT_MARKERS: List<String> = listOf(
        "拍照搜索", "按住说话", "聊天记录", "输入消息", "以上是历史消息", "查看更多消息"
    )

    private val ORDER_LIST_TAB_MARKERS: Set<String> = setOf(
        "待付款", "待发货", "待收货", "待评价", "售后"
    )

    private val UNIONPAY_COMPLETION_MARKERS: List<String> = listOf(
        "支付成功", "付款成功", "交易成功", "消费成功", "扣款成功",
        "收款成功", "退款成功", "已退款", "已原路退回"
    )

    private val ECOMMERCE_COMPLETION_MARKERS: List<String> = listOf(
        "支付成功", "付款成功", "下单成功", "扣款成功", "买家已付款",
        "交易成功", "成功付款", "退款成功", "退款已到账", "已原路退回", "退款完成"
    )

    private val STANDALONE_AMOUNT_REGEX = Regex(
        "^(?:(?:人民币|RMB|CNY)\\s*[¥￥]?|[¥￥$€£₩])\\s*\\d[\\d,]*(?:\\.\\d{1,2})?\\s*元?$"
    )

    private val ORIGINAL_OR_DISCOUNT_LINE_REGEX = Regex(
        "(?:实付|原价|订单金额|商品金额|优惠|抵扣|立减|满减|券)"
    )

    fun isShoppingOrUnionPayPackage(packageName: String?): Boolean =
        packageName == SupportedPackages.UNIONPAY || (
            packageName != null && (
                packageName in SupportedPackages.MEITUAN_PACKAGES ||
                    packageName == SupportedPackages.JD ||
                    packageName == SupportedPackages.PDD ||
                    packageName in SupportedPackages.DOUYIN_PACKAGES ||
                    packageName in SupportedPackages.TAOBAO_PACKAGES ||
                    packageName in SupportedPackages.OTHER_ECOMMERCE_PACKAGES
                )
            )

    fun completionMarkersFor(packageName: String?): List<String> = when {
        packageName == SupportedPackages.UNIONPAY -> UNIONPAY_COMPLETION_MARKERS
        isShoppingOrUnionPayPackage(packageName) -> ECOMMERCE_COMPLETION_MARKERS
        else -> emptyList()
    }

    /**
     * Returns true when the Accessibility screen strongly looks like a message center,
     * search screen, order-list tab view, or multi-card historical feed.
     *
     * Rules are deliberately strict against false-negatives:
     * - Exact line matches prevent CTA buttons like "查看我的订单" or "申请退款/售后" from triggering rejection.
     * - Multi-card history detection requires BOTH multiple completion marker lines AND multiple
     *   distinct standalone unlabeled amount lines, so non-adjacent duplicate Accessibility nodes
     *   on a single receipt never cause false rejection.
     */
    fun isNonReceiptListOrChatScreen(
        bodyLines: List<String>,
        title: String? = null,
        packageName: String? = null
    ): Boolean {
        val trimmedTitle = title?.trim().orEmpty()
        if (trimmedTitle.isNotEmpty() && trimmedTitle in EXACT_NON_RECEIPT_HEADER_TOKENS) {
            return true
        }
        if (trimmedTitle.isNotEmpty() && SUBSTRING_NON_RECEIPT_MARKERS.any { trimmedTitle.contains(it) }) {
            return true
        }

        val nonEmptyLines = bodyLines.map { it.trim() }.filter { it.isNotEmpty() }
        if (nonEmptyLines.any { it in EXACT_NON_RECEIPT_HEADER_TOKENS }) {
            return true
        }
        if (nonEmptyLines.any { line -> SUBSTRING_NON_RECEIPT_MARKERS.any { line.contains(it) } }) {
            return true
        }

        val tabHits = ORDER_LIST_TAB_MARKERS.count { tab -> nonEmptyLines.any { it == tab } }
        if (tabHits >= 2) return true

        val markers = completionMarkersFor(packageName).ifEmpty {
            (UNIONPAY_COMPLETION_MARKERS + ECOMMERCE_COMPLETION_MARKERS).distinct()
        }
        val markerLineCount = nonEmptyLines.count { line ->
            line.length <= 40 && markers.any { line.contains(it) }
        }
        val unlabeledAmountCount = nonEmptyLines.count { line ->
            !ORIGINAL_OR_DISCOUNT_LINE_REGEX.containsMatchIn(line) &&
                STANDALONE_AMOUNT_REGEX.matches(line)
        }
        val distinctUnlabeledAmounts = nonEmptyLines
            .filter { !ORIGINAL_OR_DISCOUNT_LINE_REGEX.containsMatchIn(it) && STANDALONE_AMOUNT_REGEX.matches(it) }
            .toSet()
            .size

        if (markerLineCount >= 2 && (unlabeledAmountCount >= 2 || distinctUnlabeledAmounts >= 2)) {
            return true
        }

        return false
    }
}
