package com.manello.core

import kotlin.math.exp
import kotlin.math.pow

/** How the piano sounds. Every one is the same Steinway, heard in another room or voiced in another way. */
enum class PianoSound(
    val title: String, val about: String,
    /** How loud the room answers, for how many seconds, and how dark that answer is from 0 to 1. */
    internal val room: Float, internal val seconds: Double, internal val dark: Float,
    /** How strong the high tones are against the recording. */
    internal val treble: Float,
    /** How much the open strings sing along. Without any, the recordings sound just as they are. */
    internal val singing: Float,
    internal val gain: Float = 1f,
) {
    NATURAL("Natural", "Clean and clear, just the piano", 0.05f, 1.1, 0.5f, 1.0f, 0f),
    CONCERT("Concert hall", "A Steinway on a big stage", 0.30f, 2.3, 0.45f, 1.0f, 1f),
    WARM("Warm", "Round and singing, for Chopin at night", 0.24f, 1.8, 0.7f, 0.62f, 1.2f, 1.06f),
    BRILLIANT("Brilliant", "Clear and sparkling, for Liszt", 0.22f, 1.9, 0.25f, 1.6f, 1f, 0.95f),
    STUDIO("Studio", "Close and dry, every finger is heard", 0.08f, 0.7, 0.4f, 1.1f, 0.7f),
    FELT("Felt", "Soft and hushed, as with a cloth on the strings", 0.18f, 1.2, 0.75f, 0.24f, 0.9f, 1.15f),
}

/** The room around the piano: eight paths between its walls that feed each other. */
internal class Hall(private val sampleRate: Int, sound: PianoSound) {
    private val scale = sampleRate / 44_100.0
    private val lines = Array(8) { FloatArray((LENGTHS[it] * scale).toInt() + 1) }
    private val places = IntArray(8)
    private val dampers = FloatArray(8)
    private val keep = FloatArray(8) { 10.0.pow(-3.0 * lines[it].size / sampleRate / sound.seconds).toFloat() }
    private val dull = sound.dark * 0.75f
    private val wet = sound.room
    private val early = FloatArray((0.024 * sampleRate).toInt().coerceAtLeast(1) * 2)
    private var earlyAt = 0

    /** Smear a click into many small ones, so that no echo stands out. */
    private val smears = Array(4) { FloatArray((SMEARS[it] * scale).toInt() + 1) }
    private val smearAt = IntArray(4)
    private val answers = FloatArray(8)
    private var rest = 0
    private val split = 1 - exp(-2 * Math.PI * 140 / sampleRate).toFloat()
    private var lowLeft = 0f
    private var lowRight = 0f

    /** Adds the answer of the room to [count] stereo frames. */
    fun add(out: FloatArray, from: Int, count: Int) {
        // An empty room needs no work.
        var loudest = 0f
        for (i in from * 2 until (from + count) * 2) loudest = maxOf(loudest, Math.abs(out[i]))
        if (loudest > 1e-5f) rest = (sampleRate * 5) else if (rest <= 0) return
        rest -= count
        for (i in from until from + count) {
            val left = early[earlyAt]
            val right = early[earlyAt + 1]
            // The lowest tones stay out of the room. There they would only be mud.
            lowLeft += (out[i * 2] - lowLeft) * split
            lowRight += (out[i * 2 + 1] - lowRight) * split
            early[earlyAt] = out[i * 2] - lowLeft
            early[earlyAt + 1] = out[i * 2 + 1] - lowRight
            earlyAt = (earlyAt + 2) % early.size
            val a = smear(1, smear(0, left))
            val b = smear(3, smear(2, right))
            var sum = 0f
            for (k in 0..7) {
                val sound = lines[k][places[k]]
                dampers[k] += (sound - dampers[k]) * (1 - dull)
                val x = dampers[k] * keep[k]
                answers[k] = x
                sum += x
            }
            sum *= 0.25f
            for (k in 0..7) {
                lines[k][places[k]] = (if (k and 1 == 0) a else b) * 0.35f + answers[k] - sum + QUIET
                if (++places[k] == lines[k].size) places[k] = 0
            }
            out[i * 2] += (answers[0] - answers[2] + answers[4] - answers[6] + answers[1] * 0.4f) * wet
            out[i * 2 + 1] += (answers[1] - answers[3] + answers[5] - answers[7] + answers[0] * 0.4f) * wet
        }
    }

    private fun smear(i: Int, x: Float): Float {
        val line = smears[i]
        val old = line[smearAt[i]]
        val y = old - x * 0.62f
        line[smearAt[i]] = x + y * 0.62f
        if (++smearAt[i] == line.size) smearAt[i] = 0
        return y
    }

    private companion object {
        val LENGTHS = intArrayOf(1423, 1627, 1949, 2203, 2467, 2843, 3221, 3547)
        val SMEARS = intArrayOf(223, 367, 241, 389)
        const val QUIET = 1e-20f
    }
}

/**
 * The strings that no finger struck. With their dampers up they start to sing when others sound: all of them
 * while the right pedal is down, or only those of the keys that are held.
 */
internal class OpenStrings(private val sampleRate: Int, private val strength: Float) {
    private class Wire(rate: Int, val pitch: Int) {
        private val length = rate / (440 * 2.0.pow((pitch - 69) / 12.0))
        val line = FloatArray(maxOf(2, (length - 0.25).toInt()) + 1)
        val part = (length - 0.25 - (line.size - 1)).toFloat().coerceIn(0f, 1f) * 0.9f + 0.05f
        val open = 10.0.pow(-3.0 * line.size / rate / (4.5 - (pitch - 28) * 0.05)).toFloat()
        val shut = 10.0.pow(-3.0 * line.size / rate / 0.16).toFloat()
        val left = 0.75f - 0.5f * (pitch - 28) / 44f
        var at = 0
        var last = 0f
        var loud = 0f
    }

    private val wires = (28..72).map { Wire(sampleRate, it) }
    private val smooth = 1 - exp(-1.0 / (sampleRate * 0.03)).toFloat()
    private var send = 0f
    private var floor = 0f

    fun add(out: FloatArray, from: Int, count: Int, depth: Float, isHeld: (Int) -> Boolean) {
        val start = send
        val floorBefore = floor
        for (w in wires) {
            val lifted = if (isHeld(w.pitch)) 1f else depth
            if (lifted < 0.02f && w.loud < 1e-5f) continue
            val back = w.shut + (w.open - w.shut) * lifted
            val take = (1 - w.open) * strength * 0.12f * lifted
            val line = w.line
            var loud = 0f
            send = start
            floor = floorBefore
            for (i in from until from + count) {
                val both = (out[i * 2] + out[i * 2 + 1]) * 0.5f
                // Only what lasts moves other strings, not the knock of the hammer.
                floor += (both - floor) * 0.02f
                send += (both - floor - send) * 0.5f
                val now = line[w.at]
                val sound = now + (w.last - now) * w.part
                w.last = now
                line[w.at] = sound * back + send * take + 1e-20f
                if (++w.at == line.size) w.at = 0
                sums[i * 2] += sound * w.left
                sums[i * 2 + 1] += sound * (1 - w.left)
                loud = maxOf(loud, Math.abs(sound))
            }
            w.loud = loud
        }
        for (i in from * 2 until (from + count) * 2) {
            out[i] += sums[i]
            sums[i] = 0f
        }
    }

    private var sums = FloatArray(0)

    fun fit(size: Int) {
        if (sums.size < size) sums = FloatArray(size)
    }
}
