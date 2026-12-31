package com.anthonyla.paperize.service.wallpaper

import android.content.Context
import android.graphics.Bitmap
import androidx.core.net.toUri
import com.anthonyla.paperize.core.StaticScreen
import com.anthonyla.paperize.domain.model.ScheduleSettings
import com.anthonyla.paperize.domain.model.Wallpaper
import com.anthonyla.paperize.domain.model.frame
import com.anthonyla.paperize.service.image.adaptiveBrightnessAdjustment
import com.anthonyla.paperize.service.image.getDeviceScreenSize
import com.anthonyla.paperize.service.image.processBitmap
import com.anthonyla.paperize.service.image.retrieveBitmap
import dagger.hilt.android.qualifiers.ApplicationContext
import javax.inject.Inject
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext

class WallpaperRenderer @Inject constructor(@param:ApplicationContext private val context: Context) {
    suspend fun render(wallpaper: Wallpaper, screen: StaticScreen, settings: ScheduleSettings): Bitmap? =
        withContext(Dispatchers.IO) {
            val home = screen == StaticScreen.HOME
            val effects = if (home) settings.homeEffects else settings.lockEffects
            val scaling = settings.scalingType
            val keepOverflow = home && settings.scrollsHome
            val size = getDeviceScreenSize(context)
            var bitmap =
                retrieveBitmap(
                    context,
                    wallpaper.uri.toUri(),
                    size.width,
                    size.height,
                    scaling,
                    keepOverflow,
                    settings.blurFitBackground,
                    wallpaper.frame,
                ) ?: return@withContext null
            try {
                val processed = processBitmap(bitmap, effects)
                if (processed !== bitmap) bitmap.recycle()
                bitmap = processed
                if (settings.adaptiveBrightness) adaptiveBrightnessAdjustment(context, bitmap)
                ensureActive()
                bitmap
            } catch (e: Exception) {
                bitmap.recycle()
                throw e
            }
        }
}
