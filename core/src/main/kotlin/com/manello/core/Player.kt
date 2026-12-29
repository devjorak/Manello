package com.manello.core

import java.nio.ShortBuffer
import java.util.concurrent.ConcurrentLinkedQueue

/** One recorded piano note, with one channel or with left and right by turns. The same note can come in several [layer]s from soft to loud. */
class Sample(val pitch: Int, val rate: Int, val data: ShortBuffer, val channels: Int, val layer: Int = 0) {
    constructor(pitch: Int, rate: Int, data: ShortArray) : this(pitch, rate, ShortBuffer.wrap(data), 1)

    val frames = data.capacity() / channels
}

/**
 * Plays a song through piano samples. [render] runs on the audio thread and owns the position,
 * so what is drawn always matches what is heard. Everything else may be called from any thread.
 */
class Player(samples: List<Sample>, val sampleRate: Int) {
    private class Voice(val pitch: Int, val sample: Sample, val step: Double, val gain: Float, val key: Int, val fade: Float, val treble: Float) {
        val data: ShortBuffer = sample.data.duplicate()
        var at = 0.0
        var level = 1f
        var releasing = false

        /** Without the pedal no other strings sing along, and a tone is thinner. */
        var bloom = 1f

        /** The key is up, and how far the dampers are from the string decides how long it rings on. */
        var isUp = false

        /** The low part of the sound on both sides, to change how strong the high part is. */
        var lowLeft = 0f
        var lowRight = 0f
    }

    private class Event(val time: Double, val index: Int, val on: Boolean)

    private class Loaded(val notes: List<PlayedNote>, val events: List<Event>, val duration: Double, val beats: List<Pair<Double, Boolean>> = emptyList(), val pedals: List<ClosedFloatingPointRange<Double>> = emptyList())

    /** The recordings of the nearest note for every key, from soft to loud. */
    private var byPitch = table(samples)

    /** Changes to other recordings. Strings that sound already keep their own. */
    fun use(samples: List<Sample>) {
        val table = table(samples)
        commands.add { byPitch = table }
    }

    private fun table(samples: List<Sample>): Array<List<Sample>> = Array(128) { p ->
        val nearest = samples.minOfOrNull { Math.abs(it.pitch - p) }
        samples.filter { Math.abs(it.pitch - p) == nearest }.sortedBy { it.layer }.distinctBy { it.layer }
    }
    private var tape = ShortArray(0)
    private val voices = ArrayList<Voice>()
    private val commands = ConcurrentLinkedQueue<() -> Unit>()
    private val fade = Math.exp(-1.0 / (sampleRate * 0.12)).toFloat()

    /** Splits low from high tones at about 2 kHz. */
    private val splitAt = 1 - Math.exp(-2 * Math.PI * 2000 / sampleRate).toFloat()
    private var loaded = Loaded(emptyList(), emptyList(), 0.0)
    private var next = 0

    /** How much of the sound of keys that are up stays after each sample: less when the dampers touch, all with the pedal down. */
    private var ringing = fade
    private var isSoft = false
    private var isCatching = false

    /** Touched keys that are down, and those that the middle pedal holds. */
    private val down = HashSet<Int>()
    private val caught = HashSet<Int>()

    /** Which piano and room to hear. Null is the bare recording. */
    @Volatile var sound: PianoSound? = null
    private var voicing: PianoSound? = null
    private var hall: Hall? = null
    private var strings: OpenStrings? = null

    /** How far the right pedal of a connected piano is down. */
    private var foot = 0f
    private var envelope = 0f

    private var instrument: ((pitch: Int, velocity: Int) -> Unit)? = null
    private val sent = HashMap<Int, Int>()

    /** The pedal of that piano: how to move it, which stretch of the song it is down for, and from when. */
    private var otherFoot: ((isDown: Boolean) -> Unit)? = null
    private var footIn = -1
    private var footFrom = Double.NaN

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
        loaded = Loaded(notes, events(notes, pedals), notes.maxOfOrNull { it.note.soundEnd } ?: 0.0, beats, pedals)
        isPlaying = false
        silence()
        jump(0.0)
    }

    /** A piano that plays by itself has a pedal of its own, so its keys come up when the fingers do. */
    private fun events(notes: List<PlayedNote>, pedals: List<ClosedFloatingPointRange<Double>>) =
        notes.flatMapIndexed { i, n -> listOf(Event(n.note.soundStart, i, true), Event(if (instrument == null) ringsUntil(n.note.soundEnd, pedals) else n.note.soundEnd, i, false)) }
            .sortedWith(compareBy({ it.time }, { it.on }))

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

    /**
     * From now on [other] gets the notes of the song instead of the samples, so that a connected piano plays them itself,
     * as loud and as short as the hands do. Velocity 0 lets go. [foot] moves its right pedal.
     */
    fun playOn(other: ((pitch: Int, velocity: Int) -> Unit)?, foot: ((isDown: Boolean) -> Unit)? = null) = commands.add {
        silence()
        instrument = other
        otherFoot = foot
        loaded = loaded.run { Loaded(notes, events(notes, pedals), duration, beats, pedals) }
        jump(position)
    }

    /** A pedal of a connected piano moved. [depth] goes from 0 to 1. It changes touched keys, not the song. */
    fun pedal(pedal: Pedal, depth: Float) = commands.add {
        when (pedal) {
            Pedal.SUSTAIN -> {
                // Half down, the dampers only brush the strings.
                val lifted = ((depth - 0.2f) / 0.5f).coerceIn(0f, 1f)
                foot = lifted
                ringing = if (depth >= 0.7f) 1f else Math.exp(-1.0 / (sampleRate * 0.12 * Math.pow(30.0, lifted.toDouble()))).toFloat()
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
        liftFoot()
    }

    private fun liftFoot() {
        if (footIn >= 0 && footFrom.isNaN()) otherFoot?.invoke(false)
        footIn = -1
        footFrom = Double.NaN
    }

    /** Moves the pedal of the other piano. Between two harmonies it comes up for a moment, or they would blur. */
    private fun tread() {
        val move = otherFoot ?: return
        val i = pedalAt(position)
        if (i != footIn) {
            if (footIn >= 0 && footFrom.isNaN()) move(false)
            footFrom = if (footIn >= 0 && i >= 0) position + CHANGE * speed else position
            footIn = i
        }
        if (i >= 0 && !footFrom.isNaN() && position >= footFrom) {
            move(true)
            footFrom = Double.NaN
        }
    }

    private fun start(pitch: Int, velocity: Int, key: Int, isSoft: Boolean = false) {
        val layers = byPitch[pitch.coerceIn(0, 127)]
        if (layers.isEmpty()) return
        // Each recording covers a stretch of the keyboard's force. In it, the hammer gets brighter bit by bit.
        val place = velocity.coerceIn(1, 127) / 127f * layers.size
        val layer = place.toInt().coerceAtMost(layers.size - 1)
        val s = layers[layer]
        val voicing = voicing
        for (v in voices) if (v.pitch == pitch) v.releasing = true
        // The faintest string goes first when there are too many.
        if (voices.size >= MAX_VOICES) voices.minByOrNull { it.gain * it.level * maxOf(0.05, 1 - it.at / it.sample.frames).toFloat() }?.let(voices::remove)
        val step = Math.pow(2.0, (pitch - s.pitch) / 12.0) * s.rate / sampleRate
        val loudness = (velocity / 127f).let { it * it * 0.75f + 0.08f } * if (isSoft) 0.62f else 1f
        var treble = if (layers.size > 1) 0.72f + 0.6f * (place - layer) else 1f
        if (voicing != null) treble *= voicing.treble
        if (isSoft) treble *= SOFTENED
        // Long bass strings take longer to stop. The shortest ones have no damper at all.
        val fade = if (voicing == null) fade else {
            val seconds = if (pitch >= UNDAMPED) 0.9 else 0.17 - 0.11 * ((pitch - 21) / 68.0).coerceIn(0.0, 1.0)
            Math.exp(-1.0 / (sampleRate * seconds)).toFloat()
        }
        voices += Voice(pitch, s, step, loudness, key, fade, treble)
    }

    private fun release(key: Int) {
        for (v in voices) if (v.key == key) v.releasing = true
        val pitch = sent.remove(key) ?: return
        // Another hand may have struck the same key again.
        if (pitch !in sent.values) instrument?.invoke(pitch, 0)
    }

    /** Fills [out] with samples between -1 and 1, left and right by turns. */
    fun render(out: FloatArray) {
        val frames = out.size / 2
        val wanted = sound
        if (wanted != voicing) {
            voicing = wanted
            hall = wanted?.let { Hall(sampleRate, it) }
            strings = wanted?.takeIf { it.singing > 0 }?.let { OpenStrings(sampleRate, it.singing) }
        }
        strings?.fit(out.size)
        while (true) (commands.poll() ?: break)()
        out.fill(0f)
        var done = 0
        while (done < frames) {
            var chunk = frames - done
            if (isPlaying) {
                fireDueEvents()
                tread()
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
                    liftFoot()
                    continue
                }
                val target = minOf(end, loaded.events.getOrNull(next)?.time ?: end)
                chunk = minOf(chunk, Math.ceil((target - position) / perFrame).toInt().coerceAtLeast(1))
                mix(out, done, chunk)
                if (isCounting) count(out, done, chunk, perFrame)
                position += chunk * perFrame
            } else {
                mix(out, done, chunk)
            }
            done += chunk
        }
        hall?.add(out, 0, frames)
        val glide = 1 - Math.exp(-1.0 / (sampleRate * 0.08)).toFloat()
        val loud = volume * (voicing?.gain ?: 1f)
        for (i in 0 until frames) {
            gain += (loud - gain) * glide
            out[i * 2] *= gain
            out[i * 2 + 1] *= gain
        }
        if (voicing != null) level(out, frames)
        click(out)
        for (i in out.indices) {
            val x = out[i]
            out[i] = if (x > 0.8f || x < -0.8f) Math.tanh(x.toDouble()).toFloat().let { it * SOFT_CLIP } else x
        }
    }

    /** Holds back the loudest moments, like a sound engineer with a hand on the fader, so that big chords stay clean. */
    private fun level(out: FloatArray, frames: Int) {
        val rise = 1 - Math.exp(-1.0 / (sampleRate * 0.0015)).toFloat()
        val fall = 1 - Math.exp(-1.0 / (sampleRate * 0.22)).toFloat()
        for (i in 0 until frames) {
            val peak = maxOf(Math.abs(out[i * 2]), Math.abs(out[i * 2 + 1]))
            envelope += (peak - envelope) * if (peak > envelope) rise else fall
            if (envelope > LOUD) {
                val less = (LOUD + (envelope - LOUD) * 0.22f) / envelope
                out[i * 2] *= less
                out[i * 2 + 1] *= less
            }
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
            if (clickAge < 0.05) both(out, from + i, tap(clickAge, isFirst))
            clickAge += 1.0 / sampleRate
        }
    }

    private fun both(out: FloatArray, frame: Int, x: Float) {
        out[frame * 2] += x
        out[frame * 2 + 1] += x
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
        for (i in 0 until out.size / 2) {
            if (tickAt < 0.05) both(out, i, tap(tickAt, tick % bar == 0))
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

    /** Which pedal of the song is down at [second], or -1. */
    private fun pedalAt(second: Double): Int {
        val i = loaded.pedals.binarySearchBy(second) { it.start }.let { if (it >= 0) it else -it - 2 }
        return if (second <= (loaded.pedals.getOrNull(i) ?: return -1).endInclusive) i else -1
    }

    private fun isPedalled() = isPlaying && instrument == null && pedalAt(position) >= 0

    private fun mix(out: FloatArray, from: Int, count: Int) {
        val depth = if (isPedalled()) 1f else foot
        val thin = if (strings == null) 1f else THIN + (1 - THIN) * depth
        val settle = 1 - Math.exp(-count / (sampleRate * 0.9)).toFloat()
        val it = voices.iterator()
        while (it.hasNext()) {
            val v = it.next()
            v.bloom += (thin - v.bloom) * settle
            add(v, out, from, count)
            if (v.level < 0.0006f) it.remove()
        }
        val strings = strings ?: return
        strings.add(out, from, count, depth) { p -> voices.any { it.pitch == p && !it.releasing && !it.isUp } }
    }

    /** Adds one string. The curve between recorded points runs through four of them, which keeps high tones clean. */
    private fun add(v: Voice, out: FloatArray, from: Int, count: Int) {
        val channels = v.sample.channels
        val start = v.at.toInt()
        val frames = v.sample.frames
        // Only the piece needed now is read, at once. That is much quicker than asking for every point.
        val before = if (start > 0) 1 else 0
        val length = minOf(frames - start + before, (v.step * count).toInt() + 5)
        if (length < 4) {
            v.level = 0f
            return
        }
        if (tape.size < length * channels) tape = ShortArray(length * channels)
        v.data.position((start - before) * channels)
        v.data.get(tape, 0, length * channels)
        val tape = tape
        val right = channels - 1
        val gain = v.gain * v.bloom * if (voicing == null) SCALE else VOICED
        val going = if (v.releasing) v.fade else if (v.isUp) minOf(1f, if (ringing == fade) v.fade else maxOf(ringing, v.fade)) else 1f
        val split = splitAt
        for (i in from until from + count) {
            val whole = v.at.toInt() - start + before
            if (whole + 2 >= length) {
                v.level = 0f
                return
            }
            val t = (v.at - Math.floor(v.at)).toFloat()
            val now = whole * channels
            val last = if (whole > 0) now - channels else now
            val x = curve(tape[last], tape[now], tape[now + channels], tape[now + 2 * channels], t)
            val y = if (right == 0) x else curve(tape[last + 1], tape[now + 1], tape[now + channels + 1], tape[now + 2 * channels + 1], t)
            v.lowLeft += (x - v.lowLeft) * split
            v.lowRight += (y - v.lowRight) * split
            val much = gain * v.level
            out[i * 2] += (v.lowLeft + (x - v.lowLeft) * v.treble) * much
            out[i * 2 + 1] += (v.lowRight + (y - v.lowRight) * v.treble) * much
            v.at += v.step
            v.level *= going
        }
    }

    private fun curve(a: Short, b: Short, c: Short, d: Short, t: Float): Float {
        val p = b.toFloat()
        val slope = (c - a) * 0.5f
        val next = (d - b) * 0.5f
        val gap = c - p
        return p + t * (slope + t * ((3 * gap - 2 * slope - next) + t * (slope + next - 2 * gap)))
    }

    private companion object {
        const val MAX_VOICES = 96
        const val TOUCH = -1000

        /** How much of the treble the left pedal lets through. */
        const val SOFTENED = 0.3f
        const val SCALE = 0.9f / 32768f

        /** The same with several strings, a room and a leveller around it. */
        const val VOICED = 0.95f / 32768f
        const val LOUD = 0.5f

        /** Seconds the foot is up when it changes the pedal. */
        const val CHANGE = 0.06

        /** How much of a long tone is left when no other string sings along. */
        const val THIN = 0.55f

        /** Keys from here on up have no damper. */
        const val UNDAMPED = 90
        // Keeps the curve continuous where the soft clip begins.
        const val SOFT_CLIP = 0.8f / 0.6640368f
    }
}
