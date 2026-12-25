package com.sm.ganjeh.gallery

/** The long side of the picture that [docLike] looks at. */
internal const val DOC_SIDE = 384

/**
 * Is this a photo of a document? Squares of the picture are sorted into bare paper, paper with writing and anything else; a document has
 * much writing and some bare paper beside it. [argb] are the pixels, [w] x [h] of them, the long side about [DOC_SIDE].
 */
internal fun docLike(argb: IntArray, w: Int, h: Int): Boolean {
    val side = 16
    var all = 0
    var text = 0
    var bare = 0
    val light = IntArray(side * side)
    val sorted = IntArray(side * side)
    for (top in 0..h - side step side) for (left in 0..w - side step side) {
        all++
        var colour = 0
        for (y in 0 until side) for (x in 0 until side) {
            val c = argb[(top + y) * w + left + x]
            val r = c shr 16 and 255
            val g = c shr 8 and 255
            val b = c and 255
            light[y * side + x] = (r * 77 + g * 150 + b * 29) shr 8
            colour += maxOf(r, g, b) - minOf(r, g, b)
        }
        light.copyInto(sorted)
        sorted.sort()
        // the paper is the light part of the square, whatever shadow lies on the page
        val paper = sorted[side * side * 9 / 10]
        if (paper < 105 || colour > 60 * side * side) continue
        var ink = 0
        var grey = 0
        var edges = 0
        for (y in 0 until side) for (x in 0 until side) {
            val l = light[y * side + x]
            val dark = l < paper * .72f
            if (dark) ink++ else if (l < paper * .86f) grey++
            if (x > 0 && dark != light[y * side + x - 1] < paper * .72f) edges++
        }
        val n = (side * side).toFloat()
        if (ink < .02f * n && grey < .12f * n) bare++
        // writing: thin dark strokes on light, with little between the two
        else if (ink >= .03f * n && ink <= .45f * n && grey < .3f * n && edges >= 1.5f * side) text++
    }
    return all > 0 && text >= .15f * all && bare >= .1f * all && text + bare >= .33f * all
}
