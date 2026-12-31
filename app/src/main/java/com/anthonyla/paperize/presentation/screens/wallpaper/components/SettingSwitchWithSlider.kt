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
import com.anthonyla.paperize.domain.model.EFFECT_PERCENTAGES
import com.anthonyla.paperize.presentation.common.components.SettingSwitchRow
import com.anthonyla.paperize.presentation.common.components.SettingsRow
import com.anthonyla.paperize.presentation.common.theme.AppSpacing
import kotlin.math.roundToInt

internal val SLIDER_EFFECT_STEPS = EFFECT_PERCENTAGES.count() - 2

@Composable
internal fun SettingSwitchWithSlider(
    @StringRes title: Int,
    @StringRes description: Int,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
    percentage: Int,
    onPercentageChange: (Int) -> Unit,
) {
    SettingsRow(
        contentModifier = Modifier.animateContentSize(),
        verticalArrangement = Arrangement.spacedBy(AppSpacing.small),
    ) {
        SettingSwitchRow(
            title = stringResource(title),
            description = if (checked) null else stringResource(description),
            checked = checked,
            onCheckedChange = onCheckedChange,
        )
        if (checked) {
            PercentageSlider(label = description, value = percentage, onValueChange = onPercentageChange)
        }
    }
}

@Composable
internal fun ScreenEffectControl(
    @StringRes label: Int,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
    value: Int,
    onValueChange: (Int) -> Unit,
) {
    val slider = rememberEffectSliderState(value)
    Column {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(AppSpacing.medium),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = stringResource(label),
                style = MaterialTheme.typography.bodyLarge,
                color = MaterialTheme.colorScheme.onSurface,
                modifier = Modifier.weight(1f),
            )
            if (checked) Percentage(slider.value)
            Switch(
                checked = checked,
                onCheckedChange = onCheckedChange,
            )
        }
        if (checked) EffectSlider(slider, onValueChange)
    }
}

@Composable
private fun PercentageSlider(
    @StringRes label: Int,
    value: Int,
    onValueChange: (Int) -> Unit,
) {
    val slider = rememberEffectSliderState(value)
    Column {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(AppSpacing.medium),
        ) {
            Text(
                text = stringResource(label),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.weight(1f),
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
        color = MaterialTheme.colorScheme.primary,
    )
}

@Composable
private fun rememberEffectSliderState(value: Int) =
    remember(value) {
        SliderState(
            value.toFloat(),
            SLIDER_EFFECT_STEPS,
            EFFECT_PERCENTAGES.first.toFloat()..EFFECT_PERCENTAGES.last.toFloat(),
        )
    }

@Composable
private fun EffectSlider(state: SliderState, onValueChange: (Int) -> Unit) {
    Slider(
        state = state,
        onValueChange = { state.value = it },
        onValueChangeFinished = { onValueChange(state.value.roundToInt()) },
    )
}
