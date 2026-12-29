package com.manello.core

import kotlin.math.abs

enum class Hand { LEFT, RIGHT }

/** One key press. Times are in seconds at the written tempo. */
data class Note(
    val pitch: Int,
    val start: Double,
    val end: Double,
    val velocity: Int = 80,
    /** Index into [Song.tracks]. */
    val track: Int = 0,
    /** Position in quarter notes, used to engrave the score. */
    val beat: Double = 0.0,
    val beats: Double = 1.0,
    /** The hand the score writes this note for, when the file says so. */
    val writtenFor: Hand? = null,
    /** Sharps (positive) or flats the score writes on this note, when the file says so. */
    val writtenAlter: Int? = null,
    /**
     * When this is heard in seconds, if that differs from how it is written. Music that somebody
     * played keeps its own timing in the ear, whatever the sheet and the fingering make of it.
     */
    val sound: ClosedFloatingPointRange<Double>? = null,
    /** Which line of the music this belongs to on its staff, from 1, or 0 when the file does not say. */
    val voice: Int = 0,
    /** False for the strokes of a trill or a turn that the score leaves to the player. */
    val isPrinted: Boolean = true,
    /** How much later than written a player strikes this, in seconds, too little to see. Below zero is earlier. */
    val lean: Double = 0.0,
    /** How much later than written a player lets this go. */
    val linger: Double = 0.0,
) {
    /** A small note before the beat, which takes no time in the bar. */
    val isGrace get() = beats == 0.0
    val duration get() = end - start
    val soundStart get() = (sound?.start ?: start) + lean
    val soundEnd get() = maxOf((sound?.endInclusive ?: end) + linger, soundStart + 0.02)
}

data class Track(
    val index: Int,
    val name: String,
    val program: Int,
    val isDrums: Boolean,
    val noteCount: Int,
) {
    val isPiano get() = !isDrums && program in 0..7
}

/** A bar of music. [beat] and [beats] are in quarter notes. */
data class Measure(
    val beat: Double,
    val beats: Double,
    val numerator: Int,
    val denominator: Int,
    /** Sharps when positive, flats when negative. */
    val fifths: Int,
    /** A short bar that leads into the next one. Its beats are the last ones of a full bar. */
    val isUpbeat: Boolean = false,
    /** The printed bar goes on after this: a cadenza can be longer than a line. */
    val goesOn: Boolean = false,
    /** Beats of the printed bar before this part of it. */
    val before: Double = 0.0,
) {
    val fullBeats get() = numerator * 4.0 / denominator

    /** Where beats are counted from. In an upbeat, that is before the bar begins. */
    val origin get() = if (isUpbeat) beat + beats - fullBeats else beat - before
}

/** Finds the bars that are upbeats: a short one at the start, or the second part of a bar that a repeat cuts in two. */
internal fun List<Measure>.withUpbeats() = mapIndexed { i, m ->
    val before = getOrNull(i - 1)
    fun Measure.isShort() = beats < fullBeats - 1e-3
    val completes = before != null && before.isShort() && abs(before.beats + m.beats - m.fullBeats) < 1e-3
    if (m.isShort() && (before == null && size > 1 || completes)) m.copy(isUpbeat = true) else m
}

/** Maps quarter-note positions to seconds. */
class TempoMap(changes: List<Pair<Double, Double>>) {
    private val beats: DoubleArray
    private val secondsPerBeat: DoubleArray
    private val seconds: DoubleArray

    init {
        val byBeat = java.util.TreeMap<Double, Double>()
        byBeat[0.0] = 0.5
        for ((beat, spb) in changes) if (spb > 0) byBeat[maxOf(0.0, beat)] = spb
        beats = byBeat.keys.toDoubleArray()
        secondsPerBeat = byBeat.values.toDoubleArray()
        seconds = DoubleArray(beats.size)
        for (i in 1 until beats.size) {
            seconds[i] = seconds[i - 1] + (beats[i] - beats[i - 1]) * secondsPerBeat[i - 1]
        }
    }

    /** Where the tempo changes, in quarter notes. */
    val changes get() = beats.toList()

    /** 120 beats a minute from start to end is what files say that know no tempo. */
    val isUsual get() = beats.size == 1 && secondsPerBeat[0] == 0.5

    /** Seconds in a quarter note from [beat] on. */
    fun pace(beat: Double) = secondsPerBeat[indexIn(beats, beat)]

    /** The same music with every note value [factor] times as long. */
    fun stretched(factor: Double) = if (factor == 1.0) this else TempoMap(beats.indices.map { beats[it] * factor to secondsPerBeat[it] / factor })

    fun toSeconds(beat: Double): Double {
        val i = indexIn(beats, beat)
        return seconds[i] + (beat - beats[i]) * secondsPerBeat[i]
    }

    fun toBeats(second: Double): Double {
        val i = indexIn(seconds, second)
        return beats[i] + (second - seconds[i]) / secondsPerBeat[i]
    }

    private fun indexIn(values: DoubleArray, x: Double): Int {
        val found = values.binarySearch(x)
        return (if (found >= 0) found else -found - 2).coerceIn(0, values.size - 1)
    }
}

enum class Sort {
    SLUR, STACCATO, STACCATISSIMO, ACCENT, MARCATO, TENUTO, FERMATA, TRILL, TURN, MORDENT, PRALL, ROLL,
    /** Letters such as "mf" in [Mark.text]. */
    LOUDNESS, LOUDER, SOFTER,
    /** [Mark.text] is "treble" or "bass", from here on. */
    CLEF,
    /** Written an octave lower ("8va") or higher ("8vb") than it sounds. Two octaves are "15ma" and "15mb". */
    OCTAVE,
    /** The right pedal is down. */
    PEDAL,
    /** Words such as "Allegretto". */
    WORDS,
    /** Notes that share the time of others: "3:2" in [Mark.text] is a triplet. */
    TUPLET,
}

/** Something that a score prints beside its notes. [staff] is 0 for the upper one, places are in quarter notes. [track] is where it comes from. */
data class Mark(val sort: Sort, val staff: Int, val beat: Double, val end: Double = beat, val voice: Int = 0, val text: String = "", val track: Int = 0)

/** Quarter notes after which a printed pedal without an end stops blurring the music. */
private const val LONGEST_PEDAL = 8.0

/** Where the loudness of the notes comes from: only from the marks beside them, from a file that says it for whole passages, or from the fingers of a player. */
enum class Touch { MARKED, STEPS, PLAYED }

class Song(
    val title: String,
    /** Sorted by start time, then pitch. */
    val notes: List<Note>,
    val tracks: List<Track>,
    measures: List<Measure>,
    val tempo: TempoMap,
    /** The lengths of the notes say how keys were held, not how a score would write them. */
    val isLoose: Boolean = false,
    pedals: List<ClosedFloatingPointRange<Double>> = emptyList(),
    /** Slurs, dots, loudness and everything else that is printed around the notes. */
    val marks: List<Mark> = emptyList(),
    val touch: Touch = Touch.MARKED,
) {
    val measures = measures.withUpbeats()

    /** Seconds in which the right pedal is down, as it was played, or else as it is printed. Strings ring on until it comes up. */
    val pedals = pedals.ifEmpty { marks.filter { it.sort == Sort.PEDAL && it.end > it.beat }.map { tempo.toSeconds(it.beat)..tempo.toSeconds(minOf(it.end, it.beat + LONGEST_PEDAL)) }.sortedBy { it.start } }

    val duration: Double = notes.maxOfOrNull { it.end } ?: 0.0

    /** One-based bar number for a time in seconds. */
    fun measureAt(second: Double): Int {
        val beat = tempo.toBeats(second) + 1e-6
        val i = measures.binarySearchBy(beat) { it.beat }
        return (if (i >= 0) i + 1 else -i - 1).coerceAtLeast(1)
    }

    /** When to count, in seconds, with true for the first beat of a bar. */
    fun beats(): List<Pair<Double, Boolean>> = measures.flatMap { m ->
        val step = 4.0 / m.denominator * if (m.denominator >= 8 && m.numerator % 3 == 0 && m.numerator > 3) 3 else 1
        generateSequence(m.origin) { it + step }.takeWhile { it < m.beat + m.beats - 1e-6 }.filter { it > m.beat - 1e-6 }
            .map { tempo.toSeconds(it) to (it == m.beat && m.beats >= m.fullBeats - 1e-6) }
    }

    fun withPedals(pedals: List<ClosedFloatingPointRange<Double>>) = Song(title, notes, tracks, measures, tempo, isLoose, pedals, marks, touch)

    fun withTitle(title: String) = Song(title, notes, tracks, measures, tempo, isLoose, pedals, marks, touch)

    fun withNotes(changed: List<Note>) = Song(title, changed, tracks, measures, tempo, isLoose, pedals, marks, touch)

    fun withTracks(keep: Set<Int>) = Song(title, notes.filter { it.track in keep }, tracks, measures, tempo, isLoose, pedals, marks.filter { it.track in keep }, touch)

    /**
     * The tracks a pianist would most likely want: the piano ones, or everything
     * except drums when no track is a piano.
     */
    fun defaultTracks(): Set<Int> {
        val playable = tracks.filter { it.noteCount > 0 && !it.isDrums }
        return playable.filter { it.isPiano }.ifEmpty { playable }.map { it.index }.toSet()
    }
}

class SongFormatException(message: String) : Exception(message)

internal val noteOrder = compareBy<Note>({ it.start }, { it.pitch })

private val SHARP_NAMES = arrayOf("C", "C♯", "D", "D♯", "E", "F", "F♯", "G", "G♯", "A", "A♯", "B")

fun pitchName(pitch: Int) = SHARP_NAMES[pitch.mod(12)] + (pitch / 12 - 1)
