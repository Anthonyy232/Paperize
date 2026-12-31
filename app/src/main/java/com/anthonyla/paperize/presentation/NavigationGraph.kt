package com.anthonyla.paperize.presentation

import android.Manifest
import android.content.pm.PackageManager
import android.os.Build
import androidx.compose.animation.AnimatedContentTransitionScope
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.runtime.Composable
import androidx.compose.ui.platform.LocalContext
import androidx.core.content.ContextCompat
import androidx.navigation.NavBackStackEntry
import androidx.navigation.NavHostController
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController
import androidx.navigation.toRoute
import com.anthonyla.paperize.domain.model.Wallpaper
import com.anthonyla.paperize.presentation.common.displayFileName
import com.anthonyla.paperize.presentation.common.navigation.AlbumRoute
import com.anthonyla.paperize.presentation.common.navigation.FolderRoute
import com.anthonyla.paperize.presentation.common.navigation.HomeRoute
import com.anthonyla.paperize.presentation.common.navigation.NotificationRoute
import com.anthonyla.paperize.presentation.common.navigation.PrivacyRoute
import com.anthonyla.paperize.presentation.common.navigation.SettingsRoute
import com.anthonyla.paperize.presentation.common.navigation.StartupRoute
import com.anthonyla.paperize.presentation.common.navigation.WallpaperModeSelectionRoute
import com.anthonyla.paperize.presentation.common.navigation.WallpaperViewRoute
import com.anthonyla.paperize.presentation.screens.album_view.AlbumViewScreen
import com.anthonyla.paperize.presentation.screens.folder_view.FolderViewScreen
import com.anthonyla.paperize.presentation.screens.home.HomeScreen
import com.anthonyla.paperize.presentation.screens.notification.NotificationPermissionScreen
import com.anthonyla.paperize.presentation.screens.privacy.PrivacyScreen
import com.anthonyla.paperize.presentation.screens.settings.SettingsScreen
import com.anthonyla.paperize.presentation.screens.startup.StartupScreen
import com.anthonyla.paperize.presentation.screens.wallpaper_mode_selection.WallpaperModeSelectionScreen
import com.anthonyla.paperize.presentation.screens.wallpaper_view.WallpaperViewScreen

@Composable
fun NavigationGraph(
    firstLaunch: Boolean,
    animate: Boolean,
    onFirstLaunchComplete: () -> Unit,
    navController: NavHostController = rememberNavController(),
) {
    val enterForward: AnimatedContentTransitionScope<NavBackStackEntry>.() -> EnterTransition =
        if (animate) {
            { enterTransitionForward() }
        } else {
            { EnterTransition.None }
        }
    val exitForward: AnimatedContentTransitionScope<NavBackStackEntry>.() -> ExitTransition =
        if (animate) {
            { exitTransitionForward() }
        } else {
            { ExitTransition.None }
        }
    val enterBackward: AnimatedContentTransitionScope<NavBackStackEntry>.() -> EnterTransition =
        if (animate) {
            { enterTransitionBackward() }
        } else {
            { EnterTransition.None }
        }
    val exitBackward: AnimatedContentTransitionScope<NavBackStackEntry>.() -> ExitTransition =
        if (animate) {
            { exitTransitionBackward() }
        } else {
            { ExitTransition.None }
        }
    val context = LocalContext.current
    fun viewWallpaper(wallpaper: Wallpaper, showApply: Boolean = true) {
        navController.navigate(WallpaperViewRoute(wallpaper.id, wallpaper.uri, wallpaper.displayFileName, showApply))
    }

    val finishOnboarding: () -> Unit = {
        if (firstLaunch) {
            onFirstLaunchComplete()
        } else {
            navController.navigate(HomeRoute) {
                popUpTo(navController.graph.id) { inclusive = true }
            }
        }
    }

    NavHost(
        navController = navController,
        startDestination = if (firstLaunch) StartupRoute else HomeRoute,
        enterTransition = enterForward,
        exitTransition = exitForward,
        popEnterTransition = enterBackward,
        popExitTransition = exitBackward,
    ) {
        composable<StartupRoute> {
            StartupScreen(
                onAgree = {
                    navController.navigate(WallpaperModeSelectionRoute) {
                        popUpTo<StartupRoute> { inclusive = true }
                    }
                },
                onNavigateToPrivacy = {
                    navController.navigate(PrivacyRoute)
                },
            )
        }

        composable<WallpaperModeSelectionRoute> {
            WallpaperModeSelectionScreen(
                onModeSelected = {
                    if (
                        Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
                            ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) !=
                                PackageManager.PERMISSION_GRANTED
                    ) {
                        navController.navigate(NotificationRoute) {
                            popUpTo<WallpaperModeSelectionRoute> { inclusive = true }
                        }
                    } else {
                        finishOnboarding()
                    }
                }
            )
        }

        composable<NotificationRoute> {
            NotificationPermissionScreen(onContinue = finishOnboarding)
        }

        composable<HomeRoute> { home ->
            HomeScreen(
                animate = animate,
                onNavigateToSettings = {
                    navController.navigate(SettingsRoute)
                },
                onNavigateToAlbum = { albumId, folderId ->
                    if (navController.currentBackStackEntry == home) {
                        if (folderId == null) navController.navigate(AlbumRoute(albumId))
                        else navController.navigate(FolderRoute(folderId, albumId))
                    }
                },
                onNavigateToWallpaperView = { viewWallpaper(it, showApply = false) },
            )
        }

        composable<AlbumRoute> {
            AlbumViewScreen(
                onNavigateBack = { navController.popBackStack() },
                onNavigateToFolder = { folderId ->
                    navController.navigate(FolderRoute(folderId))
                },
                onNavigateToWallpaperView = ::viewWallpaper,
            )
        }

        composable<FolderRoute> {
            val parent = it.toRoute<FolderRoute>().parentAlbumId
            FolderViewScreen(
                onOpenAlbum =
                    parent?.let { albumId ->
                        { navController.navigate(AlbumRoute(albumId)) { popUpTo<FolderRoute> { inclusive = true } } }
                    },
                onNavigateBack = { navController.popBackStack() },
                onNavigateToWallpaperView = ::viewWallpaper,
            )
        }

        composable<WallpaperViewRoute> {
            WallpaperViewScreen(onNavigateBack = { navController.popBackStack() })
        }

        composable<SettingsRoute> {
            SettingsScreen(
                onNavigateBack = { navController.popBackStack() },
                onNavigateToPrivacy = { navController.navigate(PrivacyRoute) },
            )
        }

        composable<PrivacyRoute> {
            PrivacyScreen(onNavigateBack = { navController.popBackStack() })
        }
    }
}
