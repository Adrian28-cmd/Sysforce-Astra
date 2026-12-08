package com.example.ui.state

import android.app.Application
import android.speech.tts.TextToSpeech
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.example.data.local.AutoConnectionType
import com.example.data.local.DownloadMode
import com.example.data.local.SavedPlaceEntity
import com.example.data.local.UserPreferences
import com.example.data.local.UserPreferencesRepository
import com.example.data.local.WayraDatabase
import com.example.data.local.WeatherAlarmEntity
import com.example.data.model.WayraCatalog
import com.example.data.repository.SysforceRepository
import com.example.data.repository.WayraRepository
import com.example.ui.theme.ThemeMode
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import java.util.Locale

class WayraViewModel(application: Application) : AndroidViewModel(application) {
    private val prefsRepo = UserPreferencesRepository(application)
    private val db = WayraDatabase.getInstance(application)
    private val repo = WayraRepository(db.savedPlaceDao(), db.weatherAlarmDao())
    private val sysforceRepo = SysforceRepository()
    private val sysforceCoordinator = SysforceCoordinator(
        dataSource = sysforceRepo,
        scope = viewModelScope
    )

    val preferences: StateFlow<UserPreferences> = prefsRepo.preferencesFlow
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), UserPreferences())

    val savedPlaces: StateFlow<List<SavedPlaceEntity>> = repo.savedPlaces
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    val weatherAlarms: StateFlow<List<WeatherAlarmEntity>> = repo.weatherAlarms
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    val sysforceState: StateFlow<SysforceUiState> = sysforceCoordinator.state

    private val _isSyncing = MutableStateFlow(false)
    val isSyncing: StateFlow<Boolean> = _isSyncing.asStateFlow()

    private val _lastSyncDone = MutableStateFlow(false)
    val lastSyncDone: StateFlow<Boolean> = _lastSyncDone.asStateFlow()

    private var tts: TextToSpeech? = null
    private var ttsReady = false

    init {
        viewModelScope.launch {
            repo.ensureSeeded()
            val savedPlaceName = runCatching { prefsRepo.preferencesFlow.first().selectedPlace }
                .getOrNull()
                ?.takeIf { it.isNotBlank() }
                ?: "Huaraz"
            sysforceCoordinator.refreshAll(preferredLocalityName = savedPlaceName)
        }
        viewModelScope.launch {
            sysforceCoordinator.state.collect { sf ->
                val loading = sf.isLoadingAny
                _isSyncing.value = loading
                if (!loading && sf.isBackendHealthy != null) {
                    _lastSyncDone.value = sf.isBackendHealthy == true
                    prefsRepo.setOfflineSimulated(
                        offline = sf.isBackendHealthy != true,
                        syncLabel = sf.lastSyncUtcLabel
                    )
                }
            }
        }
        tts = TextToSpeech(application) { status ->
            if (status == TextToSpeech.SUCCESS) {
                val res = tts?.setLanguage(Locale("es", "PE"))
                ttsReady = res != TextToSpeech.LANG_MISSING_DATA && res != TextToSpeech.LANG_NOT_SUPPORTED
                if (!ttsReady) {
                    tts?.setLanguage(Locale("es", "ES"))
                    ttsReady = true
                }
            }
        }
    }

    fun speakText(text: String) {
        if (!preferences.value.readAloudEnabled) return
        if (ttsReady) {
            tts?.stop()
            tts?.speak(text, TextToSpeech.QUEUE_FLUSH, null, "wayrago_tts")
        }
    }

    fun toggleTheme() {
        val current = preferences.value.themeMode
        val next = if (current == ThemeMode.DARK) ThemeMode.LIGHT else ThemeMode.DARK
        setThemeMode(next)
    }

    fun setThemeMode(mode: ThemeMode) {
        viewModelScope.launch { prefsRepo.setThemeMode(mode) }
    }

    fun selectLanguage(code: String, displayName: String? = null) {
        val resolvedName = displayName
            ?: WayraCatalog.allLanguages.firstOrNull { it.code == code }?.displayName
            ?: when (code) {
                "quh" -> "Quechua de Huaylas"
                "quc" -> "Quechua de Conchucos"
                else -> "Español"
            }
        viewModelScope.launch { prefsRepo.setLanguage(code, resolvedName) }
    }

    fun cycleQuickLanguage() {
        val current = preferences.value.languageCode
        val next = when (current) {
            "es" -> "quh" to "Quechua (Áncash)"
            "quh", "quc" -> "ay" to "Aimara"
            else -> "es" to "Español"
        }
        selectLanguage(next.first, next.second)
    }

    fun completeOnboarding(placeName: String, localityId: String? = null) {
        viewModelScope.launch { prefsRepo.setOnboarded(placeName) }
        if (localityId != null) {
            sysforceCoordinator.selectLocality(localityId, placeName)
        } else {
            sysforceCoordinator.selectLocalityByName(placeName)
        }
    }

    fun selectPlace(placeName: String) {
        viewModelScope.launch { prefsRepo.setSelectedPlace(placeName) }
        sysforceCoordinator.selectLocalityByName(placeName)
    }

    fun selectSysforceLocality(localityId: String?, placeName: String) {
        viewModelScope.launch { prefsRepo.setSelectedPlace(placeName) }
        sysforceCoordinator.selectLocality(localityId, placeName)
    }

    fun refreshSysforce() {
        val current = sysforceState.value
        sysforceCoordinator.refreshAll(
            preferredLocalityId = current.selectedLocalityId,
            preferredLocalityName = preferences.value.selectedPlace
        )
    }

    fun retryLocalityPackage() {
        sysforceCoordinator.retryPackage()
    }

    fun dismissDemoExpiredNotice() {
        sysforceCoordinator.dismissDemoExpiredNotice()
    }

    fun setLargeText(enabled: Boolean) {
        viewModelScope.launch { prefsRepo.setLargeText(enabled) }
    }

    fun setShowWari(enabled: Boolean) {
        viewModelScope.launch { prefsRepo.setShowWari(enabled) }
    }

    fun setReduceAnimations(enabled: Boolean) {
        viewModelScope.launch { prefsRepo.setReduceAnimations(enabled) }
    }

    fun setReadAloud(enabled: Boolean) {
        viewModelScope.launch { prefsRepo.setReadAloud(enabled) }
    }

    fun setDownloadMode(mode: DownloadMode) {
        viewModelScope.launch { prefsRepo.setDownloadMode(mode) }
    }

    fun setAutoConnection(conn: AutoConnectionType) {
        viewModelScope.launch { prefsRepo.setAutoConnection(conn) }
    }

    fun setHeavyMapsWifiOnly(enabled: Boolean) {
        viewModelScope.launch { prefsRepo.setHeavyMapsWifiOnly(enabled) }
    }

    fun syncNow() {
        refreshSysforce()
    }

    fun addPlace(shortName: String, localityName: String) {
        viewModelScope.launch {
            repo.addSavedPlace(shortName, localityName)
        }
    }

    fun deletePlace(id: Int) {
        viewModelScope.launch {
            repo.deleteSavedPlace(id)
        }
    }

    fun saveAlarm(thresholdCelsius: Int) {
        val place = preferences.value.selectedPlace
        viewModelScope.launch {
            repo.addTemperatureAlarm(thresholdCelsius, place)
        }
    }

    fun toggleAlarm(id: Int, enabled: Boolean) {
        viewModelScope.launch {
            repo.toggleAlarm(id, enabled)
        }
    }

    override fun onCleared() {
        sysforceCoordinator.close()
        tts?.stop()
        tts?.shutdown()
        super.onCleared()
    }
}
