package com.sm.ganjeh.gallery

/** The small engine for the face model, in src/main/jni. */
internal object FaceNet {
    /** the side of the square picture it reads */
    const val SIDE = 192

    init { System.loadLibrary("face") }

    /** The net of assets/face.net, 0 = broken. One handle is for one thread at a time. */
    external fun open(file: ByteArray): Long

    /** Faces of at least [least] in [pixels] (SIDE x SIDE): score, middle x and y, width, height (all 0..1) into [found]. Returns how many. */
    external fun find(handle: Long, pixels: IntArray, least: Float, found: FloatArray): Int

    external fun close(handle: Long)
}
