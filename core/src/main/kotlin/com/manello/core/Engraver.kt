package com.manello.core

import kotlin.math.abs
import kotlin.math.pow

/** Lays a song out as sheet music for two hands, with the right hand on the upper staff. */
object Engraver {
    /** Columns of notes that still look well on one line. */
    private const val LONG_BAR = 44

    /** Room on the left for the clefs and key signature. */
    const val HEADER = 9.6
    private const val TINY = 1e-6

    fun engrave(song: Song, notes: List<PlayedNote>, hasFingers: Boolean = true): Score =
        Layout(song, if (hasFingers) notes else notes.map { PlayedNote(it.note, it.hand, 0, it.releaseAt) }).score()

    /** Breaks a score into lines that are [room] wide and spreads the bars, so that every line fills its page. */
    fun page(score: Score, room: Double): Page {
        val natural = DoubleArray(score.bars.size) { score.bars[it].width }
        val within = room - HEADER
        val breaks = breaks(natural, within)
        val widths = natural.copyOf()
        for ((k, line) in breaks.withIndex()) {
            val used = line.sumOf { natural[it] }
            // A short last line stays short.
            if (used < within && (k < breaks.size - 1 || used > within * 0.7)) for (i in line) widths[i] = natural[i] * within / used
        }
        val spread = Layout(score.song, score.notes, widths).score()
        return Page(spread, breaks.map { line -> line.map { spread.bars[it] } })
    }

    /** Chooses the lines so that none is much emptier than the others. */
    private fun breaks(widths: DoubleArray, within: Double): List<IntRange> {
        val best = DoubleArray(widths.size + 1) { Double.MAX_VALUE }
        val from = IntArray(widths.size + 1)
        best[0] = 0.0
        for (end in 1..widths.size) {
            var used = 0.0
            var start = end - 1
            while (start >= 0) {
                used += widths[start]
                if (used > within && start < end - 1) break
                val slack = if (used >= within || end == widths.size && used > within * 0.3) 0.0 else within / used - 1
                val cost = best[start] + slack * slack + 0.01
                if (cost < best[end]) {
                    best[end] = cost
                    from[end] = start
                }
                start--
            }
        }
        val out = ArrayList<IntRange>()
        var end = widths.size
        while (end > 0) {
            out += from[end] until end
            end = from[end]
        }
        return out.reversed()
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
    internal fun spellAs(pitch: Int, alter: Int): Pair<Int, Int>? {
        val plain = pitch - alter
        if (alter !in -2..2 || Keyboard.isBlack(plain)) return null
        return Keyboard.whiteIndex(plain) - 7 to alter
    }

    /** What the key signature already does to this line or space. */
    internal fun keyAlter(white: Int, fifths: Int): Int {
        val order = intArrayOf(3, 0, 4, 1, 5, 2, 6).indexOf(Math.floorMod(white, 7))
        return when {
            fifths > 0 && order < fifths -> 1
            fifths < 0 && 6 - order < -fifths -> -1
            else -> 0
        }
    }

    /** The room that is taken already, above and below a staff, for every quarter of a space along the line. */
    private class Room(width: Double) {
        private val top = DoubleArray((width * 4).toInt() + 40) { -2.0 }
        private val bottom = DoubleArray(top.size) { 2.0 }
        private fun cells(x1: Double, x2: Double) = (x1 * 4).toInt().coerceIn(0, top.size - 1)..(x2 * 4).toInt().coerceIn(0, top.size - 1)

        fun add(x1: Double, x2: Double, y1: Double, y2: Double) {
            for (i in cells(x1, x2)) {
                top[i] = minOf(top[i], y1)
                bottom[i] = maxOf(bottom[i], y2)
            }
        }

        /** The edge on one side: the highest point above, or the lowest below. */
        fun edge(x1: Double, x2: Double, isAbove: Boolean) = if (isAbove) cells(x1, x2).minOf { top[it] } else cells(x1, x2).maxOf { bottom[it] }
    }

    /** The part of a note that lies in one bar. */
    private class Piece(val index: Int, val from: Double, val to: Double, val continues: Boolean, val continued: Boolean)

    /** Keys that go down and up together. */
    private class Block(val from: Double, var to: Double, val pieces: List<Piece>)

    private class Voice(val line: Int, val blocks: List<Block>, /** Its number on its staff, or 0. */ val number: Int = 0, var tuplets: List<Tuplet> = emptyList())

    private class Octave(val from: Double, val to: Double, val shift: Int)

    private class Layout(private val song: Song, private val notes: List<PlayedNote>, /** What every bar has to fill. */ private val widths: DoubleArray? = null) {
        private val measures = song.measures.flatMap { parts(it) }
        private val numbers = measures.runningFold(0) { n, m -> if (m.before == 0.0) n + 1 else n }.drop(1)
        private val rhythms = measures.map { Rhythm(it) }
        private val starts = DoubleArray(notes.size)
        private val ends = DoubleArray(notes.size)
        private val staves = IntArray(notes.size) { staffOf(notes[it]) }
        private val clefs = List(2) { ArrayList<Pair<Double, Clef>>() }
        private val octaves = List(2) { ArrayList<Octave>() }

        /** The tuplets that the score prints, for each staff. Without them they have to be guessed. */
        private val printed = List(2) { staff ->
            song.marks.filter { it.sort == Sort.TUPLET && it.staff == staff && it.end > it.beat }.sortedBy { it.beat }.mapNotNull { m ->
                val (count, normal) = m.text.split(':').mapNotNull { it.toIntOrNull() }.takeIf { it.size == 2 && it[0] > 0 && it[1] > 0 } ?: return@mapNotNull null
                m.voice to Tuplet(m.beat, m.end - m.beat, count, normal)
            }
        }
        private val hasTuplets = printed.any { it.isNotEmpty() }

        private fun printedTuplets(staff: Int, voice: Int, from: Double, to: Double) =
            printed[staff].filter { (v, t) -> (v == voice || v == 0 || voice == 0) && t.beat >= from - 0.01 && t.end <= to + 0.01 }.map { it.second }.distinctBy { it.beat }

        /** The printed tuplets of a voice, and guesses for what is left over. */
        private fun tupletsOf(v: Voice, staff: Int, m: Int): List<Tuplet> {
            val spans = v.blocks.map { it.from to it.to }
            if (!hasTuplets) return rhythms[m].tuplets(spans)
            val known = printedTuplets(staff, v.number, measures[m].beat, measures[m].let { it.beat + it.beats }).toMutableList()
            fun isFree(from: Double, to: Double) = known.none { from < it.end - TINY && to > it.beat + TINY }
            // An arpeggio can pass from hand to hand inside one tuplet.
            val shared = printed[1 - staff].map { it.second }.filter { t ->
                t.beat >= measures[m].beat - TINY && t.end <= measures[m].let { it.beat + it.beats } + TINY && isFree(t.beat, t.end) &&
                    spans.flatMap { listOf(it.first, it.second) }.filter { it > t.beat + TINY && it < t.end - TINY }.let { edges ->
                        fun isOn(edge: Double, grid: Double) = abs(edge * grid - Math.round(edge * grid)) < 0.02
                        edges.any { !isOn(it - t.beat, 16.0) } && edges.all { isOn(it - t.beat, 2 * t.count / t.beats) }
                    }
            }.distinctBy { it.beat }
            known += shared.filterIndexed { i, t -> shared.take(i).none { it.end > t.beat + TINY } }
            val rest = spans.filter { isFree(it.first, it.second) }
            return (known + if (rest.isEmpty()) emptyList() else rhythms[m].tuplets(rest).filter { isFree(it.beat, it.end) }).sortedBy { it.beat }
        }

        /** Where every note is written, in order. */
        private val written = Array(notes.size) { ArrayList<Pair<Chord, Head>>(1) }
        private val bars = ArrayList<Bar>()
        private val curves = ArrayList<Curve>()
        private val spans = ArrayList<Rule>()
        private val anchors = ArrayList<Double>()
        private val positions = ArrayList<Double>()

        fun score(): Score {
            snap()
            val pieces = split()
            chooseClefs(pieces)
            var x = HEADER
            for (m in measures.indices) {
                val bar = bar(m, x, pieces[m])
                bars += bar
                x += bar.width
            }
            measures.lastOrNull()?.let {
                anchors += it.beat + it.beats
                positions += x
            }
            for (staff in 0..1) dress(staff, Room(x + 10))
            return Score(bars, anchors, positions, curves, spans, clefs, song, notes, ::shiftAt)
        }

        /** Cuts a cadenza that is too long for a line, where neither hand has a note or a tuplet that goes on. */
        private fun parts(bar: Measure): List<Measure> {
            val end = bar.beat + bar.beats
            val inside by lazy { notes.map { it.note }.filter { it.isPrinted && !it.isGrace && it.beat >= bar.beat - TINY && it.beat < end - TINY } }
            if (bar.beats < 2 || bar.beats < 5 && inside.size <= LONG_BAR) return listOf(bar)
            val onsets = inside.map { it.beat }.distinct().sorted()
            if (onsets.size <= LONG_BAR) return listOf(bar)
            val tuplets = song.marks.filter { it.sort == Sort.TUPLET && it.end > bar.beat && it.beat < end }
            val places = generateSequence(bar.beat + 0.5) { it + 0.5 }.takeWhile { it < end - 0.4 }.filter { at ->
                inside.none { it.beat < at - 0.01 && it.beat + it.beats > at + 0.01 } && tuplets.none { it.beat < at - 0.01 && it.end > at + 0.01 }
            }.toList()
            val cuts = arrayListOf(bar.beat)
            fun count(from: Double, to: Double) = onsets.count { it >= from - 0.01 && it < to - 0.01 }
            while (count(cuts.last(), end) > LONG_BAR) {
                val next = places.filter { it > cuts.last() + 0.01 && count(cuts.last(), it) >= 8 && count(it, end) >= 8 }
                cuts += next.lastOrNull { count(cuts.last(), it) <= LONG_BAR * 3 / 4 } ?: next.firstOrNull() ?: break
            }
            return (cuts + end).zipWithNext { a, b -> bar.copy(beat = a, beats = b - a, goesOn = b < end, before = a - bar.beat) }
        }

        private fun staffOf(n: PlayedNote) = when ((if (song.isLoose) null else n.note.writtenFor) ?: n.hand ?: n.note.writtenFor) {
            Hand.RIGHT -> 0
            Hand.LEFT -> 1
            null -> if (n.note.pitch >= 60) 0 else 1
        }

        private fun barAt(beat: Double) = measures.binarySearchBy(beat + TINY) { it.beat }.let { if (it >= 0) it else -it - 2 }.coerceIn(0, maxOf(0, measures.size - 1))

        // ---- When the notes are written ---------------------------------------------------------

        /** Puts the ends of notes on places that note values can reach. */
        private fun snap() {
            if (measures.isEmpty()) return
            if (hasTuplets) return snapToPrint()
            // Every beat gets the simplest division that its notes agree with.
            val cells = notes.filter { it.note.isPrinted }.groupBy { Math.floor(it.note.beat + 0.02) }.mapValues { (beat, list) ->
                val places = list.map { it.note.beat - beat }
                val apart = list.sortedBy { it.note.start }.zipWithNext().count { (a, b) -> b.note.beat - a.note.beat > 0.045 }
                (if (song.isLoose) LOOSE_GRIDS else EXACT_GRIDS).minByOrNull { (grid, price) ->
                    val merged = apart - places.map { Math.round(it * grid) }.distinct().size + 1
                    val off = places.sumOf { abs(it * grid - Math.round(it * grid)) / grid } / places.size
                    off * (if (song.isLoose) 1.0 else 30.0) + price + maxOf(0, merged) * 0.05
                }!!.first
            }
            fun near(beat: Double, grid: Int) = Math.round(beat * grid).toDouble() / grid
            for ((i, n) in notes.withIndex()) {
                if (!n.note.isPrinted) continue
                val grid = cells.getValue(Math.floor(n.note.beat + 0.02))
                starts[i] = near(n.note.beat, grid)
                val end = n.note.beat + n.note.beats
                // An end follows its own beat's division, or any plain one it hits.
                val endGrid = intArrayOf(cells[Math.floor(end + 0.02)] ?: 4, grid, 4, 3).minByOrNull { abs(near(end, it) - end) }!!
                ends[i] = if (n.note.isGrace) starts[i] else maxOf(starts[i] + 1.0 / grid, near(end, endGrid))
            }
            if (song.isLoose) for (staff in 0..1) {
                val mine = notes.indices.filter { staves[it] == staff }
                if (mine.isEmpty()) continue
                val plain = Notation.plainLengths(
                    DoubleArray(mine.size) { starts[mine[it]] }, DoubleArray(mine.size) { notes[mine[it]].note.beats }, IntArray(mine.size) { notes[mine[it]].note.pitch }, staff == 0,
                ) { beat -> measures[barAt(beat)].let { it.beat + it.beats } }
                for ((k, i) in mine.withIndex()) ends[i] = starts[i] + plain[k]
            }
        }

        /** Files round places to whole ticks. The tuplets of the score say which places are meant. */
        private fun snapToPrint() {
            for ((i, n) in notes.withIndex()) {
                if (!n.note.isPrinted) continue
                val measure = measures[barAt(n.note.beat + 0.01)]
                val mine = printedTuplets(staves[i], n.note.voice, measure.beat, measures.last().let { it.beat + it.beats })
                fun near(beat: Double, isEnd: Boolean): Double {
                    val t = mine.firstOrNull { if (isEnd) beat > it.beat + 0.01 && beat < it.end - 0.01 else beat > it.beat - 0.01 && beat < it.end - 0.01 }
                    if (t == null) return measures[barAt(beat + 0.01)].beat.let { bar ->
                        val plain = bar + Math.round((beat - bar) * 64) / 64.0
                        val thirds = bar + Math.round((beat - bar) * 48) / 48.0
                        if (abs(plain - beat) < 0.003) plain else if (abs(thirds - beat) < 0.003) thirds else beat
                    }
                    val stretch = t.count.toDouble() / t.normal
                    return t.beat + Math.round((beat - t.beat) * stretch * 64) / 64.0 / stretch
                }
                starts[i] = near(n.note.beat, false)
                ends[i] = if (n.note.isGrace) starts[i] else maxOf(starts[i] + 1.0 / 128, near(n.note.beat + n.note.beats, true))
            }
        }

        /** Cuts the notes at the bar lines. */
        private fun split(): List<List<Piece>> {
            val out = List(measures.size) { ArrayList<Piece>() }
            if (measures.isEmpty()) return out
            for (i in notes.indices) {
                if (!notes[i].note.isPrinted) continue
                if (notes[i].note.isGrace) {
                    out[barAt(starts[i])] += Piece(i, starts[i], starts[i], false, false)
                    continue
                }
                var at = starts[i]
                var m = barAt(at)
                var isFirst = true
                while (m < measures.size && at < ends[i] - TINY) {
                    val stop = minOf(ends[i], measures[m].beat + measures[m].beats)
                    if (stop > at + TINY) {
                        out[m] += Piece(i, at, stop, stop < ends[i] - TINY && m + 1 < measures.size, !isFirst)
                        isFirst = false
                    }
                    at = maxOf(at, stop)
                    m++
                }
            }
            return out
        }

        // ---- Clefs ------------------------------------------------------------------------------

        private fun white(i: Int): Int {
            val n = notes[i].note
            return (n.writtenAlter?.let { spellAs(n.pitch, it) } ?: spell(n.pitch, measures[barAt(starts[i])].fifths)).first
        }

        /** Takes the clefs of the score, or finds those that need the fewest extra lines. */
        private fun chooseClefs(pieces: List<List<Piece>>) {
            for (staff in 0..1) {
                val usual = if (staff == 0) Clef.TREBLE else Clef.BASS
                val own = song.marks.filter { it.staff == staff && it.sort == Sort.CLEF }.sortedBy { it.beat }
                for (m in song.marks.filter { it.staff == staff && it.sort == Sort.OCTAVE && it.end > it.beat }.sortedBy { it.beat }) {
                    val shift = when (m.text) {
                        "8va" -> 7
                        "8vb" -> -7
                        "15ma" -> 14
                        else -> -14
                    }
                    // Some scores write the sign again for every chord. One line goes on over the rests between them.
                    val last = octaves[staff].lastOrNull()
                    val goesOn = last?.shift == shift && notes.indices.none { staves[it] == staff && starts[it] > last.to - TINY && starts[it] < m.beat - TINY }
                    if (last != null && goesOn && m.beat - last.to <= 4) octaves[staff][octaves[staff].lastIndex] = Octave(last.from, maxOf(last.to, m.end), shift)
                    else octaves[staff] += Octave(m.beat, m.end, shift)
                }
                if (own.isNotEmpty()) {
                    if (own[0].beat > TINY) clefs[staff] += 0.0 to usual
                    for (m in own) (if (m.text == "bass") Clef.BASS else Clef.TREBLE).let { if (clefs[staff].lastOrNull()?.second != it) clefs[staff] += m.beat to it }
                    continue
                }
                val hasOctaves = octaves[staff].isNotEmpty()
                // One choice for every bar: a clef, and whether it is written an octave away.
                val choices = listOf(Clef.TREBLE to 0, Clef.BASS to 0, Clef.TREBLE to 7, Clef.BASS to -7)
                val costs = Array(measures.size) { DoubleArray(choices.size) }
                val before = Array(measures.size) { IntArray(choices.size) }
                for (m in measures.indices) {
                    val whites = pieces[m].filter { staves[it.index] == staff }.groupBy { it.from }.values.flatMap { chord -> chord.map { white(it.index) }.let { listOf(it.min(), it.max()) } }
                    for ((c, choice) in choices.withIndex()) {
                        val (clef, shift) = choice
                        var cost = whites.sumOf { maxOf(0.0, (abs(it - shift - clef.middle) - 7) / 2.0).pow(1.4) }
                        if (clef != usual) cost += 1.5
                        if (shift != 0) cost += 2.5
                        if (shift != 0 && hasOctaves) cost += 1000
                        // A sign that lifts notes makes no sense where they are low already.
                        if (shift > 0 && whites.any { it < clef.middle + 3 } || shift < 0 && whites.any { it > clef.middle - 3 }) cost += 1000
                        val previous = choices.indices.minByOrNull { p -> price(m, p, c, choices, costs) }!!
                        before[m][c] = previous
                        costs[m][c] = cost + if (m == 0) (if (clef != usual) 6.0 else 0.0) else price(m, previous, c, choices, costs)
                    }
                }
                var c = if (measures.isEmpty()) 0 else choices.indices.minByOrNull { costs.last()[it] }!!
                val chosen = IntArray(measures.size)
                for (m in measures.indices.reversed()) {
                    chosen[m] = c
                    c = before[m][c]
                }
                clefs[staff] += 0.0 to (if (measures.isEmpty()) usual else choices[chosen[0]].first)
                var m = 0
                while (m < chosen.size) {
                    val (clef, shift) = choices[chosen[m]]
                    if (clef != clefs[staff].last().second) clefs[staff] += measures[m].beat to clef
                    var end = m
                    while (end + 1 < chosen.size && choices[chosen[end + 1]].second == shift) end++
                    if (shift != 0) octaves[staff] += Octave(measures[m].beat, measures[end].beat + measures[end].beats, shift)
                    m = if (shift != 0) end + 1 else m + 1
                }
            }
        }

        private fun price(m: Int, from: Int, to: Int, choices: List<Pair<Clef, Int>>, costs: Array<DoubleArray>): Double {
            if (m == 0) return 0.0
            val (a, b) = choices[from] to choices[to]
            return costs[m - 1][from] + (if (a.first != b.first) 9.0 else 0.0) + if (a.second != b.second) 5.0 else 0.0
        }

        private fun clefAt(staff: Int, beat: Double) = clefs[staff].last { it.first <= beat + TINY }.second
        private fun shiftAt(staff: Int, beat: Double) = octaves[staff].firstOrNull { it.from <= beat + TINY && beat < it.to - TINY }?.shift ?: 0

        // ---- One bar ----------------------------------------------------------------------------

        private fun bar(m: Int, x: Double, pieces: List<Piece>): Bar {
            val measure = measures[m]
            val end = measure.beat + measure.beats
            val previous = measures.getOrNull(m - 1)
            val showMeter = previous == null || previous.numerator != measure.numerator || previous.denominator != measure.denominator
            val showKey = previous != null && previous.fifths != measure.fifths

            val chords = List(2) { ArrayList<Chord>() }
            val gaps = List(2) { ArrayList<Written>() }
            for (staff in 0..1) {
                val mine = pieces.filter { staves[it.index] == staff }
                val voices = voices(mine.filter { it.to > it.from }, end)
                for (v in voices) {
                    v.tuplets = tupletsOf(v, staff, m)
                    for (b in v.blocks) chords[staff] += write(b, v, m)
                }
                chords[staff] += graces(mine.filter { it.to == it.from }, measure)
                spell(chords[staff], measure, staff)
                // A full bar of silence gets one sign in its middle, a short one gets rests that count.
                if (mine.any { it.to > it.from } || measure.beats < measure.fullBeats - TINY) gaps[staff] += rests(voices, m)
            }

            // Every moment at which something starts gets a column. It is as wide as what stands in it.
            val changes = (0..1).map { s -> clefs[s].filter { it.first > measure.beat + TINY && it.first < end - TINY } }
            val columns = (chords.flatten().filter { !it.isGrace }.map { it.beat } + gaps.flatten().map { it.beat } + measure.beat).sorted()
                .fold(ArrayList<Double>()) { list, b -> list.apply { if (isEmpty() || b > last() + 1e-4) add(b) } }
            fun column(beat: Double) = columns.indexOfLast { it <= beat + 1e-4 }.coerceAtLeast(0)
            val left = DoubleArray(columns.size)
            val right = DoubleArray(columns.size) { 1.2 }
            for (staff in 0..1) for ((c, group) in chords[staff].groupBy { column(it.beat) }) {
                val main = group.filter { !it.isGrace }
                place(main)
                val room = main.flatMap { chord -> chord.heads.map { if (it.accidental != null) it.accidentalX else minOf(0.0, it.dx) } }.minOrNull() ?: 0.0
                var need = -room
                // Small notes stand before the big ones and their sharps and flats.
                for (g in group.filter { it.isGrace }.reversed()) {
                    place(listOf(g))
                    g.x = -(need + 1.45)
                    need = -g.x - g.heads.minOf { if (it.accidental != null) it.accidentalX else minOf(0.0, it.dx) }
                }
                if (changes[staff].any { column(it.first) == c }) need += 2.6
                left[c] = maxOf(left[c], need)
                for (chord in main) {
                    val dots = if (chord.dots > 0) 0.35 + 0.6 * chord.dots else 0.0
                    val flag = if (chord.value >= 8 && chord.stemUp) 0.9 else 0.0
                    right[c] = maxOf(right[c], chord.x + chord.heads.maxOf { it.dx } + chord.headWidth + maxOf(dots, flag))
                }
            }

            var at = x + 1.3
            if (showKey) at += 0.6 + maxOf(abs(measure.fifths), if (measure.fifths == 0) abs(previous!!.fifths) else 0)
            if (showMeter) at += if (maxOf(measure.numerator, measure.denominator) > 9) 4.2 else 2.6
            // A clef that changes at the next bar line stands before it.
            val tail = if ((0..1).any { s -> clefs[s].any { abs(it.first - end) < TINY } && m + 1 < measures.size }) 2.6 else 0.0
            at += left[0]
            val steps = DoubleArray(columns.size) { c ->
                val beats = (columns.getOrNull(c + 1) ?: end) - columns[c]
                maxOf(2.2, 5.2 * beats.pow(0.6), right[c] + 0.35 + (left.getOrNull(c + 1) ?: 0.4))
            }
            val wide = steps.sum()
            val spread = if (widths == null) 1.0 else maxOf(1.0, (x + widths[m] - tail - at) / wide)
            val place = DoubleArray(columns.size)
            for (c in columns.indices) {
                place[c] = at
                // The playhead passes over the small notes on its way.
                for (g in chords.flatten().filter { it.isGrace && column(it.beat) == c }.sortedBy { it.x }) {
                    val beat = song.tempo.toBeats(notes[g.heads[0].index].note.start)
                    if (beat < columns[c] - TINY && beat > (anchors.lastOrNull() ?: -1.0) + TINY && at + g.x > (positions.lastOrNull() ?: 0.0)) {
                        anchors += beat
                        positions += at + g.x
                    }
                }
                anchors += columns[c]
                positions += at
                at += steps[c] * spread
            }
            at += tail

            for (list in chords) for (c in list) c.x += place[column(c.beat)]
            val rests = (0..1).map { staff ->
                if (measure.before > 0 && pieces.none { staves[it.index] == staff && it.to > it.from }) emptyList()
                else if (gaps[staff].isEmpty() && pieces.none { staves[it.index] == staff && it.to > it.from }) listOf(Rest((place[0] + at) / 2 - 0.55, 1, 0, -1.0))
                else gaps[staff].map { r -> Rest(place[column(r.beat)], r.value, r.dots, if (r.value == 1) -1.0 else 0.0) }
            }
            val bar = Bar(numbers[m], measure, x, at - x, showMeter, showKey, chords, rests)
            if (showKey && measure.fifths == 0) bar.oldFifths = previous!!.fifths
            for (staff in 0..1) {
                for ((beat, clef) in changes[staff]) column(beat).let { bar.clefs[staff] += place[it] - left[it] to clef }
                if (m + 1 < measures.size) clefs[staff].firstOrNull { abs(it.first - end) < TINY }?.let { bar.clefs[staff] += at - 2.5 to it.second }
                stems(bar, staff, rhythms[m])
            }
            return bar
        }

        /** Sorts what one staff plays into one line, or two that go on at the same time. */
        private fun voices(pieces: List<Piece>, end: Double): List<Voice> {
            if (pieces.isEmpty()) return emptyList()
            fun height(list: List<Piece>) = list.map { notes[it.index].note.pitch }.average()
            if (pieces.all { notes[it.index].note.voice > 0 }) {
                val own = pieces.groupBy { notes[it.index].note.voice }.toSortedMap().entries.sortedByDescending { height(it.value) }
                return own.mapIndexed { i, (number, list) ->
                    // A note that sounds on while its own line moves is tied into the next chords.
                    val onsets = list.map { it.from }.distinct().sorted()
                    val parts = list.flatMap { p ->
                        val cuts = listOf(p.from) + onsets.filter { it > p.from + 0.02 && it < p.to - 0.02 } + p.to
                        cuts.zipWithNext { from, to -> Piece(p.index, from, to, p.continues || to < p.to, p.continued || from > p.from) }
                    }
                    val blocks = parts.groupBy { it.from }.toSortedMap().map { (from, chord) -> Block(from, chord.maxOf { it.to }, chord) }
                    for ((a, b) in blocks.zipWithNext()) a.to = minOf(a.to, b.from)
                    Voice(if (own.size == 1) 0 else if (i * 2 < own.size) 1 else 2, blocks, number)
                }
            }
            val blocks = pieces.groupBy { it.from to Math.round(it.to * 192) }.values.map { Block(it[0].from, it[0].to, it) }
                .sortedWith(compareBy({ it.from }, { -height(it.pieces) }))
            val lines = List(2) { ArrayList<Block>() }
            val single = ArrayList<Block>()
            fun meet(a: Block, b: Block) = a.from < b.to - TINY && b.from < a.to - TINY
            for ((i, b) in blocks.withIndex()) {
                val others = blocks.filterIndexed { j, o -> j != i && meet(o, b) }
                if (others.isEmpty()) {
                    single += b
                    continue
                }
                fun isFree(l: Int) = lines[l].lastOrNull().let { it == null || it.to <= b.from + TINY }
                val isUpper = height(b.pieces) >= others.map { height(it.pieces) }.average()
                val line = if (isUpper) 0 else 1
                when {
                    isFree(line) -> lines[line] += b
                    isFree(1 - line) -> lines[1 - line] += b
                    // Three at once. What was there first makes way, unless it starts here too.
                    lines[line].last().from < b.from - TINY -> {
                        lines[line].last().to = b.from
                        lines[line] += b
                    }
                    else -> lines[line].removeAt(lines[line].size - 1).let { old -> lines[line] += Block(old.from, minOf(old.to, b.to), (old.pieces + b.pieces).distinctBy { notes[it.index].note.pitch }) }
                }
            }
            return listOf(Voice(0, single), Voice(1, lines[0]), Voice(2, lines[1])).filter { it.blocks.isNotEmpty() }
        }

        /** Writes a block as one chord, or several tied ones where no single note value is long enough. */
        private fun write(b: Block, v: Voice, m: Int): List<Chord> {
            val parts = rhythms[m].cut(b.from, b.to, v.tuplets)
            // A key that is struck again while it is held shows the new stroke, and of two strokes at once the one that lasts.
            val pieces = b.pieces.sortedWith(compareBy({ notes[it.index].note.pitch }, { it.continued }, { !it.continues })).distinctBy { notes[it.index].note.pitch }
            return parts.mapIndexed { k, part ->
                val heads = pieces.map { p ->
                    val isContinuation = k > 0 || p.continued
                    // A note that was cut short here has nothing to be tied to.
                    val goesOn = k < parts.size - 1 || p.continues && b.to >= p.to - TINY
                    Head(white(p.index) - shiftAt(staves[p.index], part.beat) - clefAt(staves[p.index], part.beat).middle, null, if (isContinuation) 0 else notes[p.index].finger, p.index, goesOn, isContinuation)
                }
                Chord(part.beat, part.beats, part.value, part.dots, heads.sortedBy { it.step }, v.line, false, part.tuplet)
            }
        }

        private fun graces(pieces: List<Piece>, measure: Measure): List<Chord> = pieces.groupBy { it.from }.toSortedMap().flatMap { (beat, group) ->
            val strikes = group.groupBy { Math.round(notes[it.index].note.start * 500) }.toSortedMap().values
            strikes.map { chord ->
                val heads = chord.map { p -> Head(white(p.index) - shiftAt(staves[p.index], beat) - clefAt(staves[p.index], beat).middle, null, notes[p.index].finger, p.index, false, false) }
                Chord(minOf(beat, measure.beat + measure.beats - 0.01), 0.0, if (strikes.size == 1) 8 else 16, 0, heads.sortedBy { it.step }, 0, true, null).also { it.hasSlash = strikes.size == 1 }
            }
        }

        /** Finds which sharps, flats and naturals have to be written, from left to right, and keeps the result. */
        private fun spell(chords: MutableList<Chord>, measure: Measure, staff: Int) {
            val shown = HashMap<Int, Int>()
            val sorted = chords.sortedWith(compareBy({ it.beat }, { !it.isGrace }))
            chords.clear()
            for (group in sorted.groupBy { it.beat to it.isGrace }.values) {
                val now = HashMap<Int, Int>()
                fun name(n: Note) = n.writtenAlter?.let { spellAs(n.pitch, it) } ?: spell(n.pitch, measure.fifths)
                // Signs count for a line or space, whatever octave an "8va" makes of it.
                fun place(c: Chord, h: Head) = h.step + clefAt(staff, c.beat).middle
                val struck = group.flatMap { c -> c.heads.filter { !it.isContinuation }.map { place(c, it) to name(notes[it.index].note).second } }.distinct()
                val torn = struck.groupBy { it.first }.filter { it.value.size > 1 }.keys
                for (c in group) {
                    val heads = c.heads.map { h ->
                        val (white, alter) = name(notes[h.index].note)
                        val place = place(c, h)
                        val usual = shown[place] ?: keyAlter(white, measure.fifths)
                        val isNeeded = !h.isContinuation && (alter != usual || place in torn) && now[place] != alter
                        if (!h.isContinuation) now[place] = alter
                        Head(h.step, if (isNeeded) alter else null, h.finger, h.index, h.tiedToNext, h.isContinuation)
                    }
                    val done = Chord(c.beat, c.beats, c.value, c.dots, heads, c.line, c.isGrace, c.tuplet)
                    done.hasSlash = c.hasSlash
                    for (h in heads) written[h.index] += done to h
                    chords += done
                }
                shown += now
            }
            for (c in chords) c.stemUp = when {
                c.isGrace -> true
                c.line > 0 -> c.line == 1
                else -> c.heads.first().step + c.heads.last().step < 0
            }
            joinBeams(chords, measure)
        }

        /** Rests stand where nobody on the staff plays. */
        private fun rests(voices: List<Voice>, m: Int): List<Written> {
            val measure = measures[m]
            val out = ArrayList<Written>()
            val tuplets = voices.flatMap { it.tuplets }.distinctBy { it.beat }
            var covered = measure.beat
            fun fill(until: Double) {
                if (until - covered > 0.02) out += rhythms[m].cut(covered, until, tuplets, isRest = true)
            }
            for (b in voices.flatMap { it.blocks }.sortedBy { it.from }) {
                fill(b.from)
                covered = maxOf(covered, b.to)
            }
            fill(measure.beat + measure.beats)
            return out
        }

        // ---- Side by side -----------------------------------------------------------------------

        /** Sets heads that would touch beside each other, and accidentals before them, for chords at one moment. */
        private fun place(chords: List<Chord>) {
            for (c in chords) {
                c.x = 0.0
                val order = if (c.stemUp) c.heads else c.heads.reversed()
                var isAside = false
                for ((i, h) in order.withIndex()) {
                    isAside = i > 0 && !isAside && abs(h.step - order[i - 1].step) <= 1
                    h.dx = if (!isAside) 0.0 else if (c.stemUp) c.headWidth - 0.12 else -(c.headWidth - 0.12)
                }
            }
            val upper = chords.firstOrNull { it.line == 1 }
            val lower = chords.firstOrNull { it.line == 2 }
            if (upper != null && lower != null) {
                val space = upper.heads.first().step - lower.heads.last().step
                val sharesHead = space == 0 && (upper.value >= 4) == (lower.value >= 4) && upper.value > 1 && lower.value > 1 && upper.dots == lower.dots
                if (space < 2 && !sharesHead) lower.x += upper.headWidth + if (space < 0) 0.25 else -0.05
            }
            val marked = chords.flatMap { c -> c.heads.filter { it.accidental != null }.map { c to it } }.sortedByDescending { it.second.step }
            if (marked.isEmpty()) return
            val edge = chords.flatMap { c -> c.heads.map { c.x + it.dx } }.min()
            // From outside to inside, each in the first column where it does not touch another.
            val columns = ArrayList<MutableList<Int>>()
            val order = ArrayList<Pair<Chord, Head>>()
            var (a, b) = 0 to marked.size - 1
            while (a <= b) {
                order += marked[a++]
                if (a <= b) order += marked[b--]
            }
            val columnOf = order.associate { (_, h) ->
                val free = columns.indexOfFirst { col -> col.all { abs(it - h.step) >= 6 } }
                val col = if (free >= 0) free else columns.size.also { columns += ArrayList<Int>() }
                columns[col] += h.step
                h to col
            }
            val size = chords[0].scale
            val width = size * if (marked.any { it.second.accidental == -2 }) 1.75 else 1.12
            for ((c, h) in marked) h.accidentalX = edge - 0.12 - width * (columnOf.getValue(h) + 1) - c.x
        }

        // ---- Stems and beams --------------------------------------------------------------------

        private val groups = HashMap<Chord, Int>()
        private var groupCount = 0

        /** Groups the chords that share a beam, and turns their stems the same way. */
        private fun joinBeams(chords: List<Chord>, measure: Measure) {
            val rhythm = rhythms[barAt(measure.beat)]
            fun join(run: List<Chord>) {
                if (run.size < 2) return
                groupCount++
                val up = if (run[0].isGrace) true else if (run[0].line > 0) run[0].line == 1 else run.sumOf { it.heads.first().step + it.heads.last().step } < 0
                for (c in run) {
                    groups[c] = groupCount
                    c.stemUp = up
                    c.hasBeam = true
                }
            }
            for (run in chords.filter { it.isGrace }.groupBy { it.beat }.values) join(run)
            for (line in chords.filter { !it.isGrace }.groupBy { it.line }.values) {
                // Plain eighth notes can share a beam for two beats, quicker ones only within a beat.
                val quick = line.filter { it.value > 8 || it.tuplet != null }.map { Math.floor((it.beat - measure.origin) / rhythm.beat + TINY).toInt() }.toSet()
                val pair = when {
                    rhythm.beat > 1 -> 1
                    measure.numerator == 4 && measure.denominator == 4 || measure.numerator == 2 && measure.denominator == 2 -> 2
                    measure.numerator == 3 && measure.denominator == 4 -> 3
                    else -> 1
                }
                fun cell(c: Chord): Int {
                    val beat = Math.floor((c.beat - measure.origin) / rhythm.beat + TINY).toInt()
                    val wide = beat / pair * pair
                    return if ((wide until wide + pair).any { it in quick }) beat else -1 - wide
                }
                var run = ArrayList<Chord>()
                for (c in line) {
                    val last = run.lastOrNull()
                    if (last != null && (c.value < 8 || cell(c) != cell(last) || c.beat > last.beat + last.beats + 1e-3)) {
                        join(run)
                        run = ArrayList()
                    }
                    if (c.value >= 8) run += c
                }
                join(run)
            }
        }

        private fun levels(c: Chord) = when {
            c.value < 8 -> 0
            else -> Integer.numberOfTrailingZeros(c.value) - 2
        }

        /** The head that a stem leaves last, from where its length counts. */
        private fun near(c: Chord) = if (c.stemUp) c.heads.last().y else c.heads.first().y

        private fun stems(bar: Bar, staff: Int, rhythm: Rhythm) {
            for ((_, run) in bar.chords[staff].filter { it.hasBeam }.groupBy { groups.getValue(it) }) beam(bar, staff, run, rhythm)
            for (c in bar.chords[staff]) if (!c.hasBeam) {
                val way = if (c.stemUp) -1 else 1
                val length = (if (c.line > 0 && c.heads.last().step >= 3 == c.stemUp && abs(near(c)) > 1) 3.0 else 3.5) + maxOf(0, levels(c) - 2) * 0.75
                val tip = near(c) + way * length * c.scale
                // The stem of a note far outside reaches back to the middle line.
                c.tip = if (c.isGrace || c.line > 0) tip else if (c.stemUp) minOf(tip, 0.0) else maxOf(tip, 0.0)
            }
        }

        private fun beam(bar: Bar, staff: Int, run: List<Chord>, rhythm: Rhythm) {
            val up = run[0].stemUp
            val way = if (up) -1 else 1
            val size = run[0].scale
            val first = run.first()
            val last = run.last()
            val width = last.stemX - first.stemX
            // The beam follows the notes, but only half as steeply, and not at all when one inside sticks out.
            val rise = near(last) - near(first)
            val inner = run.drop(1).dropLast(1).map { near(it) * way }
            val isFlat = inner.any { it > maxOf(near(first) * way, near(last) * way) + 0.01 } || abs(rise) < 0.4
            val slope = if (isFlat || width < 0.1) 0.0 else Math.signum(rise) * minOf(abs(rise) * 0.5, 1.4, width * 0.22) / width
            var base = run.maxOf { c ->
                val least = 3.1 + maxOf(0, run.maxOf(::levels) - 2) * 0.7
                val tip = maxOf((near(c) + way * least * size) * way, if (c.isGrace || c.line > 0) -99.0 else 0.0)
                tip - slope * (c.stemX - first.stemX) * way
            } * way
            // Flat beams sit on a line or hang from it, so that they don't leave slivers of white.
            if (slope == 0.0 && abs(base) <= 2.5 && !first.isGrace) base = (if (up) Math.floor(base * 2) else Math.ceil(base * 2)) / 2
            fun yAt(x: Double) = base + slope * (x - first.stemX)
            for (c in run) c.tip = yAt(c.stemX)
            for (level in 0 until run.maxOf(::levels)) {
                val shift = -way * level * 0.75 * size
                var i = 0
                while (i < run.size) {
                    if (levels(run[i]) <= level) {
                        i++
                        continue
                    }
                    var j = i
                    // Thirty-seconds show the halves of their beat: only the outer beams go through.
                    fun isJoined(a: Chord, b: Chord) = level < 2 || a.tuplet != null || Math.floor((a.beat - bar.measure.origin) * 2 + TINY) == Math.floor((b.beat - bar.measure.origin) * 2 + TINY)
                    while (j + 1 < run.size && levels(run[j + 1]) > level && isJoined(run[j], run[j + 1])) j++
                    val from = run[i].stemX
                    val to = when {
                        j > i -> run[j].stemX
                        i == 0 -> from + 1.1 * size
                        i == run.size - 1 -> from - 1.1 * size
                        // A stub points to the note that it makes a beat with.
                        else -> {
                            val c = run[i]
                            val origin = c.tuplet?.beat ?: bar.measure.origin
                            val place = (c.beat - origin) / (c.beats * 2)
                            from + (if (abs(place - Math.round(place)) < 0.01) 1.1 else -1.1) * size
                        }
                    }
                    val (l, r) = minOf(from, to) - 0.06 to maxOf(from, to) + 0.06
                    bar.beams[staff] += Beam(l, yAt(l) + shift, r, yAt(r) + shift, -way * 0.5 * size)
                    i = j + 1
                }
            }
        }

        // ---- Everything around the notes --------------------------------------------------------

        private fun dress(staff: Int, room: Room) {
            val all = bars.flatMap { it.chords[staff] }
            for (bar in bars) {
                for (c in bar.chords[staff]) take(room, c)
                for (b in bar.beams[staff]) {
                    val steps = maxOf(1, ((b.x2 - b.x1) * 2).toInt())
                    for (i in 0..steps) (b.x1 + (b.x2 - b.x1) * i / steps).let { x -> (b.y1 + (b.y2 - b.y1) * i / steps).let { y -> room.add(x, x, minOf(y, y + b.thick), maxOf(y, y + b.thick)) } }
                }
                for (r in bar.rests[staff]) room.add(r.x, r.x + 1.2, r.y - 1.2, r.y + 1.2)
                for ((x, _) in bar.clefs[staff]) room.add(x, x + 2.0, -3.0, 2.8)
            }
            numbers(staff, room)
            ties(staff, room)
            val marks = song.marks.filter { it.staff == staff }
            articulate(staff, room, all, marks)
            // A slur starts right at its first note and ends at its last, and goes over the numbers between them.
            val ends = slurEnds(all, marks)
            fingers(staff, room) { it !in ends }
            slurs(staff, room, all, marks)
            fingers(staff, room) { it in ends }
            ornaments(staff, room, all, marks)
            octaveLines(staff, room)
            loudness(staff, room, marks)
            pedals(room, marks)
            words(staff, room, marks)
            for (bar in bars) {
                if (staff == 0) bar.numberY = minOf(-3.0, room.edge(bar.x - 0.4, bar.x + 1.6, true) - 0.7)
                bar.above[staff] = maxOf(3.0, -room.edge(bar.x, bar.x + bar.width, true), if (staff == 0) 0.8 - bar.numberY else 0.0)
                bar.below[staff] = maxOf(3.0, room.edge(bar.x, bar.x + bar.width, false))
            }
        }

        private fun take(room: Room, c: Chord) {
            for (h in c.heads) {
                room.add(c.x + h.dx, c.x + h.dx + c.headWidth, h.y - 0.5, h.y + 0.5)
                if (h.accidental != null) room.add(c.x + h.accidentalX, c.x + h.accidentalX + 0.9, h.y - 1.3, h.y + if (h.accidental < 0) 0.7 else 1.3)
            }
            if (c.value > 1) {
                room.add(c.stemX, c.stemX, minOf(c.tip, near(c)), maxOf(c.tip, near(c)))
                if (c.value >= 8 && !c.hasBeam) if (c.stemUp) room.add(c.stemX, c.stemX + 1.0, c.tip, c.tip + 2) else room.add(c.stemX, c.stemX + 1.0, c.tip - 2, c.tip)
            }
        }

        /** The numbers of triplets and their kin, with a bracket where no beam holds them together. */
        private fun numbers(staff: Int, room: Room) {
            var lastSeen = -9
            var run = 0
            var count = 0
            for ((m, bar) in bars.withIndex()) {
                val here = bar.chords[staff].filter { it.tuplet != null }.groupBy { it.tuplet!! }
                if (here.isEmpty()) continue
                val kinds = here.keys.map { it.count }.distinct()
                // After two bars of the same, everybody knows.
                run = if (lastSeen == m - 1 && kinds == listOf(count)) run + 1 else 0
                lastSeen = m
                count = kinds.singleOrNull() ?: -1
                if (run >= 2) continue
                for ((t, chords) in here) {
                    val list = chords.sortedBy { it.beat }
                    val up = if (list[0].line > 0) list[0].line == 1 else list.count { it.stemUp } * 2 >= list.size
                    val isBeamed = list.size > 1 && list.all { it.hasBeam } && list.map { groups[it] }.distinct().size == 1 && bar.chords[staff].count { groups[it] == groups[list[0]] } == list.size
                    val x1 = list.first().x
                    val x2 = list.last().x + 1.18
                    val way = if (up) -1 else 1
                    val middle = (x1 + x2) / 2
                    if (isBeamed) {
                        val y = room.edge(middle - 0.6, middle + 0.6, up) + way * 1.0
                        bar.signs[staff] += Sign("${t.count}", middle, y, Ink.NUMBER)
                        room.add(middle - 0.6, middle + 0.6, y - 0.8, y + 0.8)
                    } else {
                        val y = room.edge(x1, x2, up) + way * 1.0
                        bar.signs[staff] += Sign("${t.count}", middle, y, Ink.NUMBER)
                        val half = if (t.count > 9) 1.1 else 0.75
                        if (x2 - x1 > 3) {
                            bar.rules += Rule(staff, x1, y, middle - half, y)
                            bar.rules += Rule(staff, middle + half, y, x2, y)
                            bar.rules += Rule(staff, x1, y, x1, y - way * 0.6)
                            bar.rules += Rule(staff, x2, y, x2, y - way * 0.6)
                        }
                        room.add(x1, x2, y - 0.7, y + 0.7)
                    }
                }
            }
        }

        /** One curve from every head to the next one of the same note, so that the two are joined. */
        private fun ties(staff: Int, room: Room) {
            for (i in notes.indices) {
                if (staves[i] != staff) continue
                val places = written[i]
                for (k in 0 until places.size - 1) {
                    val (a, h) = places[k]
                    val (b, g) = places[k + 1]
                    if (!h.tiedToNext || !g.isContinuation) continue
                    val order = a.heads.indexOf(h)
                    val above = when {
                        a.line > 0 -> a.line == 1
                        a.heads.size == 1 -> !a.stemUp
                        // The upper half of a chord curves up, the lower half down.
                        a.heads.size % 2 == 1 && order == a.heads.size / 2 -> !a.stemUp
                        else -> order >= a.heads.size / 2
                    }
                    val way = if (above) -1 else 1
                    val isOuter = if (above) order == a.heads.size - 1 else order == 0
                    // Outside a chord the curve grows out of the head itself. Inside, it starts right beside it.
                    val right = a.x + h.dx + a.headWidth
                    val left = b.x + g.dx
                    val x1 = if (isOuter) right - a.headWidth * 0.36 else right + 0.12 + if (a.dots > 0) 0.6 * a.dots else 0.0
                    val x2 = if (isOuter) left + b.headWidth * 0.36 else left - 0.12
                    val y = h.y + way * if (isOuter) 0.62 else 0.22
                    val end = if (g.step == h.step) y else g.y + way * if (isOuter) 0.62 else 0.22
                    var bend = way * (0.42 + (x2 - x1) * 0.055).coerceIn(0.55, 1.35)
                    // The middle of the arch must not melt into a staff line.
                    val crest = y + bend * 0.75
                    if (abs(crest) < 2.2 && abs(crest - Math.round(crest)) < 0.18) bend += way * 0.32
                    val c = Curve(staff, x1, y, maxOf(x2, x1 + 0.8), end, bend, true, i, i)
                    curves += c
                    for (s in 0..8) (c.x1 + (c.x2 - c.x1) * s / 8).let { x -> room.add(x, x, c.yAt(s / 8.0) - 0.15, c.yAt(s / 8.0) + 0.15) }
                }
            }
        }

        private fun chordAt(chords: List<Chord>, mark: Mark, beat: Double = mark.beat): Chord? {
            val from = chords.binarySearchBy(beat - 0.03) { it.beat }.let { if (it >= 0) it else -it - 1 }
            var best: Chord? = null
            var i = maxOf(0, from - 3)
            while (i < chords.size && chords[i].beat <= beat + 0.03) {
                val c = chords[i++]
                if (c.isGrace || abs(c.beat - beat) > 0.03 || c.heads.all { it.isContinuation }) continue
                val isMine = mark.voice == 0 || c.heads.any { notes[it.index].note.voice == mark.voice }
                if (best == null || isMine) best = c
                if (isMine && mark.voice > 0) break
            }
            return best
        }

        private fun barOf(c: Chord) = bars[barAt(c.beat)]

        /** Dots and wedges sit right at the heads, away from the stem. */
        private fun articulate(staff: Int, room: Room, all: List<Chord>, marks: List<Mark>) {
            for (m in marks.filter { it.sort in ARTICULATIONS }.sortedBy { ARTICULATIONS.indexOf(it.sort) }.distinctBy { Triple(it.sort, it.beat, it.voice) }) {
                val c = chordAt(all, m) ?: continue
                val above = if (c.line > 0) c.line == 1 else !c.stemUp || m.sort == Sort.MARCATO
                val way = if (above) -1 else 1
                val x = c.x + 0.59
                var y = room.edge(x - 0.5, x + 0.5, above).let { edge -> if (above) minOf(edge, 99.0) else edge }
                val own = if (above) c.heads.last().y - 0.5 else c.heads.first().y + 0.5
                val isStemSide = above == c.stemUp && c.value > 1
                // A dot may stand inside the staff, in the next free space.
                if (m.sort == Sort.STACCATO && !isStemSide && own * way < 2 && abs(y) <= 2.01) {
                    y = own + way * 0.5
                    if (abs(y) < 2.2 && abs(y - Math.round(y)) < 0.2) y += way * 0.5
                } else y = (if (isStemSide) c.tip else if (abs(y) <= 2.01) way * maxOf(2.0, own * way) else y) + way * 0.55
                barOf(c).signs[staff] += Sign(SIGNS.getValue(m.sort).let { if (above) it.first else it.second }, x, y, Ink.MUSIC)
                room.add(x - 0.6, x + 0.6, y - 0.4 - if (above && m.sort != Sort.STACCATO) 0.6 else 0.0, y + 0.4 + if (!above && m.sort != Sort.STACCATO) 0.6 else 0.0)
            }
        }

        private fun slurEnds(all: List<Chord>, marks: List<Mark>) =
            marks.filter { it.sort == Sort.SLUR }.flatMap { listOf(chordAt(all, it), chordAt(all, it, it.end)) }.filterNotNull().toSet()

        /** Long curves over the notes that belong together. They clear every note, and the fingers beside it. */
        private fun slurs(staff: Int, room: Room, all: List<Chord>, marks: List<Mark>) {
            for (m in marks.filter { it.sort == Sort.SLUR && it.end > it.beat + 0.01 }.sortedBy { it.end - it.beat }) {
                val a = chordAt(all, m) ?: continue
                val b = chordAt(all, m, m.end) ?: continue
                if (b.x <= a.x + 0.5) continue
                val inside = all.filter { it.x >= a.x && it.x <= b.x && !it.isGrace && (m.voice == 0 || it.heads.any { h -> notes[h.index].note.voice == m.voice }) }
                val above = when {
                    a.line > 0 -> a.line == 1
                    b.line > 0 -> b.line == 1
                    else -> !inside.all { it.stemUp }
                }
                val way = if (above) -1 else 1
                fun hold(c: Chord, isStart: Boolean): Pair<Double, Double> {
                    val isStemSide = above == c.stemUp && c.value > 1
                    val x = if (isStemSide) c.stemX + (if (isStart) 0.3 else -0.3) else c.x + 0.59
                    val y = if (isStemSide) c.tip + way * 0.45 else room.edge(c.x + 0.2, c.x + 0.9, above).let { edge ->
                        val own = if (above) c.heads.last().y else c.heads.first().y
                        // Inside the staff it may start right at the head.
                        if (abs(edge) <= 2.01) own + way * 0.85 else edge + way * 0.35
                    }
                    return x to y
                }
                var (x1, y1) = hold(a, true)
                var (x2, y2) = hold(b, false)
                if (x2 - x1 < 1.2) continue
                val length = x2 - x1
                // A slur is never as steep as a jump.
                val steep = length * 0.35 + 1.5
                if (abs(y2 - y1) > steep) if ((y1 - y2) * way > 0) y2 = y1 - way * steep else y1 = y2 - way * steep
                val least = minOf(0.7 + length * 0.07, 2.6)
                val most = minOf(1.1 + length * 0.17, 4.5)
                var bend = least
                repeat(4) {
                    bend = least
                    val lift = doubleArrayOf(0.0, 0.0)
                    var s = x1 + 0.4
                    while (s < x2 - 0.3) {
                        val u = (s - x1) / length
                        val arch = 3 * u * (1 - u)
                        val over = (room.edge(s - 0.1, s + 0.1, above) + way * 0.4 - (y1 + (y2 - y1) * u)) * way
                        bend = maxOf(bend, minOf(over / arch, most))
                        // What bending can't reach is reached by raising the end that is nearer.
                        val side = if (u < 0.5) 0 else 1
                        lift[side] = maxOf(lift[side], (over - most * arch) / if (side == 0) 1 - u else u)
                        s += 0.5
                    }
                    y1 += way * minOf(lift[0], 4.0)
                    y2 += way * minOf(lift[1], 4.0)
                }
                val c = Curve(staff, x1, y1, x2, y2, way * bend, false)
                curves += c
                val steps = (length * 2).toInt().coerceIn(6, 400)
                for (i in 0..steps) (i / steps.toDouble()).let { u -> room.add(x1 + length * u, x1 + length * u, c.yAt(u) - 0.2, c.yAt(u) + 0.2) }
            }
        }

        /** Finger numbers, on the outside of the hand that plays. */
        private fun fingers(staff: Int, room: Room, which: (Chord) -> Boolean) {
            for (bar in bars) for (c in bar.chords[staff]) if (which(c)) {
                val above = if (c.line > 0) c.line == 1 else staff == 0
                val way = if (above) -1 else 1
                val shown = c.heads.filter { it.finger > 0 }.let { if (above) it else it.reversed() }
                val half = if (c.isGrace) 0.5 else 0.72
                val x = c.x + c.headWidth / 2
                for (h in shown) {
                    val y = room.edge(x - 0.6, x + 0.6, above) + way * (half + 0.25)
                    bar.signs[staff] += Sign("${h.finger}", x, y, if (c.isGrace) Ink.SMALL_FINGER else Ink.FINGER, notes[h.index].hand)
                    room.add(x - 0.5, x + 0.5, y - half, y + half)
                }
            }
        }

        private fun ornaments(staff: Int, room: Room, all: List<Chord>, marks: List<Mark>) {
            for (m in marks) {
                if (m.sort == Sort.ROLL) {
                    val c = chordAt(all, m) ?: continue
                    val x = c.x + c.heads.minOf { if (it.accidental != null) it.accidentalX else minOf(0.0, it.dx) } - 0.65
                    barOf(c).rules += Rule(staff, x, c.heads.last().y - 0.6, x, c.heads.first().y + 0.6, Line.WAVE)
                    continue
                }
                val sign = ORNAMENTS[m.sort] ?: continue
                val c = chordAt(all, m) ?: continue
                val above = c.line != 2
                val x = c.x + 0.59
                val y = room.edge(x - 1.0, x + 1.0, above) + if (above) -0.45 else 1.6
                barOf(c).signs[staff] += Sign(if (above) sign.first else sign.second, x, y, Ink.MUSIC)
                room.add(x - 1.1, x + 1.1, y - 1.6, y + 0.2)
            }
        }

        private fun octaveLines(staff: Int, room: Room) {
            for (o in octaves[staff]) {
                val under = bars.flatMap { b -> if (b.measure.beat + b.measure.beats <= o.from || b.measure.beat >= o.to) emptyList() else b.chords[staff] }.filter { it.beat >= o.from - TINY && it.beat < o.to - TINY }
                if (under.isEmpty()) continue
                val above = o.shift > 0
                val way = if (above) -1 else 1
                val x1 = under.minOf { it.x }
                val x2 = under.maxOf { it.x } + 1.6
                val y = room.edge(x1, x2, above) + way * 1.1
                val sign = when (o.shift) {
                    7 -> "\uE511"
                    -7 -> "\uE51C"
                    14 -> "\uE515"
                    else -> "\uE51D"
                }
                bars[barAt(under[0].beat)].signs[staff] += Sign(sign, x1 + 0.9, y + 0.6, Ink.MUSIC)
                spans += Rule(staff, minOf(x1 + 2.7, x2), y, x2, y, Line.DASHED)
                spans += Rule(staff, x2, y, x2, y - way * 0.9)
                room.add(x1 - 0.5, x2 + 0.2, y - 0.9, y + 0.9)
            }
        }

        private fun xOf(beat: Double) = placeOf(anchors, positions, beat)

        /** The words over the staff, such as "Allegretto". */
        private fun words(staff: Int, room: Room, marks: List<Mark>) {
            var last = -99.0
            for (m in marks.filter { it.sort == Sort.WORDS }.sortedBy { it.beat }) {
                val half = m.text.length * 0.42
                val x = maxOf(xOf(m.beat), last + 0.8) + half
                val y = room.edge(x - half, x + half, true) - 1.6
                bars[barAt(m.beat)].signs[staff] += Sign(m.text, x, y, Ink.WORDS)
                room.add(x - half, x + half, y - 1.0, y + 1.0)
                last = x + half
            }
        }

        /** "Ped." where the right foot goes down, and a star where it comes up. */
        private fun pedals(room: Room, marks: List<Mark>) {
            val steps = marks.filter { it.sort == Sort.PEDAL }.sortedBy { it.beat }
            for ((i, m) in steps.withIndex()) {
                val x1 = xOf(m.beat) + 0.9
                val next = steps.getOrNull(i + 1)?.let { xOf(it.beat) } ?: Double.MAX_VALUE
                val x2 = minOf(xOf(m.end) + 0.2, next - 1.9)
                val hasStar = x2 > x1 + 2.6
                val right = if (hasStar) x2 + 0.8 else x1 + 1.9
                val y = maxOf(4.4, room.edge(x1 - 1.3, right, false) + 2.0)
                bars[barAt(m.beat)].signs[1] += Sign("\uE650", x1, y, Ink.SMALL_MUSIC)
                if (hasStar) bars[barAt(m.beat)].signs[1] += Sign("\uE655", x2, y, Ink.SMALL_MUSIC)
                room.add(x1 - 1.4, right, y - 1.6, y + 0.3)
            }
        }

        /** Voices that grow louder or softer together share one hairpin, the longest. */
        private val hairpins: List<Mark> by lazy {
            val kept = ArrayList<Mark>()
            for (m in song.marks.filter { (it.sort == Sort.LOUDER || it.sort == Sort.SOFTER) && it.end > it.beat }.sortedWith(compareBy({ it.beat - it.end }, { it.staff }))) {
                if (kept.none { it.sort == m.sort && minOf(it.end, m.end) - maxOf(it.beat, m.beat) > 0.7 * (m.end - m.beat) }) kept += m
            }
            kept
        }

        /** Loudness is written between the staves, or under the lower one. */
        private fun loudness(staff: Int, room: Room, marks: List<Mark>) {
            val taken = ArrayList<ClosedFloatingPointRange<Double>>()
            for (m in marks) if (m.sort == Sort.LOUDNESS) {
                val text = m.text.map { LETTERS[it] ?: return@map "" }.joinToString("")
                if (text.isEmpty()) continue
                val x = xOf(m.beat) + 0.5
                val half = 0.5 + 0.62 * m.text.length
                val y = maxOf(3.9, room.edge(x - half, x + half, false) + 2.0)
                bars[barAt(m.beat)].signs[staff] += Sign(COMBINED[m.text] ?: text, x, y, Ink.MUSIC)
                room.add(x - half, x + half, y - 1.7, y + 0.6)
                taken += x - half..x + half
            }
            for (m in hairpins) if (m.staff == staff) {
                var x1 = xOf(m.beat)
                var x2 = xOf(m.end) - 0.4
                for (t in taken) {
                    if (x1 in t) x1 = t.endInclusive + 0.2
                    if (x2 in t) x2 = t.start - 0.2
                }
                if (x2 - x1 < 1.5) continue
                val y = maxOf(3.4, room.edge(x1, x2, false) + 0.9)
                val (open, shut) = if (m.sort == Sort.LOUDER) x2 to x1 else x1 to x2
                for (side in intArrayOf(-1, 1)) spans += Rule(staff, shut, y, open, y + side * 0.6)
                room.add(x1, x2, y - 0.7, y + 0.7)
            }
        }
    }

    /** Divisions of a beat with what it costs to use them. */
    private val EXACT_GRIDS = listOf(1, 2, 4, 3, 8, 6, 16, 12, 5, 24, 32, 7, 10, 9, 14, 20, 11, 13, 15, 18, 28, 48, 17, 19, 21, 22, 23, 25, 26, 27, 30, 36, 40).mapIndexed { i, n -> n to i * 0.0004 }
    private val LOOSE_GRIDS = listOf(4 to 0.0, 3 to 0.012, 6 to 0.022, 8 to 0.03, 12 to 0.05)

    private val ARTICULATIONS = listOf(Sort.STACCATO, Sort.STACCATISSIMO, Sort.TENUTO, Sort.ACCENT, Sort.MARCATO)

    /** Signs of the music font, to use above and below the notes. */
    private val SIGNS = mapOf(
        Sort.STACCATO to ("\uE4A2" to "\uE4A3"), Sort.STACCATISSIMO to ("\uE4A6" to "\uE4A7"), Sort.TENUTO to ("\uE4A4" to "\uE4A5"),
        Sort.ACCENT to ("\uE4A0" to "\uE4A1"), Sort.MARCATO to ("\uE4AC" to "\uE4AD"),
    )
    private val ORNAMENTS = mapOf(
        Sort.FERMATA to ("\uE4C0" to "\uE4C1"), Sort.TRILL to ("\uE566" to "\uE566"), Sort.TURN to ("\uE567" to "\uE567"),
        Sort.MORDENT to ("\uE56D" to "\uE56D"), Sort.PRALL to ("\uE56C" to "\uE56C"),
    )
    private val LETTERS = mapOf('p' to "\uE520", 'm' to "\uE521", 'f' to "\uE522", 'r' to "\uE523", 's' to "\uE524", 'z' to "\uE525")
    private val COMBINED = mapOf(
        "ppp" to "\uE52A", "pp" to "\uE52B", "mp" to "\uE52C", "mf" to "\uE52D", "ff" to "\uE52F", "fff" to "\uE530",
        "fp" to "\uE534", "sf" to "\uE536", "sfz" to "\uE539", "sffz" to "\uE53B", "rfz" to "\uE53D",
    )
}
