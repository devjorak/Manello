package com.manello.core

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.pow
import kotlin.math.sin

/**
 * Plays a score the way it asks to be played, and not like a machine: loudness marks and the hairpins between them,
 * accents, "rit." and "a tempo", fermatas, slurs that breathe, and a melody that sings above what goes with it.
 *
 * Everything that is printed is obeyed. What no score prints, such as the small freedom of a phrase, is as large as [style] says.
 */
class Performance(private val style: Style = Style()) {
    enum class Tune { TOP, LOW, EVEN }

    class Style(
        /** How freely a person plays this, from 0, which is a machine, to 1: how much the beat bends within a phrase, and how the hands breathe. */
        val rubato: Double = 0.0,
        /** How loud a score begins that doesn't say, as a velocity. */
        val level: Int = 70,
        /** Which line leads. All are alike in a fugue or an invention. */
        val tune: Tune = Tune.TOP,
        /** How much of its speed the music loses in the last bars. */
        val ending: Double = 0.0,
    ) {
        companion object {
            /** "0.6 60 TOP 0.2" */
            fun read(text: String): Style {
                val parts = text.trim().split(Regex("\\s+"))
                return Style(parts[0].toDouble(), parts[1].toInt(), Tune.valueOf(parts[2]), parts[3].toDouble())
            }
        }
    }

    /** [timed] is false for music whose own timing should stay. */
    fun play(song: Song, timed: Boolean = true): Song {
        if (song.notes.isEmpty()) return song
        val moved = if (timed) Pace.retime(song, tempo(song)) else song
        // Somebody's own playing already has its touch.
        if (song.touch == Touch.PLAYED) return moved
        return moved.withNotes(touch(moved, phrase(moved, loudness(moved))).sortedWith(noteOrder))
    }

    private var known: Pair<Song, List<Phrase>>? = null

    /** The phrases don't move when the tempo does, so they are found once. */
    private fun phrases(song: Song): List<Phrase> {
        known?.let { (s, p) -> if (s.marks === song.marks && s.notes.size == song.notes.size) return p }
        val leads = leaders(song)
        return Phrasing.of(song, song.notes.filterIndexed { i, _ -> leads[i] }).also { known = song to it }
    }

    // Time

    private fun List<Measure>.at(beat: Double) = binarySearchBy(beat + 1e-6) { it.beat }.let { getOrNull(if (it >= 0) it else -it - 2) } ?: first()

    /** How much of the written speed is left in every quarter of a beat. */
    internal fun tempo(song: Song): DoubleArray {
        val last = song.measures.last().let { it.beat + it.beats }
        val f = DoubleArray((last / CELL).toInt() + 1) { 1.0 }
        fun over(from: Double, to: Double, factor: (Double) -> Double) {
            for (i in (from / CELL).toInt().coerceAtLeast(0) until Math.ceil(to / CELL).toInt().coerceAtMost(f.size)) f[i] *= factor((((i + 0.5) * CELL - from) / (to - from)).coerceIn(0.0, 1.0))
        }

        /** The file changes the speed here by itself. */
        fun isDone(from: Double, to: Double) = song.tempo.changes.any { it > 0.01 && it >= from - 0.6 && it < to && abs(song.tempo.pace(it) / song.tempo.pace(it - 0.01) - 1) > 0.02 }

        val words = song.marks.filter { it.sort == Sort.WORDS }.map { it to Word.of(it.text) }.filter { it.second != null }.sortedBy { it.first.beat }
        var section = 1.0
        var slowed = false
        for ((k, pair) in words.withIndex()) {
            val (mark, word) = pair
            word!!
            val next = words.drop(k + 1).firstOrNull { it.first.beat > mark.beat + 0.1 }?.first?.beat ?: last
            val bar = song.measures.at(mark.beat).fullBeats
            when (word.way) {
                Word.Way.BACK, Word.Way.SECTION -> {
                    val value = if (word.way == Word.Way.BACK) 1.0 else word.factor
                    section = if (isDone(mark.beat, mark.beat + 0.1)) 1.0 else value
                    val until = words.drop(k + 1).firstOrNull { it.first.beat > mark.beat + 0.1 && (it.second!!.way == Word.Way.BACK || it.second!!.way == Word.Way.SECTION) }?.first?.beat ?: last
                    if (section != 1.0) over(mark.beat, until) { section }
                }
                Word.Way.SLOWER, Word.Way.FASTER, Word.Way.HELD -> {
                    val to = if (mark.end > mark.beat + 0.5) minOf(mark.end, next) else minOf(next, mark.beat + bar * word.bars)
                    if (to <= mark.beat || isDone(mark.beat, to)) continue
                    if (word.way != Word.Way.FASTER && to > last - bar) slowed = true
                    over(mark.beat, to) { if (word.way == Word.Way.HELD) word.factor else 1 + (word.factor - 1) * it }
                }
            }
        }

        val held = song.marks.filter { it.sort == Sort.FERMATA }.map { it.beat }.distinct().sorted()
        val strikes = song.notes.filter { !it.isGrace }.groupBy { Math.round(it.beat * 24) }
        var free = -1.0
        for (beat in held) {
            val length = strikes[Math.round(beat * 24)]?.maxOf { it.beats }?.coerceIn(0.5, 4.0) ?: 1.0
            if (beat < free || isDone(beat, beat + length)) continue
            free = beat + length
            val seconds = song.tempo.toSeconds(beat + length) - song.tempo.toSeconds(beat)
            val more = (seconds * 0.8).coerceIn(0.35, 1.5)
            over(beat, beat + length) { seconds / (seconds + more) }
        }

        if (style.rubato > 0) {
            val free = freedom(song, f.size)
            val phrases = phrases(song)
            for ((i, p) in phrases.withIndex()) {
                // What a phrase takes, it gives back: it is as long as the bars it is written in, and the music never drifts from its tempo.
                if (isDone(p.from + 0.7, p.to)) continue
                val cells = (p.from / CELL).toInt()..((p.to / CELL).toInt() - 1).coerceAtMost(f.size - 1)
                if (cells.isEmpty()) continue
                // Two phrases often belong together. The second one closes.
                val close = p.close * if (i % 2 == 1 || i == phrases.size - 1) 1.0 else 0.75
                for (c in cells) {
                    val x = p.place((c + 0.5) * CELL)
                    val arch = 0.095 * (1 - (2 * abs(x - 0.52)).pow(2.0)) - 0.055 * (1 - x / 0.12).coerceAtLeast(0.0)
                    val breath = 0.24 * close * ((x - 0.8) / 0.2).coerceAtLeast(0.0).pow(1.6)
                    free[c] += style.rubato * (arch - breath)
                }
                val gain = cells.sumOf { 1 / free[it] } / cells.count()
                for (c in cells) f[c] *= free[c] * gain
            }
        }
        if (style.ending > 0 && !slowed) {
            val end = song.notes.filter { !it.isGrace }.maxOf { it.beat }
            val from = maxOf(0.0, end - song.measures.at(end).fullBeats * 1.5)
            if (end > from + 0.5 && !isDone(from, last)) over(from, last) { x -> 1 - style.ending * minOf(1.0, x * (last - from) / (end - from)) }
        }
        for (i in f.indices) f[i] = f[i].coerceIn(0.35, 1.6)
        return f
    }

    /** The small unevenness of a living beat: it wanders, waits a moment for the top of a line, and takes time for a wide leap. */
    private fun freedom(song: Song, size: Int): DoubleArray {
        val free = DoubleArray(size) { 1 + (0.4 + style.rubato) * (0.012 * Chance.drift(it * CELL, 6.0, 1) + 0.008 * Chance.drift(it * CELL, 1.0, 2)) }
        val leads = leaders(song)
        val tune = song.notes.filterIndexed { i, n -> leads[i] && !n.isGrace }.distinctBy { it.beat }
        for (p in phrases(song)) {
            val top = tune.filter { it.beat > p.from + 0.3 && it.beat < p.to - 0.3 }.maxByOrNull { it.pitch + it.beats } ?: continue
            val at = (top.beat / CELL).toInt()
            for (c in at..(at + 1).coerceAtMost(size - 1)) if (c in free.indices) free[c] -= 0.05 * style.rubato
        }
        for ((a, b) in tune.zipWithNext()) if (abs(a.pitch - b.pitch) >= 9 && b.beat - a.beat < 4) {
            val before = ((b.beat - 0.01) / CELL).toInt()
            if (before in free.indices) free[before] -= 0.045 * style.rubato
        }
        return free
    }

    /** Words that change the speed. */
    private class Word(val way: Way, val factor: Double, val bars: Double) {
        enum class Way { SLOWER, FASTER, HELD, SECTION, BACK }

        companion object {
            private val SLOW = Regex("(^|\\W)(rit|rall|slent|slarg|allarg|smorz|calando|morendo|perdendo|cédez|cedez|retenu|ralent)")
            private val QUICK = Regex("(^|\\W)(accel|string|strett|animand|en animant|et animé|incalz|affrett|un poco animato)")
            private val HOLD = Regex("(^|\\W)(riten|ten\\.? molto)")
            private val BACK = Regex("(a|in) tempo|tempo (i|1|primo|prima)|tempo 1|^mosso$|au mouv")

            fun of(text: String): Word? {
                val t = text.lowercase().trim()
                val little = "poco" in t && "poco a poco" !in t || "un peu" in t
                val much = "molto" in t
                fun size(plain: Double) = 1 + (plain - 1) * if (little) 0.6 else if (much) 1.4 else 1.0
                return when {
                    BACK.containsMatchIn(t) && "accel" !in t -> Word(Way.BACK, 1.0, 0.0)
                    "lento" in t && ("più" in t || "piu" in t) || "meno mosso" in t || "moins vite" in t -> Word(Way.SECTION, 0.86, 0.0)
                    "più animato" in t || "piu animato" in t -> Word(Way.SECTION, 1.08, 0.0)
                    "più mosso" in t || "piu mosso" in t || "più vivo" in t || "poco mosso" in t -> Word(Way.SECTION, if (little) 1.1 else 1.15, 0.0)
                    "calmato" in t -> Word(Way.SECTION, 0.92, 0.0)
                    "tranquillo" in t && "poco a poco" in t -> Word(Way.SLOWER, 0.84, 8.0)
                    HOLD.containsMatchIn(t) -> Word(Way.HELD, size(0.8), 1.0)
                    SLOW.containsMatchIn(t) -> Word(Way.SLOWER, size(if ("smorz" in t || "calando" in t) 0.8 else 0.7), if ("poco a poco" in t || "jusqu" in t) 6.0 else 2.0)
                    QUICK.containsMatchIn(t) -> Word(Way.FASTER, size(1.18), if ("sempre" in t || "poco a poco" in t || "peu à peu" in t) 24.0 else 4.0)
                    else -> null
                }
            }
        }
    }

    // Loudness

    /** A stretch of one hand's part, louder or softer from its start to its end. */
    private class Curve(val from: Double, val to: Double, val low: Double, val high: Double)

    /** How loud each staff is at a place, before every note gets its own weight. */
    private inner class Dynamics(song: Song, staff: Int) {
        private val curves = ArrayList<Curve>()

        init {
            val last = song.measures.last().let { it.beat + it.beats }
            val all = song.marks.filter { it.sort == Sort.LOUDNESS && it.text in LEVELS }
            fun mine(m: Mark) = m.staff == staff || all.none { it.staff == staff && abs(it.beat - m.beat) < 0.6 }
            // The loudness of a MusicXML file is in its notes. It also has what an editor meant but did not print.
            val inFile = steps(song, staff)
            val steps = (inFile ?: all.filter(::mine).map { it.beat to LEVELS.getValue(it.text).toDouble() }.distinctBy { it.first }.sortedBy { it.first })

            class Swell(val from: Double, val to: Double, val by: Double)

            val swells = ArrayList<Swell>()
            for (m in song.marks) if ((m.sort == Sort.LOUDER || m.sort == Sort.SOFTER) && m.end > m.beat) swells += Swell(m.beat, m.end, if (m.sort == Sort.LOUDER) SWELL else -SWELL)
            for (m in song.marks) if (m.sort == Sort.WORDS) {
                val by = wordSwell(m.text) ?: continue
                val bar = song.measures.at(m.beat).fullBeats
                val until = steps.firstOrNull { it.first > m.beat + 0.3 }?.first ?: last
                swells += Swell(m.beat, minOf(until, m.beat + 4 * bar, last), by)
            }
            swells.sortBy { it.from }
            // A score without any of these leaves the shape to the player: every eight bars grow and calm down again.
            if (swells.isEmpty() && steps.size < 3) for (group in song.measures.filter { !it.isUpbeat }.chunked(8)) if (group.size >= 4) {
                val from = group.first().beat
                val to = group.last().let { it.beat + it.beats }
                val top = from + (to - from) * 0.6
                swells += Swell(from, top, ARCH)
                swells += Swell(top, to, -ARCH)
            }

            var level = style.level.toDouble()
            // What is printed last is where the music goes back to.
            var home = level
            var at = 0.0
            var s = 0
            var w = 0
            while (at < last) {
                while (s < steps.size && steps[s].first <= at + 1e-3) {
                    level = steps[s++].second
                    home = level
                }
                while (w < swells.size && (swells[w].from < at - 0.3 || swells[w].to <= at)) w++
                val swell = swells.getOrNull(w)?.takeIf { it.from <= at + 1e-3 }
                val nextStep = steps.getOrNull(s)?.first ?: last
                if (swell != null) {
                    val to = minOf(swell.to, if (nextStep > at + 1e-3) nextStep else swell.to)
                    // A crescendo leads to the next mark, when that is where it ends.
                    val goal = steps.getOrNull(s)?.takeIf { it.first <= swell.to + song.measures.at(swell.to).fullBeats && (it.second - level) * swell.by > 0 }?.second
                    val end = (goal ?: (level + swell.by)).coerceIn(26.0, 118.0)
                    curves += Curve(at, to, level, end)
                    level = end
                    at = maxOf(to, at + 0.05)
                    w++
                } else {
                    val to = minOf(nextStep, swells.getOrNull(w)?.from ?: last, last).coerceAtLeast(at + 0.05)
                    // After a swell that names no goal, the music settles again.
                    if (abs(level - home) > 1 && to > at + 0.1) {
                        val calm = minOf(to, at + 2 * song.measures.at(at).fullBeats)
                        val settled = level + (home - level) * 0.7 * ((calm - at) / (2 * song.measures.at(at).fullBeats)).coerceAtMost(1.0)
                        curves += Curve(at, calm, level, settled)
                        if (to > calm) curves += Curve(calm, to, settled, settled)
                        level = settled
                    } else curves += Curve(at, to, level, level)
                    at = to
                }
            }
        }

        fun at(beat: Double): Double {
            val i = curves.binarySearchBy(beat + 1e-3) { it.from }.let { if (it >= 0) it else -it - 2 }.coerceIn(0, curves.size - 1)
            val c = curves[i]
            return if (c.to <= c.from) c.high else c.low + (c.high - c.low) * ((beat - c.from) / (c.to - c.from)).coerceIn(0.0, 1.0)
        }
    }

    /** Where the notes of a staff change their loudness, if the file gave them any. */
    private fun steps(song: Song, staff: Int): List<Pair<Double, Double>>? {
        if (song.touch != Touch.STEPS || song.marks.any { it.sort == Sort.LOUDNESS } && song.notes.all { it.velocity == UNSAID }) return null
        val out = ArrayList<Pair<Double, Double>>()
        for ((beat, group) in song.notes.filter { !it.isGrace && staffOf(it) == staff }.groupBy { it.beat }.toSortedMap()) {
            val v = group.map { it.velocity }.sorted()[group.size / 2].toDouble()
            if (out.isEmpty() || out.last().second != v) out += beat to v
        }
        return out.takeIf { it.isNotEmpty() }
    }

    private fun staffOf(n: Note) = if (n.writtenFor == Hand.LEFT) 1 else 0

    private fun loudness(song: Song): List<Note> {
        val dynamics = listOf(Dynamics(song, 0), Dynamics(song, 1))
        val key = { track: Int, staff: Int, beat: Double -> Triple(track, staff, Math.round(beat * 48)) }
        val signs = HashMap<Triple<Int, Int, Long>, ArrayList<Mark>>()
        for (m in song.marks) if (m.sort == Sort.ACCENT || m.sort == Sort.MARCATO || m.sort == Sort.TENUTO || m.sort == Sort.LOUDNESS && m.text in SHOCKS) signs.getOrPut(key(m.track, m.staff, m.beat)) { ArrayList() } += m
        val first = HashSet<Triple<Int, Int, Long>>()
        val final = HashSet<Triple<Int, Int, Long>>()
        for (m in song.marks) if (m.sort == Sort.SLUR && m.end > m.beat) {
            first += key(m.voice, m.staff, m.beat)
            final += key(m.voice, m.staff, m.end)
        }
        val leads = leaders(song)
        val lead = leads.indices.filter { leads[it] }
        val leadBeats = DoubleArray(lead.size) { song.notes[lead[it]].beat }
        val sums = DoubleArray(lead.size + 1).also { s -> for (i in lead.indices) s[i + 1] = s[i] + song.notes[lead[i]].pitch }
        fun place(beat: Double) = leadBeats.binarySearch(beat).let { if (it >= 0) it else -it - 1 }
        val phrases = if (style.rubato > 0) phrases(song) else emptyList()
        val again = echoes(song, phrases, lead)
        val sung = if (style.rubato > 0) singing(song, lead) else DoubleArray(song.notes.size)
        // The lowest note of what goes along carries the harmony. Those above it only fill.
        val floor = HashMap<Pair<Int, Long>, Int>()
        if (style.rubato > 0) for (n in song.notes) if (!n.isGrace) floor.merge(staffOf(n) to Math.round(n.beat * 48), n.pitch, ::minOf)

        return song.notes.mapIndexed { i, n ->
            val staff = staffOf(n)
            val bar = song.measures.at(n.beat)
            var v = dynamics[staff].at(n.beat)
            // The tune sings, and what goes with it keeps back.
            v += when (style.tune) {
                Tune.EVEN -> if (leads[i]) 2.0 else -2.0
                Tune.TOP -> if (leads[i]) 7.0 else if (staff == 0) -9.0 else -8.0
                Tune.LOW -> if (staff == 1 && leads[i]) 7.0 else -10.0
            }
            val into = n.beat - bar.origin
            val pulse = 4.0 / bar.denominator * if (bar.denominator >= 8 && bar.numerator % 3 == 0 && bar.numerator > 3) 3 else 1
            v += when {
                n.isGrace -> -8.0
                abs(into) < 0.02 -> 3.5
                abs(into / pulse - Math.round(into / pulse)) < 0.02 -> 1.0
                n.beats <= 0.3 -> -3.0
                else -> -1.5
            }
            if (leads[i]) {
                val from = place(n.beat - 4)
                val to = place(n.beat + 4.01)
                if (to > from + 1) v += ((n.pitch - (sums[to] - sums[from]) / (to - from)) * 0.55).coerceIn(-6.0, 7.0)
            }
            if (key(n.voice, staff, n.beat) in final) v -= 4 else if (key(n.voice, staff, n.beat) in first) v += 1.5
            val said = signs[key(n.track, staff, n.beat)].orEmpty().filter { it.voice == 0 || it.voice == n.voice }
            v += when {
                n.isGrace -> 0.0
                said.any { it.sort == Sort.LOUDNESS } -> 22.0
                said.any { it.sort == Sort.MARCATO } -> 19.0
                said.any { it.sort == Sort.ACCENT } -> 13.0
                said.any { it.sort == Sort.TENUTO } -> 4.0
                else -> 0.0
            }
            if (phrases.isNotEmpty()) {
                val at = phrases.binarySearchBy(n.beat + 1e-3) { it.from }.let { if (it >= 0) it else -it - 2 }.coerceAtLeast(0)
                val x = phrases[at].place(n.beat)
                val more = (3 + 5 * style.rubato) * (if (leads[i]) 1.0 else 0.75)
                // A phrase grows towards its middle and is let go at its end.
                v += more * (1 - (2 * abs(x - 0.58)).pow(2.0)) - more * 0.6
                // What was just said is said again more quietly.
                if (again[at]) v -= 5
                // A note from outside the key pulls at the ear.
                if (!inKey(n.pitch, bar.fifths) && n.beats >= 0.5) v += 3
                v += 2.5 * Chance.drift(n.beat, 5.0, 3 + staff)
                v += sung[i]
                if (staff == 1 && !leads[i] && !n.isGrace && style.tune == Tune.TOP) {
                    val isBass = abs(into / pulse - Math.round(into / pulse)) < 0.02 && floor[1 to Math.round(n.beat * 48)] == n.pitch
                    v += if (isBass) 3 + 2 * style.rubato else -2 * style.rubato
                }
            }
            // No two strokes of a hand are quite the same.
            v += Chance.at(Math.round(n.beat * 48) * 128 + n.pitch, 5) * 3
            n.copy(velocity = Math.round(v).toInt().coerceIn(20, 124))
        }
    }

    /**
     * What a singer does and a piano can't. A string fades from the moment it is struck, so a long note needs more
     * at its start, and the next one joins where the sound has faded to. A note that leans on the one below it,
     * like a sigh, is heavier than its answer.
     */
    private fun singing(song: Song, lead: List<Int>): DoubleArray {
        val out = DoubleArray(song.notes.size)
        val tune = lead.filter { !song.notes[it].isGrace }
        for ((k, i) in tune.withIndex()) {
            val n = song.notes[i]
            val long = n.end - n.start
            out[i] += (3.5 * (long - 0.7)).coerceIn(0.0, 5.0)
            val j = tune.getOrNull(k + 1) ?: continue
            val next = song.notes[j]
            // Only notes that touch. After a rest the tune begins anew.
            if (next.start - n.end > 0.06 || next.beat <= n.beat) continue
            if (next.end - next.start < long * 0.8) out[j] -= (2.5 * (long - 0.7)).coerceIn(0.0, 5.0)
            val bar = song.measures.at(n.beat)
            val isStrong = abs((n.beat - bar.origin) - Math.round(n.beat - bar.origin)) < 0.02
            if (n.pitch - next.pitch in 1..2 && isStrong && n.beats >= 0.5 && n.beats <= 2.01 && abs(next.beat - Math.round(next.beat)) > 0.02) {
                out[i] += 2.5
                out[j] -= 3.0
            }
        }
        for (i in out.indices) out[i] *= 0.4 + 0.8 * style.rubato
        return out
    }

    /** Phrases whose tune is the same as that of one shortly before. */
    private fun echoes(song: Song, phrases: List<Phrase>, lead: List<Int>): BooleanArray {
        val tunes = phrases.map { p -> lead.map { song.notes[it] }.filter { it.beat >= p.from - 1e-3 && it.beat < p.to - 1e-3 }.map { it.pitch to Math.round((it.beat - p.from) * 12) } }
        return BooleanArray(phrases.size) { i -> tunes[i].size >= 4 && (maxOf(0, i - 2) until i).any { j -> tunes[i].take(tunes[i].size * 3 / 4) == tunes[j].take(tunes[i].size * 3 / 4) } }
    }

    private fun inKey(pitch: Int, fifths: Int) = ((pitch - 7 * fifths) % 12 + 12) % 12 in SCALE

    /** The notes that nothing on their staff is above, or below for a tune in the bass. */
    private fun leaders(song: Song): BooleanArray {
        val out = BooleanArray(song.notes.size)
        val low = style.tune == Tune.LOW
        for (staff in 0..1) {
            val mine = song.notes.indices.filter { staffOf(song.notes[it]) == staff }.sortedBy { song.notes[it].beat }
            val open = ArrayList<Note>()
            var i = 0
            while (i < mine.size) {
                var j = i
                val beat = song.notes[mine[i]].beat
                while (j < mine.size && song.notes[mine[j]].beat < beat + 0.01) j++
                open.removeAll { it.beat + it.beats <= beat + 0.01 }
                for (k in i until j) open += song.notes[mine[k]]
                val best = if (low) open.minOf { it.pitch } else open.maxOf { it.pitch }
                for (k in i until j) out[mine[k]] = song.notes[mine[k]].pitch == best && (staff == (if (low) 1 else 0) || style.tune == Tune.EVEN)
                i = j
            }
        }
        // Music for one hand alone is all tune.
        if (out.none { it }) out.fill(true)
        return out
    }

    // Articulation

    /** Notes under a slur touch each other. The last one lets go a little early, and so do notes that no slur joins. */
    private fun phrase(song: Song, notes: List<Note>): List<Note> {
        val slurs = song.marks.filter { it.sort == Sort.SLUR && it.end > it.beat }.groupBy { it.staff to it.voice }.mapValues { (_, list) -> list.sortedBy { it.beat } }
        if (slurs.isEmpty() && style.tune != Tune.EVEN) return notes
        val starts = notes.filter { !it.isGrace }.groupBy { staffOf(it) to it.voice }.mapValues { (_, list) -> list.map { it.beat }.distinct().sorted().toDoubleArray() }
        val long = song.marks.filter { it.sort == Sort.TENUTO }.map { Triple(it.track, it.staff, Math.round(it.beat * 48)) }.toSet()
        return notes.map { n ->
            val where = staffOf(n) to n.voice
            if (n.isGrace || n.sound != null || Triple(n.track, where.first, Math.round(n.beat * 48)) in long) return@map n
            val next = starts[where]?.let { s -> s.binarySearch(n.beat + n.beats - 0.02).let { if (it >= 0) it else -it - 1 }.let(s::getOrNull) }
            // Before a rest, the note is as long as it is written.
            if (next == null || next > n.beat + n.beats + 0.05) return@map n
            val list = slurs[where] ?: slurs[where.first to 0].orEmpty()
            val at = list.binarySearchBy(n.beat + 1e-3) { it.beat }.let { if (it >= 0) it else -it - 2 }
            val inside = (at downTo maxOf(0, at - 3)).any { list[it].end > n.beat + 0.02 }
            if (inside) return@map n
            val length = n.end - n.start
            val part = if (style.tune == Tune.EVEN) (if (n.beats >= 0.5) 0.80 else 0.92) else 0.9
            n.copy(end = n.start + maxOf(minOf(length, 0.09), length * part, length - 0.12))
        }
    }

    /**
     * What tells a hand from a machine: the tune comes a hair before what goes with it, the fingers of a chord
     * don't land in the same instant, and joined notes melt into each other.
     */
    private fun touch(song: Song, notes: List<Note>): List<Note> {
        if (style.rubato <= 0) return notes
        val leads = leaders(song.withNotes(notes))
        val phrases = phrases(song)
        val chords = notes.indices.groupBy { Math.round(notes[it].beat * 48) }
        val slurs = song.marks.filter { it.sort == Sort.SLUR && it.end > it.beat }.groupBy { it.staff }.mapValues { (_, list) -> list.sortedBy { it.beat } }
        val openings = phrases.map { Math.round(it.from * 48) }.toSet()
        val lean = DoubleArray(notes.size)
        // In free music the tune floats over a steady left hand: it waits a little on its way up and hurries back.
        val float = { beat: Double ->
            val at = phrases.binarySearchBy(beat + 1e-3) { it.from }.let { if (it >= 0) it else -it - 2 }.coerceAtLeast(0)
            val x = phrases[at].place(beat)
            (style.rubato - 0.35).coerceAtLeast(0.0) * (0.034 * sin(2 * PI * x) + 0.016 * Chance.drift(beat, 3.0, 11))
        }
        for ((place, chord) in chords) {
            val isAlone = chord.size == 1
            // Where a phrase begins, the bass may lead the tune in. Everywhere else the tune is first.
            val opens = style.rubato >= 0.5 && place in openings
            for (staff in 0..1) {
                val mine = chord.filter { staffOf(notes[it]) == staff && !notes[it].isGrace }.sortedBy { notes[it].pitch }
                for ((k, i) in mine.withIndex()) {
                    var t = Chance.at(place * 128 + notes[i].pitch, 7) * (0.003 + 0.004 * style.rubato)
                    if (!isAlone) {
                        if (leads[i]) t -= if (opens) 0.0 else 0.008 + 0.014 * style.rubato
                        else if (staff == 1 && opens && k == 0) t -= 0.012 + 0.014 * style.rubato
                        // The fingers of a chord land from the lowest to the highest.
                        if (mine.size > 2) t += (k - (mine.size - 1) / 2.0) * (0.002 + 0.003 * style.rubato)
                    }
                    // The whole hand floats, so that its chords stay together.
                    if (staff == 0 && style.tune == Tune.TOP) t += float(notes[i].beat)
                    lean[i] = t.coerceIn(-0.045, 0.045)
                }
            }
        }
        // A key has to come up before it can go down again.
        val next = DoubleArray(notes.size) { Double.MAX_VALUE }
        val seen = HashMap<Int, Int>()
        for (i in notes.indices.sortedBy { notes[it].start }) {
            seen.put(notes[i].pitch, i)?.let { if (notes[i].start > notes[it].start + 0.01) next[it] = notes[i].start + lean[i] }
        }
        return notes.mapIndexed { i, n ->
            if (n.sound != null) return@mapIndexed n
            val length = n.end - n.start
            val list = slurs[staffOf(n)].orEmpty()
            val at = list.binarySearchBy(n.beat + 1e-3) { it.beat }.let { if (it >= 0) it else -it - 2 }
            val joined = !n.isGrace && list.subList(maxOf(0, at - 5), at + 1).any { (it.voice == 0 || it.voice == n.voice) && it.beat <= n.beat + 1e-3 && it.end > n.beat + n.beats - 0.02 }
            val hold = if (joined) minOf(0.035, length * 0.12) * (1 + 0.4 * Chance.at(Math.round(n.beat * 48) * 128 + n.pitch, 8)) else 0.0
            val linger = minOf(lean[i] + hold, next[i] - 0.012 - n.end)
            n.copy(lean = if (n.start + lean[i] < 0) 0.0 else lean[i], linger = maxOf(linger, -length * 0.5))
        }
    }

    companion object {
        private val SCALE = setOf(0, 2, 4, 5, 7, 9, 11)

        /** Quarter notes in one step of the changing tempo. */
        internal const val CELL = 0.25

        private const val SWELL = 15.0
        private const val ARCH = 9.0

        /** What the reader writes for a note when no loudness came before it. */
        private const val UNSAID = 80

        private val LEVELS = mapOf("ppp" to 36, "pp" to 45, "p" to 57, "mp" to 67, "mf" to 77, "f" to 90, "ff" to 106, "fff" to 116, "fp" to 57)
        private val SHOCKS = setOf("sf", "sfz", "rfz", "fz", "sfp", "fp")

        private fun wordSwell(text: String): Double? {
            val t = text.lowercase()
            val size = if ("poco" in t && "poco a poco" !in t) 0.6 else if ("molto" in t) 1.6 else 1.0
            return when {
                "decresc" in t || "dim" in t || "smorz" in t || "calando" in t || "morendo" in t || "perdendo" in t -> -SWELL * size
                "cresc" in t || "rinforz" in t || "string" in t -> SWELL * size
                else -> null
            }
        }
    }
}
