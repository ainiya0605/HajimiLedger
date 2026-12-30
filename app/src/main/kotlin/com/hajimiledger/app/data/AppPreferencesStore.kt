package com.hajimiledger.app.data

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

private val Context.hajimiPreferencesDataStore: DataStore<Preferences> by preferencesDataStore(
    name = "hajimi_ledger_preferences"
)

class AppPreferencesStore(
    private val dataStore: DataStore<Preferences>
) {
    constructor(context: Context) : this(context.applicationContext.hajimiPreferencesDataStore)

    val preferencesFlow: Flow<AppPreferences> = dataStore.data.map { prefs ->
        val mode = prefs[KEY_INTERACTION_MODE]
            ?.let { raw -> InteractionMode.entries.firstOrNull { it.name == raw } }
            ?: InteractionMode.SILENT_AUTO_BOOK
        val countdown = (prefs[KEY_FLOATING_COUNTDOWN_SECONDS]
            ?: AppPreferences.DEFAULT_FLOATING_COUNTDOWN_SECONDS)
            .coerceIn(
                AppPreferences.MIN_FLOATING_COUNTDOWN_SECONDS,
                AppPreferences.MAX_FLOATING_COUNTDOWN_SECONDS
            )
        val themeStyle = prefs[KEY_THEME_STYLE]
            ?.let { raw -> AppThemeStyle.entries.firstOrNull { it.name == raw } }
            ?: AppThemeStyle.WARM_CREAM
        val bgOverlay = (prefs[KEY_CUSTOM_BG_OVERLAY_PERCENT]
            ?: AppPreferences.DEFAULT_BG_OVERLAY_PERCENT)
            .coerceIn(
                AppPreferences.MIN_BG_OVERLAY_PERCENT,
                AppPreferences.MAX_BG_OVERLAY_PERCENT
            )
        val bgScaleMode = prefs[KEY_CUSTOM_BG_SCALE_MODE]
            ?.let { raw -> BackgroundScaleMode.entries.firstOrNull { it.name == raw } }
            ?: BackgroundScaleMode.FIT
        val cardOpacity = (prefs[KEY_CUSTOM_BG_CARD_OPACITY_PERCENT]
            ?: AppPreferences.DEFAULT_CARD_OPACITY_PERCENT)
            .coerceIn(
                AppPreferences.MIN_CARD_OPACITY_PERCENT,
                AppPreferences.MAX_CARD_OPACITY_PERCENT
            )
        val lockTimeout = (prefs[KEY_APP_LOCK_TIMEOUT_MINUTES] ?: 0).coerceIn(0, 60)
        AppPreferences(
            autoCaptureEnabled = prefs[KEY_AUTO_CAPTURE_ENABLED] ?: true,
            interactionMode = mode,
            floatingCountdownSeconds = countdown,
            themeStyle = themeStyle,
            useDynamicColor = prefs[KEY_USE_DYNAMIC_COLOR] ?: false,
            customBackgroundPath = prefs[KEY_CUSTOM_BG_PATH]?.takeIf { it.isNotBlank() },
            customBackgroundOverlayPercent = bgOverlay,
            customBackgroundScaleMode = bgScaleMode,
            customBackgroundCardOpacityPercent = cardOpacity,
            bankDiscoveryTipDismissed = prefs[KEY_BANK_DISCOVERY_TIP_DISMISSED] ?: false,
            appLockEnabled = prefs[KEY_APP_LOCK_ENABLED] ?: false,
            appLockUseBiometric = prefs[KEY_APP_LOCK_USE_BIOMETRIC] ?: true,
            appLockPinHash = prefs[KEY_APP_LOCK_PIN_HASH]?.takeIf { it.isNotBlank() },
            appLockTimeoutMinutes = lockTimeout,
            appLockSecureRecents = prefs[KEY_APP_LOCK_SECURE_RECENTS] ?: true
        )
    }

    suspend fun setAutoCaptureEnabled(enabled: Boolean) {
        dataStore.edit { it[KEY_AUTO_CAPTURE_ENABLED] = enabled }
    }

    suspend fun setInteractionMode(mode: InteractionMode) {
        dataStore.edit { it[KEY_INTERACTION_MODE] = mode.name }
    }

    suspend fun setFloatingCountdownSeconds(seconds: Int) {
        val clamped = seconds.coerceIn(
            AppPreferences.MIN_FLOATING_COUNTDOWN_SECONDS,
            AppPreferences.MAX_FLOATING_COUNTDOWN_SECONDS
        )
        dataStore.edit { it[KEY_FLOATING_COUNTDOWN_SECONDS] = clamped }
    }

    suspend fun setThemeStyle(style: AppThemeStyle) {
        dataStore.edit { it[KEY_THEME_STYLE] = style.name }
    }

    suspend fun setUseDynamicColor(enabled: Boolean) {
        dataStore.edit { it[KEY_USE_DYNAMIC_COLOR] = enabled }
    }

    suspend fun setCustomBackgroundPath(path: String?) {
        dataStore.edit { prefs ->
            if (path.isNullOrBlank()) {
                prefs.remove(KEY_CUSTOM_BG_PATH)
            } else {
                prefs[KEY_CUSTOM_BG_PATH] = path
            }
        }
    }

    suspend fun setCustomBackgroundOverlayPercent(percent: Int) {
        val clamped = percent.coerceIn(
            AppPreferences.MIN_BG_OVERLAY_PERCENT,
            AppPreferences.MAX_BG_OVERLAY_PERCENT
        )
        dataStore.edit { it[KEY_CUSTOM_BG_OVERLAY_PERCENT] = clamped }
    }

    suspend fun setCustomBackgroundScaleMode(mode: BackgroundScaleMode) {
        dataStore.edit { it[KEY_CUSTOM_BG_SCALE_MODE] = mode.name }
    }

    suspend fun setCustomBackgroundCardOpacityPercent(percent: Int) {
        val clamped = percent.coerceIn(
            AppPreferences.MIN_CARD_OPACITY_PERCENT,
            AppPreferences.MAX_CARD_OPACITY_PERCENT
        )
        dataStore.edit { it[KEY_CUSTOM_BG_CARD_OPACITY_PERCENT] = clamped }
    }

    suspend fun setBankDiscoveryTipDismissed(dismissed: Boolean) {
        dataStore.edit { it[KEY_BANK_DISCOVERY_TIP_DISMISSED] = dismissed }
    }

    suspend fun setAppLockEnabled(enabled: Boolean) {
        dataStore.edit { it[KEY_APP_LOCK_ENABLED] = enabled }
    }

    suspend fun setAppLockUseBiometric(useBiometric: Boolean) {
        dataStore.edit { it[KEY_APP_LOCK_USE_BIOMETRIC] = useBiometric }
    }

    suspend fun setAppLockPinHash(pinHash: String?) {
        dataStore.edit { prefs ->
            if (pinHash.isNullOrBlank()) {
                prefs.remove(KEY_APP_LOCK_PIN_HASH)
            } else {
                prefs[KEY_APP_LOCK_PIN_HASH] = pinHash
            }
        }
    }

    suspend fun setAppLockTimeoutMinutes(minutes: Int) {
        dataStore.edit { it[KEY_APP_LOCK_TIMEOUT_MINUTES] = minutes.coerceIn(0, 60) }
    }

    suspend fun setAppLockSecureRecents(enabled: Boolean) {
        dataStore.edit { it[KEY_APP_LOCK_SECURE_RECENTS] = enabled }
    }

    companion object {
        private val KEY_AUTO_CAPTURE_ENABLED = booleanPreferencesKey("auto_capture_enabled")
        private val KEY_INTERACTION_MODE = stringPreferencesKey("interaction_mode")
        private val KEY_FLOATING_COUNTDOWN_SECONDS = intPreferencesKey("floating_countdown_seconds")
        private val KEY_THEME_STYLE = stringPreferencesKey("theme_style")
        private val KEY_USE_DYNAMIC_COLOR = booleanPreferencesKey("use_dynamic_color")
        private val KEY_CUSTOM_BG_PATH = stringPreferencesKey("custom_bg_path")
        private val KEY_CUSTOM_BG_OVERLAY_PERCENT = intPreferencesKey("custom_bg_overlay_percent")
        private val KEY_CUSTOM_BG_SCALE_MODE = stringPreferencesKey("custom_bg_scale_mode")
        private val KEY_CUSTOM_BG_CARD_OPACITY_PERCENT = intPreferencesKey("custom_bg_card_opacity_percent")
        private val KEY_BANK_DISCOVERY_TIP_DISMISSED = booleanPreferencesKey("bank_discovery_tip_dismissed")
        private val KEY_APP_LOCK_ENABLED = booleanPreferencesKey("app_lock_enabled")
        private val KEY_APP_LOCK_USE_BIOMETRIC = booleanPreferencesKey("app_lock_use_biometric")
        private val KEY_APP_LOCK_PIN_HASH = stringPreferencesKey("app_lock_pin_hash")
        private val KEY_APP_LOCK_TIMEOUT_MINUTES = intPreferencesKey("app_lock_timeout_minutes")
        private val KEY_APP_LOCK_SECURE_RECENTS = booleanPreferencesKey("app_lock_secure_recents")
    }
}
