package com.manello.piano.ui

import android.content.Context
import android.graphics.SurfaceTexture
import android.opengl.EGL14
import android.opengl.EGLConfig
import android.opengl.EGLContext
import android.opengl.EGLDisplay
import android.opengl.EGLSurface
import android.opengl.GLES20
import android.os.Handler
import android.os.HandlerThread
import android.util.Log
import android.view.TextureView
import com.manello.core.Hand
import com.manello.core.HandModel
import java.util.concurrent.atomic.AtomicReference

/** One drawn moment of both hands. */
class HandsFrame(
    /** Left edge of the picture on the keyboard and pixels per millimetre, along the keys and into them. */
    val left: Float,
    val scaleX: Float,
    val scaleY: Float,
    /** Pixels from the top of the picture to the front edge of the keys. */
    val front: Float,
    val hands: List<Shape>,
) {
    /** [bones] and [tips] come from the hand poser. [tips] adds a 1 where a finger holds a key. */
    class Shape(val hand: Hand, val bones: FloatArray, val tips: FloatArray, val glow: FloatArray)
}

/** Draws the 3D hands on a see-through layer above the keys, on a thread of its own. */
class HandsView(context: Context) : TextureView(context), TextureView.SurfaceTextureListener {
    private val latest = AtomicReference<HandsFrame>()
    private var thread: HandlerThread? = null
    private var handler: Handler? = null
    private var painter: Painter? = null
    private val redraw = Runnable { latest.get()?.let { painter?.draw(it) } }

    init {
        isOpaque = false
        surfaceTextureListener = this
    }

    fun show(frame: HandsFrame) {
        latest.set(frame)
        handler?.let {
            it.removeCallbacks(redraw)
            it.post(redraw)
        }
    }

    override fun onSurfaceTextureAvailable(surface: SurfaceTexture, width: Int, height: Int) {
        val t = HandlerThread("hands").apply { start() }
        thread = t
        handler = Handler(t.looper).apply {
            post {
                try {
                    painter = Painter(context, surface, width, height)
                    Log.i("Manello", "Drawing hands with ${GLES20.glGetString(GLES20.GL_RENDERER)}")
                    redraw.run()
                } catch (e: RuntimeException) {
                    // Without a working graphics driver the notes and keys still show every finger.
                    Log.w("Manello", "Could not draw the hands", e)
                }
            }
        }
    }

    override fun onSurfaceTextureSizeChanged(surface: SurfaceTexture, width: Int, height: Int) {
        handler?.post {
            painter?.resize(width, height)
            redraw.run()
        }
    }

    override fun onSurfaceTextureDestroyed(surface: SurfaceTexture): Boolean {
        handler?.post {
            painter?.close()
            painter = null
            surface.release()
        }
        thread?.quitSafely()
        handler = null
        thread = null
        return false
    }

    override fun onSurfaceTextureUpdated(surface: SurfaceTexture) = Unit
}

/** OpenGL ES 2, which every phone has. Lives on the drawing thread. */
private class Painter(context: Context, surface: SurfaceTexture, private var width: Int, private var height: Int) {
    private val display: EGLDisplay = EGL14.eglGetDisplay(EGL14.EGL_DEFAULT_DISPLAY)
    private val glContext: EGLContext
    private val window: EGLSurface
    private val program: Int
    private val buffers = IntArray(3)
    private val places = HashMap<String, Int>()
    private val model = HandModel.shared

    init {
        val version = IntArray(2)
        check(EGL14.eglInitialize(display, version, 0, version, 1)) { "No EGL" }
        val config = choose(4) ?: choose(0) ?: error("No EGL config")
        glContext = EGL14.eglCreateContext(display, config, EGL14.EGL_NO_CONTEXT, intArrayOf(EGL14.EGL_CONTEXT_CLIENT_VERSION, 2, EGL14.EGL_NONE), 0)
        window = EGL14.eglCreateWindowSurface(display, config, surface, intArrayOf(EGL14.EGL_NONE), 0)
        check(EGL14.eglMakeCurrent(display, window, window, glContext)) { "EGL error ${EGL14.eglGetError()}" }

        fun source(name: String) = context.assets.open("hands/$name").bufferedReader().use { it.readText() }
        program = link(compile(GLES20.GL_VERTEX_SHADER, source("hand.vert")), compile(GLES20.GL_FRAGMENT_SHADER, source("hand.frag")))
        GLES20.glUseProgram(program)
        GLES20.glGenBuffers(3, buffers, 0)
        GLES20.glBindBuffer(GLES20.GL_ARRAY_BUFFER, buffers[0])
        GLES20.glBufferData(GLES20.GL_ARRAY_BUFFER, model.vertices.capacity(), model.vertices.duplicate(), GLES20.GL_STATIC_DRAW)
        attribute("position", 3, GLES20.GL_FLOAT, false, HandModel.STRIDE, 0)
        attribute("normalNail", 4, GLES20.GL_BYTE, true, HandModel.STRIDE, 12)
        attribute("bone", 4, GLES20.GL_UNSIGNED_BYTE, false, HandModel.STRIDE, 16)
        attribute("weight", 4, GLES20.GL_UNSIGNED_BYTE, true, HandModel.STRIDE, 20)
        GLES20.glBindBuffer(GLES20.GL_ARRAY_BUFFER, buffers[1])
        GLES20.glBufferData(GLES20.GL_ARRAY_BUFFER, model.openness.capacity(), model.openness.duplicate(), GLES20.GL_STATIC_DRAW)
        attribute("openness", 1, GLES20.GL_UNSIGNED_BYTE, true, 1, 0)
        GLES20.glBindBuffer(GLES20.GL_ELEMENT_ARRAY_BUFFER, buffers[2])
        GLES20.glBufferData(GLES20.GL_ELEMENT_ARRAY_BUFFER, model.indices.capacity(), model.indices.duplicate(), GLES20.GL_STATIC_DRAW)
        GLES20.glEnable(GLES20.GL_BLEND)
        GLES20.glBlendFunc(GLES20.GL_ONE, GLES20.GL_ONE_MINUS_SRC_ALPHA)
        GLES20.glEnable(GLES20.GL_DEPTH_TEST)
        GLES20.glDepthFunc(GLES20.GL_LESS)
    }

    private fun choose(samples: Int): EGLConfig? {
        val wanted = intArrayOf(
            EGL14.EGL_RED_SIZE, 8, EGL14.EGL_GREEN_SIZE, 8, EGL14.EGL_BLUE_SIZE, 8, EGL14.EGL_ALPHA_SIZE, 8, EGL14.EGL_DEPTH_SIZE, 16,
            EGL14.EGL_RENDERABLE_TYPE, EGL14.EGL_OPENGL_ES2_BIT, EGL14.EGL_SAMPLES, samples, EGL14.EGL_NONE,
        )
        val found = arrayOfNulls<EGLConfig>(1)
        val count = IntArray(1)
        EGL14.eglChooseConfig(display, wanted, 0, found, 0, 1, count, 0)
        return if (count[0] > 0) found[0] else null
    }

    private fun compile(type: Int, source: String): Int {
        val id = GLES20.glCreateShader(type)
        GLES20.glShaderSource(id, source)
        GLES20.glCompileShader(id)
        val ok = IntArray(1)
        GLES20.glGetShaderiv(id, GLES20.GL_COMPILE_STATUS, ok, 0)
        check(ok[0] != 0) { GLES20.glGetShaderInfoLog(id) }
        return id
    }

    private fun link(vararg shaders: Int): Int {
        val id = GLES20.glCreateProgram()
        for (s in shaders) GLES20.glAttachShader(id, s)
        GLES20.glLinkProgram(id)
        val ok = IntArray(1)
        GLES20.glGetProgramiv(id, GLES20.GL_LINK_STATUS, ok, 0)
        check(ok[0] != 0) { GLES20.glGetProgramInfoLog(id) }
        return id
    }

    private fun attribute(name: String, size: Int, type: Int, normalized: Boolean, stride: Int, offset: Int) {
        val at = GLES20.glGetAttribLocation(program, name)
        GLES20.glEnableVertexAttribArray(at)
        GLES20.glVertexAttribPointer(at, size, type, normalized, stride, offset)
    }

    private fun uniform(name: String) = places.getOrPut(name) { GLES20.glGetUniformLocation(program, name) }

    fun resize(width: Int, height: Int) {
        this.width = width
        this.height = height
    }

    fun draw(frame: HandsFrame) {
        GLES20.glViewport(0, 0, width, height)
        GLES20.glDepthMask(true)
        GLES20.glClearColor(0f, 0f, 0f, 0f)
        GLES20.glClear(GLES20.GL_COLOR_BUFFER_BIT or GLES20.GL_DEPTH_BUFFER_BIT)
        val sx = frame.scaleX
        val sy = frame.scaleY
        val bottom = -(height - frame.front) / sy
        GLES20.glUniform4f(uniform("view"), frame.left, bottom, 2 * sx / width, 2 * sy / height)
        // Keys drawn shorter than they are look tilted away, and then height shows as well.
        val tilt = Math.sqrt(maxOf(0f, sx * sx - sy * sy).toDouble()).toFloat() / sy
        GLES20.glUniform1f(uniform("lift"), tilt + 0.1f)
        // Real forearms fade out towards the player, at the edge of the picture.
        val end = maxOf(bottom, -165f)
        GLES20.glUniform2f(uniform("fade"), end + 50f, end)
        GLES20.glUniform1f(uniform("strength"), 1f)
        for (hand in frame.hands) {
            val right = hand.hand == Hand.RIGHT
            GLES20.glUniform1f(uniform("mirror"), if (right) 1f else -1f)
            GLES20.glUniform4fv(uniform("bones"), HandModel.BONES * 3, hand.bones, 0)
            GLES20.glUniform4fv(uniform("lights"), 5, hand.tips, 0)
            GLES20.glUniform3fv(uniform("glow"), 1, hand.glow, 0)
            GLES20.glFrontFace(if (right) GLES20.GL_CCW else GLES20.GL_CW)
            GLES20.glDisable(GLES20.GL_CULL_FACE)
            pass(mode = 2f, outline = 0f, shadow = 1f)
            GLES20.glEnable(GLES20.GL_CULL_FACE)
            GLES20.glCullFace(GLES20.GL_FRONT)
            pass(mode = 1f, outline = 1.6f / sx.coerceIn(0.8f, 3f), shadow = 0f)
            GLES20.glCullFace(GLES20.GL_BACK)
            pass(mode = 0f, outline = 0f, shadow = 0f)
        }
        EGL14.eglSwapBuffers(display, window)
    }

    private fun pass(mode: Float, outline: Float, shadow: Float) {
        GLES20.glUniform1f(uniform("mode"), mode)
        GLES20.glUniform1f(uniform("outline"), outline)
        GLES20.glUniform1f(uniform("shadow"), shadow)
        GLES20.glDrawElements(GLES20.GL_TRIANGLES, model.indexCount, GLES20.GL_UNSIGNED_SHORT, 0)
    }

    fun close() {
        EGL14.eglMakeCurrent(display, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_CONTEXT)
        EGL14.eglDestroySurface(display, window)
        EGL14.eglDestroyContext(display, glContext)
    }
}
