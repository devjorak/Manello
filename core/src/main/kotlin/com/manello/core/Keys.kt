package com.manello.core

/** A stretch of a song in one key. [name] is null when it is not clear which key that is. */
class KeySpan(val from: Double, val name: String?)

/**
 * The key of every stretch between two changes of the key signature.
 *
 * The signature leaves open whether it is major or minor. The chord at the end tells, or its lowest note, because pieces
 * come home to their first step. When it is neither one, or the notes do not fit the signature, the key has no name. Neither
 * have stretches in the middle with a signature of their own, because those need not come home.
 */
fun Song.keySpans(): List<KeySpan> {
    class Stretch(val fifths: Int, val from: Double, val notes: List<Note>)

    val stretches = ArrayList<Stretch>()
    var i = 0
    while (i < measures.size) {
        val fifths = measures[i].fifths
        val from = tempo.toSeconds(measures[i].beat)
        while (i < measures.size && measures[i].fifths == fifths) i++
        val to = measures.getOrNull(i)?.let { tempo.toSeconds(it.beat) } ?: Double.MAX_VALUE
        stretches += Stretch(fifths, from, notes.filter { it.start >= from - 1e-6 && it.start < to - 1e-6 })
    }
    val last = stretches.lastOrNull() ?: return emptyList()
    val name = keyName(last.fifths, last.notes)
    return stretches.map { KeySpan(it.from, if (it.fifths == last.fifths) name else null) }
}

private fun keyName(fifths: Int, notes: List<Note>): String? {
    val end = notes.maxOfOrNull { it.start } ?: return null
    val chord = notes.filter { it.end > end - 1e-3 }
    val low = chord.minOf { it.pitch } % 12
    val major = Math.floorMod(fifths * 7, 12)
    val tones = chord.map { Math.floorMod(it.pitch - major, 12) }.toSet()
    val home = when {
        tones == setOf(0, 4, 7) -> major
        tones == setOf(0, 4, 9) -> (major + 9) % 12
        else -> low
    }
    val (steps, name) = when (home) {
        major -> MAJOR to "${MAJOR_NAMES.getOrNull(fifths + 7) ?: return null} major"
        (major + 9) % 12 -> MINOR to "${MINOR_NAMES.getOrNull(fifths + 7) ?: return null} minor"
        else -> return null
    }
    val time = notes.sumOf { minOf(it.duration, 2.0) }
    val inside = notes.filter { Math.floorMod(it.pitch - home, 12) in steps }.sumOf { minOf(it.duration, 2.0) }
    return name.takeIf { inside >= time * 0.75 }
}

private val MAJOR = setOf(0, 2, 4, 5, 7, 9, 11)
private val MINOR = setOf(0, 2, 3, 5, 7, 8, 10, 11)

private val MAJOR_NAMES = listOf("C♭", "G♭", "D♭", "A♭", "E♭", "B♭", "F", "C", "G", "D", "A", "E", "B", "F♯", "C♯")
private val MINOR_NAMES = listOf("A♭", "E♭", "B♭", "F", "C", "G", "D", "A", "E", "B", "F♯", "C♯", "G♯", "D♯", "A♯")
