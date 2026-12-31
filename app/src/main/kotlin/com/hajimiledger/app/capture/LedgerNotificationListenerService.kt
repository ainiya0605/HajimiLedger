package com.hajimiledger.app.capture

import android.app.Notification
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import com.hajimiledger.app.HajimiLedgerApp
import com.hajimiledger.core.model.CaptureChannel
import com.hajimiledger.core.model.TransactionType
import com.hajimiledger.core.parser.RawCaptureEvent
import com.hajimiledger.core.parser.SupportedPackages
import com.hajimiledger.core.parser.rules.AlipayIncomingTransferNotice
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import java.security.MessageDigest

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
        val alipaySender = AlipayIncomingTransferNotice.extractSenderIfNoAmount(rawEvent)
        if (alipaySender != null) {
            serviceScope.launch {
                val enabled = runCatching {
                    app.container.preferencesStore.preferencesFlow.first().autoCaptureEnabled
                }.getOrDefault(true)
                if (!enabled) return@launch
                val title = if (alipaySender.isNotEmpty()) {
                    "收到一笔支付宝转账（$alipaySender）"
                } else {
                    "收到一笔支付宝转账"
                }
                app.container.diagnosticLogger.log("ALI_IN_PROMPT", "sender=$alipaySender")
                app.container.postManualEntryReminder(
                    title = title,
                    detail = "没法直接看到金额，点这里补记一下",
                    initialType = TransactionType.INCOME,
                    accountKeyword = "支付宝",
                    merchantHint = alipaySender,
                    noteHint = "支付宝收款"
                )
            }
            return
        }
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

            val postTime = if (sbn.postTime > 0L) sbn.postTime else System.currentTimeMillis()
            val notifWhen = notification.`when`
            // When Android/OEMs fold or re-post an existing notification, sbn.postTime refreshes to
            // "now" while notification.when preserves the original event timestamp. Combining sbn.key,
            // stable timestamp, and content SHA-256 prefix prevents old refund notifications from
            // re-entering the ledger as new transactions while keeping distinct updates intact.
            val maxAllowedWhen = if (postTime > Long.MAX_VALUE - WHEN_FUTURE_TOLERANCE_MS) {
                Long.MAX_VALUE
            } else {
                postTime + WHEN_FUTURE_TOLERANCE_MS
            }
            val stableTimestamp = if (notifWhen in 1L..maxAllowedWhen) notifWhen else postTime
            val contentDigest = sha256Prefix16("$title\u0000$fullText")
            val instanceKey = "notif:${sbn.key}@$stableTimestamp#$contentDigest"

            return RawCaptureEvent(
                channel = CaptureChannel.NOTIFICATION,
                packageName = pkg,
                title = title,
                text = fullText,
                occurredAtEpochMs = stableTimestamp,
                sourceInstanceKey = instanceKey
            )
        }

        private const val WHEN_FUTURE_TOLERANCE_MS: Long = 60_000L
        private val HEX_CHARS = "0123456789abcdef".toCharArray()

        internal fun sha256Prefix16(input: String): String {
            val digest = MessageDigest.getInstance("SHA-256").digest(input.toByteArray(Charsets.UTF_8))
            return buildString(16) {
                for (idx in 0 until 8) {
                    val b = digest[idx].toInt() and 0xFF
                    append(HEX_CHARS[b ushr 4])
                    append(HEX_CHARS[b and 0x0F])
                }
            }
        }
    }
}
