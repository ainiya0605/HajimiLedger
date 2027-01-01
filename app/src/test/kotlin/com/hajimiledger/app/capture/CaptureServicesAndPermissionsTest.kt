package com.hajimiledger.app.capture

import android.app.Notification
import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.os.UserHandle
import android.provider.Settings
import android.service.notification.StatusBarNotification
import android.view.accessibility.AccessibilityNodeInfo
import androidx.test.core.app.ApplicationProvider
import com.hajimiledger.app.HajimiLedgerApp
import com.hajimiledger.app.data.ManualTransactionRequest
import com.hajimiledger.app.data.TransactionDisplayInfo
import com.hajimiledger.app.interaction.BookingActionReceiver
import com.hajimiledger.app.interaction.BookingNotificationManager
import com.hajimiledger.core.model.CategoryKind
import com.hajimiledger.core.model.CurrencySpec
import com.hajimiledger.core.model.ReviewReason
import com.hajimiledger.core.model.ReviewState
import com.hajimiledger.core.model.TransactionType
import com.hajimiledger.core.parser.SupportedPackages
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class CaptureServicesAndPermissionsTest {

    @Test
    fun `AccessibilitySessionTracker keeps same key on unexited window and bumps key on window change or reset`() {
        val tracker = AccessibilitySessionTracker()
        val s1 = tracker.onWindowStateChanged(SupportedPackages.WECHAT, "WalletPaidUI")
        assertEquals(s1, tracker.currentOrNewSessionKey(SupportedPackages.WECHAT))
        assertEquals(s1, tracker.onWindowStateChanged(SupportedPackages.WECHAT, "WalletPaidUI"))

        val s2 = tracker.onWindowStateChanged(SupportedPackages.WECHAT, "LauncherUI")
        assertNotEquals(s1, s2)
        val s3 = tracker.onWindowStateChanged(SupportedPackages.WECHAT, "WalletPaidUI")
        assertNotEquals(s1, s3)
        assertNotEquals(s2, s3)

        tracker.reset()
        val s4 = tracker.currentOrNewSessionKey(SupportedPackages.WECHAT)
        assertNotEquals(s3, s4)

        // Same package & same window class: redraw keeps key, non-payment screen ends session,
        // and consecutive same-class payment with different content or windowId gets a new key!
        val t2 = AccessibilitySessionTracker()
        val receiptA = "支付成功\n瑞幸咖啡\n¥18.90"
        val receiptB = "支付成功\n瑞幸咖啡\n¥25.00"
        val k1 = t2.resolveCompletionSessionKey(SupportedPackages.WECHAT, "WalletPaidUI", windowId = 10, completionText = receiptA)
        val k1Redraw = t2.resolveCompletionSessionKey(SupportedPackages.WECHAT, "WalletPaidUI", windowId = 10, completionText = receiptA)
        assertEquals("Same completion page redraw must reuse session key", k1, k1Redraw)

        // Back-to-back same package & same class payment WITHOUT leave event -> new key!
        val k2 = t2.resolveCompletionSessionKey(SupportedPackages.WECHAT, "WalletPaidUI", windowId = 10, completionText = receiptB)
        assertNotEquals("Consecutive same-class payment with different content must bump key", k1, k2)

        // User returns to non-payment screen inside same Activity -> next identical receipt gets new key!
        t2.onNonPaymentContent(SupportedPackages.WECHAT)
        val k3 = t2.resolveCompletionSessionKey(SupportedPackages.WECHAT, "WalletPaidUI", windowId = 10, completionText = receiptB)
        assertNotEquals("Returning after non-payment content must start a new session key", k2, k3)

        // WindowId change under same package & class -> new key!
        val baseTime = 1_767_100_000_000L
        val k4 = t2.resolveCompletionSessionKey(
            SupportedPackages.WECHAT,
            "WalletPaidUI",
            windowId = 11,
            completionText = receiptB,
            nowEpochMs = baseTime
        )
        assertNotEquals("WindowId change must start a new session key", k3, k4)

        // Immediate redraw (+500ms) with identical text -> reuses same key!
        val k4Redraw = t2.resolveCompletionSessionKey(
            SupportedPackages.WECHAT,
            "WalletPaidUI",
            windowId = 11,
            completionText = receiptB,
            nowEpochMs = baseTime + 500L
        )
        assertEquals("Immediate redraw must reuse same session key", k4, k4Redraw)

        // Identical text + same package/class/windowId + relaunched TYPE_WINDOW_STATE_CHANGED (+2s) -> new key!
        t2.onWindowStateChanged(SupportedPackages.WECHAT, "WalletPaidUI", windowId = 11, nowEpochMs = baseTime + 2_500L)
        val k5 = t2.resolveCompletionSessionKey(
            SupportedPackages.WECHAT,
            "WalletPaidUI",
            windowId = 11,
            completionText = receiptB,
            nowEpochMs = baseTime + 2_500L
        )
        assertNotEquals("Same-class relaunch after completion must start a new session key", k4, k5)

        // Identical text + same package/class/windowId + NO leave event + quiet gap >= 15s -> new key!
        val k6 = t2.resolveCompletionSessionKey(
            SupportedPackages.WECHAT,
            "WalletPaidUI",
            windowId = 11,
            completionText = receiptB,
            nowEpochMs = baseTime + 2_500L + AccessibilitySessionTracker.SAME_CONTENT_REENTRY_GAP_MS
        )
        assertNotEquals("Identical text after quiet gap without leave event must start a new session key", k5, k6)

        // Dynamic ad/banner/countdown text flips on the same receipt page with same marker + primary amount -> SAME key!
        val alipayRedraw1 = "支付成功 ¥4.50\n开启\n倒计时 09:59\n工行储蓄卡(8601)"
        val alipayRedraw2 = "支付成功 ¥4.50\n南京\n倒计时 09:58\n限时优惠 ¥2.00"
        val ak1 = t2.resolveCompletionSessionKey(
            SupportedPackages.ALIPAY,
            "MiniProgramUI",
            windowId = 22,
            completionText = alipayRedraw1,
            nowEpochMs = baseTime + 20_000L
        )
        val ak2 = t2.resolveCompletionSessionKey(
            SupportedPackages.ALIPAY,
            "MiniProgramUI",
            windowId = 22,
            completionText = alipayRedraw2,
            nowEpochMs = baseTime + 21_000L
        )
        assertEquals("Dynamic banner/countdown flips on the same completion screen must reuse session key", ak1, ak2)

        // Clock rollback must NOT extend an existing completion session indefinitely
        val akRollback = t2.resolveCompletionSessionKey(
            SupportedPackages.ALIPAY,
            "MiniProgramUI",
            windowId = 22,
            completionText = alipayRedraw2,
            nowEpochMs = baseTime + 20_500L
        )
        assertNotEquals("Clock rollback must start a fresh session key", ak2, akRollback)

        // Alipay revisited unclosed result window (same win=1914 41 minutes later) MUST be suppressed,
        // while frame #2 redraws within 15s and brand-new windows (win=2200) MUST still pass.
        val aliReceipt = "转账成功￥106.72\n转账成功\n106.72\n收款方\n小军(**军)\n付款方式\n工商银行储蓄卡(8601)\n回首页"
        assertFalse(
            t2.shouldSuppressRevisitedAlipayWindow(SupportedPackages.ALIPAY, 1914, aliReceipt, baseTime)
        )
        assertFalse(
            t2.shouldSuppressRevisitedAlipayWindow(SupportedPackages.ALIPAY, 1914, aliReceipt, baseTime + 2_000L)
        )
        assertTrue(
            t2.shouldSuppressRevisitedAlipayWindow(
                SupportedPackages.ALIPAY,
                1914,
                aliReceipt,
                baseTime + 41L * 60L * 1000L
            )
        )
        assertFalse(
            t2.shouldSuppressRevisitedAlipayWindow(
                SupportedPackages.ALIPAY,
                2200,
                aliReceipt,
                baseTime + 41L * 60L * 1000L
            )
        )
    }

    @Test
    fun `AccessibilityNodeTextExtractor skips password and invisible nodes and gates on payment completion`() {
        val root = AccessibilityNodeInfo.obtain()
        root.isVisibleToUser = true

        val title = AccessibilityNodeInfo.obtain().apply {
            isVisibleToUser = true
            text = "支付成功"
        }
        val merchant = AccessibilityNodeInfo.obtain().apply {
            isVisibleToUser = true
            text = "瑞幸咖啡"
        }
        val amount = AccessibilityNodeInfo.obtain().apply {
            isVisibleToUser = true
            text = "¥18.90"
        }
        val passwordField = AccessibilityNodeInfo.obtain().apply {
            isVisibleToUser = true
            isPassword = true
            text = "SUPER_SECRET_PIN_123456"
        }
        val hiddenNode = AccessibilityNodeInfo.obtain().apply {
            isVisibleToUser = false
            text = "HIDDEN_INTERNAL_TEXT"
        }

        val shadowRoot = Shadows.shadowOf(root)
        shadowRoot.addChild(title)
        shadowRoot.addChild(merchant)
        shadowRoot.addChild(amount)
        shadowRoot.addChild(passwordField)
        shadowRoot.addChild(hiddenNode)

        val extracted = AccessibilityNodeTextExtractor.extractPaymentScreenText(root)
        assertNotNull(extracted)
        assertTrue(extracted!!.contains("支付成功"))
        assertTrue(extracted.contains("瑞幸咖啡"))
        assertTrue(extracted.contains("¥18.90"))
        assertTrue("Password nodes MUST be skipped", !extracted.contains("SUPER_SECRET_PIN_123456"))
        assertTrue("Invisible nodes MUST be skipped", !extracted.contains("HIDDEN_INTERNAL_TEXT"))

        // Non-payment chat screen returns null (never logged or parsed)
        val chatRoot = AccessibilityNodeInfo.obtain().apply { isVisibleToUser = true }
        val chatMsg = AccessibilityNodeInfo.obtain().apply {
            isVisibleToUser = true
            text = "今天中午吃什么？28元盖浇饭"
        }
        Shadows.shadowOf(chatRoot).addChild(chatMsg)
        assertNull(AccessibilityNodeTextExtractor.extractPaymentScreenText(chatRoot))

        // Conditional promo text ("支付成功后可领取...") must NOT trigger completion extraction
        val promoRoot = AccessibilityNodeInfo.obtain().apply { isVisibleToUser = true }
        val promoMsg = AccessibilityNodeInfo.obtain().apply {
            isVisibleToUser = true
            text = "支付成功后可领取¥5.00券"
        }
        Shadows.shadowOf(promoRoot).addChild(promoMsg)
        assertNull(AccessibilityNodeTextExtractor.extractPaymentScreenText(promoRoot))

        // Outgoing transfer completion screen MUST be extracted
        val transferRoot = AccessibilityNodeInfo.obtain().apply { isVisibleToUser = true }
        val transferHeader = AccessibilityNodeInfo.obtain().apply {
            isVisibleToUser = true
            text = "等待朋友确认收款"
        }
        val transferAmt = AccessibilityNodeInfo.obtain().apply {
            isVisibleToUser = true
            text = "¥50.00"
        }
        Shadows.shadowOf(transferRoot).addChild(transferHeader)
        Shadows.shadowOf(transferRoot).addChild(transferAmt)
        assertNotNull(AccessibilityNodeTextExtractor.extractPaymentScreenText(transferRoot))

        // Diagnostic sampler skips ordinary chat (even mentioning "红包" + "20元") and only captures relevant lines on strict UI screens
        assertNull(AccessibilityNodeTextExtractor.extractPaymentHintSample(chatRoot))
        val chatWithRpWord = AccessibilityNodeInfo.obtain().apply { isVisibleToUser = true }
        val chatRpLine = AccessibilityNodeInfo.obtain().apply {
            isVisibleToUser = true
            text = "小明：今天发红包给你20元"
        }
        val chatSecretNeighbor = AccessibilityNodeInfo.obtain().apply {
            isVisibleToUser = true
            text = "这是旁边的一条私聊消息"
        }
        Shadows.shadowOf(chatWithRpWord).addChild(chatRpLine)
        Shadows.shadowOf(chatWithRpWord).addChild(chatSecretNeighbor)
        assertNull(AccessibilityNodeTextExtractor.extractPaymentHintSample(chatWithRpWord))

        val rpRoot = AccessibilityNodeInfo.obtain().apply { isVisibleToUser = true }
        val rpTitle = AccessibilityNodeInfo.obtain().apply {
            isVisibleToUser = true
            text = "塞钱进红包"
        }
        val rpAmt = AccessibilityNodeInfo.obtain().apply {
            isVisibleToUser = true
            text = "¥8.88"
        }
        val rpUnrelated = AccessibilityNodeInfo.obtain().apply {
            isVisibleToUser = true
            text = "无关的聊天文本"
        }
        val rpChatWithSymbol = AccessibilityNodeInfo.obtain().apply {
            isVisibleToUser = true
            text = "小明：转我¥20买奶茶"
        }
        Shadows.shadowOf(rpRoot).addChild(rpTitle)
        Shadows.shadowOf(rpRoot).addChild(rpAmt)
        Shadows.shadowOf(rpRoot).addChild(rpUnrelated)
        Shadows.shadowOf(rpRoot).addChild(rpChatWithSymbol)
        val sampled = AccessibilityNodeTextExtractor.extractPaymentHintSample(rpRoot)
        assertNotNull(sampled)
        assertTrue(sampled!!.contains("塞钱进红包"))
        assertTrue(sampled.contains("¥8.88"))
        assertTrue("Unrelated neighbor line must not be logged", !sampled.contains("无关的聊天文本"))
        assertTrue("Adjacent chat line with currency symbol must not be logged", !sampled.contains("转我¥20"))

        // Split currency symbol & amount lines ("¥" + "0.01") must merge cleanly,
        // while malformed comma-grouped numbers must NOT merge.
        val mergedLines = AccessibilityNodeTextExtractor.mergeSplitCurrencyLines(
            listOf("已发起转账", "¥", "0.01", "完成", "¥", "1,234.50", "¥", "1,,2", "¥", "12,")
        )
        assertEquals(listOf("已发起转账", "¥0.01", "完成", "¥1,234.50", "¥", "1,,2", "¥", "12,"), mergedLines)

        // Invisible root container (observed on ColorOS 14 / Dual-App WeChat 8.0+) MUST still traverse visible children
        // while still skipping invisible leaf text.
        val invisRoot = AccessibilityNodeInfo.obtain().apply { isVisibleToUser = false }
        val visHeader = AccessibilityNodeInfo.obtain().apply {
            isVisibleToUser = true
            text = "已发起转账"
        }
        val visAmt = AccessibilityNodeInfo.obtain().apply {
            isVisibleToUser = true
            text = "¥0.01"
        }
        val invisLeaf = AccessibilityNodeInfo.obtain().apply {
            isVisibleToUser = false
            text = "HIDDEN_CHILD"
        }
        Shadows.shadowOf(invisRoot).addChild(visHeader)
        Shadows.shadowOf(invisRoot).addChild(visAmt)
        Shadows.shadowOf(invisRoot).addChild(invisLeaf)
        val probe = AccessibilityNodeTextExtractor.probeScreenNodes(invisRoot)
        assertTrue(probe.invisibleNodes >= 2)
        assertTrue(probe.invisibleTextNodes >= 1)
        assertEquals(listOf("已发起转账", "¥0.01"), probe.lines)

        // Package-aware completion markers: bare "已退款" is rejected on Taobao order lists,
        // accepted on UnionPay, and strong "退款已到账" is accepted on Taobao.
        assertNull(
            AccessibilityNodeTextExtractor.extractPaymentScreenTextFromLines(
                listOf("我的订单", "已退款", "¥59.90"),
                SupportedPackages.TAOBAO
            )
        )
        assertNotNull(
            AccessibilityNodeTextExtractor.extractPaymentScreenTextFromLines(
                listOf("退款已到账", "¥59.90"),
                SupportedPackages.TAOBAO
            )
        )
        assertNotNull(
            AccessibilityNodeTextExtractor.extractPaymentScreenTextFromLines(
                listOf("已退款", "¥59.90"),
                SupportedPackages.UNIONPAY
            )
        )
        // PDD message center / multi-card history must be rejected before entering session tracker
        assertNull(
            AccessibilityNodeTextExtractor.extractPaymentScreenTextFromLines(
                listOf("交易通知", "拍照搜索", "退款成功", "白色", "¥3.60"),
                SupportedPackages.PDD
            )
        )
        assertNull(
            AccessibilityNodeTextExtractor.extractPaymentScreenTextFromLines(
                listOf("退款成功", "¥3.60", "退款成功", "¥1.00"),
                SupportedPackages.PDD
            )
        )
        // Exact PDD "聊天" tab with "[官方]" badge, collapsed history, promo banner, and bottom bar MUST return null
        assertNull(
            AccessibilityNodeTextExtractor.extractPaymentScreenTextFromLines(
                listOf(
                    "聊天", "限时秒杀 1元专区", "物流助手 官方", "您的商品已存放至菜鸟驿站代收点",
                    "交易通知 官方", "尊敬的用户，您的3.60元退款已退款成功。",
                    "Gent的网店34", "退款成功通知", "已折叠3天前的消息",
                    "首页", "多多视频", "领大额券", "聊天", "个人中心"
                ),
                SupportedPackages.PDD
            )
        )
        // Per-app Accessibility opt-in policy: core wallets default ON; ecommerce defaults OFF; banks/SMS ALWAYS OFF
        assertTrue(LedgerAccessibilityService.isPackageEnabledForAccessibility(SupportedPackages.WECHAT, emptySet()))
        assertTrue(LedgerAccessibilityService.isPackageEnabledForAccessibility(SupportedPackages.ALIPAY, emptySet()))
        assertTrue(LedgerAccessibilityService.isPackageEnabledForAccessibility(SupportedPackages.UNIONPAY, emptySet()))
        assertTrue(!LedgerAccessibilityService.isPackageEnabledForAccessibility(SupportedPackages.PDD, emptySet()))
        assertTrue(!LedgerAccessibilityService.isPackageEnabledForAccessibility(SupportedPackages.TAOBAO, emptySet()))
        assertTrue(LedgerAccessibilityService.isPackageEnabledForAccessibility(SupportedPackages.PDD, setOf(SupportedPackages.PDD)))
        assertTrue(!LedgerAccessibilityService.isPackageEnabledForAccessibility("cmb.pb", setOf("cmb.pb")))
        assertTrue(!LedgerAccessibilityService.isPackageEnabledForAccessibility("com.oplus.mms", setOf("com.oplus.mms")))
    }

    @Test
    fun `WeChatActionPromptTracker detects completed red-packet and transfer flows and ignores cancels`() {
        val tracker = WeChatActionPromptTracker(flowTtlMs = 120_000L, promptCooldownMs = 20_000L)
        val wx = SupportedPackages.WECHAT

        // Cancelled red-packet (no UIPageFragmentActivity pay sheet) MUST NOT prompt
        assertNull(tracker.onWindowStateChanged(wx, "com.tencent.mm.plugin.luckymoney.ui.LuckyMoneyNewPrepareUI", 1_000L))
        assertNull(tracker.onWindowStateChanged(wx, "com.tencent.mm.ui.chatting.variants.ChattingMainUI", 3_000L))

        // Completed red-packet flow emits RED_PACKET
        assertNull(tracker.onWindowStateChanged(wx, "com.tencent.mm.plugin.luckymoney.ui.LuckyMoneyNewPrepareUI", 10_000L))
        assertNull(tracker.onWindowStateChanged(wx, "com.tencent.mm.framework.app.UIPageFragmentActivity", 12_000L))
        assertEquals(
            WeChatActionPromptTracker.ActionKind.RED_PACKET,
            tracker.onWindowStateChanged(wx, "com.tencent.mm.ui.chatting.variants.ChattingMainUI", 15_000L)
        )

        // Immediate repeat inside cooldown window MUST be suppressed
        assertNull(tracker.onWindowStateChanged(wx, "com.tencent.mm.plugin.remittance.ui.RemittanceUI", 16_000L))
        assertNull(tracker.onWindowStateChanged(wx, "com.tencent.mm.framework.app.UIPageFragmentActivity", 18_000L))
        assertNull(tracker.onWindowStateChanged(wx, "com.tencent.mm.ui.LauncherUI", 20_000L))

        // Transfer flow after cooldown emits TRANSFER
        assertNull(tracker.onWindowStateChanged(wx, "com.tencent.mm.plugin.remittance.ui.RemittanceUI", 40_000L))
        assertNull(tracker.onWindowStateChanged(wx, "com.tencent.mm.framework.app.UIPageFragmentActivity", 42_000L))
        assertEquals(
            WeChatActionPromptTracker.ActionKind.TRANSFER,
            tracker.onWindowStateChanged(wx, "com.tencent.mm.ui.LauncherUI", 45_000L)
        )
    }

    @Test
    fun `NotificationListener extraction ignores self package, group summaries, and prefers EXTRA_BIG_TEXT`() {
        val selfPkg = "com.hajimiledger"
        val selfNotif = buildSbn(selfPkg, "已自动记账", "瑞幸咖啡 -¥28.50", null, 0, 1000L)
        assertNull(LedgerNotificationListenerService.extractRawEvent(selfNotif, selfPkg))

        val summaryNotif = buildSbn(
            SupportedPackages.WECHAT,
            "微信支付",
            "2条通知",
            null,
            Notification.FLAG_GROUP_SUMMARY,
            2000L
        )
        assertNull(LedgerNotificationListenerService.extractRawEvent(summaryNotif, selfPkg))

        val valid = buildSbn(
            pkg = SupportedPackages.WECHAT,
            title = "微信支付",
            shortText = "微信支付凭证...",
            bigText = "微信支付凭证：已支付¥28.50，收款方：瑞幸咖啡",
            flags = 0,
            postTime = 1_767_100_005_000L
        )
        val raw = LedgerNotificationListenerService.extractRawEvent(valid, selfPkg)
        assertNotNull(raw)
        assertEquals("微信支付凭证：已支付¥28.50，收款方：瑞幸咖啡", raw!!.text)
        assertTrue(raw.sourceInstanceKey!!.startsWith("notif:"))
        assertTrue(raw.sourceInstanceKey!!.contains("@1767100005000#"))

        // Folded/re-posted refund notification: sbn.postTime refreshes while notification.when
        // and content stay identical -> MUST yield the exact same sourceInstanceKey & timestamp.
        val originalWhen = 1_767_100_010_000L
        val firstRefund = buildSbn(
            pkg = SupportedPackages.PDD,
            title = "交易通知",
            shortText = "退款成功：退款金额¥3.60，已原路退回微信零钱",
            bigText = null,
            flags = 0,
            postTime = originalWhen,
            notifWhen = originalWhen
        )
        val foldedRefund = buildSbn(
            pkg = SupportedPackages.PDD,
            title = "交易通知",
            shortText = "退款成功：退款金额¥3.60，已原路退回微信零钱",
            bigText = null,
            flags = 0,
            postTime = originalWhen + 600_000L, // re-posted 10 minutes later
            notifWhen = originalWhen
        )
        val firstRaw = LedgerNotificationListenerService.extractRawEvent(firstRefund, selfPkg)!!
        val foldedRaw = LedgerNotificationListenerService.extractRawEvent(foldedRefund, selfPkg)!!
        assertEquals(firstRaw.sourceInstanceKey, foldedRaw.sourceInstanceKey)
        assertEquals(originalWhen, foldedRaw.occurredAtEpochMs)

        // Different text sharing the same sbn.key and notification.when MUST get a distinct key
        val updatedRefund = buildSbn(
            pkg = SupportedPackages.PDD,
            title = "交易通知",
            shortText = "退款成功：退款金额¥19.90，已原路退回微信零钱",
            bigText = null,
            flags = 0,
            postTime = originalWhen + 600_000L,
            notifWhen = originalWhen
        )
        val updatedRaw = LedgerNotificationListenerService.extractRawEvent(updatedRefund, selfPkg)!!
        assertTrue(updatedRaw.sourceInstanceKey != firstRaw.sourceInstanceKey)
    }

    @Test
    fun `BookingNotificationManager formats CNY, foreign USD, merged, and review titles cleanly`() {
        assertEquals(
            BookingNotificationManager.notificationIdFor(42L),
            BookingNotificationManager.notificationIdFor(42L)
        )

        val usdTitle = BookingNotificationManager.formatNotificationTitle(
            TransactionDisplayInfo(
                transactionId = 1L,
                type = TransactionType.EXPENSE,
                originalAmountMinor = 2_000L,
                originalCurrency = CurrencySpec.USD,
                bookedAmountMinor = 14_560L,
                merchantDisplay = "OpenAI ChatGPT",
                categoryName = "AI与订阅",
                accountName = "招行全币种卡",
                reviewState = ReviewState.CONFIRMED,
                reviewReason = null,
                sourceChannel = com.hajimiledger.core.model.SourceChannel.FOREIGN_CARD.name
            ),
            isMergedUpdate = false
        )
        assertEquals("已自动记账 · 外币卡 -$20.00", usdTitle)

        val reviewTitle = BookingNotificationManager.formatNotificationTitle(
            TransactionDisplayInfo(
                transactionId = 2L,
                type = TransactionType.EXPENSE,
                originalAmountMinor = 990L,
                originalCurrency = CurrencySpec.CNY,
                bookedAmountMinor = 990L,
                merchantDisplay = "瑞幸咖啡",
                categoryName = "餐饮",
                accountName = "微信零钱",
                reviewState = ReviewState.NEEDS_REVIEW,
                reviewReason = ReviewReason.POSSIBLE_DUPLICATE,
                sourceChannel = com.hajimiledger.core.model.SourceChannel.WECHAT_PAY.name
            ),
            isMergedUpdate = false
        )
        assertEquals("待核对（疑似重复） · 微信 -¥9.90", reviewTitle)
    }

    @Test
    fun `BookingActionReceiver soft-deletes transaction on undo broadcast`() = runBlocking {
        val app = ApplicationProvider.getApplicationContext<Context>() as HajimiLedgerApp
        val repo = app.container.repository
        repo.ensureSeeded()

        val accountId = repo.getActiveAccountBalances().first().id
        val catId = app.container.database.categoryDao()
            .findByKindAndName(CategoryKind.EXPENSE.name, "餐饮")!!.id
        val txId = repo.recordManualTransaction(
            ManualTransactionRequest(
                type = TransactionType.EXPENSE,
                originalAmountMinor = 2_500L,
                originalCurrency = CurrencySpec.CNY,
                accountId = accountId,
                categoryId = catId,
                occurredAtEpochMs = 1_767_100_000_000L
            )
        )

        val receiver = BookingActionReceiver()
        val intent = Intent(BookingNotificationManager.ACTION_UNDO_BOOKING).apply {
            putExtra(BookingNotificationManager.EXTRA_TRANSACTION_ID, txId)
            putExtra(BookingNotificationManager.EXTRA_NOTIFICATION_ID, BookingNotificationManager.notificationIdFor(txId))
        }
        receiver.onReceive(app, intent)

        // Wait briefly for receiver's IO coroutine to commit soft-delete
        var deleted = false
        repeat(20) {
            if (repo.getTransactionById(txId)?.isDeleted == true) {
                deleted = true
                return@repeat
            }
            delay(50L)
        }
        assertTrue("Undo broadcast receiver must soft-delete transaction", deleted)
    }

    @Test
    fun `PermissionHealthChecker builds expected ColorOS and Android settings intents`() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        assertEquals(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, PermissionHealthChecker.appDetailsIntent(context).action)
        assertEquals(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS, PermissionHealthChecker.notificationListenerSettingsIntent().action)
        assertEquals(Settings.ACTION_ACCESSIBILITY_SETTINGS, PermissionHealthChecker.accessibilitySettingsIntent().action)
        assertEquals(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, PermissionHealthChecker.overlaySettingsIntent(context).action)
        assertEquals(
            Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS,
            PermissionHealthChecker.ignoreBatteryOptimizationIntent(context).action
        )
    }

    @Test
    fun `AndroidOemProfile detects all major Android manufacturers accurately`() {
        assertEquals(AndroidOemProfile.COLOROS, AndroidOemProfile.detect("OnePlus", "OnePlus"))
        assertEquals(AndroidOemProfile.COLOROS, AndroidOemProfile.detect("OPPO", "realme"))
        assertEquals(AndroidOemProfile.HYPEROS, AndroidOemProfile.detect("Xiaomi", "Redmi"))
        assertEquals(AndroidOemProfile.ORIGINOS, AndroidOemProfile.detect("vivo", "iQOO"))
        assertEquals(AndroidOemProfile.HARMONY_MAGIC, AndroidOemProfile.detect("HUAWEI", "HUAWEI"))
        assertEquals(AndroidOemProfile.HARMONY_MAGIC, AndroidOemProfile.detect("HONOR", "HONOR"))
        assertEquals(AndroidOemProfile.ONEUI, AndroidOemProfile.detect("samsung", "samsung"))
        assertEquals(AndroidOemProfile.GENERIC_ANDROID, AndroidOemProfile.detect("Google", "google"))
        assertEquals(AndroidOemProfile.GENERIC_ANDROID, AndroidOemProfile.detect("Sony", "Sony"))
        assertTrue(AndroidOemProfile.COLOROS.keepAliveGuide.contains("允许完全后台行为"))
    }

    private fun buildSbn(
        pkg: String,
        title: String,
        shortText: String,
        bigText: String?,
        flags: Int,
        postTime: Long,
        notifWhen: Long = 0L
    ): StatusBarNotification {
        val notif = Notification().apply {
            this.flags = flags
            this.`when` = notifWhen
            extras = Bundle().apply {
                putCharSequence(Notification.EXTRA_TITLE, title)
                putCharSequence(Notification.EXTRA_TEXT, shortText)
                if (bigText != null) putCharSequence(Notification.EXTRA_BIG_TEXT, bigText)
            }
        }
        @Suppress("DEPRECATION")
        return StatusBarNotification(
            pkg,
            pkg,
            101,
            null,
            1000,
            1000,
            0,
            notif,
            UserHandle.getUserHandleForUid(1000),
            postTime
        )
    }
}
