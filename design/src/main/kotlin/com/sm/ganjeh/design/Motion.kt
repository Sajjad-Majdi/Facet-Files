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

/** The only motion values of the app. */
object M {
    /** position and size of small things: quick with a little life */
    fun <T> move(threshold: T? = null) = spring(.8f, 420f, threshold)

    /** big surfaces: no overshoot */
    fun <T> settle(threshold: T? = null) = spring(1f, 340f, threshold)

    /** answers of the finger */
    fun <T> touch() = spring<T>(.62f, 900f)

    val fade = tween<Float>(140)
    val slowFade = tween<Float>(240)
    val color = tween<Color>(260)

    /** a change of the whole colour world */
    val tone = tween<Float>(380, easing = FastOutSlowInEasing)

    val place: FiniteAnimationSpec<IntOffset> = spring(.86f, 420f, IntOffset.VisibilityThreshold)
    val size: FiniteAnimationSpec<IntSize> = spring(.9f, 420f, IntSize.VisibilityThreshold)

    /** ready-made enter and exit for things that come and go in place */
    val popIn: EnterTransition = fadeIn(fade) + scaleIn(move(), .8f)
    val popOut: ExitTransition = fadeOut(fade) + scaleOut(tween(140), .8f)
    val growIn: EnterTransition = fadeIn(slowFade) + expandVertically(size)
    val growOut: ExitTransition = fadeOut(fade) + shrinkVertically(size)
}
