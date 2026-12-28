package com.manello.core

import java.util.concurrent.ConcurrentLinkedQueue

/** One recorded piano note. */
class Sample(val pitch: Int, val rate: Int, val data: ShortArray)

/**
 * Plays a song through piano samples. [render] runs on the audio thread and owns the position,
 * so what is drawn always matches what is heard. Everything else may be called from any thread.
 */
class Player(samples: List<Sample>, val sampleRate: Int) {
    private class Voice(val pitch: Int, val data: ShortArray, val step: Double, val gain: Float, val key: Int) {
        var at = 0.0
        var level = 1f
        var releasing = false
    }

    private class Event(val time: Double, val index: Int, val on: Boolean)

    private class Loaded(val notes: List<PlayedNote>, val events: List<Event>, val duration: Double)

    private val byPitch: Array<Sample?> = Array(128) { p -> samples.minByOrNull { Math.abs(it.pitch - p) } }
    private val voices = ArrayList<Voice>()
    private val commands = ConcurrentLinkedQueue<() -> Unit>()
    private val fade = Math.exp(-1.0 / (sampleRate * 0.12)).toFloat()
    private var loaded = Loaded(emptyList(), emptyList(), 0.0)
    private var next = 0
    private var pedal = false
    private val sustained = HashSet<Int>()

    @Volatile var position = 0.0
        private set

    @Volatile var isPlaying = false
        private set

    /** 1.0 is the written speed. */
    @Volatile var speed = 1.0

    @Volatile var muted: Set<Hand> = emptySet()

    /** 1.0 is as loud as recorded. Changes glide, so that nothing cracks. */
    @Volatile var volume = 1f
    private var gain = 1f

    /** Seconds between clicks of the metronome and clicks in a bar, or null. */
    @Volatile var metronome: Pair<Double, Int>? = null
    private var ticking: Pair<Double, Int>? = null
    private var tickAt = 0.0
    private var tick = 0

    /** Seconds to repeat between, or null. */
    @Volatile var loop: ClosedFloatingPointRange<Double>? = null

    val duration get() = loaded.duration

    fun load(notes: List<PlayedNote>) = commands.add {
        val events = notes.flatMapIndexed { i, n -> listOf(Event(n.note.start, i, true), Event(n.note.end, i, false)) }
            .sortedWith(compareBy({ it.time }, { it.on }))
        loaded = Loaded(notes, events, notes.maxOfOrNull { it.note.end } ?: 0.0)
        isPlaying = false
        silence()
        jump(0.0)
    }

    fun play() = commands.add {
        if (position >= loaded.duration) jump(0.0)
        isPlaying = true
    }

    fun pause() = commands.add {
        isPlaying = false
        silence()
    }

    fun seek(second: Double) = commands.add {
        silence()
        jump(second.coerceIn(0.0, loaded.duration))
    }

    /** For keys touched on screen. */
    fun press(pitch: Int, velocity: Int = 90) = commands.add {
        sustained -= TOUCH - pitch
        start(pitch, velocity, TOUCH - pitch)
    }

    fun lift(pitch: Int) = commands.add { if (pedal) sustained += TOUCH - pitch else release(TOUCH - pitch) }

    /** The right pedal of a connected piano. It holds touched keys until it comes up. */
    fun pedal(down: Boolean) = commands.add {
        pedal = down
        if (!down) {
            for (key in sustained) release(key)
            sustained.clear()
        }
    }

    private fun jump(second: Double) {
        position = second
        val i = loaded.events.binarySearchBy(second) { it.time }
        next = if (i >= 0) i else -i - 1
        while (next > 0 && loaded.events[next - 1].time >= second) next--
    }

    private fun silence() {
        for (v in voices) v.releasing = true
    }

    private fun start(pitch: Int, velocity: Int, key: Int) {
        val s = byPitch[pitch.coerceIn(0, 127)] ?: return
        for (v in voices) if (v.pitch == pitch) v.releasing = true
        if (voices.size >= MAX_VOICES) voices.removeAt(0)
        val step = Math.pow(2.0, (pitch - s.pitch) / 12.0) * s.rate / sampleRate
        val loudness = (velocity / 127f).let { it * it * 0.75f + 0.08f }
        voices += Voice(pitch, s.data, step, loudness, key)
    }

    private fun release(key: Int) {
        for (v in voices) if (v.key == key) v.releasing = true
    }

    /** Fills [out] with mono samples between -1 and 1. */
    fun render(out: FloatArray) {
        while (true) (commands.poll() ?: break)()
        out.fill(0f)
        var done = 0
        while (done < out.size) {
            var chunk = out.size - done
            if (isPlaying) {
                fireDueEvents()
                val perFrame = speed / sampleRate
                val end = loop?.endInclusive?.coerceAtMost(loaded.duration) ?: loaded.duration
                if (position >= end) {
                    val again = loop
                    if (again != null && again.start < end) {
                        silence()
                        jump(again.start)
                        continue
                    }
                    isPlaying = false
                    position = loaded.duration
                    continue
                }
                val target = minOf(end, loaded.events.getOrNull(next)?.time ?: end)
                val frames = Math.ceil((target - position) / perFrame).toInt().coerceAtLeast(1)
                chunk = minOf(chunk, frames)
                mix(out, done, chunk)
                position += chunk * perFrame
            } else {
                mix(out, done, chunk)
            }
            done += chunk
        }
        val glide = 1 - Math.exp(-1.0 / (sampleRate * 0.08)).toFloat()
        for (i in out.indices) {
            gain += (volume - gain) * glide
            out[i] *= gain
        }
        click(out)
        for (i in out.indices) {
            val x = out[i]
            out[i] = if (x > 0.8f || x < -0.8f) Math.tanh(x.toDouble()).toFloat().let { it * SOFT_CLIP } else x
        }
    }

    /** A short wooden tap, higher on the first beat of a bar. */
    private fun click(out: FloatArray) {
        val wanted = metronome
        if (wanted != ticking) {
            ticking = wanted
            tickAt = 0.0
            tick = 0
        }
        val (every, bar) = wanted ?: return
        for (i in out.indices) {
            if (tickAt < 0.05) {
                val pitch = if (tick % bar == 0) 1760.0 else 1175.0
                out[i] += (Math.sin(2 * Math.PI * pitch * tickAt) * Math.exp(-tickAt * 90) * 0.28).toFloat()
            }
            tickAt += 1.0 / sampleRate
            if (tickAt >= every) {
                tickAt -= every
                tick++
            }
        }
    }

    private fun fireDueEvents() {
        while (next < loaded.events.size && loaded.events[next].time <= position + 1e-9) {
            val e = loaded.events[next++]
            val n = loaded.notes[e.index]
            when {
                !e.on -> release(e.index)
                n.hand == null || n.hand !in muted -> start(n.note.pitch, n.note.velocity, e.index)
            }
        }
    }

    private fun mix(out: FloatArray, from: Int, count: Int) {
        val it = voices.iterator()
        while (it.hasNext()) {
            val v = it.next()
            val last = v.data.size - 2
            for (i in from until from + count) {
                val whole = v.at.toInt()
                if (whole >= last) {
                    v.level = 0f
                    break
                }
                val part = (v.at - whole).toFloat()
                val a = v.data[whole]
                out[i] += (a + (v.data[whole + 1] - a) * part) * (v.gain * v.level * SCALE)
                v.at += v.step
                if (v.releasing) v.level *= fade
            }
            if (v.level < 0.001f) it.remove()
        }
    }

    private companion object {
        const val MAX_VOICES = 64
        const val TOUCH = -1000
        const val SCALE = 0.9f / 32768f
        // Keeps the curve continuous where the soft clip begins.
        const val SOFT_CLIP = 0.8f / 0.6640368f
    }
}
