package com.hajimiledger.app.data

import android.content.Context
import android.database.sqlite.SQLiteConstraintException
import androidx.test.core.app.ApplicationProvider
import com.hajimiledger.app.data.db.HajimiLedgerDatabase
import com.hajimiledger.app.data.db.MonthlySummaryRow
import com.hajimiledger.core.model.MoneyConstants
import com.hajimiledger.core.model.MoneyOverflowException
import com.hajimiledger.core.model.AccountType
import com.hajimiledger.core.model.CaptureChannel
import com.hajimiledger.core.model.CaptureStatus
import com.hajimiledger.core.model.CategoryKind
import com.hajimiledger.core.model.CurrencySpec
import com.hajimiledger.core.model.RateSource
import com.hajimiledger.core.model.ReviewReason
import com.hajimiledger.core.model.ReviewState
import com.hajimiledger.core.model.SourceChannel
import com.hajimiledger.core.model.SourceType
import com.hajimiledger.core.model.TransactionType
import com.hajimiledger.core.parser.classify.AccountMatchConfidence
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class LedgerRepositoryTest {

    private lateinit var database: HajimiLedgerDatabase
    private lateinit var repository: LedgerRepository
    private var fakeNowMs: Long = 1_767_000_000_000L

    @Before
    fun setUp() = runTest {
        val context = ApplicationProvider.getApplicationContext<Context>()
        database = HajimiLedgerDatabase.createInMemory(context)
        repository = LedgerRepository(database, clockEpochMs = { fakeNowMs })
        repository.ensureSeeded()
    }

    @After
    fun tearDown() {
        database.close()
    }

    @Test
    fun `seeding is idempotent and creates expected defaults`() = runTest {
        repository.ensureSeeded()

        val categories = database.categoryDao().findAll()
        assertEquals(17, categories.size)
        assertEquals(11, categories.count { it.kind == CategoryKind.EXPENSE.name })
        assertEquals(5, categories.count { it.kind == CategoryKind.INCOME.name })
        assertEquals(1, categories.count { it.kind == CategoryKind.REFUND.name })

        val accounts = repository.getActiveAccountBalances()
        assertEquals(3, accounts.size)
        assertEquals(1, accounts.count { it.isDefault })

        val rates = database.exchangeRateDao().findAll()
        assertEquals(7, rates.size)
        assertEquals(7_250_000L, database.exchangeRateDao().findByCurrency("USD")!!.rateToCnyMicros)
    }

    @Test
    fun `single source of truth SQL balance aggregation handles expense, income, refund, transfer, soft delete, restore, and calibration`() = runTest {
        val wechatId = repository.getActiveAccountBalances().first { it.type == AccountType.WECHAT.name }.id
        val alipayId = repository.getActiveAccountBalances().first { it.type == AccountType.ALIPAY.name }.id
        val foodCatId = database.categoryDao().findByKindAndName(CategoryKind.EXPENSE.name, "餐饮")!!.id
        val salaryCatId = database.categoryDao().findByKindAndName(CategoryKind.INCOME.name, "工资")!!.id
        val refundCatId = database.categoryDao().findByKindAndName(CategoryKind.REFUND.name, "退款")!!.id

        val monthStart = fakeNowMs - 10_000L
        val monthEnd = fakeNowMs + 100_000L

        // Income +1000.00 CNY to WeChat
        repository.recordManualTransaction(
            ManualTransactionRequest(
                type = TransactionType.INCOME,
                originalAmountMinor = 100_000L,
                originalCurrency = CurrencySpec.CNY,
                accountId = wechatId,
                categoryId = salaryCatId,
                occurredAtEpochMs = fakeNowMs
            )
        )
        // Expense -28.50 CNY from WeChat
        val expenseId = repository.recordManualTransaction(
            ManualTransactionRequest(
                type = TransactionType.EXPENSE,
                originalAmountMinor = 2_850L,
                originalCurrency = CurrencySpec.CNY,
                accountId = wechatId,
                categoryId = foodCatId,
                occurredAtEpochMs = fakeNowMs + 1_000L
            )
        )
        // Refund +8.50 CNY to WeChat
        repository.recordManualTransaction(
            ManualTransactionRequest(
                type = TransactionType.REFUND,
                originalAmountMinor = 850L,
                originalCurrency = CurrencySpec.CNY,
                accountId = wechatId,
                categoryId = refundCatId,
                occurredAtEpochMs = fakeNowMs + 2_000L
            )
        )
        // Transfer 200.00 CNY from WeChat -> Alipay (excluded from monthly income/expense)
        repository.recordManualTransaction(
            ManualTransactionRequest(
                type = TransactionType.TRANSFER,
                originalAmountMinor = 20_000L,
                originalCurrency = CurrencySpec.CNY,
                accountId = wechatId,
                targetAccountId = alipayId,
                targetAmountMinor = 20_000L,
                occurredAtEpochMs = fakeNowMs + 3_000L
            )
        )

        // WeChat: 0 + 100000 - 2850 + 850 - 20000 = 78000; Alipay: 0 + 20000 = 20000
        assertEquals(78_000L, repository.getAccountWithBalance(wechatId)!!.currentBalanceMinor)
        assertEquals(20_000L, repository.getAccountWithBalance(alipayId)!!.currentBalanceMinor)

        val summary = repository.getMonthlySummary(monthStart, monthEnd)
        assertEquals(2_850L, summary.totalExpenseMinor)
        assertEquals(100_000L, summary.totalIncomeMinor)
        assertEquals(850L, summary.totalRefundMinor)
        assertEquals(2_000L, summary.netExpenseMinor) // 28.50 - 8.50 = 20.00
        assertEquals(98_000L, summary.netBalanceMinor) // 1000.00 - 20.00 = 980.00

        // Soft delete expense -> balance +2850, netExpense becomes -850
        assertTrue(repository.softDeleteTransaction(expenseId))
        assertEquals(80_850L, repository.getAccountWithBalance(wechatId)!!.currentBalanceMinor)
        assertEquals(0L, repository.getMonthlySummary(monthStart, monthEnd).totalExpenseMinor)

        // Restore expense -> exact original balance restored
        assertTrue(repository.restoreTransaction(expenseId))
        assertEquals(78_000L, repository.getAccountWithBalance(wechatId)!!.currentBalanceMinor)
        assertEquals(2_850L, repository.getMonthlySummary(monthStart, monthEnd).totalExpenseMinor)

        // Balance calibration adjusts initialBalanceMinor without touching transactions
        repository.calibrateAccountBalance(wechatId, 80_000L)
        val calibrated = repository.getAccountWithBalance(wechatId)!!
        assertEquals(80_000L, calibrated.currentBalanceMinor)
        assertEquals(2_000L, calibrated.initialBalanceMinor)
    }

    @Test
    fun `updating reference exchange rate does not mutate historical transactions`() = runTest {
        val wechatId = repository.getActiveAccountBalances().first().id
        val aiCatId = database.categoryDao().findByKindAndName(CategoryKind.EXPENSE.name, "AI与订阅")!!.id

        val oldTxId = repository.recordManualTransaction(
            ManualTransactionRequest(
                type = TransactionType.EXPENSE,
                originalAmountMinor = 2_000L, // $20.00 @ 7.25 = ¥145.00
                originalCurrency = CurrencySpec.USD,
                accountId = wechatId,
                categoryId = aiCatId,
                merchantRaw = "OPENAI",
                merchantNormalized = "OpenAI",
                occurredAtEpochMs = fakeNowMs
            )
        )

        // Update reference USD rate to 8.00
        repository.updateReferenceRate(CurrencySpec.USD, 8_000_000L)

        // Historical transaction snapshot must remain immutable
        val oldTx = repository.getTransactionById(oldTxId)!!
        assertEquals(14_500L, oldTx.bookedAmountMinor)
        assertEquals(7_250_000L, oldTx.exchangeRateMicros)

        // New transaction picks up updated rate 8.00
        val newTxId = repository.recordManualTransaction(
            ManualTransactionRequest(
                type = TransactionType.EXPENSE,
                originalAmountMinor = 2_000L,
                originalCurrency = CurrencySpec.USD,
                accountId = wechatId,
                categoryId = aiCatId,
                occurredAtEpochMs = fakeNowMs + 5_000L
            )
        )
        val newTx = repository.getTransactionById(newTxId)!!
        assertEquals(16_000L, newTx.bookedAmountMinor)
        assertEquals(8_000_000L, newTx.exchangeRateMicros)
    }

    @Test
    fun `editing category on bank-confirmed foreign transaction preserves bank snapshot and learns merchant rule per type`() = runTest {
        val wechatId = repository.getActiveAccountBalances().first().id
        val aiCatId = database.categoryDao().findByKindAndName(CategoryKind.EXPENSE.name, "AI与订阅")!!.id
        val otherCatId = database.categoryDao().findByKindAndName(CategoryKind.EXPENSE.name, "其他支出")!!.id
        val refundCatId = database.categoryDao().findByKindAndName(CategoryKind.REFUND.name, "退款")!!.id

        val commitResult = repository.commitAutoCapture(
            AutoCaptureCommitRequest(
                type = TransactionType.EXPENSE,
                originalAmountMinor = 2_000L,
                originalCurrency = CurrencySpec.USD,
                bankConfirmedBaseMinor = 14_560L, // ¥145.60 -> derived 7.28
                accountId = wechatId,
                categoryId = otherCatId,
                merchantRaw = "OPENAI *CHATGPT",
                merchantNormalized = "OpenAI",
                occurredAtEpochMs = fakeNowMs,
                sourceType = SourceType.NOTIFICATION,
                sourceChannel = SourceChannel.FOREIGN_CARD,
                captureChannel = CaptureChannel.NOTIFICATION,
                packageName = "com.android.mms",
                rawTitle = "招商银行",
                rawContent = "消费USD20.00折合人民币145.60元",
                matchedRuleId = "foreign_bank_v1"
            )
        ) as AutoCommitResult.Booked

        // User edits category from 其他支出 -> AI与订阅 without changing amount
        repository.updateTransaction(
            UpdateTransactionRequest(
                transactionId = commitResult.transactionId,
                type = TransactionType.EXPENSE,
                originalAmountMinor = 2_000L,
                originalCurrency = CurrencySpec.USD,
                accountId = wechatId,
                categoryId = aiCatId,
                merchantRaw = "OPENAI *CHATGPT",
                merchantNormalized = "OpenAI",
                note = "ChatGPT Plus",
                occurredAtEpochMs = fakeNowMs
            )
        )

        val updated = repository.getTransactionById(commitResult.transactionId)!!
        assertEquals(14_560L, updated.bookedAmountMinor)
        assertEquals(7_280_000L, updated.exchangeRateMicros)
        assertEquals(RateSource.BANK_CONFIRMED.name, updated.rateSource)
        assertTrue(updated.isUserEdited)

        // Composite PK test: also insert a REFUND rule for same merchant "OpenAI" and verify EXPENSE rule is untouched
        val refundTxId = repository.recordManualTransaction(
            ManualTransactionRequest(
                type = TransactionType.REFUND,
                originalAmountMinor = 2_000L,
                originalCurrency = CurrencySpec.USD,
                accountId = wechatId,
                categoryId = refundCatId,
                merchantRaw = "OPENAI",
                merchantNormalized = "OpenAI",
                occurredAtEpochMs = fakeNowMs + 10_000L
            )
        )
        // Create a second refund category to trigger category change learning for REFUND
        val customRefundCatId = database.categoryDao().insert(
            com.hajimiledger.app.data.db.CategoryEntity(
                name = "订阅退款",
                kind = CategoryKind.REFUND.name,
                iconKey = "replay",
                isSystem = false,
                sortOrder = 2
            )
        )
        repository.updateTransaction(
            UpdateTransactionRequest(
                transactionId = refundTxId,
                type = TransactionType.REFUND,
                originalAmountMinor = 2_000L,
                originalCurrency = CurrencySpec.USD,
                accountId = wechatId,
                categoryId = customRefundCatId,
                merchantRaw = "OPENAI",
                merchantNormalized = "OpenAI",
                note = "",
                occurredAtEpochMs = fakeNowMs + 10_000L
            )
        )

        val expenseRule = repository.getMerchantCategoryRule("OpenAI", TransactionType.EXPENSE)
        val refundRule = repository.getMerchantCategoryRule("OpenAI", TransactionType.REFUND)
        assertNotNull(expenseRule)
        assertNotNull(refundRule)
        assertEquals(aiCatId, expenseRule!!.categoryId)
        assertEquals(customRefundCatId, refundRule!!.categoryId)
    }

    @Test
    fun `concurrent auto-capture with same externalTradeNo inserts once and soft-deleted trade is never resurrected`() = runTest {
        val wechatId = repository.getActiveAccountBalances().first().id
        val foodCatId = database.categoryDao().findByKindAndName(CategoryKind.EXPENSE.name, "餐饮")!!.id

        val request = AutoCaptureCommitRequest(
            type = TransactionType.EXPENSE,
            originalAmountMinor = 2_850L,
            originalCurrency = CurrencySpec.CNY,
            accountId = wechatId,
            categoryId = foodCatId,
            merchantRaw = "瑞幸咖啡",
            merchantNormalized = "瑞幸咖啡",
            occurredAtEpochMs = fakeNowMs,
            sourceType = SourceType.NOTIFICATION,
            sourceChannel = SourceChannel.WECHAT_PAY,
            captureChannel = CaptureChannel.NOTIFICATION,
            packageName = "com.tencent.mm",
            rawTitle = "微信支付",
            rawContent = "支付成功28.50元",
            matchedRuleId = "wechat_v1",
            externalTradeNamespace = "WECHAT_PAY",
            externalTradeNo = "42000019990001"
        )

        val results = (1..6).map {
            async(Dispatchers.Default) {
                repository.commitAutoCapture(request)
            }
        }.awaitAll()

        val booked = results.filterIsInstance<AutoCommitResult.Booked>()
        val ignoredDup = results.filterIsInstance<AutoCommitResult.IgnoredDuplicate>()
        assertEquals(1, booked.size)
        assertEquals(5, ignoredDup.size)

        // User clicks "撤回" -> soft deletes transaction
        val txId = booked.single().transactionId
        assertTrue(repository.softDeleteTransaction(txId))

        // Notification replays exact same tradeNo -> MUST NOT resurrect
        val replayResult = repository.commitAutoCapture(request)
        assertTrue(replayResult is AutoCommitResult.IgnoredDeletedTrade)
        assertEquals(txId, (replayResult as AutoCommitResult.IgnoredDeletedTrade).deletedTransactionId)
        assertTrue(repository.getTransactionById(txId)!!.isDeleted)

        // User can still explicitly restore the original soft-deleted row
        assertTrue(repository.restoreTransaction(txId))
        assertFalse(repository.getTransactionById(txId)!!.isDeleted)
    }

    @Test
    fun `tri-currency decoupled enrichment upgrades base CNY snapshot first then HKD account charge independently`() = runTest {
        val hkdCardId = repository.createAccount(
            name = "港币信用卡",
            type = AccountType.CREDIT_CARD,
            currency = CurrencySpec.HKD,
            initialBalanceMinor = 0L,
            matchKeywords = listOf("港币卡", "8899")
        )
        val aiCatId = database.categoryDao().findByKindAndName(CategoryKind.EXPENSE.name, "AI与订阅")!!.id

        // Step 1: Initial USD $20.00 capture on HKD card (estimated CNY 145.00, estimated HKD 155.91, NEEDS_REVIEW)
        val booked = repository.commitAutoCapture(
            AutoCaptureCommitRequest(
                type = TransactionType.EXPENSE,
                originalAmountMinor = 2_000L,
                originalCurrency = CurrencySpec.USD,
                accountId = hkdCardId,
                categoryId = aiCatId,
                merchantRaw = "OPENAI",
                merchantNormalized = "OpenAI",
                occurredAtEpochMs = fakeNowMs,
                sourceType = SourceType.NOTIFICATION,
                sourceChannel = SourceChannel.FOREIGN_CARD,
                captureChannel = CaptureChannel.NOTIFICATION,
                packageName = "com.android.mms",
                rawTitle = "银行通知",
                rawContent = "消费USD 20.00",
                matchedRuleId = "foreign_v1"
            )
        ) as AutoCommitResult.Booked

        assertEquals(ReviewState.NEEDS_REVIEW, booked.reviewState)
        val tx1 = repository.getTransactionById(booked.transactionId)!!
        assertEquals(14_500L, tx1.bookedAmountMinor)
        assertEquals(15_591L, tx1.accountDeltaMinor)
        assertEquals(ReviewReason.CROSS_CURRENCY_ACCOUNT_ESTIMATED.name, tx1.reviewReason)
        // NEEDS_REVIEW is immediately reflected in account balance
        assertEquals(-15_591L, repository.getAccountWithBalance(hkdCardId)!!.currentBalanceMinor)

        // Step 2: Bank event arrives with ONLY CNY confirmed amount (¥145.60)
        val merge1 = repository.commitAutoCapture(
            AutoCaptureCommitRequest(
                type = TransactionType.EXPENSE,
                originalAmountMinor = 2_000L,
                originalCurrency = CurrencySpec.USD,
                bankConfirmedBaseMinor = 14_560L,
                accountId = hkdCardId,
                categoryId = aiCatId,
                merchantRaw = "OPENAI",
                merchantNormalized = "OpenAI",
                occurredAtEpochMs = fakeNowMs + 15_000L,
                sourceType = SourceType.NOTIFICATION,
                sourceChannel = SourceChannel.BANK_APP,
                captureChannel = CaptureChannel.NOTIFICATION,
                packageName = "cmb.pb",
                rawTitle = "招行",
                rawContent = "折合人民币145.60",
                matchedRuleId = "bank_app_v1",
                enrichTargetTransactionId = booked.transactionId
            )
        )
        assertTrue(merge1 is AutoCommitResult.Merged)
        val tx2 = repository.getTransactionById(booked.transactionId)!!
        assertEquals(14_560L, tx2.bookedAmountMinor)
        assertEquals(RateSource.BANK_CONFIRMED.name, tx2.rateSource)
        // HKD account delta must NOT be overwritten by CNY amount, and review remains pending
        assertEquals(15_591L, tx2.accountDeltaMinor)
        assertEquals(ReviewState.NEEDS_REVIEW.name, tx2.reviewState)
        assertEquals(ReviewReason.CROSS_CURRENCY_ACCOUNT_ESTIMATED.name, tx2.reviewReason)

        // Step 3: Subsequent bank statement event brings actual HKD account charge HK$156.20 (15620)
        // Even though rateSource is already BANK_CONFIRMED, decoupled Path 2 MUST still update HKD delta!
        val merge2 = repository.commitAutoCapture(
            AutoCaptureCommitRequest(
                type = TransactionType.EXPENSE,
                originalAmountMinor = 2_000L,
                originalCurrency = CurrencySpec.USD,
                explicitAccountDeltaMinor = 15_620L,
                explicitAccountCurrency = CurrencySpec.HKD,
                accountId = hkdCardId,
                categoryId = aiCatId,
                merchantRaw = "OPENAI",
                merchantNormalized = "OpenAI",
                occurredAtEpochMs = fakeNowMs + 30_000L,
                sourceType = SourceType.NOTIFICATION,
                sourceChannel = SourceChannel.BANK_SMS,
                captureChannel = CaptureChannel.NOTIFICATION,
                packageName = "com.android.mms",
                rawTitle = "港币入账",
                rawContent = "入账HKD 156.20",
                matchedRuleId = "bank_sms_v1",
                enrichTargetTransactionId = booked.transactionId
            )
        )
        assertTrue(merge2 is AutoCommitResult.Merged)
        val tx3 = repository.getTransactionById(booked.transactionId)!!
        assertEquals(14_560L, tx3.bookedAmountMinor)
        assertEquals(15_620L, tx3.accountDeltaMinor)
        assertEquals(ReviewState.CONFIRMED.name, tx3.reviewState)
        assertNull(tx3.reviewReason)
        assertEquals(-15_620L, repository.getAccountWithBalance(hkdCardId)!!.currentBalanceMinor)
    }

    @Test
    fun `cross-currency transfer requires explicit target amount and auto-capture returns PendingUserInput when missing`() = runTest {
        val cnyId = repository.getActiveAccountBalances().first().id
        val usdId = repository.createAccount(
            name = "美元储蓄卡",
            type = AccountType.DEBIT_CARD,
            currency = CurrencySpec.USD
        )

        val pending = repository.commitAutoCapture(
            AutoCaptureCommitRequest(
                type = TransactionType.TRANSFER,
                originalAmountMinor = 72_500L, // ¥725.00 CNY
                originalCurrency = CurrencySpec.CNY,
                accountId = cnyId,
                targetAccountId = usdId,
                targetAmountMinor = null,
                merchantRaw = "购汇转账",
                merchantNormalized = "购汇转账",
                occurredAtEpochMs = fakeNowMs,
                sourceType = SourceType.NOTIFICATION,
                sourceChannel = SourceChannel.BANK_APP,
                captureChannel = CaptureChannel.NOTIFICATION,
                packageName = "cmb.pb",
                rawTitle = "购汇",
                rawContent = "转出725.00元",
                matchedRuleId = "bank_transfer_v1"
            )
        )
        assertTrue(pending is AutoCommitResult.PendingUserInput)
        // Balances remain untouched (zero row inserted into transactions)
        assertEquals(0L, repository.getAccountWithBalance(cnyId)!!.currentBalanceMinor)
        assertEquals(0L, repository.getAccountWithBalance(usdId)!!.currentBalanceMinor)

        // With explicit targetAmountMinor ($100.00 = 10000), transfer succeeds accurately
        repository.recordManualTransaction(
            ManualTransactionRequest(
                type = TransactionType.TRANSFER,
                originalAmountMinor = 72_500L,
                originalCurrency = CurrencySpec.CNY,
                accountId = cnyId,
                targetAccountId = usdId,
                targetAmountMinor = 10_000L,
                occurredAtEpochMs = fakeNowMs + 1_000L
            )
        )
        assertEquals(-72_500L, repository.getAccountWithBalance(cnyId)!!.currentBalanceMinor)
        assertEquals(10_000L, repository.getAccountWithBalance(usdId)!!.currentBalanceMinor)
    }

    @Test
    fun `review state machine keep, discard, and merge with reference redirection work atomically`() = runTest {
        val wechatId = repository.getActiveAccountBalances().first().id
        val foodCatId = database.categoryDao().findByKindAndName(CategoryKind.EXPENSE.name, "餐饮")!!.id

        val tx1 = (repository.commitAutoCapture(
            AutoCaptureCommitRequest(
                type = TransactionType.EXPENSE,
                originalAmountMinor = 990L,
                originalCurrency = CurrencySpec.CNY,
                accountId = wechatId,
                categoryId = foodCatId,
                merchantRaw = "财付通",
                merchantNormalized = "财付通",
                occurredAtEpochMs = fakeNowMs,
                sourceType = SourceType.NOTIFICATION,
                sourceChannel = SourceChannel.WECHAT_PAY,
                captureChannel = CaptureChannel.NOTIFICATION,
                packageName = "com.tencent.mm",
                rawTitle = "微信支付",
                rawContent = "支出9.90",
                matchedRuleId = "wx_notif_v1",
                sourceInstanceKey = "notif:1"
            )
        ) as AutoCommitResult.Booked).transactionId

        val tx2 = (repository.commitAutoCapture(
            AutoCaptureCommitRequest(
                type = TransactionType.EXPENSE,
                originalAmountMinor = 990L,
                originalCurrency = CurrencySpec.CNY,
                accountId = wechatId,
                categoryId = foodCatId,
                merchantRaw = "瑞幸咖啡",
                merchantNormalized = "瑞幸咖啡",
                occurredAtEpochMs = fakeNowMs + 2_000L,
                sourceType = SourceType.NOTIFICATION,
                sourceChannel = SourceChannel.WECHAT_PAY,
                captureChannel = CaptureChannel.NOTIFICATION,
                packageName = "com.tencent.mm",
                rawTitle = "微信支付",
                rawContent = "瑞幸咖啡 9.90",
                matchedRuleId = "wx_notif_v1",
                sourceInstanceKey = "notif:2",
                reviewState = ReviewState.NEEDS_REVIEW,
                reviewReason = ReviewReason.POSSIBLE_DUPLICATE,
                duplicateCandidateOfId = tx1
            )
        ) as AutoCommitResult.Booked).transactionId

        val tx3 = (repository.commitAutoCapture(
            AutoCaptureCommitRequest(
                type = TransactionType.EXPENSE,
                originalAmountMinor = 990L,
                originalCurrency = CurrencySpec.CNY,
                accountId = wechatId,
                categoryId = foodCatId,
                merchantRaw = "瑞幸咖啡",
                merchantNormalized = "瑞幸咖啡",
                occurredAtEpochMs = fakeNowMs + 4_000L,
                sourceType = SourceType.NOTIFICATION,
                sourceChannel = SourceChannel.WECHAT_PAY,
                captureChannel = CaptureChannel.NOTIFICATION,
                packageName = "com.tencent.mm",
                rawTitle = "微信支付",
                rawContent = "瑞幸咖啡 9.90",
                matchedRuleId = "wx_notif_v1",
                sourceInstanceKey = "notif:3",
                reviewState = ReviewState.NEEDS_REVIEW,
                reviewReason = ReviewReason.POSSIBLE_DUPLICATE,
                duplicateCandidateOfId = tx2
            )
        ) as AutoCommitResult.Booked).transactionId

        assertEquals(2, repository.observeNeedsReviewCount().first())

        // Merge tx2 into tx1 -> tx1 upgrades generic "财付通" to "瑞幸咖啡", tx2 soft-deleted, tx3 redirected to tx1
        repository.mergeReviewTransactionInto(sourceId = tx2, targetId = tx1)
        val mergedTarget = repository.getTransactionById(tx1)!!
        assertEquals("瑞幸咖啡", mergedTarget.merchantNormalized)
        assertEquals(SourceType.MERGED.name, mergedTarget.sourceType)
        assertTrue(repository.getTransactionById(tx2)!!.isDeleted)
        assertEquals(tx1, repository.getTransactionById(tx3)!!.duplicateCandidateOfId)

        // P1-1: Restoring a merged transaction MUST be rejected so it cannot double-count balance
        var restoreRejected = false
        try {
            repository.restoreTransaction(tx2)
        } catch (_: InvalidLedgerOperationException) {
            restoreRejected = true
        }
        assertTrue("Restoring MERGED_INTO_CANDIDATE must throw InvalidLedgerOperationException", restoreRejected)
        assertTrue(repository.getTransactionById(tx2)!!.isDeleted)

        // Keep tx3 as separate real second coffee -> both tx1 and tx3 remain in balance (-1980)
        repository.keepReviewTransactionSeparate(tx3)
        assertEquals(ReviewState.CONFIRMED.name, repository.getTransactionById(tx3)!!.reviewState)
        assertNull(repository.getTransactionById(tx3)!!.duplicateCandidateOfId)
        assertEquals(0, repository.observeNeedsReviewCount().first())
        assertEquals(-1_980L, repository.getAccountWithBalance(wechatId)!!.currentBalanceMinor)

        // Discard tx3 -> balance reverts to -990
        repository.discardReviewTransaction(tx3)
        assertEquals(-990L, repository.getAccountWithBalance(wechatId)!!.currentBalanceMinor)
    }

    @Test
    fun `L3 linkage rejects incompatible channels, mismatched amounts, conflicting merchants, and expired windows`() = runTest {
        val wechatId = repository.getActiveAccountBalances().first { it.type == AccountType.WECHAT.name }.id
        val alipayId = repository.getActiveAccountBalances().first { it.type == AccountType.ALIPAY.name }.id
        val foodCatId = database.categoryDao().findByKindAndName(CategoryKind.EXPENSE.name, "餐饮")!!.id

        val wxTxId = (repository.commitAutoCapture(
            AutoCaptureCommitRequest(
                type = TransactionType.EXPENSE,
                originalAmountMinor = 2_850L,
                originalCurrency = CurrencySpec.CNY,
                accountId = wechatId,
                categoryId = foodCatId,
                merchantRaw = "瑞幸咖啡",
                merchantNormalized = "瑞幸咖啡",
                occurredAtEpochMs = fakeNowMs,
                sourceType = SourceType.NOTIFICATION,
                sourceChannel = SourceChannel.WECHAT_PAY,
                captureChannel = CaptureChannel.NOTIFICATION,
                packageName = "com.tencent.mm",
                rawTitle = "微信支付",
                rawContent = "瑞幸咖啡 28.50",
                matchedRuleId = "wx_v1"
            )
        ) as AutoCommitResult.Booked).transactionId

        // 1. Incompatible channel (WeChat vs Alipay) -> even if caller passes enrichTargetTransactionId, MUST NOT merge
        val alipayRes = repository.commitAutoCapture(
            AutoCaptureCommitRequest(
                type = TransactionType.EXPENSE,
                originalAmountMinor = 2_850L,
                originalCurrency = CurrencySpec.CNY,
                accountId = alipayId,
                categoryId = foodCatId,
                merchantRaw = "瑞幸咖啡",
                merchantNormalized = "瑞幸咖啡",
                occurredAtEpochMs = fakeNowMs + 5_000L,
                sourceType = SourceType.NOTIFICATION,
                sourceChannel = SourceChannel.ALIPAY,
                captureChannel = CaptureChannel.NOTIFICATION,
                packageName = "com.eg.android.AlipayGphone",
                rawTitle = "支付宝",
                rawContent = "瑞幸咖啡 28.50",
                matchedRuleId = "ali_v1",
                enrichTargetTransactionId = wxTxId
            )
        )
        assertTrue(alipayRes is AutoCommitResult.Booked)

        // 2. Conflicting specific merchant (星巴克 vs 瑞幸咖啡) on Bank SMS -> MUST NOT merge
        val conflictMerchantRes = repository.commitAutoCapture(
            AutoCaptureCommitRequest(
                type = TransactionType.EXPENSE,
                originalAmountMinor = 2_850L,
                originalCurrency = CurrencySpec.CNY,
                accountId = wechatId,
                categoryId = foodCatId,
                merchantRaw = "星巴克",
                merchantNormalized = "星巴克",
                occurredAtEpochMs = fakeNowMs + 10_000L,
                sourceType = SourceType.NOTIFICATION,
                sourceChannel = SourceChannel.BANK_SMS,
                captureChannel = CaptureChannel.NOTIFICATION,
                packageName = "com.android.mms",
                rawTitle = "招行",
                rawContent = "星巴克 28.50",
                matchedRuleId = "bank_v1",
                enrichTargetTransactionId = wxTxId
            )
        )
        assertTrue(conflictMerchantRes is AutoCommitResult.Booked)

        // 3. Mismatched amount (29.00 vs 28.50) -> MUST NOT merge
        val mismatchAmtRes = repository.commitAutoCapture(
            AutoCaptureCommitRequest(
                type = TransactionType.EXPENSE,
                originalAmountMinor = 2_900L,
                originalCurrency = CurrencySpec.CNY,
                accountId = wechatId,
                categoryId = foodCatId,
                merchantRaw = "财付通",
                merchantNormalized = "财付通",
                occurredAtEpochMs = fakeNowMs + 12_000L,
                sourceType = SourceType.NOTIFICATION,
                sourceChannel = SourceChannel.BANK_SMS,
                captureChannel = CaptureChannel.NOTIFICATION,
                packageName = "com.android.mms",
                rawTitle = "招行",
                rawContent = "财付通 29.00",
                matchedRuleId = "bank_v1",
                enrichTargetTransactionId = wxTxId
            )
        )
        assertTrue(mismatchAmtRes is AutoCommitResult.Booked)

        // 4. Expired window (120_001 ms > 120_000 ms) -> MUST NOT merge
        val expiredRes = repository.commitAutoCapture(
            AutoCaptureCommitRequest(
                type = TransactionType.EXPENSE,
                originalAmountMinor = 2_850L,
                originalCurrency = CurrencySpec.CNY,
                accountId = wechatId,
                categoryId = foodCatId,
                merchantRaw = "财付通",
                merchantNormalized = "财付通",
                occurredAtEpochMs = fakeNowMs + 120_001L,
                sourceType = SourceType.NOTIFICATION,
                sourceChannel = SourceChannel.BANK_SMS,
                captureChannel = CaptureChannel.NOTIFICATION,
                packageName = "com.android.mms",
                rawTitle = "招行",
                rawContent = "财付通 28.50",
                matchedRuleId = "bank_v1",
                enrichTargetTransactionId = wxTxId
            )
        )
        assertTrue(expiredRes is AutoCommitResult.Booked)

        // 5. Extreme Long timestamp boundary check does not overflow
        assertFalse(CrossChannelLinkagePolicy.isWithinWindow(Long.MIN_VALUE, Long.MAX_VALUE))
        assertTrue(CrossChannelLinkagePolicy.isWithinWindow(Long.MAX_VALUE, Long.MAX_VALUE - 120_000L))
        assertFalse(CrossChannelLinkagePolicy.isWithinWindow(Long.MAX_VALUE, Long.MAX_VALUE - 120_001L))

        // 6. Incoming sourceType = MANUAL / MERGED / mismatched captureChannel MUST be rejected at entry and policy
        assertFalse(
            CrossChannelLinkagePolicy.isCompatibleLinkage(
                existingSourceType = SourceType.NOTIFICATION,
                existingSourceChannel = SourceChannel.WECHAT_PAY,
                incomingSourceType = SourceType.MANUAL,
                incomingCaptureChannel = CaptureChannel.NOTIFICATION,
                incomingSourceChannel = SourceChannel.BANK_SMS
            )
        )
        assertFalse(
            CrossChannelLinkagePolicy.isCompatibleLinkage(
                existingSourceType = SourceType.NOTIFICATION,
                existingSourceChannel = SourceChannel.WECHAT_PAY,
                incomingSourceType = SourceType.MERGED,
                incomingCaptureChannel = CaptureChannel.NOTIFICATION,
                incomingSourceChannel = SourceChannel.BANK_SMS
            )
        )
        var manualSourceRejected = false
        try {
            repository.commitAutoCapture(
                AutoCaptureCommitRequest(
                    type = TransactionType.EXPENSE,
                    originalAmountMinor = 2_850L,
                    originalCurrency = CurrencySpec.CNY,
                    accountId = wechatId,
                    categoryId = foodCatId,
                    merchantRaw = "财付通",
                    merchantNormalized = "财付通",
                    occurredAtEpochMs = fakeNowMs + 2_000L,
                    sourceType = SourceType.MANUAL,
                    sourceChannel = SourceChannel.BANK_SMS,
                    captureChannel = CaptureChannel.NOTIFICATION,
                    packageName = "com.android.mms",
                    rawTitle = "招行",
                    rawContent = "财付通 28.50",
                    matchedRuleId = "bank_v1"
                )
            )
        } catch (_: InvalidLedgerOperationException) {
            manualSourceRejected = true
        }
        assertTrue("commitAutoCapture must reject SourceType.MANUAL", manualSourceRejected)
    }

    @Test
    fun `L3 multi-candidate ambiguity refuses auto-merge and flags AMBIGUOUS_MERGE_CANDIDATE`() = runTest {
        val wechatId = repository.getActiveAccountBalances().first().id
        val foodCatId = database.categoryDao().findByKindAndName(CategoryKind.EXPENSE.name, "餐饮")!!.id

        // Two distinct WeChat expenses of ¥15.00 within 10s (e.g. two separate coffees)
        repository.commitAutoCapture(
            AutoCaptureCommitRequest(
                type = TransactionType.EXPENSE,
                originalAmountMinor = 1_500L,
                originalCurrency = CurrencySpec.CNY,
                accountId = wechatId,
                categoryId = foodCatId,
                merchantRaw = "瑞幸咖啡",
                merchantNormalized = "瑞幸咖啡",
                occurredAtEpochMs = fakeNowMs,
                sourceType = SourceType.NOTIFICATION,
                sourceChannel = SourceChannel.WECHAT_PAY,
                captureChannel = CaptureChannel.NOTIFICATION,
                packageName = "com.tencent.mm",
                rawTitle = "微信支付",
                rawContent = "瑞幸咖啡 15.00",
                matchedRuleId = "wx_v1",
                sourceInstanceKey = "notif:c1"
            )
        )
        repository.commitAutoCapture(
            AutoCaptureCommitRequest(
                type = TransactionType.EXPENSE,
                originalAmountMinor = 1_500L,
                originalCurrency = CurrencySpec.CNY,
                accountId = wechatId,
                categoryId = foodCatId,
                merchantRaw = "瑞幸咖啡",
                merchantNormalized = "瑞幸咖啡",
                occurredAtEpochMs = fakeNowMs + 5_000L,
                sourceType = SourceType.NOTIFICATION,
                sourceChannel = SourceChannel.WECHAT_PAY,
                captureChannel = CaptureChannel.NOTIFICATION,
                packageName = "com.tencent.mm",
                rawTitle = "微信支付",
                rawContent = "瑞幸咖啡 15.00",
                matchedRuleId = "wx_v1",
                sourceInstanceKey = "notif:c2"
            )
        )

        // Bank SMS arrives with generic "财付通 15.00" matching BOTH WeChat candidates -> MUST NOT guess-merge!
        val bankResult = repository.commitAutoCapture(
            AutoCaptureCommitRequest(
                type = TransactionType.EXPENSE,
                originalAmountMinor = 1_500L,
                originalCurrency = CurrencySpec.CNY,
                accountId = wechatId,
                categoryId = foodCatId,
                merchantRaw = "财付通",
                merchantNormalized = "财付通",
                occurredAtEpochMs = fakeNowMs + 8_000L,
                sourceType = SourceType.NOTIFICATION,
                sourceChannel = SourceChannel.BANK_SMS,
                captureChannel = CaptureChannel.NOTIFICATION,
                packageName = "com.android.mms",
                rawTitle = "招行",
                rawContent = "财付通 15.00",
                matchedRuleId = "bank_v1"
            )
        ) as AutoCommitResult.Booked

        assertEquals(ReviewState.NEEDS_REVIEW, bankResult.reviewState)
        val saved = repository.getTransactionById(bankResult.transactionId)!!
        assertEquals(ReviewReason.AMBIGUOUS_MERGE_CANDIDATE.name, saved.reviewReason)
    }

    @Test
    fun `partial unique index exists in SQLite and enforces uniqueness across independent Repository instances and soft-deleted rows`() = runTest {
        // 1. Directly inspect sqlite_master DDL to verify partial unique index definition
        var indexSql: String? = null
        database.openHelper.readableDatabase.query(
            "SELECT sql FROM sqlite_master WHERE type = 'index' AND name = 'idx_tx_unique_external_trade'"
        ).use { cursor ->
            if (cursor.moveToFirst()) {
                indexSql = cursor.getString(0)
            }
        }
        assertNotNull("idx_tx_unique_external_trade must exist in sqlite_master", indexSql)
        assertTrue(indexSql!!.contains("UNIQUE INDEX", ignoreCase = true))
        assertTrue(indexSql!!.contains("WHERE externalTradeNamespace IS NOT NULL AND externalTradeNo IS NOT NULL"))
        assertFalse("Index must NOT filter isDeleted so undone trades remain uniquely reserved", indexSql!!.contains("isDeleted"))

        // 2. Two independent LedgerRepository instances (separate Mutexes!) racing on the same externalTradeNo
        val repoA = LedgerRepository(database, clockEpochMs = { fakeNowMs })
        val repoB = LedgerRepository(database, clockEpochMs = { fakeNowMs })
        val wechatId = repository.getActiveAccountBalances().first().id
        val foodCatId = database.categoryDao().findByKindAndName(CategoryKind.EXPENSE.name, "餐饮")!!.id

        val req = AutoCaptureCommitRequest(
            type = TransactionType.EXPENSE,
            originalAmountMinor = 3_200L,
            originalCurrency = CurrencySpec.CNY,
            accountId = wechatId,
            categoryId = foodCatId,
            merchantRaw = "麦当劳",
            merchantNormalized = "麦当劳",
            occurredAtEpochMs = fakeNowMs,
            sourceType = SourceType.NOTIFICATION,
            sourceChannel = SourceChannel.ALIPAY,
            captureChannel = CaptureChannel.NOTIFICATION,
            packageName = "com.eg.android.AlipayGphone",
            rawTitle = "支付宝",
            rawContent = "麦当劳 32.00",
            matchedRuleId = "ali_v1",
            externalTradeNamespace = "ALIPAY",
            externalTradeNo = "202612300001"
        )

        val results = listOf(
            async(Dispatchers.IO) { repoA.commitAutoCapture(req) },
            async(Dispatchers.IO) { repoB.commitAutoCapture(req) }
        ).awaitAll()

        val booked = results.filterIsInstance<AutoCommitResult.Booked>()
        assertEquals(1, booked.size)
        val insertedId = booked.single().transactionId

        // 3. Soft-delete row, then directly attempt raw DAO insert with same (namespace, tradeNo) -> MUST hit SQLiteConstraintException
        assertTrue(repoA.softDeleteTransaction(insertedId))
        val deletedRow = database.transactionDao().findById(insertedId)!!
        var constraintThrown = false
        try {
            database.transactionDao().insert(deletedRow.copy(id = 0L, isDeleted = false))
        } catch (_: SQLiteConstraintException) {
            constraintThrown = true
        }
        assertTrue("SQLite partial unique index must reject duplicate externalTradeNo even when existing row is soft-deleted", constraintThrown)
    }

    @Test
    fun `MonthlySummaryRow rejects Long subtraction overflow and multi-transaction large sums remain exact`() = runTest {
        val wechatId = repository.getActiveAccountBalances().first().id
        val salaryCatId = database.categoryDao().findByKindAndName(CategoryKind.INCOME.name, "工资")!!.id
        val large = 50_000_000_000_000L // 50% of MAX_AMOUNT_MINOR (5e13)

        repeat(4) { idx ->
            repository.recordManualTransaction(
                ManualTransactionRequest(
                    type = TransactionType.INCOME,
                    originalAmountMinor = large,
                    originalCurrency = CurrencySpec.CNY,
                    accountId = wechatId,
                    categoryId = salaryCatId,
                    occurredAtEpochMs = fakeNowMs + idx * 1_000L
                )
            )
        }
        assertEquals(large * 4L, repository.getAccountWithBalance(wechatId)!!.currentBalanceMinor)
        assertEquals(large * 4L, repository.getMonthlySummary(fakeNowMs - 1_000L, fakeNowMs + 10_000L).totalIncomeMinor)

        // Direct Long subtraction overflow protection on MonthlySummaryRow
        var overflowCaught = false
        try {
            MonthlySummaryRow(
                totalExpenseMinor = Long.MAX_VALUE,
                totalIncomeMinor = 0L,
                totalRefundMinor = -1L
            ).netExpenseMinor
        } catch (_: MoneyOverflowException) {
            overflowCaught = true
        }
        assertTrue("MonthlySummaryRow.netExpenseMinor must throw MoneyOverflowException on overflow", overflowCaught)
    }

    @Test
    fun `L3 cross-currency bank CNY notification within 5 percent merges into USD booking and rejects beyond 5 percent`() = runTest {
        val cnyCardId = repository.createAccount(
            name = "招行双币卡",
            type = AccountType.CREDIT_CARD,
            currency = CurrencySpec.CNY,
            matchKeywords = listOf("招行", "1234")
        )
        val aiCatId = database.categoryDao().findByKindAndName(CategoryKind.EXPENSE.name, "AI与订阅")!!.id

        val usdBooked = repository.commitAutoCapture(
            AutoCaptureCommitRequest(
                type = TransactionType.EXPENSE,
                originalAmountMinor = 2_000L, // $20.00 -> estimated ¥145.00
                originalCurrency = CurrencySpec.USD,
                accountId = cnyCardId,
                categoryId = aiCatId,
                merchantRaw = "OPENAI",
                merchantNormalized = "OpenAI",
                occurredAtEpochMs = fakeNowMs,
                sourceType = SourceType.NOTIFICATION,
                sourceChannel = SourceChannel.FOREIGN_CARD,
                captureChannel = CaptureChannel.NOTIFICATION,
                packageName = "com.android.mms",
                rawTitle = "境外消费",
                rawContent = "OPENAI USD 20.00",
                matchedRuleId = "foreign_v1"
            )
        ) as AutoCommitResult.Booked

        // Out-of-tolerance CNY bank SMS (¥160.00 vs estimated ¥145.00 => ~9.4% diff > 5%) MUST NOT merge
        val farCny = repository.commitAutoCapture(
            AutoCaptureCommitRequest(
                type = TransactionType.EXPENSE,
                originalAmountMinor = 16_000L,
                originalCurrency = CurrencySpec.CNY,
                accountId = cnyCardId,
                categoryId = aiCatId,
                merchantRaw = "境外消费",
                merchantNormalized = "境外消费",
                occurredAtEpochMs = fakeNowMs + 5_000L,
                sourceType = SourceType.NOTIFICATION,
                sourceChannel = SourceChannel.BANK_SMS,
                captureChannel = CaptureChannel.NOTIFICATION,
                packageName = "com.android.mms",
                rawTitle = "招行",
                rawContent = "入账人民币160.00",
                matchedRuleId = "bank_v1"
            )
        )
        assertTrue(farCny is AutoCommitResult.Booked)

        // Within-tolerance CNY bank SMS (¥145.60 vs estimated ¥145.00 => 0.41% <= 5%) auto-merges and upgrades snapshot
        val nearCny = repository.commitAutoCapture(
            AutoCaptureCommitRequest(
                type = TransactionType.EXPENSE,
                originalAmountMinor = 14_560L,
                originalCurrency = CurrencySpec.CNY,
                accountId = cnyCardId,
                categoryId = aiCatId,
                merchantRaw = "境外消费",
                merchantNormalized = "境外消费",
                occurredAtEpochMs = fakeNowMs + 10_000L,
                sourceType = SourceType.NOTIFICATION,
                sourceChannel = SourceChannel.BANK_SMS,
                captureChannel = CaptureChannel.NOTIFICATION,
                packageName = "com.android.mms",
                rawTitle = "招行",
                rawContent = "入账人民币145.60",
                matchedRuleId = "bank_v1"
            )
        )
        assertTrue(nearCny is AutoCommitResult.Merged)
        assertEquals(usdBooked.transactionId, (nearCny as AutoCommitResult.Merged).transactionId)

        val upgraded = repository.getTransactionById(usdBooked.transactionId)!!
        assertEquals(14_560L, upgraded.bookedAmountMinor)
        assertEquals(14_560L, upgraded.accountDeltaMinor)
        assertEquals(7_280_000L, upgraded.exchangeRateMicros)
        assertEquals(RateSource.BANK_CONFIRMED.name, upgraded.rateSource)
    }

    @Test
    fun `shared generic merchant 快捷支付 merges cleanly with specific WeChat merchant in Repository`() = runTest {
        val wechatId = repository.getActiveAccountBalances().first().id
        val foodCatId = database.categoryDao().findByKindAndName(CategoryKind.EXPENSE.name, "餐饮")!!.id

        val bankTx = repository.commitAutoCapture(
            AutoCaptureCommitRequest(
                type = TransactionType.EXPENSE,
                originalAmountMinor = 2_850L,
                originalCurrency = CurrencySpec.CNY,
                accountId = wechatId,
                categoryId = foodCatId,
                merchantRaw = "快捷支付",
                merchantNormalized = "快捷支付",
                occurredAtEpochMs = fakeNowMs,
                sourceType = SourceType.NOTIFICATION,
                sourceChannel = SourceChannel.BANK_SMS,
                captureChannel = CaptureChannel.NOTIFICATION,
                packageName = "com.android.mms",
                rawTitle = "招行",
                rawContent = "快捷支付支出28.50元",
                matchedRuleId = "domestic_bank_v1"
            )
        ) as AutoCommitResult.Booked

        val wxMerge = repository.commitAutoCapture(
            AutoCaptureCommitRequest(
                type = TransactionType.EXPENSE,
                originalAmountMinor = 2_850L,
                originalCurrency = CurrencySpec.CNY,
                accountId = wechatId,
                categoryId = foodCatId,
                merchantRaw = "瑞幸咖啡",
                merchantNormalized = "瑞幸咖啡",
                occurredAtEpochMs = fakeNowMs + 3_000L,
                sourceType = SourceType.ACCESSIBILITY,
                sourceChannel = SourceChannel.WECHAT_PAY,
                captureChannel = CaptureChannel.ACCESSIBILITY,
                packageName = "com.tencent.mm",
                rawTitle = "支付成功",
                rawContent = "瑞幸咖啡 ¥28.50",
                matchedRuleId = "wechat_accessibility_v1",
                upgradeMerchantIfBetter = true
            )
        )
        assertTrue(wxMerge is AutoCommitResult.Merged)
        assertEquals(bankTx.transactionId, (wxMerge as AutoCommitResult.Merged).transactionId)
        assertEquals("瑞幸咖啡", repository.getTransactionById(bankTx.transactionId)!!.merchantNormalized)
    }

    @Test
    fun `Repository L3 account upgrade strictly enforces persisted accountMatchConfidence rank`() = runTest {
        val wechatId = repository.getActiveAccountBalances().first { it.type == AccountType.WECHAT.name }.id
        val cmbCardId = repository.createAccount(
            name = "招商银行储蓄卡",
            type = AccountType.DEBIT_CARD,
            currency = CurrencySpec.CNY,
            matchKeywords = listOf("招行", "8848")
        )
        val foodCatId = database.categoryDao().findByKindAndName(CategoryKind.EXPENSE.name, "餐饮")!!.id

        // 1. WeChat booked initially with CHANNEL_DEFAULT confidence
        val wxTx = repository.commitAutoCapture(
            AutoCaptureCommitRequest(
                type = TransactionType.EXPENSE,
                originalAmountMinor = 2_850L,
                originalCurrency = CurrencySpec.CNY,
                accountId = wechatId,
                categoryId = foodCatId,
                merchantRaw = "瑞幸咖啡",
                merchantNormalized = "瑞幸咖啡",
                occurredAtEpochMs = fakeNowMs,
                sourceType = SourceType.ACCESSIBILITY,
                sourceChannel = SourceChannel.WECHAT_PAY,
                captureChannel = CaptureChannel.ACCESSIBILITY,
                packageName = "com.tencent.mm",
                rawTitle = "支付成功",
                rawContent = "瑞幸咖啡 ¥28.50",
                matchedRuleId = "wx_acc_v1",
                accountMatchConfidence = AccountMatchConfidence.CHANNEL_DEFAULT
            )
        ) as AutoCommitResult.Booked

        // 2. Bank SMS arrives with CARD_TAIL confidence -> upgrades accountId from wechatId to cmbCardId
        val bankMerge = repository.commitAutoCapture(
            AutoCaptureCommitRequest(
                type = TransactionType.EXPENSE,
                originalAmountMinor = 2_850L,
                originalCurrency = CurrencySpec.CNY,
                accountId = cmbCardId,
                categoryId = foodCatId,
                merchantRaw = "财付通",
                merchantNormalized = "财付通",
                occurredAtEpochMs = fakeNowMs + 3_000L,
                sourceType = SourceType.NOTIFICATION,
                sourceChannel = SourceChannel.BANK_SMS,
                captureChannel = CaptureChannel.NOTIFICATION,
                packageName = "com.android.mms",
                rawTitle = "招行",
                rawContent = "尾号8848支出28.50",
                matchedRuleId = "bank_v1",
                accountMatchConfidence = AccountMatchConfidence.CARD_TAIL
            )
        )
        assertTrue(bankMerge is AutoCommitResult.Merged)
        val afterBank = repository.getTransactionById(wxTx.transactionId)!!
        assertEquals(cmbCardId, afterBank.accountId)
        assertEquals(AccountMatchConfidence.CARD_TAIL.name, afterBank.accountMatchConfidence)

        // 3. Lower-confidence Meituan notification tries to overwrite accountId with upgradeAccountIfBetter=true -> MUST NOT downgrade!
        val meituanMerge = repository.commitAutoCapture(
            AutoCaptureCommitRequest(
                type = TransactionType.EXPENSE,
                originalAmountMinor = 2_850L,
                originalCurrency = CurrencySpec.CNY,
                accountId = wechatId,
                categoryId = foodCatId,
                merchantRaw = "瑞幸咖啡",
                merchantNormalized = "瑞幸咖啡",
                occurredAtEpochMs = fakeNowMs + 5_000L,
                sourceType = SourceType.NOTIFICATION,
                sourceChannel = SourceChannel.MEITUAN,
                captureChannel = CaptureChannel.NOTIFICATION,
                packageName = "com.sankuai.meituan",
                rawTitle = "美团",
                rawContent = "支付成功28.50",
                matchedRuleId = "mt_v1",
                accountMatchConfidence = AccountMatchConfidence.PAYMENT_METHOD_KEYWORD,
                upgradeAccountIfBetter = true
            )
        )
        assertTrue(meituanMerge is AutoCommitResult.Merged)
        val afterMeituan = repository.getTransactionById(wxTx.transactionId)!!
        assertEquals("Higher persisted CARD_TAIL confidence must not be downgraded", cmbCardId, afterMeituan.accountId)
        assertEquals(AccountMatchConfidence.CARD_TAIL.name, afterMeituan.accountMatchConfidence)
    }

    @Test
    fun `capture logs sanitize sensitive numbers and roll retention at 300 rows`() = runTest {
        for (i in 1..305) {
            fakeNowMs += 10L
            repository.recordCaptureLog(
                channel = CaptureChannel.NOTIFICATION,
                packageName = "com.android.mms",
                title = "招行卡6225880123456789",
                content = "手机号13812345678消费第${i}笔",
                status = CaptureStatus.IGNORED_FILTER,
                reason = "test_$i"
            )
        }
        val logs = database.captureLogDao().findRecentOnce(500)
        assertEquals(300, logs.size)
        assertEquals("招行卡6225****6789", logs.first().title)
        assertEquals("手机号138****5678消费第305笔", logs.first().content)
        assertEquals("test_305", logs.first().reason)
        assertEquals("test_6", logs.last().reason)
    }
}
