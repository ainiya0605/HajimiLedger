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
        AppPreferences(
            autoCaptureEnabled = prefs[KEY_AUTO_CAPTURE_ENABLED] ?: true,
            interactionMode = mode,
            floatingCountdownSeconds = countdown,
            themeStyle = themeStyle,
            useDynamicColor = prefs[KEY_USE_DYNAMIC_COLOR] ?: false,
            customBackgroundPath = prefs[KEY_CUSTOM_BG_PATH]?.takeIf { it.isNotBlank() },
            customBackgroundOverlayPercent = bgOverlay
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

    companion object {
        private val KEY_AUTO_CAPTURE_ENABLED = booleanPreferencesKey("auto_capture_enabled")
        private val KEY_INTERACTION_MODE = stringPreferencesKey("interaction_mode")
        private val KEY_FLOATING_COUNTDOWN_SECONDS = intPreferencesKey("floating_countdown_seconds")
        private val KEY_THEME_STYLE = stringPreferencesKey("theme_style")
        private val KEY_USE_DYNAMIC_COLOR = booleanPreferencesKey("use_dynamic_color")
        private val KEY_CUSTOM_BG_PATH = stringPreferencesKey("custom_bg_path")
        private val KEY_CUSTOM_BG_OVERLAY_PERCENT = intPreferencesKey("custom_bg_overlay_percent")
    }
}
