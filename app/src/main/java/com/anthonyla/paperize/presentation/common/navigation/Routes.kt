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
data class FolderRoute(val folderId: String, val parentAlbumId: String? = null)

@Serializable
data class WallpaperViewRoute(
    val wallpaperId: String,
    val wallpaperUri: String,
    val wallpaperName: String,
    val albumId: String,
    val showApply: Boolean = true
)

@Serializable
object SettingsRoute

@Serializable
object PrivacyRoute
