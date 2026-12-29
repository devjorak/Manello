package com.manello.core

import kotlin.math.abs
import kotlin.math.floor
import kotlin.math.ln
import kotlin.math.pow

/** A thought of the music: from [from] to [to] in quarter notes, and how clearly it ends, from 0 to 1. */
class Phrase(val from: Double, val to: Double, val close: Double) {
    fun place(beat: Double) = ((beat - from) / (to - from)).coerceIn(0.0, 1.0)
}

/**
 * Finds where a pianist would breathe. The tune tells: a long note, a rest, the start of a slur or a new
 * loudness starts something new, and music likes to think in two, four or eight bars.
 */
object Phrasing {
    fun of(song: Song, tune: List<Note>): List<Phrase> {
        val bars = song.measures.filter { !it.isUpbeat && it.before == 0.0 }
        val end = song.measures.last().let { it.beat + it.beats }
        if (bars.size < 3 || tune.size < 4) return listOf(Phrase(0.0, end, 1.0))
        val onsets = tune.filter { !it.isGrace }.distinctBy { it.beat }.sortedBy { it.beat }
        val beats = DoubleArray(onsets.size) { onsets[it].beat }
        val slurs = song.marks.filter { it.sort == Sort.SLUR && it.end > it.beat }.map { key(it.beat) }.toSet()
        val fresh = song.marks.filter { it.sort == Sort.LOUDNESS || it.sort == Sort.WORDS }.map { key(it.beat) }.toSet()
        val held = song.marks.filter { it.sort == Sort.FERMATA }.map { it.beat }

        // The best place to begin anew around every bar line: often the upbeat, not the line itself.
        val cut = DoubleArray(bars.size + 1)
        val worth = DoubleArray(bars.size + 1)
        cut[0] = 0.0
        cut[bars.size] = end
        for (b in 1 until bars.size) {
            val line = bars[b].beat
            val size = bars[b - 1].beats
            cut[b] = line
            var i = beats.binarySearch(line - size * 0.55).let { if (it >= 0) it else -it - 1 }.coerceAtLeast(1)
            while (i < onsets.size && beats[i] <= line + size * 0.3) {
                val gap = beats[i] - beats[i - 1]
                val usual = usual(beats, i)
                val before = onsets[i - 1]
                var v = (ln(gap / usual) / ln(2.0)).coerceIn(-0.5, 2.0) * 0.8
                if (beats[i] - (before.beat + before.beats) > 0.1) v += 0.7
                if (key(beats[i]) in slurs) v += 0.6
                if (key(beats[i]) in fresh) v += 0.6
                if (held.any { it < beats[i] - 0.01 && it > beats[i] - size }) v += 2.0
                v -= abs(beats[i] - line) / size * 0.6
                if (v > worth[b] + 1e-9) {
                    worth[b] = v
                    cut[b] = beats[i]
                }
                i++
            }
        }

        // Phrases of about seven seconds, in bars.
        val second = song.tempo.toSeconds(end) / bars.size
        val usualBars = listOf(1, 2, 4, 8, 16).minByOrNull { abs(ln(it * second / 7.0)) }!!
        val best = DoubleArray(bars.size + 1) { Double.NEGATIVE_INFINITY }
        val from = IntArray(bars.size + 1)
        best[0] = 0.0
        for (b in 1..bars.size) for (a in maxOf(0, b - usualBars * 2 - 1) until b) {
            val length = b - a
            val odd = if (length > 2 && length % 2 == 1) 0.5 else 0.0
            val v = best[a] + worth[b] - abs(ln(length.toDouble() / usualBars) / ln(2.0)).pow(1.3) * 1.1 - odd - 0.35
            if (v > best[b]) {
                best[b] = v
                from[b] = a
            }
        }
        val ends = ArrayList<Int>()
        var b = bars.size
        while (b > 0) {
            ends += b
            b = from[b]
        }
        ends.reverse()
        var last = 0.0
        return ends.mapNotNull { e ->
            if (cut[e] <= last + 0.5) return@mapNotNull null
            Phrase(last, cut[e], if (e == bars.size) 1.0 else (worth[e] / 2.2).coerceIn(0.25, 1.0)).also { last = cut[e] }
        }
    }

    /** The middle one of the steps before a note. */
    private fun usual(beats: DoubleArray, i: Int): Double {
        val steps = (maxOf(1, i - 8)..minOf(beats.size - 1, i + 6)).map { beats[it] - beats[it - 1] }.sorted()
        return steps[steps.size / 2].coerceAtLeast(0.05)
    }

    private fun key(beat: Double) = Math.round(beat * 48)
}

/** Chance that is the same every time a piece is opened. */
internal object Chance {
    /** Between -1 and 1, mostly near 0. */
    fun at(place: Long, kind: Int): Double = (one(place, kind) + one(place, kind + 101) + one(place, kind + 202)) / 3 * 1.6

    private fun one(place: Long, kind: Int): Double {
        var x = place * -7046029254386353131L + kind * 0x9E3779B97F4A7C1L
        x = (x xor (x ushr 30)) * -4658895280553007687L
        x = (x xor (x ushr 27)) * -7723592293110705685L
        return ((x xor (x ushr 31)) and 0xFFFFF) / 524287.5 - 1
    }

    /** Wanders slowly, like the mood of a player: smooth between points [step] beats apart. */
    fun drift(beat: Double, step: Double, kind: Int): Double {
        val at = beat / step
        val i = floor(at)
        val x = at - i
        val s = x * x * (3 - 2 * x)
        return at(i.toLong(), kind) * (1 - s) + at(i.toLong() + 1, kind) * s
    }
}
