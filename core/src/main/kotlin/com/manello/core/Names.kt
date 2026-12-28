package com.manello.core

/** Ways to call a note. */
enum class NameStyle(val label: String, private val steps: List<String>) {
    NONE("None", emptyList()),
    LETTERS("C D E", listOf("C", "D", "E", "F", "G", "A", "B")),
    SOLFEGE("Do Re Mi", listOf("Do", "Re", "Mi", "Fa", "Sol", "La", "Si")),
    KANA("ドレミ", listOf("ド", "レ", "ミ", "ファ", "ソ", "ラ", "シ"));

    internal fun step(whiteKey: Int) = steps[WHITE.indexOf(whiteKey.mod(12))]

    private companion object {
        val WHITE = intArrayOf(0, 2, 4, 5, 7, 9, 11)
    }
}

/** What black keys are called. */
enum class Accidentals(val label: String) { WRITTEN("As written"), SHARPS("Sharps ♯"), FLATS("Flats ♭") }

/** What the falling notes say. */
data class NoteLabels(val fingers: Boolean = true, val names: NameStyle = NameStyle.NONE, val accidentals: Accidentals = Accidentals.WRITTEN) {
    /**
     * The name of a key. [alter] is how many sharps (positive) or flats the score writes on it, when
     * that is known. An E sharp is the key of an F, but a score that says E sharp means it.
     */
    fun name(pitch: Int, alter: Int? = null, isFlatKey: Boolean = false): String {
        if (names == NameStyle.NONE) return ""
        val isBlack = Keyboard.isBlack(pitch)
        val sharps = when {
            accidentals == Accidentals.SHARPS -> if (isBlack) 1 else 0
            accidentals == Accidentals.FLATS -> if (isBlack) -1 else 0
            alter != null && !Keyboard.isBlack(pitch - alter) -> alter
            isBlack -> if (isFlatKey) -1 else 1
            else -> 0
        }
        return names.step(pitch - sharps) + if (sharps > 0) "♯".repeat(sharps) else "♭".repeat(-sharps)
    }
}
