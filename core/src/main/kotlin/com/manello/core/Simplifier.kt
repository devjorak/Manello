package com.manello.core

/** How much of a piece is left to play. */
enum class Level(val label: String) { ORIGINAL("Original"), EASIER("Easier"), EASY("Easy") }

/**
 * Makes a lighter version of a piece that still sounds like it: the tune stays on top, the bass
 * stays below, and what is between them goes first. Quick notes give way to the ones on the beat.
 */
object Simplifier {
    private val KEPT = setOf(Sort.LOUDNESS, Sort.LOUDER, Sort.SOFTER, Sort.PEDAL, Sort.WORDS)

    fun simplify(song: Song, level: Level): Song {
        if (level == Level.ORIGINAL || song.notes.isEmpty()) return song
        return lighter(song.withNotes(Ornaments.leaveOut(song)), level)
    }

    private fun lighter(song: Song, level: Level): Song {
        val hands = split(song.notes)
        val right = song.notes.filterIndexed { i, _ -> hands[i] == Hand.RIGHT }
        val left = song.notes.filterIndexed { i, _ -> hands[i] == Hand.LEFT }
        val tune = if (level == Level.EASY) line(song, chords(right).mapNotNull { tuneOf(it) }.let(::dropMurmur).map { listOf(it) }, 0.26, 0.0)
        else line(song, chords(right).map { c -> twoOf(c, isUpper = true) }, 0.14, 0.0)
        val bass = if (level == Level.EASY) line(song, chords(left).map { c -> listOf(c.minBy { it.pitch }) }, 0.5, 2.0)
        else line(song, chords(left).map { c -> twoOf(c, isUpper = false) }, 0.2, 0.5)
        val notes = tune.map { it.copy(writtenFor = Hand.RIGHT) } + bass.map { n ->
            // The lowest octave is a long way from the tune.
            val pitch = if (level == Level.EASY && n.pitch < 36) n.pitch + 12 else n.pitch
            n.copy(pitch = pitch, writtenFor = Hand.LEFT)
        }
        // The slurs, voices and clefs of the full score don't fit what is left of it.
        val marks = song.marks.filter { it.sort in KEPT }
        val lighter = notes.distinctBy { it.start to it.pitch }.map { it.copy(voice = 0) }.sortedWith(noteOrder)
        return Song(song.title, lighter, song.tracks, song.measures, song.tempo, song.isLoose, song.pedals, marks)
    }

    /** Which hand a note belongs to: what the file says, or whether it is nearer to the tune or to the bass around it. */
    private fun split(notes: List<Note>): Array<Hand> {
        if (notes.all { it.writtenFor != null }) return Array(notes.size) { notes[it].writtenFor!! }
        var from = 0
        var to = 0
        return Array(notes.size) { i ->
            val n = notes[i]
            while (notes[from].start < n.start - AROUND) from++
            while (to < notes.size && notes[to].start <= n.start + AROUND) to++
            val near = notes.subList(from, to)
            val high = near.maxOf { it.pitch }
            val low = near.minOf { it.pitch }
            // A tune alone, high up, is for the right hand all the same.
            val middle = if (high - low < 12) 57.0 else ((high + low) / 2.0).coerceIn(50.0, 69.0)
            n.writtenFor ?: if (n.pitch >= middle) Hand.RIGHT else Hand.LEFT
        }
    }

    private fun chords(notes: List<Note>): List<List<Note>> {
        val out = ArrayList<MutableList<Note>>()
        for (n in notes) if (out.isNotEmpty() && n.start - out.last()[0].start < 0.03) out.last() += n else out += mutableListOf(n)
        return out
    }

    private fun tuneOf(chord: List<Note>) = chord.maxByOrNull { it.pitch }

    /** The outer note and the farthest one that an octave still reaches. */
    private fun twoOf(chord: List<Note>, isUpper: Boolean): List<Note> {
        val outer = if (isUpper) chord.maxBy { it.pitch } else chord.minBy { it.pitch }
        val inner = chord.filter { it.pitch != outer.pitch && Math.abs(it.pitch - outer.pitch) <= 12 }.maxByOrNull { Math.abs(it.pitch - outer.pitch) }
        return listOfNotNull(outer, inner)
    }

    /** Leaves out what ripples far below a tune note that still sings. */
    private fun dropMurmur(tune: List<Note>): List<Note> {
        val out = ArrayList<Note>()
        for (n in tune) {
            val last = out.lastOrNull()
            if (last != null && last.pitch - n.pitch >= 8 && n.start < minOf(last.end, last.start + 2.0) - 0.05) continue
            out += n
        }
        return out
    }

    /**
     * Keeps chords at least [gap] seconds apart, the ones on the beat first, and lets every one last
     * until the next. With [every] above zero only that many beats of a bar get a chord.
     */
    private fun line(song: Song, chords: List<List<Note>>, gap: Double, every: Double): List<Note> {
        fun rank(c: List<Note>): Int {
            val beat = c[0].beat
            val bar = song.measures.getOrNull(song.measureAt(c[0].start) - 1)?.beat ?: 0.0
            fun on(step: Double) = Math.abs((beat - bar) / step - Math.round((beat - bar) / step)) * step < 0.06
            return if (Math.abs(beat - bar) < 0.06) 4 else if (on(2.0)) 3 else if (on(1.0)) 2 else if (on(0.5)) 1 else 0
        }
        val kept = ArrayList<List<Note>>()
        for (c in chords) {
            val last = kept.lastOrNull()
            val away = if (last == null) Double.MAX_VALUE else c[0].start - last[0].start
            val beats = if (last == null) Double.MAX_VALUE else c[0].beat - last[0].beat
            when {
                away >= gap && beats >= every - 0.06 -> kept += c
                rank(c) > rank(last!!) && (kept.size < 2 || c[0].start - kept[kept.size - 2][0].start >= gap) -> kept[kept.size - 1] = c
            }
        }
        val out = ArrayList<Note>()
        for ((i, c) in kept.withIndex()) {
            val next = kept.getOrNull(i + 1)?.get(0)
            for (n in c) {
                // Fills the hole where notes were left out, but not a real rest.
                val room = next?.let { it.start - n.start } ?: maxOf(n.duration, 0.1)
                val isHole = next != null && next.beat - n.beat <= 4.0 && chords.any { it[0].start > n.start && it[0].start < next.start }
                val length = if (isHole || n.duration > room) room else n.duration
                val beats = if (next != null && (isHole || n.beat + n.beats > next.beat)) next.beat - n.beat else n.beats
                out += n.copy(end = n.start + length, beats = beats, sound = n.sound?.let { it.start..maxOf(it.start + 0.03, it.endInclusive + n.start + length - n.end) })
            }
        }
        return out
    }

    private const val AROUND = 1.5
}
