package com.hajimiledger.app

import android.content.Context
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.test.core.app.ApplicationProvider
import com.hajimiledger.app.data.AppPreferences
import com.hajimiledger.app.data.AppPreferencesStore
import com.hajimiledger.app.data.AppThemeStyle
import com.hajimiledger.app.data.LedgerAnalytics
import com.hajimiledger.app.data.LedgerRepository
import com.hajimiledger.app.data.ManualTransactionRequest
import com.hajimiledger.app.data.db.AccountWithBalanceRow
import com.hajimiledger.app.data.db.CategoryEntity
import com.hajimiledger.app.data.db.ExchangeRateEntity
import com.hajimiledger.app.data.db.HajimiLedgerDatabase
import com.hajimiledger.app.data.db.TransactionEntity
import com.hajimiledger.app.ui.parseSignedAmountInputToMinor
import com.hajimiledger.core.model.AccountType
import com.hajimiledger.core.model.CategoryKind
import com.hajimiledger.core.model.CurrencySpec
import com.hajimiledger.core.model.TransactionType
import java.io.File
import java.time.YearMonth
import java.time.ZoneOffset
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class Phase5AnalyticsAndThemeTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    private lateinit var database: HajimiLedgerDatabase
    private lateinit var repository: LedgerRepository
    private val fakeNow = 1_767_100_000_000L

    @Before
    fun setUp() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        database = HajimiLedgerDatabase.createInMemory(context)
        repository = LedgerRepository(database, clockEpochMs = { fakeNow })
    }

    @After
    fun tearDown() {
        database.close()
    }

    @Test
    fun `AppPreferencesStore persists all 4 theme styles and dynamic color`() = runTest {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        try {
            val ds = PreferenceDataStoreFactory.create(
                scope = scope,
                produceFile = { File(tempFolder.root, "phase5_theme_prefs.preferences_pb") }
            )
            val store = AppPreferencesStore(ds)

            val initial = store.preferencesFlow.first()
            assertEquals(AppThemeStyle.WARM_CREAM, initial.themeStyle)
            assertFalse(initial.useDynamicColor)

            for (style in AppThemeStyle.entries) {
                store.setThemeStyle(style)
                assertEquals(style, store.preferencesFlow.first().themeStyle)
            }

            store.setUseDynamicColor(true)
            assertTrue(store.preferencesFlow.first().useDynamicColor)
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun `LedgerAnalytics computes exact category breakdown, daily trend, foreign summary, and net worth`() {
        val ym = YearMonth.of(2026, 12)
        val day10 = ym.atDay(10).atTime(12, 0).toInstant(ZoneOffset.UTC).toEpochMilli()
        val day12 = ym.atDay(12).atTime(14, 0).toInstant(ZoneOffset.UTC).toEpochMilli()

        val categories = mapOf(
            1L to CategoryEntity(id = 1L, name = "餐饮", kind = CategoryKind.EXPENSE.name, iconKey = "", isSystem = true, sortOrder = 1),
            2L to CategoryEntity(id = 2L, name = "AI与订阅", kind = CategoryKind.EXPENSE.name, iconKey = "", isSystem = true, sortOrder = 2),
            3L to CategoryEntity(id = 3L, name = "工资", kind = CategoryKind.INCOME.name, iconKey = "", isSystem = true, sortOrder = 1)
        )
        val txs = listOf(
            tx(id = 1L, type = TransactionType.EXPENSE, origMinor = 10_000L, origCurr = "CNY", bookedMinor = 10_000L, catId = 1L, ts = day10),
            tx(id = 2L, type = TransactionType.EXPENSE, origMinor = 2_000L, origCurr = "USD", bookedMinor = 15_000L, catId = 2L, ts = day10),
            tx(id = 3L, type = TransactionType.REFUND, origMinor = 500L, origCurr = "USD", bookedMinor = 3_750L, catId = null, ts = day10),
            tx(id = 4L, type = TransactionType.INCOME, origMinor = 100_000L, origCurr = "CNY", bookedMinor = 100_000L, catId = 3L, ts = day12),
            tx(id = 5L, type = TransactionType.TRANSFER, origMinor = 50_000L, origCurr = "CNY", bookedMinor = 50_000L, catId = null, ts = day12)
        )

        // Category breakdown & daily trend are strictly CNY only (never mix foreign booked estimates)
        val expBreakdown = LedgerAnalytics.computeCategoryBreakdown(txs, categories, forIncome = false)
        assertEquals(1, expBreakdown.size)
        assertEquals("餐饮", expBreakdown[0].categoryName)
        assertEquals(100, expBreakdown[0].sharePercent)

        val daily = LedgerAnalytics.computeDailyExpenseTrend(ym, txs, ZoneOffset.UTC)
        assertEquals(31, daily.size)
        // Day 10: CNY expense 10000 only (USD excluded from CNY trend)
        assertEquals(10_000L, daily[9].netExpenseMinor)
        // Day 12: income & transfer excluded -> 0
        assertEquals(0L, daily[11].netExpenseMinor)

        // Overflow-safe signed currency formatting check (Long.MIN_VALUE must never overflow)
        assertEquals("-¥92233720368547758.08", LedgerAnalytics.formatSignedMinor(CurrencySpec.CNY, Long.MIN_VALUE))

        val foreign = LedgerAnalytics.computeForeignCurrencySummary(txs)
        assertEquals(1, foreign.size)
        assertEquals(CurrencySpec.USD, foreign[0].currency)
        assertEquals(1_500L, foreign[0].totalOriginalMinor) // $20 - $5 = $15
        assertEquals(11_250L, foreign[0].totalBookedCnyMinor) // 15000 - 3750

        val accounts = listOf(
            AccountWithBalanceRow(1L, "储蓄卡", AccountType.DEBIT_CARD.name, "CNY", 0L, "[]", true, false, 1, 0L, 100_000L),
            AccountWithBalanceRow(2L, "信用卡", AccountType.CREDIT_CARD.name, "CNY", 0L, "[]", false, false, 2, 0L, -25_000L),
            AccountWithBalanceRow(3L, "美元卡", AccountType.DEBIT_CARD.name, "USD", 0L, "[]", false, false, 3, 0L, 10_000L),
            AccountWithBalanceRow(4L, "欧元卡", AccountType.DEBIT_CARD.name, "EUR", 0L, "[]", false, false, 4, 0L, 5_000L)
        )
        val rates = listOf(ExchangeRateEntity("USD", 7_200_000L, 0L))
        val nw = LedgerAnalytics.computeNetWorthSnapshot(accounts, rates)
        // Strict per-currency separation: CNY only in net worth, foreign accounts listed separately
        assertEquals(100_000L, nw.totalAssetsCnyMinor)
        assertEquals(25_000L, nw.totalLiabilitiesCnyMinor)
        assertEquals(75_000L, nw.netWorthCnyMinor)
        assertTrue(nw.missingRateCurrencies.isEmpty())
        assertEquals(listOf(CurrencySpec.USD to 10_000L, CurrencySpec.EUR to 5_000L), nw.foreignAccountBalances)
    }

    @Test
    fun `Repository updates account details, manages merchant rules, and exports valid JSON and CSV offline`() = runTest {
        repository.ensureSeeded()
        val accounts = repository.getActiveAccountBalances()
        val secondAcc = accounts[1]
        val foodCatId = database.categoryDao().findByKindAndName(CategoryKind.EXPENSE.name, "餐饮")!!.id

        repository.updateAccountDetails(
            accountId = secondAcc.id,
            name = "主力支付宝",
            matchKeywords = listOf("支付宝", "花呗", "余额宝"),
            isDefault = true
        )
        val updated = repository.getAccountWithBalance(secondAcc.id)!!
        assertEquals("主力支付宝", updated.name)
        assertTrue(updated.isDefault)

        val activeId = repository.recordManualTransaction(
            ManualTransactionRequest(
                type = TransactionType.EXPENSE,
                originalAmountMinor = 2_850L,
                originalCurrency = CurrencySpec.CNY,
                accountId = secondAcc.id,
                categoryId = foodCatId,
                merchantRaw = "瑞幸,咖啡\"旗舰店\"",
                merchantNormalized = "瑞幸咖啡",
                note = "测试,导出",
                occurredAtEpochMs = fakeNow,
                learnCategoryRule = true
            )
        )
        val deletedId = repository.recordManualTransaction(
            ManualTransactionRequest(
                type = TransactionType.EXPENSE,
                originalAmountMinor = 1_000L,
                originalCurrency = CurrencySpec.CNY,
                accountId = secondAcc.id,
                categoryId = foodCatId,
                merchantRaw = "已删测试",
                merchantNormalized = "已删测试",
                occurredAtEpochMs = fakeNow + 1_000L
            )
        )
        repository.softDeleteTransaction(deletedId)

        val jsonText = repository.exportAllActiveDataAsJson()
        val parsed = JSONObject(jsonText)
        assertEquals("HajimiLedger", parsed.getString("app"))
        val txArray = parsed.getJSONArray("transactions")
        assertEquals(1, txArray.length())
        assertEquals(activeId, txArray.getJSONObject(0).getLong("id"))

        val csvText = repository.exportAllActiveTransactionsAsCsv()
        assertTrue(csvText.startsWith("\uFEFFID,时间,类型"))
        assertTrue(csvText.contains("\"测试,导出\""))
        assertFalse(csvText.contains("已删测试"))

        repository.deleteMerchantCategoryRule("瑞幸咖啡", TransactionType.EXPENSE)
        assertNull(repository.getMerchantCategoryRule("瑞幸咖啡", TransactionType.EXPENSE))

        // Signed balance input helper sanity check
        assertEquals(-12_550L, parseSignedAmountInputToMinor("-125.50", CurrencySpec.CNY))
        assertEquals(0L, parseSignedAmountInputToMinor("0", CurrencySpec.CNY))
        assertEquals(1500L, parseSignedAmountInputToMinor("1500", CurrencySpec.JPY))
    }

    @Test
    fun `CSV export includes full cross-currency transfer columns and findMergeCandidatesForReview returns active candidates`() = runTest {
        repository.ensureSeeded()
        val cnyAccId = repository.getActiveAccountBalances().first().id
        val usdAccId = repository.createAccount(
            name = "美元储蓄卡",
            type = AccountType.DEBIT_CARD,
            currency = CurrencySpec.USD
        )
        val foodCatId = database.categoryDao().findByKindAndName(CategoryKind.EXPENSE.name, "餐饮")!!.id

        // Cross-currency transfer: USD 100.00 -> CNY 725.00
        repository.recordManualTransaction(
            ManualTransactionRequest(
                type = TransactionType.TRANSFER,
                originalAmountMinor = 10_000L,
                originalCurrency = CurrencySpec.USD,
                accountId = usdAccId,
                targetAccountId = cnyAccId,
                targetAmountMinor = 72_500L,
                note = "结汇转账",
                occurredAtEpochMs = fakeNow
            )
        )
        // Two same-window active expense transactions + one ambiguous review candidate
        val tx1 = repository.recordManualTransaction(
            ManualTransactionRequest(
                type = TransactionType.EXPENSE,
                originalAmountMinor = 2_850L,
                originalCurrency = CurrencySpec.CNY,
                accountId = cnyAccId,
                categoryId = foodCatId,
                merchantRaw = "瑞幸咖啡",
                merchantNormalized = "瑞幸咖啡",
                occurredAtEpochMs = fakeNow + 1_000L
            )
        )
        val tx2 = repository.recordManualTransaction(
            ManualTransactionRequest(
                type = TransactionType.EXPENSE,
                originalAmountMinor = 2_850L,
                originalCurrency = CurrencySpec.CNY,
                accountId = cnyAccId,
                categoryId = foodCatId,
                merchantRaw = "瑞幸咖啡",
                merchantNormalized = "瑞幸咖啡",
                occurredAtEpochMs = fakeNow + 2_000L
            )
        )
        // Unrelated amount and conflicting merchant MUST NOT be returned as merge candidates
        val unrelatedAmountTx = repository.recordManualTransaction(
            ManualTransactionRequest(
                type = TransactionType.EXPENSE,
                originalAmountMinor = 9_900L,
                originalCurrency = CurrencySpec.CNY,
                accountId = cnyAccId,
                categoryId = foodCatId,
                merchantRaw = "瑞幸咖啡",
                merchantNormalized = "瑞幸咖啡",
                occurredAtEpochMs = fakeNow + 2_500L
            )
        )
        val conflictingMerchantTx = repository.recordManualTransaction(
            ManualTransactionRequest(
                type = TransactionType.EXPENSE,
                originalAmountMinor = 2_850L,
                originalCurrency = CurrencySpec.CNY,
                accountId = cnyAccId,
                categoryId = foodCatId,
                merchantRaw = "星巴克",
                merchantNormalized = "星巴克",
                occurredAtEpochMs = fakeNow + 3_000L
            )
        )

        val csv = repository.exportAllActiveTransactionsAsCsv()
        assertTrue(csv.contains("账户变动金额,账户币种,目标账户,目标金额,目标币种"))
        assertTrue(csv.contains("美元储蓄卡,100.00,USD,微信零钱,725.00,CNY"))

        val candidates = repository.findMergeCandidatesForReview(tx2)
        assertEquals(listOf(tx1), candidates.map { it.id })

        // Attempting to merge into an ineligible candidate (amount or merchant mismatch) MUST fail inside write tx
        val failedAmountMerge = runCatching { repository.mergeReviewTransactionInto(tx2, unrelatedAmountTx) }
        assertTrue(failedAmountMerge.isFailure)
        val failedMerchantMerge = runCatching { repository.mergeReviewTransactionInto(tx2, conflictingMerchantTx) }
        assertTrue(failedMerchantMerge.isFailure)

        // Valid merge succeeds atomically
        repository.mergeReviewTransactionInto(tx2, tx1)
        assertTrue(repository.getTransactionById(tx2)!!.isDeleted)
    }

    @Test(expected = com.hajimiledger.core.model.MoneyOverflowException::class)
    fun `computeNetWorthSnapshot rejects Long MIN_VALUE negative balance explicitly`() {
        val badAccount = AccountWithBalanceRow(
            1L, "异常账户", AccountType.CREDIT_CARD.name, "CNY", 0L, "[]", false, false, 1, 0L, Long.MIN_VALUE
        )
        LedgerAnalytics.computeNetWorthSnapshot(listOf(badAccount), emptyList())
    }

    private fun tx(
        id: Long,
        type: TransactionType,
        origMinor: Long,
        origCurr: String,
        bookedMinor: Long,
        catId: Long?,
        ts: Long
    ) = TransactionEntity(
        id = id,
        type = type.name,
        originalAmountMinor = origMinor,
        originalCurrency = origCurr,
        bookedAmountMinor = bookedMinor,
        bookedCurrency = "CNY",
        exchangeRateMicros = 1_000_000L,
        rateSource = "EXACT_BASE",
        accountId = 1L,
        accountDeltaMinor = bookedMinor,
        targetAccountId = null,
        targetAmountMinor = null,
        categoryId = catId,
        merchantRaw = "M$id",
        merchantNormalized = "M$id",
        note = "",
        occurredAtEpochMs = ts,
        sourceType = "MANUAL",
        sourceChannel = "MANUAL",
        externalTradeNamespace = null,
        externalTradeNo = null,
        sourceInstanceKey = null,
        dedupKey = null,
        accountMatchConfidence = "FALLBACK_DEFAULT",
        isUserEdited = false,
        reviewState = "CONFIRMED",
        reviewReason = null,
        duplicateCandidateOfId = null,
        isDeleted = false,
        createdAtEpochMs = ts,
        updatedAtEpochMs = ts
    )
}
