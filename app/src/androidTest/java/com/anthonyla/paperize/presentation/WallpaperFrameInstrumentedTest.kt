package com.anthonyla.paperize.presentation

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeLeft
import androidx.compose.ui.test.swipeRight
import androidx.compose.ui.unit.LayoutDirection
import com.anthonyla.paperize.domain.model.DarkMode
import com.anthonyla.paperize.presentation.common.theme.PaperizeTheme
import com.anthonyla.paperize.presentation.screens.wallpaper_view.WallpaperFrame
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

class WallpaperFrameInstrumentedTest {
    @get:Rule val compose = createComposeRule()

    @Test fun onlyADragReportsAndLeftIsZeroInRightToLeftToo() {
        val reported = mutableListOf<Float>()
        compose.setContent {
            PaperizeTheme(darkMode = DarkMode.FOLLOW_SYSTEM, dynamicTheming = false) {
                CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Rtl) {
                    WallpaperFrame(
                        wallpaperUri = "", wallpaperName = "wide", imageAspectRatio = 1f, screenAspectRatio = 0.5f,
                        horizontalBias = 0.3f, onHorizontalBiasChange = { reported += it }
                    )
                }
            }
        }
        val image = compose.onNodeWithContentDescription("wide")
        compose.runOnIdle { assertTrue(reported.isEmpty()) }

        image.performTouchInput { swipeLeft() }
        compose.runOnIdle { assertEquals(1f, reported.last()) }

        image.performTouchInput { swipeRight() }
        compose.runOnIdle { assertEquals(0f, reported.last()) }
    }
}
