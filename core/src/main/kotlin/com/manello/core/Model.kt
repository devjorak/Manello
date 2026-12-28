package com.manello.core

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
) {
    val duration get() = end - start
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
)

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

class Song(
    val title: String,
    /** Sorted by start time, then pitch. */
    val notes: List<Note>,
    val tracks: List<Track>,
    val measures: List<Measure>,
    val tempo: TempoMap,
) {
    val duration: Double = notes.maxOfOrNull { it.end } ?: 0.0

    /** One-based bar number for a time in seconds. */
    fun measureAt(second: Double): Int {
        val beat = tempo.toBeats(second) + 1e-6
        val i = measures.binarySearchBy(beat) { it.beat }
        return (if (i >= 0) i + 1 else -i - 1).coerceAtLeast(1)
    }

    fun withTracks(keep: Set<Int>) = Song(title, notes.filter { it.track in keep }, tracks, measures, tempo)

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
