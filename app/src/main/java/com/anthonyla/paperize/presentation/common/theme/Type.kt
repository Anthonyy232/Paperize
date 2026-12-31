package com.anthonyla.paperize.presentation.common.theme

import androidx.compose.material3.Typography
import androidx.compose.ui.text.font.FontWeight

val ExpressiveTypography =
    Typography().run {
        copy(
            headlineLarge = headlineLarge.copy(fontWeight = FontWeight.Bold),
            headlineMedium = headlineMedium.copy(fontWeight = FontWeight.Bold),
            headlineSmall = headlineSmall.copy(fontWeight = FontWeight.Bold),
            titleLarge = titleLarge.copy(fontWeight = FontWeight.Medium),
        )
    }
