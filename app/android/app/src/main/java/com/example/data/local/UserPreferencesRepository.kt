package com.example.data.local

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import com.example.ui.theme.ThemeMode
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

private val Context.wayraDataStore: DataStore<Preferences> by preferencesDataStore(name = "wayrago_prefs")

enum class DownloadMode { AUTO, MANUAL }
enum class AutoConnectionType { WIFI_ONLY, WIFI_AND_MOBILE }

data class UserPreferences(
    val onboarded: Boolean = false,
    val selectedPlace: String = "Huaraz",
    val languageCode: String = "es",
    val languageDisplayName: String = "Español",
    val themeMode: ThemeMode = ThemeMode.LIGHT,
    val largeText: Boolean = false,
    val showWari: Boolean = true,
    val reduceAnimations: Boolean = false,
    val readAloudEnabled: Boolean = true,
    val downloadMode: DownloadMode = DownloadMode.AUTO,
    val autoConnection: AutoConnectionType = AutoConnectionType.WIFI_ONLY,
    val heavyMapsWifiOnly: Boolean = true,
    val isOfflineSimulated: Boolean = true,
    val lastSyncLabel: String = "Datos del 6 de diciembre, 10:00"
)

class UserPreferencesRepository(private val context: Context) {
    private object Keys {
        val ONBOARDED = booleanPreferencesKey("onboarded")
        val SELECTED_PLACE = stringPreferencesKey("selected_place")
        val LANG_CODE = stringPreferencesKey("lang_code")
        val LANG_NAME = stringPreferencesKey("lang_name")
        val THEME_MODE = stringPreferencesKey("theme_mode")
        val LARGE_TEXT = booleanPreferencesKey("large_text")
        val SHOW_WARI = booleanPreferencesKey("show_wari")
        val REDUCE_ANIM = booleanPreferencesKey("reduce_anim")
        val READ_ALOUD = booleanPreferencesKey("read_aloud")
        val DOWNLOAD_MODE = stringPreferencesKey("download_mode")
        val AUTO_CONN = stringPreferencesKey("auto_conn")
        val HEAVY_WIFI = booleanPreferencesKey("heavy_wifi")
        val OFFLINE_SIM = booleanPreferencesKey("offline_sim")
        val LAST_SYNC = stringPreferencesKey("last_sync")
    }

    val preferencesFlow: Flow<UserPreferences> = context.wayraDataStore.data.map { prefs ->
        UserPreferences(
            onboarded = prefs[Keys.ONBOARDED] ?: false,
            selectedPlace = prefs[Keys.SELECTED_PLACE] ?: "Huaraz",
            languageCode = prefs[Keys.LANG_CODE] ?: "es",
            languageDisplayName = prefs[Keys.LANG_NAME] ?: "Español",
            themeMode = prefs[Keys.THEME_MODE]?.let { runCatching { ThemeMode.valueOf(it) }.getOrNull() } ?: ThemeMode.LIGHT,
            largeText = prefs[Keys.LARGE_TEXT] ?: false,
            showWari = prefs[Keys.SHOW_WARI] ?: true,
            reduceAnimations = prefs[Keys.REDUCE_ANIM] ?: false,
            readAloudEnabled = prefs[Keys.READ_ALOUD] ?: true,
            downloadMode = prefs[Keys.DOWNLOAD_MODE]?.let { runCatching { DownloadMode.valueOf(it) }.getOrNull() } ?: DownloadMode.AUTO,
            autoConnection = prefs[Keys.AUTO_CONN]?.let { runCatching { AutoConnectionType.valueOf(it) }.getOrNull() } ?: AutoConnectionType.WIFI_ONLY,
            heavyMapsWifiOnly = prefs[Keys.HEAVY_WIFI] ?: true,
            isOfflineSimulated = prefs[Keys.OFFLINE_SIM] ?: true,
            lastSyncLabel = prefs[Keys.LAST_SYNC] ?: "Datos del 6 de diciembre, 10:00"
        )
    }

    suspend fun setOnboarded(placeName: String) {
        context.wayraDataStore.edit {
            it[Keys.ONBOARDED] = true
            it[Keys.SELECTED_PLACE] = placeName
        }
    }

    suspend fun setSelectedPlace(placeName: String) {
        context.wayraDataStore.edit { it[Keys.SELECTED_PLACE] = placeName }
    }

    suspend fun setLanguage(code: String, displayName: String) {
        context.wayraDataStore.edit {
            it[Keys.LANG_CODE] = code
            it[Keys.LANG_NAME] = displayName
        }
    }

    suspend fun setThemeMode(mode: ThemeMode) {
        context.wayraDataStore.edit { it[Keys.THEME_MODE] = mode.name }
    }

    suspend fun setLargeText(enabled: Boolean) {
        context.wayraDataStore.edit { it[Keys.LARGE_TEXT] = enabled }
    }

    suspend fun setShowWari(enabled: Boolean) {
        context.wayraDataStore.edit { it[Keys.SHOW_WARI] = enabled }
    }

    suspend fun setReduceAnimations(enabled: Boolean) {
        context.wayraDataStore.edit { it[Keys.REDUCE_ANIM] = enabled }
    }

    suspend fun setReadAloud(enabled: Boolean) {
        context.wayraDataStore.edit { it[Keys.READ_ALOUD] = enabled }
    }

    suspend fun setDownloadMode(mode: DownloadMode) {
        context.wayraDataStore.edit { it[Keys.DOWNLOAD_MODE] = mode.name }
    }

    suspend fun setAutoConnection(conn: AutoConnectionType) {
        context.wayraDataStore.edit { it[Keys.AUTO_CONN] = conn.name }
    }

    suspend fun setHeavyMapsWifiOnly(enabled: Boolean) {
        context.wayraDataStore.edit { it[Keys.HEAVY_WIFI] = enabled }
    }

    suspend fun setOfflineSimulated(offline: Boolean, syncLabel: String? = null) {
        context.wayraDataStore.edit {
            it[Keys.OFFLINE_SIM] = offline
            if (syncLabel != null) it[Keys.LAST_SYNC] = syncLabel
        }
    }
}
