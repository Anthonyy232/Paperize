package com.anthonyla.paperize.presentation

import android.app.Activity
import android.content.Context
import android.content.res.Configuration
import androidx.compose.ui.test.junit4.v2.createEmptyComposeRule
import androidx.core.view.WindowCompat
import androidx.datastore.preferences.core.edit
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
import com.anthonyla.paperize.data.repository.SettingsRepositoryImpl
import com.anthonyla.paperize.data.repository.dataStore
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

class SystemBarsInstrumentedTest {
    @get:Rule val compose = createEmptyComposeRule()
    private val context = ApplicationProvider.getApplicationContext<Context>()
    private val settings = SettingsRepositoryImpl(context)
    private val systemDark =
        context.resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK == Configuration.UI_MODE_NIGHT_YES

    private fun Activity.controller() = WindowCompat.getInsetsController(window, window.decorView)

    private fun <A : Activity> ActivityScenario<A>.darkIcons(): Pair<Boolean, Boolean> {
        compose.waitForIdle()
        lateinit var icons: Pair<Boolean, Boolean>
        onActivity {
            icons = it.controller().run { isAppearanceLightStatusBars to isAppearanceLightNavigationBars }
        }
        return icons
    }

    private fun <A : Activity> ActivityScenario<A>.changeConfiguration() = onActivity {
        it.window.decorView.dispatchConfigurationChanged(
            Configuration(it.resources.configuration).apply { screenWidthDp += 1 }
        )
    }

    @Test fun iconsFollowTheAppThemeAfterAConfigurationChange() {
        val previous = runBlocking { context.dataStore.data.first() }
        val appDark = !systemDark
        runBlocking { settings.updateDarkMode(appDark) }
        try {
            ActivityScenario.launch(MainActivity::class.java).use { scenario ->
                compose.waitUntil(10_000) { scenario.darkIcons() == (!appDark to !appDark) }
                scenario.changeConfiguration()
                assertEquals(!appDark to !appDark, scenario.darkIcons())
                scenario.onActivity { assertTrue(it.window.isNavigationBarContrastEnforced) }
            }
        } finally {
            runBlocking { context.dataStore.edit { it.clear(); it += previous } }
        }
    }
}
