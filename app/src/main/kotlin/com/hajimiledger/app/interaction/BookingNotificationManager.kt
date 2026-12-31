package com.hajimiledger.app.interaction

import android.Manifest
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import com.hajimiledger.app.MainActivity
import com.hajimiledger.app.R
import com.hajimiledger.app.capture.BookingNotifier
import com.hajimiledger.app.data.SourceChannelDisplay
import com.hajimiledger.app.data.TransactionDisplayInfo
import com.hajimiledger.core.model.CurrencySpec
import com.hajimiledger.core.model.ReviewReason
import com.hajimiledger.core.model.ReviewState
import com.hajimiledger.core.model.TransactionType

class BookingNotificationManager(
    private val context: Context
) : BookingNotifier {

    fun ensureNotificationChannel() {
        val manager = context.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager ?: return
        val channel = NotificationChannel(
            CHANNEL_ID_AUTO_BOOKING,
            context.getString(R.string.notification_channel_auto_booking_name),
            NotificationManager.IMPORTANCE_DEFAULT
        ).apply {
            description = context.getString(R.string.notification_channel_auto_booking_desc)
        }
        manager.createNotificationChannel(channel)
    }

    override fun notifyBooked(info: TransactionDisplayInfo, isMergedUpdate: Boolean) {
        postBookingNotification(info = info, isMergedUpdate = isMergedUpdate, overlayFallbackNote = false)
    }

    override fun notifyOverlayFallback(info: TransactionDisplayInfo, isMergedUpdate: Boolean) {
        postBookingNotification(info = info, isMergedUpdate = isMergedUpdate, overlayFallbackNote = true)
    }

    override fun notifyPendingUserInput(title: String, detail: String, reason: String) {
        if (!canPostNotifications()) return
        ensureNotificationChannel()

        val openIntent = Intent(context, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP
            putExtra(EXTRA_OPEN_TAB, TAB_LOGS)
        }
        val openPending = PendingIntent.getActivity(
            context,
            PENDING_INPUT_NOTIF_ID,
            openIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val notification = NotificationCompat.Builder(context, CHANNEL_ID_AUTO_BOOKING)
            .setSmallIcon(R.drawable.ic_launcher_foreground)
            .setContentTitle(title)
            .setContentText(detail)
            .setStyle(NotificationCompat.BigTextStyle().bigText(detail))
            .setContentIntent(openPending)
            .setAutoCancel(true)
            .setPriority(NotificationCompat.PRIORITY_DEFAULT)
            .build()

        safeNotify(PENDING_INPUT_NOTIF_ID, notification)
    }

    fun notifyManualEntryReminder(
        title: String,
        detail: String,
        initialType: TransactionType = TransactionType.EXPENSE,
        promptId: String = "",
        accountKeyword: String = "",
        merchantHint: String = "",
        noteHint: String = ""
    ) {
        if (!canPostNotifications()) return
        ensureNotificationChannel()

        val openIntent = Intent(context, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP
            putExtra(EXTRA_OPEN_MANUAL_ENTRY, initialType.name)
            if (promptId.isNotEmpty()) putExtra(EXTRA_MANUAL_PROMPT_ID, promptId)
            if (accountKeyword.isNotEmpty()) putExtra(EXTRA_MANUAL_ACCOUNT_KEYWORD, accountKeyword)
            if (merchantHint.isNotEmpty()) putExtra(EXTRA_MANUAL_MERCHANT_HINT, merchantHint)
            if (noteHint.isNotEmpty()) putExtra(EXTRA_MANUAL_NOTE_HINT, noteHint)
        }
        val openPending = PendingIntent.getActivity(
            context,
            MANUAL_REMINDER_NOTIF_ID,
            openIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val notification = NotificationCompat.Builder(context, CHANNEL_ID_AUTO_BOOKING)
            .setSmallIcon(R.drawable.ic_launcher_foreground)
            .setContentTitle(title)
            .setContentText(detail)
            .setStyle(NotificationCompat.BigTextStyle().bigText(detail))
            .setContentIntent(openPending)
            .setAutoCancel(true)
            .setPriority(NotificationCompat.PRIORITY_DEFAULT)
            .build()

        safeNotify(MANUAL_REMINDER_NOTIF_ID, notification)
    }

    fun cancelNotification(notificationId: Int) {
        NotificationManagerCompat.from(context).cancel(notificationId)
    }

    private fun postBookingNotification(
        info: TransactionDisplayInfo,
        isMergedUpdate: Boolean,
        overlayFallbackNote: Boolean
    ) {
        if (!canPostNotifications()) return
        ensureNotificationChannel()

        val notifId = notificationIdFor(info.transactionId)
        val title = formatNotificationTitle(info, isMergedUpdate)
        val body = buildString {
            append("${info.merchantDisplay} · ${info.accountName}")
            if (overlayFallbackNote) {
                append("\n（悬浮窗权限未开启，已自动降级为静默记账）")
            }
        }

        val editIntent = Intent(context, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP
            putExtra(EXTRA_EDIT_TRANSACTION_ID, info.transactionId)
        }
        val editPendingIntent = PendingIntent.getActivity(
            context,
            notifId * 2,
            editIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val undoIntent = Intent(context, BookingActionReceiver::class.java).apply {
            action = ACTION_UNDO_BOOKING
            putExtra(EXTRA_TRANSACTION_ID, info.transactionId)
            putExtra(EXTRA_NOTIFICATION_ID, notifId)
        }
        val undoPendingIntent = PendingIntent.getBroadcast(
            context,
            notifId * 2 + 1,
            undoIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val builder = NotificationCompat.Builder(context, CHANNEL_ID_AUTO_BOOKING)
            .setSmallIcon(R.drawable.ic_launcher_foreground)
            .setContentTitle(title)
            .setContentText(body)
            .setStyle(NotificationCompat.BigTextStyle().bigText(body))
            .setContentIntent(editPendingIntent)
            .setAutoCancel(true)
            .setOnlyAlertOnce(isMergedUpdate)
            .addAction(0, context.getString(R.string.notification_action_edit), editPendingIntent)
            .addAction(0, context.getString(R.string.notification_action_undo), undoPendingIntent)

        safeNotify(notifId, builder.build())
    }

    private fun safeNotify(notificationId: Int, notification: Notification) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            ContextCompat.checkSelfPermission(
                context,
                Manifest.permission.POST_NOTIFICATIONS
            ) != PackageManager.PERMISSION_GRANTED
        ) {
            return
        }
        try {
            NotificationManagerCompat.from(context).notify(notificationId, notification)
        } catch (_: SecurityException) {
            // Permission revoked concurrently on Android 13+; ignore safely.
        }
    }

    private fun canPostNotifications(): Boolean {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            return ContextCompat.checkSelfPermission(
                context,
                Manifest.permission.POST_NOTIFICATIONS
            ) == PackageManager.PERMISSION_GRANTED
        }
        return true
    }

    companion object {
        const val CHANNEL_ID_AUTO_BOOKING: String = "hajimi_auto_booking"
        const val ACTION_UNDO_BOOKING: String = "com.hajimiledger.action.UNDO_BOOKING"
        const val EXTRA_TRANSACTION_ID: String = "extra_transaction_id"
        const val EXTRA_NOTIFICATION_ID: String = "extra_notification_id"
        const val EXTRA_EDIT_TRANSACTION_ID: String = "extra_edit_transaction_id"
        const val EXTRA_OPEN_TAB: String = "extra_open_tab"
        const val EXTRA_OPEN_MANUAL_ENTRY: String = "extra_open_manual_entry"
        const val EXTRA_MANUAL_PROMPT_ID: String = "extra_manual_prompt_id"
        const val EXTRA_MANUAL_ACCOUNT_KEYWORD: String = "extra_manual_account_keyword"
        const val EXTRA_MANUAL_MERCHANT_HINT: String = "extra_manual_merchant_hint"
        const val EXTRA_MANUAL_NOTE_HINT: String = "extra_manual_note_hint"
        const val TAB_LOGS: String = "logs"

        private const val BOOKING_NOTIF_BASE_ID: Int = 10_000
        private const val BOOKING_NOTIF_MODULO: Long = 500_000L
        const val PENDING_INPUT_NOTIF_ID: Int = 2_000_001
        const val MANUAL_REMINDER_NOTIF_ID: Int = 2_000_002

        fun notificationIdFor(transactionId: Long): Int {
            val positive = Math.floorMod(transactionId, BOOKING_NOTIF_MODULO).toInt()
            return BOOKING_NOTIF_BASE_ID + positive
        }

        fun formatNotificationTitle(info: TransactionDisplayInfo, isMergedUpdate: Boolean): String {
            val sign = when (info.type) {
                TransactionType.EXPENSE -> "-"
                TransactionType.INCOME, TransactionType.REFUND -> "+"
                TransactionType.TRANSFER -> ""
            }
            val origFormatted = info.originalCurrency.formatMinor(info.originalAmountMinor)
            val amountDisplay = "$sign$origFormatted"

            val prefix = when {
                info.reviewState == ReviewState.NEEDS_REVIEW -> {
                    val reasonLabel = when (info.reviewReason) {
                        ReviewReason.POSSIBLE_DUPLICATE -> "疑似重复"
                        ReviewReason.AMBIGUOUS_MERGE_CANDIDATE -> "多候选歧义"
                        ReviewReason.CROSS_CURRENCY_ACCOUNT_ESTIMATED -> "跨币种估算"
                        else -> "请核对"
                    }
                    "待核对（$reasonLabel）"
                }
                isMergedUpdate -> "已补全记账"
                else -> "已自动记账"
            }
            val appLabel = SourceChannelDisplay.label(info.sourceChannel)
            return "$prefix · $appLabel $amountDisplay"
        }
    }
}
