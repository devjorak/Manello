package com.manello.core

import kotlin.math.abs
import kotlin.math.ln
import kotlin.math.sqrt

/** How the user wants an opened MIDI file to be written down. Null leaves it to the app. */
data class Reading(val meter: Meter? = null, val scale: Double = 1.0)

/**
 * Makes sheet music out of MIDI files.
 *
 * A MIDI file only says when keys go down and up. When it was exported from a notation app, that is
 * as good as a score. When somebody played it, or a program listened to a recording, the beats
 * in the file mean nothing: written as they are, a simple song turns into a maze of ties and tiny
 * rests. Then this listens for the beat, finds the bars and the key, and writes what a person would.
 */
object Notation {
    /** Writes [file] so that it can be read. Files that already are exact stay as they are. */
    fun tidy(file: Song, reading: Reading = Reading()): Song {
        if (!file.isLoose || file.notes.isEmpty()) return file
        // Whatever happens to the notes on paper, the ear gets the file as it is.
        val song = file.withNotes(file.notes.map { it.copy(sound = it.start..it.end) })
        val beats = song.notes.map { it.beat }
        val exact = share(song.notes) { isExact(it.beat) } >= 0.8
        if (exact && !song.tempo.isUsual) return followFile(song, reading)
        // At 90 beats a minute, a recording in a file that says 120 falls on neat triplets by chance.
        // The simpler of the two ways to write it is the right one.
        val chords = strikes(song.notes)
        val heard = Transcriber.follow(chords.map { it[0].start }, null, reading.scale)
        val isNear = exact || share(song.notes) { isNear(it.beat) } >= 0.85
        return if (isNear && trouble(beats) <= trouble(heard.beats) + 0.2) followFile(song, reading) else followEar(song, chords, heard, reading)
    }

    /** How hard a rhythm is to read, from 0 when everything is on a beat. */
    private fun trouble(beats: List<Double>) = beats.sumOf { b ->
        fun on(grid: Int) = abs(b * grid - Math.round(b * grid)) < 0.045 * grid
        if (on(1)) 0.0 else if (on(2)) 0.3 else if (on(4)) 0.75 else 1.2
    } / beats.size

    private inline fun share(notes: List<Note>, test: (Note) -> Boolean) = notes.count(test).toDouble() / notes.size

    /** On a place that notation apps write: down to 32nds, and three, five or seven in a beat. */
    private fun isExact(beat: Double) = intArrayOf(24, 20, 28, 32).any { abs(beat * it - Math.round(beat * it)) < 0.004 * it }

    /** Close to a sixteenth or a triplet, as when a computer makes exact notes a little human. */
    private fun isNear(beat: Double) = intArrayOf(4, 3).any { abs(beat * it - Math.round(beat * it)) < 0.045 * it }

    // ---- Files that know their beats ------------------------------------------------------------

    private fun followFile(song: Song, reading: Reading): Song {
        // Some apps write everything at half or a quarter of the usual note values.
        val gaps = song.notes.map { it.beat }.distinct().sorted().zipWithNext { a, b -> b - a }.filter { it > 0.02 }.sorted()
        val usual = gaps.getOrElse(gaps.size / 2) { 1.0 }
        val pace = (song.tempo.toSeconds(song.notes.last().beat + 1) - song.tempo.toSeconds(song.notes.first().beat)) / (song.notes.last().beat + 1 - song.notes.first().beat)
        val own = if (usual < 0.2 && pace > 1.0) 2.0 else 1.0
        val scale = own * reading.scale

        val notes = together(song.notes.map { it.copy(beat = it.beat * scale, beats = it.beats * scale) }, 0.12)
        val tempo = song.tempo.stretched(scale)
        val total = notes.maxOf { it.beat + it.beats }
        val fifths = song.measures.map { it.fifths }.distinct().singleOrNull()
        val keys = if (fifths == 0) listOf(0.0 to guessKey(notes)) else song.measures.map { it.beat * scale to it.fifths }
        val meters = reading.meter?.let { listOf(Triple(0.0, it.top, it.bottom)) } ?: song.measures.map { Triple(it.beat * scale, it.numerator, it.denominator) }
        val isLoose = share(notes) { isExact(it.beat + it.beats) } < 0.85
        return Song(song.title, notes, song.tracks, MidiReader.measures(total, meters, keys), tempo, isLoose, song.pedals)
    }

    // ---- Files that were played -----------------------------------------------------------------

    private fun followEar(song: Song, chords: List<List<Note>>, first: Transcriber.Heard, reading: Reading): Song {
        val times = chords.map { it[0].start }
        var heard = first
        var (count, upbeat) = guessMeter(chords, heard.beats, reading.meter)
        // Six slow beats are three beats that were written twice as long.
        if (count == Meter.SIX && reading.meter == null) {
            heard = Transcriber.follow(times, null, reading.scale * 0.5)
            val again = guessMeter(chords, heard.beats, Meter.THREE)
            count = again.first
            upbeat = again.second
        }

        val notes = ArrayList<Note>()
        for ((i, chord) in chords.withIndex()) for (n in chord) {
            val start = times[i] - times[0]
            val end = maxOf(n.end - times[0], start + 0.05)
            notes += n.copy(start = start, end = end, sound = n.start - times[0]..n.end - times[0], beat = heard.beats[i], beats = maxOf(1.0 / 16, (end - start) / heard.pace[i]))
        }
        notes.sortWith(noteOrder)
        val total = notes.maxOf { it.beat + it.beats }
        val fifths = guessKey(notes)
        val bars = MidiReader.measures(total - upbeat, listOf(Triple(0.0, count.top, count.bottom)), listOf(0.0 to fifths)).map { it.copy(beat = it.beat + upbeat) }
        val measures = if (upbeat > 0) listOf(Measure(0.0, upbeat, count.top, count.bottom, fifths)) + bars else bars
        val pedals = song.pedals.map { maxOf(0.0, it.start - times[0])..maxOf(0.0, it.endInclusive - times[0]) }.filter { it.endInclusive > it.start }
        return Song(song.title, notes, song.tracks, measures, heard.tempo, true, pedals)
    }

    /** Groups the keys of a chord, which fingers never press at exactly the same moment. */
    private fun strikes(notes: List<Note>): List<List<Note>> {
        val out = ArrayList<MutableList<Note>>()
        for (n in notes) {
            val open = out.lastOrNull()
            if (open != null && n.start - open[0].start < Transcriber.TOGETHER && open.none { it.pitch == n.pitch }) open += n else out += mutableListOf(n)
        }
        return out
    }

    /** Lets the keys of a chord start together when they are written at the same place. */
    private fun together(notes: List<Note>, within: Double): List<Note> = strikes(notes).flatMap { chord ->
        val first = chord[0]
        chord.map { if (it.beat - first.beat < within && it.end > first.start + 0.03) it.copy(start = first.start, beat = first.beat, beats = it.beats + it.beat - first.beat) else it }
    }.sortedWith(noteOrder)

    internal fun guessKey(notes: List<Note>) = Transcriber.guessKey(notes.map { KeyPress(it.pitch, it.start, it.end, it.velocity, null, 0) })

    /**
     * Finds where the bars are: how many beats they have, and how many come before the first one.
     * Bars start where the bass goes down, where chords are fuller and longer, and where the harmony changes.
     */
    internal fun guessMeter(chords: List<List<Note>>, beats: List<Double>, only: Meter? = null): Pair<Meter, Double> {
        val last = beats.last().toInt() + 1
        if (last < 6) return (only ?: Meter.FOUR) to 0.0
        // Everything is measured on half beats, because a piece can also begin between two beats.
        val weight = DoubleArray(last * 2 + 2)
        val sound = Array(last + 2) { DoubleArray(12) }
        for ((i, chord) in chords.withIndex()) {
            val at = beats[i] * 2
            val slot = Math.round(at).toInt()
            val low = chord.minOf { it.pitch }
            val length = chord.maxOf { it.duration }
            if (abs(at - slot) < 0.1 && slot in weight.indices) {
                weight[slot] += 0.25 + maxOf(0.0, (57 - low) / 14.0) + 0.18 * (chord.size - 1) + 0.35 * minOf(2.0, length) + chord.maxOf { it.velocity } / 160.0
            }
            val cell = minOf(last + 1, beats[i].toInt())
            for (n in chord) sound[cell][n.pitch % 12] += minOf(2.0, n.duration) * if (n.pitch < 57) 1.6 else 1.0
        }
        val change = DoubleArray(last + 2)
        for (b in 1..last) {
            fun size(v: DoubleArray) = sqrt(v.sumOf { it * it })
            val a = sound[b - 1]
            val c = sound[b]
            if (size(a) > 0 && size(c) > 0) change[b] = 1 - (0..11).sumOf { a[it] * c[it] } / (size(a) * size(c))
        }
        val mean = weight.filter { it > 0 }.average()
        fun strength(slot: Int) = weight.getOrElse(slot) { 0.0 } / mean + if (slot % 2 == 0) 0.9 * change.getOrElse(slot / 2) { 0.0 } else 0.0

        var best = (only ?: Meter.FOUR) to 0.0
        var most = -Double.MAX_VALUE
        // SIX stands for six quarter notes here, unless somebody asked for it.
        for (meter in if (only != null) listOf(only) else listOf(Meter.FOUR, Meter.THREE, Meter.SIX)) {
            val bar = if (only == null && meter == Meter.SIX) 12 else (meter.beats * 2).toInt()
            for (phase in 0 until bar) {
                if (phase % 2 == 1 && beats.count { abs(it % 1 - 0.5) < 0.05 } < beats.count { abs(it - Math.round(it)) < 0.05 }) continue
                val down = (phase until weight.size step bar).map(::strength)
                val rest = weight.indices.filter { it % 2 == phase % 2 && (it - phase) % bar != 0 }.map(::strength)
                if (down.isEmpty() || rest.isEmpty()) continue
                val score = down.average() - rest.average() + (if (phase == 0) 0.12 else 0.0) + when (meter) {
                    Meter.FOUR -> 0.06
                    Meter.SIX -> if (only == null) -0.12 else 0.0
                    else -> 0.0
                }
                if (score > most) {
                    most = score
                    best = meter to phase / 2.0
                }
            }
        }
        return best
    }

    // ---- Note values ----------------------------------------------------------------------------

    /**
     * Gives the notes of one staff lengths that can be read. Keys come up early or late, and a
     * pedal keeps them sounding, but nobody wants to read that. Starts have to be on the grid already.
     */
    internal fun plainLengths(starts: DoubleArray, lengths: DoubleArray, pitches: IntArray, isUpper: Boolean, barEnd: (Double) -> Double): DoubleArray {
        val onsets = starts.distinct().sorted()
        val out = DoubleArray(starts.size)
        val held = BooleanArray(starts.size)
        for (i in starts.indices) {
            val at = onsets.binarySearch(starts[i])
            val gap = if (at + 1 < onsets.size) onsets[at + 1] - starts[i] else maxOf(0.25, barEnd(starts[i]) - starts[i])
            val played = lengths[i]
            out[i] = when {
                played >= gap * 0.6 || gap <= 1.0 && played >= gap * 0.28 -> gap
                else -> NICE.minByOrNull { abs(ln(it / maxOf(played, 0.2))) }!!.coerceAtMost(gap)
            }
            // Only the outer line of a hand can carry a long note over moving ones without confusing the eye.
            val isOuter = starts.indices.none { starts[it] == starts[i] && if (isUpper) pitches[it] > pitches[i] else pitches[it] < pitches[i] }
            if (isOuter && played >= gap + 1.0 && abs(starts[i] - Math.round(starts[i])) < 1e-6) held[i] = true
        }
        // When nearly everything rings on, it is the pedal and not the fingers.
        if (held.count { it } > starts.size * 0.3) return out
        for (i in starts.indices) if (held[i]) {
            val room = barEnd(starts[i]) - starts[i]
            // Until the same line moves again.
            val next = onsets.firstOrNull { o -> o > starts[i] + 1e-6 && starts.indices.any { starts[it] == o && if (isUpper) pitches[it] >= pitches[i] else pitches[it] <= pitches[i] } }
            val most = minOf(room, (next ?: Double.MAX_VALUE) - starts[i])
            val long = doubleArrayOf(1.0, 1.5, 2.0, 3.0, 4.0).lastOrNull { it <= minOf(most, lengths[i] * 1.15) + 1e-6 }
            if (long != null && long > out[i]) out[i] = long
        }
        return out
    }

    private val NICE = doubleArrayOf(0.25, 0.5, 1.0, 1.5, 2.0, 3.0, 4.0)
}
