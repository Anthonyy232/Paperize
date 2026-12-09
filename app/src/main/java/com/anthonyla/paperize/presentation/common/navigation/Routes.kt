package com.anthonyla.paperize.presentation.common.navigation

import kotlinx.serialization.Serializable

@Serializable
object StartupRoute

@Serializable
object NotificationRoute

@Serializable
object WallpaperModeSelectionRoute

@Serializable
object HomeRoute

@Serializable
data class AlbumRoute(val albumId: String)

@Serializable
data class FolderRoute(
    val folderId: String,
    /** Set when the folder opens in place of its album. */
    val albumId: String? = null
)

@Serializable
data class WallpaperViewRoute(
    val wallpaperId: String,
    val wallpaperUri: String,
    val wallpaperName: String
)

@Serializable
object SettingsRoute

@Serializable
object PrivacyRoute
