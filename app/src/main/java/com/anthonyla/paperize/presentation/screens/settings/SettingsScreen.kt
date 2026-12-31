package com.anthonyla.paperize.presentation.screens.settings

import android.content.Intent
import android.os.PowerManager
import android.provider.Settings
import androidx.annotation.StringRes
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.BatteryAlert
import androidx.compose.material.icons.filled.BatteryFull
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.anthonyla.paperize.BuildConfig
import com.anthonyla.paperize.R
import com.anthonyla.paperize.core.WallpaperMode
import com.anthonyla.paperize.domain.model.AppSettings
import com.anthonyla.paperize.presentation.common.components.BackTopAppBar
import com.anthonyla.paperize.presentation.common.components.ConfirmDialog
import com.anthonyla.paperize.presentation.common.components.SettingSwitchItem
import com.anthonyla.paperize.presentation.common.components.SettingText
import com.anthonyla.paperize.presentation.common.components.SettingsGroup
import com.anthonyla.paperize.presentation.common.components.SettingsRow
import com.anthonyla.paperize.presentation.common.startFirstAvailable
import com.anthonyla.paperize.presentation.common.theme.AppSpacing
import com.anthonyla.paperize.presentation.common.theme.isDark

@Composable
fun SettingsScreen(
    onNavigateBack: () -> Unit,
    onNavigateToPrivacy: () -> Unit,
    viewModel: SettingsViewModel = hiltViewModel(),
) {
    val loadedSettings by viewModel.appSettings.collectAsStateWithLifecycle()
    val appSettings = loadedSettings ?: AppSettings()
    val isResetting by viewModel.isResetting.collectAsStateWithLifecycle()
    val resetFailed by viewModel.resetFailed.collectAsStateWithLifecycle()
    val wallpaperMode by viewModel.wallpaperMode.collectAsStateWithLifecycle()
    var showWhatsNew by rememberSaveable { mutableStateOf(false) }
    var showResetDialog by rememberSaveable { mutableStateOf(false) }
    var pendingMode by rememberSaveable { mutableStateOf<WallpaperMode?>(null) }
    val context = LocalContext.current
    val powerManager = context.getSystemService(PowerManager::class.java)

    var isIgnoringBatteryOptimizations by remember {
        mutableStateOf(powerManager.isIgnoringBatteryOptimizations(context.packageName))
    }

    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) {
        isIgnoringBatteryOptimizations = powerManager.isIgnoringBatteryOptimizations(context.packageName)
    }

    Scaffold(
        topBar = {
            BackTopAppBar(title = stringResource(R.string.settings_screen), onNavigateBack = onNavigateBack)
        }
    ) { paddingValues ->
        Column(
            modifier =
                Modifier.fillMaxSize()
                    .padding(paddingValues)
                    .verticalScroll(rememberScrollState())
                    .padding(AppSpacing.medium),
            verticalArrangement = Arrangement.spacedBy(AppSpacing.extraLarge),
        ) {
            ResetStatus(resetFailed = resetFailed, isResetting = isResetting)

            SettingsGroup(title = stringResource(R.string.wallpaper_mode_setting)) {
                SettingsRow(verticalArrangement = Arrangement.spacedBy(AppSpacing.small)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(AppSpacing.medium),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        SettingText(
                            title = wallpaperMode?.let { stringResource(it.labelRes) }.orEmpty(),
                            description = stringResource(R.string.current_mode),
                            modifier = Modifier.weight(1f),
                        )
                        FilledTonalButton(
                            enabled = wallpaperMode != null && !isResetting,
                            onClick = {
                                pendingMode =
                                    when (wallpaperMode) {
                                        WallpaperMode.STATIC -> WallpaperMode.LIVE
                                        WallpaperMode.LIVE -> WallpaperMode.STATIC
                                        null -> null
                                    }
                            },
                        ) {
                            Text(stringResource(R.string.switch_button))
                        }
                    }
                    Text(
                        text = stringResource(R.string.mode_switch_warning),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }

            SettingsGroup(title = stringResource(R.string.appearance)) {
                SettingSwitchItem(
                    title = stringResource(R.string.dark_mode),
                    description = stringResource(R.string.easier_on_the_eyes),
                    checked = appSettings.darkMode.isDark(),
                    onCheckedChange = { viewModel.updateDarkMode(it) },
                )
                SettingSwitchItem(
                    title = stringResource(R.string.dynamic_theming),
                    description = stringResource(R.string.material_you),
                    checked = appSettings.dynamicTheming,
                    onCheckedChange = { viewModel.updateDynamicTheming(it) },
                )
                SettingSwitchItem(
                    title = stringResource(R.string.animation),
                    description = stringResource(R.string.increase_visual_appeal),
                    checked = appSettings.animate,
                    onCheckedChange = { viewModel.updateAnimate(it) },
                )
            }

            SettingsGroup(title = stringResource(R.string.reliability)) {
                SettingsRow(verticalArrangement = Arrangement.spacedBy(AppSpacing.small)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(AppSpacing.medium),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = stringResource(R.string.battery_optimization),
                                style = MaterialTheme.typography.titleMedium,
                                color = MaterialTheme.colorScheme.onSurface,
                            )
                            val statusColor =
                                if (isIgnoringBatteryOptimizations) MaterialTheme.colorScheme.primary
                                else MaterialTheme.colorScheme.error
                            Row(
                                horizontalArrangement = Arrangement.spacedBy(AppSpacing.extraSmall),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Icon(
                                    imageVector =
                                        if (isIgnoringBatteryOptimizations) Icons.Default.BatteryFull
                                        else Icons.Default.BatteryAlert,
                                    contentDescription = null,
                                    tint = statusColor,
                                    modifier = Modifier.size(16.dp),
                                )
                                Text(
                                    text =
                                        if (isIgnoringBatteryOptimizations) stringResource(R.string.ignoring)
                                        else stringResource(R.string.optimizing),
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = statusColor,
                                )
                            }
                        }

                        if (!isIgnoringBatteryOptimizations) {
                            Button(
                                onClick = {
                                    context.startFirstAvailable(
                                        Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS)
                                    )
                                }
                            ) {
                                Text(stringResource(R.string.check_status))
                            }
                        }
                    }
                    Text(
                        text = stringResource(R.string.battery_optimization_description),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }

            SettingsGroup(title = stringResource(R.string.about)) {
                SettingsRow(onClick = { showWhatsNew = true }) {
                    SettingText(
                        title = stringResource(R.string.whats_new),
                        description = BuildConfig.VERSION_NAME,
                    )
                }
                SettingsRow(onClick = onNavigateToPrivacy) {
                    SettingText(
                        title = stringResource(R.string.privacy_policy),
                        description = stringResource(R.string.click_here_to_view_our_privacy_policy),
                    )
                }
            }

            FilledTonalButton(
                enabled = !isResetting,
                onClick = { showResetDialog = true },
                modifier = Modifier.fillMaxWidth(),
                colors =
                    ButtonDefaults.filledTonalButtonColors(
                        containerColor = MaterialTheme.colorScheme.errorContainer,
                        contentColor = MaterialTheme.colorScheme.onErrorContainer,
                    ),
            ) {
                Text(text = stringResource(R.string.reset_all_data))
            }
        }

        if (showWhatsNew) {
            WhatsNewSheet(onDismiss = { showWhatsNew = false })
        }

        if (showResetDialog) {
            ConfirmDialog(
                title = stringResource(R.string.reset_to_default),
                text = stringResource(R.string.are_you_sure_you_want_to_reset_all_settings_and_data_to_default),
                onConfirm = {
                    viewModel.resetAllData()
                    showResetDialog = false
                },
                onDismiss = { showResetDialog = false },
            )
        }

        pendingMode?.let { mode ->
            ConfirmDialog(
                title = stringResource(R.string.switch_mode_dialog_title, stringResource(mode.labelRes)),
                text = stringResource(R.string.switch_mode_dialog_description),
                onConfirm = {
                    viewModel.switchWallpaperMode(mode)
                    pendingMode = null
                },
                onDismiss = { pendingMode = null },
                confirmLabel = stringResource(R.string.switch_mode_button),
            )
        }
    }
}

@Composable
fun ResetStatus(resetFailed: Boolean, isResetting: Boolean) {
    if (resetFailed) Text(stringResource(R.string.reset_failed), color = MaterialTheme.colorScheme.error)
    if (isResetting) LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
}

@get:StringRes
private val WallpaperMode.labelRes: Int
    get() =
        when (this) {
            WallpaperMode.STATIC -> R.string.mode_static
            WallpaperMode.LIVE -> R.string.mode_live_wallpaper
        }
