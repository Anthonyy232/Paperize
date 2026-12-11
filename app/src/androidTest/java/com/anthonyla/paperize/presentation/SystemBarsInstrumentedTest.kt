package com.anthonyla.paperize.presentation

import android.app.Activity
import android.content.Context
import android.content.res.Configuration
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.material3.Text
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.test.hasScrollAction
import androidx.compose.ui.test.junit4.v2.createEmptyComposeRule
import androidx.core.view.ViewCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.lifecycle.SavedStateHandle
import androidx.navigation.NavHostController
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController
import androidx.room.Room
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
import com.anthonyla.paperize.data.AppData
import com.anthonyla.paperize.data.database.PaperizeDatabase
import com.anthonyla.paperize.data.repository.SettingsRepositoryImpl
import com.anthonyla.paperize.data.repository.WallpaperRepositoryImpl
import com.anthonyla.paperize.domain.model.DarkMode
import com.anthonyla.paperize.presentation.common.components.OnboardingLayout
import com.anthonyla.paperize.presentation.common.theme.PaperizeTheme
import com.anthonyla.paperize.presentation.screens.wallpaper_view.WallpaperViewScreen
import com.anthonyla.paperize.presentation.screens.wallpaper_view.WallpaperViewViewModel
import com.anthonyla.paperize.service.AndroidWallpaperActions
import com.anthonyla.paperize.withRawStore
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

class SystemBarsInstrumentedTest {
    @get:Rule val compose = createEmptyComposeRule()
    private val context = ApplicationProvider.getApplicationContext<Context>()
    private val settings = SettingsRepositoryImpl(AppData.open(context).settings)
    private val db = Room.inMemoryDatabaseBuilder(context, PaperizeDatabase::class.java).build()
    private val systemDark =
        context.resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK == Configuration.UI_MODE_NIGHT_YES

    @After fun close() = db.close()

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

    @Test fun iconsFollowTheAppThemeAfterAConfigurationChange() = runBlocking {
        val appDark = !systemDark
        withRawStore(context) {
            settings.updateDarkMode(appDark)
            ActivityScenario.launch(MainActivity::class.java).use { scenario ->
                compose.waitUntil(10_000) { scenario.darkIcons() == (!appDark to !appDark) }
                scenario.changeConfiguration()
                assertEquals(!appDark to !appDark, scenario.darkIcons())
                scenario.onActivity { assertTrue(it.window.isNavigationBarContrastEnforced) }
            }
        }
    }

    private fun viewModel() = WallpaperViewViewModel(
        SavedStateHandle(mapOf("wallpaperId" to "id", "wallpaperUri" to "", "wallpaperName" to "name")),
        settings, WallpaperRepositoryImpl(db), AndroidWallpaperActions(context)
    )

    @Test fun viewerKeepsLightIconsAndHandsThemBackToTheTheme() {
        val darkMode = mutableStateOf(DarkMode.LIGHT)
        val viewerShown = mutableStateOf(false)
        val viewModel = viewModel()
        ActivityScenario.launch(ComponentActivity::class.java).use { scenario ->
            scenario.onActivity {
                it.setContent {
                    PaperizeTheme(darkMode.value, false) {
                        if (viewerShown.value) WallpaperViewScreen(onNavigateBack = {}, viewModel = viewModel)
                    }
                }
            }
            fun show(shown: Boolean) = compose.runOnIdle { viewerShown.value = shown }
            fun setDark(dark: DarkMode) = compose.runOnIdle { darkMode.value = dark }

            assertEquals(true to true, scenario.darkIcons())
            show(true)
            assertEquals(false to false, scenario.darkIcons())
            setDark(DarkMode.DARK)
            assertEquals(false to false, scenario.darkIcons())
            show(false)
            assertEquals(false to false, scenario.darkIcons())

            show(true)
            setDark(DarkMode.LIGHT)
            assertEquals(false to false, scenario.darkIcons())
            show(false)
            assertEquals(true to true, scenario.darkIcons())

            setDark(DarkMode.FOLLOW_SYSTEM)
            show(true)
            scenario.changeConfiguration()
            assertEquals(false to false, scenario.darkIcons())
            show(false)
            assertEquals(!systemDark to !systemDark, scenario.darkIcons())
        }
    }

    @Test fun overlappingViewersKeepLightIconsAndHandThemBackToTheTheme() {
        lateinit var nav: NavHostController
        val viewModel = viewModel()
        ActivityScenario.launch(ComponentActivity::class.java).use { scenario ->
            scenario.onActivity {
                it.setContent {
                    PaperizeTheme(DarkMode.LIGHT, false) {
                        nav = rememberNavController()
                        NavHost(nav, startDestination = "album") {
                            composable("album") {}
                            composable("viewer") { WallpaperViewScreen(onNavigateBack = {}, viewModel = viewModel) }
                        }
                    }
                }
            }
            fun settle() { compose.mainClock.autoAdvance = true }
            fun midTransition(change: () -> Unit) {
                compose.mainClock.autoAdvance = false
                compose.runOnUiThread(change)
                compose.mainClock.advanceTimeBy(100)
            }

            assertEquals(true to true, scenario.darkIcons())
            midTransition { nav.navigate("viewer") }
            midTransition { nav.navigate("viewer") }
            settle()
            assertEquals(false to false, scenario.darkIcons())

            compose.runOnIdle { nav.popBackStack() }
            assertEquals(false to false, scenario.darkIcons())

            midTransition { nav.popBackStack() }
            midTransition { nav.navigate("viewer") }
            settle()
            assertEquals(false to false, scenario.darkIcons())

            compose.runOnIdle { nav.popBackStack() }
            assertEquals(true to true, scenario.darkIcons())
        }
    }

    @Test fun onboardingScrollsBetweenTheSystemBars() {
        ActivityScenario.launch(ComponentActivity::class.java).use { scenario ->
            scenario.onActivity {
                WindowCompat.enableEdgeToEdge(it.window)
                it.setContent {
                    PaperizeTheme(DarkMode.LIGHT, false) {
                        OnboardingLayout(title = "Title", iconContent = {}, content = {}, actions = { Text("Action") })
                    }
                }
            }
            val scroll = compose.onNode(hasScrollAction()).fetchSemanticsNode().boundsInWindow
            scenario.onActivity {
                val bars = ViewCompat.getRootWindowInsets(it.window.decorView)!!
                    .getInsets(WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout())
                assertTrue(bars.top > 0 && bars.bottom > 0)
                assertEquals(bars.top.toFloat(), scroll.top, 1f)
                assertEquals((it.window.decorView.height - bars.bottom).toFloat(), scroll.bottom, 1f)
            }
        }
    }
}
