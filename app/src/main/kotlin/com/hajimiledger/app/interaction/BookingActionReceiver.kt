package com.hajimiledger.app.interaction

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import com.hajimiledger.app.HajimiLedgerApp
import kotlinx.coroutines.launch

/**
 * Non-exported BroadcastReceiver handling the "撤回" quick action on auto-booking notifications.
 * Soft-deletes the transaction and dismisses the notification without reviving deleted trades on replay.
 */
class BookingActionReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context?, intent: Intent?) {
        if (context == null || intent == null) return
        if (intent.action != BookingNotificationManager.ACTION_UNDO_BOOKING) return

        val transactionId = intent.getLongExtra(BookingNotificationManager.EXTRA_TRANSACTION_ID, -1L)
        if (transactionId <= 0L) return
        val notificationId = intent.getIntExtra(
            BookingNotificationManager.EXTRA_NOTIFICATION_ID,
            BookingNotificationManager.notificationIdFor(transactionId)
        )

        val app = context.applicationContext as? HajimiLedgerApp ?: return
        val pendingResult = goAsync()
        app.container.appScope.launch {
            try {
                runCatching {
                    app.container.repository.softDeleteTransaction(transactionId)
                    app.container.bookingNotificationManager.cancelNotification(notificationId)
                }
            } finally {
                pendingResult?.finish()
            }
        }
    }
}
