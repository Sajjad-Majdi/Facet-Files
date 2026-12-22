package com.sm.ganjeh.design

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.drawscope.translate

private class Leaf(card: String, val color: Color, sign: String, val ink: Color, val deep: Float) {
    val card: Path by lazy { Icon(card).path }
    val sign: Path by lazy { Icon(sign).path }
}

private val back = Icon("M31,36H77a5.5,5.5 0 0 1 5.5,5.5V66H25.5V41.5A5.5,5.5 0 0 1 31,36z")
private val front = Icon("M30,47H44a5,5 0 0 1 3.9,1.9L50,51.4a4,4 0 0 0 3.1,1.5H78a6,6 0 0 1 6,6V75a6,6 0 0 1 -6,6H30a6,6 0 0 1 -6,-6V53a6,6 0 0 1 6,-6z")
private val leaves = listOf(
    Leaf("M32.9,29h8.6a3.4,3.4 0 0 1 3.4,3.4v23.2a3.4,3.4 0 0 1 -3.4,3.4h-8.6a3.4,3.4 0 0 1 -3.4,-3.4v-23.2a3.4,3.4 0 0 1 3.4,-3.4z", Color(0xFF54D9A0), "M39.6,33.7a1.5,1.5,0,1,1,0,3a1.5,1.5,0,1,1,0,-3zM31.6,42.2L35.4,35.8a.7,.7,0,0,1,1.2,0L38.6,39.2L39.7,37.8a.7,.7,0,0,1,1.1,0L43,42.2z", Color(0xFF0B4A32), 20f),
    Leaf("M49.7,24h8.6a3.4,3.4 0 0 1 3.4,3.4v27.2a3.4,3.4 0 0 1 -3.4,3.4h-8.6a3.4,3.4 0 0 1 -3.4,-3.4v-27.2a3.4,3.4 0 0 1 3.4,-3.4z", Color(0xFF86B4FF), "M50.14,29.8a.73,.73,0,0,1,1.11,-0.63L58.18,33.37a.73,.73,0,0,1,0,1.26L51.25,38.83a.73,.73,0,0,1,-1.11,-0.63z", Color(0xFF143A78), 30f),
    Leaf("M66.5,29h8.6a3.4,3.4 0 0 1 3.4,3.4v23.2a3.4,3.4 0 0 1 -3.4,3.4h-8.6a3.4,3.4 0 0 1 -3.4,-3.4v-23.2a3.4,3.4 0 0 1 3.4,-3.4z", Color(0xFFFF8E97), "M69.5,39.59V33.9L74.4,32.9V35.6L71.3,36.3V41.5H70.6A2.2,2.2,0,1,1,69.5,39.59z", Color(0xFF7A1F2B), 25f),
)

/** The mark of the app, as on its icon: a folder with a photo, a film and a song. [up] = how far each of the three looks out, 0..1. The draw area is square. */
fun DrawScope.mark(up: (Int) -> Float) = scale(size.minDimension / 62f, Offset.Zero) {
    translate(-23f, -21.5f) {
        drawPath(back.path, Color(0xFFC77F22))
        // what is pushed in goes behind the front, not out below it
        clipRect(20f, 0f, 90f, 70f) {
            leaves.forEachIndexed { i, l -> translate(0f, (1f - up(i)) * l.deep) { drawPath(l.card, l.color); drawPath(l.sign, l.ink) } }
        }
        drawPath(front.path, Color(0xFFFFC061))
        drawLine(Color(0xFF8A5A1A), Offset(32.5f, 72.5f), Offset(48f, 72.5f), 2.8f, StrokeCap.Round)
    }
}
