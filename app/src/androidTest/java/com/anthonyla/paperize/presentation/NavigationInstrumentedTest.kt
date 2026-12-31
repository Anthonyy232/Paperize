package com.anthonyla.paperize.presentation

import android.content.Context
import android.os.Bundle
import androidx.activity.compose.setContent
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createEmptyComposeRule
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.navigation.NavDestination.Companion.hasRoute
import androidx.navigation.NavHostController
import androidx.navigation.compose.rememberNavController
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
import com.anthonyla.paperize.BuildConfig
import com.anthonyla.paperize.R
import com.anthonyla.paperize.data.settingsStore
import com.anthonyla.paperize.domain.model.DarkMode
import com.anthonyla.paperize.presentation.common.navigation.HomeRoute
import com.anthonyla.paperize.presentation.common.navigation.NotificationRoute
import com.anthonyla.paperize.presentation.common.navigation.SettingsRoute
import com.anthonyla.paperize.presentation.common.navigation.StartupRoute
import com.anthonyla.paperize.presentation.common.theme.PaperizeTheme
import com.anthonyla.paperize.withRawStore
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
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
    private fun withGraph(block: () -> Unit) =
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            scenario.onActivity {
                it.setContent {
                    key(savedState) {
                        val controller = rememberNavController()
                        nav = remember(controller) { controller.apply { savedState?.let(::restoreState) } }
                        PaperizeTheme(darkMode = DarkMode.FOLLOW_SYSTEM, dynamicTheming = false) {
                            NavigationGraph(
                                firstLaunch = firstLaunch,
                                animate = animate,
                                onFirstLaunchComplete = { firstLaunch = false },
                                navController = nav,
                            )
                        }
                    }
                }
            }
            block()
        }

    @Test
    fun updatesShowOnceAndSettingsCanReopenTheNotes() = runBlocking {
        val title = hasText(context.getString(R.string.whats_new_title, BuildConfig.VERSION_NAME))
        val dismiss = hasText(context.getString(R.string.got_it))
        val lastSeen = intPreferencesKey("last_seen_version")
        withRawStore(
            context,
            {
                this[booleanPreferencesKey("first_launch")] = false
                this[lastSeen] = BuildConfig.VERSION_CODE - 1
            },
        ) {
            ActivityScenario.launch(MainActivity::class.java).use { scenario ->
                compose.waitUntil(10_000) { compose.onAllNodes(title).fetchSemanticsNodes().isNotEmpty() }
                compose.onNode(dismiss).performScrollTo().performClick()
                compose.waitUntil(10_000) { compose.onAllNodes(title).fetchSemanticsNodes().isEmpty() }
                withTimeout(10_000) {
                    context.settingsStore.data.first { it[lastSeen] == BuildConfig.VERSION_CODE }
                }
                scenario.recreate()
                val settings = hasContentDescription(context.getString(R.string.settings_screen))
                compose.waitUntil(10_000) { compose.onAllNodes(settings).fetchSemanticsNodes().isNotEmpty() }
                compose.onNode(title).assertDoesNotExist()
                compose.onNode(settings).performClick()
                compose.onNode(hasText(context.getString(R.string.whats_new))).performScrollTo().performClick()
                compose.onNode(title).assertExists()
            }
        }
    }

    private fun openNotificationStep() = compose.runOnIdle {
        nav.navigate(NotificationRoute) { popUpTo<StartupRoute> { inclusive = true } }
    }

    private fun skipNotificationStep() {
        val skip = hasText(context.getString(R.string.skip))
        compose.waitUntil(10_000) { compose.onAllNodes(skip).fetchSemanticsNodes().isNotEmpty() }
        compose.onNode(skip).performClick()
    }

    @Test
    fun onlyFirstLaunchReplacesTheBackStack() = withGraph {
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

    @Test
    fun onboardingRestoredAfterItFinishedStillOpensHome() = withGraph {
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
