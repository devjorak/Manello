package com.manello.core

/** The harmony from [beat] to [end], as a musician would name it, such as "C♯m7" or "A/E". */
class Harmony(val name: String, val beat: Double, val end: Double)

/**
 * Hears which chords a piece goes through.
 *
 * Every pulse of a bar is compared with all chords there are. A new chord costs something, so that passing notes
 * don't count as harmonies of their own. Where nothing fits well, there is no name.
 */
object Harmonies {
    /** A kind of chord, by its steps above the root. The rarer one has to fit better: [cost]. */
    private class Kind(val name: String, val cost: Double, vararg val steps: Int)

    private val kinds = listOf(
        Kind("", 0.0, 0, 4, 7), Kind("m", 0.0, 0, 3, 7),
        Kind("7", 0.05, 0, 4, 7, 10), Kind("m7", 0.07, 0, 3, 7, 10), Kind("maj7", 0.08, 0, 4, 7, 11),
        Kind("dim", 0.08, 0, 3, 6), Kind("dim7", 0.09, 0, 3, 6, 9), Kind("m7♭5", 0.1, 0, 3, 6, 10), Kind("aug", 0.13, 0, 4, 8),
        Kind("sus4", 0.12, 0, 5, 7), Kind("sus2", 0.13, 0, 2, 7), Kind("5", 0.14, 0, 7),
    )

    /** The last one stands for no chord. */
    private val none = kinds.size * 12

    /** How well silence, or a lone line of notes, goes without a name. */
    private const val PLAIN = 0.3
    private const val CHANGE = 0.3

    fun of(song: Song): List<Harmony> {
        val pulses = pulses(song.measures)
        if (pulses.isEmpty()) return emptyList()
        val fits = pulses.map { DoubleArray(none + 1) }
        val basses = IntArray(pulses.size) { -1 }
        val notes = song.notes.filter { it.isPrinted && !it.isGrace }.sortedBy { it.beat }
        val longest = notes.maxOfOrNull { it.beats } ?: 0.0
        var first = 0
        for ((i, p) in pulses.withIndex()) {
            while (first < notes.size && notes[first].beat + longest <= p.start) first++
            val weight = DoubleArray(12)
            var low = 128
            var j = first
            while (j < notes.size && notes[j].beat < p.end - 1e-6) {
                val n = notes[j++]
                val shared = minOf(p.end, n.beat + n.beats) - maxOf(p.start, n.beat)
                if (shared <= 1e-6) continue
                // What is struck on the pulse counts for more than what passes by.
                weight[n.pitch % 12] += shared * (if (n.beat <= p.start + 1e-6) 1.4 else 1.0)
                if (n.pitch < low) low = n.pitch
            }
            val sum = weight.sum()
            if (sum > 0) basses[i] = low % 12
            for (c in 0 until none) fits[i][c] = if (sum > 0) fit(weight, sum, c, low % 12) else -0.2
            fits[i][none] = if (sum > 0) PLAIN else 0.25
        }
        return harmonies(pulses, basses, path(pulses, fits), song.measures)
    }

    private class Pulse(val start: Double, val end: Double, val isFirst: Boolean)

    private fun pulses(measures: List<Measure>) = measures.flatMap { m ->
        // 6/8 has two pulses of three quavers.
        val unit = if (m.numerator >= 6 && m.numerator % 3 == 0 && m.denominator >= 8) 12.0 / m.denominator else if (m.denominator >= 8) m.fullBeats else 4.0 / m.denominator
        val end = m.beat + m.beats
        generateSequence(m.origin) { it + unit }.takeWhile { it < end - 1e-6 }.map { Pulse(maxOf(it, m.beat), minOf(it + unit, end), it <= m.beat + 1e-6) }.filter { it.end > it.start + 1e-6 }.toList()
    }

    private fun fit(weight: DoubleArray, sum: Double, chord: Int, bass: Int): Double {
        val kind = kinds[chord / 12]
        val root = chord % 12
        var inside = 0.0
        var missing = 0.0
        for ((i, step) in kind.steps.withIndex()) {
            val w = weight[(root + step) % 12]
            inside += w
            if (w < sum * 0.02) missing += if (i == 0) 0.4 else if (step == 7) 0.12 else 0.26
        }
        val outside = sum - inside
        return (inside - 1.3 * outside) / sum - missing - kind.cost + if (bass == root) 0.14 else 0.0
    }

    /** The best way through all pulses. */
    private fun path(pulses: List<Pulse>, fits: List<DoubleArray>): IntArray {
        val from = Array(pulses.size) { IntArray(none + 1) }
        var score = fits[0].copyOf()
        for (i in 1 until pulses.size) {
            val best = score.indices.maxBy { score[it] }
            val change = if (pulses[i].isFirst) CHANGE * 0.6 else CHANGE
            val next = DoubleArray(none + 1)
            for (c in next.indices) {
                val stays = score[c] >= score[best] - change
                from[i][c] = if (stays) c else best
                next[c] = fits[i][c] + if (stays) score[c] else score[best] - change
            }
            score = next
        }
        val path = IntArray(pulses.size)
        path[pulses.size - 1] = score.indices.maxBy { score[it] }
        for (i in pulses.size - 1 downTo 1) path[i - 1] = from[i][path[i]]
        return path
    }

    private fun harmonies(pulses: List<Pulse>, basses: IntArray, path: IntArray, measures: List<Measure>): List<Harmony> {
        val all = ArrayList<Harmony>()
        // A bare fifth that fills up while it sounds is the full chord from the start.
        for (i in path.size - 2 downTo 0) if (path[i] / 12 == BARE && path[i + 1] != none && path[i + 1] % 12 == path[i] % 12 && 7 in kinds[path[i + 1] / 12].steps) path[i] = path[i + 1]
        var i = 0
        while (i < path.size) {
            var end = i + 1
            while (end < path.size && path[end] == path[i]) end++
            if (path[i] != none) {
                val kind = kinds[path[i] / 12]
                val fifths = measures.last { it.beat <= pulses[i].start + 1e-6 }.fifths
                val root = place(path[i] % 12, fifths)
                val step = Math.floorMod(basses[i] - path[i] % 12, 12)
                // The bass is spelled from the root: under F♯7 it is A♯ and not B♭.
                val under = if (step != 0 && step in kind.steps) (root + CIRCLE[step]).let { if (it in -8..12) it else place(basses[i], fifths) } else null
                all += Harmony(name(root) + kind.name + if (under != null) "/" + name(under) else "", pulses[i].start, pulses[end - 1].end)
            }
            i = end
        }
        return all
    }

    private val BARE = kinds.indexOfFirst { it.name == "5" }

    /** How far the tones of a chord are from its root on the circle of fifths. */
    private val CIRCLE = intArrayOf(0, -5, 2, -3, 4, -1, -6, 1, 8, -9, -2, 5)

    /** Where a key is on the circle of fifths, C being 0, G 1 and F -1, spelled as near to the key of the music as can be. */
    private fun place(pitch: Int, fifths: Int) = (-3..3).map { pitch * 7 % 12 + it * 12 }.minBy { Math.abs(it - fifths - 1.9) }

    private fun name(place: Int): String {
        val signs = Math.floorDiv(place + 1, 7)
        return "FCGDAEB"[Math.floorMod(place + 1, 7)] + if (signs > 0) "♯".repeat(signs) else "♭".repeat(-signs)
    }
}
