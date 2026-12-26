package io.github.draumaz.artlock.ui

import androidx.activity.BackEventCompat
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally

private fun <T> open() = tween<T>(400, easing = FastOutSlowInEasing)

internal fun navEnter() = slideInHorizontally(open()) { it / 10 } + fadeIn(open())
internal fun navExit() = slideOutHorizontally(open()) { -it / 10 } + fadeOut(open())

// Match Sustenance's return to Today. Linear timing lets the gesture seek in
// either direction, with just 40 ms of overlap between the two screens.
private const val BACK_MS = 200
private const val FADE_MS = 120

internal fun navPopEnter() = fadeIn(
    tween(FADE_MS, delayMillis = BACK_MS - FADE_MS, easing = LinearEasing)
)

internal fun navPopExit(edge: Int? = null): ExitTransition {
    val fade = fadeOut(tween(FADE_MS, easing = LinearEasing))
    val direction = when (edge) {
        BackEventCompat.EDGE_LEFT -> 1
        BackEventCompat.EDGE_RIGHT -> -1
        else -> return fade
    }
    return fade + slideOutHorizontally(tween(BACK_MS, easing = LinearEasing)) {
        direction * it / 16
    }
}
