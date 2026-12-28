package com.manello.piano

import android.os.Handler
import android.os.Looper
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableDoubleStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.manello.core.Camera
import com.manello.core.HandPose
import com.manello.core.HandSize
import com.manello.core.Keyboard
import com.manello.core.LiveHands
import com.manello.piano.ui.Held
import com.manello.piano.ui.Trail
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.ThreadPoolExecutor
import java.util.concurrent.TimeUnit

/** What the player does right now: keys, fingers, and the hands that go with them. */
class LivePiano(size: HandSize, private val onKey: (Trail) -> Unit = {}, private val onLift: () -> Unit = {}) {
    private val brain = LiveHands(size)

    /**
     * Choosing a finger takes a moment on a slow phone, and drawing must not wait for it.
     * A key can still come up after [close], when the app is left with the hands on the piano. That is ignored.
     */
    private val thinker = ThreadPoolExecutor(1, 1, 0, TimeUnit.SECONDS, LinkedBlockingQueue(), { Thread(it, "fingers").apply { isDaemon = true } }, ThreadPoolExecutor.DiscardPolicy())
    private val main = Handler(Looper.getMainLooper())
    private val began = System.nanoTime()

    var time by mutableDoubleStateOf(0.0)
        private set
    var held by mutableStateOf<Map<Int, Held>>(emptyMap())
        private set
    var trails by mutableStateOf<List<Trail>>(emptyList())
        private set

    private var centre = Keyboard.x(60)
    private var width = 0.0

    /** Seconds on the clock that every key is timed with. */
    fun clock() = (System.nanoTime() - began) / 1e9

    /**
     * Everything here is called on the main thread, which may be a little late. [nano] is the
     * [System.nanoTime] at which the key really moved.
     */
    fun press(pitch: Int, velocity: Int, nano: Long = System.nanoTime()) {
        val at = (nano - began) / 1e9
        thinker.execute {
            val n = brain.press(pitch, velocity, at)
            val down = brain.held()
            main.post {
                held = down.associate { it.note.pitch to Held(it.hand, it.finger) }
                val trail = Trail(pitch, n?.hand, n?.finger ?: 0, at, null, velocity)
                trails = trails.filter { it.to.let { end -> end == null || end > at - 4 } } + trail
                onKey(trail)
            }
        }
    }

    fun lift(pitch: Int, nano: Long = System.nanoTime()) {
        val at = (nano - began) / 1e9
        thinker.execute {
            brain.lift(pitch, at)
            main.post {
                held = held - pitch
                trails.lastOrNull { it.pitch == pitch && it.to == null }?.to = at
                onLift()
            }
        }
    }

    fun hands(): List<HandPose> = brain.poses(time)

    fun onFrame() {
        val now = clock()
        val step = (now - time).coerceIn(0.0, 0.1)
        time = now
        val recent = trails.filter { it.to.let { end -> end == null || end > now - 3 } }.map { Keyboard.x(it.pitch) }
        if (recent.isEmpty()) return
        val follow = 1 - Math.exp(-step * 2.5)
        centre += ((recent.min() + recent.max()) / 2 - centre) * follow
        width += (recent.max() - recent.min() + 12 * Keyboard.WHITE_WIDTH - width) * follow
    }

    /** Glides to where the player is. */
    fun window(smallest: Double): Pair<Double, Double> {
        time // Read so that the picture moves with the clock.
        val w = maxOf(smallest, width).coerceAtMost(Camera.FULL)
        return (centre - w / 2).coerceIn(0.0, Camera.FULL - w) to w
    }

    fun close() = thinker.shutdown()
}
