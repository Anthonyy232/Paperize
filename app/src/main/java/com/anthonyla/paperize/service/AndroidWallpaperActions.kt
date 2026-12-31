package com.anthonyla.paperize.service

import android.content.Context
import com.anthonyla.paperize.core.ScreenType
import com.anthonyla.paperize.domain.model.WallpaperFrame
import com.anthonyla.paperize.domain.platform.WallpaperActions
import com.anthonyla.paperize.service.livewallpaper.PaperizeLiveWallpaperService
import com.anthonyla.paperize.service.wallpaper.LiveWallpaperReload
import com.anthonyla.paperize.service.wallpaper.WallpaperChangeService
import dagger.hilt.android.qualifiers.ApplicationContext
import javax.inject.Inject

class AndroidWallpaperActions
@Inject
constructor(
    @param:ApplicationContext private val context: Context,
    private val liveReload: LiveWallpaperReload,
) : WallpaperActions {
    override fun change(screen: ScreenType?) = WallpaperChangeService.changeWallpaper(context, screen)

    override fun apply(wallpaperId: String, screen: ScreenType, startSequenceHere: Boolean, frame: WallpaperFrame?) =
        WallpaperChangeService.applyWallpaper(context, wallpaperId, screen, startSequenceHere, frame)

    override fun reapplyEffects(screen: ScreenType) = WallpaperChangeService.reapplyEffects(context, screen)

    override fun reloadLiveWallpaper() = liveReload.request(LiveWallpaperReload.Reason.RESTORE)

    override fun isLiveWallpaperActive(): Boolean = PaperizeLiveWallpaperService.isActive(context)
}
