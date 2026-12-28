package com.manello.core

/** A note with the hand and finger (1 = thumb) that plays it. [hand] is null when nobody can. */
class PlayedNote(val note: Note, val hand: Hand?, val finger: Int, val releaseAt: Double)

enum class ProblemKind { TOO_MANY_NOTES, TOO_WIDE, TOO_FAR, TOO_FAST }

/** A place where two hands can't play what is written. */
class Problem(val time: Double, val measure: Int, val kind: ProblemKind, val message: String)

class Fingering(
    /** Same order as [Song.notes]. */
    val notes: List<PlayedNote>,
    val problems: List<Problem>,
    /** Notes the hand must leave early, so the pedal has to carry them. */
    val pedalNotes: Int,
    /** Average effort per strike. Used for the difficulty label. */
    val effort: Double,
    /** Effort of the whole song. */
    val cost: Double = 0.0,
)

/**
 * Finds the easiest way for two hands to play a song.
 *
 * It walks through the song one strike at a time and keeps the best few hundred ways the hands
 * could have got there. Every step must obey [Limits]; among the ones that do, [Comfort] picks.
 * When no way forward is left it searches again from further back with far more candidates and
 * every way of sharing the notes, before it calls a spot impossible.
 */
class FingeringSolver(
    private val song: Song,
    private val size: HandSize,
    /** 1.0 is the written speed, 0.5 is half speed. */
    private val speed: Double = 1.0,
    private val stopAtFirstProblem: Boolean = false,
    /** Work harder to share very fast runs between the hands. */
    private val spreadRuns: Boolean = false,
    private val isCancelled: () -> Boolean = { false },
    private val comfort: Comfort = Comfort(),
    /** Fingers that are already decided, by index in [Song.notes]. 0 leaves the choice open. */
    private val decided: IntArray? = null,
) {
    /** Everything struck at one moment, one entry per key. */
    private class Slice(val time: Double, val pitches: IntArray, val ends: DoubleArray, val written: Array<Hand?>, val members: List<List<Int>>, /** The hands are those of a score, not a guess from a file's tracks. */ val isPrinted: Boolean)

    /** Where the fingers of one hand are. Never changed after it is built. */
    private class HandState(
        /** Last key of each finger 1..5, or -1 when it has been free for a while. */
        val pitch: IntArray,
        val struck: DoubleArray,
        val heldUntil: DoubleArray,
        val duration: DoubleArray,
        val lastTime: Double,
        /** The strike before the last one, for spotting needless hand moves. */
        val beforePitch: Int,
        val beforeFinger: Int,
    ) {
        private val hash = (pitch.contentHashCode() * 31 + struck.contentHashCode()) * 31 + heldUntil.contentHashCode() + beforePitch * 7 + beforeFinger
        override fun hashCode() = hash
        override fun equals(other: Any?) = other is HandState && hash == other.hash && lastTime == other.lastTime &&
            beforePitch == other.beforePitch && beforeFinger == other.beforeFinger &&
            pitch.contentEquals(other.pitch) && struck.contentEquals(other.struck) && heldUntil.contentEquals(other.heldUntil)
    }

    /** Fingers for the notes one hand takes in a slice. [keys] index into the slice. */
    private class Grip(val keys: IntArray, val fingers: IntArray, val cost: Double)

    private class Move(val state: HandState, val grip: Grip?, val cost: Double)

    private class Node(val left: HandState, val right: HandState, val cost: Double, val parent: Node?, val slice: Slice?, val leftGrip: Grip?, val rightGrip: Grip?)

    private class Share(val left: List<Grip>, val right: List<Grip>, val leftMask: Int, val rightMask: Int, val cost: Double)

    private val slices = buildSlices()
    private val problems = ArrayList<Problem>()
    private var wideSearches = 0

    private fun buildSlices(): List<Slice> {
        val out = ArrayList<Slice>()
        val notes = song.notes
        var i = 0
        while (i < notes.size) {
            val t = notes[i].start
            var j = i
            while (j < notes.size && (notes[j].start - t) / speed < TOGETHER) j++
            val byPitch = (i until j).groupBy { notes[it].pitch }.toSortedMap()
            out += Slice(
                t / speed,
                byPitch.keys.toIntArray(),
                byPitch.values.map { m -> m.maxOf { notes[it].end } / speed }.toDoubleArray(),
                byPitch.values.map { m -> m.firstNotNullOfOrNull { notes[it].writtenFor } }.toTypedArray(),
                byPitch.values.toList(),
                notes[i].voice > 0,
            )
            i = j
        }
        return out
    }

    fun solve(): Fingering {
        val fresh = HandState(IntArray(6) { -1 }, DoubleArray(6) { -9.0 }, DoubleArray(6) { -9.0 }, DoubleArray(6), -9.0, -1, 0)
        var beam = listOf(Node(fresh, fresh, 0.0, null, null, null, null))
        val recent = ArrayDeque<List<Node>>()
        val used = ArrayList<Slice>(slices.size)
        val lastStruck = DoubleArray(128) { -9.0 }

        for (original in slices) {
            if (isCancelled()) break
            var slice = original
            val tooSoon = slice.pitches.filter { slice.time - lastStruck[it] < Limits.KEY_REPEAT }
            for (p in slice.pitches) lastStruck[p] = slice.time
            if (tooSoon.isNotEmpty()) {
                report(slice, ProblemKind.TOO_FAST, "${pitchName(tooSoon[0])} repeats faster than a piano key can move.")
                slice = slice.without { it in tooSoon }
            }

            var next = if (slice.pitches.isEmpty()) beam else advance(beam, slice, shares(slice, false), BEAM, BRANCH)
            if (next.isEmpty()) {
                val everyShare = shares(slice, true)
                if (everyShare.isNotEmpty() && wideSearches < MAX_WIDE_SEARCHES) {
                    wideSearches++
                    next = searchWide(recent, used, beam, slice, everyShare)
                }
                if (next.isEmpty()) {
                    explain(slice, everyShare.isEmpty())
                    if (stopAtFirstProblem) break
                    slice = playable(beam, slice)
                    next = if (slice.pitches.isEmpty()) beam else advance(beam, slice, shares(slice, true), BEAM, BRANCH)
                    if (next.isEmpty()) {
                        next = beam
                        slice = slice.without { true }
                    }
                }
            }
            recent.addLast(beam)
            if (recent.size > LOOK_BACK) recent.removeFirst()
            used += slice
            // A skipped slice still needs its own node, so the path has one step per slice.
            beam = if (slice.pitches.isEmpty()) beam.map { Node(it.left, it.right, it.cost, it, null, null, null) } else next
            if (problems.size >= MAX_PROBLEMS) break
        }
        return finish(beam.minByOrNull { it.cost }, used)
    }

    private fun Slice.without(drop: (Int) -> Boolean): Slice {
        val keep = pitches.indices.filter { !drop(pitches[it]) }
        return Slice(
            time, keep.map { pitches[it] }.toIntArray(), keep.map { ends[it] }.toDoubleArray(),
            keep.map { written[it] }.toTypedArray(), keep.map { members[it] }, isPrinted,
        )
    }

    // ---- Search -------------------------------------------------------------------------------

    private fun advance(beam: List<Node>, slice: Slice, shares: List<Share>, width: Int, branch: Int): List<Node> {
        val moves = HashMap<Pair<HandState, Int>, List<Move>>()
        fun movesFor(state: HandState, mask: Int, grips: List<Grip>, hand: Hand) =
            moves.getOrPut(state to (if (hand == Hand.LEFT) mask else -mask - 1)) {
                if (mask == 0) listOf(Move(state, null, 0.0))
                else grips.mapNotNull { strike(state, slice, it, hand) }.sortedBy { it.cost }.take(branch)
            }

        val best = HashMap<Pair<HandState, HandState>, Node>()
        for (node in beam) {
            val memory = Memory(node, slice)
            for (share in shares) {
                val lefts = movesFor(node.left, share.leftMask, share.left, Hand.LEFT)
                if (lefts.isEmpty()) continue
                val rights = movesFor(node.right, share.rightMask, share.right, Hand.RIGHT)
                for (l in lefts) for (r in rights) {
                    val cost = node.cost + share.cost + l.cost + r.cost + crossing(l.state, r.state, slice.time) +
                        memory.habit(l.grip, 0) + memory.habit(r.grip, 1)
                    val key = l.state to r.state
                    val old = best[key]
                    if (old == null || cost < old.cost) best[key] = Node(l.state, r.state, cost, node, slice, l.grip, r.grip)
                }
            }
        }
        return if (best.size <= width) best.values.toList() else best.values.sortedBy { it.cost }.subList(0, width)
    }

    /**
     * What each hand did with the same keys, and with their octaves, a moment ago. Pianists keep one
     * fingering for a pattern when it comes back, and use the same one in every octave of a scale.
     */
    private inner class Memory(node: Node, slice: Slice) {
        private val same = Array(2) { IntArray(slice.pitches.size) }
        private val octave = Array(2) { IntArray(slice.pitches.size) }

        init {
            var at: Node? = node
            var steps = 0
            while (at != null && steps++ < MEMORY) {
                val s = at.slice
                if (s != null) for (h in 0..1) {
                    val grip = (if (h == 0) at.leftGrip else at.rightGrip) ?: continue
                    for (i in grip.keys.indices) for (k in slice.pitches.indices) {
                        val d = Math.abs(s.pitches[grip.keys[i]] - slice.pitches[k])
                        if (d == 0 && same[h][k] == 0) same[h][k] = grip.fingers[i]
                        if (d == 12 && octave[h][k] == 0 && grip.keys.size == 1) octave[h][k] = grip.fingers[i]
                    }
                }
                at = at.parent
            }
        }

        fun habit(grip: Grip?, h: Int): Double {
            if (grip == null) return 0.0
            var cost = 0.0
            for (i in grip.keys.indices) {
                val was = same[h][grip.keys[i]]
                if (was != 0 && was != grip.fingers[i]) cost += comfort[Comfort.OTHER_FINGER]
                val far = octave[h][grip.keys[i]]
                if (grip.keys.size == 1 && far != 0 && far != grip.fingers[i]) cost += comfort[Comfort.OTHER_OCTAVE]
            }
            return cost
        }
    }

    /** Starts again from a few strikes back, with many more candidates. */
    private fun searchWide(recent: List<List<Node>>, used: List<Slice>, beam: List<Node>, slice: Slice, shares: List<Share>): List<Node> {
        advance(beam, slice, shares, BEAM, WIDE_BRANCH).let { if (it.isNotEmpty()) return it }
        for (back in intArrayOf(2, LOOK_BACK)) {
            if (recent.size < back) break
            var wide = recent[recent.size - back]
            for (s in used.subList(used.size - back, used.size)) {
                wide = if (s.pitches.isEmpty()) wide.map { Node(it.left, it.right, it.cost, it, null, null, null) }
                else advance(wide, s, shares(s, true), WIDE_BEAM, WIDE_BRANCH)
            }
            val found = advance(wide, slice, shares, BEAM, WIDE_BRANCH)
            if (found.isNotEmpty()) return found
        }
        return emptyList()
    }

    /** Every sensible way to split the slice between the hands, with the fingers each could use. */
    private fun shares(slice: Slice, wide: Boolean): List<Share> {
        val n = slice.pitches.size
        if (n > MAX_KEYS) return emptyList()
        val out = ArrayList<Share>()
        val leftGrips = HashMap<Int, List<Grip>>()
        val rightGrips = HashMap<Int, List<Grip>>()
        val all = (1 shl n) - 1
        for (left in 0..all) {
            var runs = 1
            for (k in 1 until n) if ((left shr k and 1) != (left shr (k - 1) and 1)) runs++
            if (runs > if (wide) 3 else 2) continue
            val right = all and left.inv()
            val l = leftGrips.getOrPut(left) { grips(slice, left, Hand.LEFT, wide) }
            if (left != 0 && l.isEmpty()) continue
            val r = rightGrips.getOrPut(right) { grips(slice, right, Hand.RIGHT, wide) }
            if (right != 0 && r.isEmpty()) continue
            // Left hand above right hand, or hands threaded into each other. Players only do that
            // where the composer asks for it, and would sooner roll a chord.
            var cost = 0.0
            if (left != 0 && right != 0 && (runs > 2 || Integer.numberOfTrailingZeros(right) < Integer.numberOfTrailingZeros(left))) {
                val asked = (0 until n).all { slice.written[it] == if (left shr it and 1 == 1) Hand.LEFT else Hand.RIGHT }
                if (!asked && runs == 2 && n > 2) continue
                cost = if (asked) 4.0 else 20.0
            }
            out += Share(l, r, left, right, cost)
        }
        return out
    }

    private fun grips(slice: Slice, mask: Int, hand: Hand, wide: Boolean): List<Grip> {
        val count = Integer.bitCount(mask)
        if (count == 0 || count > if (wide) 6 else 5) return emptyList()
        var keys = (0 until slice.pitches.size).filter { mask shr it and 1 == 1 }.toIntArray()
        if (hand == Hand.LEFT) keys = keys.reversedArray()
        // From here on, keys run from the thumb side to the little-finger side.
        val out = ArrayList<Grip>()
        val fingers = IntArray(count)

        fun place(i: Int) {
            if (i == count) {
                out += Grip(keys, fingers.copyOf(), gripCost(slice, keys, fingers, hand))
                return
            }
            val first = if (i == 0) 1 else fingers[i - 1] + 1
            for (f in first..5) {
                val fixed = decided?.get(slice.members[keys[i]][0]) ?: 0
                if (fixed != 0 && (fixed % 10 != f || fixed > 10 && (fixed > 20) != (hand == Hand.LEFT))) continue
                // Leave enough fingers for the keys that remain. The thumb may take two of them.
                if (5 - f < count - 1 - i - (if (wide && i == 0) 1 else 0)) break
                fingers[i] = f
                if ((0 until i).all { fits(fingers[it], slice.pitches[keys[it]], f, slice.pitches[keys[i]], hand) }) place(i + 1)
            }
            if (wide && i == 1 && fingers[0] == 1) {
                val a = slice.pitches[keys[0]]
                val b = slice.pitches[keys[1]]
                if (Limits.thumbCanPressBoth(minOf(a, b), maxOf(a, b))) {
                    fingers[1] = 1
                    place(2)
                }
            }
        }
        place(0)
        return out
    }

    /** Can fingers [a] and [b] go down together on these keys? */
    private fun fits(a: Int, pitchA: Int, b: Int, pitchB: Int, hand: Hand): Boolean {
        if (a == b) return true
        val d = distance(pitchA, pitchB, hand)
        return d >= Limits.narrowest(a, b) && d <= Limits.widest(a, b, size)
    }

    private fun distance(from: Int, to: Int, hand: Hand): Double {
        val d = Keyboard.x(to) - Keyboard.x(from)
        return if (hand == Hand.RIGHT) d else -d
    }

    private fun semitones(from: Int, to: Int, hand: Hand) = if (hand == Hand.RIGHT) to - from else from - to

    /**
     * Moves a hand to [grip], or returns null when it is physically out of the question.
     */
    private fun strike(state: HandState, slice: Slice, grip: Grip, hand: Hand): Move? {
        val t = slice.time
        var cost = grip.cost
        val sinceLast = t - state.lastTime

        // 1. Every finger, and the hand as a whole, must have time to get there.
        var travelled = 0.0
        for (i in grip.keys.indices) {
            val g = grip.fingers[i]
            val p = slice.pitches[grip.keys[i]]
            val old = state.pitch[g]
            if (old >= 0) {
                val moved = Math.abs(Keyboard.x(p) - Keyboard.x(old))
                val need = Limits.fingerTime(moved)
                if (t - state.struck[g] < need - EPS) return null
            }
            for (f in 1..5) {
                if (f == g || state.pitch[f] < 0 || state.struck[f] != state.lastTime) continue
                val a = minOf(f, g)
                val b = maxOf(f, g)
                val d = if (f < g) distance(state.pitch[f], p, hand) else distance(p, state.pitch[f], hand)
                val excess = maxOf(d - Limits.widest(a, b, size), Limits.crossed(a, b) - d)
                if (excess > travelled) travelled = excess
            }
        }
        if (sinceLast < Limits.travelTime(travelled) - EPS) return null

        // 2. Keys still held stay down if the hand can reach that far, or are let go early.
        val pitch = state.pitch.copyOf()
        val struck = state.struck.copyOf()
        val heldUntil = state.heldUntil.copyOf()
        val duration = state.duration.copyOf()
        for (f in 1..5) {
            if (pitch[f] < 0) continue
            val left = heldUntil[f] - t
            val stillDown = left > Limits.slack(duration[f])
            if (stillDown) {
                if (!canKeep(f, pitch[f], slice, grip, hand)) {
                    val again = grip.fingers.indices.any { slice.pitches[grip.keys[it]] == pitch[f] }
                    if (!again) cost += comfort[Comfort.LET_GO] + comfort[Comfort.LET_GO_LONG] * minOf(1.0, left)
                    heldUntil[f] = t
                }
            } else if (t - struck[f] > FORGET_AFTER && t - heldUntil[f] > FORGET_AFTER) {
                pitch[f] = -1
                struck[f] = -9.0
                heldUntil[f] = -9.0
                duration[f] = 0.0
            }
        }

        cost += linkCost(state, slice, grip, hand, sinceLast)

        for (i in grip.keys.indices.reversed()) {
            val f = grip.fingers[i]
            val k = grip.keys[i]
            pitch[f] = slice.pitches[k]
            struck[f] = t
            heldUntil[f] = slice.ends[k]
            duration[f] = slice.ends[k] - t
        }
        val lastFingers = (1..5).filter { state.pitch[it] >= 0 && state.struck[it] == state.lastTime }
        val single = lastFingers.singleOrNull()
        return Move(
            HandState(pitch, struck, heldUntil, duration, t, if (single != null) state.pitch[single] else -1, single ?: 0),
            grip, cost,
        )
    }

    private fun canKeep(f: Int, held: Int, slice: Slice, grip: Grip, hand: Hand): Boolean {
        for (i in grip.keys.indices) {
            val g = grip.fingers[i]
            val p = slice.pitches[grip.keys[i]]
            if (f == g || p == held) return false
            val a = minOf(f, g)
            val b = maxOf(f, g)
            val d = if (f < g) distance(held, p, hand) else distance(p, held, hand)
            if (d > Limits.widest(a, b, size) || d < Limits.crossed(a, b)) return false
        }
        return true
    }

    // ---- Comfort ------------------------------------------------------------------------------

    private fun gripCost(slice: Slice, keys: IntArray, fingers: IntArray, hand: Hand): Double {
        var cost = 0.0
        for (i in keys.indices) {
            val p = slice.pitches[keys[i]]
            val f = fingers[i]
            for (j in 0 until i) {
                if (fingers[j] == 3 && f == 4) cost += comfort[Comfort.CHORD_THREE_FOUR]
                if (fingers[j] == f) cost += 6.0
                else cost += comfort.span(fingers[j], f, semitones(slice.pitches[keys[j]], p, hand), size, true)
            }
            if (keys.size == 1) {
                cost += comfort[if (f >= 4) Comfort.SINGLE_4 + f - 4 else Comfort.SINGLE_1 + f - 1]
                if (Keyboard.isBlack(p)) cost += comfort[Comfort.BLACK_1 + f - 1]
            } else {
                if (f >= 4) cost += comfort[Comfort.CHORD_4 + f - 4]
            }
            if (Keyboard.isBlack(p)) cost += when {
                f == 1 && keys.size == 1 -> comfort[Comfort.THUMB_BLACK_SINGLE]
                f == 1 -> comfort[Comfort.THUMB_BLACK_CHORD]
                f == 5 && keys.size == 1 -> comfort[Comfort.FIFTH_BLACK]
                else -> 0.0
            }
            // Usual landing spots for the thumb. This only settles ties between equal fingerings.
            if (f == 1 && (p % 12 == 0 || p % 12 == if (hand == Hand.RIGHT) 5 else 7)) cost -= 0.1
            // The little finger takes the outside of big chords, and of octaves between white keys.
            val octave = keys.size == 2 && i == 1 && Math.abs(p - slice.pitches[keys[0]]) >= 12 && !Keyboard.isBlack(p)
            if ((keys.size >= 3 && i == keys.size - 1 || octave) && f != 5) cost += comfort[Comfort.CHORD_OUTER]
            val written = slice.written[keys[i]]
            cost += if (written != null) (if (written == hand) 0.0 else if (slice.isPrinted) 18.0 else 8.0)
            else if (hand == Hand.LEFT) ((p - 58) * 0.35).coerceIn(0.0, 6.0)
            else ((60 - p) * 0.35).coerceIn(0.0, 6.0)
        }
        return cost
    }

    private fun linkCost(state: HandState, slice: Slice, grip: Grip, hand: Hand, sinceLast: Double): Double {
        if (state.lastTime < 0) return 0.0
        // With a long rest the hand can settle anywhere, so the way there hardly matters.
        val urgency = when {
            sinceLast > 1.5 -> 0.25
            sinceLast > 0.6 -> 1.0 - (sinceLast - 0.6) / 1.2
            sinceLast < 0.15 -> 1.5
            else -> 1.0
        }
        var sum = 0.0
        var pairs = 0
        val melodic = grip.keys.size == 1 || (1..5).count { state.pitch[it] >= 0 && state.struck[it] == state.lastTime } == 1
        for (f in 1..5) {
            if (state.pitch[f] < 0 || state.struck[f] != state.lastTime) continue
            for (i in grip.keys.indices) {
                sum += pairCost(f, state.pitch[f], grip.fingers[i], slice.pitches[grip.keys[i]], hand, sinceLast, melodic)
                pairs++
            }
        }
        var cost = if (pairs == 0) 0.0 else sum / Math.pow(pairs.toDouble(), comfort[Comfort.CHORD_SHARE])

        if (grip.keys.size == 1 && state.beforeFinger > 0 && pairs == 1) {
            cost += positionChange(state, grip.fingers[0], slice.pitches[grip.keys[0]], hand)
        }
        // Fast runs are easier when both hands share them.
        if (sinceLast < 0.075) cost += (0.075 - sinceLast) * if (spreadRuns) 900 else 120
        return cost * urgency
    }

    private fun pairCost(f: Int, from: Int, g: Int, to: Int, hand: Hand, dt: Double, melodic: Boolean): Double {
        if (f == g) {
            if (from == to) return if (dt < 0.11) comfort[Comfort.REPEAT_FAST] else if (dt < 0.2) comfort[Comfort.REPEAT_MEDIUM] else 0.0
            // Chords slide along as one shape. In a melody the same finger twice breaks the line.
            return if (melodic) comfort[Comfort.SLIDE] + comfort[Comfort.SLIDE_FAR] * minOf(12, Math.abs(to - from))
            else comfort[Comfort.CHORD_SLIDE] + comfort[Comfort.CHORD_SLIDE_FAR] * minOf(12, Math.abs(to - from))
        }
        // Changing fingers on a repeated note only pays off when it is quick.
        // Then the fingers walk towards the thumb, 3 2 1 or 4 3 2 1.
        if (from == to) return (if (dt < 0.2) comfort[Comfort.CHANGE_FAST] else comfort[Comfort.CHANGE_SLOW]) +
            if (g == f - 1 || f == 1 && g >= 3) 0.0 else comfort[Comfort.REPEAT_OUTWARD]
        val a = minOf(f, g)
        val b = maxOf(f, g)
        val d = if (f < g) semitones(from, to, hand) else semitones(to, from, hand)
        val crossed = a == 1 && d < 0
        var cost = if (crossed) comfort.crossing(b, -d) else comfort.span(a, b, d, size, false)
        // Past a certain point it is a leap, and a longer leap is only slightly harder.
        if (Math.abs(d) >= 7 && cost > 5) cost = 5 + (cost - 5) * comfort[Comfort.LEAP] + comfort[Comfort.LEAP_FINGER] * leapFinger(g, d, f < g)
        val fromBlack = Keyboard.isBlack(from)
        val toBlack = Keyboard.isBlack(to)
        if (a == 3 && b == 4) cost += comfort[Comfort.THREE_FOUR]
        // The fourth finger is awkward on a black key next to the third on a white one.
        if (a == 3 && b == 4 && (if (f == 3) !fromBlack && toBlack else fromBlack && !toBlack)) cost += comfort[Comfort.FOURTH_BLACK]
        if (f == 1 && fromBlack && !toBlack || g == 1 && toBlack && !fromBlack) cost += comfort[Comfort.THUMB_FROM_BLACK]
        if (f == 5 && fromBlack && !toBlack || g == 5 && toBlack && !fromBlack) cost += comfort[Comfort.FIFTH_FROM_BLACK]
        if (crossed) {
            val thumbBlack = if (f == 1) fromBlack else toBlack
            val otherBlack = if (f == 1) toBlack else fromBlack
            // A finger on a black key leaves room for the thumb below it.
            if (otherBlack && !thumbBlack) cost -= comfort[Comfort.CROSS_BLACK]
            if (thumbBlack && !otherBlack) cost += comfort[Comfort.CROSS_THUMB_BLACK]
        }
        return cost
    }

    /** After a leap the hand wants to land on the finger that points the way it came from. */
    private fun leapFinger(g: Int, d: Int, rising: Boolean): Double {
        val outward = (d > 0) == rising
        return if (outward) (5 - g) * 0.25 else (g - 1) * 0.25
    }

    /** Looks across three notes to see whether the whole hand had to move. */
    private fun positionChange(state: HandState, g: Int, to: Int, hand: Hand): Double {
        val f = state.beforeFinger
        val from = state.beforePitch
        if (f == g) return if (from == to) 0.0 else comfort[Comfort.SAME_AFTER_ONE]
        if (from == to) return comfort[Comfort.CHANGE_AFTER_ONE]
        val d = if (f < g) semitones(from, to, hand) else semitones(to, from, hand)
        val beyond = comfort.beyond(minOf(f, g), maxOf(f, g), d)
        return if (beyond > 0) comfort[Comfort.MOVE] + minOf(4.0, beyond) * comfort[Comfort.MOVE_FAR] else 0.0
    }

    private fun crossing(left: HandState, right: HandState, now: Double): Double {
        if (left.lastTime < now - 0.5 || right.lastTime < now - 0.5) return 0.0
        fun centre(s: HandState): Double {
            var sum = 0.0
            var n = 0
            for (f in 1..5) if (s.pitch[f] >= 0 && s.struck[f] == s.lastTime) {
                sum += s.pitch[f]
                n++
            }
            return sum / maxOf(1, n)
        }
        return if (centre(left) > centre(right)) 3.0 else 0.0
    }

    // ---- When it can't be played --------------------------------------------------------------

    /** Leaves out as few notes as possible, so the rest of the song still gets fingers. */
    private fun playable(beam: List<Node>, slice: Slice): Slice {
        var s = slice
        while (s.pitches.size > MAX_KEYS) s = s.without { it == s.pitches[s.pitches.size / 2] }
        while (s.pitches.isNotEmpty()) {
            val shares = shares(s, true)
            if (shares.isNotEmpty() && advance(beam, s, shares, 1, 3).isNotEmpty()) return s
            // The top and bottom notes carry the tune and the harmony, so give up inner ones first.
            val inner = s.pitches.sortedBy { p -> -minOf(p - s.pitches.first(), s.pitches.last() - p) }
            val one = inner.firstNotNullOfOrNull { p ->
                val t = s.without { it == p }
                val rest = shares(t, true)
                if (rest.isNotEmpty() && advance(beam, t, rest, 1, 3).isNotEmpty()) t else null
            }
            if (one != null) return one
            val middle = s.pitches[s.pitches.size / 2]
            s = s.without { it == middle }
        }
        return s
    }

    private fun report(slice: Slice, kind: ProblemKind, message: String) {
        val t = slice.time * speed
        problems += Problem(t, song.measureAt(t), kind, message)
    }

    private fun explain(slice: Slice, chordItself: Boolean) {
        val n = slice.pitches.size
        when {
            chordItself && n > MAX_KEYS -> report(slice, ProblemKind.TOO_MANY_NOTES, "$n notes at the same time, and two hands have 10 fingers.")
            chordItself -> {
                val low = pitchName(slice.pitches.first())
                val high = pitchName(slice.pitches.last())
                report(slice, ProblemKind.TOO_WIDE, "This $n-note chord from $low to $high is too spread out for two hands to press at once.")
            }
            else -> {
                val keys = slice.pitches.joinToString(" ") { pitchName(it) }
                report(slice, ProblemKind.TOO_FAR, "Neither hand can get to $keys in time after the notes before it.")
            }
        }
    }

    // ---- Result -------------------------------------------------------------------------------

    private fun finish(last: Node?, used: List<Slice>): Fingering {
        val path = ArrayList<Node>()
        var node = last
        while (node?.parent != null) {
            path += node
            node = node.parent
        }
        path.reverse()

        val hands = arrayOfNulls<Hand>(song.notes.size)
        val fingers = IntArray(song.notes.size)
        val release = DoubleArray(song.notes.size) { song.notes[it].end }
        var pedal = 0
        var strikes = 0

        for (hand in Hand.entries) {
            val down = arrayOfNulls<List<Int>>(6)
            for ((slice, step) in used.zip(path)) {
                val grip = (if (hand == Hand.LEFT) step.leftGrip else step.rightGrip) ?: continue
                strikes++
                for (f in 1..5) {
                    val held = down[f] ?: continue
                    val first = song.notes[held[0]]
                    val end = held.maxOf { release[it] }
                    val t = slice.time * speed
                    if (end <= t) {
                        down[f] = null
                    } else if (!canKeep(f, first.pitch, slice, grip, hand)) {
                        val again = grip.keys.any { slice.pitches[it] == first.pitch }
                        if (!again && end - t > Limits.slack(first.duration)) pedal++
                        for (n in held) release[n] = minOf(release[n], maxOf(t - 0.01, song.notes[n].start + 0.02))
                        down[f] = null
                    }
                }
                val pressed = HashMap<Int, List<Int>>()
                for (i in grip.keys.indices) {
                    val members = slice.members[grip.keys[i]]
                    for (m in members) {
                        hands[m] = hand
                        fingers[m] = grip.fingers[i]
                    }
                    pressed.merge(grip.fingers[i], members) { a, b -> a + b }
                }
                for ((f, m) in pressed) down[f] = m
            }
        }
        val notes = song.notes.mapIndexed { i, n -> PlayedNote(n, hands[i], fingers[i], release[i]) }
        return Fingering(notes, problems, pedal, (last?.cost ?: 0.0) / maxOf(1, strikes), last?.cost ?: 0.0)
    }

    private companion object {
        const val TOGETHER = 0.015
        const val EPS = 1e-6
        const val MEMORY = 16
        const val BEAM = 80
        const val BRANCH = 6
        const val WIDE_BEAM = 1500
        const val WIDE_BRANCH = 60
        const val LOOK_BACK = 6
        const val MAX_WIDE_SEARCHES = 12
        const val MAX_PROBLEMS = 300
        const val MAX_KEYS = 12
        const val FORGET_AFTER = 1.0
    }
}
