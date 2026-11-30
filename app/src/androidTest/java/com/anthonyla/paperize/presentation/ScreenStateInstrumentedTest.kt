package com.anthonyla.paperize.presentation

import android.content.Context
import androidx.compose.runtime.Composable
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.junit4.StateRestorationTester
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.lifecycle.SavedStateHandle
import androidx.test.core.app.ApplicationProvider
import com.anthonyla.paperize.R
import com.anthonyla.paperize.core.WallpaperMode
import com.anthonyla.paperize.data.repository.SettingsRepositoryImpl
import com.anthonyla.paperize.domain.repository.SettingsRepository
import com.anthonyla.paperize.presentation.common.theme.PaperizeTheme
import com.anthonyla.paperize.presentation.screens.settings.SettingsScreen
import com.anthonyla.paperize.presentation.screens.settings.SettingsViewModel
import com.anthonyla.paperize.presentation.screens.wallpaper_view.WallpaperViewScreen
import com.anthonyla.paperize.presentation.screens.wallpaper_view.WallpaperViewViewModel
import com.anthonyla.paperize.presentation.screens.wallpaper_mode_selection.WallpaperModeSelectionScreen
import com.anthonyla.paperize.service.SettingsCoordinator
import com.anthonyla.paperize.service.worker.WallpaperScheduler
import java.lang.reflect.Proxy
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.filterNotNull
import org.junit.Rule
import org.junit.Test

class ScreenStateInstrumentedTest {
    @get:Rule val compose = createComposeRule()
    private val context = ApplicationProvider.getApplicationContext<Context>()
    private val mode = MutableStateFlow<WallpaperMode?>(null)
    private val settings = object : SettingsRepository by SettingsRepositoryImpl(context) {
        override fun getWallpaperModeFlow(): Flow<WallpaperMode> = mode.filterNotNull()
    }

    private val coordinator = SettingsCoordinator(context, settings, unused(), unused(), WallpaperScheduler(context))

    private fun setContent(content: @Composable () -> Unit) =
        compose.setContent { PaperizeTheme(darkMode = null, dynamicTheming = false, content = content) }

    private fun node(text: Int) = compose.onNodeWithText(context.getString(text))

    @Test fun settingsOfferNoModeSwitchUntilTheModeLoads() {
        val viewModel = SettingsViewModel(settings, coordinator)
        setContent { SettingsScreen(onNavigateBack = {}, onNavigateToPrivacy = {}, viewModel = viewModel) }

        node(R.string.mode_static).assertDoesNotExist()
        node(R.string.switch_button).assertIsNotEnabled()

        mode.value = WallpaperMode.LIVE
        node(R.string.mode_live_wallpaper).assertExists()
        node(R.string.switch_button).assertIsEnabled()
    }

    @Test fun viewerOffersNothingUntilTheModeLoads() {
        val viewModel = WallpaperViewViewModel(
            SavedStateHandle(mapOf("wallpaperId" to "id", "wallpaperUri" to "", "wallpaperName" to "name")),
            context, settings
        )
        setContent { WallpaperViewScreen(onBackClick = {}, viewModel = viewModel) }

        node(R.string.set_wallpaper).assertDoesNotExist()
        node(R.string.individual_wallpaper_static_only).assertDoesNotExist()

        mode.value = WallpaperMode.LIVE
        node(R.string.set_wallpaper).assertDoesNotExist()
        node(R.string.individual_wallpaper_static_only).assertExists()

        mode.value = WallpaperMode.STATIC
        node(R.string.set_wallpaper).assertExists()
    }

    @Test fun settingsDialogsSurviveRecreation() {
        mode.value = WallpaperMode.STATIC
        val viewModel = SettingsViewModel(settings, coordinator)
        val restoration = StateRestorationTester(compose)
        restoration.setContent {
            SettingsScreen(onNavigateBack = {}, onNavigateToPrivacy = {}, viewModel = viewModel)
        }

        node(R.string.switch_button).performClick()
        restoration.emulateSavedInstanceStateRestore()
        node(R.string.switch_mode_dialog_description).assertExists()
        node(R.string.cancel).performClick()

        node(R.string.reset_all_data).performScrollTo().performClick()
        restoration.emulateSavedInstanceStateRestore()
        node(R.string.reset_to_default).assertExists()
    }

    @Test fun chosenModeSurvivesRecreation() {
        val viewModel = SettingsViewModel(settings, coordinator)
        val restoration = StateRestorationTester(compose)
        restoration.setContent { WallpaperModeSelectionScreen(onModeSelected = {}, viewModel = viewModel) }
        val continueButton = hasText(context.getString(R.string.continue_button))
        fun awaitEntrance() =
            compose.waitUntil(10_000) { compose.onAllNodes(continueButton).fetchSemanticsNodes().isNotEmpty() }

        awaitEntrance()
        node(R.string.live_wallpaper_mode).performScrollTo().performClick()
        restoration.emulateSavedInstanceStateRestore()
        awaitEntrance()
        node(R.string.continue_button).assertIsEnabled()
    }
}

private inline fun <reified T> unused(): T =
    Proxy.newProxyInstance(T::class.java.classLoader, arrayOf(T::class.java)) { _, method, _ -> error(method.name) } as T
