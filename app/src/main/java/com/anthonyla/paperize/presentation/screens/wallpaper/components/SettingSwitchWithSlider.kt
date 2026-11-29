package com.anthonyla.paperize.presentation.screens.wallpaper.components

import androidx.annotation.StringRes
import androidx.compose.animation.animateContentSize
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderState
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import com.anthonyla.paperize.R
import com.anthonyla.paperize.core.constants.Constants
import com.anthonyla.paperize.presentation.common.components.SettingSwitchRow
import com.anthonyla.paperize.presentation.common.components.SettingText
import com.anthonyla.paperize.presentation.common.components.SettingsRow
import com.anthonyla.paperize.presentation.common.theme.AppSpacing
import kotlin.math.roundToInt

/**
 * Effect control with either one switch/slider or independent HOME and LOCK controls.
 * A slider reports its value once, when released.
 */
@Composable
fun SettingSwitchWithSlider(
    @StringRes title: Int,
    @StringRes description: Int,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
    bothEnabled: Boolean,
    percentage: Int,
    onPercentageChange: (Int) -> Unit,
    homeChecked: Boolean = checked,
    lockChecked: Boolean = checked,
    onHomeCheckedChange: (Boolean) -> Unit = onCheckedChange,
    onLockCheckedChange: (Boolean) -> Unit = onCheckedChange,
    homePercentage: Int = percentage,
    lockPercentage: Int = percentage,
    onHomePercentageChange: (Int) -> Unit = onPercentageChange,
    onLockPercentageChange: (Int) -> Unit = onPercentageChange
) {
    SettingsRow(
        contentModifier = Modifier.animateContentSize(),
        verticalArrangement = Arrangement.spacedBy(AppSpacing.small)
    ) {
        if (bothEnabled) {
            SettingText(title = stringResource(title), description = stringResource(description))

            ScreenEffectControl(
                label = R.string.home,
                checked = homeChecked,
                onCheckedChange = onHomeCheckedChange,
                value = homePercentage,
                onValueChange = onHomePercentageChange
            )
            ScreenEffectControl(
                label = R.string.lock,
                checked = lockChecked,
                onCheckedChange = onLockCheckedChange,
                value = lockPercentage,
                onValueChange = onLockPercentageChange
            )
        } else {
            SettingSwitchRow(
                title = stringResource(title),
                description = if (checked) null else stringResource(description),
                checked = checked,
                onCheckedChange = onCheckedChange
            )

            if (checked) {
                PercentageSlider(
                    label = description,
                    value = percentage,
                    onValueChange = onPercentageChange
                )
            }
        }
    }
}

@Composable
private fun ScreenEffectControl(
    @StringRes label: Int,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
    value: Int,
    onValueChange: (Int) -> Unit
) {
    val slider = rememberEffectSliderState(value)
    Column {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(AppSpacing.medium),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = stringResource(label),
                style = MaterialTheme.typography.bodyLarge,
                color = MaterialTheme.colorScheme.onSurface,
                modifier = Modifier.weight(1f)
            )
            if (checked) Percentage(slider.value)
            Switch(
                checked = checked,
                onCheckedChange = onCheckedChange
            )
        }
        if (checked) EffectSlider(slider, onValueChange)
    }
}

@Composable
private fun PercentageSlider(
    @StringRes label: Int,
    value: Int,
    onValueChange: (Int) -> Unit
) {
    val slider = rememberEffectSliderState(value)
    Column {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(AppSpacing.medium)
        ) {
            Text(
                text = stringResource(label),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.weight(1f)
            )
            Percentage(slider.value)
        }
        EffectSlider(slider, onValueChange)
    }
}

@Composable
private fun Percentage(value: Float) {
    Text(
        text = "${value.roundToInt()}%",
        style = MaterialTheme.typography.labelLarge,
        color = MaterialTheme.colorScheme.primary
    )
}

@Composable
private fun rememberEffectSliderState(value: Int) = remember(value) {
    SliderState(
        value.toFloat(),
        Constants.SLIDER_EFFECT_STEPS,
        Constants.MIN_EFFECT_PERCENTAGE.toFloat()..Constants.MAX_EFFECT_PERCENTAGE.toFloat()
    )
}

@Composable
private fun EffectSlider(state: SliderState, onValueChange: (Int) -> Unit) {
    Slider(
        state = state,
        onValueChange = { state.value = it },
        onValueChangeFinished = { onValueChange(state.value.roundToInt()) }
    )
}
