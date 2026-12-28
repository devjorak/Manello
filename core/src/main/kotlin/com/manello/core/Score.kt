package com.manello.core

/** A note head on the staff. [step] counts lines and spaces up from the middle line. */
class Head(val step: Int, val accidental: Int?, val finger: Int, val index: Int, val tiedToNext: Boolean, val isContinuation: Boolean)

/** Notes on one stem. [value] is 1 for a whole note, 2 half, 4 quarter, 8, 16 or 32. */
class Chord(
    val beat: Double, val beats: Double, val x: Double, val value: Int, val dots: Int, val heads: List<Head>,
    var stemUp: Boolean = true, var beam: Int = -1,
    /** Still held when the next notes on this staff come, so it has a stem of its own. */
    val isHeld: Boolean = false,
) {
    /** Set where two lines share a staff: the upper one points up, the lower one down. */
    internal var fixedStem = false
}

class Rest(val x: Double, val value: Int, val dots: Int)

class Bar(
    val number: Int, val measure: Measure, val x: Double, val width: Double, val showMeter: Boolean, val showKey: Boolean,
    /** Upper staff first. */
    val chords: List<List<Chord>>, val rests: List<List<Rest>>,
)

/**
 * A grand staff laid out in one long line. Distances are in staff spaces, the gap between two
 * staff lines. The right hand is on the upper staff.
 */
class Score(val bars: List<Bar>, private val anchors: DoubleArray, private val positions: DoubleArray) {
    val width = bars.lastOrNull()?.let { it.x + it.width } ?: 0.0

    /** Horizontal place of a moment, in quarter notes. */
    fun xAt(beat: Double): Double {
        if (anchors.isEmpty()) return 0.0
        val found = anchors.binarySearch(beat)
        val i = (if (found >= 0) found else -found - 2).coerceIn(0, maxOf(0, anchors.size - 2))
        if (anchors.size < 2) return positions[0]
        val u = (beat - anchors[i]) / (anchors[i + 1] - anchors[i])
        return positions[i] + (positions[i + 1] - positions[i]) * u.coerceIn(0.0, 1.0)
    }
}

object Engraver {
    /** Room on the left for the clefs and key signature. */
    const val HEADER = 9.0
    private const val BAR_PADDING = 1.6

    private class Piece(val index: Int, val beat: Double, val beats: Double, val continues: Boolean, val continued: Boolean)

    private val VALUES = listOf(
        Triple(4.0, 1, 0), Triple(3.0, 2, 1), Triple(2.0, 2, 0), Triple(1.5, 4, 1), Triple(1.0, 4, 0), Triple(0.75, 8, 1),
        Triple(2 / 3.0, 4, 0), Triple(0.5, 8, 0), Triple(0.375, 16, 1), Triple(1 / 3.0, 8, 0), Triple(0.25, 16, 0), Triple(1 / 6.0, 16, 0), Triple(0.125, 32, 0),
    )

    fun engrave(song: Song, notes: List<PlayedNote>): Score {
        val measures = song.measures
        val bars = ArrayList<Bar>()
        val anchors = ArrayList<Double>()
        val positions = ArrayList<Double>()
        val perBar = split(measures, notes, song.isLoose)
        var x = HEADER

        for ((m, measure) in measures.withIndex()) {
            val previous = measures.getOrNull(m - 1)
            val showMeter = previous == null || previous.numerator != measure.numerator || previous.denominator != measure.denominator
            val showKey = previous != null && previous.fifths != measure.fifths
            var left = x + BAR_PADDING + (if (showMeter) 2.4 else 0.0) + if (showKey) 1.0 + Math.abs(measure.fifths) else 0.0

            val pieces = perBar[m]
            val onsets = (pieces.map { it.beat } + measure.beat).distinct().sorted()
            anchors += measure.beat
            positions += left
            val place = HashMap<Double, Double>()
            for ((i, beat) in onsets.withIndex()) {
                place[beat] = left
                if (beat > anchors.last() + 1e-9) {
                    anchors += beat
                    positions += left
                }
                val gap = (onsets.getOrNull(i + 1) ?: (measure.beat + measure.beats)) - beat
                left += maxOf(2.6, 5.2 * Math.pow(gap, 0.62))
            }

            val chords = ArrayList<List<Chord>>()
            val rests = ArrayList<List<Rest>>()
            for (staff in 0..1) {
                val mine = pieces.filter { staffOf(notes[it.index]) == staff }
                val row = chordsFor(measure, mine, notes, staff, place)
                beam(row, measure)
                chords += row
                rests += restsFor(measure, mine, left, x) { b -> place[b] ?: place.entries.filter { it.key <= b }.maxByOrNull { it.key }?.value ?: x }
            }
            bars += Bar(m + 1, measure, x, left - x, showMeter, showKey, chords, rests)
            x = left
        }
        measures.lastOrNull()?.let {
            anchors += it.beat + it.beats
            positions += x
        }
        return Score(bars, anchors.toDoubleArray(), positions.toDoubleArray())
    }

    private fun staffOf(n: PlayedNote) = when (n.hand ?: n.note.writtenFor) {
        Hand.RIGHT -> 0
        Hand.LEFT -> 1
        null -> if (n.note.pitch >= 60) 0 else 1
    }

    /** Rounds notes to a readable grid and cuts them at bar lines. */
    private fun split(measures: List<Measure>, notes: List<PlayedNote>, isLoose: Boolean): List<List<Piece>> {
        val out = List(measures.size) { ArrayList<Piece>() }
        if (measures.isEmpty()) return out
        // Each beat is read in sixteenths or in triplets, whichever fits its notes better.
        val triplet = notes.groupBy { Math.floor(it.note.beat + 1e-6) }.mapValues { (beat, list) ->
            fun error(grid: Double) = list.sumOf { Math.abs((it.note.beat - beat) * grid - Math.round((it.note.beat - beat) * grid)) / grid }
            error(6.0) + 1e-6 < error(4.0) * 0.6
        }
        fun barAt(beat: Double) = measures.binarySearchBy(beat + 1e-6) { it.beat }.let { if (it >= 0) it else -it - 2 }.coerceIn(0, measures.size - 1)
        val grids = notes.map { if (triplet.getValue(Math.floor(it.note.beat + 1e-6))) 6.0 else 4.0 }
        val starts = DoubleArray(notes.size) { Math.round(notes[it].note.beat * grids[it]) / grids[it] }
        val ends = DoubleArray(notes.size) { maxOf(starts[it] + 1 / grids[it], Math.round((notes[it].note.beat + notes[it].note.beats) * grids[it]) / grids[it]) }
        if (isLoose) for (staff in 0..1) {
            val mine = notes.indices.filter { staffOf(notes[it]) == staff }
            if (mine.isEmpty()) continue
            val plain = Notation.plainLengths(
                DoubleArray(mine.size) { starts[mine[it]] }, DoubleArray(mine.size) { notes[mine[it]].note.beats }, IntArray(mine.size) { notes[mine[it]].note.pitch }, staff == 0,
            ) { beat -> measures[barAt(beat)].let { it.beat + it.beats } }
            for ((k, i) in mine.withIndex()) ends[i] = starts[i] + plain[k]
        }
        for (i in notes.indices) {
            var at = starts[i]
            val end = ends[i]
            var m = barAt(at)
            var first = true
            while (m < measures.size && at < end - 1e-6) {
                val stop = minOf(end, measures[m].beat + measures[m].beats)
                if (stop > at + 1e-6) {
                    out[m] += Piece(i, at, stop - at, stop < end - 1e-6 && m + 1 < measures.size, !first)
                    first = false
                }
                at = maxOf(at, stop)
                m++
            }
        }
        return out
    }

    private fun chordsFor(measure: Measure, pieces: List<Piece>, notes: List<PlayedNote>, staff: Int, place: Map<Double, Double>): List<Chord> {
        val shown = HashMap<Int, Int>()
        val onsets = pieces.map { it.beat }.distinct().sorted()
        val middle = if (staff == 0) 34 else 22 // B4 and D3, counted in white keys from C0
        val out = ArrayList<Chord>()
        for ((beat, group) in pieces.groupBy { it.beat }.toSortedMap()) {
            val next = onsets.firstOrNull { it > beat + 1e-6 } ?: (measure.beat + measure.beats)
            // Notes that sound on under the next ones are written with their full length.
            val (held, moving) = group.partition { it.beats - (next - beat) >= HELD }
            var beside = 0.0
            for (part in listOf(moving, held)) {
                if (part.isEmpty()) continue
                val isHeld = part === held
                val length = if (isHeld) part.minOf { it.beats } else minOf(part.maxOf { it.beats }, next - beat)
                val (value, dots) = valueOf(length)
                val heads = part.distinctBy { notes[it.index].note.pitch }.sortedBy { notes[it.index].note.pitch }.map { p ->
                    val n = notes[p.index]
                    val (white, alter) = n.note.writtenAlter?.let { spellAs(n.note.pitch, it) } ?: spell(n.note.pitch, measure.fifths)
                    val usual = shown[white] ?: keyAlter(white, measure.fifths)
                    val accidental = if (alter != usual && !p.continued) alter else null
                    if (accidental != null) shown[white] = alter
                    Head(white - middle, accidental, if (p.continued) 0 else n.finger, p.index, p.continues, p.continued)
                }
                // Two heads side by side need room when the lines are only a step apart.
                if (isHeld && moving.isNotEmpty() && heads.any { h -> out.last().heads.any { Math.abs(it.step - h.step) <= 1 } }) beside = 1.3
                val stemUp = heads.first().step + heads.last().step < 0
                out += Chord(beat, if (isHeld) length else next - beat, place.getValue(beat) + beside, value, dots, heads, stemUp, isHeld = isHeld)
            }
        }
        for (long in out) if (long.isHeld) {
            val under = out.filter { !it.isHeld && it.beat > long.beat - 1e-6 && it.beat < long.beat + long.beats - 1e-6 }
            if (under.isEmpty()) continue
            fun height(c: Chord) = (c.heads.first().step + c.heads.last().step) / 2.0
            long.stemUp = height(long) > under.map(::height).average()
            for (c in under) {
                c.stemUp = !long.stemUp
                c.fixedStem = true
            }
        }
        return out
    }

    /** Quarter notes by which a note has to outlast the next one to count as held. */
    private const val HELD = 0.49

    private fun valueOf(beats: Double): Pair<Int, Int> {
        val best = VALUES.firstOrNull { it.first <= beats + 1e-3 } ?: VALUES.last()
        return best.second to best.third
    }

    /** White key (counted from C0) and sharps or flats, spelled the way the key suggests. */
    internal fun spell(pitch: Int, fifths: Int): Pair<Int, Int> {
        var f = (pitch % 12) * 7 % 12
        while (f > fifths + 8) f -= 12
        while (f < fifths - 3) f += 12
        val letter = Math.floorMod(f + 1, 7) // F C G D A E B
        val alter = Math.floorDiv(f + 1, 7)
        val step = intArrayOf(3, 0, 4, 1, 5, 2, 6)[letter]
        val natural = intArrayOf(5, 0, 7, 2, 9, 4, 11)[letter]
        val octave = Math.floorDiv(pitch - alter - natural, 12) - 1
        return octave * 7 + step to alter
    }

    /** The white key that gives [pitch] once [alter] is applied, or null if there is none. */
    private fun spellAs(pitch: Int, alter: Int): Pair<Int, Int>? {
        val plain = pitch - alter
        if (alter !in -2..2 || Keyboard.isBlack(plain)) return null
        return Keyboard.whiteIndex(plain) - 7 to alter
    }

    /** What the key signature already does to this line or space. */
    private fun keyAlter(white: Int, fifths: Int): Int {
        val order = intArrayOf(3, 0, 4, 1, 5, 2, 6).indexOf(Math.floorMod(white, 7))
        return when {
            fifths > 0 && order < fifths -> 1
            fifths < 0 && 6 - order < -fifths -> -1
            else -> 0
        }
    }

    private fun beam(chords: List<Chord>, measure: Measure) {
        val unit = if (measure.denominator == 8 && measure.numerator % 3 == 0) 1.5 else 1.0
        chords.filter { it.value >= 8 && !it.isHeld }.groupBy { Math.floor((it.beat - measure.beat) / unit + 1e-6).toInt() }.forEach { (group, list) ->
            if (list.size < 2) return@forEach
            val up = list.firstOrNull { it.fixedStem }?.stemUp ?: (list.sumOf { it.heads.first().step + it.heads.last().step } < 0)
            for (c in list) {
                c.beam = group
                c.stemUp = up
            }
        }
    }

    private fun restsFor(measure: Measure, pieces: List<Piece>, right: Double, left: Double, x: (Double) -> Double): List<Rest> {
        if (pieces.isEmpty()) return listOf(Rest((left + right) / 2, 1, 0))
        val out = ArrayList<Rest>()
        var covered = measure.beat
        fun fill(until: Double) {
            var at = covered
            while (until - at > 0.12) {
                val v = VALUES.first { it.third == 0 && it.first <= until - at + 1e-3 || it == VALUES.last() }
                out += Rest(x(at), v.second, 0)
                at += v.first
            }
        }
        for (p in pieces.sortedBy { it.beat }) {
            if (p.beat > covered) fill(p.beat)
            covered = maxOf(covered, p.beat + p.beats)
        }
        fill(measure.beat + measure.beats)
        return out
    }
}
