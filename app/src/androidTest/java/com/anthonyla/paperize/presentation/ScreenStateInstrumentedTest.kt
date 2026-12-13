package com.anthonyla.paperize.presentation

import android.content.Context
import androidx.compose.runtime.Composable
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.StateRestorationTester
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.lifecycle.SavedStateHandle
import androidx.test.core.app.ApplicationProvider
import com.anthonyla.paperize.R
import com.anthonyla.paperize.core.WallpaperMode
import com.anthonyla.paperize.data.AppData
import com.anthonyla.paperize.data.repository.SettingsRepositoryImpl
import com.anthonyla.paperize.domain.model.DarkMode
import com.anthonyla.paperize.domain.model.ScheduleSettings
import com.anthonyla.paperize.domain.repository.AlbumRepository
import com.anthonyla.paperize.domain.repository.SettingsRepository
import com.anthonyla.paperize.domain.usecase.ImportWallpapersUseCase
import com.anthonyla.paperize.domain.usecase.SettingsCoordinator
import com.anthonyla.paperize.presentation.common.theme.PaperizeTheme
import com.anthonyla.paperize.presentation.screens.album_view.AlbumViewScreen
import com.anthonyla.paperize.presentation.screens.album_view.AlbumViewViewModel
import com.anthonyla.paperize.presentation.screens.settings.SettingsScreen
import com.anthonyla.paperize.presentation.screens.settings.SettingsViewModel
import com.anthonyla.paperize.presentation.screens.wallpaper_mode_selection.WallpaperModeSelectionScreen
import com.anthonyla.paperize.presentation.screens.wallpaper_view.WallpaperViewScreen
import com.anthonyla.paperize.presentation.screens.wallpaper_view.WallpaperViewViewModel
import com.anthonyla.paperize.service.worker.WallpaperScheduler
import com.anthonyla.paperize.testAlbum
import java.lang.reflect.Proxy
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.flowOf
import org.junit.Rule
import org.junit.Test

class ScreenStateInstrumentedTest {
    @get:Rule val compose = createComposeRule()
    private val context = ApplicationProvider.getApplicationContext<Context>()
    private val mode = MutableStateFlow<WallpaperMode?>(null)
    private val settings = object : SettingsRepository by SettingsRepositoryImpl(AppData.open(context).settings) {
        override fun getWallpaperModeFlow(): Flow<WallpaperMode> = mode.filterNotNull()
        override suspend fun getWallpaperMode() = WallpaperMode.STATIC
        override suspend fun updateScheduleSettings(transform: (ScheduleSettings) -> ScheduleSettings) =
            transform(ScheduleSettings())
    }
    private val coordinator = coordinator(unused())

    private fun coordinator(albums: AlbumRepository) =
        SettingsCoordinator(settings, unused(), albums, WallpaperScheduler(context), unused())

    private fun setContent(content: @Composable () -> Unit) =
        compose.setContent { PaperizeTheme(darkMode = DarkMode.FOLLOW_SYSTEM, dynamicTheming = false, content = content) }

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
            settings, unused()
        )
        setContent { WallpaperViewScreen(onNavigateBack = {}, viewModel = viewModel) }

        node(R.string.set_wallpaper).assertDoesNotExist()
        node(R.string.individual_wallpaper_static_only).assertDoesNotExist()

        mode.value = WallpaperMode.LIVE
        node(R.string.set_wallpaper).assertDoesNotExist()
        node(R.string.individual_wallpaper_static_only).assertExists()

        mode.value = WallpaperMode.STATIC
        node(R.string.set_wallpaper).assertExists()
    }

    @Test fun viewerOpenedFromCurrentWallpaperOffersNoApplyAction() {
        mode.value = WallpaperMode.STATIC
        val viewModel = WallpaperViewViewModel(
            SavedStateHandle(
                mapOf(
                    "wallpaperId" to "id", "wallpaperUri" to "", "wallpaperName" to "name",
                    "showApply" to false
                )
            ),
            settings, unused()
        )
        setContent { WallpaperViewScreen(onNavigateBack = {}, viewModel = viewModel) }

        node(R.string.set_wallpaper).assertDoesNotExist()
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

    @Test fun deleteAlbumClosesOnConfirmAndFailureShowsAMessage() {
        val deletion = CompletableDeferred<Unit>()
        val albums = object : AlbumRepository by unused() {
            override fun getAlbumByIdFlow(albumId: String) = flowOf(testAlbum(albumId))
            override suspend fun deleteAlbum(albumId: String) = deletion.await()
        }
        val viewModel = AlbumViewViewModel(
            SavedStateHandle(mapOf("albumId" to "album")), albums, ImportWallpapersUseCase(unused(), albums),
            coordinator(albums)
        )
        setContent {
            AlbumViewScreen(
                onNavigateBack = {}, onNavigateToFolder = {}, onNavigateToWallpaperView = {}, viewModel = viewModel
            )
        }
        val deleteButton = compose.onNodeWithContentDescription(context.getString(R.string.delete_album))

        deleteButton.performClick()
        node(R.string.confirm).performClick()
        node(R.string.delete_album_question).assertDoesNotExist()
        deleteButton.performClick()
        node(R.string.delete_album_question).assertDoesNotExist()

        deletion.completeExceptionally(IllegalStateException())
        node(R.string.delete_album_failed).assertExists()
    }
}

private inline fun <reified T> unused(): T =
    Proxy.newProxyInstance(T::class.java.classLoader, arrayOf(T::class.java)) { _, method, _ -> error(method.name) } as T
