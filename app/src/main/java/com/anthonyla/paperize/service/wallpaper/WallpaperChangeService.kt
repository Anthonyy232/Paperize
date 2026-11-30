package com.anthonyla.paperize.service.wallpaper

import android.app.Notification
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.IBinder
import android.util.Log
import androidx.annotation.StringRes
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import com.anthonyla.paperize.R
import com.anthonyla.paperize.core.ScreenType
import com.anthonyla.paperize.core.WallpaperMode
import com.anthonyla.paperize.core.constants.Constants
import com.anthonyla.paperize.core.runCatchingCancellable
import com.anthonyla.paperize.domain.repository.SettingsRepository
import com.anthonyla.paperize.domain.repository.WallpaperRepository
import com.anthonyla.paperize.presentation.MainActivity
import com.anthonyla.paperize.service.SettingsCoordinator
import com.anthonyla.paperize.service.WallpaperChangeLock
import com.anthonyla.paperize.service.worker.WallpaperScheduler
import dagger.hilt.android.AndroidEntryPoint
import javax.inject.Inject
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.withLock

/** Runs manual wallpaper actions in the foreground, serialized with scheduled changes. */
@AndroidEntryPoint
class WallpaperChangeService : Service() {

    @Inject lateinit var wallpaperController: WallpaperController
    @Inject lateinit var settingsRepository: SettingsRepository
    @Inject lateinit var coordinator: SettingsCoordinator
    @Inject lateinit var wallpaperChangeLock: WallpaperChangeLock
    @Inject lateinit var wallpaperScheduler: WallpaperScheduler
    @Inject lateinit var wallpaperRepository: WallpaperRepository

    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    override fun onStartCommand(intent: Intent, flags: Int, startId: Int): Int {
        ServiceCompat.startForeground(
            this, NOTIFICATION_ID, createNotification(), ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC
        )
        val action = intent.action
        val screen = intent.getStringExtra(EXTRA_SCREEN_TYPE)?.let(ScreenType::fromString)
        serviceScope.launch {
            wallpaperChangeLock.mutex.withLock {
                runCatchingCancellable {
                    when (action) {
                        ACTION_CHANGE_WALLPAPER -> changeWallpaper(screen)
                        ACTION_APPLY_SPECIFIC_WALLPAPER -> applySpecificWallpaper(
                            intent.getStringExtra(EXTRA_WALLPAPER_ID)!!, screen!!, intent.getBooleanExtra(EXTRA_START_SEQUENCE, false)
                        )
                        ACTION_REAPPLY_EFFECTS -> reapplyEffects()
                    }
                }.onFailure { e ->
                    Log.e(TAG, "Wallpaper action $action failed", e)
                    showError(R.string.error_no_valid_wallpaper_after_retries)
                }
                stopSelf(startId)
            }
        }
        return START_NOT_STICKY
    }

    private suspend fun changeWallpaper(screen: ScreenType?) {
        val mode = settingsRepository.getWallpaperMode()
        val targets = screen?.let(::setOf) ?: settingsRepository.getScheduleSettings().activeScreens(mode)
        for (target in targets) {
            val settings = settingsRepository.getScheduleSettings()
            val outcome = wallpaperController.change(target, settings)
            if (outcome.changed) wallpaperScheduler.resetAfterManualChange(target, settings, mode)
            // After the reset, which would schedule a deselected screen again.
            report(outcome)
        }
    }

    private suspend fun applySpecificWallpaper(wallpaperId: String, screen: ScreenType, startSequenceHere: Boolean) {
        val mode = settingsRepository.getWallpaperMode()
        if (screen == ScreenType.LIVE || mode != WallpaperMode.STATIC) return showError(R.string.static_mode_required)
        val wallpaper = wallpaperRepository.getWallpaperById(wallpaperId) ?: return showError(R.string.wallpaper_not_found)
        val settings = settingsRepository.getScheduleSettings()
        val outcome = wallpaperController.applySpecific(wallpaper, screen, settings, startSequenceHere)
        if (outcome.changed) wallpaperScheduler.resetAfterManualChange(screen, settings, mode)
        report(outcome)
    }

    private suspend fun reapplyEffects() {
        val mode = settingsRepository.getWallpaperMode()
        for (target in settingsRepository.getScheduleSettings().activeScreens(mode)) {
            val settings = settingsRepository.getScheduleSettings()
            report(wallpaperController.reapply(target, settings))
        }
    }

    private fun showError(@StringRes message: Int) = showErrorNotification(getString(R.string.app_name), getString(message))

    private suspend fun report(outcome: WallpaperChangeOutcome) {
        if (outcome.failed) showError(R.string.error_no_valid_wallpaper_after_retries)
        if (outcome.emptyAlbums.isEmpty()) return
        coordinator.clearEmptyAlbums(outcome.emptyAlbums)
        // Replaces the error: the selection is gone for good.
        showErrorNotification(
            getString(R.string.no_wallpapers_in_album),
            getString(R.string.wallpaper_changer_disabled_empty_album)
        )
    }

    private fun openAppIntent(): PendingIntent = PendingIntent.getActivity(
        this, 0, Intent(this, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE
    )

    private fun createNotification(): Notification =
        NotificationCompat.Builder(this, Constants.NOTIFICATION_CHANNEL_ID)
            .setContentTitle(getString(R.string.app_name))
            .setContentText(getString(R.string.changing_wallpaper))
            .setSmallIcon(R.drawable.ic_notification)
            .setContentIntent(openAppIntent())
            .setOngoing(true)
            .build()

    private fun showErrorNotification(title: String, message: String) {
        val notification = NotificationCompat.Builder(this, Constants.NOTIFICATION_CHANNEL_ID)
            .setContentTitle(title)
            .setContentText(message)
            .setSmallIcon(R.drawable.ic_notification)
            .setContentIntent(openAppIntent())
            .setAutoCancel(true)
            .build()
        getSystemService(NotificationManager::class.java).notify(ERROR_NOTIFICATION_ID, notification)
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onDestroy() {
        serviceScope.cancel()
        super.onDestroy()
    }

    companion object {
        private const val TAG = "WallpaperChangeService"
        private const val ACTION_CHANGE_WALLPAPER = "com.anthonyla.paperize.ACTION_CHANGE_WALLPAPER"
        private const val ACTION_APPLY_SPECIFIC_WALLPAPER = "com.anthonyla.paperize.ACTION_APPLY_SPECIFIC_WALLPAPER"
        private const val ACTION_REAPPLY_EFFECTS = "com.anthonyla.paperize.ACTION_REAPPLY_EFFECTS"
        private const val EXTRA_SCREEN_TYPE = "screen_type"
        private const val EXTRA_WALLPAPER_ID = "wallpaper_id"
        private const val EXTRA_START_SEQUENCE = "start_sequence_here"
        private const val NOTIFICATION_ID = 1
        private const val ERROR_NOTIFICATION_ID = 2

        /** Without a [screen], changes every screen the current settings rotate (or the live wallpaper). */
        fun changeWallpaper(context: Context, screen: ScreenType? = null) =
            start(context, ACTION_CHANGE_WALLPAPER) { screen?.let { putExtra(EXTRA_SCREEN_TYPE, it.name) } }

        fun applyWallpaper(
            context: Context,
            wallpaperId: String,
            screen: ScreenType,
            startSequenceHere: Boolean
        ) = start(context, ACTION_APPLY_SPECIFIC_WALLPAPER) {
            putExtra(EXTRA_WALLPAPER_ID, wallpaperId)
            putExtra(EXTRA_SCREEN_TYPE, screen.name)
            putExtra(EXTRA_START_SEQUENCE, startSequenceHere)
        }

        /** Re-render the current static wallpapers after display settings change. */
        fun reapplyEffects(context: Context) = start(context, ACTION_REAPPLY_EFFECTS)

        private fun start(context: Context, action: String, extras: Intent.() -> Unit = {}) {
            context.startForegroundService(
                Intent(context, WallpaperChangeService::class.java).setAction(action).apply(extras)
            )
        }
    }
}
