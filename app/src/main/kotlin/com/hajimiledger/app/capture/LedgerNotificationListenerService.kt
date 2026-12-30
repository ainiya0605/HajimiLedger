package com.hajimiledger.app.capture

import android.app.Notification
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import com.hajimiledger.app.HajimiLedgerApp
import com.hajimiledger.core.model.CaptureChannel
import com.hajimiledger.core.parser.RawCaptureEvent
import com.hajimiledger.core.parser.SupportedPackages
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch

class LedgerNotificationListenerService : NotificationListenerService() {

    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    override fun onListenerConnected() {
        super.onListenerConnected()
        isConnected = true
        (application as? HajimiLedgerApp)?.container?.diagnosticLogger?.log("NOTIF_SVC", "onListenerConnected")
    }

    override fun onListenerDisconnected() {
        isConnected = false
        (application as? HajimiLedgerApp)?.container?.diagnosticLogger?.log("NOTIF_SVC", "onListenerDisconnected")
        super.onListenerDisconnected()
    }

    override fun onNotificationPosted(sbn: StatusBarNotification?) {
        if (sbn == null) return
        val app = application as? HajimiLedgerApp
        val pkg = sbn.packageName.orEmpty()
        val rawEvent = extractRawEvent(sbn, selfPackageName = packageName)
        if (rawEvent == null) {
            if (pkg != packageName && SupportedPackages.isAllowed(CaptureChannel.NOTIFICATION, pkg)) {
                val flags = sbn.notification?.flags ?: 0
                app?.container?.diagnosticLogger?.log("NOTIF_SKIP", "pkg=$pkg flags=$flags (summary/ongoing/empty)")
            }
            return
        }

        app?.container?.diagnosticLogger?.log(
            "NOTIF_IN",
            "pkg=${rawEvent.packageName} title=${rawEvent.title} text=${rawEvent.text}"
        )
        if (app == null) return
        serviceScope.launch {
            runCatching {
                app.container.captureOrchestrator.process(rawEvent)
            }.onFailure { err ->
                app.container.diagnosticLogger.log("NOTIF_ERR", "pkg=$pkg err=${err.javaClass.simpleName}:${err.message}")
            }
        }
    }

    override fun onDestroy() {
        isConnected = false
        (application as? HajimiLedgerApp)?.container?.diagnosticLogger?.log("NOTIF_SVC", "onDestroy")
        serviceScope.cancel()
        super.onDestroy()
    }

    companion object {
        @Volatile
        var isConnected: Boolean = false
            private set

        /**
         * Pure extraction helper testable in Robolectric without requiring system Binder IPC.
         */
        fun extractRawEvent(
            sbn: StatusBarNotification,
            selfPackageName: String
        ): RawCaptureEvent? {
            val pkg = sbn.packageName ?: return null
            // Never capture our own booking notifications (prevents feedback loops)
            if (pkg == selfPackageName) return null
            // Early package whitelist gate before allocating strings or coroutines
            if (!SupportedPackages.isAllowed(CaptureChannel.NOTIFICATION, pkg)) return null

            val notification = sbn.notification ?: return null
            val flags = notification.flags
            if ((flags and Notification.FLAG_GROUP_SUMMARY) != 0) return null
            if ((flags and Notification.FLAG_ONGOING_EVENT) != 0) return null

            val extras = notification.extras
            val title = extras?.getCharSequence(Notification.EXTRA_TITLE)?.toString()?.trim().orEmpty()
            val bigText = extras?.getCharSequence(Notification.EXTRA_BIG_TEXT)?.toString()?.trim().orEmpty()
            val shortText = extras?.getCharSequence(Notification.EXTRA_TEXT)?.toString()?.trim().orEmpty()
            val subText = extras?.getCharSequence(Notification.EXTRA_SUB_TEXT)?.toString()?.trim().orEmpty()

            val primaryBody = bigText.ifEmpty { shortText }
            val fullText = buildString {
                append(primaryBody)
                if (subText.isNotEmpty() && !primaryBody.contains(subText)) {
                    if (isNotEmpty()) append('\n')
                    append(subText)
                }
            }.trim()

            if (title.isEmpty() && fullText.isEmpty()) return null

            val occurredAt = if (sbn.postTime > 0L) sbn.postTime else System.currentTimeMillis()
            val instanceKey = "notif:${sbn.key}@${sbn.postTime}"

            return RawCaptureEvent(
                channel = CaptureChannel.NOTIFICATION,
                packageName = pkg,
                title = title,
                text = fullText,
                occurredAtEpochMs = occurredAt,
                sourceInstanceKey = instanceKey
            )
        }
    }
}
