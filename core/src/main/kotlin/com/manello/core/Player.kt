package com.manello.core

import java.util.concurrent.ConcurrentLinkedQueue

/** One recorded piano note. */
class Sample(val pitch: Int, val rate: Int, val data: ShortArray)

/**
 * Plays a song through piano samples. [render] runs on the audio thread and owns the position,
 * so what is drawn always matches what is heard. Everything else may be called from any thread.
 */
class Player(samples: List<Sample>, val sampleRate: Int) {
    private class Voice(val pitch: Int, val data: ShortArray, val step: Double, val gain: Float, val key: Int, val isSoft: Boolean) {
        var at = 0.0
        var level = 1f
        var releasing = false

        /** The key is up, and how far the dampers are from the string decides how long it rings on. */
        var isUp = false

        /** What the last sample let through when the left pedal makes the sound darker. */
        var dark = 0f
    }

    private class Event(val time: Double, val index: Int, val on: Boolean)

    private class Loaded(val notes: List<PlayedNote>, val events: List<Event>, val duration: Double, val beats: List<Pair<Double, Boolean>> = emptyList())

    private val byPitch: Array<Sample?> = Array(128) { p -> samples.minByOrNull { Math.abs(it.pitch - p) } }
    private val voices = ArrayList<Voice>()
    private val commands = ConcurrentLinkedQueue<() -> Unit>()
    private val fade = Math.exp(-1.0 / (sampleRate * 0.12)).toFloat()
    private var loaded = Loaded(emptyList(), emptyList(), 0.0)
    private var next = 0

    /** How much of the sound of keys that are up stays after each sample: less when the dampers touch, all with the pedal down. */
    private var ringing = fade
    private var isSoft = false
    private var isCatching = false

    /** Touched keys that are down, and those that the middle pedal holds. */
    private val down = HashSet<Int>()
    private val caught = HashSet<Int>()

    private var instrument: ((pitch: Int, velocity: Int) -> Unit)? = null
    private val sent = HashMap<Int, Int>()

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

    /** Clicks on the beats of the song while it plays. */
    @Volatile var isCounting = false

    /** Seconds since the last of those clicks, and whether it began a bar. */
    private var clickAge = 1.0
    private var isFirst = false

    /**
     * While one of the [pedals] is down, keys that come up ring on, as on a real piano. The [beats]
     * are for counting along, with true on the first of every bar.
     */
    fun load(notes: List<PlayedNote>, pedals: List<ClosedFloatingPointRange<Double>> = emptyList(), beats: List<Pair<Double, Boolean>> = emptyList()) = commands.add {
        val events = notes.flatMapIndexed { i, n -> listOf(Event(n.note.soundStart, i, true), Event(ringsUntil(n.note.soundEnd, pedals), i, false)) }
            .sortedWith(compareBy({ it.time }, { it.on }))
        loaded = Loaded(notes, events, notes.maxOfOrNull { it.note.soundEnd } ?: 0.0, beats)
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

    /** For keys touched on the screen or on a connected piano. [isSilent] when that piano makes the sound itself. */
    fun press(pitch: Int, velocity: Int = 90, isSilent: Boolean = false) = commands.add {
        down += pitch
        if (!isSilent) start(pitch, velocity, TOUCH - pitch, isSoft)
    }

    fun lift(pitch: Int) = commands.add {
        down -= pitch
        if (pitch !in caught) up(pitch)
    }

    private fun up(pitch: Int) {
        for (v in voices) if (v.key == TOUCH - pitch) v.isUp = true
    }

    /** From now on [other] gets the notes of the song instead of the samples, so that a connected piano plays them itself. Velocity 0 lets go. */
    fun playOn(other: ((pitch: Int, velocity: Int) -> Unit)?) = commands.add {
        silence()
        instrument = other
    }

    /** A pedal of a connected piano moved. [depth] goes from 0 to 1. It changes touched keys, not the song. */
    fun pedal(pedal: Pedal, depth: Float) = commands.add {
        when (pedal) {
            Pedal.SUSTAIN -> ringing = if (depth >= 0.7f) 1f else {
                // Half down, the dampers only brush the strings.
                val lifted = ((depth - 0.2f) / 0.5f).coerceIn(0f, 1f)
                Math.exp(-1.0 / (sampleRate * 0.12 * Math.pow(30.0, lifted.toDouble()))).toFloat()
            }
            Pedal.SOSTENUTO -> if (depth >= 0.5f != isCatching) {
                isCatching = !isCatching
                if (isCatching) caught += down else {
                    for (pitch in caught) if (pitch !in down) up(pitch)
                    caught.clear()
                }
            }
            Pedal.SOFT -> isSoft = depth >= 0.5f
        }
    }

    private fun ringsUntil(end: Double, pedals: List<ClosedFloatingPointRange<Double>>): Double {
        val i = pedals.binarySearchBy(end) { it.start }.let { if (it >= 0) it else -it - 2 }
        val pedal = pedals.getOrNull(i) ?: return end
        return maxOf(end, pedal.endInclusive)
    }

    private fun jump(second: Double) {
        position = second
        val i = loaded.events.binarySearchBy(second) { it.time }
        next = if (i >= 0) i else -i - 1
        while (next > 0 && loaded.events[next - 1].time >= second) next--
    }

    private fun silence() {
        for (v in voices) v.releasing = true
        for (pitch in sent.values) instrument?.invoke(pitch, 0)
        sent.clear()
    }

    private fun start(pitch: Int, velocity: Int, key: Int, isSoft: Boolean = false) {
        val s = byPitch[pitch.coerceIn(0, 127)] ?: return
        for (v in voices) if (v.pitch == pitch) v.releasing = true
        // The faintest string goes first when there are too many.
        if (voices.size >= MAX_VOICES) voices.minByOrNull { it.gain * it.level * maxOf(0.05, 1 - it.at / it.data.size).toFloat() }?.let(voices::remove)
        val step = Math.pow(2.0, (pitch - s.pitch) / 12.0) * s.rate / sampleRate
        val loudness = (velocity / 127f).let { it * it * 0.75f + 0.08f } * if (isSoft) 0.62f else 1f
        voices += Voice(pitch, s.data, step, loudness, key, isSoft)
    }

    private fun release(key: Int) {
        for (v in voices) if (v.key == key) v.releasing = true
        val pitch = sent.remove(key) ?: return
        // Another hand may have struck the same key again.
        if (pitch !in sent.values) instrument?.invoke(pitch, 0)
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
                if (isCounting) count(out, done, chunk, perFrame)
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

    private fun count(out: FloatArray, from: Int, count: Int, perFrame: Double) {
        val beats = loaded.beats
        var next = beats.binarySearchBy(position) { it.first }.let { if (it >= 0) it else -it - 1 }
        for (i in 0 until count) {
            if (next < beats.size && beats[next].first < position + (i + 1) * perFrame) {
                clickAge = 0.0
                isFirst = beats[next++].second
            }
            if (clickAge < 0.05) out[from + i] += tap(clickAge, isFirst)
            clickAge += 1.0 / sampleRate
        }
    }

    /** A short wooden tap, higher on the first beat of a bar. */
    private fun tap(age: Double, isFirst: Boolean) = (Math.sin(2 * Math.PI * (if (isFirst) 1760.0 else 1175.0) * age) * Math.exp(-age * 90) * 0.28).toFloat()

    private fun click(out: FloatArray) {
        val wanted = metronome
        if (wanted != ticking) {
            ticking = wanted
            tickAt = 0.0
            tick = 0
        }
        val (every, bar) = wanted ?: return
        for (i in out.indices) {
            if (tickAt < 0.05) out[i] += tap(tickAt, tick % bar == 0)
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
                n.hand != null && n.hand in muted -> Unit
                instrument != null -> {
                    if (n.note.pitch in sent.values) instrument?.invoke(n.note.pitch, 0)
                    sent[e.index] = n.note.pitch
                    instrument?.invoke(n.note.pitch, n.note.velocity)
                }
                else -> start(n.note.pitch, n.note.velocity, e.index)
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
                var sound = a + (v.data[whole + 1] - a) * part
                if (v.isSoft) {
                    v.dark += (sound - v.dark) * SOFTENED
                    sound = v.dark
                }
                out[i] += sound * (v.gain * v.level * SCALE)
                v.at += v.step
                if (v.releasing) v.level *= fade else if (v.isUp) v.level *= ringing
            }
            if (v.level < 0.001f) it.remove()
        }
    }

    private companion object {
        const val MAX_VOICES = 96
        const val TOUCH = -1000

        /** How much of the treble the left pedal lets through. */
        const val SOFTENED = 0.22f
        const val SCALE = 0.9f / 32768f
        // Keeps the curve continuous where the soft clip begins.
        const val SOFT_CLIP = 0.8f / 0.6640368f
    }
}
