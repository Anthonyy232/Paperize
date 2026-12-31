package com.anthonyla.paperize.presentation

import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.core.FastOutLinearInEasing
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import com.anthonyla.paperize.presentation.common.theme.AppMotion

private const val FADE_OUT_MILLIS = 120
private const val INITIAL_OFFSET = 0.175f

private fun sharedXTransitionIn(initial: (fullWidth: Int) -> Int): EnterTransition =
    slideInHorizontally(
        animationSpec =
            tween(
                durationMillis = AppMotion.NAVIGATION_MILLIS,
                easing = FastOutSlowInEasing,
            ),
        initialOffsetX = initial,
    ) +
        fadeIn(
            animationSpec =
                tween(
                    durationMillis = AppMotion.NAVIGATION_MILLIS - FADE_OUT_MILLIS,
                    delayMillis = FADE_OUT_MILLIS,
                    easing = LinearOutSlowInEasing,
                )
        )

private fun sharedXTransitionOut(target: (fullWidth: Int) -> Int): ExitTransition =
    slideOutHorizontally(
        animationSpec =
            tween(
                durationMillis = AppMotion.NAVIGATION_MILLIS,
                easing = FastOutSlowInEasing,
            ),
        targetOffsetX = target,
    ) +
        fadeOut(
            animationSpec =
                tween(
                    durationMillis = FADE_OUT_MILLIS,
                    easing = FastOutLinearInEasing,
                )
        )

fun enterTransitionForward(): EnterTransition =
    sharedXTransitionIn(initial = { fullWidth -> (fullWidth * INITIAL_OFFSET).toInt() })

fun exitTransitionForward(): ExitTransition =
    sharedXTransitionOut(target = { fullWidth -> -(fullWidth * INITIAL_OFFSET).toInt() })

fun enterTransitionBackward(): EnterTransition =
    sharedXTransitionIn(initial = { fullWidth -> -(fullWidth * INITIAL_OFFSET).toInt() })

fun exitTransitionBackward(): ExitTransition =
    sharedXTransitionOut(target = { fullWidth -> (fullWidth * INITIAL_OFFSET).toInt() })
