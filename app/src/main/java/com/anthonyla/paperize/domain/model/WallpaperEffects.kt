package com.anthonyla.paperize.domain.model

import com.anthonyla.paperize.core.constants.Constants

data class WallpaperEffects(
    val enableBlur: Boolean = false,
    val blurPercentage: Int = Constants.DEFAULT_BLUR_PERCENTAGE,
    val enableDarken: Boolean = false,
    val darkenPercentage: Int = Constants.DEFAULT_DARKEN_PERCENTAGE,
    val enableVignette: Boolean = false,
    val vignettePercentage: Int = Constants.DEFAULT_VIGNETTE_PERCENTAGE,
    val enableGrayscale: Boolean = false,
    val grayscalePercentage: Int = Constants.DEFAULT_GRAYSCALE_PERCENTAGE
) {
    fun validate(): WallpaperEffects = copy(
        darkenPercentage = darkenPercentage.coerceIn(Constants.MIN_EFFECT_PERCENTAGE, Constants.MAX_EFFECT_PERCENTAGE),
        blurPercentage = blurPercentage.coerceIn(Constants.MIN_EFFECT_PERCENTAGE, Constants.MAX_EFFECT_PERCENTAGE),
        vignettePercentage = vignettePercentage.coerceIn(Constants.MIN_EFFECT_PERCENTAGE, Constants.MAX_EFFECT_PERCENTAGE),
        grayscalePercentage = grayscalePercentage.coerceIn(Constants.MIN_EFFECT_PERCENTAGE, Constants.MAX_EFFECT_PERCENTAGE)
    )
}
