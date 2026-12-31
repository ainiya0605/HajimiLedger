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
        "物流助手",
        "交易通知", "服务通知", "物流通知", "全部消息", "历史消息", "消息列表",
        "系统消息", "官方通知", "消息提醒", "我的订单", "全部订单", "退款/售后",
        "售后列表", "订单列表"
    )

    private val TOP_HEADER_ONLY_NON_RECEIPT_TOKENS: Set<String> = setOf(
        "聊天", "消息"
    )

    private val SUBSTRING_NON_RECEIPT_MARKERS: List<String> = listOf(
        "拍照搜索", "按住说话", "聊天记录", "输入消息", "以上是历史消息", "查看更多消息",
        "限时秒杀", "全店好评", "即将恢复原价"
    )

    private val CHAT_HISTORY_COLLAPSE_REGEX = Regex("已折叠\\s*\\d*\\s*(?:天|小时|分钟)?前?的消息")

    private val TRAILING_BADGE_OR_TIME_REGEX = Regex("(?:\\s*(?:官方|\\d{1,2}:\\d{2}))+$")

    private val ORDER_LIST_TAB_MARKERS: Set<String> = setOf(
        "待付款", "待发货", "待收货", "待评价", "售后"
    )

    private val MAIN_APP_BOTTOM_TAB_MARKERS: Set<String> = setOf(
        "首页", "多多视频", "领大额券", "聊天", "消息", "购物车", "个人中心", "我的",
        "分类", "逛逛", "关注", "推荐", "视频", "商城"
    )

    private val UNIONPAY_COMPLETION_MARKERS: List<String> = listOf(
        "支付成功", "付款成功", "交易成功", "消费成功", "扣款成功",
        "收款成功", "退款成功", "已退款", "已原路退回"
    )

    private val ECOMMERCE_COMPLETION_MARKERS: List<String> = listOf(
        "支付成功", "付款成功", "下单成功", "扣款成功", "买家已付款",
        "交易成功", "成功付款", "退款成功", "退款已到账", "已原路退回", "退款完成"
    )

    private val ANY_MONEY_TOKEN_REGEX = Regex(
        "(?:RMB|CNY|人民币)\\s*[¥￥]?\\s*(\\d[\\d,]*(?:\\.\\d{1,2})?)\\s*元?|[¥￥$€£₩]\\s*(\\d[\\d,]*(?:\\.\\d{1,2})?)|(\\d[\\d,]*(?:\\.\\d{1,2})?)\\s*元"
    )

    private val ORIGINAL_OR_DISCOUNT_LINE_REGEX = Regex(
        "(?:实付|原价|订单金额|商品金额|优惠|抵扣|立减|满减|券)"
    )

    private fun stripTrailingBadges(line: String): String =
        line.replace(TRAILING_BADGE_OR_TIME_REGEX, "").trim()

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
     * main app shell with bottom tabs, search screen, order-list tab view, or multi-card feed.
     */
    fun isNonReceiptListOrChatScreen(
        bodyLines: List<String>,
        title: String? = null,
        packageName: String? = null
    ): Boolean {
        val trimmedTitle = title?.trim().orEmpty()
        if (trimmedTitle.isNotEmpty()) {
            val cleanedTitle = stripTrailingBadges(trimmedTitle)
            if (cleanedTitle in EXACT_NON_RECEIPT_HEADER_TOKENS ||
                cleanedTitle in TOP_HEADER_ONLY_NON_RECEIPT_TOKENS
            ) {
                return true
            }
        }
        if (trimmedTitle.isNotEmpty() && SUBSTRING_NON_RECEIPT_MARKERS.any { trimmedTitle.contains(it) }) {
            return true
        }

        val nonEmptyLines = bodyLines.map { it.trim() }.filter { it.isNotEmpty() }
        if (nonEmptyLines.firstOrNull()?.let { stripTrailingBadges(it) } in TOP_HEADER_ONLY_NON_RECEIPT_TOKENS) {
            return true
        }
        if (nonEmptyLines.any { stripTrailingBadges(it) in EXACT_NON_RECEIPT_HEADER_TOKENS }) {
            return true
        }
        if (nonEmptyLines.any { line ->
                CHAT_HISTORY_COLLAPSE_REGEX.containsMatchIn(line) ||
                    SUBSTRING_NON_RECEIPT_MARKERS.any { line.contains(it) }
            }
        ) {
            return true
        }

        val orderTabHits = ORDER_LIST_TAB_MARKERS.count { tab -> nonEmptyLines.any { it == tab } }
        if (orderTabHits >= 2) return true

        // Require >= 3 distinct exact bottom-bar tab labels so a real receipt with one "首页"
        // and one "聊天" (customer service) button is never misclassified as the main app shell.
        val mainTabHits = MAIN_APP_BOTTOM_TAB_MARKERS.count { tab -> nonEmptyLines.any { it == tab } }
        if (mainTabHits >= 3) return true

        val markers = completionMarkersFor(packageName).ifEmpty {
            (UNIONPAY_COMPLETION_MARKERS + ECOMMERCE_COMPLETION_MARKERS).distinct()
        }
        val markerLineCount = nonEmptyLines.count { line ->
            line.length <= 40 && markers.any { line.contains(it) }
        }
        val distinctAmountLines = nonEmptyLines
            .filter { !ORIGINAL_OR_DISCOUNT_LINE_REGEX.containsMatchIn(it) }
            .mapNotNull { line ->
                ANY_MONEY_TOKEN_REGEX.find(line)?.let { match ->
                    match.groupValues[1].ifEmpty {
                        match.groupValues[2].ifEmpty { match.groupValues[3] }
                    }.replace(",", "").takeIf { it.isNotEmpty() }
                }
            }
            .toSet()
            .size

        if (markerLineCount >= 2 && distinctAmountLines >= 2) {
            return true
        }

        return false
    }
}
