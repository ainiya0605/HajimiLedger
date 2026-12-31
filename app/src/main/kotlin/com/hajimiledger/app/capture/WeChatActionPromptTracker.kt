package com.hajimiledger.app.capture

import com.hajimiledger.core.parser.SupportedPackages

/**
 * Pure JVM state machine detecting completed WeChat red-packet / transfer window sequences
 * on WeChat 8.0.81+ (where Accessibility node text is cleared, yet Activity class names are
 * still dispatched cleanly).
 *
 * Confirmed real-device OnePlus / ColorOS sequences:
 * - Red packet: `LuckyMoneyNewPrepareUI` -> `UIPageFragmentActivity` (pay sheet) -> `ChattingMainUI` / `LauncherUI`
 * - Transfer:   `RemittanceUI` -> `UIPageFragmentActivity` (pay sheet) -> `ChattingMainUI` / `LauncherUI`
 *
 * If the user backs out before `UIPageFragmentActivity` appears, the flow cancels silently
 * with NO prompt. Includes a cooldown guard to prevent duplicate reminders.
 */
class WeChatActionPromptTracker(
    private val flowTtlMs: Long = FLOW_TTL_MS,
    private val promptCooldownMs: Long = PROMPT_COOLDOWN_MS
) {
    enum class ActionKind(val label: String, val categoryHint: String) {
        RED_PACKET("微信红包", "人情"),
        TRANSFER("微信转账", "其他支出")
    }

    private var pendingKind: ActionKind? = null
    private var flowStartedAtMs: Long = 0L
    private var paySheetSeen: Boolean = false
    private var lastPromptAtMs: Long = Long.MIN_VALUE / 2

    @Synchronized
    fun onWindowStateChanged(
        packageName: String,
        className: String?,
        nowEpochMs: Long
    ): ActionKind? {
        if (packageName != SupportedPackages.WECHAT) {
            resetFlowLocked()
            return null
        }
        val cls = className?.trim().orEmpty()
        if (cls.isEmpty()) return null

        // Expire stale incomplete flows
        if (pendingKind != null && (nowEpochMs < flowStartedAtMs || nowEpochMs - flowStartedAtMs > flowTtlMs)) {
            resetFlowLocked()
        }

        return when {
            cls.endsWith("LuckyMoneyNewPrepareUI") -> {
                pendingKind = ActionKind.RED_PACKET
                flowStartedAtMs = nowEpochMs
                paySheetSeen = false
                null
            }
            cls.endsWith("RemittanceUI") -> {
                pendingKind = ActionKind.TRANSFER
                flowStartedAtMs = nowEpochMs
                paySheetSeen = false
                null
            }
            cls.endsWith("UIPageFragmentActivity") && pendingKind != null -> {
                paySheetSeen = true
                null
            }
            (cls.endsWith("ChattingMainUI") || cls.endsWith("LauncherUI")) && pendingKind != null -> {
                val completed = if (paySheetSeen) pendingKind else null
                resetFlowLocked()
                if (completed != null && (nowEpochMs < lastPromptAtMs || nowEpochMs - lastPromptAtMs >= promptCooldownMs)) {
                    lastPromptAtMs = nowEpochMs
                    completed
                } else {
                    null
                }
            }
            else -> null
        }
    }

    @Synchronized
    fun reset() {
        resetFlowLocked()
    }

    private fun resetFlowLocked() {
        pendingKind = null
        flowStartedAtMs = 0L
        paySheetSeen = false
    }

    companion object {
        const val FLOW_TTL_MS: Long = 120_000L
        const val PROMPT_COOLDOWN_MS: Long = 20_000L
    }
}
