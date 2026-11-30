package com.anthonyla.paperize.domain.model

import com.anthonyla.paperize.core.constants.Constants

data class WallpaperEffects(
    val enableBlur: Boolean = false,
    val blurPercentage: Int = 0,
    val enableDarken: Boolean = false,
    val darkenPercentage: Int = 0,
    val enableVignette: Boolean = false,
    val vignettePercentage: Int = 0,
    val enableGrayscale: Boolean = false,
    val grayscalePercentage: Int = 0
) {
    fun validate(): WallpaperEffects = copy(
        darkenPercentage = darkenPercentage.coerceIn(Constants.MIN_EFFECT_PERCENTAGE, Constants.MAX_EFFECT_PERCENTAGE),
        blurPercentage = blurPercentage.coerceIn(Constants.MIN_EFFECT_PERCENTAGE, Constants.MAX_EFFECT_PERCENTAGE),
        vignettePercentage = vignettePercentage.coerceIn(Constants.MIN_EFFECT_PERCENTAGE, Constants.MAX_EFFECT_PERCENTAGE),
        grayscalePercentage = grayscalePercentage.coerceIn(Constants.MIN_EFFECT_PERCENTAGE, Constants.MAX_EFFECT_PERCENTAGE)
    )
}
