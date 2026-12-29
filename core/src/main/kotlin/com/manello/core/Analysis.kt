package com.manello.core

enum class Verdict {
    /** Two hands can play every note. */
    POSSIBLE,

    /** Every key can be struck in time, but some long notes need the sustain pedal. */
    POSSIBLE_WITH_PEDAL,

    /** Works when chords wider than the hand are rolled quickly from bottom to top. */
    POSSIBLE_WITH_ROLLS,

    /** Fails for the chosen hand size, but a bigger hand can do it. */
    NEEDS_BIGGER_HANDS,

    NOT_POSSIBLE,
}

enum class Difficulty(val label: String) { EASY("Easy"), MEDIUM("Medium"), HARD("Hard"), EXPERT("Expert") }

class Analysis(
    val verdict: Verdict,
    /** The song as it should be played. Rolled chords have staggered starts here. */
    val song: Song,
    val fingering: Fingering,
    val difficulty: Difficulty,
    val handSize: HandSize,
    /** What to keep to get this answer again quickly. */
    val plan: Plan,
    /** Set for [Verdict.NEEDS_BIGGER_HANDS]. */
    val neededSize: HandSize? = null,
    /** For [Verdict.NOT_POSSIBLE]: the fastest speed, as a percentage, at which it does work. */
    val worksAtSpeed: Int? = null,
    /** Start times of the chords that have to be rolled. */
    val rolledChords: List<Double> = emptyList(),
) {
    val canPlay get() = verdict == Verdict.POSSIBLE || verdict == Verdict.POSSIBLE_WITH_PEDAL || verdict == Verdict.POSSIBLE_WITH_ROLLS

    /** How many notes have to be left out before the rest can be played. */
    val unplayable get() = fingering.notes.count { it.hand == null }
}

/**
 * The decisions behind an [Analysis]: where ornaments were given time, which chords were rolled,
 * and the finger for every note (11 to 15 for the right hand, 21 to 25 for the left).
 */
class Plan(val eased: List<Double>, val rolled: List<Double>, val fingers: IntArray) {
    fun encode() = listOf(eased.joinToString(" "), rolled.joinToString(" "), fingers.joinToString("") { if (it == 0) "-" else CODES[it].toString() }).joinToString("\n")

    companion object {
        private val CODES = (11..15).associateWith { "abcde"[it - 11] } + (21..25).associateWith { "ABCDE"[it - 21] }
        private val BACK = CODES.entries.associate { it.value to it.key }

        fun decode(text: String): Plan? {
            val lines = text.trimEnd('\n').split('\n')
            if (lines.size != 3) return null
            fun times(line: String) = line.split(' ').mapNotNull { it.toDoubleOrNull() }
            return Plan(times(lines[0]), times(lines[1]), IntArray(lines[2].length) { BACK[lines[2][it]] ?: 0 })
        }
    }
}

/** Works out the fingering and gives an honest answer on whether the song can be played. */
object Analyzer {
    /**
     * With [known] from an earlier [Analysis.plan] of the same song and hand this is quick. The
     * old answer is still checked in full, and thrown away if it does not hold. [isQuick] doesn't ask what else would help.
     */
    fun analyze(written: Song, size: HandSize, known: Plan? = null, isQuick: Boolean = false, isCancelled: () -> Boolean = { false }): Analysis {
        if (known != null) replay(written, size, known, isCancelled)?.let { return it }
        var song = written
        var fingering = finger(song, size, 1.0, false, isCancelled)

        // Files write ornaments as next to nothing. Pianists give them the time they need.
        var eased = emptyList<Double>()
        val hurried = fingering.problems.filter { it.kind == ProblemKind.TOO_FAST || it.kind == ProblemKind.TOO_FAR }.map { it.time }
        if (hurried.isNotEmpty()) {
            val attempt = song.withEasedOrnaments(hurried)
            if (attempt !== song) {
                val second = finger(attempt, size, 1.0, false, isCancelled)
                if (second.problems.size < fingering.problems.size) {
                    song = attempt
                    fingering = second
                    eased = hurried
                }
            }
        }

        var rolled = emptyList<Double>()
        var tried = emptyList<Double>()
        val wide = fingering.problems.filter { it.kind == ProblemKind.TOO_WIDE }.map { it.time }
        if (wide.isNotEmpty()) {
            // Pianists roll chords they can't span. Keep the roll only where it solves something.
            val attempt = song.withRolls(wide, size)
            val second = finger(attempt, size, 1.0, false, isCancelled)
            if (second.problems.size < fingering.problems.size) {
                song = attempt
                fingering = second
                tried = wide
                rolled = wide.filter { t -> second.problems.none { Math.abs(it.time - t) < ROLL_LENGTH } }
            }
        }
        val plan = Plan(eased, tried, fingering.codes())
        if (isQuick && fingering.problems.isNotEmpty()) return Analysis(Verdict.NOT_POSSIBLE, song, fingering, difficulty(song, fingering), size, plan, rolledChords = rolled)
        return judge(song, size, fingering, rolled, plan, isCancelled)
    }

    /**
     * Gives note number [index] of [old] another finger, 1 to 5 of [hand], or the best one again when
     * [hand] is null. The notes around it adapt, except the ones in [own], which the user chose before.
     * Returns null when no hand can do that.
     */
    fun refinger(old: Analysis, index: Int, hand: Hand?, finger: Int, own: Set<Int>, isCancelled: () -> Boolean = { false }): Analysis? {
        val song = old.song
        val at = song.notes[index].start
        val codes = old.fingering.codes()
        // As little as possible changes. Only when that does not work, more of the piece may move.
        for (around in doubleArrayOf(0.0, 1.0, 3.0, 10.0)) {
            val decided = IntArray(codes.size) { i -> if (Math.abs(song.notes[i].start - at) <= around && i !in own) 0 else codes[i] }
            decided[index] = if (hand == null) 0 else finger + if (hand == Hand.RIGHT) 10 else 20
            // The same key twice at once has one finger.
            for (i in codes.indices) if (song.notes[i].pitch == song.notes[index].pitch && Math.abs(song.notes[i].start - at) < 0.015) decided[i] = decided[index]
            if (hand == null && around == 0.0) continue
            val fingering = FingeringSolver(song, old.handSize, isCancelled = isCancelled, decided = decided).solve()
            if (isCancelled()) return null
            if (fingering.problems.isNotEmpty() || Referee.check(song, fingering, old.handSize, 1.0).isNotEmpty()) continue
            return judge(song, old.handSize, fingering, old.rolledChords, Plan(old.plan.eased, old.plan.rolled, fingering.codes()), isCancelled)
        }
        return null
    }

    private fun Fingering.codes() = IntArray(notes.size) { i -> notes[i].let { if (it.hand == null) 0 else it.finger + if (it.hand == Hand.RIGHT) 10 else 20 } }

    private fun replay(written: Song, size: HandSize, plan: Plan, isCancelled: () -> Boolean): Analysis? {
        val song = written.withEasedOrnaments(plan.eased).withRolls(plan.rolled, size)
        if (plan.fingers.size != song.notes.size || plan.fingers.any { it == 0 }) return null
        val fingering = FingeringSolver(song, size, isCancelled = isCancelled, decided = plan.fingers).solve()
        if (fingering.problems.isNotEmpty() || Referee.check(song, fingering, size, 1.0).isNotEmpty()) return null
        return judge(song, size, fingering, plan.rolled, plan, isCancelled)
    }

    private fun judge(song: Song, size: HandSize, fingering: Fingering, rolled: List<Double>, plan: Plan, isCancelled: () -> Boolean): Analysis {
        val difficulty = difficulty(song, fingering)
        if (fingering.problems.isEmpty()) {
            val verdict = when {
                rolled.isNotEmpty() -> Verdict.POSSIBLE_WITH_ROLLS
                fingering.pedalNotes > 0 -> Verdict.POSSIBLE_WITH_PEDAL
                else -> Verdict.POSSIBLE
            }
            return Analysis(verdict, song, fingering, difficulty, size, plan, rolledChords = rolled)
        }
        // Smallest hand first: the verdict names the least that is needed.
        val hopeless = fingering.problems.size > 60
        for (bigger in HandSize.entries.filter { it.span > size.span && !hopeless }) {
            if (works(song, bigger, 1.0, isCancelled)) {
                return Analysis(Verdict.NEEDS_BIGGER_HANDS, song, fingering, difficulty, size, plan, neededSize = bigger, rolledChords = rolled)
            }
        }
        val onlyTiming = !hopeless && fingering.problems.none { it.kind == ProblemKind.TOO_WIDE || it.kind == ProblemKind.TOO_MANY_NOTES }
        val speed = if (onlyTiming) fastestSpeed { works(song, size, it / 100.0, isCancelled) } else null
        return Analysis(Verdict.NOT_POSSIBLE, song, fingering, difficulty, size, plan, worksAtSpeed = speed, rolledChords = rolled)
    }

    private fun fastestSpeed(works: (Int) -> Boolean): Int? =
        if (works(50)) intArrayOf(90, 75, 60).firstOrNull(works) ?: 50 else if (works(25)) 25 else null

    /**
     * Spreads up to four very short notes that lead into a longer one, near each of [times]. The
     * longer note stays on its beat, and the ornament takes its time from the note before.
     */
    private fun Song.withEasedOrnaments(times: List<Double>): Song {
        if (times.isEmpty()) return this
        val moved = HashMap<Note, Note>()
        for (hand in listOf(Hand.RIGHT, Hand.LEFT, null)) {
            val part = notes.filter { it.writtenFor == hand }
            val onsets = part.map { it.start }.distinct()
            for (t in times) {
                // The chain of quick onsets around the problem.
                val at = onsets.indices.minByOrNull { Math.abs(onsets[it] - t) } ?: continue
                if (Math.abs(onsets[at] - t) > ORNAMENT) continue
                var last = at
                while (last + 1 < onsets.size && onsets[last + 1] - onsets[last] < ORNAMENT) last++
                var first = at
                while (first > 0 && onsets[first] - onsets[first - 1] < ORNAMENT) first--
                val count = last - first
                if (count !in 1..4) continue
                val before = if (first > 0) onsets[first - 1] else onsets[first] - 1.0
                val main = onsets[last]
                fun pitches(k: Int) = part.filter { it.start == onsets[k] }.map { Keyboard.x(it.pitch) }
                // A hand that has to jump out of the ornament needs longer.
                val far = (first until last).maxOf { k -> pitches(k).minOf { a -> pitches(k + 1).minOf { b -> Math.abs(a - b) } } }
                val step = minOf(0.08 + maxOf(0.0, far - 120) / 2600, (main - before) / (count + 1))
                for (n in part) {
                    val k = onsets.indexOf(n.start)
                    if (k in first until last && n !in moved) {
                        val start = minOf(n.start, main - (last - k) * step)
                        moved[n] = n.copy(start = start, end = if (n.end > main + 0.02) n.end else start + step)
                    } else if (n.start < onsets[first] && n.end > main - count * step && n.end <= main + 0.02 && n !in moved) {
                        // The note before gives way.
                        moved[n] = n.copy(end = maxOf(n.start + 0.03, main - count * step))
                    }
                }
            }
        }
        if (moved.isEmpty()) return this
        return withNotes(notes.map { moved[it] ?: it }.sortedWith(noteOrder))
    }

    /** Written notes closer together than this are an ornament when a longer note follows. */
    private const val ORNAMENT = 0.07

    /** Staggers the chords that start at [times], lowest key first. */
    private fun Song.withRolls(times: List<Double>, size: HandSize): Song {
        val out = ArrayList<Note>(notes.size)
        var i = 0
        while (i < notes.size) {
            val t = notes[i].start
            var j = i
            while (j < notes.size && notes[j].start - t < 0.015) j++
            val chord = notes.subList(i, j)
            val keys = chord.map { it.pitch }.distinct().sorted()
            if (canRoll(keys, size) && times.any { Math.abs(it - t) < 1e-6 }) {
                val step = minOf(ROLL_STEP, ROLL_LENGTH / (keys.size - 1))
                for (n in chord) {
                    val start = t + keys.indexOf(n.pitch) * step
                    out += n.copy(start = start, end = maxOf(n.end, start + 0.05))
                }
            } else {
                out += chord
            }
            i = j
        }
        return withNotes(out.sortedWith(noteOrder))
    }

    /** A roll lets the hand swing a little past its span. It doesn't let it leap to another place. */
    private fun canRoll(keys: List<Int>, size: HandSize): Boolean {
        fun reach(part: List<Int>) = part.isEmpty() || part.size <= 5 && Keyboard.x(part.last()) - Keyboard.x(part.first()) <= size.span + 70
        return keys.size >= 2 && (0..keys.size).any { reach(keys.take(it)) && reach(keys.drop(it)) }
    }

    private const val ROLL_STEP = 0.04
    private const val ROLL_LENGTH = 0.2

    private fun works(song: Song, size: HandSize, speed: Double, isCancelled: () -> Boolean) =
        finger(song, size, speed, true, isCancelled).problems.isEmpty() && !isCancelled()

    /** Never trusts the search alone: its answer is replayed against the limits before it counts as a yes. */
    private fun finger(song: Song, size: HandSize, speed: Double, stopEarly: Boolean, isCancelled: () -> Boolean): Fingering {
        val first = FingeringSolver(song, size, speed, stopEarly, false, isCancelled).solve()
        val objections = Referee.check(song, first, size, speed)
        if (objections.isEmpty()) return first
        if (first.problems.isEmpty()) {
            val second = FingeringSolver(song, size, speed, stopEarly, true, isCancelled).solve()
            if (second.problems.isEmpty() && Referee.check(song, second, size, speed).isEmpty()) return second
        }
        return Fingering(first.notes, (first.problems + objections).sortedBy { it.time }, first.pedalNotes, first.effort)
    }

    private const val WINDOW = 6.0

    private fun difficulty(song: Song, f: Fingering): Difficulty {
        // The hard places decide how hard a piece is, not the quiet pages between them.
        val windows = song.notes.groupBy { (it.start / WINDOW).toInt() }.values.map { part ->
            val strikes = part.map { Math.round(it.start * 50) }.distinct().size
            strikes / WINDOW * 0.55 + (part.size.toDouble() / strikes - 1) * 0.9
        }.sorted()
        val score = windows[(windows.size * 0.85).toInt().coerceAtMost(windows.size - 1)] + f.effort * 0.35 +
            // Ten minutes are harder than one, for the memory and for the arms.
            (kotlin.math.log2(maxOf(1.0, song.duration) / 120) * 0.5).coerceIn(-0.9, 1.2)
        return when {
            score < 3.3 -> Difficulty.EASY
            score < 4.85 -> Difficulty.MEDIUM
            score < 7.0 -> Difficulty.HARD
            else -> Difficulty.EXPERT
        }
    }
}

/**
 * Replays a finished fingering note by note and checks every physical limit from scratch.
 * It shares no search code with [FingeringSolver], so a mistake there can't turn into a
 * false "yes, you can play this".
 */
object Referee {
    fun check(song: Song, f: Fingering, size: HandSize, speed: Double): List<Problem> {
        val out = ArrayList<Problem>()
        fun fail(t: Double, kind: ProblemKind, why: String) {
            out += Problem(t, song.measureAt(t), kind, why)
        }
        val unplayed = f.notes.firstOrNull { it.hand == null }
        if (unplayed != null && f.problems.isEmpty()) {
            fail(unplayed.note.start, ProblemKind.TOO_FAR, "No finger is free for ${pitchName(unplayed.note.pitch)}.")
        }
        for (hand in Hand.entries) checkHand(strikes(f.notes, speed), hand, size, speed, ::fail)

        val lastStrike = HashMap<Int, Double>()
        for (p in f.notes) if (p.hand != null) {
            val before = lastStrike.put(p.note.pitch, p.note.start) ?: continue
            val gap = (p.note.start - before) / speed
            if (gap > 0.015 && gap < Limits.KEY_REPEAT - 1e-6) {
                fail(p.note.start, ProblemKind.TOO_FAST, "${pitchName(p.note.pitch)} repeats faster than a piano key can move.")
            }
        }
        checkSharedLine(f.notes, speed, ::fail)
        return out.distinctBy { it.time }
    }

    /**
     * Two hands taking turns on one fast line look fine finger by finger, yet nobody can
     * weave them together that quickly. Notes far apart are two separate parts, not a line.
     */
    private fun checkSharedLine(notes: List<PlayedNote>, speed: Double, fail: (Double, ProblemKind, String) -> Unit) {
        val line = ArrayList<PlayedNote>()
        for (n in notes) if (n.hand != null && (line.isEmpty() || (n.note.start - line.last().note.start) / speed > 0.015)) line += n
        val n = Limits.SHARED_LINE.strikes - 1
        for (i in n until line.size) {
            if ((line[i].note.start - line[i - n].note.start) / speed >= n * Limits.SHARED_LINE.step - 1e-6) continue
            val turns = (i - n + 1..i).filter { line[it].hand != line[it - 1].hand }
            if (turns.size < 3) continue
            val leaps = turns.map { Math.abs(line[it].note.pitch - line[it - 1].note.pitch) }.sorted()
            if (leaps[leaps.size / 2] <= 7) {
                fail(line[i].note.start, ProblemKind.TOO_FAST, "This run is faster than ${(1 / Limits.SHARED_LINE.step).toInt()} notes a second, too fast even for two hands taking turns.")
            }
        }
    }

    /** Keys that go down within a hundredth of a second or so count as one strike. */
    private fun strikes(notes: List<PlayedNote>, speed: Double): List<List<PlayedNote>> {
        val out = ArrayList<MutableList<PlayedNote>>()
        for (n in notes) {
            val last = out.lastOrNull()
            if (last != null && (n.note.start - last[0].note.start) / speed < 0.015) last += n else out += mutableListOf(n)
        }
        return out
    }

    private fun checkHand(all: List<List<PlayedNote>>, hand: Hand, size: HandSize, speed: Double, fail: (Double, ProblemKind, String) -> Unit) {
        val name = if (hand == Hand.LEFT) "left" else "right"
        fun gap(a: PlayedNote, b: PlayedNote): Double {
            val d = Keyboard.x(b.note.pitch) - Keyboard.x(a.note.pitch)
            return if (hand == Hand.RIGHT) d else -d
        }

        val strikes = all.map { s -> s.filter { it.hand == hand } }.filter { it.isNotEmpty() }
        val lastByFinger = arrayOfNulls<PlayedNote>(6)
        var down = listOf<PlayedNote>()

        for ((i, strike) in strikes.withIndex()) {
            val t = strike[0].note.start
            down = down.filter { it.releaseAt > t + 0.002 }
            for ((k, n) in strike.withIndex()) {
                for (o in strike.subList(0, k)) {
                    if (o.note.pitch == n.note.pitch) continue
                    if (o.finger == n.finger) {
                        val low = minOf(o.note.pitch, n.note.pitch)
                        val high = maxOf(o.note.pitch, n.note.pitch)
                        if (n.finger != 1 || !Limits.thumbCanPressBoth(low, high)) {
                            fail(t, ProblemKind.TOO_MANY_NOTES, "The $name hand would need one finger on two keys.")
                        }
                        continue
                    }
                    val (a, b) = if (o.finger < n.finger) o to n else n to o
                    val d = gap(a, b)
                    if (d < Limits.narrowest(a.finger, b.finger) - 0.01 || d > Limits.widest(a.finger, b.finger, size) + 0.01) {
                        fail(t, ProblemKind.TOO_WIDE, "The $name hand can't stretch that far.")
                    }
                }
                for (o in down) {
                    if (o.note.pitch == n.note.pitch) continue
                    // Overlap shorter than normal touch is just legato.
                    if (o.releaseAt - t <= Limits.slack(o.note.duration)) continue
                    if (o.finger == n.finger) {
                        fail(t, ProblemKind.TOO_MANY_NOTES, "The $name hand has no free finger.")
                        continue
                    }
                    val (a, b) = if (o.finger < n.finger) o to n else n to o
                    val d = gap(a, b)
                    if (d < Limits.crossed(a.finger, b.finger) - 0.01 || d > Limits.widest(a.finger, b.finger, size) + 0.01) {
                        fail(t, ProblemKind.TOO_WIDE, "The $name hand can't hold ${pitchName(o.note.pitch)} and reach ${pitchName(n.note.pitch)}.")
                    }
                }
                val same = lastByFinger[n.finger]
                if (same != null) {
                    val need = Limits.fingerTime(Math.abs(gap(same, n)))
                    if ((t - same.note.start) / speed < need - 0.016) {
                        fail(t, ProblemKind.TOO_FAST, "The $name hand can't get to ${pitchName(n.note.pitch)} in time.")
                    }
                }
                if (i > 0) for (o in strikes[i - 1]) {
                    if (o.finger == n.finger) continue
                    val (a, b) = if (o.finger < n.finger) o to n else n to o
                    val d = gap(a, b)
                    val travel = maxOf(d - Limits.widest(a.finger, b.finger, size), Limits.crossed(a.finger, b.finger) - d)
                    if ((t - strikes[i - 1][0].note.start) / speed < Limits.travelTime(travel) - 0.016) {
                        fail(t, ProblemKind.TOO_FAR, "The $name hand can't get to ${pitchName(n.note.pitch)} in time.")
                    }
                }
            }
            for (r in Limits.RUNS) {
                val n = r.strikes - 1
                if (i >= n && (t - strikes[i - n][0].note.start) / speed < n * r.step - 1e-6) {
                    fail(t, ProblemKind.TOO_FAST, "The $name hand would have to play more than ${(1 / r.step).toInt()} notes a second.")
                }
            }
            for (n in strike) lastByFinger[n.finger] = n
            down = down + strike
        }
    }
}
