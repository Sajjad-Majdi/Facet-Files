package com.sm.ganjeh.design

import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.FiniteAnimationSpec
import androidx.compose.animation.core.VisibilityThreshold
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize

/** The only motion values of the app. Brisk: about a quarter less time than up to 1.0.8 (Sajjad, 2026-12-22). */
object M {
    /** position and size of small things: quick with a little life */
    fun <T> move(threshold: T? = null) = spring(.82f, 740f, threshold)

    /** big surfaces: no overshoot */
    fun <T> settle(threshold: T? = null) = spring(1f, 600f, threshold)

    /** answers of the finger */
    fun <T> touch() = spring<T>(.64f, 1350f)

    val fade = tween<Float>(100)
    val slowFade = tween<Float>(170)
    val color = tween<Color>(180)

    /** a change of the whole colour world */
    val tone = tween<Float>(270, easing = FastOutSlowInEasing)

    val place: FiniteAnimationSpec<IntOffset> = spring(.88f, 740f, IntOffset.VisibilityThreshold)
    val size: FiniteAnimationSpec<IntSize> = spring(.92f, 740f, IntSize.VisibilityThreshold)

    /** ready-made enter and exit for things that come and go in place */
    val popIn: EnterTransition = fadeIn(fade) + scaleIn(move(), .8f)
    val popOut: ExitTransition = fadeOut(fade) + scaleOut(tween(100), .8f)
    val growIn: EnterTransition = fadeIn(slowFade) + expandVertically(size)
    val growOut: ExitTransition = fadeOut(fade) + shrinkVertically(size)
    val sideIn: EnterTransition = fadeIn(slowFade) + androidx.compose.animation.expandHorizontally(size)
    val sideOut: ExitTransition = fadeOut(fade) + androidx.compose.animation.shrinkHorizontally(size)
}
