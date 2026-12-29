package com.manello.core

import kotlin.math.exp
import kotlin.math.pow

/** The room around the piano: eight paths between its walls that feed each other. */
internal class Hall(private val sampleRate: Int) {
    private val scale = sampleRate / 44_100.0
    private val lines = Array(8) { FloatArray((LENGTHS[it] * scale).toInt() + 1) }
    private val places = IntArray(8)
    private val dampers = FloatArray(8)
    private val keep = FloatArray(8) { 10.0.pow(-3.0 * lines[it].size / sampleRate / SECONDS).toFloat() }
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
                dampers[k] += (sound - dampers[k]) * (1 - DARK)
                val x = dampers[k] * keep[k]
                answers[k] = x
                sum += x
            }
            sum *= 0.25f
            for (k in 0..7) {
                lines[k][places[k]] = (if (k and 1 == 0) a else b) * 0.35f + answers[k] - sum + QUIET
                if (++places[k] == lines[k].size) places[k] = 0
            }
            out[i * 2] += (answers[0] - answers[2] + answers[4] - answers[6] + answers[1] * 0.4f) * WET
            out[i * 2 + 1] += (answers[1] - answers[3] + answers[5] - answers[7] + answers[0] * 0.4f) * WET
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
        /** A small room that answers softly and briefly. The piano itself is what counts. */
        const val WET = 0.05f
        const val SECONDS = 1.1
        const val DARK = 0.375f
        val LENGTHS = intArrayOf(1423, 1627, 1949, 2203, 2467, 2843, 3221, 3547)
        val SMEARS = intArrayOf(223, 367, 241, 389)
        const val QUIET = 1e-20f
    }
}
