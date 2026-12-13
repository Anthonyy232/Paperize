package com.anthonyla.paperize.presentation.screens.wallpaper_view

import android.app.Activity
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.BottomAppBar
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.net.toUri
import androidx.core.view.WindowCompat
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import coil3.compose.AsyncImage
import com.anthonyla.paperize.R
import com.anthonyla.paperize.core.ScalingType
import com.anthonyla.paperize.core.ScreenType
import com.anthonyla.paperize.core.StaticScreen
import com.anthonyla.paperize.core.WallpaperMode
import com.anthonyla.paperize.presentation.common.theme.AppSpacing
import com.anthonyla.paperize.service.image.getDeviceScreenSize
import net.engawapg.lib.zoomable.rememberZoomState
import net.engawapg.lib.zoomable.zoomable

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun WallpaperViewScreen(
    onNavigateBack: () -> Unit,
    viewModel: WallpaperViewViewModel = hiltViewModel()
) {
    val zoomState = rememberZoomState()
    val wallpaperMode by viewModel.wallpaperMode.collectAsStateWithLifecycle()
    val scheduleSettings by viewModel.scheduleSettings.collectAsStateWithLifecycle()
    var showApplyDialog by rememberSaveable { mutableStateOf(false) }
    var continueFromHere by rememberSaveable { mutableStateOf(false) }
    val storedBias by viewModel.horizontalBias.collectAsStateWithLifecycle()
    var imageAspectRatio by rememberSaveable { mutableFloatStateOf(0f) }
    val context = LocalContext.current
    val screenAspectRatio = remember(context) {
        getDeviceScreenSize(context).let { it.width.toFloat() / it.height }
    }

    LightBarIconsWhileResumed(themeColors = MaterialTheme.colorScheme)

    Scaffold(
        modifier = Modifier.fillMaxSize(),
        topBar = {
            TopAppBar(
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = Color.Transparent,
                    titleContentColor = Color.White,
                    navigationIconContentColor = Color.White
                ),
                title = {
                    if (zoomState.scale <= 1.01f) {
                        Text(
                            text = viewModel.wallpaperName,
                            style = MaterialTheme.typography.titleMedium,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                },
                navigationIcon = {
                    IconButton(
                        onClick = onNavigateBack,
                        modifier = Modifier
                            .padding(AppSpacing.large)
                            .requiredSize(24.dp)
                    ) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                            contentDescription = stringResource(R.string.back)
                        )
                    }
                }
            )
        },
        bottomBar = {
            BottomAppBar(
                containerColor = Color.Transparent,
                contentColor = Color.White,
                actions = {
                    when (wallpaperMode) {
                        WallpaperMode.STATIC -> Button(
                            onClick = { showApplyDialog = true },
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = AppSpacing.large)
                        ) {
                            Text(stringResource(R.string.set_wallpaper))
                        }
                        WallpaperMode.LIVE -> Text(
                            text = stringResource(R.string.individual_wallpaper_static_only),
                            textAlign = TextAlign.Center,
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = AppSpacing.large)
                        )
                        null -> {}
                    }
                }
            )
        }
    ) { padding ->
        Surface(
            modifier = Modifier.fillMaxSize(),
            color = MaterialTheme.colorScheme.scrim
        ) {
            Column(
                verticalArrangement = Arrangement.Center,
                horizontalAlignment = Alignment.CenterHorizontally,
                modifier = Modifier
                    .padding(padding)
                    .zoomable(zoomState)
            ) {
                AsyncImage(
                    model = viewModel.wallpaperUri.toUri(),
                    contentDescription = viewModel.wallpaperName,
                    contentScale = ContentScale.Fit,
                    onSuccess = { imageAspectRatio = it.result.image.width.toFloat() / it.result.image.height },
                    modifier = Modifier.fillMaxSize()
                )
            }
        }
    }

    val stored = storedBias
    if (showApplyDialog && stored != null) {
        // Lives only while the dialog is open, so cancelling drops a drag
        var horizontalBias by rememberSaveable { mutableFloatStateOf(stored) }
        AlertDialog(
            onDismissRequest = { showApplyDialog = false },
            title = { Text(stringResource(R.string.set_wallpaper)) },
            text = {
                Column(modifier = Modifier.fillMaxWidth().verticalScroll(rememberScrollState())) {
                    if (scheduleSettings?.scalingType == ScalingType.FILL && imageAspectRatio > screenAspectRatio) {
                        WallpaperFrame(
                            wallpaperUri = viewModel.wallpaperUri,
                            wallpaperName = viewModel.wallpaperName,
                            imageAspectRatio = imageAspectRatio,
                            screenAspectRatio = screenAspectRatio,
                            horizontalBias = horizontalBias,
                            onHorizontalBiasChange = { horizontalBias = it }
                        )
                        Text(
                            text = stringResource(
                                if (scheduleSettings?.keepsOverflow(StaticScreen.HOME) == true) {
                                    R.string.wallpaper_frame_lock_only_hint
                                } else {
                                    R.string.wallpaper_frame_hint
                                }
                            ),
                            style = MaterialTheme.typography.bodySmall,
                            modifier = Modifier.padding(vertical = AppSpacing.small)
                        )
                    }
                    if (scheduleSettings?.shuffleEnabled == false) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier
                                .fillMaxWidth()
                                .toggleable(
                                    value = continueFromHere,
                                    role = Role.Checkbox,
                                    onValueChange = { continueFromHere = it }
                                )
                                .padding(bottom = AppSpacing.small)
                        ) {
                            Checkbox(checked = continueFromHere, onCheckedChange = null)
                            Column(modifier = Modifier.padding(start = AppSpacing.small)) {
                                Text(
                                    text = stringResource(R.string.continue_rotation_from_here),
                                    style = MaterialTheme.typography.bodyLarge
                                )
                                Text(
                                    text = stringResource(R.string.continue_rotation_from_here_desc),
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        }
                    }
                    listOf(
                        ScreenType.HOME to R.string.home_screen_btn,
                        ScreenType.LOCK to R.string.lock_screen_btn,
                        ScreenType.BOTH to R.string.home_and_lock_screens
                    ).forEach { (screenType, label) ->
                        TextButton(
                            onClick = {
                                showApplyDialog = false
                                viewModel.applyTo(screenType, continueFromHere, horizontalBias)
                            },
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Text(stringResource(label))
                        }
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = { showApplyDialog = false }) {
                    Text(stringResource(R.string.cancel))
                }
            }
        )
    }
}

@Composable
private fun LightBarIconsWhileResumed(themeColors: ColorScheme) {
    val view = LocalView.current
    LifecycleResumeEffect(view, themeColors) {
        val controller = WindowCompat.getInsetsController((view.context as Activity).window, view)
        val themeLightBars = controller.isAppearanceLightStatusBars
        controller.isAppearanceLightStatusBars = false
        controller.isAppearanceLightNavigationBars = false
        onPauseOrDispose {
            controller.isAppearanceLightStatusBars = themeLightBars
            controller.isAppearanceLightNavigationBars = themeLightBars
        }
    }
}
