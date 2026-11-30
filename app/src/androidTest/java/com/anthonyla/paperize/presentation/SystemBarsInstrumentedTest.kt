package com.anthonyla.paperize.presentation

import android.app.Activity
import android.content.Context
import android.content.res.Configuration
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.material3.Text
import androidx.compose.ui.test.hasScrollAction
import androidx.compose.ui.test.junit4.v2.createEmptyComposeRule
import androidx.core.view.ViewCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.datastore.preferences.core.edit
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
import com.anthonyla.paperize.data.repository.SettingsRepositoryImpl
import com.anthonyla.paperize.data.repository.dataStore
import com.anthonyla.paperize.presentation.common.components.OnboardingLayout
import com.anthonyla.paperize.presentation.common.theme.PaperizeTheme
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

    @Test fun onboardingScrollsBetweenTheSystemBars() {
        ActivityScenario.launch(ComponentActivity::class.java).use { scenario ->
            scenario.onActivity {
                WindowCompat.enableEdgeToEdge(it.window)
                it.setContent {
                    PaperizeTheme(false, false) {
                        OnboardingLayout(title = "Title", iconContent = {}, content = {}, actions = { Text("Action") })
                    }
                }
            }
            val scroll = compose.onNode(hasScrollAction()).fetchSemanticsNode().boundsInWindow
            scenario.onActivity {
                val bars = ViewCompat.getRootWindowInsets(it.window.decorView)!!
                    .getInsets(WindowInsetsCompat.Type.systemBars())
                assertTrue(bars.top > 0 && bars.bottom > 0)
                assertEquals(bars.top.toFloat(), scroll.top, 1f)
                assertEquals((it.window.decorView.height - bars.bottom).toFloat(), scroll.bottom, 1f)
            }
        }
    }
}
