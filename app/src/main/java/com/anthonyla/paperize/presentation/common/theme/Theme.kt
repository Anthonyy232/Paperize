package com.anthonyla.paperize.presentation.common.theme

import android.app.Activity
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.MaterialExpressiveTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.dynamicDarkColorScheme
import androidx.compose.material3.dynamicLightColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.core.view.WindowCompat
import com.anthonyla.paperize.domain.model.DarkMode

private val LightColors =
    lightColorScheme(
        primary = Color(0xFFC2255C),
        onPrimary = Color(0xFFFFFFFF),
        primaryContainer = Color(0xFFFFD9E2),
        onPrimaryContainer = Color(0xFF7A0F38),
        secondary = Color(0xFF73565D),
        onSecondary = Color(0xFFFFFFFF),
        secondaryContainer = Color(0xFFFBDBE1),
        onSecondaryContainer = Color(0xFF2B151B),
        tertiary = Color(0xFFA83A34),
        onTertiary = Color(0xFFFFFFFF),
        tertiaryContainer = Color(0xFFFFDAD5),
        onTertiaryContainer = Color(0xFF73120F),
        error = Color(0xFFBA1A1A),
        errorContainer = Color(0xFFFFDAD6),
        onError = Color(0xFFFFFFFF),
        onErrorContainer = Color(0xFF93000A),
        background = Color(0xFFFFF8F9),
        onBackground = Color(0xFF1C0F13),
        surface = Color(0xFFFFF8F9),
        onSurface = Color(0xFF1C0F13),
        surfaceVariant = Color(0xFFF5DDE2),
        onSurfaceVariant = Color(0xFF524347),
        outline = Color(0xFF857378),
        inverseOnSurface = Color(0xFFFFECEF),
        inverseSurface = Color(0xFF2B1D21),
        inversePrimary = Color(0xFFFFB1C5),
        surfaceTint = Color(0xFFC2255C),
        outlineVariant = Color(0xFFD9C1C6),
        scrim = Color(0xFF000000),
        surfaceContainer = Color(0xFFF9EBEE),
        surfaceContainerHigh = Color(0xFFF3E5E8),
        surfaceContainerHighest = Color(0xFFEDDFE2),
        surfaceContainerLow = Color(0xFFFEF1F3),
        surfaceContainerLowest = Color(0xFFFFFFFF),
    )

private val DarkColors =
    darkColorScheme(
        primary = Color(0xFFFFB1C5),
        onPrimary = Color(0xFF5E1130),
        primaryContainer = Color(0xFF7D1F43),
        onPrimaryContainer = Color(0xFFFFD9E2),
        secondary = Color(0xFFE4BDC5),
        onSecondary = Color(0xFF43292F),
        secondaryContainer = Color(0xFF5C3F46),
        onSecondaryContainer = Color(0xFFFFD9E0),
        tertiary = Color(0xFFFFB4A9),
        onTertiary = Color(0xFF5F150F),
        tertiaryContainer = Color(0xFF7E2B23),
        onTertiaryContainer = Color(0xFFFFDAD5),
        error = Color(0xFFFFB4AB),
        errorContainer = Color(0xFF93000A),
        onError = Color(0xFF690005),
        onErrorContainer = Color(0xFFFFDAD6),
        background = Color(0xFF171012),
        onBackground = Color(0xFFF1DEE2),
        surface = Color(0xFF171012),
        onSurface = Color(0xFFF1DEE2),
        surfaceVariant = Color(0xFF524347),
        onSurfaceVariant = Color(0xFFD9C1C6),
        outline = Color(0xFFA18B90),
        inverseOnSurface = Color(0xFF2B1D21),
        inverseSurface = Color(0xFFF1DEE2),
        inversePrimary = Color(0xFFC2255C),
        surfaceTint = Color(0xFFFFB1C5),
        outlineVariant = Color(0xFF524347),
        scrim = Color(0xFF000000),
        surfaceContainer = Color(0xFF241B1E),
        surfaceContainerHigh = Color(0xFF2E2528),
        surfaceContainerHighest = Color(0xFF393033),
        surfaceContainerLow = Color(0xFF1F171A),
        surfaceContainerLowest = Color(0xFF110B0D),
    )

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
fun PaperizeTheme(
    darkMode: DarkMode,
    dynamicTheming: Boolean,
    content: @Composable () -> Unit,
) {
    val context = LocalContext.current
    val isDarkMode = darkMode.isDark()

    val colors =
        when {
            dynamicTheming && isDarkMode -> dynamicDarkColorScheme(context)
            dynamicTheming && !isDarkMode -> dynamicLightColorScheme(context)
            isDarkMode -> DarkColors
            else -> LightColors
        }

    ThemeBarIcons(isDarkMode)

    MaterialExpressiveTheme(
        colorScheme = colors,
        typography = ExpressiveTypography,
        shapes = ExpressiveShapes,
        content = content,
    )
}

@Composable
private fun ThemeBarIcons(isDarkMode: Boolean) {
    val view = LocalView.current
    DisposableEffect(view, isDarkMode) {
        val window = (view.context as Activity).window
        WindowCompat.getInsetsController(window, view).apply {
            isAppearanceLightStatusBars = !isDarkMode
            isAppearanceLightNavigationBars = !isDarkMode
        }
        onDispose {}
    }
}

@Composable
@ReadOnlyComposable
fun DarkMode.isDark(): Boolean =
    when (this) {
        DarkMode.FOLLOW_SYSTEM -> isSystemInDarkTheme()
        DarkMode.LIGHT -> false
        DarkMode.DARK -> true
    }
