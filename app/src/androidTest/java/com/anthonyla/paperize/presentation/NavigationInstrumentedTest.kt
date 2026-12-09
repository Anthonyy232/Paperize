package com.anthonyla.paperize.presentation

import android.content.Context
import android.os.Bundle
import androidx.activity.compose.setContent
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createEmptyComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.performClick
import androidx.navigation.NavDestination.Companion.hasRoute
import androidx.navigation.NavHostController
import androidx.navigation.compose.rememberNavController
import androidx.navigation.toRoute
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
import com.anthonyla.paperize.R
import com.anthonyla.paperize.presentation.common.navigation.AlbumRoute
import com.anthonyla.paperize.presentation.common.navigation.FolderRoute
import com.anthonyla.paperize.presentation.common.navigation.HomeRoute
import com.anthonyla.paperize.presentation.common.navigation.NotificationRoute
import com.anthonyla.paperize.presentation.common.navigation.SettingsRoute
import com.anthonyla.paperize.presentation.common.navigation.StartupRoute
import com.anthonyla.paperize.presentation.common.theme.PaperizeTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

class NavigationInstrumentedTest {
    @get:Rule val compose = createEmptyComposeRule()
    private val context = ApplicationProvider.getApplicationContext<Context>()
    private var firstLaunch by mutableStateOf(true)
    private var animate by mutableStateOf(true)
    private var savedState by mutableStateOf<Bundle?>(null)
    private lateinit var nav: NavHostController

    // the host must be a Hilt activity
    private fun withGraph(block: () -> Unit) = ActivityScenario.launch(MainActivity::class.java).use { scenario ->
        scenario.onActivity {
            it.setContent {
                key(savedState) {
                    val controller = rememberNavController()
                    nav = remember(controller) { controller.apply { savedState?.let(::restoreState) } }
                    PaperizeTheme(darkMode = null, dynamicTheming = false) {
                        NavigationGraph(
                            firstLaunch = firstLaunch,
                            animate = animate,
                            onFirstLaunchComplete = { firstLaunch = false },
                            navController = nav
                        )
                    }
                }
            }
        }
        block()
    }

    private fun openNotificationStep() = compose.runOnIdle {
        nav.navigate(NotificationRoute) { popUpTo<StartupRoute> { inclusive = true } }
    }

    private fun skipNotificationStep() {
        val skip = hasText(context.getString(R.string.skip))
        compose.waitUntil(10_000) { compose.onAllNodes(skip).fetchSemanticsNodes().isNotEmpty() }
        compose.onNode(skip).performClick()
    }

    @Test fun onlyFirstLaunchReplacesTheBackStack() = withGraph {
        val homeEntries = mutableSetOf<String>()
        compose.runOnIdle {
            nav.addOnDestinationChangedListener { controller, destination, _ ->
                if (destination.hasRoute<HomeRoute>()) homeEntries += controller.currentBackStackEntry!!.id
            }
        }
        openNotificationStep()
        skipNotificationStep()
        compose.runOnIdle {
            assertTrue(nav.currentDestination!!.hasRoute<HomeRoute>())
            assertEquals(1, homeEntries.size)
            assertNull(nav.previousBackStackEntry)

            nav.navigate(SettingsRoute)
            animate = false
        }
        compose.runOnIdle {
            assertTrue(nav.currentDestination!!.hasRoute<SettingsRoute>())
            assertEquals(homeEntries.single(), nav.previousBackStackEntry!!.id)

            firstLaunch = true
        }
        compose.runOnIdle {
            assertTrue(nav.currentDestination!!.hasRoute<StartupRoute>())
            assertNull(nav.previousBackStackEntry)
        }
    }

    @Test fun openAlbumReplacesTheFolderShownInItsPlace() = withGraph {
        compose.runOnIdle { firstLaunch = false }
        compose.runOnIdle { nav.navigate(FolderRoute("folder", albumId = "album")) }
        compose.onNodeWithContentDescription(context.getString(R.string.open_album)).performClick()
        compose.runOnIdle {
            assertEquals("album", nav.currentBackStackEntry!!.toRoute<AlbumRoute>().albumId)
            assertTrue(nav.previousBackStackEntry!!.destination.hasRoute<HomeRoute>())

            nav.navigate(FolderRoute("folder"))
        }
        compose.onNodeWithContentDescription(context.getString(R.string.refresh_folder)).assertExists()
        compose.onNodeWithContentDescription(context.getString(R.string.open_album)).assertDoesNotExist()
    }

    @Test fun onboardingRestoredAfterItFinishedStillOpensHome() = withGraph {
        openNotificationStep()
        compose.runOnIdle {
            firstLaunch = false
            savedState = nav.saveState()
        }
        compose.runOnIdle { assertTrue(nav.currentDestination!!.hasRoute<NotificationRoute>()) }
        skipNotificationStep()
        compose.runOnIdle {
            assertTrue(nav.currentDestination!!.hasRoute<HomeRoute>())
            assertNull(nav.previousBackStackEntry)
        }
    }
}
