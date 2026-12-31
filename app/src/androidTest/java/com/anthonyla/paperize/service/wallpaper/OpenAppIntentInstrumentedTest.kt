package com.anthonyla.paperize.service.wallpaper

import android.accessibilityservice.AccessibilityService
import android.content.Context
import android.content.Intent
import androidx.compose.ui.test.junit4.v2.createEmptyComposeRule
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.runner.lifecycle.ActivityLifecycleMonitorRegistry
import androidx.test.runner.lifecycle.Stage
import com.anthonyla.paperize.presentation.MainActivity
import org.junit.Assert.assertSame
import org.junit.Rule
import org.junit.Test

class OpenAppIntentInstrumentedTest {
    @get:Rule val compose = createEmptyComposeRule()
    private val context = ApplicationProvider.getApplicationContext<Context>()

    private fun mainActivity(stage: Stage): MainActivity? {
        var found: MainActivity? = null
        InstrumentationRegistry.getInstrumentation().runOnMainSync {
            found =
                ActivityLifecycleMonitorRegistry.getInstance()
                    .getActivitiesInStage(stage)
                    .filterIsInstance<MainActivity>()
                    .firstOrNull()
        }
        return found
    }

    @Test
    fun notificationReturnsToTheOpenApp() {
        val launcherIntent =
            Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER).setClass(context, MainActivity::class.java)
        ActivityScenario.launch<MainActivity>(launcherIntent).use {
            val opened = mainActivity(Stage.RESUMED)!!
            InstrumentationRegistry.getInstrumentation()
                .uiAutomation
                .performGlobalAction(AccessibilityService.GLOBAL_ACTION_HOME)
            compose.waitUntil(10_000) { mainActivity(Stage.STOPPED) === opened }

            WallpaperChangeService.openAppIntent(context).send()

            compose.waitUntil(10_000) { mainActivity(Stage.RESUMED) != null }
            assertSame(opened, mainActivity(Stage.RESUMED))
        }
    }
}
