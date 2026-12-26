package com.sm.ganjeh.gallery

/** The native engine of the photo search (jni/sense.c). Vectors are 768 numbers of length one. */
internal object SenseNet {
    const val WIDE = 768
    const val TOKENS = 64

    init { System.loadLibrary("sense") }

    /** The model that starts at [offset] of the file behind [fd]; 0 when it cannot be run. */
    external fun open(fd: Int, offset: Long, length: Long, threads: Int): Long
    external fun image(handle: Long, pixels: IntArray, w: Int, h: Int, out: FloatArray)
    /** [ids]: the question, at most [TOKENS] rows of the model's word table */
    external fun text(handle: Long, ids: IntArray, out: FloatArray)
    external fun close(handle: Long)
}
