package com.manello.core

import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * Plays the trills, turns, mordents and dots that a score only shows as signs. The printed note stays as it
 * is written and the other strokes are not [Note.isPrinted].
 */
object Ornaments {
    private val SIGNS = setOf(Sort.TRILL, Sort.TURN, Sort.MORDENT, Sort.PRALL)

    /** Seconds from one stroke to the next. */
    private const val STEP = 0.09
    private const val FASTEST = 0.06
    private const val SHORTEST = 0.08

    /** A trill sign with this word begins on the upper note, as in music before about 1830. */
    const val ABOVE = "above"

    fun play(song: Song): Song = playSigns(playDots(song))

    /** Notes with a dot are short, as short as a wedge makes them, or only a little apart under a line. */
    private fun playDots(song: Song): Song {
        val dots = HashMap<Triple<Int, Boolean, Long>, ArrayList<Mark>>()
        for (m in song.marks) if (m.sort == Sort.STACCATO || m.sort == Sort.STACCATISSIMO || m.sort == Sort.TENUTO) dots.getOrPut(Triple(m.track, m.staff == 1, Math.round(m.beat * 48))) { ArrayList() } += m
        if (dots.isEmpty()) return song
        return song.withNotes(song.notes.map { n ->
            val mine = dots[Triple(n.track, n.writtenFor == Hand.LEFT, Math.round(n.beat * 48))]?.filter { it.voice == 0 || it.voice == n.voice }?.map { it.sort }.orEmpty()
            val part = when {
                n.isGrace || n.sound != null -> 1.0
                Sort.STACCATISSIMO in mine -> 0.3
                Sort.STACCATO in mine -> if (Sort.TENUTO in mine) 0.75 else 0.5
                else -> 1.0
            }
            if (part == 1.0) n else n.copy(end = minOf(n.end, n.start + maxOf(SHORTEST, (n.end - n.start) * part)))
        })
    }

    private fun playSigns(song: Song): Song {
        val signs = song.marks.filter { it.sort in SIGNS }
        if (signs.isEmpty()) return song
        val strokes = HashMap<Note, List<Note>>()
        val staves = song.notes.groupBy { it.track to (it.writtenFor == Hand.LEFT) }
        for (sign in signs) {
            // A file with one track for each hand and one with a track for both say the staff in different ways.
            val near = staves[sign.track to (sign.staff == 1)].orEmpty()
            val line = near.filter { sign.voice == 0 || it.voice == sign.voice }
            val note = line.filter { !it.isGrace && abs(it.beat - sign.beat) < 0.02 }.maxByOrNull { it.pitch } ?: continue
            if (note in strokes || note.sound != null) continue
            // The score has written the strokes out already.
            if (line.any { !it.isGrace && it.beat > note.beat + 0.02 && it.beat < note.beat + note.beats - 0.02 }) continue
            strokes[note] = strokes(song, near, note, sign) ?: continue
        }
        if (strokes.isEmpty()) return song
        return song.withNotes(song.notes.flatMap { strokes[it] ?: listOf(it) }.sortedWith(noteOrder))
    }

    /** The notes as printed, without the strokes that [play] added. */
    fun leaveOut(song: Song): List<Note> {
        if (song.notes.all { it.isPrinted }) return song.notes
        return song.notes.filter { it.isPrinted }.map { n ->
            if (n.isGrace || n.sound != null) n else n.copy(start = minOf(n.start, song.tempo.toSeconds(n.beat)), end = maxOf(n.end, song.tempo.toSeconds(n.beat + n.beats)))
        }.sortedWith(noteOrder)
    }

    private fun strokes(song: Song, near: List<Note>, note: Note, sign: Mark): List<Note>? {
        // Small notes at the end of a trill take their time from it.
        val until = near.filter { it.isGrace && it.beat >= note.beat + note.beats - 0.02 && it.start > note.start && it.start < note.end }.minOfOrNull { it.start } ?: note.end
        val time = until - note.start
        val upper = neighbour(song, near, note, 1)
        val lower = neighbour(song, near, note, -1)
        val others = near.filter { it !== note && it.start < until && it.end > note.start }.map { it.pitch }
        val main = note.pitch
        val short = when {
            time < FASTEST * 3 -> return null
            sign.sort == Sort.TURN -> if (time >= FASTEST * 4) listOf(upper, main, lower, main) else return null
            sign.sort == Sort.MORDENT -> listOf(main, lower, main)
            sign.text == ABOVE && time >= FASTEST * 4 -> listOf(upper, main, upper, main)
            else -> listOf(main, upper, main)
        }
        if (short.any { it != main && it in others }) return null
        val pitches = if (sign.sort != Sort.TRILL) short else {
            val room = (time / STEP).roundToInt()
            // The last stroke is the printed note, whichever comes first.
            val count = if (short.size % 2 == room % 2) room else room - 1
            if (count <= short.size) short else List(count) { short[it % 2] }
        }
        val step = minOf(STEP, time / pitches.size).let { if (sign.sort == Sort.TRILL && pitches.size > short.size) time / pitches.size else it }
        val printed = pitches.indexOf(main)
        return pitches.mapIndexed { i, pitch ->
            val from = note.start + i * step
            val to = if (i == pitches.size - 1) until else from + step
            if (i == printed) note.copy(start = from, end = to)
            else note.copy(
                pitch = pitch, start = from, end = to, velocity = (note.velocity * 0.88).toInt().coerceAtLeast(1), beat = song.tempo.toBeats(from),
                beats = song.tempo.toBeats(to) - song.tempo.toBeats(from), writtenAlter = null, isPrinted = false,
            )
        }
    }

    /** The next note of the scale above or below, with the sharps and flats that hold in this bar. */
    private fun neighbour(song: Song, near: List<Note>, note: Note, way: Int): Int {
        val bar = song.measures.lastOrNull { it.beat <= note.beat + 1e-6 } ?: return note.pitch + 2 * way
        val step = (note.writtenAlter?.let { Engraver.spellAs(note.pitch, it) } ?: Engraver.spell(note.pitch, bar.fifths)).first + way
        val natural = (Math.floorDiv(step, 7) + 1) * 12 + WHITE[step.mod(7)]
        val altered = near.filter { it.beat >= bar.beat - 1e-6 && it.beat < note.beat - 1e-6 && abs(it.pitch - natural) <= 1 && it.writtenAlter != null }
            .lastOrNull { it.pitch - it.writtenAlter!! == natural }?.writtenAlter
        val pitch = natural + (altered ?: Engraver.keyAlter(step, bar.fifths))
        // A trill is a half or a whole step wide.
        return note.pitch + way * abs(pitch - note.pitch).coerceIn(1, 2)
    }

    private val WHITE = intArrayOf(0, 2, 4, 5, 7, 9, 11)
}
