package com.hajimiledger.core.parser

import com.hajimiledger.core.model.CaptureChannel
import com.hajimiledger.core.model.CurrencySpec
import com.hajimiledger.core.model.SourceChannel
import com.hajimiledger.core.model.TransactionType
import com.hajimiledger.core.model.UnsupportedCurrencyException
import org.junit.Assert.assertEquals
import org.junit.Test

class CaptureContractsTest {

    @Test
    fun `creates valid RawCaptureEvent and ParsedTransactionCandidate`() {
        val event = RawCaptureEvent(
            channel = CaptureChannel.NOTIFICATION,
            packageName = "com.tencent.mm",
            title = "微信支付",
            text = "微信支付凭证：已支付¥28.50",
            occurredAtEpochMs = 1_700_000_000_000L,
            sourceInstanceKey = "0|com.tencent.mm|101|null|1000@1700000000000"
        )
        assertEquals("com.tencent.mm", event.packageName)

        val candidate = ParsedTransactionCandidate(
            type = TransactionType.EXPENSE,
            originalAmountMinor = 2850L,
            originalCurrency = CurrencySpec.CNY,
            merchantRaw = "瑞幸咖啡",
            merchantNormalized = "瑞幸咖啡",
            sourceChannel = SourceChannel.WECHAT_PAY,
            captureChannel = CaptureChannel.NOTIFICATION,
            externalTradeNamespace = "WECHAT_PAY",
            externalTradeNo = "420000199920261230001",
            sourceInstanceKey = event.sourceInstanceKey,
            occurredAtEpochMs = event.occurredAtEpochMs,
            matchedRuleId = "wechat_notification_v1"
        )
        assertEquals(2850L, candidate.originalAmountMinor)
    }

    @Test(expected = IllegalArgumentException::class)
    fun `rejects unpaired externalTradeNo without namespace`() {
        ParsedTransactionCandidate(
            type = TransactionType.EXPENSE,
            originalAmountMinor = 100L,
            originalCurrency = CurrencySpec.CNY,
            merchantRaw = "Test",
            merchantNormalized = "Test",
            sourceChannel = SourceChannel.ALIPAY,
            captureChannel = CaptureChannel.NOTIFICATION,
            externalTradeNamespace = null,
            externalTradeNo = "TRADE123",
            occurredAtEpochMs = 1_700_000_000_000L,
            matchedRuleId = "alipay_v1"
        )
    }

    @Test(expected = UnsupportedCurrencyException::class)
    fun `rejects unsupported accountCurrencyCode when account confirmed minor provided`() {
        ParsedTransactionCandidate(
            type = TransactionType.EXPENSE,
            originalAmountMinor = 2000L,
            originalCurrency = CurrencySpec.USD,
            accountCurrencyConfirmedMinor = 15591L,
            accountCurrencyCode = "XXX",
            merchantRaw = "OPENAI",
            merchantNormalized = "OpenAI",
            sourceChannel = SourceChannel.FOREIGN_CARD,
            captureChannel = CaptureChannel.NOTIFICATION,
            occurredAtEpochMs = 1_700_000_000_000L,
            matchedRuleId = "foreign_v1"
        )
    }

    @Test(expected = IllegalArgumentException::class)
    fun `rejects blank packageName in RawCaptureEvent`() {
        RawCaptureEvent(
            channel = CaptureChannel.NOTIFICATION,
            packageName = "   ",
            title = "Title",
            text = "Text",
            occurredAtEpochMs = 1000L
        )
    }
}
