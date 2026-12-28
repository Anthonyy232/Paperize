package com.anthonyla.paperize.di

import android.app.WallpaperManager
import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.room.Room
import com.anthonyla.paperize.data.DATABASE_NAME
import com.anthonyla.paperize.data.database.PaperizeDatabase
import com.anthonyla.paperize.data.repository.AlbumRepositoryImpl
import com.anthonyla.paperize.data.repository.SettingsRepositoryImpl
import com.anthonyla.paperize.data.repository.WallpaperRepositoryImpl
import com.anthonyla.paperize.data.settingsStore
import com.anthonyla.paperize.data.source.AndroidDocumentSource
import com.anthonyla.paperize.domain.platform.RotationScheduler
import com.anthonyla.paperize.domain.platform.WallpaperActions
import com.anthonyla.paperize.domain.repository.AlbumRepository
import com.anthonyla.paperize.domain.repository.SettingsRepository
import com.anthonyla.paperize.domain.repository.WallpaperRepository
import com.anthonyla.paperize.domain.source.DocumentSource
import com.anthonyla.paperize.service.AndroidWallpaperActions
import com.anthonyla.paperize.service.wallpaper.LiveWallpaperReload
import com.anthonyla.paperize.service.wallpaper.WallpaperChangeLock
import com.anthonyla.paperize.service.wallpaper.WallpaperController
import com.anthonyla.paperize.service.wallpaper.WallpaperPreparer
import com.anthonyla.paperize.service.worker.WallpaperScheduler
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.android.qualifiers.ApplicationContext
import dagger.hilt.components.SingletonComponent
import javax.inject.Singleton

@Module
@InstallIn(SingletonComponent::class)
object AppModule {

    @Provides
    @Singleton
    fun providePaperizeDatabase(@ApplicationContext context: Context): PaperizeDatabase =
        Room.databaseBuilder(context, PaperizeDatabase::class.java, DATABASE_NAME).build()

    @Provides
    fun provideSettingsStore(@ApplicationContext context: Context): DataStore<Preferences> = context.settingsStore

    @Provides
    fun provideWallpaperManager(@ApplicationContext context: Context): WallpaperManager =
        WallpaperManager.getInstance(context)

    @Provides
    @Singleton
    fun provideWallpaperChangeLock(
        manager: WallpaperManager,
        preparer: WallpaperPreparer,
        wallpapers: WallpaperRepository,
        reload: LiveWallpaperReload
    ): WallpaperChangeLock = WallpaperChangeLock(WallpaperController(manager, preparer, wallpapers, reload))

    @Provides
    fun provideDocumentSource(source: AndroidDocumentSource): DocumentSource = source

    @Provides
    fun provideAlbumRepository(repository: AlbumRepositoryImpl): AlbumRepository = repository

    @Provides
    fun provideWallpaperRepository(repository: WallpaperRepositoryImpl): WallpaperRepository = repository

    @Provides
    fun provideSettingsRepository(repository: SettingsRepositoryImpl): SettingsRepository = repository

    @Provides
    fun provideRotationScheduler(scheduler: WallpaperScheduler): RotationScheduler = scheduler

    @Provides
    fun provideWallpaperActions(actions: AndroidWallpaperActions): WallpaperActions = actions
}
