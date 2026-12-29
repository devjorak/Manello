package com.manello.core

/**
 * A grand staff as it is drawn. Distances are in staff spaces, the gap between two staff lines.
 * Heights count down from the middle line of a staff. Places from left to right count along one
 * endless line, which the app shows as it is or breaks into the lines of a page.
 */
class Score(
    val bars: List<Bar>, private val anchors: List<Double>, private val positions: List<Double>,
    /** Ties and slurs. */
    val curves: List<Curve>,
    /** Lines and signs that can reach over bar lines. */
    val spans: List<Rule>,
    private val clefs: List<List<Pair<Double, Clef>>>,
    internal val song: Song, internal val notes: List<PlayedNote>,
    /** Steps between what is written on a staff and what sounds, under an "8va" and the like. */
    internal val shiftAt: (staff: Int, beat: Double) -> Int,
) {
    val width = bars.lastOrNull()?.let { it.x + it.width } ?: 0.0

    /** Horizontal place of a moment, in quarter notes. */
    fun xAt(beat: Double) = placeOf(anchors, positions, beat)

    /** When a printed note is over, with all the strokes of its trill. */
    fun endOf(index: Int): Double {
        val note = notes[index].note
        if (!hasOrnaments || note.isGrace || note.sound != null) return note.end
        return maxOf(note.end, song.tempo.toSeconds(note.beat + note.beats))
    }

    /** The chords the piece goes through. */
    val harmonies: List<Harmony> by lazy { Harmonies.of(song) }

    private val hasOrnaments = notes.any { !it.note.isPrinted }

    /** The clef in force on a staff. */
    fun clefAt(staff: Int, beat: Double): Clef = (clefs[staff].lastOrNull { it.first <= beat + 1e-6 } ?: clefs[staff][0]).second
}

internal fun placeOf(anchors: List<Double>, positions: List<Double>, beat: Double): Double {
    if (anchors.size < 2) return positions.firstOrNull() ?: 0.0
    val found = anchors.binarySearch(beat)
    val i = (if (found >= 0) found else -found - 2).coerceIn(0, anchors.size - 2)
    val u = (beat - anchors[i]) / (anchors[i + 1] - anchors[i])
    return positions[i] + (positions[i + 1] - positions[i]) * u.coerceIn(0.0, 1.0)
}

/** A score that is spread over the lines of a page. */
class Page(val score: Score, val lines: List<List<Bar>>)

/** [middle] is the white key on the middle line, counted from C0. */
enum class Clef(val middle: Int) { TREBLE(34), BASS(22) }

/** A note head. [step] counts lines and spaces up from the middle line. */
class Head(val step: Int, val accidental: Int?, val finger: Int, val index: Int, val tiedToNext: Boolean, val isContinuation: Boolean) {
    /** From the place of the chord to the left edge of the head, and to that of its accidental. */
    var dx = 0.0
        internal set
    var accidentalX = 0.0
        internal set
    val y get() = -step / 2.0
}

/** Notes on one stem. [value] is 1 for a whole note, 2 half, 4 quarter, 8, 16 and on. Heads go from low to high. */
class Chord(
    val beat: Double, val beats: Double, val value: Int, val dots: Int, val heads: List<Head>,
    /** 1 for the upper of two lines that share a staff, 2 for the lower, 0 for one alone. */
    val line: Int,
    /** Written small, before the beat. */
    val isGrace: Boolean, internal val tuplet: Tuplet?,
) {
    var x = 0.0
        internal set
    var stemUp = true
        internal set

    /** Where the stem ends. */
    var tip = 0.0
        internal set
    var hasBeam = false
        internal set
    var hasSlash = false
        internal set
    val scale get() = if (isGrace) SMALL else 1.0
    val headWidth get() = scale * if (value == 1) 1.69 else 1.18
    val stemX get() = x + if (stemUp) scale * 1.18 - 0.06 else 0.06

    companion object {
        const val SMALL = 0.68
    }
}

class Rest(val x: Double, val value: Int, val dots: Int, val y: Double)

/** A slanted bar that joins stems. The heights are those of the edge that the stems meet. */
class Beam(val x1: Double, val y1: Double, val x2: Double, val y2: Double, /** Thickness, below zero when it grows upwards. */ val thick: Double)

/** A tie or slur. It leaves the line between its ends by [bend], which is below zero when it arches over the notes. */
class Curve(val staff: Int, val x1: Double, val y1: Double, val x2: Double, val y2: Double, val bend: Double, val isTie: Boolean, val from: Int = -1, val to: Int = -1) {
    /** Height at a part of the way, from 0 to 1. */
    fun yAt(u: Double) = y1 + (y2 - y1) * u + bend * 3 * u * (1 - u)
}

enum class Ink { MUSIC, SMALL_MUSIC, FINGER, SMALL_FINGER, NUMBER, WORDS }

/** A sign or a word with its middle at [x]. The baseline of music signs is at [y], other text has its middle there. */
class Sign(val text: String, val x: Double, val y: Double, val ink: Ink, val hand: Hand? = null)

enum class Line { PLAIN, DASHED, WAVE }

class Rule(val staff: Int, val x1: Double, val y1: Double, val x2: Double, val y2: Double, val line: Line = Line.PLAIN)

class Bar(
    val number: Int, val measure: Measure, val x: Double, val width: Double, val showMeter: Boolean, val showKey: Boolean,
    /** Upper staff first, as in all lists below. */
    val chords: List<List<Chord>>, val rests: List<List<Rest>>,
) {
    /** The key before, when its sharps or flats have to be taken back. */
    var oldFifths = 0
        internal set
    val beams = List(2) { ArrayList<Beam>() }
    val signs = List(2) { ArrayList<Sign>() }
    val rules = ArrayList<Rule>()

    /** Clefs that change in this bar, or right after it. */
    val clefs = List(2) { ArrayList<Pair<Double, Clef>>() }

    /** Height of the bar's number, over the upper staff. */
    var numberY = -3.0
        internal set

    /** How far each staff needs room above and below its middle line. */
    val above = doubleArrayOf(3.0, 3.0)
    val below = doubleArrayOf(3.0, 3.0)
}
