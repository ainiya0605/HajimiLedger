package com.hajimiledger.app.security

import android.app.Activity
import android.content.Context
import android.content.pm.PackageManager
import android.hardware.biometrics.BiometricManager
import android.hardware.biometrics.BiometricPrompt
import android.os.Build
import android.os.CancellationSignal
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Pure offline, zero-dependency Biometric App Lock helper (API 28+).
 * - No local app-specific PIN to forget; on Android 11+ (API 30+) falls back to the phone's own
 *   system lock-screen credential if biometric fails.
 * - Sets setConfirmationRequired(false) on Android 10+ so successful Face / Fingerprint unlock
 *   dismisses immediately without forcing an extra tap on a gray "Continue" button.
 */
object AppLockManager {

    fun isBiometricAvailable(context: Context): Boolean = runCatching {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.P) return@runCatching false
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            val manager = context.getSystemService(BiometricManager::class.java) ?: return@runCatching false
            val authenticators = BiometricManager.Authenticators.BIOMETRIC_STRONG or
                BiometricManager.Authenticators.BIOMETRIC_WEAK or
                BiometricManager.Authenticators.DEVICE_CREDENTIAL
            manager.canAuthenticate(authenticators) == BiometricManager.BIOMETRIC_SUCCESS
        } else if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            val manager = context.getSystemService(BiometricManager::class.java) ?: return@runCatching false
            @Suppress("DEPRECATION")
            manager.canAuthenticate() == BiometricManager.BIOMETRIC_SUCCESS
        } else {
            context.packageManager.hasSystemFeature(PackageManager.FEATURE_FINGERPRINT)
        }
    }.getOrDefault(false)

    fun promptBiometric(
        activity: Activity,
        title: String = "解锁基米记米",
        subtitle: String = "使用指纹、面容或系统锁屏验证",
        onSuccess: () -> Unit,
        onError: (String) -> Unit
    ) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.P) {
            onSuccess()
            return
        }
        val completed = AtomicBoolean(false)
        runCatching {
            val cancellationSignal = CancellationSignal()
            val builder = BiometricPrompt.Builder(activity)
                .setTitle(title)
                .setSubtitle(subtitle)

            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                // Critical for ColorOS / OnePlus / Pixel Face Unlock:
                // Jump directly into the app upon recognition without requiring a manual gray "Continue" tap.
                builder.setConfirmationRequired(false)
            }

            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                builder.setAllowedAuthenticators(
                    BiometricManager.Authenticators.BIOMETRIC_STRONG or
                        BiometricManager.Authenticators.BIOMETRIC_WEAK or
                        BiometricManager.Authenticators.DEVICE_CREDENTIAL
                )
            } else {
                builder.setNegativeButton("取消", activity.mainExecutor) { _, _ ->
                    if (!completed.get()) {
                        onError("验证已取消，点击下方按钮重试")
                    }
                }
            }

            builder.build().authenticate(
                cancellationSignal,
                activity.mainExecutor,
                object : BiometricPrompt.AuthenticationCallback() {
                    override fun onAuthenticationSucceeded(result: BiometricPrompt.AuthenticationResult?) {
                        if (completed.compareAndSet(false, true)) {
                            onSuccess()
                        }
                    }

                    override fun onAuthenticationError(errorCode: Int, errString: CharSequence?) {
                        if (!completed.get()) {
                            onError(errString?.toString()?.takeIf { it.isNotBlank() } ?: "验证已取消，请重试")
                        }
                    }

                    override fun onAuthenticationFailed() {
                        if (!completed.get()) {
                            onError("未识别，请重试")
                        }
                    }
                }
            )
        }.onFailure { err ->
            if (!completed.get()) {
                onError(err.message ?: "无法调起验证，请重试")
            }
        }
    }
}
