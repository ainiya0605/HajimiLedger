package com.hajimiledger.core.parser.dedup

import com.hajimiledger.core.model.CaptureChannel
import com.hajimiledger.core.model.CurrencySpec
import com.hajimiledger.core.model.RateSource
import com.hajimiledger.core.model.ReviewReason
import com.hajimiledger.core.model.SourceChannel
import com.hajimiledger.core.model.SourceType
import com.hajimiledger.core.model.TransactionType
import com.hajimiledger.core.parser.ParsedTransactionCandidate
import com.hajimiledger.core.parser.RawCaptureEvent
import com.hajimiledger.core.parser.SupportedPackages
import com.hajimiledger.core.parser.classify.AccountMatchConfidence
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class DedupAndDebouncerTest {

    private val t0 = 1_767_060_000_000L

    private fun candidate(
        type: TransactionType = TransactionType.EXPENSE,
        amountMinor: Long = 990L,
        currency: CurrencySpec = CurrencySpec.CNY,
        bankConfirmedBaseMinor: Long? = null,
        merchant: String = "瑞幸咖啡",
        sourceChannel: SourceChannel = SourceChannel.WECHAT_PAY,
        captureChannel: CaptureChannel = CaptureChannel.NOTIFICATION,
        extNs: String? = null,
        extNo: String? = null,
        instanceKey: String? = "notif:1",
        timeMs: Long = t0
    ): ParsedTransactionCandidate = ParsedTransactionCandidate(
        type = type,
        originalAmountMinor = amountMinor,
        originalCurrency = currency,
        bankConfirmedBaseMinor = bankConfirmedBaseMinor,
        merchantRaw = merchant,
        merchantNormalized = merchant,
        sourceChannel = sourceChannel,
        captureChannel = captureChannel,
        externalTradeNamespace = extNs,
        externalTradeNo = extNo,
        sourceInstanceKey = instanceKey,
        occurredAtEpochMs = timeMs,
        matchedRuleId = "test_rule"
    )

    private fun existing(
        id: Long = 10L,
        type: TransactionType = TransactionType.EXPENSE,
        amountMinor: Long = 990L,
        currency: CurrencySpec = CurrencySpec.CNY,
        bookedMinor: Long = 990L,
        rateSource: RateSource = RateSource.EXACT_SAME_CURRENCY,
        accountId: Long = 1L,
        merchant: String = "瑞幸咖啡",
        timeMs: Long = t0,
        sourceType: SourceType = SourceType.NOTIFICATION,
        sourceChannel: SourceChannel = SourceChannel.WECHAT_PAY,
        extNs: String? = null,
        extNo: String? = null,
        instanceKey: String? = "notif:1",
        accountMatchConfidence: AccountMatchConfidence = AccountMatchConfidence.FALLBACK_DEFAULT,
        isUserEdited: Boolean = false,
        isDeleted: Boolean = false
    ): ExistingTransactionSnapshot = ExistingTransactionSnapshot(
        id = id,
        type = type,
        originalAmountMinor = amountMinor,
        originalCurrency = currency,
        bookedAmountMinor = bookedMinor,
        rateSource = rateSource,
        accountId = accountId,
        merchantNormalized = merchant,
        occurredAtEpochMs = timeMs,
        sourceType = sourceType,
        sourceChannel = sourceChannel,
        externalTradeNamespace = extNs,
        externalTradeNo = extNo,
        sourceInstanceKey = instanceKey,
        accountMatchConfidence = accountMatchConfidence,
        isUserEdited = isUserEdited,
        isDeleted = isDeleted
    )

    @Test
    fun `L1 EventDebouncer drops identical instance burst within 1500ms but allows new session or postTime`() {
        val debouncer = EventDebouncer(windowMs = 1_500L)
        val e1 = RawCaptureEvent(CaptureChannel.ACCESSIBILITY, SupportedPackages.WECHAT, "支付成功", "瑞幸 ¥9.90", t0, "acc:session-1")
        val e2 = e1.copy(occurredAtEpochMs = t0 + 800L) // Same session UI redraw
        val e3 = e1.copy(occurredAtEpochMs = t0 + 1_501L) // Outside 1500ms window
        val newSession = e1.copy(occurredAtEpochMs = t0 + 500L, sourceInstanceKey = "acc:session-2") // Rapid second coffee!
        val nullKey = e1.copy(occurredAtEpochMs = t0 + 100L, sourceInstanceKey = null)

        assertFalse(debouncer.shouldDrop(e1))
        assertTrue(debouncer.shouldDrop(e2))
        assertFalse(debouncer.shouldDrop(newSession))
        assertFalse(debouncer.shouldDrop(nullKey))
        assertFalse(debouncer.shouldDrop(e3))
    }

    @Test
    fun `L2 strong evidence ignores active duplicate and refuses to resurrect soft-deleted trade`() {
        val activeRec = existing(id = 1L, extNs = "WECHAT_PAY", extNo = "T100", isDeleted = false)
        val deletedRec = existing(id = 2L, extNs = "WECHAT_PAY", extNo = "T200", isDeleted = true)

        val dup = DedupDecisionEngine.decide(
            incoming = candidate(extNs = "WECHAT_PAY", extNo = "T100", instanceKey = "notif:other"),
            incomingAccountId = 1L,
            incomingAccountConfidence = AccountMatchConfidence.CHANNEL_DEFAULT,
            incomingBaseEstimateOrConfirmedMinor = 990L,
            existingRecords = listOf(activeRec, deletedRec)
        )
        assertTrue(dup is DedupDecision.IgnoreDuplicate)

        val deleted = DedupDecisionEngine.decide(
            incoming = candidate(extNs = "WECHAT_PAY", extNo = "T200", instanceKey = "notif:other2"),
            incomingAccountId = 1L,
            incomingAccountConfidence = AccountMatchConfidence.CHANNEL_DEFAULT,
            incomingBaseEstimateOrConfirmedMinor = 990L,
            existingRecords = listOf(activeRec, deletedRec)
        )
        assertTrue(deleted is DedupDecision.IgnoreDeletedTrade)
    }

    @Test
    fun `L2 rapid same-amount consecutive purchases without strong evidence are preserved as POSSIBLE_DUPLICATE`() {
        val firstCoffee = existing(
            id = 10L,
            amountMinor = 990L,
            merchant = "瑞幸咖啡",
            timeMs = t0,
            sourceType = SourceType.ACCESSIBILITY,
            sourceChannel = SourceChannel.WECHAT_PAY,
            instanceKey = "acc:session-1"
        )
        val secondCoffee = candidate(
            amountMinor = 990L,
            merchant = "瑞幸咖啡",
            timeMs = t0 + 25_000L,
            sourceChannel = SourceChannel.WECHAT_PAY,
            captureChannel = CaptureChannel.ACCESSIBILITY,
            instanceKey = "acc:session-2"
        )

        val decision = DedupDecisionEngine.decide(
            incoming = secondCoffee,
            incomingAccountId = 1L,
            incomingAccountConfidence = AccountMatchConfidence.CHANNEL_DEFAULT,
            incomingBaseEstimateOrConfirmedMinor = 990L,
            existingRecords = listOf(firstCoffee)
        )
        assertTrue("Consecutive same-amount purchase MUST NOT be silently dropped", decision is DedupDecision.BookNeedsReview)
        val review = decision as DedupDecision.BookNeedsReview
        assertEquals(ReviewReason.POSSIBLE_DUPLICATE, review.reason)
        assertEquals(10L, review.duplicateCandidateOfId)
    }

    @Test
    fun `L3 cross-channel merges WeChat accessibility with Bank SMS and computes merchant vs account upgrade priority`() {
        // Bank SMS arrived first with generic "财付通" and card tail account; WeChat Accessibility arrives 3s later with "瑞幸咖啡"
        val bankFirst = existing(
            id = 20L,
            amountMinor = 2850L,
            bookedMinor = 2850L,
            merchant = "财付通",
            timeMs = t0,
            sourceType = SourceType.NOTIFICATION,
            sourceChannel = SourceChannel.BANK_SMS,
            instanceKey = "notif:bank1",
            accountMatchConfidence = AccountMatchConfidence.CARD_TAIL
        )
        val wxAccSecond = candidate(
            amountMinor = 2850L,
            merchant = "瑞幸咖啡",
            timeMs = t0 + 3_000L,
            sourceChannel = SourceChannel.WECHAT_PAY,
            captureChannel = CaptureChannel.ACCESSIBILITY,
            instanceKey = "acc:wx1"
        )

        val decision = DedupDecisionEngine.decide(
            incoming = wxAccSecond,
            incomingAccountId = 1L,
            incomingAccountConfidence = AccountMatchConfidence.CHANNEL_DEFAULT,
            incomingBaseEstimateOrConfirmedMinor = 2850L,
            existingRecords = listOf(bankFirst)
        )
        assertTrue(decision is DedupDecision.MergeInto)
        val merge = decision as DedupDecision.MergeInto
        assertEquals(20L, merge.targetTransactionId)
        assertTrue("Accessibility specific merchant must upgrade generic Bank SMS merchant", merge.upgradeMerchant)
        assertFalse("Channel-default WeChat account must NOT downgrade card-tail Bank SMS account", merge.upgradeAccount)
    }

    @Test
    fun `L3 account upgrade uses actual stored confidence rather than guessing from sourceChannel`() {
        // Case A: Bank SMS arrived WITHOUT a card tail (FALLBACK_DEFAULT), then WeChat arrives with explicit card tail / keyword
        val bankWithoutTail = existing(
            id = 21L,
            amountMinor = 3500L,
            bookedMinor = 3500L,
            merchant = "快捷支付",
            timeMs = t0,
            sourceType = SourceType.NOTIFICATION,
            sourceChannel = SourceChannel.BANK_SMS,
            instanceKey = "notif:bank21",
            accountMatchConfidence = AccountMatchConfidence.FALLBACK_DEFAULT
        )
        val wxWithKeyword = candidate(
            amountMinor = 3500L,
            merchant = "瑞幸咖啡",
            timeMs = t0 + 4_000L,
            sourceChannel = SourceChannel.WECHAT_PAY,
            captureChannel = CaptureChannel.NOTIFICATION,
            instanceKey = "notif:wx21"
        )
        val resA = DedupDecisionEngine.decide(
            incoming = wxWithKeyword,
            incomingAccountId = 3L,
            incomingAccountConfidence = AccountMatchConfidence.PAYMENT_METHOD_KEYWORD,
            incomingBaseEstimateOrConfirmedMinor = 3500L,
            existingRecords = listOf(bankWithoutTail)
        ) as DedupDecision.MergeInto
        assertTrue("Actual PAYMENT_METHOD_KEYWORD must upgrade bank FALLBACK_DEFAULT", resA.upgradeAccount)
        assertTrue("Specific merchant must upgrade generic 快捷支付", resA.upgradeMerchant)

        // Case B: WeChat arrived with CHANNEL_DEFAULT, then Bank SMS arrives with PAYMENT_METHOD_KEYWORD or CARD_TAIL
        val wxDefault = existing(
            id = 22L,
            amountMinor = 4200L,
            bookedMinor = 4200L,
            merchant = "星巴克",
            timeMs = t0,
            sourceType = SourceType.NOTIFICATION,
            sourceChannel = SourceChannel.WECHAT_PAY,
            instanceKey = "notif:wx22",
            accountMatchConfidence = AccountMatchConfidence.CHANNEL_DEFAULT
        )
        val bankWithKeyword = candidate(
            amountMinor = 4200L,
            merchant = "财付通",
            timeMs = t0 + 3_000L,
            sourceChannel = SourceChannel.BANK_SMS,
            captureChannel = CaptureChannel.NOTIFICATION,
            instanceKey = "notif:bank22"
        )
        val resB = DedupDecisionEngine.decide(
            incoming = bankWithKeyword,
            incomingAccountId = 3L,
            incomingAccountConfidence = AccountMatchConfidence.PAYMENT_METHOD_KEYWORD,
            incomingBaseEstimateOrConfirmedMinor = 4200L,
            existingRecords = listOf(wxDefault)
        ) as DedupDecision.MergeInto
        assertTrue("Explicit keyword hint must upgrade CHANNEL_DEFAULT account", resB.upgradeAccount)
        assertFalse("Generic Bank SMS merchant must NOT overwrite specific WeChat merchant", resB.upgradeMerchant)
    }

    @Test
    fun `L3 merges WeChat Accessibility with WeChat Notification across capture channels`() {
        val wxAcc = existing(
            id = 30L,
            amountMinor = 1890L,
            bookedMinor = 1890L,
            merchant = "瑞幸咖啡",
            timeMs = t0,
            sourceType = SourceType.ACCESSIBILITY,
            sourceChannel = SourceChannel.WECHAT_PAY,
            instanceKey = "acc:wx30"
        )
        val wxNotif = candidate(
            amountMinor = 1890L,
            merchant = "微信支付",
            timeMs = t0 + 2_000L,
            sourceChannel = SourceChannel.WECHAT_PAY,
            captureChannel = CaptureChannel.NOTIFICATION,
            instanceKey = "notif:wx30"
        )
        val decision = DedupDecisionEngine.decide(
            incoming = wxNotif,
            incomingAccountId = 1L,
            incomingAccountConfidence = AccountMatchConfidence.CHANNEL_DEFAULT,
            incomingBaseEstimateOrConfirmedMinor = 1890L,
            existingRecords = listOf(wxAcc)
        )
        assertTrue(decision is DedupDecision.MergeInto)
        val merge = decision as DedupDecision.MergeInto
        assertFalse("Generic WeChat notification must NOT overwrite specific Accessibility merchant", merge.upgradeMerchant)
    }

    @Test
    fun `Dual-channel Taobao, JD, and UnionPay require tradeNo for auto-dedup and otherwise flag POSSIBLE_DUPLICATE`() {
        val pairs = listOf(
            Triple(SourceChannel.TAOBAO, "机械键盘旗舰店", "淘宝"),
            Triple(SourceChannel.JD, "京东自营数码", "京东"),
            Triple(SourceChannel.UNIONPAY, "星巴克", "云闪付")
        )
        pairs.forEachIndexed { idx, (channel, specificMerchant, genericMerchant) ->
            // 1. Without shared externalTradeNo: NEVER silently merge distinct same-amount orders!
            val accNoTrade = existing(
                id = 60L + idx,
                amountMinor = 9900L,
                bookedMinor = 9900L,
                merchant = specificMerchant,
                timeMs = t0,
                sourceType = SourceType.ACCESSIBILITY,
                sourceChannel = channel,
                instanceKey = "acc:${channel.name}:$idx"
            )
            val notifNoTrade = candidate(
                amountMinor = 9900L,
                merchant = genericMerchant,
                timeMs = t0 + 3_000L,
                sourceChannel = channel,
                captureChannel = CaptureChannel.NOTIFICATION,
                instanceKey = "notif:${channel.name}:$idx"
            )
            val noTradeDecision = DedupDecisionEngine.decide(
                incoming = notifNoTrade,
                incomingAccountId = 2L,
                incomingAccountConfidence = AccountMatchConfidence.CHANNEL_DEFAULT,
                incomingBaseEstimateOrConfirmedMinor = 9900L,
                existingRecords = listOf(accNoTrade)
            )
            assertTrue(
                "Expected BookNeedsReview(POSSIBLE_DUPLICATE) without tradeNo for $channel, got $noTradeDecision",
                noTradeDecision is DedupDecision.BookNeedsReview &&
                    noTradeDecision.reason == ReviewReason.POSSIBLE_DUPLICATE
            )

            // 2. With shared externalTradeNo: L2 suppresses duplicate cleanly with zero manual work!
            val tradeNo = "ORD20261231$idx"
            val accWithTrade = accNoTrade.copy(
                externalTradeNamespace = channel.name,
                externalTradeNo = tradeNo
            )
            val notifWithTrade = notifNoTrade.copy(
                externalTradeNamespace = channel.name,
                externalTradeNo = tradeNo
            )
            val tradeDecision = DedupDecisionEngine.decide(
                incoming = notifWithTrade,
                incomingAccountId = 2L,
                incomingAccountConfidence = AccountMatchConfidence.CHANNEL_DEFAULT,
                incomingBaseEstimateOrConfirmedMinor = 9900L,
                existingRecords = listOf(accWithTrade)
            )
            assertTrue(
                "Expected IgnoreDuplicate with matching tradeNo for $channel, got $tradeDecision",
                tradeDecision is DedupDecision.IgnoreDuplicate
            )

            // 3. Same capture channel, same amount, DIFFERENT specific merchant: MUST stay BookConfirmed (no false review noise)
            val notifOtherShop = notifNoTrade.copy(
                merchantNormalized = "另一家完全不同的店铺",
                sourceInstanceKey = "notif:${channel.name}:other:$idx"
            )
            val existingNotif = accNoTrade.copy(
                sourceType = SourceType.NOTIFICATION,
                sourceInstanceKey = "notif:${channel.name}:orig:$idx"
            )
            val sameChannelDiffShop = DedupDecisionEngine.decide(
                incoming = notifOtherShop,
                incomingAccountId = 2L,
                incomingAccountConfidence = AccountMatchConfidence.CHANNEL_DEFAULT,
                incomingBaseEstimateOrConfirmedMinor = 9900L,
                existingRecords = listOf(existingNotif)
            )
            assertEquals(
                "Same capture channel with distinct merchant must book confirmed for $channel",
                DedupDecision.BookConfirmed,
                sameChannelDiffShop
            )
        }
    }

    @Test
    fun `REFUND shares full L3 cross-channel dedup across PDD, WeChat, and Bank SMS`() {
        val pddRefund = existing(
            id = 80L,
            type = TransactionType.REFUND,
            amountMinor = 3_600L,
            bookedMinor = 3_600L,
            merchant = "拼多多",
            timeMs = t0,
            sourceType = SourceType.NOTIFICATION,
            sourceChannel = SourceChannel.PDD,
            instanceKey = "notif:pdd#80"
        )
        val wxRefund = candidate(
            type = TransactionType.REFUND,
            amountMinor = 3_600L,
            merchant = "微信支付",
            timeMs = t0 + 15_000L,
            sourceChannel = SourceChannel.WECHAT_PAY,
            captureChannel = CaptureChannel.NOTIFICATION,
            instanceKey = "notif:wx#80"
        )
        val d1 = DedupDecisionEngine.decide(
            incoming = wxRefund,
            incomingAccountId = 1L,
            incomingAccountConfidence = AccountMatchConfidence.CHANNEL_DEFAULT,
            incomingBaseEstimateOrConfirmedMinor = 3_600L,
            existingRecords = listOf(pddRefund)
        )
        assertTrue("Expected PDD REFUND -> WECHAT_PAY REFUND MergeInto, got $d1", d1 is DedupDecision.MergeInto)

        val bankRefund = candidate(
            type = TransactionType.REFUND,
            amountMinor = 3_600L,
            merchant = "财付通",
            timeMs = t0 + 45_000L,
            sourceChannel = SourceChannel.BANK_SMS,
            captureChannel = CaptureChannel.NOTIFICATION,
            instanceKey = "notif:bank#80"
        )
        val d2 = DedupDecisionEngine.decide(
            incoming = bankRefund,
            incomingAccountId = 3L,
            incomingAccountConfidence = AccountMatchConfidence.CARD_TAIL,
            incomingBaseEstimateOrConfirmedMinor = 3_600L,
            existingRecords = listOf(pddRefund.copy(sourceType = SourceType.MERGED, sourceChannel = SourceChannel.WECHAT_PAY))
        )
        assertTrue("Expected WECHAT_PAY MERGED REFUND -> BANK_SMS REFUND MergeInto, got $d2", d2 is DedupDecision.MergeInto)

        // Same-channel REFUND without tradeNo (e.g. "退款受理" -> "退款到账" within 60s) flags POSSIBLE_DUPLICATE
        val pddRefundRepeat = candidate(
            type = TransactionType.REFUND,
            amountMinor = 3_600L,
            merchant = "拼多多",
            timeMs = t0 + 20_000L,
            sourceChannel = SourceChannel.PDD,
            captureChannel = CaptureChannel.NOTIFICATION,
            instanceKey = "notif:pdd#80b"
        )
        val d3 = DedupDecisionEngine.decide(
            incoming = pddRefundRepeat,
            incomingAccountId = 1L,
            incomingAccountConfidence = AccountMatchConfidence.CHANNEL_DEFAULT,
            incomingBaseEstimateOrConfirmedMinor = 3_600L,
            existingRecords = listOf(pddRefund)
        )
        assertTrue(
            "Expected same-channel REFUND repeat to flag POSSIBLE_DUPLICATE, got $d3",
            d3 is DedupDecision.BookNeedsReview && d3.reason == ReviewReason.POSSIBLE_DUPLICATE
        )
    }

    @Test
    fun `L3 rejects WeChat vs Alipay, conflicting specific merchants, and flags multi-candidate ambiguity`() {
        val wx = existing(id = 40L, amountMinor = 2000L, bookedMinor = 2000L, merchant = "瑞幸咖啡", sourceChannel = SourceChannel.WECHAT_PAY, instanceKey = "notif:40")
        val ali = candidate(amountMinor = 2000L, merchant = "瑞幸咖啡", sourceChannel = SourceChannel.ALIPAY, instanceKey = "notif:41", timeMs = t0 + 2_000L)
        assertEquals(
            DedupDecision.BookConfirmed,
            DedupDecisionEngine.decide(ali, 2L, AccountMatchConfidence.CHANNEL_DEFAULT, 2000L, listOf(wx))
        )

        val starbucksBank = candidate(amountMinor = 2000L, merchant = "星巴克", sourceChannel = SourceChannel.BANK_SMS, instanceKey = "notif:42", timeMs = t0 + 2_000L)
        assertEquals(
            DedupDecision.BookConfirmed,
            DedupDecisionEngine.decide(starbucksBank, 3L, AccountMatchConfidence.CARD_TAIL, 2000L, listOf(wx))
        )

        // Two distinct WeChat transactions of ¥20.00 -> Bank SMS generic "财付通" is ambiguous!
        val wx2 = existing(id = 41L, amountMinor = 2000L, bookedMinor = 2000L, merchant = "瑞幸咖啡", sourceChannel = SourceChannel.WECHAT_PAY, instanceKey = "notif:41b", timeMs = t0 + 5_000L)
        val bankGeneric = candidate(amountMinor = 2000L, merchant = "财付通", sourceChannel = SourceChannel.BANK_SMS, instanceKey = "notif:43", timeMs = t0 + 8_000L)
        val ambiguous = DedupDecisionEngine.decide(bankGeneric, 3L, AccountMatchConfidence.CARD_TAIL, 2000L, listOf(wx, wx2))
        assertTrue(ambiguous is DedupDecision.BookNeedsReview)
        assertEquals(ReviewReason.AMBIGUOUS_MERGE_CANDIDATE, (ambiguous as DedupDecision.BookNeedsReview).reason)
    }

    @Test
    fun `L3 cross-currency merges within 5 percent tolerance and rejects beyond 5 percent`() {
        val usdTx = existing(
            id = 50L,
            amountMinor = 2000L, // $20.00
            currency = CurrencySpec.USD,
            bookedMinor = 14_500L, // ¥145.00 estimated
            rateSource = RateSource.ESTIMATED_LOCAL_RATE,
            accountId = 5L,
            merchant = "OpenAI ChatGPT",
            sourceChannel = SourceChannel.FOREIGN_CARD,
            instanceKey = "notif:f50"
        )

        val nearBank = candidate(
            amountMinor = 14_560L,
            currency = CurrencySpec.CNY,
            merchant = "境外消费",
            sourceChannel = SourceChannel.BANK_SMS,
            instanceKey = "notif:b51",
            timeMs = t0 + 10_000L
        )
        assertTrue(
            DedupDecisionEngine.decide(nearBank, 5L, AccountMatchConfidence.CARD_TAIL, 14_560L, listOf(usdTx))
                is DedupDecision.MergeInto
        )

        val farBank = nearBank.copy(originalAmountMinor = 16_000L, sourceInstanceKey = "notif:b52")
        assertEquals(
            DedupDecision.BookConfirmed,
            DedupDecisionEngine.decide(farBank, 5L, AccountMatchConfidence.CARD_TAIL, 16_000L, listOf(usdTx))
        )
    }

    @Test
    fun `L3 cross-channel merges Taobao and Alipay notifications into one record`() {
        val taobaoExisting = existing(
            id = 60L,
            amountMinor = 12_900L,
            bookedMinor = 12_900L,
            merchant = "机械键盘",
            sourceChannel = SourceChannel.TAOBAO,
            sourceType = SourceType.NOTIFICATION,
            instanceKey = "notif:tb60"
        )
        val alipayIncoming = candidate(
            amountMinor = 12_900L,
            merchant = "支付宝",
            sourceChannel = SourceChannel.ALIPAY,
            captureChannel = CaptureChannel.NOTIFICATION,
            instanceKey = "notif:ali60",
            timeMs = t0 + 3_000L
        )
        val decision = DedupDecisionEngine.decide(
            incoming = alipayIncoming,
            incomingAccountId = 2L,
            incomingAccountConfidence = AccountMatchConfidence.CHANNEL_DEFAULT,
            incomingBaseEstimateOrConfirmedMinor = 12_900L,
            existingRecords = listOf(taobaoExisting)
        )
        assertTrue(decision is DedupDecision.MergeInto)
        val merge = decision as DedupDecision.MergeInto
        assertEquals(60L, merge.targetTransactionId)
        assertFalse(merge.upgradeMerchant)
    }
}
