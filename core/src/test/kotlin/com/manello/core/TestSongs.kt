package com.manello.core

private val STEPS = mapOf('C' to 0, 'D' to 2, 'E' to 4, 'F' to 5, 'G' to 7, 'A' to 9, 'B' to 11)

/** "C4", "F#3", "Bb5" to a MIDI number. */
fun key(name: String): Int {
    val accidental = name.count { it == '#' } - name.drop(1).count { it == 'b' }
    return (name.last().digitToInt() + 1) * 12 + STEPS.getValue(name[0]) + accidental
}

/** Builds songs from text: strikes are split by spaces, keys struck together by "+", "-" is a rest. */
class SongBuilder {
    private val notes = ArrayList<Note>()

    fun line(text: String, step: Double, length: Double = step, from: Double = 0.0, hand: Hand? = null): SongBuilder {
        text.trim().split(Regex("\\s+")).forEachIndexed { i, chord ->
            if (chord != "-") for (k in chord.split("+")) {
                val t = from + i * step
                notes += Note(key(k), t, t + length, beat = t * 2, beats = length * 2, writtenFor = hand)
            }
        }
        return this
    }

    fun build(): Song {
        val sorted = notes.sortedWith(noteOrder)
        val total = sorted.maxOf { it.beat + it.beats }
        return Song(
            "Test", sorted, listOf(Track(0, "Piano", 0, false, sorted.size)),
            MidiReader.measures(total, emptyList(), emptyList()), TempoMap(emptyList()),
        )
    }
}

fun song(text: String, step: Double = 0.25, length: Double = step, hand: Hand? = null) =
    SongBuilder().line(text, step, length, hand = hand).build()

fun fingers(text: String, hand: Hand, step: Double = 0.25, size: HandSize = HandSize.MEDIUM): String {
    val f = FingeringSolver(song(text, step, hand = hand), size).solve()
    check(f.problems.isEmpty()) { f.problems.joinToString { it.message } }
    return f.notes.groupBy { it.note.start }.values.joinToString(" ") { chord ->
        chord.joinToString("") { (if (it.hand == hand) "" else "!") + it.finger }
    }
}
