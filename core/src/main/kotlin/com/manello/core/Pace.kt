package com.manello.core

import kotlin.math.abs

/**
 * How the speed of a performance differs from the plain tempo of a score. Pianists take time for a
 * cadenza in small notes or a leap over the whole keyboard, and no score writes down how much.
 * As text: "0-:0.85 231.5-243:0.6", from and to in quarter notes, and how much of the speed is left.
 */
class Pace(val parts: List<Part>) {
    class Part(val from: Double, val to: Double, val factor: Double)

    private fun at(beat: Double) = parts.filter { beat >= it.from - 1e-9 && beat < it.to - 1e-9 }.fold(1.0) { all, p -> all * p.factor }

    fun apply(song: Song): Song {
        if (parts.isEmpty()) return song
        val last = song.measures.last().let { it.beat + it.beats }
        val edges = (song.tempo.changes + parts.flatMap { listOf(it.from, it.to) } + 0.0).filter { it <= last }.distinct().sorted()
        return retime(song, edges, ::at)
    }

    companion object {
        /** The same music with another speed from each of the [edges] on. */
        private fun retime(song: Song, edges: List<Double>, at: (Double) -> Double): Song {
            val old = song.tempo
            val tempo = TempoMap(edges.map { it to old.pace(it) / at(it) })
            fun moved(second: Double) = if (second < 0) second else tempo.toSeconds(old.toBeats(second))
            return Song(
                song.title, song.notes.map { it.copy(start = moved(it.start), end = moved(it.end)) }.sortedWith(noteOrder), song.tracks, song.measures, tempo, song.isLoose,
                song.pedals.map { moved(it.start)..moved(it.endInclusive) }, song.marks, song.touch,
            )
        }

        /** [cells] says for every quarter of a beat how much of the speed is left. */
        internal fun retime(song: Song, cells: DoubleArray): Song {
            if (cells.all { it == 1.0 }) return song
            fun at(beat: Double) = cells[((beat + 1e-6) / Performance.CELL).toInt().coerceIn(0, cells.size - 1)]
            val changes = cells.indices.filter { it == 0 || abs(cells[it] - cells[it - 1]) > 1e-9 }.map { it * Performance.CELL }
            return retime(song, (changes + song.tempo.changes).filter { it <= cells.size * Performance.CELL }.distinct().sorted(), ::at)
        }

        fun read(text: String) = Pace(text.split(' ').mapNotNull { part ->
            val (where, factor) = part.split(':').takeIf { it.size == 2 } ?: return@mapNotNull null
            val (from, to) = where.split('-').takeIf { it.size == 2 } ?: return@mapNotNull null
            Part(from.toDoubleOrNull() ?: 0.0, to.toDoubleOrNull() ?: Double.MAX_VALUE, factor.toDoubleOrNull()?.takeIf { it > 0 } ?: return@mapNotNull null)
        })
    }
}
