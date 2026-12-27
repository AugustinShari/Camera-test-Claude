package org.temoin.capture

import android.graphics.SurfaceTexture
import android.opengl.EGL14
import android.opengl.EGLExt
import android.opengl.GLES11Ext
import android.opengl.GLES20
import android.os.Handler
import android.os.HandlerThread
import android.util.Size
import android.view.Surface
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.Locale
import java.util.concurrent.Semaphore
import java.util.concurrent.TimeUnit

/**
 * Reçoit des images sur [input] et les redessine, réduites à [size], sur [target]. À créer, utiliser et fermer sur le
 * même fil. Écrit ici plutôt que pris dans une bibliothèque : celles qui le font (Media3, CameraX) tiennent aussi le
 * reste de la chaîne, et ouvrent un décodeur et un encodeur neufs à chaque morceau.
 */
internal class GlCopy(target: Surface, private val size: Size) : AutoCloseable {
    private val display = EGL14.eglGetDisplay(EGL14.EGL_DEFAULT_DISPLAY)
    private var context = EGL14.EGL_NO_CONTEXT
    private var window = EGL14.EGL_NO_SURFACE
    private var texture: SurfaceTexture? = null
    private var program = 0
    private val matrix = FloatArray(16)
    /** Gardé jusqu'au bout : la carte graphique le relit à chaque image, et Android ne le retient pas pour elle. */
    private val corners = ByteBuffer.allocateDirect(CORNERS.size * 4).order(ByteOrder.nativeOrder()).asFloatBuffer()
    private val arrived = Semaphore(0)
    private val arrivals = HandlerThread("petite image, arrivée").apply { start() }

    /** Temps passé à attendre l'image décodée, à la dessiner, et à la donner à l'encodeur. */
    private val spentNs = LongArray(3)

    /** Où le décodeur dépose ses images. */
    lateinit var input: Surface
        private set

    init {
        try {
            open(target)
            program = program()
            val name = IntArray(1).also { GLES20.glGenTextures(1, it, 0) }[0]
            GLES20.glBindTexture(EXTERNAL, name)
            for (side in listOf(GLES20.GL_TEXTURE_MIN_FILTER, GLES20.GL_TEXTURE_MAG_FILTER)) {
                GLES20.glTexParameteri(EXTERNAL, side, GLES20.GL_LINEAR)
            }
            for (side in listOf(GLES20.GL_TEXTURE_WRAP_S, GLES20.GL_TEXTURE_WRAP_T)) {
                GLES20.glTexParameteri(EXTERNAL, side, GLES20.GL_CLAMP_TO_EDGE)
            }
            val t = SurfaceTexture(name)
            t.setOnFrameAvailableListener({ arrived.release() }, Handler(arrivals.looper))
            texture = t
            input = Surface(t)
            prepare()
        } catch (e: Exception) {
            close()
            throw e
        }
    }

    private fun open(target: Surface) {
        val version = IntArray(2)
        check(EGL14.eglInitialize(display, version, 0, version, 1)) { "EGL ${EGL14.eglGetError()}" }
        val wanted = intArrayOf(
            EGL14.EGL_RED_SIZE, 8, EGL14.EGL_GREEN_SIZE, 8, EGL14.EGL_BLUE_SIZE, 8,
            EGL14.EGL_RENDERABLE_TYPE, EGL14.EGL_OPENGL_ES2_BIT, EGLExt.EGL_RECORDABLE_ANDROID, 1, EGL14.EGL_NONE,
        )
        val configs = arrayOfNulls<android.opengl.EGLConfig>(1)
        val found = IntArray(1)
        EGL14.eglChooseConfig(display, wanted, 0, configs, 0, 1, found, 0)
        val config = checkNotNull(configs[0]) { "aucun réglage EGL" }
        val second = intArrayOf(EGL14.EGL_CONTEXT_CLIENT_VERSION, 2, EGL14.EGL_NONE)
        context = EGL14.eglCreateContext(display, config, EGL14.EGL_NO_CONTEXT, second, 0)
        window = EGL14.eglCreateWindowSurface(display, config, target, intArrayOf(EGL14.EGL_NONE), 0)
        check(EGL14.eglMakeCurrent(display, window, window, context)) { "EGL ${EGL14.eglGetError()}" }
    }

    private fun program(): Int {
        val p = GLES20.glCreateProgram()
        for ((kind, text) in listOf(GLES20.GL_VERTEX_SHADER to VERTEX, GLES20.GL_FRAGMENT_SHADER to FRAGMENT)) {
            val s = GLES20.glCreateShader(kind)
            GLES20.glShaderSource(s, text)
            GLES20.glCompileShader(s)
            GLES20.glAttachShader(p, s)
        }
        GLES20.glLinkProgram(p)
        val done = IntArray(1).also { GLES20.glGetProgramiv(p, GLES20.GL_LINK_STATUS, it, 0) }[0]
        check(done == GLES20.GL_TRUE) { "dessin refusé : ${GLES20.glGetProgramInfoLog(p)}" }
        return p
    }

    private fun prepare() {
        corners.put(CORNERS).position(0)
        GLES20.glUseProgram(program)
        GLES20.glViewport(0, 0, size.width, size.height)
        val at = GLES20.glGetAttribLocation(program, "corner")
        GLES20.glEnableVertexAttribArray(at)
        GLES20.glVertexAttribPointer(at, 2, GLES20.GL_FLOAT, false, 0, corners)
        val quarter = GLES20.glGetUniformLocation(program, "quarter")
        GLES20.glUniform2f(quarter, 0.25f / size.width, 0.25f / size.height)
    }

    /** Juste avant de rendre une image à [input] : une arrivée en retard ne compte pas pour celle-ci. */
    fun expect() { arrived.drainPermits() }

    /** Redessine l'image qui arrive, à l'heure [ptsUs]. */
    fun copy(ptsUs: Long) {
        val start = System.nanoTime()
        // Une image qui n'arrive pas en bloque d'autres, sans que rien ne le dise : mieux vaut s'arrêter là.
        check(arrived.tryAcquire(ARRIVAL_MS, TimeUnit.MILLISECONDS)) { "image décodée jamais arrivée" }
        val there = System.nanoTime()
        val t = checkNotNull(texture)
        t.updateTexImage()
        t.getTransformMatrix(matrix)
        GLES20.glUniformMatrix4fv(GLES20.glGetUniformLocation(program, "turn"), 1, false, matrix, 0)
        GLES20.glDrawArrays(GLES20.GL_TRIANGLE_STRIP, 0, 4)
        EGLExt.eglPresentationTimeANDROID(display, window, ptsUs * 1000)
        val drawn = System.nanoTime()
        check(EGL14.eglSwapBuffers(display, window)) { "EGL ${EGL14.eglGetError()}" }
        spentNs[0] += there - start
        spentNs[1] += drawn - there
        spentNs[2] += System.nanoTime() - drawn
    }

    /** Durée moyenne de chaque étape sur [images] images, pour le diagnostic. */
    fun pace(images: Int) = spentNs.joinToString(" + ", postfix = " ms (arrivée, dessin, remise)") {
        "%.1f".format(Locale.ROOT, it / 1e6 / maxOf(1, images))
    }

    override fun close() {
        if (::input.isInitialized) input.release()
        texture?.release()
        EGL14.eglMakeCurrent(display, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_CONTEXT)
        if (window != EGL14.EGL_NO_SURFACE) EGL14.eglDestroySurface(display, window)
        if (context != EGL14.EGL_NO_CONTEXT) EGL14.eglDestroyContext(display, context)
        EGL14.eglReleaseThread()
        EGL14.eglTerminate(display) // compté par Android : l'écran de l'application garde le sien
        arrivals.quitSafely()
    }

    private companion object {
        const val EXTERNAL = GLES11Ext.GL_TEXTURE_EXTERNAL_OES
        const val ARRIVAL_MS = 3_000L
        val CORNERS = floatArrayOf(0f, 0f, 1f, 0f, 0f, 1f, 1f, 1f)

        const val VERTEX = """
            uniform mat4 turn;
            attribute vec2 corner;
            varying vec2 at;
            void main() {
                gl_Position = vec4(corner * 2.0 - 1.0, 0.0, 1.0);
                at = (turn * vec4(corner, 0.0, 1.0)).xy;
            }"""

        /** Quatre points par point dessiné : en n'en prenant qu'un, les détails fins clignoteraient. */
        const val FRAGMENT = """
            #extension GL_OES_EGL_image_external : require
            precision highp float;
            uniform samplerExternalOES film;
            uniform vec2 quarter;
            varying vec2 at;
            void main() {
                vec2 other = vec2(quarter.x, -quarter.y);
                gl_FragColor = 0.25 * (texture2D(film, at + quarter) + texture2D(film, at - quarter)
                    + texture2D(film, at + other) + texture2D(film, at - other));
            }"""
    }
}
