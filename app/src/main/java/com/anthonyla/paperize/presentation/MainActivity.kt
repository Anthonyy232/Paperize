package com.anthonyla.paperize.presentation

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.core.view.WindowCompat
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.anthonyla.paperize.BuildConfig
import com.anthonyla.paperize.domain.model.AppSettings
import com.anthonyla.paperize.presentation.common.theme.PaperizeTheme
import com.anthonyla.paperize.presentation.screens.settings.SettingsViewModel
import com.anthonyla.paperize.presentation.screens.settings.WhatsNewSheet
import dagger.hilt.android.AndroidEntryPoint

@AndroidEntryPoint
class MainActivity : ComponentActivity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        WindowCompat.enableEdgeToEdge(window)
        // Edge-to-edge removes the scrim behind three-button navigation.
        window.isNavigationBarContrastEnforced = true

        setContent {
            val settingsViewModel: SettingsViewModel = hiltViewModel()

            val currentSettings by settingsViewModel.appSettings.collectAsStateWithLifecycle()
            val themeSettings = currentSettings ?: AppSettings()

            PaperizeTheme(
                darkMode = themeSettings.darkMode,
                dynamicTheming = themeSettings.dynamicTheming
            ) {
                Surface(
                    modifier = Modifier.fillMaxSize(),
                    color = MaterialTheme.colorScheme.background
                ) {
                    currentSettings?.let { settings ->
                        NavigationGraph(
                            firstLaunch = settings.firstLaunch,
                            animate = settings.animate,
                            onFirstLaunchComplete = settingsViewModel::completeFirstLaunch
                        )
                        if (!settings.firstLaunch && settings.lastSeenVersionCode < BuildConfig.VERSION_CODE) {
                            WhatsNewSheet(onDismiss = { settingsViewModel.markReleaseSeen() })
                        }
                    }
                }
            }
        }
    }
}
