package com.sm.ganjeh.gallery

/* What a photo shows, read from its pixels alone. */

/** The long side of the picture that [docLike] and [writingBeside] look at. */
internal const val DOC_SIDE = 384

private const val SQUARE = 16
private const val OTHER = 0
private const val BARE = 1
private const val WRITING = 2

/** Is this square of the picture bare paper, paper with writing, or anything else? */
private fun square(argb: IntArray, w: Int, left: Int, top: Int, light: IntArray, sorted: IntArray): Int {
    var colour = 0
    for (y in 0 until SQUARE) for (x in 0 until SQUARE) {
        val c = argb[(top + y) * w + left + x]
        val r = c shr 16 and 255
        val g = c shr 8 and 255
        val b = c and 255
        light[y * SQUARE + x] = (r * 77 + g * 150 + b * 29) shr 8
        colour += maxOf(r, g, b) - minOf(r, g, b)
    }
    light.copyInto(sorted)
    sorted.sort()
    // the paper is the light part of the square, whatever shadow lies on it
    val paper = sorted[SQUARE * SQUARE * 9 / 10]
    if (paper < 105 || colour > 60 * SQUARE * SQUARE) return OTHER
    var ink = 0
    var grey = 0
    var edges = 0
    for (y in 0 until SQUARE) for (x in 0 until SQUARE) {
        val l = light[y * SQUARE + x]
        val dark = l < paper * .72f
        if (dark) ink++ else if (l < paper * .86f) grey++
        if (x > 0 && dark != light[y * SQUARE + x - 1] < paper * .72f) edges++
    }
    val n = (SQUARE * SQUARE).toFloat()
    return when {
        ink < .02f * n && grey < .12f * n -> BARE
        // writing: thin dark strokes on light, with little between the two
        ink >= .03f * n && ink <= .45f * n && grey < .3f * n && edges >= 1.5f * SQUARE -> WRITING
        else -> OTHER
    }
}

/** Of the squares in a window of the picture: how many there are, how many with writing, how many bare. */
private class Squares(argb: IntArray, w: Int, h: Int, left: Int, top: Int, right: Int, bottom: Int) {
    var all = 0
    var writing = 0
    var bare = 0

    init {
        val light = IntArray(SQUARE * SQUARE)
        val sorted = IntArray(SQUARE * SQUARE)
        for (y in maxOf(top, 0)..minOf(bottom, h) - SQUARE step SQUARE) for (x in maxOf(left, 0)..minOf(right, w) - SQUARE step SQUARE) {
            all++
            when (square(argb, w, x, y, light, sorted)) {
                WRITING -> writing++
                BARE -> bare++
            }
        }
    }
}

/**
 * Is this a photo of a page? A document has much writing and some bare paper beside it. [argb] are the pixels, [w] x [h] of them,
 * the long side about [DOC_SIDE].
 */
internal fun docLike(argb: IntArray, w: Int, h: Int): Boolean = Squares(argb, w, h, 0, 0, w, h).run {
    all > 0 && writing >= .15f * all && bare >= .1f * all && writing + bare >= .33f * all
}

/**
 * Is the face at [x], [y] ([fw] x [fh], in pixels of [argb]) the photo on a card? A card is light and written on beside its photo,
 * to the left or to the right of it. Its colours and what it lies on do not matter.
 */
internal fun writingBeside(argb: IntArray, w: Int, h: Int, x: Int, y: Int, fw: Int, fh: Int): Boolean {
    val wide = fw * 7 / 2
    val top = y - fh / 2
    val bottom = y + fh * 3 / 2
    return listOf(x - wide, x + fw).any { left ->
        Squares(argb, w, h, left, top, left + wide, bottom).run { all >= 6 && writing >= .2f * all && writing + bare >= .6f * all }
    }
}

/**
 * Was this picture drawn by a computer (a screenshot, a chart, a graphic)? Such a picture has large areas of exactly one colour;
 * a camera never gives the same colour that often.
 */
internal fun drawnByComputer(argb: IntArray): Boolean {
    val some = IntArray(argb.size / 3) { argb[it * 3] }
    if (some.size < 100) return false
    some.sort()
    val most = IntArray(3)
    var run = 0
    for (i in some.indices) {
        run++
        if (i == some.lastIndex || some[i + 1] != some[i]) {
            var least = 0
            for (k in 1 until most.size) if (most[k] < most[least]) least = k
            if (run > most[least]) most[least] = run
            run = 0
        }
    }
    return most.sum() >= .45f * some.size
}
