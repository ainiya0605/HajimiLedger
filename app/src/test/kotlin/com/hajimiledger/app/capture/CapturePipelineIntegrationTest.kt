package com.hajimiledger.app.capture

import android.content.Context
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.test.core.app.ApplicationProvider
import com.hajimiledger.app.data.AppPreferencesStore
import com.hajimiledger.app.data.AutoCommitResult
import com.hajimiledger.app.data.FloatingUserConfirmation
import com.hajimiledger.app.data.InteractionMode
import com.hajimiledger.app.data.LedgerRepository
import com.hajimiledger.app.data.ManualTransactionRequest
import com.hajimiledger.app.data.PendingCaptureDraft
import com.hajimiledger.app.data.TransactionDisplayInfo
import com.hajimiledger.app.data.db.HajimiLedgerDatabase
import com.hajimiledger.core.model.AccountType
import com.hajimiledger.core.model.CaptureChannel
import com.hajimiledger.core.model.CaptureStatus
import com.hajimiledger.core.model.CategoryKind
import com.hajimiledger.core.model.CurrencySpec
import com.hajimiledger.core.model.RateSource
import com.hajimiledger.core.model.ReviewReason
import com.hajimiledger.core.model.TransactionType
import com.hajimiledger.core.parser.CaptureParserEngine
import com.hajimiledger.core.parser.RawCaptureEvent
import com.hajimiledger.core.parser.SupportedPackages
import com.hajimiledger.core.parser.dedup.EventDebouncer
import java.io.File
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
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
class CapturePipelineIntegrationTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    private lateinit var database: HajimiLedgerDatabase
    private lateinit var repository: LedgerRepository
    private lateinit var prefsScope: CoroutineScope
    private lateinit var prefsStore: AppPreferencesStore
    private lateinit var debouncer: EventDebouncer
    private lateinit var fakeNotifier: RecordingNotifier
    private lateinit var fakeFloating: RecordingFloatingPresenter
    private var overlayGranted: Boolean = true
    private var fakeNowMs: Long = 1_767_100_000_000L

    private lateinit var orchestrator: CaptureOrchestrator

    @Before
    fun setUp() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        database = HajimiLedgerDatabase.createInMemory(context)
        repository = LedgerRepository(database, clockEpochMs = { fakeNowMs })
        prefsScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        val ds = PreferenceDataStoreFactory.create(
            scope = prefsScope,
            produceFile = { File(tempFolder.root, "capture_test.preferences_pb") }
        )
        prefsStore = AppPreferencesStore(ds)
        debouncer = EventDebouncer()
        fakeNotifier = RecordingNotifier()
        fakeFloating = RecordingFloatingPresenter()
        orchestrator = CaptureOrchestrator(
            repository = repository,
            preferencesStore = prefsStore,
            parserEngine = CaptureParserEngine(),
            debouncer = debouncer,
            notifier = fakeNotifier,
            floatingPresenter = fakeFloating,
            canDrawOverlays = { overlayGranted },
            launchAsync = { block -> runBlocking { block() } }
        )
    }

    @After
    fun tearDown() {
        prefsScope.cancel()
        database.close()
    }

    @Test
    fun `Mode A end-to-end WeChat accessibility then Bank SMS auto-merges, upgrades card account, and refreshes single notification`() = runTest {
        repository.ensureSeeded()
        val cmbDebitId = repository.createAccount(
            name = "招商银行储蓄卡",
            type = AccountType.DEBIT_CARD,
            currency = CurrencySpec.CNY,
            matchKeywords = listOf("招行", "招商银行", "8848")
        )

        val wxEvent = RawCaptureEvent(
            channel = CaptureChannel.ACCESSIBILITY,
            packageName = SupportedPackages.WECHAT,
            title = "WalletPaidUI",
            text = "支付成功\n瑞幸咖啡\n¥28.50\n支付方式：零钱\n完成",
            occurredAtEpochMs = fakeNowMs,
            sourceInstanceKey = "acc:com.tencent.mm#1"
        )
        val res1 = orchestrator.process(wxEvent) as CaptureProcessResult.Committed
        val booked = res1.commitResult as AutoCommitResult.Booked
        assertEquals(1, fakeNotifier.bookedEvents.size)
        assertFalse(fakeNotifier.bookedEvents.first().second) // initial booking, not merged update

        // L1 burst redraw within 1500ms is debounced cleanly
        val redraw = orchestrator.process(wxEvent.copy(occurredAtEpochMs = fakeNowMs + 400L))
        assertEquals(CaptureProcessResult.Debounced, redraw)

        // 3 seconds later, Bank SMS arrives with card tail 8848 and generic "财付通"
        val bankEvent = RawCaptureEvent(
            channel = CaptureChannel.NOTIFICATION,
            packageName = "com.oplus.mms",
            title = "95555",
            text = "【招商银行】您尾号8848储蓄卡快捷支付支出28.50元，商户：财付通，余额5000.00元。",
            occurredAtEpochMs = fakeNowMs + 3_000L,
            sourceInstanceKey = "notif:0|com.oplus.mms|10@${fakeNowMs + 3_000L}"
        )
        val res2 = orchestrator.process(bankEvent) as CaptureProcessResult.Committed
        val merged = res2.commitResult as AutoCommitResult.Merged
        assertEquals(booked.transactionId, merged.transactionId)

        val finalTx = repository.getTransactionById(booked.transactionId)!!
        assertEquals("瑞幸咖啡", finalTx.merchantNormalized) // preserved high-priority Accessibility merchant
        assertEquals(cmbDebitId, finalTx.accountId) // upgraded to high-confidence CARD_TAIL account
        assertEquals(2, fakeNotifier.bookedEvents.size)
        assertTrue(fakeNotifier.bookedEvents.last().second) // in-place merged notification update
        assertEquals(booked.transactionId, fakeNotifier.bookedEvents.last().first.transactionId)
    }

    @Test
    fun `Mode A AI foreign USD charge classifies to AI与订阅 and records bank-confirmed CNY`() = runTest {
        repository.ensureSeeded()
        val multiCurrencyCardId = repository.createAccount(
            name = "招行全币种卡",
            type = AccountType.CREDIT_CARD,
            currency = CurrencySpec.CNY,
            matchKeywords = listOf("招行", "1234")
        )

        val event = RawCaptureEvent(
            channel = CaptureChannel.NOTIFICATION,
            packageName = "com.oplus.mms",
            title = "95555",
            text = "【招商银行】您尾号1234信用卡在OPENAI *CHATGPT消费USD20.00，折合人民币145.60元。",
            occurredAtEpochMs = fakeNowMs,
            sourceInstanceKey = "notif:ai1@$fakeNowMs"
        )
        val res = orchestrator.process(event) as CaptureProcessResult.Committed
        val booked = res.commitResult as AutoCommitResult.Booked
        val tx = repository.getTransactionById(booked.transactionId)!!
        val display = repository.getTransactionDisplayInfo(booked.transactionId)!!

        assertEquals(CurrencySpec.USD.code, tx.originalCurrency)
        assertEquals(2_000L, tx.originalAmountMinor)
        assertEquals(14_560L, tx.bookedAmountMinor)
        assertEquals(RateSource.BANK_CONFIRMED.name, tx.rateSource)
        assertEquals(multiCurrencyCardId, tx.accountId)
        assertEquals("AI与订阅", display.categoryName)
        assertEquals("OpenAI ChatGPT", display.merchantDisplay)
    }

    @Test
    fun `non-whitelisted package is ignored without logging while whitelisted OTP is logged as IGNORED_FILTER`() = runTest {
        val spam = orchestrator.process(
            RawCaptureEvent(
                channel = CaptureChannel.NOTIFICATION,
                packageName = "com.example.untrusted",
                title = "支付成功",
                text = "已支付¥99.00",
                occurredAtEpochMs = fakeNowMs,
                sourceInstanceKey = "notif:spam@1"
            )
        )
        assertTrue(spam is CaptureProcessResult.IgnoredByFilter)
        assertFalse((spam as CaptureProcessResult.IgnoredByFilter).logged)
        assertEquals(0, database.captureLogDao().findRecentOnce().size)

        val otp = orchestrator.process(
            RawCaptureEvent(
                channel = CaptureChannel.NOTIFICATION,
                packageName = "com.oplus.mms",
                title = "95555",
                text = "【招商银行】验证码654321，您正在支付¥99.00，请勿泄露。",
                occurredAtEpochMs = fakeNowMs + 1_000L,
                sourceInstanceKey = "notif:otp@2"
            )
        )
        assertTrue(otp is CaptureProcessResult.IgnoredByFilter)
        assertTrue((otp as CaptureProcessResult.IgnoredByFilter).logged)
        val logs = database.captureLogDao().findRecentOnce()
        assertEquals(1, logs.size)
        assertEquals(CaptureStatus.IGNORED_FILTER.name, logs.single().status)
    }

    @Test
    fun `Mode B floating popup does not persist before confirmation, handles cancel-ignore, learns category on save, and disables countdown on duplicate`() = runTest {
        repository.ensureSeeded()
        prefsStore.setInteractionMode(InteractionMode.FLOATING_CONFIRM_POPUP)
        overlayGranted = true

        val event1 = RawCaptureEvent(
            channel = CaptureChannel.NOTIFICATION,
            packageName = SupportedPackages.ALIPAY,
            title = "支付宝通知",
            text = "你已成功向全家便利店付款12.80元，付款方式：余额宝",
            occurredAtEpochMs = fakeNowMs,
            sourceInstanceKey = "notif:ali1@$fakeNowMs"
        )
        val shown1 = orchestrator.process(event1)
        assertTrue(shown1 is CaptureProcessResult.ShownInFloatingPopup)
        assertFalse((shown1 as CaptureProcessResult.ShownInFloatingPopup).draft.disableAutoCountdown)
        // Before user confirms: ZERO rows persisted in transactions!
        assertEquals(0, database.transactionDao().findRecentActiveCandidates(fakeNowMs - 10_000L, fakeNowMs + 10_000L).size)

        // User cancels/ignores -> still zero transactions, logged as IGNORED_BY_USER
        fakeFloating.lastOnIgnore!!.invoke()
        assertEquals(0, database.transactionDao().findRecentActiveCandidates(fakeNowMs - 10_000L, fakeNowMs + 10_000L).size)
        assertEquals(CaptureStatus.IGNORED_BY_USER.name, database.captureLogDao().findRecentOnce().first().status)

        // Next capture -> user confirms with custom category "日用" -> persisted with isUserEdited = true & learned rule
        val dailyCatId = database.categoryDao().findByKindAndName(CategoryKind.EXPENSE.name, "日用")!!.id
        val event2 = event1.copy(occurredAtEpochMs = fakeNowMs + 2_000L, sourceInstanceKey = "notif:ali2@${fakeNowMs + 2_000L}")
        val shown2 = orchestrator.process(event2) as CaptureProcessResult.ShownInFloatingPopup
        fakeFloating.lastOnConfirm!!.invoke(
            FloatingUserConfirmation(
                accountId = shown2.draft.suggestedAccountId,
                categoryId = dailyCatId,
                note = "买日用品",
                userModified = true
            )
        )
        val savedRows = database.transactionDao().findRecentActiveCandidates(fakeNowMs - 10_000L, fakeNowMs + 10_000L)
        assertEquals(1, savedRows.size)
        assertTrue(savedRows.single().isUserEdited)
        assertEquals(dailyCatId, savedRows.single().categoryId)
        val learned = repository.getMerchantCategoryRule("全家便利店", TransactionType.EXPENSE)
        assertNotNull(learned)
        assertEquals(dailyCatId, learned!!.categoryId)

        // Rapid same-amount 2nd Alipay notification within 60s -> POSSIBLE_DUPLICATE MUST disable auto countdown!
        val event3 = event1.copy(occurredAtEpochMs = fakeNowMs + 10_000L, sourceInstanceKey = "notif:ali3@${fakeNowMs + 10_000L}")
        val shown3 = orchestrator.process(event3) as CaptureProcessResult.ShownInFloatingPopup
        assertEquals(ReviewReason.POSSIBLE_DUPLICATE, shown3.draft.reviewReason)
        assertTrue("POSSIBLE_DUPLICATE floating draft MUST disable auto-save countdown", shown3.draft.disableAutoCountdown)
    }

    @Test
    fun `Mode B falls back gracefully to Mode A silent booking when overlay permission is missing`() = runTest {
        prefsStore.setInteractionMode(InteractionMode.FLOATING_CONFIRM_POPUP)
        overlayGranted = false

        val event = RawCaptureEvent(
            channel = CaptureChannel.NOTIFICATION,
            packageName = SupportedPackages.WECHAT,
            title = "微信支付",
            text = "微信支付凭证：已支付¥18.00，收款方：麦当劳",
            occurredAtEpochMs = fakeNowMs,
            sourceInstanceKey = "notif:wx_fallback@$fakeNowMs"
        )
        val res = orchestrator.process(event) as CaptureProcessResult.Committed
        assertTrue(res.fellBackFromOverlay)
        assertTrue(res.commitResult is AutoCommitResult.Booked)
        assertEquals(1, fakeNotifier.overlayFallbackEvents.size)
    }

    @Test
    fun `master switch disabled skips capture without touching database`() = runTest {
        prefsStore.setAutoCaptureEnabled(false)
        val res = orchestrator.process(
            RawCaptureEvent(
                channel = CaptureChannel.NOTIFICATION,
                packageName = SupportedPackages.WECHAT,
                title = "微信支付",
                text = "微信支付凭证：已支付¥18.00，收款方：麦当劳",
                occurredAtEpochMs = fakeNowMs,
                sourceInstanceKey = "notif:disabled@1"
            )
        )
        assertEquals(CaptureProcessResult.Disabled, res)
        assertEquals(0, database.captureLogDao().findRecentOnce().size)
    }

    @Test
    fun `Mode B account-or-note-only edit persists isUserEdited atomically and blocks later cross-channel overwrite`() = runTest {
        repository.ensureSeeded()
        prefsStore.setInteractionMode(InteractionMode.FLOATING_CONFIRM_POPUP)

        val customAccId = repository.createAccount(
            name = "招商储蓄卡",
            type = AccountType.DEBIT_CARD,
            currency = CurrencySpec.CNY,
            matchKeywords = listOf("招行", "8848")
        )
        val wxEvent = RawCaptureEvent(
            channel = CaptureChannel.NOTIFICATION,
            packageName = SupportedPackages.WECHAT,
            title = "微信支付",
            text = "微信支付凭证：已支付¥32.00，收款方：星巴克",
            occurredAtEpochMs = fakeNowMs,
            sourceInstanceKey = "notif:wx_note_only@1"
        )
        val shown = orchestrator.process(wxEvent) as CaptureProcessResult.ShownInFloatingPopup
        // User modifies ONLY note (keeps suggested account and category untouched!)
        fakeFloating.lastOnConfirm!!.invoke(
            FloatingUserConfirmation(
                accountId = shown.draft.suggestedAccountId,
                categoryId = shown.draft.suggestedCategoryId,
                note = "请同事喝咖啡",
                userModified = true
            )
        )

        val booked = database.transactionDao().findRecentActiveCandidates(fakeNowMs - 10_000L, fakeNowMs + 10_000L).single()
        assertTrue("Account/note-only user edit MUST persist isUserEdited=true atomically", booked.isUserEdited)
        assertEquals("请同事喝咖啡", booked.note)

        // Later Bank SMS in Mode A with higher account confidence MUST NOT overwrite user's edited transaction
        prefsStore.setInteractionMode(InteractionMode.SILENT_AUTO_BOOK)
        val smsEvent = RawCaptureEvent(
            channel = CaptureChannel.NOTIFICATION,
            packageName = "com.oplus.mms",
            title = "95555",
            text = "【招商银行】您尾号8848储蓄卡快捷支付支出32.00元，商户：财付通，余额1000.00元。",
            occurredAtEpochMs = fakeNowMs + 3_000L,
            sourceInstanceKey = "notif:sms_after_edit@1"
        )
        val smsRes = orchestrator.process(smsEvent) as CaptureProcessResult.Committed
        assertTrue(smsRes.commitResult is AutoCommitResult.IgnoredDuplicate)
        val afterSms = repository.getTransactionById(booked.id)!!
        assertEquals(shown.draft.suggestedAccountId, afterSms.accountId)
        assertNotNull(customAccId)
    }

    @Test
    fun `Mode B user-confirmed merge persists isUserEdited, applies edits, and learns category atomically`() = runTest {
        repository.ensureSeeded()
        prefsStore.setInteractionMode(InteractionMode.FLOATING_CONFIRM_POPUP)

        val cmbId = repository.createAccount(
            name = "招商储蓄卡",
            type = AccountType.DEBIT_CARD,
            currency = CurrencySpec.CNY,
            matchKeywords = listOf("招行", "8848")
        )
        val dailyCatId = database.categoryDao().findByKindAndName(CategoryKind.EXPENSE.name, "日用")!!.id

        // First transaction booked via Mode B
        val firstEvent = RawCaptureEvent(
            channel = CaptureChannel.NOTIFICATION,
            packageName = SupportedPackages.WECHAT,
            title = "微信支付",
            text = "微信支付凭证：已支付¥45.00，收款方：屈臣氏",
            occurredAtEpochMs = fakeNowMs,
            sourceInstanceKey = "notif:wx_merge_base@1"
        )
        val shown1 = orchestrator.process(firstEvent) as CaptureProcessResult.ShownInFloatingPopup
        fakeFloating.lastOnConfirm!!.invoke(
            FloatingUserConfirmation(
                accountId = shown1.draft.suggestedAccountId,
                categoryId = shown1.draft.suggestedCategoryId,
                note = "",
                userModified = false
            )
        )
        val baseTx = database.transactionDao().findRecentActiveCandidates(fakeNowMs - 10_000L, fakeNowMs + 10_000L).single()
        assertFalse(baseTx.isUserEdited)

        // Second cross-channel Bank SMS pops up -> user explicitly clicks "合并原账单" with chosen category & note
        val smsEvent = RawCaptureEvent(
            channel = CaptureChannel.NOTIFICATION,
            packageName = "com.oplus.mms",
            title = "95555",
            text = "【招商银行】您尾号8848储蓄卡快捷支付支出45.00元，商户：财付通，余额955.00元。",
            occurredAtEpochMs = fakeNowMs + 5_000L,
            sourceInstanceKey = "notif:sms_merge_user@1"
        )
        val shown2 = orchestrator.process(smsEvent) as CaptureProcessResult.ShownInFloatingPopup
        assertEquals(baseTx.id, shown2.draft.mergeCandidateTransactionId)
        fakeFloating.lastOnConfirm!!.invoke(
            FloatingUserConfirmation(
                accountId = cmbId,
                categoryId = dailyCatId,
                note = "用户确认合并",
                userModified = true,
                mergeIntoTransactionId = baseTx.id
            )
        )

        val mergedTx = repository.getTransactionById(baseTx.id)!!
        assertTrue("User-confirmed merge MUST persist isUserEdited=true atomically", mergedTx.isUserEdited)
        assertEquals(cmbId, mergedTx.accountId)
        assertEquals(dailyCatId, mergedTx.categoryId)
        assertEquals("用户确认合并", mergedTx.note)
        val learned = repository.getMerchantCategoryRule("屈臣氏", TransactionType.EXPENSE)
        assertNotNull(learned)
        assertEquals(dailyCatId, learned!!.categoryId)
    }

    @Test
    fun `foreign-currency capture books directly in original currency without requiring exchange rate`() = runTest {
        repository.ensureSeeded()
        // Even with NO exchange rate rows at all, foreign capture MUST succeed directly in EUR
        database.openHelper.writableDatabase.execSQL("DELETE FROM exchange_rates WHERE currencyCode = 'EUR'")

        val eurEvent = RawCaptureEvent(
            channel = CaptureChannel.NOTIFICATION,
            packageName = "com.oplus.mms",
            title = "95555",
            text = "【招商银行】您尾号1234信用卡在ANTHROPIC *CLAUDE消费EUR18.50。",
            occurredAtEpochMs = fakeNowMs,
            sourceInstanceKey = "notif:sms_eur_direct@1"
        )
        val res = orchestrator.process(eurEvent) as CaptureProcessResult.Committed
        val booked = res.commitResult as AutoCommitResult.Booked
        val bookedTx = repository.getTransactionById(booked.transactionId)!!
        assertEquals(CurrencySpec.EUR.code, bookedTx.originalCurrency)
        assertEquals(1_850L, bookedTx.originalAmountMinor)
        assertEquals(0L, bookedTx.bookedAmountMinor)
        assertEquals(0L, bookedTx.accountDeltaMinor)
        assertEquals(RateSource.NO_CONVERSION.name, bookedTx.rateSource)
    }

    @Test
    fun `PENDING_USER_INPUT capture log can still be resolved manually into booked transaction`() = runTest {
        repository.ensureSeeded()
        val accounts = repository.getActiveAccountBalances()
        val defaultAccountId = accounts.first().id
        val aiCatId = database.categoryDao().findByKindAndName(CategoryKind.EXPENSE.name, "AI与订阅")!!.id
        val logId = repository.recordCaptureLog(
            channel = CaptureChannel.NOTIFICATION,
            packageName = "com.oplus.mms",
            title = "95555",
            content = "【招商银行】消费EUR18.50",
            status = CaptureStatus.PENDING_USER_INPUT,
            matchedRuleId = "r1",
            reason = "manual"
        )
        val txId = repository.resolvePendingCaptureLog(
            logId = logId,
            request = ManualTransactionRequest(
                type = TransactionType.EXPENSE,
                originalAmountMinor = 1_850L,
                originalCurrency = CurrencySpec.EUR,
                accountId = defaultAccountId,
                categoryId = aiCatId,
                userConfirmedBaseMinor = 14_523L,
                merchantRaw = "Anthropic Claude",
                merchantNormalized = "Anthropic Claude",
                note = "补录欧元订阅",
                occurredAtEpochMs = fakeNowMs
            ),
            saveRateToCnyMicros = null
        )
        val bookedTx = repository.getTransactionById(txId)!!
        assertEquals(CurrencySpec.EUR.code, bookedTx.originalCurrency)
        assertEquals(14_523L, bookedTx.bookedAmountMinor)
        assertTrue(bookedTx.isUserEdited)

        val updatedLog = database.captureLogDao().findById(logId)!!
        assertEquals(CaptureStatus.BOOKED.name, updatedLog.status)
        assertEquals(txId, updatedLog.transactionId)
    }

    @Test
    fun `manual entry supports PC web foreign credit card charge and learns merchant category rule`() = runTest {
        repository.ensureSeeded()
        val cardId = repository.createAccount(
            name = "招行全币种信用卡",
            type = AccountType.CREDIT_CARD,
            currency = CurrencySpec.CNY,
            matchKeywords = listOf("招行", "1234")
        )
        val aiCatId = database.categoryDao().findByKindAndName(CategoryKind.EXPENSE.name, "AI与订阅")!!.id

        val txId = repository.recordManualTransaction(
            ManualTransactionRequest(
                type = TransactionType.EXPENSE,
                originalAmountMinor = 2_000L,
                originalCurrency = CurrencySpec.USD,
                accountId = cardId,
                categoryId = aiCatId,
                userConfirmedBaseMinor = 14_560L,
                merchantRaw = "Cursor",
                merchantNormalized = "Cursor",
                note = "电脑网页信用卡支付",
                occurredAtEpochMs = fakeNowMs,
                learnCategoryRule = true
            )
        )

        val saved = repository.getTransactionById(txId)!!
        assertEquals(CurrencySpec.USD.code, saved.originalCurrency)
        assertEquals(14_560L, saved.bookedAmountMinor)
        assertEquals(RateSource.USER_CONFIRMED.name, saved.rateSource)
        assertEquals("电脑网页信用卡支付", saved.note)

        val learned = repository.getMerchantCategoryRule("Cursor", TransactionType.EXPENSE)
        assertNotNull(learned)
        assertEquals(aiCatId, learned!!.categoryId)
    }

    @Test
    fun `unknown bank card auto-creates account once on commit, upgrades L3 merge, and avoids orphans on missing rate`() = runTest {
        repository.ensureSeeded()
        val initialCount = repository.getActiveAccountBalances().size
        assertEquals(4, initialCount)

        // 1. First WeChat alert on default 微信零钱
        val wxEvent = RawCaptureEvent(
            channel = CaptureChannel.NOTIFICATION,
            packageName = SupportedPackages.WECHAT,
            title = "微信支付",
            text = "微信支付凭证：已支付¥68.00，收款方：山姆会员商店",
            occurredAtEpochMs = fakeNowMs,
            sourceInstanceKey = "notif:wx_autodisc@1"
        )
        val res1 = orchestrator.process(wxEvent) as CaptureProcessResult.Committed
        val booked = res1.commitResult as AutoCommitResult.Booked
        assertEquals(4, repository.getActiveAccountBalances().size)

        // 2. Bank official WeChat alert arrives 4s later with NEW card tail 6688 -> auto-creates 招行储蓄卡(6688) and upgrades L3!
        val bankEvent = RawCaptureEvent(
            channel = CaptureChannel.NOTIFICATION,
            packageName = SupportedPackages.WECHAT,
            title = "招商银行",
            text = "交易提醒：您尾号6688储蓄卡消费支出68.00元，商户：财付通",
            occurredAtEpochMs = fakeNowMs + 4_000L,
            sourceInstanceKey = "notif:cmb_autodisc@1"
        )
        val res2 = orchestrator.process(bankEvent) as CaptureProcessResult.Committed
        assertTrue(res2.commitResult is AutoCommitResult.Merged)
        val afterMergeAccounts = repository.getActiveAccountBalances()
        assertEquals(5, afterMergeAccounts.size)
        val autoCard = afterMergeAccounts.first { it.name == "招行储蓄卡(6688)" }
        val mergedTx = repository.getTransactionById(booked.transactionId)!!
        assertEquals(autoCard.id, mergedTx.accountId)

        // 3. Subsequent charge on SAME card tail 6688 MUST reuse existing card without creating duplicate
        val secondCharge = RawCaptureEvent(
            channel = CaptureChannel.NOTIFICATION,
            packageName = SupportedPackages.WECHAT,
            title = "招商银行",
            text = "交易提醒：您尾号6688储蓄卡消费支出19.90元，商户：便利店",
            occurredAtEpochMs = fakeNowMs + 60_000L,
            sourceInstanceKey = "notif:cmb_autodisc@2"
        )
        orchestrator.process(secondCharge)
        assertEquals(5, repository.getActiveAccountBalances().size)

        // 4. Foreign-currency alert without local rate on new card tail 7788 (different bank name) books directly in EUR and auto-creates the card
        database.openHelper.writableDatabase.execSQL("DELETE FROM exchange_rates WHERE currencyCode = 'EUR'")
        val eurDirect = RawCaptureEvent(
            channel = CaptureChannel.NOTIFICATION,
            packageName = "com.oplus.mms",
            title = "95588",
            text = "【工商银行】您尾号7788信用卡在ANTHROPIC *CLAUDE消费EUR18.50。",
            occurredAtEpochMs = fakeNowMs + 120_000L,
            sourceInstanceKey = "notif:icbc_eur_direct@1"
        )
        val res4 = orchestrator.process(eurDirect) as CaptureProcessResult.Committed
        assertTrue(res4.commitResult is AutoCommitResult.Booked)
        assertEquals(6, repository.getActiveAccountBalances().size)

        // 5. User-edited transaction MUST block auto-discovery card creation & account overwrite on later bank alert
        val editedTxId = booked.transactionId
        repository.keepReviewTransactionSeparate(editedTxId) // marks isUserEdited = true
        val editedAccountBefore = repository.getTransactionById(editedTxId)!!.accountId
        val lateBankNewCard = RawCaptureEvent(
            channel = CaptureChannel.NOTIFICATION,
            packageName = SupportedPackages.WECHAT,
            title = "招商银行",
            text = "交易提醒：您尾号9988储蓄卡消费支出68.00元，商户：财付通",
            occurredAtEpochMs = fakeNowMs + 6_000L,
            sourceInstanceKey = "notif:cmb_late_edited@1"
        )
        val res5 = orchestrator.process(lateBankNewCard) as CaptureProcessResult.Committed
        assertTrue(res5.commitResult is AutoCommitResult.IgnoredDuplicate)
        assertEquals("User-edited L3 target MUST NOT auto-create a card account", 6, repository.getActiveAccountBalances().size)
        assertEquals(editedAccountBefore, repository.getTransactionById(editedTxId)!!.accountId)
    }

    @Test
    fun `Alipay mini-program redraw storm collapses to 1 booking while notification L3 enriches and zero-yuan voucher is ignored`() = runTest {
        repository.ensureSeeded()
        val burstEvents = listOf(
            "开启\n支付成功 ¥4.50\n付款方式：工行储蓄卡(8601)",
            "南京\n支付成功 ¥4.50\n付款方式：花呗",
            "支付成功 ¥4.50\n去使用\n付款方式：工行储蓄卡(8601)",
            "开启\n南京\n支付成功 ¥4.50\n付款方式：花呗\n倒计时 09:58",
            "支付成功 ¥4.50\n立即评价\n付款方式：工行储蓄卡(8601)",
            "南京\n支付成功 ¥4.50\n优惠活动\n付款方式：花呗"
        )
        var firstTxId = -1L
        for ((index, text) in burstEvents.withIndex()) {
            val res = orchestrator.process(
                RawCaptureEvent(
                    channel = CaptureChannel.ACCESSIBILITY,
                    packageName = SupportedPackages.ALIPAY,
                    title = "MiniProgramUI",
                    text = text,
                    occurredAtEpochMs = fakeNowMs + index * 900L,
                    sourceInstanceKey = "acc:com.eg.android.AlipayGphone#${index + 1}"
                )
            )
            if (index == 0) {
                val committed = res as CaptureProcessResult.Committed
                firstTxId = (committed.commitResult as AutoCommitResult.Booked).transactionId
            } else {
                assertEquals("Burst redraw #$index must be suppressed", CaptureProcessResult.Debounced, res)
            }
        }

        val activeAfterBurst = database.transactionDao().findRecentActiveCandidates(fakeNowMs - 10_000L, fakeNowMs + 60_000L)
        assertEquals("Only ONE transaction may be booked for the burst", 1, activeAfterBurst.size)
        assertEquals(1, fakeNotifier.bookedEvents.size)
        assertEquals("支付宝", activeAfterBurst.single().merchantNormalized)
        assertEquals(0, database.transactionDao().observeNeedsReview().first().size)

        // Subsequent Alipay NOTIFICATION still passes through and enriches the transaction via L3!
        val notifRes = orchestrator.process(
            RawCaptureEvent(
                channel = CaptureChannel.NOTIFICATION,
                packageName = SupportedPackages.ALIPAY,
                title = "支付宝通知",
                text = "你已成功向瑞幸咖啡付款4.50元，付款方式：余额宝，交易单号：2026123099887766",
                occurredAtEpochMs = fakeNowMs + 6_000L,
                sourceInstanceKey = "notif:ali_real@6000"
            )
        ) as CaptureProcessResult.Committed
        val merged = notifRes.commitResult as AutoCommitResult.Merged
        assertEquals(firstTxId, merged.transactionId)
        val enriched = repository.getTransactionById(firstTxId)!!
        assertEquals("瑞幸咖啡", enriched.merchantNormalized)
        assertEquals("2026123099887766", enriched.externalTradeNo)
        assertEquals(1, database.transactionDao().findRecentActiveCandidates(fakeNowMs - 10_000L, fakeNowMs + 60_000L).size)

        // Zero-yuan voucher redemption screen containing stale ¥4.50 coupon value MUST be ignored!
        val zeroRes = orchestrator.process(
            RawCaptureEvent(
                channel = CaptureChannel.ACCESSIBILITY,
                packageName = SupportedPackages.ALIPAY,
                title = "MiniProgramUI",
                text = "支付成功\n实付 ¥0.00\n券面值 ¥4.50\n付款方式：工行储蓄卡(8601)",
                occurredAtEpochMs = fakeNowMs + 30_000L,
                sourceInstanceKey = "acc:com.eg.android.AlipayGphone#99"
            )
        )
        assertTrue(zeroRes is CaptureProcessResult.IgnoredByFilter)
        assertEquals("ZERO_AMOUNT_PAYMENT", (zeroRes as CaptureProcessResult.IgnoredByFilter).reason)
        assertEquals(1, database.transactionDao().findRecentActiveCandidates(fakeNowMs - 10_000L, fakeNowMs + 60_000L).size)
    }

    @Test
    fun `burst guard keeps distinct consecutive same-amount purchases and Mode B suppresses in-flight duplicates`() = runTest {
        repository.ensureSeeded()

        // 1. Two real consecutive ¥4.50 Accessibility purchases with DISTINCT specific merchants within 10s -> BOTH book!
        val buy1 = orchestrator.process(
            RawCaptureEvent(
                channel = CaptureChannel.ACCESSIBILITY,
                packageName = SupportedPackages.ALIPAY,
                title = "MiniProgramUI",
                text = "支付成功 ¥4.50\n瑞幸咖啡\n付款方式：工行储蓄卡(8601)",
                occurredAtEpochMs = fakeNowMs,
                sourceInstanceKey = "acc:distinct#1"
            )
        ) as CaptureProcessResult.Committed
        assertTrue(buy1.commitResult is AutoCommitResult.Booked)

        val buy2 = orchestrator.process(
            RawCaptureEvent(
                channel = CaptureChannel.ACCESSIBILITY,
                packageName = SupportedPackages.ALIPAY,
                title = "MiniProgramUI",
                text = "支付成功 ¥4.50\n霸王茶姬\n付款方式：工行储蓄卡(8601)",
                occurredAtEpochMs = fakeNowMs + 4_000L,
                sourceInstanceKey = "acc:distinct#2"
            )
        ) as CaptureProcessResult.Committed
        assertTrue(buy2.commitResult is AutoCommitResult.Booked)

        // 2. Exact window boundary (20_000ms) allows new same-merchant purchase; backward clock jump does NOT suppress!
        val atBoundary = orchestrator.process(
            RawCaptureEvent(
                channel = CaptureChannel.ACCESSIBILITY,
                packageName = SupportedPackages.ALIPAY,
                title = "MiniProgramUI",
                text = "支付成功 ¥4.50\n霸王茶姬\n付款方式：工行储蓄卡(8601)",
                occurredAtEpochMs = fakeNowMs + 4_000L + CaptureOrchestrator.DEFAULT_ACCESSIBILITY_BURST_WINDOW_MS,
                sourceInstanceKey = "acc:distinct#3"
            )
        ) as CaptureProcessResult.Committed
        assertTrue(atBoundary.commitResult is AutoCommitResult.Booked)

        val afterRollback = orchestrator.process(
            RawCaptureEvent(
                channel = CaptureChannel.ACCESSIBILITY,
                packageName = SupportedPackages.ALIPAY,
                title = "MiniProgramUI",
                text = "支付成功 ¥4.50\n霸王茶姬\n付款方式：工行储蓄卡(8601)",
                occurredAtEpochMs = fakeNowMs + 3_000L, // backward vs latest burst timestamp
                sourceInstanceKey = "acc:distinct#4"
            )
        ) as CaptureProcessResult.Committed
        assertTrue(afterRollback.commitResult is AutoCommitResult.Booked)

        // 3. Mode B: duplicate Accessibility redraw while floating popup is still unconfirmed MUST be suppressed;
        //    after onIgnore clears in-flight state, a subsequent attempt can enqueue cleanly.
        prefsStore.setInteractionMode(InteractionMode.FLOATING_CONFIRM_POPUP)
        overlayGranted = true
        val modeBEvent1 = RawCaptureEvent(
            channel = CaptureChannel.ACCESSIBILITY,
            packageName = SupportedPackages.ALIPAY,
            title = "MiniProgramUI",
            text = "开启\n支付成功 ¥9.90\n付款方式：花呗",
            occurredAtEpochMs = fakeNowMs + 30_000L,
            sourceInstanceKey = "acc:modeb#1"
        )
        val shown = orchestrator.process(modeBEvent1)
        assertTrue(shown is CaptureProcessResult.ShownInFloatingPopup)
        val redrawWhileOpen = orchestrator.process(
            modeBEvent1.copy(
                text = "南京\n支付成功 ¥9.90\n付款方式：工行储蓄卡(8601)",
                occurredAtEpochMs = fakeNowMs + 31_000L,
                sourceInstanceKey = "acc:modeb#2"
            )
        )
        assertEquals(CaptureProcessResult.Debounced, redrawWhileOpen)

        fakeFloating.lastOnIgnore!!.invoke()
        val afterIgnore = orchestrator.process(
            modeBEvent1.copy(
                occurredAtEpochMs = fakeNowMs + 32_000L,
                sourceInstanceKey = "acc:modeb#3"
            )
        )
        assertTrue("After ignore, popup must be allowed again", afterIgnore is CaptureProcessResult.ShownInFloatingPopup)
    }

    @Test
    fun `Accessibility burst frame 2 enriches booked tap-to-pay transaction with bank card instead of discarding`() = runBlocking {
        val db = HajimiLedgerDatabase.createInMemory(ApplicationProvider.getApplicationContext())
        val repo = LedgerRepository(db, clockEpochMs = { 1_767_100_000_000L })
        repo.ensureSeeded()
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        val dataStore = PreferenceDataStoreFactory.create(
            scope = scope,
            produceFile = { java.io.File(tempFolder.root, "burst_enrich_prefs.preferences_pb") }
        )
        val prefsStore = AppPreferencesStore(dataStore)
        val notifier = RecordingNotifier()
        val orchestrator = CaptureOrchestrator(
            repository = repo,
            preferencesStore = prefsStore,
            parserEngine = CaptureParserEngine(),
            debouncer = EventDebouncer(),
            notifier = notifier,
            floatingPresenter = RecordingFloatingPresenter(),
            canDrawOverlays = { false },
            launchAsync = { block -> runBlocking { block() } }
        )
        try {
            val baseTime = 1_767_160_000_000L
            val frame1 = orchestrator.process(
                RawCaptureEvent(
                    channel = CaptureChannel.ACCESSIBILITY,
                    packageName = SupportedPackages.ALIPAY,
                    title = "android.widget.RelativeLayout",
                    text = "支付成功\n回首页\n超市\n￥3.00\n完成",
                    occurredAtEpochMs = baseTime,
                    sourceInstanceKey = "acc:tap#1"
                )
            ) as CaptureProcessResult.Committed
            val txId = (frame1.commitResult as AutoCommitResult.Booked).transactionId
            val before = repo.getTransactionDisplayInfo(txId)!!
            assertEquals("超市", before.merchantDisplay)
            assertEquals("日用", before.categoryName)

            val frame2 = orchestrator.process(
                RawCaptureEvent(
                    channel = CaptureChannel.ACCESSIBILITY,
                    packageName = SupportedPackages.ALIPAY,
                    title = "android.widget.ScrollView",
                    text = "支付成功\n回首页\n￥3.00\n超市\n￥3.00\n付款方式\n工商银行储蓄卡(8601)\n完成",
                    occurredAtEpochMs = baseTime + 1_500L,
                    sourceInstanceKey = "acc:tap#2"
                )
            ) as CaptureProcessResult.Committed
            assertTrue("Frame 2 must enrich in place via Merged, got ${frame2.commitResult}", frame2.commitResult is AutoCommitResult.Merged)
            assertEquals(txId, (frame2.commitResult as AutoCommitResult.Merged).transactionId)
            val after = repo.getTransactionDisplayInfo(txId)!!
            assertTrue("Account should upgrade to ICBC(8601), got ${after.accountName}", after.accountName.contains("8601"))
            assertEquals("超市", after.merchantDisplay)
            assertEquals(1, db.transactionDao().findAllActive().size)
        } finally {
            scope.cancel()
            db.close()
        }
    }

    private class RecordingNotifier : BookingNotifier {
        val bookedEvents = mutableListOf<Pair<TransactionDisplayInfo, Boolean>>()
        val overlayFallbackEvents = mutableListOf<Pair<TransactionDisplayInfo, Boolean>>()
        val pendingEvents = mutableListOf<Triple<String, String, String>>()

        override fun notifyBooked(info: TransactionDisplayInfo, isMergedUpdate: Boolean) {
            bookedEvents.add(info to isMergedUpdate)
        }

        override fun notifyPendingUserInput(title: String, detail: String, reason: String) {
            pendingEvents.add(Triple(title, detail, reason))
        }

        override fun notifyOverlayFallback(info: TransactionDisplayInfo, isMergedUpdate: Boolean) {
            overlayFallbackEvents.add(info to isMergedUpdate)
        }
    }

    private class RecordingFloatingPresenter : FloatingConfirmPresenter {
        var lastDraft: PendingCaptureDraft? = null
        var lastOnConfirm: ((FloatingUserConfirmation) -> Unit)? = null
        var lastOnIgnore: (() -> Unit)? = null

        override fun enqueue(
            draft: PendingCaptureDraft,
            countdownSeconds: Int,
            onConfirm: (FloatingUserConfirmation) -> Unit,
            onIgnore: () -> Unit
        ) {
            lastDraft = draft
            lastOnConfirm = onConfirm
            lastOnIgnore = onIgnore
        }
    }
}
