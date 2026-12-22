package com.sm.ganjeh.core

import android.graphics.Bitmap
import android.graphics.SurfaceTexture
import android.opengl.EGL14
import android.opengl.EGLConfig
import android.opengl.GLES11Ext
import android.opengl.GLES20
import android.view.Surface
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.concurrent.Semaphore
import java.util.concurrent.TimeUnit

/**
 * A small screen that nobody sees: the decoder draws on its [surface] as it does in the player, and the picture comes back as a bitmap of
 * [w] x [h]. The graphics chip turns every kind of film into plain colours, also those (10 bits) whose raw picture an app cannot read.
 * Everything on one thread; [close] it.
 */
internal class Projector(filmW: Int, filmH: Int, private val w: Int, private val h: Int) : AutoCloseable {
    private val display = EGL14.eglGetDisplay(EGL14.EGL_DEFAULT_DISPLAY)
    private var context = EGL14.EGL_NO_CONTEXT
    private var target = EGL14.EGL_NO_SURFACE
    private var texture: SurfaceTexture? = null
    private var program = 0
    private val came = Semaphore(0)
    val surface: Surface

    init {
        try {
            val v = IntArray(2)
            check(EGL14.eglInitialize(display, v, 0, v, 1)) { "egl" }
            val conf = arrayOfNulls<EGLConfig>(1)
            val want = intArrayOf(
                EGL14.EGL_RED_SIZE, 8, EGL14.EGL_GREEN_SIZE, 8, EGL14.EGL_BLUE_SIZE, 8, EGL14.EGL_ALPHA_SIZE, 8,
                EGL14.EGL_RENDERABLE_TYPE, EGL14.EGL_OPENGL_ES2_BIT, EGL14.EGL_SURFACE_TYPE, EGL14.EGL_PBUFFER_BIT, EGL14.EGL_NONE,
            )
            check(EGL14.eglChooseConfig(display, want, 0, conf, 0, 1, v, 0) && v[0] > 0) { "egl config" }
            context = EGL14.eglCreateContext(display, conf[0], EGL14.EGL_NO_CONTEXT, intArrayOf(EGL14.EGL_CONTEXT_CLIENT_VERSION, 2, EGL14.EGL_NONE), 0)
            target = EGL14.eglCreatePbufferSurface(display, conf[0], intArrayOf(EGL14.EGL_WIDTH, w, EGL14.EGL_HEIGHT, h, EGL14.EGL_NONE), 0)
            check(EGL14.eglMakeCurrent(display, target, target, context)) { "egl context ${EGL14.eglGetError()}" }
            program = GLES20.glCreateProgram()
            for ((kind, text) in listOf(GLES20.GL_VERTEX_SHADER to VERTEX, GLES20.GL_FRAGMENT_SHADER to FRAGMENT)) {
                val s = GLES20.glCreateShader(kind)
                GLES20.glShaderSource(s, text)
                GLES20.glCompileShader(s)
                GLES20.glAttachShader(program, s)
            }
            GLES20.glLinkProgram(program)
            GLES20.glGetProgramiv(program, GLES20.GL_LINK_STATUS, v, 0)
            check(v[0] == GLES20.GL_TRUE) { "shader " + GLES20.glGetProgramInfoLog(program) }
            GLES20.glGenTextures(1, v, 0)
            GLES20.glBindTexture(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, v[0])
            for (p in intArrayOf(GLES20.GL_TEXTURE_MIN_FILTER, GLES20.GL_TEXTURE_MAG_FILTER)) GLES20.glTexParameteri(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, p, GLES20.GL_LINEAR)
            for (p in intArrayOf(GLES20.GL_TEXTURE_WRAP_S, GLES20.GL_TEXTURE_WRAP_T)) GLES20.glTexParameteri(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, p, GLES20.GL_CLAMP_TO_EDGE)
            val t = SurfaceTexture(v[0]).also { texture = it }
            t.setDefaultBufferSize(filmW, filmH)
            // this thread waits for the picture, so the word that it is there must come on another one
            t.setOnFrameAvailableListener({ came.release() }, Core.main)
            surface = Surface(t)
        } catch (e: Exception) { free(); throw e }
    }

    /** The picture that was drawn last, null when none comes. */
    fun take(): Bitmap? {
        if (!came.tryAcquire(1500, TimeUnit.MILLISECONDS)) return null
        val t = texture ?: return null
        t.updateTexImage()
        val m = FloatArray(16)
        t.getTransformMatrix(m)
        GLES20.glViewport(0, 0, w, h)
        GLES20.glUseProgram(program)
        GLES20.glUniformMatrix4fv(GLES20.glGetUniformLocation(program, "m"), 1, false, m, 0)
        val at = GLES20.glGetAttribLocation(program, "at")
        GLES20.glEnableVertexAttribArray(at)
        GLES20.glVertexAttribPointer(at, 2, GLES20.GL_FLOAT, false, 0, CORNERS)
        GLES20.glDrawArrays(GLES20.GL_TRIANGLE_STRIP, 0, 4)
        val px = ByteBuffer.allocateDirect(w * h * 4).order(ByteOrder.nativeOrder())
        GLES20.glReadPixels(0, 0, w, h, GLES20.GL_RGBA, GLES20.GL_UNSIGNED_BYTE, px)
        if (GLES20.glGetError() != GLES20.GL_NO_ERROR) return null
        return Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888).also { it.copyPixelsFromBuffer(px) }
    }

    private fun free() {
        texture?.release()
        if (display != EGL14.EGL_NO_DISPLAY) {
            EGL14.eglMakeCurrent(display, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_CONTEXT)
            if (target != EGL14.EGL_NO_SURFACE) EGL14.eglDestroySurface(display, target)
            if (context != EGL14.EGL_NO_CONTEXT) EGL14.eglDestroyContext(display, context)
        }
        EGL14.eglReleaseThread()
    }

    override fun close() { surface.release(); free() }

    private companion object {
        /** Upside down, because the chip hands out its lowest line first. */
        const val VERTEX = "attribute vec2 at; uniform mat4 m; varying vec2 v; void main() { gl_Position = vec4(at.x * 2. - 1., 1. - at.y * 2., 0., 1.); v = (m * vec4(at, 0., 1.)).xy; }"
        const val FRAGMENT = "#extension GL_OES_EGL_image_external : require\nprecision mediump float; varying vec2 v; uniform samplerExternalOES film; void main() { gl_FragColor = vec4(texture2D(film, v).rgb, 1.); }"
        val CORNERS: java.nio.FloatBuffer = ByteBuffer.allocateDirect(32).order(ByteOrder.nativeOrder()).asFloatBuffer().apply { put(floatArrayOf(0f, 0f, 1f, 0f, 0f, 1f, 1f, 1f)); position(0) }
    }
}
