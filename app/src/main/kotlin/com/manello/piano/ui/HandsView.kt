package com.manello.piano.ui

import android.content.Context
import android.content.res.AssetManager
import android.graphics.SurfaceTexture
import android.opengl.EGL14
import android.opengl.EGLConfig
import android.opengl.EGLContext
import android.opengl.EGLDisplay
import android.opengl.EGLExt
import android.opengl.EGLSurface
import android.opengl.GLES20
import android.os.Handler
import android.os.HandlerThread
import android.os.SystemClock
import android.util.Log
import android.view.TextureView
import com.manello.core.Finish
import com.manello.core.Hand
import com.manello.core.HandLook
import com.manello.core.HandModel
import com.manello.core.HandStyle
import java.util.concurrent.atomic.AtomicReference

/** One drawn moment of both hands. */
class HandsFrame(
    val look: HandLook,
    /** Left edge of the picture on the keyboard and pixels per millimetre, along the keys and into them. */
    val left: Float,
    val scaleX: Float,
    val scaleY: Float,
    /** Pixels from the top of the picture to the front edge of the keys. */
    val front: Float,
    /** What is drawn later lies on top. */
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
    private val redraw: Runnable = Runnable {
        val frame = latest.get() ?: return@Runnable
        painter?.draw(frame, SystemClock.uptimeMillis() % 3_600_000 / 1000f)
        // Stars twinkle also while the song waits.
        if (frame.look.finish.isAlive) handler?.let {
            it.removeCallbacks(again)
            it.postDelayed(again, 33)
        }
    }
    private val again = Runnable { redraw.run() }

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

/** A window with OpenGL ES 2, which every phone has. Lives on the drawing thread. */
private class Painter(context: Context, surface: SurfaceTexture, private var width: Int, private var height: Int) {
    private val screen = GlScreen(surface, 4)
    private val hands = HandsPainter(context.assets)

    fun resize(width: Int, height: Int) {
        this.width = width
        this.height = height
    }

    fun draw(frame: HandsFrame, time: Float) {
        GLES20.glViewport(0, 0, width, height)
        GLES20.glClearColor(0f, 0f, 0f, 0f)
        GLES20.glClear(GLES20.GL_COLOR_BUFFER_BIT)
        hands.draw(frame, width, height, time)
        screen.show()
    }

    fun close() = screen.close()
}

/** Connects OpenGL to something to draw on: a [SurfaceTexture] or a Surface. */
internal class GlScreen(surface: Any, samples: Int, private val isForVideo: Boolean = false) {
    private val display: EGLDisplay = EGL14.eglGetDisplay(EGL14.EGL_DEFAULT_DISPLAY)
    private val glContext: EGLContext
    private val window: EGLSurface

    init {
        val version = IntArray(2)
        check(EGL14.eglInitialize(display, version, 0, version, 1)) { "No EGL" }
        val config = choose(samples) ?: choose(0) ?: error("No EGL config")
        glContext = EGL14.eglCreateContext(display, config, EGL14.EGL_NO_CONTEXT, intArrayOf(EGL14.EGL_CONTEXT_CLIENT_VERSION, 2, EGL14.EGL_NONE), 0)
        window = EGL14.eglCreateWindowSurface(display, config, surface, intArrayOf(EGL14.EGL_NONE), 0)
        check(EGL14.eglMakeCurrent(display, window, window, glContext)) { "EGL error ${EGL14.eglGetError()}" }
    }

    private fun choose(samples: Int): EGLConfig? {
        val wanted = intArrayOf(
            EGL14.EGL_RED_SIZE, 8, EGL14.EGL_GREEN_SIZE, 8, EGL14.EGL_BLUE_SIZE, 8, EGL14.EGL_ALPHA_SIZE, if (isForVideo) 0 else 8, EGL14.EGL_DEPTH_SIZE, 16,
            EGL14.EGL_RENDERABLE_TYPE, EGL14.EGL_OPENGL_ES2_BIT, EGL14.EGL_SAMPLES, samples,
            if (isForVideo) EGLExt.EGL_RECORDABLE_ANDROID else EGL14.EGL_NONE, EGL14.EGL_TRUE, EGL14.EGL_NONE,
        )
        val found = arrayOfNulls<EGLConfig>(1)
        val count = IntArray(1)
        EGL14.eglChooseConfig(display, wanted, 0, found, 0, 1, count, 0)
        return if (count[0] > 0) found[0] else null
    }

    /** Sends what was drawn off. A video wants to know when it is, in nanoseconds. */
    fun show(at: Long? = null) {
        if (at != null) EGLExt.eglPresentationTimeANDROID(display, window, at)
        EGL14.eglSwapBuffers(display, window)
    }

    fun close() {
        EGL14.eglMakeCurrent(display, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_CONTEXT)
        EGL14.eglDestroySurface(display, window)
        EGL14.eglDestroyContext(display, glContext)
    }
}

/** A linked pair of shaders. */
internal class GlProgram(vertex: String, fragment: String) {
    val id: Int = GLES20.glCreateProgram()
    private val places = HashMap<String, Int>()

    init {
        GLES20.glAttachShader(id, compile(GLES20.GL_VERTEX_SHADER, vertex))
        GLES20.glAttachShader(id, compile(GLES20.GL_FRAGMENT_SHADER, fragment))
        GLES20.glLinkProgram(id)
        val ok = IntArray(1)
        GLES20.glGetProgramiv(id, GLES20.GL_LINK_STATUS, ok, 0)
        check(ok[0] != 0) { GLES20.glGetProgramInfoLog(id) }
    }

    private fun compile(type: Int, source: String): Int {
        val shader = GLES20.glCreateShader(type)
        GLES20.glShaderSource(shader, source)
        GLES20.glCompileShader(shader)
        val ok = IntArray(1)
        GLES20.glGetShaderiv(shader, GLES20.GL_COMPILE_STATUS, ok, 0)
        check(ok[0] != 0) { GLES20.glGetShaderInfoLog(shader) }
        return shader
    }

    fun uniform(name: String) = places.getOrPut(name) { GLES20.glGetUniformLocation(id, name) }

    fun attribute(name: String, size: Int, type: Int, normalized: Boolean, stride: Int, offset: Int) {
        val at = GLES20.glGetAttribLocation(id, name)
        // The driver may have found that an attribute makes no difference.
        if (at < 0) return
        GLES20.glEnableVertexAttribArray(at)
        GLES20.glVertexAttribPointer(at, size, type, normalized, stride, offset)
    }
}

/** Draws hands into whatever is current. The target needs a depth buffer. */
internal class HandsPainter(assets: AssetManager) {
    private val program = assets.run {
        fun source(name: String) = open("hands/$name").bufferedReader().use { it.readText() }
        GlProgram(source("hand.vert"), source("hand.frag"))
    }

    private class Loaded(val model: HandModel, val buffers: IntArray)

    private val loaded = HashMap<HandStyle, Loaded>()

    private fun load(style: HandStyle) = loaded.getOrPut(style) {
        val model = HandModel.of(style)
        val buffers = IntArray(3)
        GLES20.glGenBuffers(3, buffers, 0)
        GLES20.glBindBuffer(GLES20.GL_ARRAY_BUFFER, buffers[0])
        GLES20.glBufferData(GLES20.GL_ARRAY_BUFFER, model.vertices.capacity(), model.vertices.duplicate(), GLES20.GL_STATIC_DRAW)
        GLES20.glBindBuffer(GLES20.GL_ARRAY_BUFFER, buffers[1])
        GLES20.glBufferData(GLES20.GL_ARRAY_BUFFER, model.openness.capacity(), model.openness.duplicate(), GLES20.GL_STATIC_DRAW)
        GLES20.glBindBuffer(GLES20.GL_ELEMENT_ARRAY_BUFFER, buffers[2])
        GLES20.glBufferData(GLES20.GL_ELEMENT_ARRAY_BUFFER, model.indices.capacity(), model.indices.duplicate(), GLES20.GL_STATIC_DRAW)
        Loaded(model, buffers)
    }

    private fun bind(hand: Loaded) {
        GLES20.glBindBuffer(GLES20.GL_ARRAY_BUFFER, hand.buffers[0])
        program.attribute("position", 3, GLES20.GL_FLOAT, false, HandModel.STRIDE, 0)
        program.attribute("normalPart", 4, GLES20.GL_BYTE, true, HandModel.STRIDE, 12)
        program.attribute("bone", 4, GLES20.GL_UNSIGNED_BYTE, false, HandModel.STRIDE, 16)
        program.attribute("weight", 4, GLES20.GL_UNSIGNED_BYTE, true, HandModel.STRIDE, 20)
        GLES20.glBindBuffer(GLES20.GL_ARRAY_BUFFER, hand.buffers[1])
        program.attribute("openness", 1, GLES20.GL_UNSIGNED_BYTE, true, 1, 0)
        GLES20.glBindBuffer(GLES20.GL_ELEMENT_ARRAY_BUFFER, hand.buffers[2])
    }

    fun draw(frame: HandsFrame, width: Int, height: Int, time: Float) {
        GLES20.glUseProgram(program.id)
        val style = load(frame.look.style)
        bind(style)
        GLES20.glEnable(GLES20.GL_BLEND)
        GLES20.glBlendFunc(GLES20.GL_ONE, GLES20.GL_ONE_MINUS_SRC_ALPHA)
        GLES20.glEnable(GLES20.GL_DEPTH_TEST)
        GLES20.glDepthFunc(GLES20.GL_LESS)
        GLES20.glDepthMask(true)
        val u = program::uniform
        GLES20.glUniform3fv(u("tint"), 6, frame.look.tints(), 0)
        GLES20.glUniform3fv(u("ink"), 1, frame.look.ink(), 0)
        GLES20.glUniform4fv(u("finish"), 1, frame.look.surface(), 0)
        GLES20.glUniform1f(u("effect"), frame.look.effect)
        GLES20.glUniform1f(u("time"), time)
        GLES20.glUniform4fv(u("joints"), 9, style.model.folds, 0)
        GLES20.glUniform1f(u("folds"), if (frame.look.style.hasFolds) 1f else 0f)
        val sx = frame.scaleX
        val sy = frame.scaleY
        val bottom = -(height - frame.front) / sy
        GLES20.glUniform4f(u("view"), frame.left, bottom, 2 * sx / width, 2 * sy / height)
        // Keys drawn shorter than they are look tilted away, and then height shows as well.
        val tilt = Math.sqrt(maxOf(0f, sx * sx - sy * sy).toDouble()).toFloat() / sy
        GLES20.glUniform1f(u("lift"), tilt + 0.1f)
        // Real forearms fade out towards the player, at the edge of the picture.
        val end = maxOf(bottom, -185f)
        GLES20.glUniform2f(u("fade"), end + 26f, end)
        GLES20.glUniform1f(u("strength"), 1f)
        for (hand in frame.hands) {
            // The second hand lies on the first one as a whole. No finger ever cuts through the other hand.
            GLES20.glClear(GLES20.GL_DEPTH_BUFFER_BIT)
            val right = hand.hand == Hand.RIGHT
            GLES20.glUniform1f(u("mirror"), if (right) 1f else -1f)
            GLES20.glUniform4fv(u("bones"), HandModel.BONES * 3, hand.bones, 0)
            GLES20.glUniform4fv(u("lights"), 5, hand.tips, 0)
            GLES20.glUniform3fv(u("glow"), 1, hand.glow, 0)
            GLES20.glFrontFace(if (right) GLES20.GL_CCW else GLES20.GL_CW)
            GLES20.glDisable(GLES20.GL_CULL_FACE)
            // Three shadows, each a little smaller, make one with a soft edge.
            pass(style, mode = 2f, outline = 2.6f, shadow = 1f)
            pass(style, mode = 2f, outline = 1.1f, shadow = 2f)
            pass(style, mode = 2f, outline = -0.4f, shadow = 3f)
            GLES20.glEnable(GLES20.GL_CULL_FACE)
            GLES20.glCullFace(GLES20.GL_BACK)
            pass(style, mode = 0f, outline = 0f, shadow = 0f)
            // The ink comes last and only fills what is still open, so that it never shows through glass.
            GLES20.glCullFace(GLES20.GL_FRONT)
            pass(style, mode = 1f, outline = (if (frame.look.finish == Finish.NATURAL) 1.15f else 1.6f) / sx.coerceIn(0.8f, 3f), shadow = 0f)
        }
        GLES20.glDisable(GLES20.GL_CULL_FACE)
        GLES20.glDisable(GLES20.GL_DEPTH_TEST)
    }

    private fun pass(hand: Loaded, mode: Float, outline: Float, shadow: Float) {
        GLES20.glUniform1f(program.uniform("mode"), mode)
        GLES20.glUniform1f(program.uniform("outline"), outline)
        GLES20.glUniform1f(program.uniform("shadow"), shadow)
        GLES20.glDrawElements(GLES20.GL_TRIANGLES, hand.model.indexCount, GLES20.GL_UNSIGNED_SHORT, 0)
    }
}
