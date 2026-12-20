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
import com.anthonyla.paperize.core.ScalingType
import com.anthonyla.paperize.core.ScreenType
import com.anthonyla.paperize.core.WallpaperMode
import com.anthonyla.paperize.core.runCatchingCancellable
import com.anthonyla.paperize.domain.repository.SettingsRepository
import com.anthonyla.paperize.domain.repository.WallpaperRepository
import com.anthonyla.paperize.domain.usecase.SettingsCoordinator
import dagger.hilt.android.AndroidEntryPoint
import javax.inject.Inject
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch

@AndroidEntryPoint
class WallpaperChangeService : Service() {

    @Inject lateinit var settingsRepository: SettingsRepository
    @Inject lateinit var coordinator: SettingsCoordinator
    @Inject lateinit var wallpaperChangeLock: WallpaperChangeLock
    @Inject lateinit var wallpaperRepository: WallpaperRepository

    // In start order, or a later start's stopSelf cancels an earlier one that has not run yet.
    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.IO.limitedParallelism(1))

    override fun onStartCommand(intent: Intent, flags: Int, startId: Int): Int {
        ServiceCompat.startForeground(
            this, NOTIFICATION_ID, createNotification(), ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC
        )
        val action = intent.action
        val screen = intent.getStringExtra(EXTRA_SCREEN_TYPE)?.let(ScreenType::fromString)
        serviceScope.launch {
            wallpaperChangeLock.withController { controller ->
                runCatchingCancellable {
                    when (action) {
                        ACTION_CHANGE_WALLPAPER -> controller.changeWallpaper(screen)
                        ACTION_APPLY_SPECIFIC_WALLPAPER -> controller.applySpecificWallpaper(
                            intent.getStringExtra(EXTRA_WALLPAPER_ID)!!, screen!!,
                            intent.getBooleanExtra(EXTRA_START_SEQUENCE, false),
                            intent.getFloatExtra(EXTRA_HORIZONTAL_BIAS, Float.NaN).takeIf { it in 0f..1f }
                        )
                        ACTION_REAPPLY_EFFECTS -> controller.reapplyEffects(screen ?: ScreenType.BOTH)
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

    private suspend fun WallpaperController.changeWallpaper(screen: ScreenType?) {
        val targets = screen?.let(::setOf)
            ?: settingsRepository.getScheduleSettings().activeScreens(settingsRepository.getWallpaperMode())
        for (target in targets) {
            val outcome = change(target, settingsRepository.getScheduleSettings())
            if (outcome.changed) coordinator.resetAfterManualChange(target)
            report(outcome)
        }
    }

    private suspend fun WallpaperController.applySpecificWallpaper(
        wallpaperId: String,
        screen: ScreenType,
        startSequenceHere: Boolean,
        horizontalBias: Float?
    ) {
        val wallpaper = wallpaperRepository.getWallpaperById(wallpaperId) ?: return showError(R.string.wallpaper_not_found)
        val settings = settingsRepository.getScheduleSettings()
        val adjusted = if (horizontalBias != null && settings.scalingType == ScalingType.FILL &&
            !(screen == ScreenType.HOME && settings.scrollsHome) && horizontalBias != wallpaper.horizontalBias
        ) wallpaper.copy(horizontalBias = horizontalBias) else wallpaper
        val outcome = applySpecific(adjusted, screen, settings, startSequenceHere)
        if (outcome.changed) {
            coordinator.resetAfterManualChange(screen)
            if (adjusted !== wallpaper && !outcome.failed) {
                wallpaperRepository.setHorizontalBias(wallpaperId, adjusted.horizontalBias)
                refreshSharedFraming(adjusted, screen, settings)?.let { report(it) }
            }
        }
        report(outcome)
    }

    private suspend fun WallpaperController.reapplyEffects(screen: ScreenType) {
        if (settingsRepository.getWallpaperMode() != WallpaperMode.STATIC) return
        val settings = settingsRepository.getScheduleSettings()
        if (!settings.enableChanger) return
        val target = settings.activeStaticTarget(
            home = screen == ScreenType.HOME || screen == ScreenType.BOTH,
            lock = screen == ScreenType.LOCK || screen == ScreenType.BOTH
        ) ?: return
        report(reapply(target, settings))
    }

    private fun showError(@StringRes message: Int) = showErrorNotification(getString(R.string.app_name), getString(message))

    private suspend fun report(outcome: WallpaperChangeOutcome) {
        if (outcome.failed) showError(R.string.error_no_valid_wallpaper_after_retries)
        if (outcome.emptyAlbums.isEmpty()) return
        coordinator.clearEmptyAlbums(outcome.emptyAlbums)
        showErrorNotification(
            getString(R.string.no_wallpapers_in_album),
            getString(R.string.wallpaper_changer_disabled_empty_album)
        )
    }

    private fun createNotification(): Notification =
        NotificationCompat.Builder(this, NOTIFICATION_CHANNEL_ID)
            .setContentTitle(getString(R.string.app_name))
            .setContentText(getString(R.string.changing_wallpaper))
            .setSmallIcon(R.drawable.ic_notification)
            .setContentIntent(openAppIntent(this))
            .setOngoing(true)
            .build()

    private fun showErrorNotification(title: String, message: String) {
        val notification = NotificationCompat.Builder(this, NOTIFICATION_CHANNEL_ID)
            .setContentTitle(title)
            .setContentText(message)
            .setSmallIcon(R.drawable.ic_notification)
            .setContentIntent(openAppIntent(this))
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
        const val NOTIFICATION_CHANNEL_ID = "paperize_channel"
        private const val TAG = "WallpaperChangeService"
        private const val ACTION_CHANGE_WALLPAPER = "com.anthonyla.paperize.ACTION_CHANGE_WALLPAPER"
        private const val ACTION_APPLY_SPECIFIC_WALLPAPER = "com.anthonyla.paperize.ACTION_APPLY_SPECIFIC_WALLPAPER"
        private const val ACTION_REAPPLY_EFFECTS = "com.anthonyla.paperize.ACTION_REAPPLY_EFFECTS"
        private const val EXTRA_SCREEN_TYPE = "screen_type"
        private const val EXTRA_WALLPAPER_ID = "wallpaper_id"
        private const val EXTRA_HORIZONTAL_BIAS = "horizontal_bias"
        private const val EXTRA_START_SEQUENCE = "start_sequence_here"
        private const val NOTIFICATION_ID = 1
        private const val ERROR_NOTIFICATION_ID = 2

        internal fun openAppIntent(context: Context): PendingIntent = PendingIntent.getActivity(
            context, 0, context.packageManager.getLaunchIntentForPackage(context.packageName), PendingIntent.FLAG_IMMUTABLE
        )

        fun changeWallpaper(context: Context, screen: ScreenType? = null) =
            start(context, ACTION_CHANGE_WALLPAPER) { screen?.let { putExtra(EXTRA_SCREEN_TYPE, it.name) } }

        fun applyWallpaper(
            context: Context,
            wallpaperId: String,
            screen: ScreenType,
            startSequenceHere: Boolean,
            horizontalBias: Float?
        ) = start(context, ACTION_APPLY_SPECIFIC_WALLPAPER) {
            putExtra(EXTRA_WALLPAPER_ID, wallpaperId)
            putExtra(EXTRA_SCREEN_TYPE, screen.name)
            putExtra(EXTRA_START_SEQUENCE, startSequenceHere)
            if (horizontalBias != null) putExtra(EXTRA_HORIZONTAL_BIAS, horizontalBias)
        }

        fun reapplyEffects(context: Context, screen: ScreenType) =
            start(context, ACTION_REAPPLY_EFFECTS) { putExtra(EXTRA_SCREEN_TYPE, screen.name) }

        private fun start(context: Context, action: String, extras: Intent.() -> Unit = {}) {
            context.startForegroundService(
                Intent(context, WallpaperChangeService::class.java).setAction(action).apply(extras)
            )
        }
    }
}
