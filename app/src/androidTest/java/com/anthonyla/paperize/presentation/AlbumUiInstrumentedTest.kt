package com.anthonyla.paperize.presentation

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Color
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertRangeInfoEquals
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ApplicationProvider
import com.anthonyla.paperize.R
import com.anthonyla.paperize.core.WallpaperMode
import com.anthonyla.paperize.domain.model.AlbumSummary
import com.anthonyla.paperize.domain.model.DarkMode
import com.anthonyla.paperize.domain.model.MIN_INTERVAL_MINUTES
import com.anthonyla.paperize.domain.model.ScheduleSettings
import com.anthonyla.paperize.domain.model.WallpaperEffects
import com.anthonyla.paperize.presentation.common.theme.PaperizeTheme
import com.anthonyla.paperize.presentation.screens.library.LibraryScreen
import com.anthonyla.paperize.presentation.screens.library.components.AlbumItem
import com.anthonyla.paperize.presentation.screens.wallpaper.WallpaperScreen
import com.anthonyla.paperize.presentation.screens.wallpaper.components.CurrentWallpaperPreview
import com.anthonyla.paperize.presentation.screens.wallpaper.components.DEBOUNCE_DELAY_MS
import com.anthonyla.paperize.presentation.screens.wallpaper.components.SLIDER_EFFECT_STEPS
import com.anthonyla.paperize.presentation.screens.wallpaper.components.TimeIntervalPicker
import com.anthonyla.paperize.testAlbumSummary
import com.anthonyla.paperize.testWallpaper
import java.io.File
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.flow.MutableSharedFlow
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

class AlbumUiInstrumentedTest {
    @get:Rule val compose = createComposeRule()
    private val context = ApplicationProvider.getApplicationContext<Context>()

    private fun showWallpaperScreen(
        settings: () -> ScheduleSettings,
        onEdit: ((ScheduleSettings) -> ScheduleSettings) -> Unit,
        mode: () -> WallpaperMode = { WallpaperMode.STATIC },
    ) = compose.setContent {
        PaperizeTheme(DarkMode.LIGHT, false) {
            WallpaperScreen(
                albums = emptyList(),
                scheduleSettings = settings(),
                animate = true,
                wallpaperMode = mode(),
                onToggleChanger = {},
                onSelectAlbum = { _, _ -> },
                onUpdateScheduleSettings = onEdit,
                onChangeWallpaperNow = {},
                homeWallpaper = null,
                lockWallpaper = null,
                liveWallpaper = null,
                onNavigateToWallpaperView = {},
                onRemoveWallpaper = {},
            )
        }
    }

    @Test
    fun livePreviewOpensAndRemovesOnlyTheLiveWallpaper() {
        val live = testWallpaper("live", "album", "content://test/live").copy(fileName = "sky.jpg")
        val viewed = mutableListOf<String>()
        val removed = mutableListOf<String>()
        compose.setContent {
            PaperizeTheme(DarkMode.LIGHT, false) {
                WallpaperScreen(
                    albums = emptyList(),
                    scheduleSettings = ScheduleSettings(liveAlbumId = "album"),
                    animate = false,
                    wallpaperMode = WallpaperMode.LIVE,
                    onToggleChanger = {},
                    onSelectAlbum = { _, _ -> },
                    onUpdateScheduleSettings = {},
                    onChangeWallpaperNow = {},
                    homeWallpaper = testWallpaper("old"),
                    lockWallpaper = null,
                    liveWallpaper = live,
                    onNavigateToWallpaperView = { viewed.add(it.id) },
                    onRemoveWallpaper = { removed.add(it.id) },
                )
            }
        }
        compose
            .onNodeWithContentDescription(context.getString(R.string.content_desc_current_home_wallpaper))
            .assertDoesNotExist()
        compose.onNodeWithContentDescription("sky.jpg").performClick()
        compose.onNodeWithContentDescription(context.getString(R.string.remove_selected_title, 1)).performClick()
        assertEquals(listOf(live.id), viewed)
        assertEquals(listOf(live.id), removed)
    }

    @Test
    fun currentWallpaperImagesAndRemoveButtonsTargetTheirOwnWallpaper() {
        val home = testWallpaper("home", uri = "content://test/home")
        val lock = testWallpaper("lock", uri = "content://test/lock")
        val viewed = mutableListOf<String>()
        val removed = mutableListOf<String>()
        compose.setContent {
            PaperizeTheme(DarkMode.LIGHT, false) {
                CurrentWallpaperPreview(
                    home,
                    lock,
                    null,
                    ScheduleSettings(),
                    animate = false,
                    onView = { viewed.add(it.id) },
                    onRemove = { removed.add(it.id) },
                )
            }
        }

        fun tap(description: Int) = compose.onNodeWithContentDescription(context.getString(description)).performClick()
        tap(R.string.content_desc_current_home_wallpaper)
        tap(R.string.content_desc_current_lock_wallpaper)
        tap(R.string.content_desc_remove_lock_wallpaper)
        tap(R.string.content_desc_remove_home_wallpaper)
        assertEquals(listOf(home.id, lock.id), viewed)
        assertEquals(listOf(lock.id, home.id), removed)
    }

    private fun slider(index: Int = 0) =
        compose.onAllNodes(SemanticsMatcher.keyIsDefined(SemanticsActions.SetProgress))[index].performScrollTo()

    private fun slide(index: Int, percentage: Float) {
        slider(index).performSemanticsAction(SemanticsActions.SetProgress) { assertTrue(it(percentage)) }
    }

    @Test
    fun perScreenEffectsRequireAnEnabledScreenInStaticMode() {
        val mode = mutableStateOf(WallpaperMode.STATIC)
        showWallpaperScreen({ ScheduleSettings() }, {}, { mode.value })
        val blur = context.getString(R.string.change_blur)
        compose.onNodeWithText(blur).assertDoesNotExist()
        compose.onNodeWithText(context.getString(R.string.adaptive_brightness)).performScrollTo().assertIsDisplayed()
        compose.runOnIdle { mode.value = WallpaperMode.LIVE }
        compose.onNodeWithText(blur).performScrollTo().assertIsDisplayed()
    }

    @Test
    fun effectSlidersRouteReleasedValuesToEnabledScreensAndLiveMode() {
        val settings =
            mutableStateOf(
                ScheduleSettings(
                    homeEnabled = true,
                    lockEnabled = true,
                    homeEffects = WallpaperEffects(enableBlur = true, blurPercentage = 45),
                    lockEffects = WallpaperEffects(enableBlur = true, blurPercentage = 65),
                    liveEffects = WallpaperEffects(enableBlur = true, blurPercentage = 80),
                )
            )
        val mode = mutableStateOf(WallpaperMode.STATIC)
        showWallpaperScreen({ settings.value }, { settings.value = it(settings.value) }, { mode.value })
        slide(0, 20f)
        slide(1, 75f)
        compose.runOnIdle {
            assertEquals(20, settings.value.homeEffects.blurPercentage)
            assertEquals(75, settings.value.lockEffects.blurPercentage)
            settings.value = settings.value.copy(homeEnabled = false)
        }
        slide(0, 55f)
        compose.runOnIdle {
            assertEquals(20, settings.value.homeEffects.blurPercentage)
            assertEquals(55, settings.value.lockEffects.blurPercentage)
            mode.value = WallpaperMode.LIVE
        }
        slide(0, 40f)
        compose.runOnIdle {
            assertEquals(20, settings.value.homeEffects.blurPercentage)
            assertEquals(55, settings.value.lockEffects.blurPercentage)
            assertEquals(40, settings.value.liveEffects.blurPercentage)
        }
    }

    @Test
    fun liveParallaxEditsLeaveImageEffectsAlone() {
        val original =
            ScheduleSettings(
                liveEffects = WallpaperEffects(enableBlur = true, blurPercentage = 45),
                liveParallax = true,
                liveParallaxIntensity = 65,
            )
        val settings = mutableStateOf(original)
        showWallpaperScreen({ settings.value }, { settings.value = it(settings.value) }, { WallpaperMode.LIVE })

        slide(1, 25f)

        compose.runOnIdle { assertEquals(original.copy(liveParallaxIntensity = 25), settings.value) }
    }

    @Test
    fun effectSliderCommitsOnReleaseAndFollowsOutsideChanges() {
        val settings =
            mutableStateOf(
                ScheduleSettings(
                    homeEnabled = true,
                    homeEffects = WallpaperEffects(enableBlur = true, blurPercentage = 45),
                )
            )
        val commits = mutableListOf<Int>()
        showWallpaperScreen(
            { settings.value },
            { edit ->
                settings.value = edit(settings.value)
                commits.add(settings.value.homeEffects.blurPercentage)
            },
        )
        slider().performTouchInput {
            down(center)
            moveTo(centerRight)
        }
        compose.onNodeWithText("100%").assertIsDisplayed()
        compose.runOnIdle { assertTrue(commits.isEmpty()) }
        slider().performTouchInput { up() }
        compose.runOnIdle { assertEquals(listOf(100), commits) }

        slide(0, 30f)
        compose.runOnIdle {
            assertEquals(listOf(100, 30), commits)
            settings.value = settings.value.copy(homeEffects = settings.value.homeEffects.copy(blurPercentage = 70))
        }
        compose.onNodeWithText("70%").assertIsDisplayed()
        slider().assertRangeInfoEquals(ProgressBarRangeInfo(70f, 0f..100f, SLIDER_EFFECT_STEPS))
    }

    @Test
    fun pairedSliderEditsPreserveChangesMadeSinceTheLastRender() {
        val shown =
            ScheduleSettings(
                homeEnabled = true,
                lockEnabled = true,
                homeEffects = WallpaperEffects(enableBlur = true, blurPercentage = 45),
                lockEffects = WallpaperEffects(enableBlur = true, blurPercentage = 65),
            )
        var store = shown
        showWallpaperScreen({ shown }, { store = it(store) })
        slide(0, 20f)
        compose.runOnIdle { store = store.copy(enableChanger = true) }
        slide(1, 35f)
        compose.onNodeWithText(context.getString(R.string.shuffle)).performScrollTo().performClick()
        compose.runOnIdle {
            assertEquals(20, store.homeEffects.blurPercentage)
            assertEquals(35, store.lockEffects.blurPercentage)
            assertTrue(store.shuffleEnabled)
            assertTrue(store.enableChanger)
        }
    }

    @Test
    fun changerToggleShowsWhenOnlyOneOfTwoScreensHasAnAlbum() {
        showWallpaperScreen({ ScheduleSettings(homeEnabled = true, lockEnabled = true, homeAlbumId = "album") }, {})
        compose.onNodeWithText(context.getString(R.string.wallpaper_changer)).performScrollTo().assertIsDisplayed()
    }

    @Test
    fun sharePickerWaitsForAlbumsAndOnlySuggestsCreationWhenNoneExist() {
        val album = testAlbumSummary("album", "Mountains")
        val albums = MutableSharedFlow<List<AlbumSummary>>(replay = 1)
        val hint = context.getString(R.string.share_no_albums_hint)
        var selected: String? = null
        compose.setContent {
            PaperizeTheme(DarkMode.LIGHT, false) {
                ShareAlbumPicker(albums, onSelect = { selected = it }, onDismiss = {})
            }
        }
        compose.onNodeWithText(hint).assertDoesNotExist()
        compose.runOnIdle { albums.tryEmit(emptyList()) }
        compose.onNodeWithText(hint).assertIsDisplayed()
        compose.runOnIdle { albums.tryEmit(listOf(album)) }
        compose.onNodeWithText(hint).assertDoesNotExist()
        compose.onNodeWithText(album.name).performClick()
        assertEquals(album.id, selected)
    }

    @Test
    fun failedAlbumCreationKeepsNameAndAllowsRetryAfterPendingSave() {
        val pending = CompletableDeferred<Int?>()
        var attempts = 0
        compose.setContent {
            PaperizeTheme(DarkMode.LIGHT, false) {
                LibraryScreen(
                    emptyList(),
                    {},
                    onAddSubfolders = {},
                    onCreateAlbum = { name ->
                        assertEquals("Mountains", name)
                        attempts++
                        if (attempts == 1) pending.await() else null
                    },
                )
            }
        }
        compose.onNodeWithContentDescription(context.getString(R.string.add_album)).performClick()
        compose.onNodeWithText(context.getString(R.string.album_name)).performTextInput("Mountains")
        compose.onNodeWithText(context.getString(R.string.save)).performClick().assertIsNotEnabled()
        compose.runOnIdle { pending.complete(R.string.album_create_failed) }
        compose.onNodeWithText(context.getString(R.string.album_create_failed)).assertIsDisplayed()
        compose.onNodeWithText(context.getString(R.string.album_name)).assertTextContains("Mountains")
        compose.onNodeWithText(context.getString(R.string.save)).performClick()
        compose.onNodeWithText(context.getString(R.string.album_name)).assertDoesNotExist()
        compose.runOnIdle { assertEquals(2, attempts) }
    }

    @Test
    fun albumCoverLoadsThroughCoilAndFallsBackForMissingFiles() {
        val file = File.createTempFile("album-cover", ".png", context.cacheDir)
        val bitmap = Bitmap.createBitmap(20, 20, Bitmap.Config.ARGB_8888)
        bitmap.eraseColor(Color.RED)
        file.outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
        bitmap.recycle()
        val uri = mutableStateOf<String?>(file.toURI().toString())
        try {
            compose.setContent {
                PaperizeTheme(DarkMode.LIGHT, false) {
                    Box(Modifier.size(180.dp)) {
                        AlbumItem(testAlbumSummary("album", "Cover").copy(coverUri = uri.value)) {}
                    }
                }
            }
            fun centerColor(): Int {
                val pixels = compose.onNodeWithContentDescription("Cover").captureToImage().toPixelMap()
                return pixels[pixels.width / 2, pixels.height / 2].toArgb()
            }
            compose.waitUntil(5_000) { centerColor() == Color.RED }
            compose.runOnIdle { uri.value = File(context.cacheDir, "missing-cover.png").toURI().toString() }
            compose.waitUntil(5_000) { centerColor() != Color.RED }
            compose.onNodeWithContentDescription("Cover").assertIsDisplayed()
        } finally {
            file.delete()
        }
    }

    @Test
    fun intervalEditsDebounceAndExternalValuesCancelPendingEdits() {
        val minutes = mutableIntStateOf(60)
        val changes = mutableListOf<Int>()
        compose.setContent {
            PaperizeTheme(DarkMode.LIGHT, false) {
                TimeIntervalPicker("Interval", minutes.intValue, { changes.add(it) })
            }
        }
        compose.mainClock.autoAdvance = false
        compose.mainClock.advanceTimeBy(DEBOUNCE_DELAY_MS + 50)
        compose.runOnIdle { assertTrue(changes.isEmpty()) }
        compose.onNodeWithText(context.getString(R.string.hours_txt)).performTextReplacement("0")
        compose.mainClock.advanceTimeBy(100)
        compose.onNodeWithText(context.getString(R.string.mins)).performTextReplacement("1")
        compose.mainClock.advanceTimeBy(DEBOUNCE_DELAY_MS + 50)
        compose.runOnIdle { assertEquals(listOf(MIN_INTERVAL_MINUTES), changes) }

        compose.onNodeWithText(context.getString(R.string.mins)).performTextReplacement("30")
        compose.runOnIdle { minutes.intValue = 120 }
        compose.mainClock.advanceTimeBy(DEBOUNCE_DELAY_MS + 50)
        compose.runOnIdle { assertEquals(1, changes.size) }
        compose.onNodeWithText(context.getString(R.string.hours_txt)).assertTextContains("2")
    }
}
