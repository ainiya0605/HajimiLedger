package com.hajimiledger.app.capture

import android.Manifest
import android.annotation.SuppressLint
import android.accessibilityservice.AccessibilityServiceInfo
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.PowerManager
import android.provider.Settings
import android.view.accessibility.AccessibilityManager
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat

data class PermissionHealthSnapshot(
    val notificationListenerGranted: Boolean,
    val accessibilityServiceEnabled: Boolean,
    val postNotificationsGranted: Boolean,
    val overlayPermissionGranted: Boolean,
    val batteryOptimizationIgnored: Boolean,
    val notificationListenerConnected: Boolean = false,
    val accessibilityServiceConnected: Boolean = false
)

/**
 * Live Android & OnePlus ColorOS 14/15/16 permission health inspector and safe Intent builder (SPEC.md §6.1).
 */
object PermissionHealthChecker {

    fun inspect(context: Context): PermissionHealthSnapshot {
        return PermissionHealthSnapshot(
            notificationListenerGranted = isNotificationListenerEnabled(context),
            accessibilityServiceEnabled = isAccessibilityServiceEnabled(context),
            postNotificationsGranted = isPostNotificationsGranted(context),
            overlayPermissionGranted = Settings.canDrawOverlays(context),
            batteryOptimizationIgnored = isIgnoringBatteryOptimizations(context),
            notificationListenerConnected = LedgerNotificationListenerService.isConnected,
            accessibilityServiceConnected = LedgerAccessibilityService.isConnected
        )
    }

    fun isNotificationListenerEnabled(context: Context): Boolean {
        val enabledPackages = NotificationManagerCompat.getEnabledListenerPackages(context)
        if (context.packageName in enabledPackages) return true

        val flat = Settings.Secure.getString(context.contentResolver, "enabled_notification_listeners")
            .orEmpty()
        val expected = ComponentName(context, LedgerNotificationListenerService::class.java).flattenToString()
        val shortExpected = ComponentName(context, LedgerNotificationListenerService::class.java).flattenToShortString()
        return flat.split(':').any { token ->
            token.equals(expected, ignoreCase = true) || token.equals(shortExpected, ignoreCase = true)
        }
    }

    fun isAccessibilityServiceEnabled(context: Context): Boolean {
        val expectedComponent = ComponentName(context, LedgerAccessibilityService::class.java)
        val am = context.getSystemService(Context.ACCESSIBILITY_SERVICE) as? AccessibilityManager
        val enabledServices = am?.getEnabledAccessibilityServiceList(AccessibilityServiceInfo.FEEDBACK_ALL_MASK)
            .orEmpty()
        val matchedViaManager = enabledServices.any { info ->
            val si = info.resolveInfo?.serviceInfo ?: return@any false
            si.packageName == expectedComponent.packageName && si.name == expectedComponent.className
        }
        if (matchedViaManager) return true

        val enabledRaw = Settings.Secure.getString(
            context.contentResolver,
            Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES
        ).orEmpty()
        val fullName = expectedComponent.flattenToString()
        val shortName = expectedComponent.flattenToShortString()
        return enabledRaw.split(':').any { token ->
            token.equals(fullName, ignoreCase = true) || token.equals(shortName, ignoreCase = true)
        }
    }

    fun isPostNotificationsGranted(context: Context): Boolean {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) return true
        return ContextCompat.checkSelfPermission(
            context,
            Manifest.permission.POST_NOTIFICATIONS
        ) == PackageManager.PERMISSION_GRANTED
    }

    fun isIgnoringBatteryOptimizations(context: Context): Boolean {
        val pm = context.getSystemService(Context.POWER_SERVICE) as? PowerManager ?: return false
        return pm.isIgnoringBatteryOptimizations(context.packageName)
    }

    fun appDetailsIntent(context: Context): Intent =
        Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS).apply {
            data = Uri.fromParts("package", context.packageName, null)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }

    fun notificationListenerSettingsIntent(): Intent =
        Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }

    fun accessibilitySettingsIntent(): Intent =
        Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }

    fun overlaySettingsIntent(context: Context): Intent =
        Intent(
            Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
            Uri.parse("package:${context.packageName}")
        ).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }

    // Personal sideloaded offline auto-capture app (not Play Store distributed); ColorOS requires this for keep-alive (SPEC.md §5.3).
    @SuppressLint("BatteryLife")
    fun ignoreBatteryOptimizationIntent(context: Context): Intent =
        Intent(
            Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS,
            Uri.parse("package:${context.packageName}")
        ).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }

    fun launchSafely(context: Context, primaryIntent: Intent) {
        val fallback = appDetailsIntent(context)
        try {
            context.startActivity(primaryIntent)
        } catch (_: Exception) {
            runCatching { context.startActivity(fallback) }
        }
    }
}
