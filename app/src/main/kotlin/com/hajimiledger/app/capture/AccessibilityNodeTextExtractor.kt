package com.hajimiledger.app.capture

import android.view.accessibility.AccessibilityNodeInfo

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
    private const val MAX_NODES: Int = 256

    private val COMPLETION_MARKERS: List<String> = listOf(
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
        "等待朋友确认收款",
        "待朋友收款",
        "等待对方收款",
        "已转给",
        "交易成功"
    )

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

    fun extractPaymentScreenText(root: AccessibilityNodeInfo?): String? {
        if (root == null) return null
        val lines = ArrayList<String>(32)
        val visitedCount = IntArray(1)
        collectVisibleLines(root, depth = 0, visitedCount = visitedCount, out = lines)
        if (lines.isEmpty()) return null

        val hasCompletionHeader = lines.any { line ->
            line.length <= 28 &&
                COMPLETION_MARKERS.any { line.contains(it) } &&
                NON_HEADER_CONDITIONAL_PHRASES.none { line.contains(it) }
        }
        return if (hasCompletionHeader) lines.joinToString("\n") else null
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
        visitedCount: IntArray,
        out: MutableList<String>
    ) {
        if (depth > MAX_DEPTH || visitedCount[0] >= MAX_NODES) return
        if (node.isPassword || !node.isVisibleToUser) return
        visitedCount[0] += 1

        val text = node.text?.toString()?.trim().orEmpty()
        if (text.isNotEmpty() && (out.isEmpty() || out.last() != text)) {
            out.add(text)
        } else {
            val desc = node.contentDescription?.toString()?.trim().orEmpty()
            if (desc.isNotEmpty() && (out.isEmpty() || out.last() != desc)) {
                out.add(desc)
            }
        }

        val childCount = node.childCount
        for (i in 0 until childCount) {
            if (visitedCount[0] >= MAX_NODES) break
            val child = node.getChild(i) ?: continue
            try {
                collectVisibleLines(child, depth + 1, visitedCount, out)
            } finally {
                recycleSafely(child)
            }
        }
    }
}
