package com.ferrotune.music.navigation

import androidx.activity.BackEventCompat
import androidx.compose.animation.AnimatedContentScope
import androidx.compose.animation.EnterExitState
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.core.Easing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.unit.dp
import androidx.navigation.NamedNavArgument
import androidx.navigation.NavBackStackEntry
import androidx.navigation.NavGraphBuilder
import androidx.navigation.compose.composable

internal fun defaultEnterTransition(): EnterTransition =
    fadeIn(tween(220)) + slideInHorizontally(tween(220)) { it / 14 }

internal fun defaultExitTransition(): ExitTransition =
    fadeOut(tween(180)) + slideOutHorizontally(tween(180)) { -it / 14 }

internal fun defaultPopEnterTransition(): EnterTransition =
    fadeIn(tween(220)) + slideInHorizontally(tween(220)) { -it / 14 }

internal fun defaultPopExitTransition(): ExitTransition =
    fadeOut(tween(180)) + slideOutHorizontally(tween(180)) { it / 14 }

/**
 * The back gesture seeks these transitions with the swipe: the screen being
 * left shrinks toward the swipe edge with rounded corners ([ScreenFrame]) and
 * fades in the second half, so it dissolves on release instead of vanishing
 * mid-shrink; the screen underneath brightens from a dim.
 */
private const val PREDICTIVE_BACK_MS = 320

/** Holds full opacity for the first half of the gesture, then fades out. */
private val LateFade = Easing { fraction -> ((fraction - 0.45f) / 0.55f).coerceIn(0f, 1f) }

internal fun predictivePopEnterTransition(): EnterTransition =
    fadeIn(tween(PREDICTIVE_BACK_MS, easing = LinearEasing), initialAlpha = 0.5f)

internal fun predictivePopExitTransition(swipeEdge: Int): ExitTransition {
    val spec = tween<Float>(PREDICTIVE_BACK_MS, easing = LinearEasing)
    val direction = if (swipeEdge == BackEventCompat.EDGE_RIGHT) -1 else 1
    return scaleOut(spec, targetScale = 0.88f) +
        slideOutHorizontally(tween(PREDICTIVE_BACK_MS, easing = LinearEasing)) { direction * it / 16 } +
        fadeOut(tween(PREDICTIVE_BACK_MS, easing = LateFade))
}

private val PredictiveBackCorner = 32.dp

/**
 * Gives every destination an opaque background and rounds its corners as it
 * leaves, so a page dragged away by the back gesture reads as a card over the
 * screen underneath. (Ordinary exits fade out within 180 ms, so the corners
 * barely show there; the transition's seeking flag is restricted API.)
 */
@Composable
private fun AnimatedContentScope.ScreenFrame(content: @Composable () -> Unit) {
    val exitProgress by transition.animateFloat(
        transitionSpec = { tween(180, easing = LinearEasing) },
        label = "screenExitProgress",
    ) { state -> if (state == EnterExitState.PostExit) 1f else 0f }
    // Corners round in over the first quarter of the exit.
    val shape = if (exitProgress > 0f) {
        RoundedCornerShape(PredictiveBackCorner * (exitProgress * 4f).coerceAtMost(1f))
    } else {
        RectangleShape
    }
    Box(
        modifier = Modifier
            .fillMaxSize()
            .clip(shape)
            .background(MaterialTheme.colorScheme.background),
    ) {
        content()
    }
}

/** [composable] wrapped in [ScreenFrame]. */
internal fun NavGraphBuilder.screen(
    route: String,
    arguments: List<NamedNavArgument> = emptyList(),
    content: @Composable AnimatedContentScope.(NavBackStackEntry) -> Unit,
) {
    composable(route, arguments) { entry ->
        ScreenFrame { content(entry) }
    }
}
