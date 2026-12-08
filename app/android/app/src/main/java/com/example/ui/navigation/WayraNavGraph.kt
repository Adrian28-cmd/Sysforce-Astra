package com.example.ui.navigation

import android.net.Uri
import androidx.compose.runtime.Composable
import androidx.navigation.NavType
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController
import androidx.navigation.navArgument
import com.example.data.local.SavedPlaceEntity
import com.example.data.local.UserPreferences
import com.example.data.local.WeatherAlarmEntity
import com.example.data.model.HistoryVar
import com.example.ui.components.BottomTab
import com.example.ui.screens.AlertDetailScreen
import com.example.ui.screens.AlertsScreen
import com.example.ui.screens.DownloadsScreen
import com.example.ui.screens.ExploreMapScreen
import com.example.ui.screens.GpsLocationScreen
import com.example.ui.screens.HistoryScreen
import com.example.ui.screens.HomeScreen
import com.example.ui.screens.MyPlacesScreen
import com.example.ui.screens.SelectLocalityScreen
import com.example.ui.screens.SettingsScreen
import com.example.ui.screens.SplashScreen
import com.example.ui.screens.WelcomeScreen
import com.example.ui.state.SysforceUiState
import com.example.ui.state.WayraViewModel

object WayraRoutes {
    const val SPLASH = "splash"
    const val WELCOME = "welcome"
    const val GPS_LOCATION = "gps_location"
    const val SELECT_LOCALITY = "select_locality"
    const val HOME = "home"
    const val EXPLORE_MAP = "explore_map"
    const val HISTORY_PATTERN = "history/{varName}"
    const val ALERTS = "alerts"
    const val ALERT_DETAIL_PATTERN = "alert_detail/{alertId}"
    const val MY_PLACES = "my_places"
    const val DOWNLOADS = "downloads"
    const val SETTINGS = "settings"

    fun historyRoute(historyVar: HistoryVar = HistoryVar.TEMP): String = "history/${historyVar.name}"
    fun alertDetailRoute(alertId: String): String = "alert_detail/${Uri.encode(alertId)}"
}

@Composable
fun WayraNavGraph(
    viewModel: WayraViewModel,
    prefs: UserPreferences,
    savedPlaces: List<SavedPlaceEntity>,
    weatherAlarms: List<WeatherAlarmEntity>,
    sysforceState: SysforceUiState,
    isSyncing: Boolean,
    lastSyncDone: Boolean
) {
    val navController = rememberNavController()

    fun navigateBottomTab(tab: BottomTab) {
        val destination = when (tab) {
            BottomTab.HOME -> WayraRoutes.HOME
            BottomTab.MAP -> WayraRoutes.EXPLORE_MAP
            BottomTab.HISTORY -> WayraRoutes.historyRoute(HistoryVar.TEMP)
            BottomTab.ALERTS -> WayraRoutes.ALERTS
        }
        navController.navigate(destination) {
            popUpTo(WayraRoutes.HOME) {
                saveState = true
            }
            launchSingleTop = true
            restoreState = (tab != BottomTab.HISTORY)
        }
    }

    NavHost(
        navController = navController,
        startDestination = WayraRoutes.SPLASH
    ) {
        composable(WayraRoutes.SPLASH) {
            SplashScreen(
                onboarded = prefs.onboarded,
                selectedPlace = prefs.selectedPlace,
                showWari = prefs.showWari,
                reduceAnimations = prefs.reduceAnimations,
                onContinueToWelcome = {
                    navController.navigate(WayraRoutes.WELCOME) {
                        popUpTo(WayraRoutes.SPLASH) { inclusive = true }
                    }
                },
                onContinueToHome = {
                    navController.navigate(WayraRoutes.HOME) {
                        popUpTo(WayraRoutes.SPLASH) { inclusive = true }
                    }
                }
            )
        }

        composable(WayraRoutes.WELCOME) {
            WelcomeScreen(
                selectedLangCode = prefs.languageCode,
                selectedLangDisplayName = prefs.languageDisplayName,
                showWari = prefs.showWari,
                reduceAnimations = prefs.reduceAnimations,
                onSelectLanguage = { code, name ->
                    viewModel.selectLanguage(code, name)
                },
                onToggleTheme = { viewModel.toggleTheme() },
                onOpenSettings = { navController.navigate(WayraRoutes.SETTINGS) },
                onContinue = { navController.navigate(WayraRoutes.GPS_LOCATION) }
            )
        }

        composable(WayraRoutes.GPS_LOCATION) {
            GpsLocationScreen(
                showWari = prefs.showWari,
                reduceAnimations = prefs.reduceAnimations,
                onToggleTheme = { viewModel.toggleTheme() },
                onBack = { navController.popBackStack() },
                onLocationFound = { resolvedPlace ->
                    viewModel.completeOnboarding(resolvedPlace)
                    navController.navigate(WayraRoutes.HOME) {
                        popUpTo(0) { inclusive = true }
                    }
                },
                onChooseManually = { navController.navigate(WayraRoutes.SELECT_LOCALITY) }
            )
        }

        composable(WayraRoutes.SELECT_LOCALITY) {
            SelectLocalityScreen(
                initialPlace = prefs.selectedPlace,
                sysforceState = sysforceState,
                onRetrySysforce = { viewModel.refreshSysforce() },
                onBack = { navController.popBackStack() },
                onOpenMyPlaces = { navController.navigate(WayraRoutes.MY_PLACES) },
                onConfirmPlace = { localityId, confirmedPlace ->
                    viewModel.completeOnboarding(confirmedPlace, localityId)
                    navController.navigate(WayraRoutes.HOME) {
                        popUpTo(0) { inclusive = true }
                    }
                }
            )
        }

        composable(WayraRoutes.HOME) {
            HomeScreen(
                selectedPlaceName = prefs.selectedPlace,
                languageCode = prefs.languageCode,
                showWari = prefs.showWari,
                reduceAnimations = prefs.reduceAnimations,
                sysforceState = sysforceState,
                onRetrySysforce = { viewModel.retryLocalityPackage() },
                onCycleLanguage = { viewModel.cycleQuickLanguage() },
                onToggleTheme = { viewModel.toggleTheme() },
                onOpenSelectLocality = { navController.navigate(WayraRoutes.SELECT_LOCALITY) },
                onOpenSettings = { navController.navigate(WayraRoutes.SETTINGS) },
                onOpenHistory = { historyVar ->
                    navController.navigate(WayraRoutes.historyRoute(historyVar)) {
                        popUpTo(WayraRoutes.HOME) { saveState = true }
                        launchSingleTop = true
                    }
                },
                onBottomTabNavigate = ::navigateBottomTab
            )
        }

        composable(WayraRoutes.EXPLORE_MAP) {
            ExploreMapScreen(
                initialPlaceName = prefs.selectedPlace,
                reduceAnimations = prefs.reduceAnimations,
                sysforceState = sysforceState,
                onSelectSysforceLocality = { id, name -> viewModel.selectSysforceLocality(id, name) },
                onRetrySysforce = { viewModel.retryLocalityPackage() },
                onBack = { navController.popBackStack() },
                onToggleTheme = { viewModel.toggleTheme() },
                onOpenHistoryForPlace = { placeName ->
                    viewModel.selectPlace(placeName)
                    navController.navigate(WayraRoutes.historyRoute(HistoryVar.TEMP)) {
                        popUpTo(WayraRoutes.HOME) { saveState = true }
                        launchSingleTop = true
                    }
                },
                onBottomTabNavigate = ::navigateBottomTab
            )
        }

        composable(
            route = WayraRoutes.HISTORY_PATTERN,
            arguments = listOf(
                navArgument("varName") {
                    type = NavType.StringType
                    defaultValue = HistoryVar.TEMP.name
                }
            )
        ) { backStackEntry ->
            val rawVar = backStackEntry.arguments?.getString("varName") ?: HistoryVar.TEMP.name
            val initialVar = HistoryVar.entries.firstOrNull { it.name == rawVar } ?: HistoryVar.TEMP
            HistoryScreen(
                selectedPlaceName = prefs.selectedPlace,
                initialVar = initialVar,
                sysforceState = sysforceState,
                onRetrySysforce = { viewModel.retryLocalityPackage() },
                onBack = { navController.popBackStack() },
                onToggleTheme = { viewModel.toggleTheme() },
                onBottomTabNavigate = ::navigateBottomTab
            )
        }

        composable(WayraRoutes.ALERTS) {
            AlertsScreen(
                alarms = weatherAlarms,
                showWari = prefs.showWari,
                reduceAnimations = prefs.reduceAnimations,
                sysforceState = sysforceState,
                onRetrySysforce = { viewModel.retryLocalityPackage() },
                onBack = { navController.popBackStack() },
                onToggleTheme = { viewModel.toggleTheme() },
                onSpeakAlert = { text -> viewModel.speakText(text) },
                onOpenAlertDetail = { alertId ->
                    navController.navigate(WayraRoutes.alertDetailRoute(alertId))
                },
                onOpenMap = { navigateBottomTab(BottomTab.MAP) },
                onSaveAlarm = { threshold -> viewModel.saveAlarm(threshold) },
                onToggleAlarm = { id, enabled -> viewModel.toggleAlarm(id, enabled) },
                onBottomTabNavigate = ::navigateBottomTab
            )
        }

        composable(
            route = WayraRoutes.ALERT_DETAIL_PATTERN,
            arguments = listOf(
                navArgument("alertId") {
                    type = NavType.StringType
                    defaultValue = ""
                }
            )
        ) { backStackEntry ->
            val alertId = backStackEntry.arguments?.getString("alertId")?.takeIf { it.isNotBlank() }
            AlertDetailScreen(
                alertId = alertId,
                showWari = prefs.showWari,
                reduceAnimations = prefs.reduceAnimations,
                sysforceState = sysforceState,
                onRetrySysforce = { viewModel.retryLocalityPackage() },
                onBack = { navController.popBackStack() },
                onToggleTheme = { viewModel.toggleTheme() },
                onSpeakDetail = { text -> viewModel.speakText(text) },
                onViewOnMap = {
                    navController.navigate(WayraRoutes.EXPLORE_MAP) {
                        popUpTo(WayraRoutes.HOME) { saveState = true }
                        launchSingleTop = true
                    }
                }
            )
        }

        composable(WayraRoutes.MY_PLACES) {
            MyPlacesScreen(
                places = savedPlaces,
                sysforceState = sysforceState,
                onBack = { navController.popBackStack() },
                onToggleTheme = { viewModel.toggleTheme() },
                onOpenPlaceOnMap = { localityName ->
                    viewModel.selectPlace(localityName)
                    navController.navigate(WayraRoutes.EXPLORE_MAP) {
                        popUpTo(WayraRoutes.HOME) { saveState = true }
                        launchSingleTop = true
                    }
                },
                onAddPlace = { shortName, locality -> viewModel.addPlace(shortName, locality) },
                onDeletePlace = { id -> viewModel.deletePlace(id) }
            )
        }

        composable(WayraRoutes.DOWNLOADS) {
            DownloadsScreen(
                selectedPlaceName = prefs.selectedPlace,
                isSyncing = isSyncing,
                lastSyncDone = lastSyncDone,
                lastSyncLabel = prefs.lastSyncLabel,
                downloadMode = prefs.downloadMode,
                autoConnection = prefs.autoConnection,
                heavyMapsWifiOnly = prefs.heavyMapsWifiOnly,
                showWari = prefs.showWari,
                reduceAnimations = prefs.reduceAnimations,
                sysforceState = sysforceState,
                onBack = { navController.popBackStack() },
                onToggleTheme = { viewModel.toggleTheme() },
                onSyncNow = { viewModel.syncNow() },
                onSetDownloadMode = { mode -> viewModel.setDownloadMode(mode) },
                onSetAutoConnection = { conn -> viewModel.setAutoConnection(conn) },
                onSetHeavyMapsWifiOnly = { enabled -> viewModel.setHeavyMapsWifiOnly(enabled) }
            )
        }

        composable(WayraRoutes.SETTINGS) {
            SettingsScreen(
                prefs = prefs,
                onBack = { navController.popBackStack() },
                onToggleTheme = { viewModel.toggleTheme() },
                onSetThemeMode = { mode -> viewModel.setThemeMode(mode) },
                onSelectLanguage = { code, name -> viewModel.selectLanguage(code, name) },
                onSetLargeText = { enabled -> viewModel.setLargeText(enabled) },
                onSetShowWari = { enabled -> viewModel.setShowWari(enabled) },
                onSetReduceAnimations = { enabled -> viewModel.setReduceAnimations(enabled) },
                onSetReadAloud = { enabled -> viewModel.setReadAloud(enabled) },
                onOpenSelectLocality = { navController.navigate(WayraRoutes.SELECT_LOCALITY) },
                onOpenMyPlaces = { navController.navigate(WayraRoutes.MY_PLACES) },
                onOpenDownloads = { navController.navigate(WayraRoutes.DOWNLOADS) },
                onOpenAlerts = {
                    navController.navigate(WayraRoutes.ALERTS) {
                        popUpTo(WayraRoutes.HOME) { saveState = true }
                        launchSingleTop = true
                    }
                }
            )
        }
    }
}
