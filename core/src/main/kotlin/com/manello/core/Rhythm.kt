package com.manello.core

import kotlin.math.abs

/** Notes that squeeze [count] into the time of [normal], such as a triplet. Places are in quarter notes. */
class Tuplet(val beat: Double, val beats: Double, val count: Int, val normal: Int) {
    val end get() = beat + beats
}

/** A stretch of time as one note or rest can show it. [value] is 1 for a whole note, 2 for a half and so on. */
internal class Written(val beat: Double, val beats: Double, val value: Int, val dots: Int, val tuplet: Tuplet?)

/** Turns lengths into note values, the way a person would write them. */
internal class Rhythm(private val bar: Measure) {
    private val isCompound = bar.denominator >= 8 && bar.numerator % 3 == 0

    /** The beat that people count: a quarter note, or three eighths. */
    val beat = if (isCompound) 1.5 else 1.0

    /** Beats that eyes read as one, so that a note may not hide the place between them. */
    private val half = when {
        isCompound -> if (bar.numerator % 6 == 0) 3.0 else 1.5
        abs(bar.beats % 2) < TINY -> 2.0
        else -> 1.0
    }

    /** Finds where one voice leaves the plain halves and quarters. [spans] are its notes, from start to end. */
    fun tuplets(spans: List<Pair<Double, Double>>): List<Tuplet> {
        val out = ArrayList<Tuplet>()
        fun isPlain(at: Double) = abs(at * 32 - Math.round(at * 32)) < TOLERANCE * 32
        fun look(from: Double, length: Double) {
            val to = from + length
            val inside = spans.filter { it.second > from + TINY && it.first < to - TINY }
            val odd = inside.flatMap { listOf(it.first, it.second) }.filter { it > from + TINY && it < to - TINY && !isPlain(it - bar.origin) }
            if (odd.isEmpty()) return
            val parts = if (abs(length - 1.5) < TINY || abs(length - 3) < TINY && !isCompound) 3 else 2
            val cuts = (1 until parts).map { from + length * it / parts }
            // Three even notes over two beats, against quicker ones that only reach into the second.
            val isWide = odd.all { at -> ((at - from) / length * 3).let { abs(it - Math.round(it)) < 0.02 } }
            val crossed = cuts.any { c ->
                inside.any {
                    val ends = (if (isPlain(it.first - bar.origin)) 0 else 1) + if (isPlain(it.second - bar.origin)) 0 else 1
                    it.first < c - TOLERANCE && it.second > c + TOLERANCE && (ends == 2 || ends == 1 && isWide)
                }
            }
            // Thirds of a beat, though nothing sounds in its middle.
            val isTriplet = isWide && length <= 1 + TINY && parts == 2
            if (!crossed && !isTriplet && length > 0.26) {
                for (i in 0 until parts) look(from + length * i / parts, length / parts)
                return
            }
            val counts = intArrayOf(3, 5, 6, 7, 9, 10, 11, 12, 13, 14, 15, 17, 18, 19, 20, 21, 22, 23, 24, 25, 26, 27, 28, 30, 36, 40, 48)
            fun error(n: Int) = inside.flatMap { listOf(it.first, it.second) }.filter { it > from + TINY && it < to - TINY }
                .maxOf { abs((it - from) / length * n - Math.round((it - from) / length * n)) / n * length }
            val count = counts.firstOrNull { error(it) < TOLERANCE } ?: counts.minByOrNull { error(it) + it * 0.0005 }!!
            var normal = if (parts == 3) 3 else 2
            while (normal * 2 <= count) normal *= 2
            out += Tuplet(from, length, count, normal)
        }
        var at = bar.origin
        while (at < bar.beat + bar.beats - TINY) {
            val length = minOf(maxOf(half, beat), bar.beat + bar.beats - at)
            if (at + length > bar.beat + TINY) look(at, length)
            at += length
        }
        return out
    }

    /** Cuts the time between [from] and [to] into values that can be written, tied together if there are several. */
    fun cut(from: Double, to: Double, tuplets: List<Tuplet>, isRest: Boolean = false): List<Written> {
        val out = ArrayList<Written>()
        var at = from
        while (at < to - TINY) {
            val t = tuplets.firstOrNull { it.beat <= at + TINY && it.end > at + TINY }
            if (t == null) {
                val stop = minOf(to, tuplets.filter { it.beat > at }.minOfOrNull { it.beat } ?: to)
                plain(round(at - bar.origin), round(stop - bar.origin), isRest, isCompound) { a, b, value, dots -> out += Written(bar.origin + a, b - a, value, dots, null) }
                at = stop
            } else {
                val stop = minOf(to, t.end)
                val stretch = t.count.toDouble() / t.normal
                plain(round((at - t.beat) * stretch), round((stop - t.beat) * stretch), isRest, false) { a, b, value, dots ->
                    out += Written(t.beat + a / stretch, (b - a) / stretch, value, dots, t)
                }
                at = stop
            }
        }
        return out
    }

    private fun round(x: Double) = Math.round(x * 64) / 64.0

    private fun plain(from: Double, to: Double, isRest: Boolean, inThrees: Boolean, add: (Double, Double, Int, Int) -> Unit) {
        val length = to - from
        if (length < 1 / 64.0) return
        val fits = valueOf(length)
        if (fits != null && isAllowed(from, length, fits.second, isRest, inThrees)) return add(from, to, fits.first, fits.second)
        // Break where the eye looks for a beat: at the strongest place inside.
        var step = if (inThrees) 3.0 else 4.0
        while (step > 1 / 65.0) {
            val last = Math.ceil(to / step - 1 - TINY) * step
            if (last > from + TINY && last < to - TINY) {
                // Several places are as strong. A long note is cut late, so that it starts long.
                plain(from, last, isRest, inThrees, add)
                return plain(last, to, isRest, inThrees, add)
            }
            step = if (inThrees && step == 1.5) 0.5 else step / 2
        }
        add(from, to, 128, 0)
    }

    private fun isAllowed(from: Double, length: Double, dots: Int, isRest: Boolean, inThrees: Boolean): Boolean {
        fun on(step: Double) = abs(from / step - Math.round(from / step)) < TINY
        val to = from + length
        fun covers(step: Double) = Math.floor(from / step + TINY) * step + step < to - TINY
        if (inThrees) {
            if (covers(1.5)) return on(1.5) && abs(length / 1.5 - Math.round(length / 1.5)) < TINY && (half < 3 || !covers(3.0) || on(3.0))
            if (isRest) return on(length / if (dots > 0) 1.5 else 1.0) && (dots == 0 || length == 1.5)
            return !covers(0.5) || on(0.5) || on(0.25) && length <= 0.75
        }
        if (isRest) return on(length) && dots == 0 && !(half < 2 && length > 1 && !(on(4.0) && length == bar.beats))
        // A note may hide a place that is up to twice as strong as the one where it starts.
        var step = 4.0
        while (step > 0.02) {
            val counts = step <= half + TINY || step > half * 1.5 && half == 2.0
            if (counts && covers(step) && !on(step / 2)) return false
            step /= 2
        }
        return length <= 1.5 + TINY || on(1.0)
    }

    companion object {
        private const val TINY = 1e-6
        private const val TOLERANCE = 0.006

        /** The note value and dots that last [beats], if there is one. */
        fun valueOf(beats: Double): Pair<Int, Int>? {
            var value = 1
            var plain = 4.0
            while (value <= 128) {
                if (abs(beats - plain) < TINY) return value to 0
                if (abs(beats - plain * 1.5) < TINY) return value to 1
                if (abs(beats - plain * 1.75) < TINY && plain <= 0.5) return value to 2
                value *= 2
                plain /= 2
            }
            return null
        }
    }
}
