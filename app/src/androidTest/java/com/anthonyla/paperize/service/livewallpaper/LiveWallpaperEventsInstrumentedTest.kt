package com.anthonyla.paperize.service.livewallpaper

import android.content.BroadcastReceiver
import android.content.Context
import android.content.ContextWrapper
import android.content.Intent
import android.content.IntentFilter
import android.os.Handler
import android.os.SystemClock
import android.view.MotionEvent
import androidx.test.core.app.ApplicationProvider
import androidx.test.platform.app.InstrumentationRegistry
import com.anthonyla.paperize.core.WallpaperMode
import com.anthonyla.paperize.domain.model.ScheduleSettings
import kotlinx.coroutines.Job
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class LiveWallpaperEventsInstrumentedTest {
    @Test
    fun onlyActiveFeaturesReceiveEventsAndPendingChangesAreCancelled() {
        val context = ReceiverContext(ApplicationProvider.getApplicationContext())
        val touch = mutableListOf<Boolean>()
        val offsets = mutableListOf<Boolean>()
        val changes = mutableListOf<Job>()
        var taps = 0
        val enabled =
            ScheduleSettings(
                enableChanger = true,
                liveAlbumId = "album",
                liveDoubleTap = true,
                liveChangeOnScreenOff = true,
                liveParallax = true,
            )
        InstrumentationRegistry.getInstrumentation().runOnMainSync {
            val events = LiveWallpaperEvents(context, touch::add, offsets::add, { taps++ }) { Job().also(changes::add) }
            events.update(enabled, WallpaperMode.STATIC)
            events.update(enabled.copy(liveAlbumId = null), WallpaperMode.LIVE)
            doubleTap(events)
            assertEquals(0, taps)
            assertTrue(touch.isEmpty())
            assertEquals(listOf(false), offsets)
            assertNull(context.receiver)

            repeat(2) { events.update(enabled, WallpaperMode.LIVE) }
            doubleTap(events)
            assertEquals(1, taps)
            assertEquals(listOf(true), touch)
            assertEquals(listOf(false, true), offsets)
            assertEquals(1, context.registrations)
            context.turnOffScreen()
            context.turnOffScreen()
            assertTrue(changes.first().isCancelled)
            assertTrue(changes.last().isActive)

            events.update(enabled.copy(enableChanger = false), WallpaperMode.LIVE)
            assertNull(context.receiver)
            assertTrue(changes.last().isCancelled)
            assertEquals(listOf(true), touch)
            events.update(enabled.copy(enableChanger = false, liveParallaxIntensity = 0), WallpaperMode.LIVE)
            events.update(enabled, WallpaperMode.STATIC)
            doubleTap(events)
            assertEquals(1, taps)
            assertTrue(changes.last().isCancelled)
            assertNull(context.receiver)
            assertEquals(listOf(true, false), touch)
            assertEquals(listOf(false, true, false), offsets)

            events.update(enabled, WallpaperMode.LIVE)
            context.turnOffScreen()
            events.close()
            events.close()
            assertTrue(changes.last().isCancelled)
            assertNull(context.receiver)
            assertEquals(2, context.registrations)
            assertEquals(listOf(true, false, true, false), touch)
            assertEquals(listOf(false, true, false, true, false), offsets)
        }
    }

    private fun doubleTap(events: LiveWallpaperEvents) {
        val start = SystemClock.uptimeMillis() - 140
        for (down in listOf(start, start + 120)) {
            for (action in listOf(MotionEvent.ACTION_DOWN, MotionEvent.ACTION_UP)) {
                val event = MotionEvent.obtain(down, down + action * 10L, action, 50f, 50f, 0)
                events.onTouchEvent(event)
                event.recycle()
            }
        }
    }

    private class ReceiverContext(base: Context) : ContextWrapper(base) {
        var receiver: BroadcastReceiver? = null
        var registrations = 0

        override fun registerReceiver(
            receiver: BroadcastReceiver?,
            filter: IntentFilter,
            broadcastPermission: String?,
            scheduler: Handler?,
            flags: Int,
        ) = capture(receiver, filter)

        override fun registerReceiver(
            receiver: BroadcastReceiver?,
            filter: IntentFilter,
            broadcastPermission: String?,
            scheduler: Handler?,
        ) = capture(receiver, filter)

        private fun capture(receiver: BroadcastReceiver?, filter: IntentFilter): Intent? {
            check(filter.hasAction(Intent.ACTION_SCREEN_OFF))
            registrations++
            this.receiver = receiver
            return null
        }

        override fun unregisterReceiver(receiver: BroadcastReceiver) {
            check(this.receiver === receiver)
            this.receiver = null
        }

        fun turnOffScreen() {
            checkNotNull(receiver).onReceive(this, Intent(Intent.ACTION_SCREEN_OFF))
        }
    }
}
