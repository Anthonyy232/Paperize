package com.anthonyla.paperize.presentation.screens.wallpaper_view

import android.app.Activity
import android.content.ClipData
import android.content.ClipboardManager
import androidx.compose.foundation.Image
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.ContentCopy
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
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.Saver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.painter.Painter
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.toSize
import androidx.core.net.toUri
import androidx.core.view.WindowCompat
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import coil3.compose.AsyncImage
import coil3.compose.AsyncImagePainter
import com.anthonyla.paperize.R
import com.anthonyla.paperize.core.ScalingType
import com.anthonyla.paperize.core.ScreenType
import com.anthonyla.paperize.core.WallpaperMode
import com.anthonyla.paperize.core.runCatchingCancellable
import com.anthonyla.paperize.domain.model.ScheduleSettings
import com.anthonyla.paperize.domain.model.WallpaperFrame
import com.anthonyla.paperize.domain.repository.WallpaperAlbums
import com.anthonyla.paperize.presentation.common.alignment
import com.anthonyla.paperize.presentation.common.contentScale
import com.anthonyla.paperize.presentation.common.openLiveWallpaperPicker
import com.anthonyla.paperize.presentation.common.theme.AppSpacing
import com.anthonyla.paperize.presentation.common.transform
import com.anthonyla.paperize.service.image.getDeviceScreenSize
import kotlinx.coroutines.launch
import net.engawapg.lib.zoomable.rememberZoomState
import net.engawapg.lib.zoomable.zoomable

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun WallpaperViewScreen(
    onNavigateBack: () -> Unit,
    viewModel: WallpaperViewViewModel = hiltViewModel(),
) {
    val zoomState = rememberZoomState()
    var applyMode by rememberSaveable { mutableStateOf<WallpaperMode?>(null) }
    var imageState by
        remember(viewModel.wallpaperUri) {
            mutableStateOf<AsyncImagePainter.State>(AsyncImagePainter.State.Empty)
        }
    val unavailable = imageState is AsyncImagePainter.State.Error

    LightBarIconsWhileResumed(themeColors = MaterialTheme.colorScheme)

    Scaffold(
        modifier = Modifier.fillMaxSize(),
        topBar = {
            TopAppBar(
                colors =
                    TopAppBarDefaults.topAppBarColors(
                        containerColor = Color.Transparent,
                        titleContentColor = Color.White,
                        navigationIconContentColor = Color.White,
                        actionIconContentColor = Color.White,
                    ),
                title = {
                    if (zoomState.scale <= 1.01f) {
                        Text(
                            text = viewModel.wallpaperName,
                            style = MaterialTheme.typography.titleMedium,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                },
                actions = {
                    val context = LocalContext.current
                    val name = viewModel.wallpaperName
                    if (name.isNotBlank()) {
                        IconButton(
                            onClick = {
                                context
                                    .getSystemService(ClipboardManager::class.java)
                                    .setPrimaryClip(ClipData.newPlainText(null, name))
                            }
                        ) {
                            Icon(Icons.Default.ContentCopy, contentDescription = stringResource(android.R.string.copy))
                        }
                    }
                },
                navigationIcon = {
                    IconButton(
                        onClick = onNavigateBack,
                        modifier = Modifier.padding(AppSpacing.large).requiredSize(24.dp),
                    ) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                            contentDescription = stringResource(R.string.back),
                        )
                    }
                },
            )
        },
        bottomBar = bar@{
                if (!viewModel.showApply) return@bar
                val wallpaperMode by viewModel.wallpaperMode.collectAsStateWithLifecycle()
                BottomAppBar(
                    containerColor = Color.Transparent,
                    contentColor = Color.White,
                    actions = {
                        if (wallpaperMode != null) {
                            Button(
                                onClick = { applyMode = wallpaperMode },
                                enabled = !unavailable,
                                modifier = Modifier.fillMaxWidth().padding(horizontal = AppSpacing.large),
                            ) {
                                Text(stringResource(R.string.set_wallpaper))
                            }
                        }
                    },
                )
            },
    ) { padding ->
        Surface(
            modifier = Modifier.fillMaxSize(),
            color = MaterialTheme.colorScheme.scrim,
        ) {
            Column(
                verticalArrangement = Arrangement.Center,
                horizontalAlignment = Alignment.CenterHorizontally,
                modifier = Modifier.padding(padding).zoomable(zoomState),
            ) {
                if (unavailable) {
                    Text(stringResource(R.string.wallpaper_not_found), color = Color.White)
                } else {
                    AsyncImage(
                        model = viewModel.wallpaperUri.toUri(),
                        onState = { imageState = it },
                        contentDescription = viewModel.wallpaperName,
                        contentScale = ContentScale.Fit,
                        modifier = Modifier.fillMaxSize(),
                    )
                }
            }
        }
    }

    if (applyMode != null && !unavailable) {
        val live = applyMode == WallpaperMode.LIVE
        val schedule by viewModel.schedule.collectAsStateWithLifecycle()
        ApplyWallpaperDialog(
            live = live,
            schedule = schedule,
            albums = if (live) viewModel.liveAlbums.collectAsStateWithLifecycle(null).value else null,
            savedFrame = viewModel::savedFrame,
            applyTo = viewModel::applyTo,
            applyLive = viewModel::applyLive,
            image = (imageState as? AsyncImagePainter.State.Success)?.painter,
            onDismiss = { applyMode = null },
        )
    }
}

@Composable
private fun ApplyWallpaperDialog(
    live: Boolean,
    schedule: ScheduleSettings?,
    albums: WallpaperAlbums?,
    savedFrame: suspend () -> WallpaperFrame?,
    applyTo: (ScreenType, Boolean, WallpaperFrame?) -> Unit,
    applyLive: suspend (Boolean, WallpaperFrame?) -> Boolean,
    image: Painter?,
    onDismiss: () -> Unit,
) {
    val scope = rememberCoroutineScope()
    val context = LocalContext.current
    var applying by remember { mutableStateOf(false) }
    var failed by remember { mutableStateOf(false) }
    val switching = albums?.currentName != null && albums.selectedId != schedule?.liveAlbumId
    var continueFromHere by rememberSaveable { mutableStateOf(false) }
    var frame by rememberSaveable(stateSaver = FrameSaver) { mutableStateOf<WallpaperFrame?>(null) }
    val scaling = if (live) schedule?.liveScalingType else schedule?.scalingType
    AlertDialog(
        onDismissRequest = { if (!applying) onDismiss() },
        title = { Text(stringResource(R.string.set_wallpaper)) },
        text = {
            Column(
                modifier = Modifier.fillMaxWidth().verticalScroll(rememberScrollState()),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                if (albums != null) {
                    if (switching) {
                        Text(
                            stringResource(R.string.currently_selected_album),
                            style = MaterialTheme.typography.labelMedium,
                        )
                        Text(albums.currentName, modifier = Modifier.padding(bottom = AppSpacing.small))
                    }
                    Text(
                        stringResource(
                            if (schedule?.liveAlbumId == albums.selectedId) R.string.currently_selected_album
                            else R.string.select_album
                        ),
                        style = MaterialTheme.typography.labelMedium,
                    )
                    Text(albums.selectedName, modifier = Modifier.padding(bottom = AppSpacing.small))
                }
                if (failed) {
                    Text(
                        stringResource(R.string.error_no_valid_wallpaper_after_retries),
                        color = MaterialTheme.colorScheme.error,
                    )
                }
                if (scaling == ScalingType.FILL && image != null) {
                    val size = remember(context) { getDeviceScreenSize(context) }
                    val ratio = size.width.toFloat() / size.height
                    LaunchedEffect(Unit) {
                        if (frame == null) frame = savedFrame()
                    }
                    frame?.let { position ->
                        if (!live && schedule?.scrollsHome == true) Text(stringResource(R.string.lock_screen_btn))
                        FillPreview(image, ratio, position) { transform ->
                            frame = transform(checkNotNull(frame))
                        }
                        TextButton(onClick = { frame = WallpaperFrame() }, enabled = position != WallpaperFrame()) {
                            Text(stringResource(R.string.reset_to_default))
                        }
                    }
                }
                if (schedule?.shuffleEnabled == false) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier =
                            Modifier.fillMaxWidth()
                                .toggleable(
                                    value = continueFromHere,
                                    enabled = !applying,
                                    role = Role.Checkbox,
                                    onValueChange = { continueFromHere = it },
                                )
                                .padding(bottom = AppSpacing.small),
                    ) {
                        Checkbox(checked = continueFromHere, onCheckedChange = null, enabled = !applying)
                        Column(modifier = Modifier.padding(start = AppSpacing.small)) {
                            Text(
                                text = stringResource(R.string.continue_rotation_from_here),
                                style = MaterialTheme.typography.bodyLarge,
                            )
                            Text(
                                text = stringResource(R.string.continue_rotation_from_here_desc),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                }
                if (!live)
                    listOf(
                            ScreenType.HOME to R.string.home_screen_btn,
                            ScreenType.LOCK to R.string.lock_screen_btn,
                            ScreenType.BOTH to R.string.home_and_lock_screens,
                        )
                        .forEach { (screenType, label) ->
                            TextButton(
                                onClick = {
                                    onDismiss()
                                    applyTo(screenType, continueFromHere, frame)
                                },
                                modifier = Modifier.fillMaxWidth(),
                            ) {
                                Text(stringResource(label))
                            }
                        }
            }
        },
        confirmButton = {
            if (live) {
                TextButton(
                    enabled = schedule != null && albums != null && image != null && !applying,
                    onClick = {
                        applying = true
                        scope.launch {
                            runCatchingCancellable { applyLive(continueFromHere, frame) }
                                .onSuccess { needsPicker ->
                                    if (needsPicker) context.openLiveWallpaperPicker()
                                    onDismiss()
                                }
                                .onFailure {
                                    applying = false
                                    failed = true
                                }
                        }
                    },
                ) {
                    Text(stringResource(if (switching) R.string.switch_button else R.string.confirm))
                }
            }
        },
        dismissButton = {
            TextButton(enabled = !applying, onClick = onDismiss) {
                Text(stringResource(R.string.cancel))
            }
        },
    )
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

private val FrameSaver =
    Saver<WallpaperFrame?, FloatArray>(
        save = { it?.toArray() },
        restore = WallpaperFrame::fromArray,
    )

@Composable
private fun FillPreview(
    image: Painter,
    ratio: Float,
    frame: WallpaperFrame,
    update: ((WallpaperFrame) -> WallpaperFrame) -> Unit,
) {
    Image(
        painter = image,
        contentDescription = stringResource(R.string.fill),
        contentScale = frame.contentScale,
        alignment = frame.alignment,
        modifier =
            Modifier.height(180.dp).aspectRatio(ratio).pointerInput(image, ratio) {
                val source = image.intrinsicSize
                detectTransformGestures { center, pan, zoom, _ ->
                    update { it.transform(size.toSize(), source, center, pan, zoom) }
                }
            },
    )
}
