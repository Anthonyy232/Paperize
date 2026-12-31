package com.anthonyla.paperize

import android.app.Application
import android.app.NotificationChannel
import android.app.NotificationManager
import android.util.Log
import androidx.hilt.work.HiltWorkerFactory
import androidx.lifecycle.DefaultLifecycleObserver
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.ProcessLifecycleOwner
import androidx.lifecycle.lifecycleScope
import androidx.work.Configuration
import com.anthonyla.paperize.core.runCatchingCancellable
import com.anthonyla.paperize.data.source.SharedImages
import com.anthonyla.paperize.domain.repository.SettingsRepository
import com.anthonyla.paperize.service.wallpaper.WallpaperChangeService
import com.anthonyla.paperize.service.worker.WallpaperScheduler
import dagger.hilt.android.HiltAndroidApp
import javax.inject.Inject
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

@HiltAndroidApp
class PaperizeApplication : Application(), Configuration.Provider, DefaultLifecycleObserver {

    @Inject lateinit var workerFactory: HiltWorkerFactory

    @Inject lateinit var wallpaperScheduler: WallpaperScheduler

    @Inject lateinit var settingsRepository: SettingsRepository

    @Inject lateinit var sharedImages: SharedImages

    override fun onCreate() {
        super<Application>.onCreate()

        createNotificationChannel()

        val process = ProcessLifecycleOwner.get()
        process.lifecycleScope.launch {
            runCatchingCancellable { sharedImages.removeUnusedCopies() }
                .onFailure { Log.w("Paperize", "Could not clean up shared images", it) }
        }
        process.lifecycleScope.launch {
            val settings = settingsRepository.getAppSettingsFlow()
            if (settings.first().firstLaunch) {
                wallpaperScheduler.cancelAll()
                settings.first { !it.firstLaunch }
            }
            process.lifecycle.addObserver(this@PaperizeApplication)
        }
    }

    override val workManagerConfiguration: Configuration
        get() = Configuration.Builder().setWorkerFactory(workerFactory).build()

    private fun createNotificationChannel() {
        val channel =
            NotificationChannel(
                    WallpaperChangeService.NOTIFICATION_CHANNEL_ID,
                    getString(R.string.app_name),
                    NotificationManager.IMPORTANCE_LOW,
                )
                .apply {
                    description = getString(R.string.notification_channel_description)
                    setShowBadge(false)
                }

        val notificationManager = getSystemService(NotificationManager::class.java)
        notificationManager.createNotificationChannel(channel)
    }

    override fun onStart(owner: LifecycleOwner) {
        wallpaperScheduler.refreshAlbumsNow()
    }
}
