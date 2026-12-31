package com.hajimiledger.app.di

import android.content.Context
import android.os.SystemClock
import android.provider.Settings
import com.hajimiledger.app.capture.CaptureOrchestrator
import com.hajimiledger.app.data.AppPreferencesStore
import com.hajimiledger.app.data.DiagnosticLogger
import com.hajimiledger.app.data.LedgerRepository
import com.hajimiledger.app.data.PendingManualPromptStore
import com.hajimiledger.app.data.db.HajimiLedgerDatabase
import com.hajimiledger.app.interaction.BookingNotificationManager
import com.hajimiledger.app.interaction.FloatingConfirmController
import com.hajimiledger.app.interaction.ManualReminderOverlay
import com.hajimiledger.core.model.TransactionType
import com.hajimiledger.core.parser.CaptureParserEngine
import com.hajimiledger.core.parser.dedup.EventDebouncer
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

/**
 * Manual dependency container (SPEC.md §2.1): transparent constructor-injected graph without Hilt overhead.
 */
class AppContainer(context: Context) {
    private val appContext: Context = context.applicationContext
    val appScope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    val database: HajimiLedgerDatabase = HajimiLedgerDatabase.create(appContext)
    val repository: LedgerRepository = LedgerRepository(database)
    val preferencesStore: AppPreferencesStore = AppPreferencesStore(appContext)
    val diagnosticLogger: DiagnosticLogger = DiagnosticLogger(appContext, appScope)
    val parserEngine: CaptureParserEngine = CaptureParserEngine()
    val eventDebouncer: EventDebouncer = EventDebouncer()
    val bookingNotificationManager: BookingNotificationManager = BookingNotificationManager(appContext)
    val floatingConfirmController: FloatingConfirmController = FloatingConfirmController(appContext, repository)
    val pendingManualPromptStore: PendingManualPromptStore = PendingManualPromptStore(appContext)
    val manualReminderOverlay: ManualReminderOverlay = ManualReminderOverlay(
        context = appContext,
        onDismissPrompt = { id -> pendingManualPromptStore.dismiss(id) }
    )

    fun postManualEntryReminder(
        title: String,
        detail: String,
        initialType: TransactionType,
        accountKeyword: String,
        merchantHint: String = "",
        noteHint: String = ""
    ) {
        val prompt = pendingManualPromptStore.addPrompt(
            title = title,
            detail = detail,
            initialType = initialType,
            accountKeyword = accountKeyword,
            merchantHint = merchantHint,
            noteHint = noteHint
        )
        manualReminderOverlay.show(prompt)
        bookingNotificationManager.notifyManualEntryReminder(
            title = title,
            detail = detail,
            initialType = initialType,
            promptId = prompt.id,
            accountKeyword = accountKeyword,
            merchantHint = merchantHint,
            noteHint = noteHint
        )
    }

    val captureOrchestrator: CaptureOrchestrator = CaptureOrchestrator(
        repository = repository,
        preferencesStore = preferencesStore,
        parserEngine = parserEngine,
        debouncer = eventDebouncer,
        notifier = bookingNotificationManager,
        floatingPresenter = floatingConfirmController,
        canDrawOverlays = { Settings.canDrawOverlays(appContext) },
        launchAsync = { block ->
            appScope.launch {
                runCatching { block() }
            }
        },
        burstClockMs = { SystemClock.elapsedRealtime() },
        diagnosticLog = { tag, message -> diagnosticLogger.log(tag, message) }
    )

    fun initializeOnStartup() {
        bookingNotificationManager.ensureNotificationChannel()
        appScope.launch {
            runCatching { repository.ensureSeeded() }
        }
    }
}
