package com.anthonyla.paperize.presentation

import android.content.ClipboardManager
import android.content.Context
import android.graphics.Bitmap
import androidx.compose.runtime.Composable
import androidx.compose.ui.test.assertHasClickAction
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasScrollToIndexAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isEnabled
import androidx.compose.ui.test.junit4.StateRestorationTester
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performScrollToIndex
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.pinch
import androidx.compose.ui.test.swipeLeft
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.viewModelScope
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import androidx.test.platform.app.InstrumentationRegistry
import com.anthonyla.paperize.R
import com.anthonyla.paperize.core.ScreenType
import com.anthonyla.paperize.core.WallpaperMode
import com.anthonyla.paperize.data.database.PaperizeDatabase
import com.anthonyla.paperize.data.database.entities.AlbumEntity
import com.anthonyla.paperize.data.repository.AlbumRepositoryImpl
import com.anthonyla.paperize.data.repository.SettingsRepositoryImpl
import com.anthonyla.paperize.data.repository.WallpaperRepositoryImpl
import com.anthonyla.paperize.data.settingsStore
import com.anthonyla.paperize.data.source.AndroidDocumentSource
import com.anthonyla.paperize.domain.model.AppSettings
import com.anthonyla.paperize.domain.model.DarkMode
import com.anthonyla.paperize.domain.model.ScheduleSettings
import com.anthonyla.paperize.domain.model.WallpaperFrame
import com.anthonyla.paperize.domain.platform.RotationScheduler
import com.anthonyla.paperize.domain.platform.ScheduleUpdate
import com.anthonyla.paperize.domain.platform.WallpaperActions
import com.anthonyla.paperize.domain.repository.AlbumRepository
import com.anthonyla.paperize.domain.repository.SettingsRepository
import com.anthonyla.paperize.domain.usecase.ImportWallpapersUseCase
import com.anthonyla.paperize.domain.usecase.RefreshFolderUseCase
import com.anthonyla.paperize.domain.usecase.SettingsCoordinator
import com.anthonyla.paperize.measureWork
import com.anthonyla.paperize.presentation.common.theme.PaperizeTheme
import com.anthonyla.paperize.presentation.screens.album_view.AlbumViewScreen
import com.anthonyla.paperize.presentation.screens.album_view.AlbumViewViewModel
import com.anthonyla.paperize.presentation.screens.folder_view.FolderViewScreen
import com.anthonyla.paperize.presentation.screens.folder_view.FolderViewViewModel
import com.anthonyla.paperize.presentation.screens.settings.SettingsScreen
import com.anthonyla.paperize.presentation.screens.settings.SettingsViewModel
import com.anthonyla.paperize.presentation.screens.settings.WhatsNewOnUpdate
import com.anthonyla.paperize.presentation.screens.wallpaper_mode_selection.WallpaperModeSelectionScreen
import com.anthonyla.paperize.presentation.screens.wallpaper_view.WallpaperViewScreen
import com.anthonyla.paperize.presentation.screens.wallpaper_view.WallpaperViewViewModel
import com.anthonyla.paperize.service.worker.WallpaperScheduler
import com.anthonyla.paperize.testFolder
import com.anthonyla.paperize.testWallpaper
import java.io.File
import java.io.IOException
import java.lang.reflect.Proxy
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assume.assumeTrue
import org.junit.Rule
import org.junit.Test

class ScreenStateInstrumentedTest {
    @get:Rule val compose = createComposeRule()
    private val context = ApplicationProvider.getApplicationContext<Context>()
    private val mode = MutableStateFlow<WallpaperMode?>(null)
    private val settings =
        object : SettingsRepository by SettingsRepositoryImpl(context.settingsStore) {
            override fun getWallpaperModeFlow(): Flow<WallpaperMode> = mode.filterNotNull()

            override suspend fun getWallpaperMode() = WallpaperMode.STATIC

            override suspend fun updateScheduleSettings(transform: (ScheduleSettings) -> ScheduleSettings) =
                transform(ScheduleSettings())
        }
    private val coordinator = coordinator(unused())

    private fun coordinator(albums: AlbumRepository) =
        SettingsCoordinator(settings, albums, WallpaperScheduler(context), unused(), unused())

    private fun setContent(content: @Composable () -> Unit) = compose.setContent {
        PaperizeTheme(darkMode = DarkMode.FOLLOW_SYSTEM, dynamicTheming = false, content = content)
    }

    private fun node(text: Int) = compose.onNodeWithText(context.getString(text))

    @Test
    fun releaseNotesDismissEvenWhenSavingFails() {
        val failedWrite = CompletableDeferred<Unit>()
        val failingSettings =
            object : SettingsRepository by settings {
                override suspend fun markReleaseSeen() {
                    failedWrite.complete(Unit)
                    throw IOException("Storage full")
                }
            }
        val viewModel = SettingsViewModel(failingSettings, coordinator)
        try {
            setContent { WhatsNewOnUpdate(AppSettings(firstLaunch = false), viewModel::markReleaseSeen) }
            node(R.string.got_it).performScrollTo().performClick()
            compose.waitUntil(10_000) { failedWrite.isCompleted }
            node(R.string.got_it).assertDoesNotExist()
        } finally {
            viewModel.viewModelScope.cancel()
        }
    }

    @Test
    fun settingsOfferNoModeSwitchUntilTheModeLoads() {
        val viewModel = SettingsViewModel(settings, coordinator)
        setContent { SettingsScreen(onNavigateBack = {}, onNavigateToPrivacy = {}, viewModel = viewModel) }

        node(R.string.mode_static).assertDoesNotExist()
        node(R.string.switch_button).assertIsNotEnabled()

        mode.value = WallpaperMode.LIVE
        node(R.string.mode_live_wallpaper).assertExists()
        node(R.string.switch_button).assertIsEnabled()
    }

    @Test
    fun currentWallpaperViewerShowsFilenameWithoutApplyControls() {
        mode.value = WallpaperMode.STATIC
        val viewModel =
            WallpaperViewViewModel(
                SavedStateHandle(
                    mapOf(
                        "wallpaperId" to "id",
                        "wallpaperUri" to "content://test/image",
                        "wallpaperName" to "sunset.jpg",
                        "showApply" to false,
                    )
                ),
                settings,
                unused(),
                unused(),
                coordinator,
            )
        setContent { WallpaperViewScreen(onNavigateBack = {}, viewModel = viewModel) }

        compose.onNodeWithText("sunset.jpg").assertExists()
        compose.onNodeWithContentDescription(context.getString(android.R.string.copy)).assertIsEnabled()
        compose.waitUntil(10_000) {
            compose
                .onAllNodes(hasText(context.getString(R.string.wallpaper_not_found)))
                .fetchSemanticsNodes()
                .isNotEmpty()
        }
        node(R.string.set_wallpaper).assertDoesNotExist()
        mode.value = WallpaperMode.LIVE
        node(R.string.set_wallpaper).assertDoesNotExist()
        compose.onNodeWithContentDescription(context.getString(android.R.string.copy)).performClick()
        val clipboard = context.getSystemService(ClipboardManager::class.java)
        assertEquals("sunset.jpg", clipboard.primaryClip?.getItemAt(0)?.text?.toString())
    }

    @Test
    fun fillFramingIsTemporaryUntilApplied() {
        val file = File.createTempFile("preview", ".png", context.cacheDir)
        val bitmap = Bitmap.createBitmap(400, 200, Bitmap.Config.ARGB_8888)
        file.outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
        bitmap.recycle()
        val db = Room.inMemoryDatabaseBuilder(context, PaperizeDatabase::class.java).build()
        val uri = file.toURI().toString()
        val applied = mutableListOf<WallpaperFrame?>()
        val actions =
            object : WallpaperActions by unused<WallpaperActions>() {
                override fun apply(
                    wallpaperId: String,
                    screen: ScreenType,
                    startSequenceHere: Boolean,
                    frame: WallpaperFrame?,
                ) {
                    applied.add(frame)
                }
            }
        val viewModel =
            WallpaperViewViewModel(
                SavedStateHandle(
                    mapOf("wallpaperId" to "photo", "wallpaperUri" to uri, "wallpaperName" to "photo.png")
                ),
                settings,
                actions,
                WallpaperRepositoryImpl(db),
                coordinator,
            )
        try {
            runBlocking {
                db.albumDao().insertAlbum(AlbumEntity("album", "A", null))
                AlbumRepositoryImpl(AndroidDocumentSource(context), db).addWallpapersToAlbum(
                    "album",
                    listOf(testWallpaper("photo", "album", uri)),
                ) { _, _ ->
                }
            }
            mode.value = WallpaperMode.STATIC
            setContent { WallpaperViewScreen(onNavigateBack = {}, viewModel = viewModel) }
            fun openDialog() {
                node(R.string.set_wallpaper).performClick()
                awaitImage(context.getString(R.string.fill))
            }
            openDialog()
            val preview = compose.onNodeWithContentDescription(context.getString(R.string.fill))
            preview.performTouchInput { swipeLeft() }
            node(R.string.reset_to_default).assertIsEnabled()
            node(R.string.cancel).performClick()
            assertEquals(0, applied.size)
            openDialog()
            node(R.string.reset_to_default).assertIsNotEnabled()
            preview.performTouchInput { swipeLeft() }
            node(R.string.lock_screen_btn).performScrollTo().performClick()
            check(checkNotNull(applied.single()).x > 0.5f)
        } finally {
            viewModel.viewModelScope.cancel()
            db.close()
            file.delete()
        }
    }

    @Test
    fun liveViewerAsksBeforeChangingAlbumsAndKeepsRotationPaused() {
        val file = File.createTempFile("live", ".png", context.cacheDir)
        val bitmap = Bitmap.createBitmap(100, 100, Bitmap.Config.ARGB_8888)
        file.outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
        bitmap.recycle()
        val uri = file.toURI().toString()
        val db = Room.inMemoryDatabaseBuilder(context, PaperizeDatabase::class.java).build()
        val albums = AlbumRepositoryImpl(AndroidDocumentSource(context), db)
        val wallpapers = WallpaperRepositoryImpl(db)
        val schedule = MutableStateFlow(ScheduleSettings(liveAlbumId = "old", enableChanger = false))
        val liveSettings =
            object : SettingsRepository by settings {
                override suspend fun getWallpaperMode() = WallpaperMode.LIVE

                override fun getScheduleSettingsFlow() = schedule

                override suspend fun getScheduleSettings() = schedule.value

                override suspend fun updateScheduleSettings(transform: (ScheduleSettings) -> ScheduleSettings) =
                    transform(schedule.value).also { schedule.value = it }
            }
        val actions =
            object : WallpaperActions by unused<WallpaperActions>() {
                override fun isLiveWallpaperActive() = true
            }
        val scheduler =
            object : RotationScheduler by unused<RotationScheduler>() {
                override fun updateSchedules(settings: ScheduleSettings, mode: WallpaperMode, update: ScheduleUpdate) =
                    Unit
            }
        val viewModel =
            WallpaperViewViewModel(
                SavedStateHandle(
                    mapOf("wallpaperId" to "photo", "wallpaperUri" to uri, "wallpaperName" to "photo.png")
                ),
                liveSettings,
                actions,
                wallpapers,
                SettingsCoordinator(liveSettings, albums, scheduler, actions, wallpapers),
            )
        try {
            runBlocking {
                db.albumDao().insertAlbum(AlbumEntity("old", "Old album", null))
                db.albumDao().insertAlbum(AlbumEntity("new", "New album", null))
                albums.addWallpapersToAlbum("new", listOf(testWallpaper("photo", "new", uri))) { _, _ -> }
            }
            mode.value = WallpaperMode.LIVE
            setContent { WallpaperViewScreen(onNavigateBack = {}, viewModel = viewModel) }
            node(R.string.set_wallpaper).performClick()
            compose.waitUntil(10_000) { compose.onAllNodes(hasText("New album")).fetchSemanticsNodes().isNotEmpty() }
            compose.onNodeWithText("Old album").assertExists()
            node(R.string.home_screen_btn).assertDoesNotExist()
            node(R.string.cancel).performClick()
            assertEquals("old", schedule.value.liveAlbumId)
            node(R.string.set_wallpaper).performClick()
            compose.waitUntil(10_000) {
                compose
                    .onAllNodes(hasText(context.getString(R.string.switch_button)) and isEnabled())
                    .fetchSemanticsNodes()
                    .isNotEmpty()
            }
            val label = context.getString(R.string.fill)
            awaitImage(label)
            compose.onNodeWithContentDescription(label).performScrollTo().performTouchInput {
                pinch(
                    percentOffset(0.4f, 0.4f),
                    percentOffset(0.6f, 0.6f),
                    percentOffset(0.1f, 0.1f),
                    percentOffset(0.9f, 0.9f),
                )
            }
            node(R.string.switch_button).performClick()
            compose.waitUntil(10_000) { schedule.value.liveAlbumId == "new" }
            assertEquals(false, schedule.value.enableChanger)
            val current = runBlocking { wallpapers.getCurrentWallpaperFlow("new", ScreenType.LIVE).first() }
            assertEquals("photo", current?.id)
            check(checkNotNull(current).zoom > 1f)
        } finally {
            viewModel.viewModelScope.cancel()
            db.close()
            file.delete()
        }
    }

    @Test
    fun viewerOffersNothingUntilTheModeLoads() {
        val viewModel =
            WallpaperViewViewModel(
                SavedStateHandle(mapOf("wallpaperId" to "id", "wallpaperUri" to "", "wallpaperName" to "name")),
                settings,
                unused(),
                unused(),
                coordinator,
            )
        setContent { WallpaperViewScreen(onNavigateBack = {}, viewModel = viewModel) }

        node(R.string.set_wallpaper).assertDoesNotExist()

        mode.value = WallpaperMode.LIVE
        node(R.string.set_wallpaper).assertExists()

        mode.value = WallpaperMode.STATIC
        node(R.string.set_wallpaper).assertExists()
    }

    @Test
    fun settingsDialogsSurviveRecreation() {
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

    @Test
    fun chosenModeSurvivesRecreation() {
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

    private fun awaitImage(name: String) =
        compose.waitUntil(10_000) {
            compose.onAllNodes(hasContentDescription(name)).fetchSemanticsNodes().isNotEmpty()
        }

    @Test
    fun folderGridLoadsDistantPagesAndRestoresRemovedImages() {
        val database = Room.inMemoryDatabaseBuilder(context, PaperizeDatabase::class.java).build()
        val albums = AlbumRepositoryImpl(AndroidDocumentSource(context), database)
        val viewModel =
            FolderViewViewModel(
                SavedStateHandle(mapOf("folderId" to "folder")),
                albums,
                RefreshFolderUseCase(albums, unused()),
            )
        try {
            val images =
                List(520) {
                    val uri = "android.resource://${context.packageName}/${R.drawable.ic_notification}#$it"
                    testWallpaper("image-$it", "album", uri, "folder")
                        .copy(addedAt = it.toLong(), fileName = "Image $it")
                }
            runBlocking {
                database.albumDao().insertAlbum(AlbumEntity("album", "Album", null))
                albums.addFolderToAlbum(testFolder("folder", "album").copy(wallpapers = images)) { _, _ -> }
                albums.removeWallpaper("image-0")
            }
            var selected: String? = null
            setContent {
                FolderViewScreen(
                    onNavigateBack = {},
                    onNavigateToWallpaperView = { selected = it.id },
                    viewModel = viewModel,
                )
            }
            awaitImage(images.last().fileName)
            val grid = compose.onNode(hasScrollToIndexAction())
            val index = 350
            val target = images.asReversed()[index]
            grid.performScrollToIndex(index)
            awaitImage(target.fileName)
            compose.onNodeWithContentDescription(target.fileName).performClick()
            assertEquals(target.id, selected)
            grid.performScrollToIndex(images.size)
            awaitImage(images.first().fileName)
            compose.onNodeWithContentDescription(images.first().fileName).performClick()
            compose.waitUntil(10_000) {
                compose
                    .onAllNodes(hasText(context.getString(R.string.removed_wallpapers)))
                    .fetchSemanticsNodes()
                    .isEmpty()
            }
            awaitImage(images.first().fileName)
            compose.onNodeWithContentDescription(images.first().fileName).performClick()
            assertEquals("image-0", selected)
        } finally {
            viewModel.viewModelScope.cancel()
            database.close()
        }
    }

    @Test
    fun selectionBenchmark() {
        val size = InstrumentationRegistry.getArguments().getString("selectionSize")?.toInt() ?: 0
        assumeTrue(size > 0)
        withAlbumView { albums, viewModel ->
            val prefix = "android.resource://${context.packageName}/${R.drawable.ic_notification}#"
            val images = List(size) { testWallpaper("image-$it", "album", "$prefix$it") }
            runBlocking { albums.addWallpapersToAlbum("album", images) { _, _ -> } }
            measureWork(
                "select-all-state",
                beforeEach = {
                    compose.runOnIdle { viewModel.clearSelection() }
                    compose.waitForIdle()
                },
            ) {
                compose.runOnUiThread { viewModel.selectAll() }
                runBlocking { withTimeout(10_000) { viewModel.selectedWallpapers.first { it.size == size } } }
            }
            val id = images[size / 2].id
            compose.runOnIdle {
                measureWork("toggle-selected-pair") {
                    viewModel.toggleWallpaperSelection(id)
                    assertEquals(size - 1, viewModel.selectedWallpapers.value.size)
                    viewModel.toggleWallpaperSelection(id)
                    assertEquals(size, viewModel.selectedWallpapers.value.size)
                }
            }
        }
    }

    @Test
    fun folderOnlyAlbumExplainsDateModifiedAndKeepsTheSelection() = withAlbumView { albums, _ ->
        val sort = compose.onNodeWithContentDescription(context.getString(R.string.sort))
        sort.performClick()
        node(R.string.sort_folders_hint).assertDoesNotExist()
        node(R.string.sort_date_modified_desc).performScrollTo().performClick()

        runBlocking {
            albums.addFolderToAlbum(testFolder("folder", "album").copy(name = "Mountains")) { _, _ -> }
        }
        compose.waitUntil(10_000) { compose.onAllNodes(hasText("Mountains")).fetchSemanticsNodes().isNotEmpty() }
        sort.performClick()
        listOf(
                R.string.sort_name_asc,
                R.string.sort_name_desc,
                R.string.sort_date_added_asc,
                R.string.sort_date_added_desc,
                R.string.sort_date_modified_asc,
                R.string.sort_date_modified_desc,
            )
            .forEach { node(it).assertHasClickAction().assertIsEnabled() }
        node(R.string.sort_date_modified_desc).assertIsSelected()
        node(R.string.sort_folders_hint).performScrollTo().assertIsDisplayed()
    }

    @Test
    fun selectingAllIncludesUnloadedDirectImagesAndSkipsNestedOnes() = withAlbumView { albums, viewModel ->
        val images =
            List(520) {
                val uri = "android.resource://${context.packageName}/${R.drawable.ic_notification}#$it"
                testWallpaper("image-$it", "album", uri).copy(addedAt = it.toLong(), fileName = "Image $it")
            }
        runBlocking {
            val nested = images[0].copy(id = "nested", folderId = "folder")
            albums.addFolderToAlbum(testFolder("folder", "album").copy(wallpapers = listOf(nested))) { _, _ -> }
            albums.addWallpapersToAlbum("album", images) { _, _ -> }
        }
        awaitImage(images.last().fileName)
        val index = 350
        val target = images.asReversed()[index]
        val folderCount = 1
        compose.onNode(hasScrollToIndexAction()).performScrollToIndex(folderCount + index)
        awaitImage(target.fileName)
        compose.runOnIdle { viewModel.toggleWallpaperSelection(target.id) }
        compose.onNodeWithContentDescription(context.getString(R.string.content_desc_select_all)).performClick()
        compose.waitUntil(10_000) { viewModel.selectedWallpapers.value.size == images.size }
        val all = viewModel.selectedWallpapers.value
        assertEquals(images.map { it.id }.toSet(), all)
        assertEquals(setOf("folder"), viewModel.selectedFolders.value)
        compose.onNodeWithContentDescription(target.fileName).performClick()
        compose.onNodeWithContentDescription(context.getString(R.string.content_desc_select_all)).assertExists()
        assertEquals(all - target.id, viewModel.selectedWallpapers.value)
        assertEquals(images.size, all.size)
    }

    @Test
    fun deleteAlbumClosesOnConfirmAndFailureShowsAMessage() {
        val deletion = CompletableDeferred<Unit>()
        withAlbumView(onDelete = { deletion.await() }) { _, _ ->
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

    private fun withAlbumView(
        onDelete: suspend () -> Unit = { error("Unexpected deletion") },
        test: (AlbumRepository, AlbumViewViewModel) -> Unit,
    ) {
        val database = Room.inMemoryDatabaseBuilder(context, PaperizeDatabase::class.java).build()
        val albums =
            object : AlbumRepository by AlbumRepositoryImpl(AndroidDocumentSource(context), database) {
                override suspend fun deleteAlbum(albumId: String) = onDelete()
            }
        val viewModel =
            AlbumViewViewModel(
                SavedStateHandle(mapOf("albumId" to "album")),
                albums,
                ImportWallpapersUseCase(unused(), albums),
                coordinator(albums),
            )
        try {
            runBlocking { database.albumDao().insertAlbum(AlbumEntity("album", "Album", null)) }
            setContent {
                AlbumViewScreen(
                    onNavigateBack = {},
                    onNavigateToFolder = {},
                    onNavigateToWallpaperView = {},
                    viewModel = viewModel,
                )
            }
            test(albums, viewModel)
        } finally {
            viewModel.viewModelScope.cancel()
            database.close()
        }
    }
}

internal inline fun <reified T> unused(): T =
    Proxy.newProxyInstance(T::class.java.classLoader, arrayOf(T::class.java)) { _, method, _ -> error(method.name) }
        as T
