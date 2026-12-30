package com.hajimiledger.app.security

import android.app.KeyguardManager
import android.content.Context
import android.content.Intent

/**
 * Delegates App Lock strictly to Android's native system screen-unlock flow via KeyguardManager.
 * Whatever unlock method the user configured on their phone (under-display fingerprint, face,
 * pattern, or system PIN) is used directly, returning RESULT_OK immediately on success with
 * zero ColorOS/OnePlus BiometricPrompt confirmation-button hangs or forgotten app-specific PINs.
 */
object AppLockManager {

    fun isDeviceLockAvailable(context: Context): Boolean = runCatching {
        val km = context.getSystemService(Context.KEYGUARD_SERVICE) as? KeyguardManager ?: return@runCatching false
        km.isDeviceSecure
    }.getOrDefault(false)

    @Suppress("DEPRECATION")
    fun createUnlockIntent(
        context: Context,
        title: String = "解锁基米记米",
        description: String = "使用手机锁屏方式验证身份"
    ): Intent? = runCatching {
        val km = context.getSystemService(Context.KEYGUARD_SERVICE) as? KeyguardManager ?: return@runCatching null
        if (!km.isDeviceSecure) return@runCatching null
        km.createConfirmDeviceCredentialIntent(title, description)
    }.getOrNull()
}
