package com.manello.core

import java.util.stream.IntStream
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.exp
import kotlin.math.sin

/**
 * One hand at one moment. [tips] holds x, y, z of every fingertip from the thumb on and is, like
 * [palm], in the space of [HandPoser], where a left hand is mirrored.
 */
class HandPose(private val poser: HandPoser, val hand: Hand, val palm: HandPoser.Palm, val tips: DoubleArray, val pressed: BooleanArray) {
    private val direction get() = if (hand == Hand.RIGHT) 1.0 else -1.0

    /** Place on the keyboard in millimetres. */
    fun x(finger: Int) = tips[finger * 3] * direction
    fun y(finger: Int) = tips[finger * 3 + 1]

    /** This pose on its way to [other] of the same hand. [part] goes from 0 to 1. */
    fun towards(other: HandPose, part: Double): HandPose {
        fun mix(a: Double, b: Double) = a + (b - a) * part
        val q = other.palm
        return HandPose(
            poser, hand,
            HandPoser.Palm(mix(palm.x, q.x), mix(palm.y, q.y), mix(palm.height, q.height), mix(palm.yaw, q.yaw), mix(palm.roll, q.roll)),
            DoubleArray(15) { mix(tips[it], other.tips[it]) }, if (part < 0.5) pressed else other.pressed,
        )
    }

    internal fun strain() = poser.strain(palm, tips)

    /** The matrices that bend [HandModel] into this pose. */
    fun bones(miss: DoubleArray? = null) = FloatArray(HandModel.BONES * 12).also { poser.pose(palm, tips, it, miss) }
}

/** Where on a key a finger lands. Shared by songs and by live playing. */
internal object Landing {
    const val DOWN = -8.0
    const val BLACK_TOP = 12.0

    /** Nearest and furthest good spot from the front edge of the keys. */
    fun near(f: Int, black: Boolean) = if (black) (if (f == 0) 56.0 else 62.0) else if (f == 0) 9.0 else 14.0
    fun far(f: Int, black: Boolean, deep: Boolean) = if (black) 100.0 else if (f == 0) 40.0 else if (deep) 66.0 else 48.0

    /** With the thumb or little finger on a black key, the others move in between the black keys. */
    fun deep(fingers: List<Int>, blacks: List<Boolean>) = fingers.indices.any { blacks[it] && (fingers[it] == 0 || fingers[it] == 4) }

    /** A finger lands a little off centre when that is closer to where it hangs. */
    fun x(f: Int, key: Double, black: Boolean, palm: HandPoser.Palm, poser: HandPoser): Double {
        val room = if (black) 1.5 else 4.0
        return key + (palm.x + poser.restX(f, palm) - key).coerceIn(-room, room)
    }

    fun key(f: Int, x: Double, black: Boolean, deep: Boolean) = HandPoser.Key(f, x, near(f, black), far(f, black, deep), down(black))

    fun down(black: Boolean) = (if (black) BLACK_TOP else 0.0) + DOWN

    /** Free fingers wait close to the keys, and clear of the black ones. */
    fun hover(y: Double) = 8.0 + 11.0 * ease((y - 42) / 12)

    /** The furthest back the middle finger rests while every finger in [fingers] reaches its key. */
    fun palmY(fingers: List<Int>, blacks: List<Boolean>, poser: HandPoser): Double {
        val straight = HandPoser.Palm(0.0, 0.0, 0.0, 0.0, 0.0)
        val deep = deep(fingers, blacks)
        val low = fingers.indices.maxOf { near(fingers[it], blacks[it]) - poser.restY(fingers[it], straight) }
        val high = fingers.indices.minOf { far(fingers[it], blacks[it], deep) - poser.restY(fingers[it], straight) }
        return if (low <= high) HOME.coerceIn(low, high) else (low + high) / 2
    }

    const val HOME = 47.0

    /** How far a free finger may lag behind the place where it hangs. */
    fun trail(f: Int) = if (f == 0) 60.0 else 24.0

    /**
     * Makes the fingers belong to one hand. Idle ones go along with their neighbours, as tendons
     * make them, keep clear of each other, and no finger is ever longer than it is.
     */
    fun relax(poser: HandPoser, palm: HandPoser.Palm, tips: DoubleArray, pressed: BooleanArray, busy: DoubleArray) {
        val offX = DoubleArray(5) { (tips[it * 3] - palm.x - poser.restX(it, palm)) * busy[it] }
        for (f in 1..4) {
            var x = 0.0
            if (f > 1) x += offX[f - 1] * 0.45
            if (f < 4) x += offX[f + 1] * 0.45
            tips[f * 3] += x.coerceIn(-20.0, 20.0) * (1 - busy[f])
        }
        for (f in 2..4) if (!pressed[f]) tips[f * 3] = maxOf(tips[f * 3], tips[f * 3 - 3] + BESIDE)
        for (f in 3 downTo 1) if (!pressed[f]) tips[f * 3] = minOf(tips[f * 3], tips[f * 3 + 3] - BESIDE)
        for (f in 1..4) if (!pressed[f]) tips[f * 3 + 1] = soften(tips[f * 3 + 1], 114.0, 14.0)
        for (f in 0..4) poser.restrain(f, palm, tips, pressed[f])
    }

    /**
     * The keys end at the wood of the piano. A hand that has to go far in stops before it, and its long fingers
     * curl up instead of reaching over the end.
     */
    fun stop(palmY: Double) = soften(palmY, HandPoser.DEEPEST, 14.0)

    /** Up to [from] everything stays as it is. From there on it gets slower, and never passes [from] + [room]. */
    private fun soften(y: Double, from: Double, room: Double) = if (y <= from) y else from + room * (1 - exp(-(y - from) / room))

    /** Closest two fingertips can be. */
    private const val BESIDE = 14.0

    /** The forearm comes from the elbow beside the body, so the hand turns as it moves out. */
    fun yaw(x: Double, elbow: Double) = (atan2(x - elbow, 420.0) * 0.58).coerceIn(-0.36, 0.45)

    /** The hand leans to the side that plays. */
    fun roll(fingers: List<Int>) = if (fingers.isEmpty()) 0.0 else (fingers.average() - 2) * 0.045
}

internal fun HandPoser.Palm.moved(s: Shift) = HandPoser.Palm(x + s.out, Landing.stop(y + s.deep), height + s.up, yaw, roll)

internal fun ease(u: Double): Double {
    val v = u.coerceIn(0.0, 1.0)
    return v * v * (3 - 2 * v)
}

/**
 * The weight of the arm. Piano keys are heavy, so pianists do not push them with the fingers alone: the hand rises a
 * little, falls into the key, sinks as the key stops, and floats back up while the finger holds on.
 */
internal object ArmWeight {
    /** How strongly keys are struck: around 1 for one key at a medium loudness, more for loud chords. */
    fun force(velocity: Int, keys: Int) = ((velocity / 80.0) * (velocity / 80.0) * (0.75 + 0.17 * keys)).coerceIn(0.25, 1.7)

    /** Millimetres the hand is below its place, [since] seconds after a strike. */
    fun sink(since: Double, force: Double): Double {
        if (since <= 0) return 0.0
        val u = since / DEEPEST
        return DEEP * force * u * u * exp(2 * (1 - u))
    }

    /** Millimetres the hand is above its place, [left] seconds before a strike. */
    fun lift(left: Double, force: Double): Double {
        if (left <= 0 || left >= AHEAD) return 0.0
        val u = sin(Math.PI * left / AHEAD)
        return HIGH * force * u * u
    }

    const val AHEAD = 0.3
    const val AFTER = 0.7

    /** Millimetres the hand moves towards the keys for each one it sinks. */
    const val FORWARD = 0.7
    private const val DEEPEST = 0.075
    private const val DEEP = 7.0
    private const val HIGH = 5.5
}

/**
 * Turns a fingering into the movement of one hand, the way trained pianists move: the arm glides
 * ahead of the fingers, the thumb is already under the hand before its key comes, big leaps go
 * through the air, and fingers wait close to the keys.
 */
class HandMotion(notes: List<PlayedNote>, private val hand: Hand, size: HandSize = HandSize.MEDIUM) {
    private class Strike(val time: Double, val fingers: List<Int>, val keys: List<Double>, val blacks: List<Boolean>, val struck: List<Boolean>, val releaseAt: Double, val force: Double)

    /** A place the hand passes through. */
    private class Knot(val time: Double, val x: Double, val y: Double, val roll: Double, val height: Double = HandPoser.HEIGHT, val turn: Double = 0.0) {
        /** The same hold at another [time]. */
        fun at(time: Double, y: Double = this.y) = Knot(time, x, y, roll, height, turn)
    }

    private class Leap(val from: Double, val to: Double, val height: Double)

    /** A finger on a key, at most until [limit]. */
    private inner class Press(val finger: Int, val from: Double, val limit: Double, val x: Double, val y: Double, val black: Boolean) {
        private var known = Double.NaN

        /** When it lets go: found out the first time that somebody looks, so that a long piece opens at once. */
        val to: Double get() {
            if (known.isNaN()) known = letGo(this)
            return known
        }
    }

    private val direction = if (hand == Hand.RIGHT) 1.0 else -1.0
    private val poser = HandPoser(size)
    private val elbow: Double
    private val knots = ArrayList<Knot>()
    private val slopes: Array<DoubleArray>
    private val leaps = ArrayList<Leap>()
    private val presses: Array<List<Press>>

    /** When the arm falls into the keys, and how strongly before and after. */
    private class Fall(val time: Double, val up: Double, val down: Double)
    private val falls: List<Fall>

    val isUsed get() = knots.isNotEmpty()

    init {
        val centre = if (notes.isEmpty()) Keyboard.x(62) else notes.map { Keyboard.x(it.note.pitch) }.average().coerceIn(480.0, 780.0)
        elbow = direction * centre + 170.0
        val strikes = strikes(notes.filter { it.hand == hand })
        val places = places(strikes)
        presses = Array(5) { f -> pressesOf(f, notes, strikes, places) }
        connect(strikes, places)
        falls = strikes.mapIndexed { i, s ->
            // In quick passages the arm floats, and only the fingers work.
            val before = strikes.getOrNull(i - 1)?.let { s.time - it.time } ?: 9.0
            val after = strikes.getOrNull(i + 1)?.let { it.time - s.time } ?: 9.0
            val isHeld = false in s.struck || (strikes.getOrNull(i - 1)?.releaseAt ?: 0.0) > s.time - 0.1
            Fall(s.time, s.force * ease((before - 0.12) / 0.4) * (if (isHeld) 0.4 else 1.0), s.force * (0.22 + 0.78 * ease((minOf(before, after) - 0.08) / 0.3)))
        }
        slopes = arrayOf(slope { it.x }, slope { it.y }, slope { it.roll }, slope { it.height }, slope { it.turn })
    }

    private fun strikes(mine: List<PlayedNote>): List<Strike> {
        val out = ArrayList<Strike>()
        val held = arrayOfNulls<PlayedNote>(5)
        var i = 0
        while (i < mine.size) {
            val t = mine[i].note.start
            var j = i
            while (j < mine.size && mine[j].note.start - t < TOGETHER) j++
            for (f in 0..4) held[f]?.let { if (it.releaseAt <= t + 0.03) held[f] = null }
            val now = (i until j).groupBy { mine[it].finger - 1 }
            val fingers = ArrayList<Int>()
            val keys = ArrayList<Double>()
            val blacks = ArrayList<Boolean>()
            val struck = ArrayList<Boolean>()
            for (f in 0..4) {
                val taken = now[f]?.map { mine[it] } ?: listOfNotNull(held[f])
                if (taken.isEmpty()) continue
                fingers += f
                // The thumb may take two keys at once. It lies across the gap between them.
                keys += direction * taken.map { Keyboard.x(it.note.pitch) }.average()
                blacks += taken.any { Keyboard.isBlack(it.note.pitch) }
                struck += f in now
                now[f]?.let { held[f] = mine[it.last()] }
            }
            out += Strike(t, fingers, keys, blacks, struck, (i until j).maxOf { mine[it].releaseAt }, ArmWeight.force((i until j).maxOf { mine[it].note.velocity }, j - i))
            i = j
        }
        return out
    }

    /** Where the hand is best for each strike, looking at the notes around it as well. */
    private fun places(strikes: List<Strike>): List<Knot> {
        val alone = strikes.map { s ->
            val yaw = Landing.yaw(s.keys.average(), elbow)
            val turned = HandPoser.Palm(0.0, 0.0, 0.0, yaw, 0.0)
            s.fingers.indices.map { s.keys[it] - poser.restX(s.fingers[it], turned) }.average()
        }
        val depth = strikes.map { Landing.palmY(it.fingers, it.blacks, poser) }
        // Every strike for itself, so all the processors of the phone can help.
        return IntStream.range(0, strikes.size).parallel().mapToObj { i ->
            var weight = 1.0
            var x = alone[i]
            var y = depth[i]
            for (side in intArrayOf(-1, 1)) {
                var k = i + side
                while (k in strikes.indices) {
                    val apart = abs(strikes[k].time - strikes[i].time)
                    // Notes on the far side of a leap belong to another position.
                    if (apart > 0.6 || abs(alone[k] - alone[k - side]) > 75) break
                    val w = exp(-(apart / 0.17) * (apart / 0.17) / 2) * if (side > 0) 0.65 else 0.55
                    weight += w
                    x += alone[k] * w
                    y += depth[k] * w
                    k += side
                }
            }
            val s = strikes[i]
            x /= weight
            val yaw = Landing.yaw(x, elbow)
            val near = HandPoser.Palm(x, y / weight, HandPoser.HEIGHT, yaw, Landing.roll(s.fingers.filterIndexed { n, _ -> s.struck[n] }))
            val deep = Landing.deep(s.fingers, s.blacks)
            val keys = s.fingers.indices.map { Landing.key(s.fingers[it], s.keys[it], s.blacks[it], deep) }
            var (palm, strain) = poser.settled(near, keys)
            // Rather than stretch for keys that are still down, the hand leaves them to the pedal.
            if (strain > TOO_FAR && false in s.struck) palm = poser.settle(near, keys.filterIndexed { n, _ -> s.struck[n] })
            Knot(s.time, palm.x, palm.y, palm.roll, palm.height, palm.yaw - Landing.yaw(palm.x, elbow))
        }.toArray { arrayOfNulls<Knot>(it) }.map { it!! }
    }

    private fun palmOf(k: Knot) = HandPoser.Palm(k.x, k.y, k.height, Landing.yaw(k.x, elbow) + k.turn, k.roll)

    private fun pressesOf(f: Int, notes: List<PlayedNote>, strikes: List<Strike>, places: List<Knot>): List<Press> {
        val ends = notes.filter { it.hand == hand && it.finger == f + 1 }
        val out = ArrayList<Press>()
        var n = 0
        for ((i, s) in strikes.withIndex()) {
            val at = s.fingers.indexOf(f)
            if (at < 0 || !s.struck[at]) continue
            var end = s.time
            while (n < ends.size && ends[n].note.start < s.time + TOGETHER) end = maxOf(end, ends[n++].releaseAt)
            // A finger that the next strikes no longer count on lets go in time.
            var j = i + 1
            while (j < strikes.size && strikes[j].time < end) {
                if (f !in strikes[j].fingers) end = maxOf(s.time + 0.03, strikes[j].time - 0.01)
                j++
            }
            val palm = palmOf(places[i])
            val x = Landing.x(f, s.keys[at], s.blacks[at], palm, poser)
            out += Press(f, s.time, end, x, poser.touchY(palm, Landing.key(f, x, s.blacks[at], Landing.deep(s.fingers, s.blacks))), s.blacks[at])
        }
        // A finger has to be up before it can go down again.
        return out.mapIndexed { i, p ->
            val next = out.getOrNull(i + 1) ?: return@mapIndexed p
            Press(f, p.from, minOf(p.limit, next.from - minOf(0.07, (next.from - p.from) * 0.5)), p.x, p.y, p.black)
        }
    }

    /** Joins the places into one path, with a pause where the hand can wait. */
    private fun connect(strikes: List<Strike>, places: List<Knot>) {
        if (places.isEmpty()) return
        val first = places.first()
        knots += Knot(first.time - 1.3, first.x, first.y - AWAY, 0.0)
        for (i in places.indices) {
            val k = places[i]
            val before = places.getOrNull(i - 1)
            if (before != null) {
                val gap = k.time - before.time
                val far = abs(k.x - before.x)
                val travel = (0.2 + far / 650).coerceIn(0.24, 0.8)
                val free = minOf(strikes[i - 1].releaseAt, k.time - 0.07 - far / 2600)
                val leave = maxOf(free, k.time - travel, before.time + 0.02)
                if (gap > 3.5 && k.time - strikes[i - 1].releaseAt > 3.0) {
                    // Nothing to do for a while: lean back, and come forward in time.
                    val out = strikes[i - 1].releaseAt + 0.4
                    knots += before.at(out)
                    knots += Knot(out + 0.8, before.x, before.y - AWAY, 0.0)
                    knots += Knot(k.time - 1.1, before.x, before.y - AWAY, 0.0)
                    if (far > LEAP) leaps += Leap(k.time - 1.1, k.time, 12.0)
                } else if (far > LEAP || gap > travel + 0.3) {
                    if (leave - before.time > 0.05) knots += before.at(leave)
                    if (far > LEAP) leaps += Leap(maxOf(leave, before.time), k.time, minOf(34.0, (far - LEAP) * 0.16))
                }
            }
            knots += k
        }
        val last = places.last()
        val done = strikes.maxOf { it.releaseAt } + 0.3
        knots += last.at(done)
        knots += Knot(done + 1.0, last.x, last.y - AWAY, 0.0)
    }

    /** Slopes that keep the path smooth without ever swinging past a knot (Fritsch and Carlson). */
    private inline fun slope(value: (Knot) -> Double): DoubleArray {
        val n = knots.size
        val out = DoubleArray(n)
        for (i in 1 until n - 1) {
            val h0 = knots[i].time - knots[i - 1].time
            val h1 = knots[i + 1].time - knots[i].time
            if (h0 <= 0 || h1 <= 0) continue
            val d0 = (value(knots[i]) - value(knots[i - 1])) / h0
            val d1 = (value(knots[i + 1]) - value(knots[i])) / h1
            if (d0 * d1 <= 0) continue
            val w0 = 2 * h1 + h0
            val w1 = h1 + 2 * h0
            out[i] = (w0 + w1) / (w0 / d0 + w1 / d1)
        }
        return out
    }

    private fun knotAt(time: Double): Knot {
        val found = knots.binarySearchBy(time) { it.time }
        val i = if (found >= 0) found else -found - 2
        if (i < 0) return knots.first()
        val a = knots[i]
        val b = knots.getOrNull(i + 1) ?: return a
        val h = b.time - a.time
        if (h <= 1e-6) return b
        val u = (time - a.time) / h
        fun blend(p: Double, q: Double, s: DoubleArray): Double {
            val v = u * u
            val w = v * u
            return p * (2 * w - 3 * v + 1) + q * (3 * v - 2 * w) + h * (s[i] * (w - 2 * v + u) + s[i + 1] * (w - v))
        }
        return Knot(time, blend(a.x, b.x, slopes[0]), blend(a.y, b.y, slopes[1]), blend(a.roll, b.roll, slopes[2]), blend(a.height, b.height, slopes[3]), blend(a.turn, b.turn, slopes[4]))
    }

    private fun palmAt(time: Double): HandPoser.Palm {
        val k = knotAt(time)
        var height = k.height
        val l = leaps.binarySearchBy(time) { it.from }.let { if (it >= 0) it else -it - 2 }
        leaps.getOrNull(l)?.let {
            val u = (time - it.from) / (it.to - it.from)
            if (u in 0.0..1.0) height += it.height * 16 * u * u * (1 - u) * (1 - u)
        }
        val sunk = sunk(time)
        height -= sunk
        val speed = (knotAt(time + 0.05).x - knotAt(time - 0.05).x) / 0.1
        val yaw = Landing.yaw(k.x, elbow) + k.turn + (speed * 0.00022).coerceIn(-0.09, 0.09)
        // The arm pushes into the keys as it goes down, and draws back as it rises.
        return HandPoser.Palm(k.x, Landing.stop(k.y + sunk * ArmWeight.FORWARD), height, yaw, k.roll)
    }

    /** How far the hand is below its place, or above it when negative. */
    private fun sunk(time: Double): Double {
        val at = falls.binarySearchBy(time) { it.time }.let { if (it >= 0) it else -it - 2 }
        var deepest = 0.0
        var i = at
        while (i >= 0 && time - falls[i].time < ArmWeight.AFTER) deepest = maxOf(deepest, ArmWeight.sink(time - falls[i].time, falls[i--].down))
        val next = falls.getOrNull(at + 1) ?: return deepest
        return deepest - ArmWeight.lift(next.time - time, next.up)
    }

    /** A finger holds its key only for as long as the moving hand lets it. The pedal does the rest. */
    private fun letGo(p: Press): Double {
        val tips = DoubleArray(15)
        var t = p.from + 0.04
        while (t < p.limit) {
            val palm = palmAt(t)
            hold(p, palm, tips)
            if (poser.restrain(p.finger, palm, tips, true) > 1.5) return t
            t += 0.02
        }
        return p.limit
    }

    /** Where the middle finger rests: along the keys, in the mirror for a left hand, and into them. */
    internal fun placeAt(time: Double): Pair<Double, Double> = knotAt(time).let { it.x to it.y }

    /** Whether every finger that holds a key can still do so after [shift]. */
    internal fun canShift(time: Double, shift: Shift): Boolean {
        val palm = palmAt(time).moved(shift)
        val tips = DoubleArray(15)
        for (f in 0..4) {
            val list = presses[f]
            val found = list.binarySearchBy(time) { it.from }
            val p = list.getOrNull(if (found >= 0) found else -found - 2) ?: continue
            if (time >= p.to) continue
            hold(p, palm, tips)
            if (poser.restrain(f, palm, tips, true) > 0.3) return false
        }
        return true
    }

    fun at(time: Double): HandPose? = at(time, null)

    internal fun at(time: Double, shift: Shift?): HandPose? {
        if (knots.isEmpty()) return null
        val palm = palmAt(time).let { if (shift == null) it else it.moved(shift) }
        val tips = DoubleArray(15)
        val busy = DoubleArray(5)
        val pressed = BooleanArray(5) { f -> finger(f, time, palm, tips, busy) }
        Landing.relax(poser, palm, tips, pressed, busy)
        return HandPose(poser, hand, palm, tips, pressed)
    }

    /** Puts fingertip [f] into [tips] and how much it is at work into [busy]. Says whether it holds a key down. */
    private fun finger(f: Int, time: Double, palm: HandPoser.Palm, tips: DoubleArray, busy: DoubleArray): Boolean {
        val list = presses[f]
        val found = list.binarySearchBy(time) { it.from }
        val i = if (found >= 0) found else -found - 2
        val last = list.getOrNull(i)
        if (last != null && time < last.to) {
            hold(last, palm, tips)
            busy[f] = 1.0
            return true
        }
        // Free fingers travel with the hand. All their own movement is measured from where they hang.
        val hangX = palm.x + poser.restX(f, palm)
        val hangY = palm.y + poser.restY(f, palm)
        val trail = Landing.trail(f)
        var dx = 0.0
        var dy = 0.0
        var z = Landing.hover(hangY) + (palm.height - HandPoser.HEIGHT) * 0.8
        if (last != null) {
            val since = time - last.to
            val away = 1 - ease(since / 0.16)
            busy[f] = away
            dx = (last.x - hangX).coerceIn(-trail, trail) * away
            dy = (poser.slide(f, palm, last.x, last.y, Landing.down(last.black)) - hangY).coerceIn(-trail, trail) * away
            z = Landing.down(last.black) + (maxOf(z, Landing.hover(hangY + dy)) - Landing.down(last.black)) * ease(since / 0.075)
        }
        val next = list.getOrNull(i + 1)
        if (next != null) {
            val room = next.from - (last?.to ?: -9.0)
            val reach = minOf(0.3, room)
            val left = next.from - time
            if (left < reach) {
                val drop = minOf(0.05, reach * 0.45)
                val go = ease((reach - left) / (reach - drop * 0.6))
                busy[f] = maxOf(busy[f], go)
                // Close to the strike nothing holds the finger back any more.
                val free = trail + 200 * ease(1 - left / 0.07)
                dx += ((next.x - hangX).coerceIn(-free, free) - dx) * go
                dy += ((next.y - hangY).coerceIn(-free, free) - dy) * go
                val up = Landing.hover(hangY + dy) + 9.0 * minOf(1.0, room / 0.25)
                z += (maxOf(z, up) - z) * go
                // The key goes down in the last moment, faster and faster.
                val fall = (1 - left / drop).coerceIn(0.0, 1.0)
                z += (Landing.down(next.black) - z) * fall * fall
            }
        }
        val x = hangX + dx
        val y = hangY + dy
        set(tips, f, x, y, z)
        return false
    }

    private fun hold(p: Press, palm: HandPoser.Palm, tips: DoubleArray) {
        val z = Landing.down(p.black)
        set(tips, p.finger, p.x, poser.slide(p.finger, palm, p.x, p.y, z), z)
    }

    private fun set(tips: DoubleArray, f: Int, x: Double, y: Double, z: Double) {
        tips[f * 3] = x
        tips[f * 3 + 1] = y
        tips[f * 3 + 2] = z
    }

    private companion object {
        const val TOGETHER = 0.015

        /** Discomfort at which a finger gives up a key it still holds. */
        const val TOO_FAR = 90.0

        /** Millimetres the hand can shift without leaving the keys. */
        const val LEAP = 45.0

        /** How far a resting hand leans back. */
        const val AWAY = 30.0
    }
}
