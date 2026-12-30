package com.hajimiledger.app

import android.content.Context
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.test.core.app.ApplicationProvider
import com.hajimiledger.app.data.AppPreferencesStore
import com.hajimiledger.app.data.KeywordJsonCodec
import com.hajimiledger.app.data.LedgerAnalytics
import com.hajimiledger.app.data.LedgerRepository
import com.hajimiledger.app.data.ManualTransactionRequest
import com.hajimiledger.app.data.db.AccountEntity
import com.hajimiledger.app.data.db.HajimiLedgerDatabase
import com.hajimiledger.app.data.db.LedgerDatabaseSeeder
import com.hajimiledger.app.security.AppLockManager
import com.hajimiledger.core.model.AccountType
import com.hajimiledger.core.model.CategoryKind
import com.hajimiledger.core.model.CurrencySpec
import com.hajimiledger.core.model.TransactionType
import java.io.File
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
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
class V02FeaturesTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    private lateinit var database: HajimiLedgerDatabase
    private lateinit var repository: LedgerRepository
    private val fakeNow = 1_767_200_000_000L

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
    fun `seeded accounts isolate Huabei asLIABILITY and upgrade legacy v01 DB idempotently`() = runTest {
        // Simulate legacy v0.1 DB where 支付宝 contains "花呗" and no standalone 花呗 account exists
        database.accountDao().insert(
            AccountEntity(
                name = "支付宝",
                type = AccountType.ALIPAY.name,
                currencyCode = "CNY",
                initialBalanceMinor = 50_000L,
                matchKeywords = KeywordJsonCodec.encode(listOf("支付宝", "余额宝", "花呗")),
                isDefault = false,
                isArchived = false,
                sortOrder = 2,
                createdAtEpochMs = fakeNow
            )
        )

        LedgerDatabaseSeeder.ensureSeeded(database, fakeNow)
        // Second call must remain idempotent
        LedgerDatabaseSeeder.ensureSeeded(database, fakeNow + 1_000L)

        val accounts = repository.getActiveAccountBalances()
        val alipay = accounts.first { it.name == "支付宝" }
        val huabei = accounts.firstOrNull { it.name == "花呗" }
        assertNotNull(huabei)
        assertEquals(AccountType.LIABILITY.name, huabei!!.type)
        assertTrue(AccountType.LIABILITY.isLiability)
        assertFalse(KeywordJsonCodec.decode(alipay.matchKeywords).contains("花呗"))
        assertEquals(1, accounts.count { it.name == "花呗" })

        // Spending on 花呗 deducts from 0 -> counted as liability, reducing net worth
        val foodCatId = database.categoryDao().findByKindAndName(CategoryKind.EXPENSE.name, "餐饮")!!.id
        repository.recordManualTransaction(
            ManualTransactionRequest(
                type = TransactionType.EXPENSE,
                originalAmountMinor = 12_000L,
                originalCurrency = CurrencySpec.CNY,
                accountId = huabei.id,
                categoryId = foodCatId,
                merchantRaw = "午餐",
                merchantNormalized = "午餐",
                occurredAtEpochMs = fakeNow
            )
        )
        val nw = LedgerAnalytics.computeNetWorthSnapshot(
            repository.getActiveAccountBalances(),
            repository.observeExchangeRates().first()
        )
        assertEquals(50_000L, nw.totalAssetsCnyMinor)
        assertEquals(12_000L, nw.totalLiabilitiesCnyMinor)
        assertEquals(38_000L, nw.netWorthCnyMinor)
    }

    @Test
    fun `restoreFromJsonSnapshot saves safety backup, restores round-trip, and rejects corrupt JSON`() = runTest {
        repository.ensureSeeded()
        val wechat = repository.getActiveAccountBalances().first { it.name == "微信零钱" }
        val foodCatId = database.categoryDao().findByKindAndName(CategoryKind.EXPENSE.name, "餐饮")!!.id

        repository.recordManualTransaction(
            ManualTransactionRequest(
                type = TransactionType.EXPENSE,
                originalAmountMinor = 3_600L,
                originalCurrency = CurrencySpec.CNY,
                accountId = wechat.id,
                categoryId = foodCatId,
                merchantRaw = "喜茶",
                merchantNormalized = "喜茶",
                note = "备份测试",
                occurredAtEpochMs = fakeNow
            )
        )
        val snapshot = repository.exportAllActiveDataAsJson()

        // Mutate DB: add a second transaction
        repository.recordManualTransaction(
            ManualTransactionRequest(
                type = TransactionType.EXPENSE,
                originalAmountMinor = 9_900L,
                originalCurrency = CurrencySpec.CNY,
                accountId = wechat.id,
                categoryId = foodCatId,
                merchantRaw = "待覆盖",
                merchantNormalized = "待覆盖",
                occurredAtEpochMs = fakeNow + 1_000L
            )
        )
        assertEquals(2, repository.observeRecentActiveTransactions(10).first().size)

        // Corrupt JSON must fail without touching existing rows
        val badResult = runCatching {
            repository.restoreFromJsonSnapshot("""{"app":"OtherApp","schemaVersion":1}""")
        }
        assertTrue(badResult.isFailure)
        assertEquals(2, repository.observeRecentActiveTransactions(10).first().size)

        // Valid restore writes safety backup first, then restores exact 1-tx snapshot
        var backupCaptured: String? = null
        val restoredCount = repository.restoreFromJsonSnapshot(
            jsonText = snapshot,
            backupCurrentData = { backupCaptured = it }
        )
        assertEquals(1, restoredCount)
        assertNotNull(backupCaptured)
        assertTrue(backupCaptured!!.contains("待覆盖"))

        val afterTxs = repository.observeRecentActiveTransactions(10).first()
        assertEquals(1, afterTxs.size)
        assertEquals("喜茶", afterTxs[0].merchantNormalized)
        assertEquals(3_600L, afterTxs[0].originalAmountMinor)
    }

    @Test
    fun `restore handles archived accounts referenced by active transactions and clears stale capture logs`() = runTest {
        repository.ensureSeeded()
        val archivedAccId = repository.createAccount(
            name = "已归档旧卡",
            type = AccountType.DEBIT_CARD,
            currency = CurrencySpec.CNY
        )
        val foodCatId = database.categoryDao().findByKindAndName(CategoryKind.EXPENSE.name, "餐饮")!!.id
        val txId = repository.recordManualTransaction(
            ManualTransactionRequest(
                type = TransactionType.EXPENSE,
                originalAmountMinor = 4_500L,
                originalCurrency = CurrencySpec.CNY,
                accountId = archivedAccId,
                categoryId = foodCatId,
                merchantRaw = "老账单",
                merchantNormalized = "老账单",
                occurredAtEpochMs = fakeNow
            )
        )
        // Archive the account AFTER creating an active transaction referencing it
        val entity = database.accountDao().findById(archivedAccId)!!
        database.accountDao().update(entity.copy(isArchived = true))

        // Seed a stale capture log pointing at the old txId
        database.captureLogDao().insert(
            com.hajimiledger.app.data.db.CaptureLogEntity(
                capturedAtEpochMs = fakeNow,
                channel = "NOTIFICATION",
                packageName = "com.tencent.mm",
                title = "旧日志",
                content = "测试",
                status = "BOOKED",
                matchedRuleId = "r1",
                transactionId = txId,
                reason = "old"
            )
        )

        val snapshot = repository.exportAllActiveDataAsJson()
        val restoredCount = repository.restoreFromJsonSnapshot(snapshot)
        assertEquals(1, restoredCount)
        assertEquals(0, database.captureLogDao().findRecentOnce(10).size)
        val restoredAcc = database.accountDao().findById(archivedAccId)!!
        assertTrue(restoredAcc.isArchived)
    }

    @Test
    fun `JSON export and restore round-trips NO_CONVERSION foreign transactions cleanly`() = runTest {
        repository.ensureSeeded()
        val wechat = repository.getActiveAccountBalances().first { it.name == "微信零钱" }
        val aiCatId = database.categoryDao().findByKindAndName(CategoryKind.EXPENSE.name, "AI与订阅")!!.id

        val usdTxId = repository.recordManualTransaction(
            ManualTransactionRequest(
                type = TransactionType.EXPENSE,
                originalAmountMinor = 2_000L,
                originalCurrency = CurrencySpec.USD,
                accountId = wechat.id,
                categoryId = aiCatId,
                merchantRaw = "OpenAI",
                merchantNormalized = "OpenAI",
                occurredAtEpochMs = fakeNow
            )
        )
        val snapshot = repository.exportAllActiveDataAsJson()
        val restoredCount = repository.restoreFromJsonSnapshot(snapshot)
        assertEquals(1, restoredCount)

        val restoredTx = repository.getTransactionById(usdTxId)!!
        assertEquals(com.hajimiledger.core.model.RateSource.NO_CONVERSION.name, restoredTx.rateSource)
        assertEquals(0L, restoredTx.bookedAmountMinor)
        assertEquals(2_000L, restoredTx.originalAmountMinor)
    }

    @Test
    fun `recordManualTransactionWithOptionalFee creates and undoes transfer and fee atomically`() = runTest {
        repository.ensureSeeded()
        val accounts = repository.getActiveAccountBalances()
        val fromAcc = accounts.first { it.name == "微信零钱" }
        val toAcc = accounts.first { it.name == "花呗" }

        val createdIds = repository.recordManualTransactionWithOptionalFee(
            request = ManualTransactionRequest(
                type = TransactionType.TRANSFER,
                originalAmountMinor = 10_000L,
                originalCurrency = CurrencySpec.CNY,
                accountId = fromAcc.id,
                targetAccountId = toAcc.id,
                occurredAtEpochMs = fakeNow
            ),
            feeMinor = 100L
        )
        assertEquals(2, createdIds.size)
        assertEquals(-10_100L, repository.getAccountWithBalance(fromAcc.id)!!.currentBalanceMinor)
        assertEquals(10_000L, repository.getAccountWithBalance(toAcc.id)!!.currentBalanceMinor)

        val undone = repository.softDeleteTransactions(createdIds)
        assertEquals(2, undone)
        assertEquals(0L, repository.getAccountWithBalance(fromAcc.id)!!.currentBalanceMinor)
        assertEquals(0L, repository.getAccountWithBalance(toAcc.id)!!.currentBalanceMinor)
    }

    @Test
    fun `AppPreferencesStore persists v02 tip dismissal, biometric lock, and screenshot switch`() = runTest {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        try {
            val ds = PreferenceDataStoreFactory.create(
                scope = scope,
                produceFile = { File(tempFolder.root, "v02_prefs.preferences_pb") }
            )
            val store = AppPreferencesStore(ds)
            val initial = store.preferencesFlow.first()
            assertFalse(initial.allowScreenshot)
            assertTrue(initial.hideInRecents)
            assertFalse(initial.appLockEnabled)

            store.setBankDiscoveryTipDismissed(true)
            store.setAppLockEnabled(true)
            store.setAppLockTimeoutMinutes(5)
            store.setAllowScreenshot(true)
            store.setHideInRecents(false)

            val prefs = store.preferencesFlow.first()
            assertTrue(prefs.bankDiscoveryTipDismissed)
            assertTrue(prefs.appLockEnabled)
            assertEquals(5, prefs.appLockTimeoutMinutes)
            assertTrue(prefs.allowScreenshot)
            assertFalse(prefs.hideInRecents)
        } finally {
            scope.cancel()
        }
    }
}
