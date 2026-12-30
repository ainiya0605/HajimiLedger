package com.hajimiledger.app.capture

import android.view.accessibility.AccessibilityNodeInfo
import com.hajimiledger.core.parser.SupportedPackages

/**
 * Privacy-hardened, bounded DFS extractor for payment-completion screens (SPEC.md §4.1 & §6.2):
 * - Strictly skips password fields (node.isPassword == true) and invisible nodes.
 * - Bounds traversal depth & node count to prevent ANRs on deep third-party view trees.
 * - Gates output behind explicit payment-completion markers so ordinary chat/feed screens are never logged.
 * - Ownership contract: caller owns and recycles [root] (e.g. via [recycleSafely]); this extractor
 *   owns and deterministically recycles every child acquired via `getChild(i)` inside `try/finally`.
 */
object AccessibilityNodeTextExtractor {
    private const val MAX_DEPTH: Int = 24
    private const val MAX_NODES: Int = 384

    private val WALLET_COMPLETION_MARKERS: List<String> = listOf(
        "支付成功",
        "付款成功",
        "收款成功",
        "退款成功",
        "已收钱",
        "已付款",
        "到账成功",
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
        "交易成功"
    )

    private val UNIONPAY_COMPLETION_MARKERS: List<String> = listOf(
        "支付成功",
        "付款成功",
        "交易成功",
        "消费成功",
        "扣款成功",
        "收款成功",
        "退款成功",
        "已退款",
        "已原路退回"
    )

    private val ECOMMERCE_COMPLETION_MARKERS: List<String> = listOf(
        "支付成功",
        "付款成功",
        "下单成功",
        "扣款成功",
        "买家已付款",
        "交易成功",
        "成功付款",
        "退款成功",
        "退款已到账",
        "已原路退回",
        "退款完成"
    )

    private fun completionMarkersFor(packageName: String?): List<String> = when {
        packageName == SupportedPackages.UNIONPAY -> UNIONPAY_COMPLETION_MARKERS
        packageName != null && (
            packageName in SupportedPackages.MEITUAN_PACKAGES ||
                packageName == SupportedPackages.JD ||
                packageName == SupportedPackages.PDD ||
                packageName in SupportedPackages.DOUYIN_PACKAGES ||
                packageName in SupportedPackages.TAOBAO_PACKAGES ||
                packageName in SupportedPackages.OTHER_ECOMMERCE_PACKAGES
            ) -> ECOMMERCE_COMPLETION_MARKERS
        else -> WALLET_COMPLETION_MARKERS
    }

    private val NON_HEADER_CONDITIONAL_PHRASES: List<String> = listOf(
        "支付成功后",
        "付款成功后",
        "收款成功后",
        "转账成功后",
        "支付成功可",
        "付款成功可",
        "转账成功可",
        "支付成功即",
        "付款成功即",
        "转账成功即"
    )

    private val DIAGNOSTIC_STRICT_UI_REGEX = Regex(
        "(?:塞钱进红包|微信转账|发起转账|待确认收款|等待.{0,6}收款|支付凭证|付款方式|支付方式|交易详情|账单详情|确认支付|立即支付|零钱支付|转账金额|红包金额|已发起|已发出|收款人|收款方|转账成功|支付成功|付款成功)"
    )
    private val DIAGNOSTIC_AMOUNT_REGEX = Regex(
        "^[¥￥$€£₩]\\s*\\d+(?:\\.\\d{1,2})?$"
    )
    private val DIAGNOSTIC_ACCOUNT_LINE_REGEX = Regex(
        "^(?:微信零钱|零钱|零钱通|花呗|余额宝)$|^(?:支付|付款)方式\\s*[:：]|.{0,12}(?:储蓄卡|信用卡|借记卡)\\(\\d{4}\\)$"
    )

    private val STANDALONE_SYMBOL_REGEX = Regex("^[¥￥$€£₩]$")
    private val NUMERIC_AMOUNT_ONLY_REGEX = Regex("^(?:\\d+|\\d{1,3}(?:,\\d{3})+)(?:\\.\\d{1,2})?$")

    data class NodeProbeSnapshot(
        val visitedNodes: Int,
        val passwordNodesSkipped: Int,
        val invisibleNodes: Int,
        val invisibleTextNodes: Int,
        val lines: List<String>
    )

    fun probeScreenNodes(root: AccessibilityNodeInfo?): NodeProbeSnapshot {
        if (root == null) return NodeProbeSnapshot(0, 0, 0, 0, emptyList())
        val rawLines = ArrayList<String>(32)
        val counters = IntArray(4) // [0]=visited, [1]=passwordSkipped, [2]=invisibleNodes, [3]=invisibleWithText
        collectVisibleLines(root, depth = 0, counters = counters, out = rawLines)
        return NodeProbeSnapshot(
            visitedNodes = counters[0],
            passwordNodesSkipped = counters[1],
            invisibleNodes = counters[2],
            invisibleTextNodes = counters[3],
            lines = mergeSplitCurrencyLines(rawLines)
        )
    }

    fun extractPaymentScreenText(root: AccessibilityNodeInfo?, packageName: String? = null): String? {
        if (root == null) return null
        return extractPaymentScreenTextFromLines(probeScreenNodes(root).lines, packageName)
    }

    fun extractPaymentScreenTextFromLines(lines: List<String>, packageName: String? = null): String? {
        if (lines.isEmpty()) return null
        val markers = completionMarkersFor(packageName)
        val hasCompletionHeader = lines.any { line ->
            line.length <= 40 &&
                markers.any { line.contains(it) } &&
                NON_HEADER_CONDITIONAL_PHRASES.none { line.contains(it) }
        }
        return if (hasCompletionHeader) lines.joinToString("\n") else null
    }

    /**
     * Privacy-safe diagnostic sampler for troubleshooting missed WeChat/Alipay transfer or
     * red-packet screens. Requires a strict payment/transfer system UI marker AND a standalone
     * currency-symbol amount line, and returns ONLY the matched system UI lines (never chat lines
     * that merely mention a currency symbol like "小明：转我¥20").
     */
    fun extractPaymentHintSample(root: AccessibilityNodeInfo?): String? {
        if (root == null) return null
        return extractPaymentHintSampleFromLines(probeScreenNodes(root).lines)
    }

    fun extractPaymentHintSampleFromLines(lines: List<String>): String? {
        if (lines.isEmpty()) return null

        val hasStrictUiMarker = lines.any { it.length <= 40 && DIAGNOSTIC_STRICT_UI_REGEX.containsMatchIn(it) }
        val hasStandaloneAmount = lines.any { DIAGNOSTIC_AMOUNT_REGEX.matches(it) }
        if (!hasStrictUiMarker || !hasStandaloneAmount) return null

        val relevantLines = lines.filter { line ->
            (line.length <= 40 && DIAGNOSTIC_STRICT_UI_REGEX.containsMatchIn(line)) ||
                DIAGNOSTIC_AMOUNT_REGEX.matches(line) ||
                DIAGNOSTIC_ACCOUNT_LINE_REGEX.matches(line)
        }.take(6)
        return relevantLines.takeIf { it.isNotEmpty() }?.joinToString("\n")
    }

    internal fun mergeSplitCurrencyLines(rawLines: List<String>): List<String> {
        if (rawLines.size < 2) return rawLines
        val merged = ArrayList<String>(rawLines.size)
        var i = 0
        while (i < rawLines.size) {
            val current = rawLines[i]
            val next = rawLines.getOrNull(i + 1)
            if (next != null &&
                STANDALONE_SYMBOL_REGEX.matches(current) &&
                NUMERIC_AMOUNT_ONLY_REGEX.matches(next)
            ) {
                merged.add(current + next)
                i += 2
            } else {
                merged.add(current)
                i += 1
            }
        }
        return merged
    }

    /**
     * Safely recycles a node on API 26–32 (no-op on API 33+).
     */
    @Suppress("DEPRECATION")
    fun recycleSafely(node: AccessibilityNodeInfo?) {
        if (node == null) return
        runCatching { node.recycle() }
    }

    private fun collectVisibleLines(
        node: AccessibilityNodeInfo,
        depth: Int,
        counters: IntArray,
        out: MutableList<String>
    ) {
        if (depth > MAX_DEPTH || counters[0] >= MAX_NODES) return
        counters[0] += 1
        if (node.isPassword) {
            counters[1] += 1
            return
        }

        // On Android 14 / ColorOS / Dual-App WeChat 8.0+, root and container ViewGroups can report
        // isVisibleToUser == false while visible child text nodes exist underneath. Always skip
        // collecting text from invisible nodes, but keep descending through invisible containers.
        val isVisible = node.isVisibleToUser
        val childCount = node.childCount
        if (!isVisible) {
            counters[2] += 1
            val rawText = node.text?.toString()?.trim().orEmpty()
            val rawDesc = node.contentDescription?.toString()?.trim().orEmpty()
            if (rawText.isNotEmpty() || rawDesc.isNotEmpty()) {
                counters[3] += 1
            }
            if (depth > 0 && childCount == 0) return
        }

        if (isVisible) {
            val text = node.text?.toString()?.trim().orEmpty()
            if (text.isNotEmpty() && (out.isEmpty() || out.last() != text)) {
                out.add(text)
            } else {
                val desc = node.contentDescription?.toString()?.trim().orEmpty()
                if (desc.isNotEmpty() && (out.isEmpty() || out.last() != desc)) {
                    out.add(desc)
                }
            }
        }

        for (i in 0 until childCount) {
            if (counters[0] >= MAX_NODES) break
            val child = node.getChild(i) ?: continue
            try {
                collectVisibleLines(child, depth + 1, counters, out)
            } finally {
                recycleSafely(child)
            }
        }
    }
}
