package com.hajimiledger.app.data

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.core.stringSetPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import com.hajimiledger.core.parser.SupportedPackages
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
        val lockTimeout = (prefs[KEY_APP_LOCK_TIMEOUT_MINUTES] ?: 0).coerceIn(0, 60)
        val enabledOptionalAcc = prefs[KEY_ENABLED_OPTIONAL_ACC_PACKAGES]
            ?.intersect(SupportedPackages.OPTIONAL_ECOMMERCE_ACCESSIBILITY_PACKAGES)
            ?: emptySet()
        AppPreferences(
            autoCaptureEnabled = prefs[KEY_AUTO_CAPTURE_ENABLED] ?: true,
            interactionMode = mode,
            floatingCountdownSeconds = countdown,
            themeStyle = themeStyle,
            useDynamicColor = prefs[KEY_USE_DYNAMIC_COLOR] ?: false,
            bankDiscoveryTipDismissed = prefs[KEY_BANK_DISCOVERY_TIP_DISMISSED] ?: false,
            screenshotTipDismissed = prefs[KEY_SCREENSHOT_TIP_DISMISSED] ?: false,
            appLockEnabled = prefs[KEY_APP_LOCK_ENABLED] ?: false,
            appLockTimeoutMinutes = lockTimeout,
            allowScreenshot = prefs[KEY_ALLOW_SCREENSHOT] ?: false,
            hideInRecents = prefs[KEY_HIDE_IN_RECENTS] ?: true,
            enabledOptionalAccessibilityPackages = enabledOptionalAcc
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

    suspend fun setBankDiscoveryTipDismissed(dismissed: Boolean) {
        dataStore.edit { it[KEY_BANK_DISCOVERY_TIP_DISMISSED] = dismissed }
    }

    suspend fun setScreenshotTipDismissed(dismissed: Boolean) {
        dataStore.edit { it[KEY_SCREENSHOT_TIP_DISMISSED] = dismissed }
    }

    suspend fun setAppLockEnabled(enabled: Boolean) {
        dataStore.edit { it[KEY_APP_LOCK_ENABLED] = enabled }
    }

    suspend fun setAppLockTimeoutMinutes(minutes: Int) {
        dataStore.edit { it[KEY_APP_LOCK_TIMEOUT_MINUTES] = minutes.coerceIn(0, 60) }
    }

    suspend fun setAllowScreenshot(allow: Boolean) {
        dataStore.edit { it[KEY_ALLOW_SCREENSHOT] = allow }
    }

    suspend fun setHideInRecents(hide: Boolean) {
        dataStore.edit { it[KEY_HIDE_IN_RECENTS] = hide }
    }

    suspend fun setOptionalAccessibilityPackagesEnabled(packages: Set<String>, enabled: Boolean) {
        val valid = packages.intersect(SupportedPackages.OPTIONAL_ECOMMERCE_ACCESSIBILITY_PACKAGES)
        if (valid.isEmpty()) return
        dataStore.edit { prefs ->
            val current = prefs[KEY_ENABLED_OPTIONAL_ACC_PACKAGES]
                ?.intersect(SupportedPackages.OPTIONAL_ECOMMERCE_ACCESSIBILITY_PACKAGES)
                .orEmpty()
            prefs[KEY_ENABLED_OPTIONAL_ACC_PACKAGES] = if (enabled) {
                current + valid
            } else {
                current - valid
            }
        }
    }

    companion object {
        private val KEY_AUTO_CAPTURE_ENABLED = booleanPreferencesKey("auto_capture_enabled")
        private val KEY_INTERACTION_MODE = stringPreferencesKey("interaction_mode")
        private val KEY_FLOATING_COUNTDOWN_SECONDS = intPreferencesKey("floating_countdown_seconds")
        private val KEY_THEME_STYLE = stringPreferencesKey("theme_style")
        private val KEY_USE_DYNAMIC_COLOR = booleanPreferencesKey("use_dynamic_color")
        private val KEY_BANK_DISCOVERY_TIP_DISMISSED = booleanPreferencesKey("bank_discovery_tip_dismissed")
        private val KEY_SCREENSHOT_TIP_DISMISSED = booleanPreferencesKey("screenshot_tip_dismissed")
        private val KEY_APP_LOCK_ENABLED = booleanPreferencesKey("app_lock_enabled")
        private val KEY_APP_LOCK_TIMEOUT_MINUTES = intPreferencesKey("app_lock_timeout_minutes")
        private val KEY_ALLOW_SCREENSHOT = booleanPreferencesKey("allow_screenshot")
        private val KEY_HIDE_IN_RECENTS = booleanPreferencesKey("hide_in_recents")
        private val KEY_ENABLED_OPTIONAL_ACC_PACKAGES = stringSetPreferencesKey("enabled_optional_accessibility_packages")
    }
}
