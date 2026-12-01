package com.anthonyla.paperize.domain.model

val EFFECT_PERCENTAGES = 0..100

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
    val activeBlur: Int get() = if (enableBlur) blurPercentage else 0
    val activeDarken: Int get() = if (enableDarken) darkenPercentage else 0
    val activeVignette: Int get() = if (enableVignette) vignettePercentage else 0
    val activeGrayscale: Int get() = if (enableGrayscale) grayscalePercentage else 0

    fun validate(): WallpaperEffects = copy(
        darkenPercentage = darkenPercentage.coerceIn(EFFECT_PERCENTAGES),
        blurPercentage = blurPercentage.coerceIn(EFFECT_PERCENTAGES),
        vignettePercentage = vignettePercentage.coerceIn(EFFECT_PERCENTAGES),
        grayscalePercentage = grayscalePercentage.coerceIn(EFFECT_PERCENTAGES)
    )
}
