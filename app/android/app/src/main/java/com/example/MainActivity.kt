package com.example

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.runtime.getValue
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.example.ui.navigation.WayraNavGraph
import com.example.ui.state.WayraViewModel
import com.example.ui.theme.WayraGoTheme

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            val wayraViewModel: WayraViewModel = viewModel()
            val prefs by wayraViewModel.preferences.collectAsStateWithLifecycle()
            val savedPlaces by wayraViewModel.savedPlaces.collectAsStateWithLifecycle()
            val weatherAlarms by wayraViewModel.weatherAlarms.collectAsStateWithLifecycle()
            val sysforceState by wayraViewModel.sysforceState.collectAsStateWithLifecycle()
            val isSyncing by wayraViewModel.isSyncing.collectAsStateWithLifecycle()
            val lastSyncDone by wayraViewModel.lastSyncDone.collectAsStateWithLifecycle()

            WayraGoTheme(
                themeMode = prefs.themeMode,
                largeText = prefs.largeText
            ) {
                WayraNavGraph(
                    viewModel = wayraViewModel,
                    prefs = prefs,
                    savedPlaces = savedPlaces,
                    weatherAlarms = weatherAlarms,
                    sysforceState = sysforceState,
                    isSyncing = isSyncing,
                    lastSyncDone = lastSyncDone
                )
            }
        }
    }
}
