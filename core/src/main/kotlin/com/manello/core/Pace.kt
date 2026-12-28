package com.manello.core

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
        val old = song.tempo
        val last = song.measures.last().let { it.beat + it.beats }
        val edges = (old.changes + parts.flatMap { listOf(it.from, it.to) } + 0.0).filter { it <= last }.distinct().sorted()
        val tempo = TempoMap(edges.map { it to (old.toSeconds(it + 1e-3) - old.toSeconds(it)) / 1e-3 / at(it) })
        fun moved(second: Double) = if (second < 0) second else tempo.toSeconds(old.toBeats(second))
        return Song(
            song.title, song.notes.map { it.copy(start = moved(it.start), end = moved(it.end)) }.sortedWith(noteOrder), song.tracks, song.measures, tempo, song.isLoose,
            song.pedals.map { moved(it.start)..moved(it.endInclusive) }, song.marks,
        )
    }

    companion object {
        fun read(text: String) = Pace(text.split(' ').mapNotNull { part ->
            val (where, factor) = part.split(':').takeIf { it.size == 2 } ?: return@mapNotNull null
            val (from, to) = where.split('-').takeIf { it.size == 2 } ?: return@mapNotNull null
            Part(from.toDoubleOrNull() ?: 0.0, to.toDoubleOrNull() ?: Double.MAX_VALUE, factor.toDoubleOrNull()?.takeIf { it > 0 } ?: return@mapNotNull null)
        })
    }
}
