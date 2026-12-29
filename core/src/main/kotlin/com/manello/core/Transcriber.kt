package com.manello.core

import kotlin.math.abs
import kotlin.math.ln

/** A key somebody pressed, with real times in seconds. */
class KeyPress(val pitch: Int, val from: Double, val to: Double, val velocity: Int, val hand: Hand?, val finger: Int)

/** How a bar is counted. */
enum class Meter(val top: Int, val bottom: Int) {
    TWO(2, 4), THREE(3, 4), FOUR(4, 4), SIX(6, 8);

    val label get() = "$top/$bottom"

    /** Quarter notes in a bar. */
    val beats get() = top * 4.0 / bottom
}

/**
 * Turns playing into sheet music. Nobody plays like a machine, so this listens for the beat,
 * follows it when the player speeds up or slows down, and writes each note with the length its
 * key was held.
 */
object Transcriber {
    /** What was played as notes on a staff. [beat] is the length of a quarter note in seconds. */
    class Written(val song: Song, val notes: List<PlayedNote>, val beat: Double)

    /**
     * Writes down [keys]. [steady] is the length of a beat in seconds when the player has a
     * metronome. Otherwise it is worked out from the playing, and [scale] can halve or double the
     * note values. The [pedals] are when the right foot was down, on the same clock as the keys.
     */
    fun write(title: String, keys: List<KeyPress>, meter: Meter = Meter.FOUR, steady: Double? = null, scale: Double = 1.0, pedals: List<ClosedFloatingPointRange<Double>> = emptyList()): Written {
        val sorted = keys.sortedWith(compareBy({ it.from }, { it.pitch }))
        if (sorted.isEmpty()) {
            val spb = steady ?: 0.5
            val empty = Song(title, emptyList(), listOf(TRACK), MidiReader.measures(meter.beats, listOf(Triple(0.0, meter.top, meter.bottom)), emptyList()), TempoMap(listOf(0.0 to spb)))
            return Written(empty, emptyList(), spb)
        }
        // Keys of a chord never go down at exactly the same moment.
        val strikes = ArrayList<MutableList<KeyPress>>()
        for (k in sorted) {
            val open = strikes.lastOrNull()
            if (open != null && k.from - open[0].from < TOGETHER && open.none { it.pitch == k.pitch }) open += k else strikes += mutableListOf(k)
        }
        val times = strikes.map { it[0].from }
        val start = times[0]
        val heard = follow(times, steady, scale)
        val beats = heard.beats
        val pace = heard.pace
        val map = heard.tempo
        val quarter = steady ?: pace.sorted()[pace.size / 2]

        val fifths = guessKey(sorted)
        val notes = ArrayList<PlayedNote>()
        for ((i, strike) in strikes.withIndex()) for (k in strike) {
            // The next time this hand has something new to do.
            val after = (i + 1 until strikes.size).firstOrNull { j -> beats[j] > beats[i] + 1e-6 && strikes[j].any { it.hand == k.hand } }
            val gap = after?.let { beats[it] - beats[i] }
            val length = holdLength((k.to - k.from) / pace[i], gap)
            val end = maxOf(k.to - start, k.from - start + 0.05)
            notes += PlayedNote(Note(k.pitch, k.from - start, end, k.velocity, 0, beats[i], length, k.hand), k.hand, k.finger, end)
        }
        // The same key can't be written twice at once.
        val byPitch = notes.groupBy { it.note.pitch }
        val clean = notes.map { p ->
            val next = byPitch.getValue(p.note.pitch).firstOrNull { it.note.beat > p.note.beat + 1e-6 }
            if (next == null || p.note.beat + p.note.beats <= next.note.beat + 1e-6) p
            else PlayedNote(p.note.copy(beats = next.note.beat - p.note.beat), p.hand, p.finger, p.releaseAt)
        }.sortedWith { a, b -> noteOrder.compare(a.note, b.note) }
        val total = clean.maxOf { it.note.beat + it.note.beats }
        val measures = MidiReader.measures(total, listOf(Triple(0.0, meter.top, meter.bottom)), listOf(0.0 to fifths))
        val rung = pedals.map { it.start - start..it.endInclusive - start }.filter { it.endInclusive > 0.05 && it.endInclusive - it.start > 0.05 && it.start < clean.maxOf { n -> n.note.end } }
        val marks = rung.mapNotNull {
            // The foot moves a little after the hands. It is written where the harmony changes.
            val from = grid(map.toBeats(maxOf(0.0, it.start - LATE)))
            val to = minOf(grid(map.toBeats(it.endInclusive)), total)
            if (to > from) Mark(Sort.PEDAL, 1, from, to) else null
        }
        val touch = loudness(clean, measures) + short(clean, map, rung)
        return Written(Song(title, clean.map { it.note }, listOf(TRACK), measures, map, pedals = rung, marks = marks + touch, touch = Touch.PLAYED), clean, quarter)
    }

    /** "p", "mf" and so on where the playing changes, hairpins that lead there, and accents on what stands out. */
    private fun loudness(notes: List<PlayedNote>, measures: List<Measure>): List<Mark> {
        val out = ArrayList<Mark>()
        // The loudest key of a strike is what the ear follows.
        val strikes = notes.groupBy { it.note.beat }.toSortedMap().map { (beat, chord) -> beat to chord.maxOf { it.note.velocity } }
        val bars = measures.map { m -> m to strikes.filter { it.first >= m.beat - 1e-6 && it.first < m.beat + m.beats - 1e-6 }.map { it.second }.sorted() }.filter { it.second.isNotEmpty() }
        val level = bars.map { (_, v) -> v[v.size / 2] }
        var said = -100
        var saidAt = 0
        for (i in bars.indices) {
            val name = STEPS.last { level[i] >= it.first }.second
            val before = STEPS.lastOrNull { said >= it.first }?.second
            // A few points more or less are no other loudness.
            if (name == before || abs(level[i] - said) < 9) continue
            if (said >= 0) {
                val way = if (level[i] > said) 1 else -1
                var from = i
                while (from - 1 > saidAt && (level[from] - level[from - 1]) * way > 2) from--
                if (from < i) out += Mark(if (way > 0) Sort.LOUDER else Sort.SOFTER, 0, bars[from].first.beat, bars[i].first.beat)
            }
            out += Mark(Sort.LOUDNESS, 0, bars[i].first.beat, text = name)
            said = level[i]
            saidAt = i
        }
        for ((i, bar) in bars.withIndex()) if (bar.second.size >= 3) {
            for (p in notes) if (p.note.velocity >= level[i] + 22 && p.note.beat >= bar.first.beat - 1e-6 && p.note.beat < bar.first.beat + bar.first.beats - 1e-6) out += Mark(Sort.ACCENT, staffOf(p), p.note.beat)
        }
        return out.distinct()
    }

    /** Dots for keys that came up long before their time, unless the pedal kept them ringing. */
    private fun short(notes: List<PlayedNote>, map: TempoMap, pedals: List<ClosedFloatingPointRange<Double>>): List<Mark> =
        notes.groupBy { it.note.beat to staffOf(it) }.filter { (_, chord) ->
            chord.all { p ->
                val written = map.toSeconds(p.note.beat + p.note.beats) - map.toSeconds(p.note.beat)
                p.note.beats in 0.24..1.01 && p.note.end - p.note.start < written * SHORT && pedals.none { it.start < p.note.end && it.endInclusive > p.note.start }
            }
        }.map { (where, _) -> Mark(Sort.STACCATO, where.second, where.first) }

    private fun staffOf(p: PlayedNote) = if (p.hand == Hand.LEFT || p.hand == null && p.note.pitch < 60) 1 else 0

    /** From which velocity on a loudness has its name. */
    private val STEPS = listOf(0 to "ppp", 20 to "pp", 36 to "p", 52 to "mp", 64 to "mf", 80 to "f", 97 to "ff", 113 to "fff")

    /** A key held for less than this share of its time is staccato. */
    private const val SHORT = 0.45

    private fun grid(beat: Double) = Math.round(beat * 2) / 2.0

    /** Where every strike is written in quarter notes, how long a quarter is there, and the tempo that plays it as it was. */
    internal class Heard(val beats: List<Double>, val pace: DoubleArray, val tempo: TempoMap)

    /** Finds the beat in the [times] of strikes. */
    internal fun follow(times: List<Double>, steady: Double?, scale: Double): Heard {
        val pace = DoubleArray(times.size) { steady ?: 0.5 }
        val beats = listen(times, steady, scale, pace)
        // Seconds for every place in the score, so that playing it back sounds like the player.
        val tempo = ArrayList<Pair<Double, Double>>()
        val places = ArrayList<Pair<Double, Double>>()
        for (i in beats.indices) {
            val at = times[i] - times[0]
            if (places.isEmpty() || beats[i] > places.last().first + 1e-6 && at > places.last().second + 0.01) places += beats[i] to at
        }
        for (i in 0 until places.size - 1) tempo += places[i].first to (places[i + 1].second - places[i].second) / (places[i + 1].first - places[i].first)
        tempo += places.last().first to pace.last()
        return Heard(beats, pace, TempoMap(tempo))
    }

    /**
     * How long a held key is written. Fingers lift a little before the next note, and nobody
     * means that as a rest.
     */
    private fun holdLength(played: Double, gap: Double?): Double {
        // Staccato: a dot, and not a tiny note with a rest behind it.
        if (gap != null && gap in 0.24..1.01 && played < gap * 0.42) return gap
        if (gap != null && gap <= 4.0 && played > gap * 0.62 && played < gap + maxOf(0.3, gap * 0.25)) return gap
        val nice = doubleArrayOf(0.25, 0.5, 0.75, 1.0, 1.5, 2.0, 3.0, 4.0, 6.0, 8.0, 12.0, 16.0)
        val best = nice.minByOrNull { abs(ln(it / maxOf(played, 0.1))) }!!
        return if (gap != null && best < gap && gap - best < 0.2) gap else best
    }

    /** One way to count along: where the last strike was written, and how fast the beat goes. */
    private class Count(val place: Int, val lag: Double, val beat: Double, val triplet: Boolean, val cost: Double, val parent: Count?)

    /**
     * Counts along with [times] in several ways at once, and keeps the way that needs the least
     * bending of the beat and gives the simplest rhythm. Fills [pace] with the beat at every strike.
     */
    private fun listen(times: List<Double>, steady: Double?, scale: Double, pace: DoubleArray): List<Double> {
        val bend = if (steady != null) 0.03 else 0.2
        var counts = ArrayList<Count>()
        var start = steady ?: SLOWEST_START
        while (start >= (steady ?: FASTEST_START)) {
            counts += Count(0, 0.0, start, false, 0.0, null)
            start *= 0.95
        }
        for (i in 1 until times.size) {
            val gap = times[i] - times[i - 1]
            val sigma = 0.016 + 0.035 * minOf(gap, 1.0)
            val best = HashMap<Long, Count>()
            for (c in counts) {
                // Places are counted in twelfths of a quarter note.
                val free = c.place + (gap / c.beat + c.lag) * 12
                val fourth = Math.round(free / 3).toInt() * 3
                val third = Math.round(free / 4).toInt() * 4
                for (at in intArrayOf(fourth, fourth - 3, fourth + 3, third)) {
                    // Strikes only share a place when they come faster than anybody writes.
                    if (at < c.place || at == c.place && gap > 0.075) continue
                    val moved = (at - c.place) / 12.0
                    val off = (free - at) / 12
                    val late = off * c.beat / sigma
                    if (late > 4 || late < -4) continue
                    val isTriplet = at % 3 != 0
                    // Long steps say more about the tempo than short ones.
                    val beat = if (moved == 0.0) c.beat else c.beat * (1 + (off / moved).coerceIn(-0.3, 0.3) * bend * minOf(1.0, moved + 0.2))
                    val away = if (steady != null) 0.0 else ln(beat * scale / USUAL)
                    val cost = c.cost + late * late / 2 + 0.65 * away * away + when {
                        at % 12 == 0 -> 0.0
                        at % 6 == 0 -> 0.3
                        isTriplet -> if (c.triplet) 0.5 else 1.8
                        else -> if (c.triplet) 1.8 else 0.75
                    } + if (moved == 0.0) 1.0 else 0.0
                    val key = at * 4096L + (ln(beat) * 60).toInt() + 500
                    val old = best[key]
                    if (old == null || cost < old.cost) best[key] = Count(at, off * 0.6, beat, isTriplet || c.triplet && at % 12 != 0, cost, c)
                }
            }
            // After a long silence nothing may fit, and then counting starts again on the next beat.
            if (best.isEmpty()) counts.minByOrNull { it.cost }!!.let {
                best[0] = Count(maxOf(it.place + 3, it.place + Math.round(gap / it.beat * 4).toInt() * 3), 0.0, it.beat, false, it.cost + 8, it)
            }
            counts = ArrayList(if (best.size <= WAYS) best.values else best.values.sortedBy { it.cost }.subList(0, WAYS))
        }
        val out = DoubleArray(times.size)
        var c: Count? = if (times.size == 1) null else counts.minByOrNull { it.cost }
        for (i in times.indices.reversed()) {
            out[i] = (c?.place ?: 0) / 12.0
            pace[i] = c?.beat ?: 0.5
            c = c?.parent
        }
        if (times.size > 1) pace[0] = pace[1]
        return out.toList()
    }

    private const val SLOWEST_START = 1.5
    private const val FASTEST_START = 0.25

    /** People count at about 100 beats a minute when they can. */
    private const val USUAL = 0.58

    /** Seconds the foot follows after the hands. */
    private const val LATE = 0.15
    private const val WAYS = 160

    /** The key signature that fits the notes best, after Krumhansl and Schmuckler. */
    internal fun guessKey(keys: List<KeyPress>): Int {
        if (keys.size < 6) return 0
        val weight = DoubleArray(12)
        for (k in keys) weight[k.pitch % 12] += minOf(1.5, maxOf(0.12, k.to - k.from))
        val mean = weight.average()
        val length = Math.sqrt(weight.sumOf { (it - mean) * (it - mean) })
        if (length < 1e-9) return 0
        // Music comes home at the end, with its key in the bass.
        val end = keys.maxOf { it.from }
        val home = keys.filter { it.from >= end - 0.1 || it.to > end + 0.1 }.minOf { it.pitch } % 12
        var best = 0
        var most = -Double.MAX_VALUE
        for (tonic in 0..11) for ((profile, shift) in listOf(MAJOR to 0, MINOR to 3)) {
            val average = profile.average()
            val size = Math.sqrt(profile.sumOf { (it - average) * (it - average) })
            var sum = 0.0
            for (i in 0..11) sum += (weight[(tonic + i) % 12] - mean) * (profile[i] - average)
            sum /= size * length
            if (tonic == home) sum += 0.1
            // A minor key shares its signature with the major key three keys up.
            val fifths = (Math.floorMod((tonic + shift) * 7 + 5, 12)) - 5
            sum -= abs(fifths) * 1e-3
            if (sum > most) {
                most = sum
                best = fifths
            }
        }
        return best
    }

    private val MAJOR = doubleArrayOf(6.35, 2.23, 3.48, 2.33, 4.38, 4.09, 2.52, 5.19, 2.39, 3.66, 2.29, 2.88)
    private val MINOR = doubleArrayOf(6.33, 2.68, 3.52, 5.38, 2.60, 3.53, 2.54, 4.75, 3.98, 2.69, 3.34, 3.17)
    private val TRACK = Track(0, "Piano", 0, false, 1)

    /** Seconds between the first and the last key of a chord. */
    internal const val TOGETHER = 0.055
}
