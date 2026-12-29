package com.manello.core

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Bends the [HandModel] so that its fingertips land on given spots of the keyboard.
 *
 * Everything here is worked out for a right hand. A left hand is the same thing in a mirror, so
 * its x positions are negated on the way in and the drawing is flipped on the way out.
 * World space: x along the keyboard, y from the front edge of the white keys to the back, z up
 * from the top of the white keys.
 */
class HandPoser(size: HandSize) {
    /** How much bigger than the model this hand is. */
    val scale = 0.96 + (size.scale - 1) * 0.6

    /** The whole hand. [x] and [y] say where the middle fingertip rests, angles are in radians. */
    class Palm(val x: Double, val y: Double, val height: Double, val yaw: Double, val roll: Double)

    private val model = HandModel.shared

    /** Where fingertip [f] (0 = thumb) hangs when the hand rests, relative to the middle fingertip. */
    fun restX(f: Int, palm: Palm) = cos(palm.yaw) * REST_X[f] * scale + sin(palm.yaw) * REST_Y[f] * scale
    fun restY(f: Int, palm: Palm) = -sin(palm.yaw) * REST_X[f] * scale + cos(palm.yaw) * REST_Y[f] * scale

    /**
     * Fills [out] with 16 matrices of 3 rows by 4 columns that carry the model's skin into the
     * world. [tips] holds x, y, z for every finger. [miss] receives how far each fingertip stayed from its spot.
     */
    fun pose(palm: Palm, tips: DoubleArray, out: FloatArray, miss: DoubleArray? = null) {
        val hand = turned(palm)
        val wrist = wrist(palm)
        put(out, 0, hand, doubleArrayOf(0.0, 0.0, 0.0), wrist)
        for (f in 0..4) {
            val first = 1 + f * 3
            val root = place(hand, model.heads[first], wrist)
            val target = doubleArrayOf(tips[f * 3], tips[f * 3 + 1], tips[f * 3 + 2])
            val off = bend(f, first, hand, root, target, out)
            if (miss != null) miss[f] = off
        }
    }

    /** For every finger how far its tip is from its root, where 1 is a straight finger, and then its angle to the hand in degrees. */
    internal fun strain(palm: Palm, tips: DoubleArray): DoubleArray {
        val hand = turned(palm)
        val wrist = wrist(palm)
        val out = DoubleArray(10)
        for (f in 0..4) {
            val root = place(hand, model.heads[1 + f * 3], wrist)
            val to = DoubleArray(3) { tips[f * 3 + it] - root[it] }
            out[f] = norm(to) / lengths[f].sum()
            out[5 + f] = (atan2(to[0], to[1]) - palm.yaw) * 180 / PI
        }
        return out
    }

    // Turned with the forearm, knuckles a little higher than the wrist.
    private fun turned(palm: Palm) = turn(palm.yaw, PITCH, palm.roll)

    private fun wrist(palm: Palm): DoubleArray {
        val side = -2.0 * scale
        val ahead = MIDDLE_REACH * scale
        return doubleArrayOf(
            palm.x - (cos(palm.yaw) * side + sin(palm.yaw) * ahead),
            palm.y - (-sin(palm.yaw) * side + cos(palm.yaw) * ahead),
            palm.height,
        )
    }

    private val lengths = Array(5) { f -> DoubleArray(3) { distance(model.heads[1 + f * 3 + it], model.tails[1 + f * 3 + it]) * scale } }

    private val reach = DoubleArray(5) { lengths[it].sum() }

    /** What a finger is asked to press: where the key lies, and how far in it may be touched. */
    class Key(val finger: Int, val x: Double, val near: Double, val far: Double, val height: Double)

    /** The best place on [key] for its finger, and how uncomfortable that is for a hand held like [palm]. */
    private fun touch(palm: Palm, hand: DoubleArray, wrist: DoubleArray, key: Key): Touch {
        val f = key.finger
        val root = place(hand, model.heads[1 + f * 3], wrist)
        val dx = key.x - root[0]
        val dz = root[2] - key.height
        val longest = reach[f] * EASILY[f]
        val shortest = reach[f] * if (f == 0) 0.79 else 0.48
        val natural = (palm.y + restY(f, palm)).coerceIn(key.near, key.far)
        var best = natural
        var least = Double.MAX_VALUE
        for (step in 0..6) {
            val y = if (step == 6) natural else key.near + (key.far - key.near) * step / 5
            val dy = y - root[1]
            val length = sqrt(dx * dx + dy * dy + dz * dz)
            val short = maxOf(0.0, length - longest)
            val missing = maxOf(0.0, length - reach[f] * 0.97)
            val cramped = maxOf(0.0, shortest - length)
            val angle = (atan2(dx, dy) - palm.yaw) * 180 / PI
            val spread = maxOf(0.0, angle - SPREAD_OUT[f], SPREAD_IN[f] - angle)
            val cost = short * short * 1.5 + missing * missing * 12 + cramped * cramped * 2 + spread * spread * 0.9 + (y - natural) * (y - natural) * 0.02 + angle * angle * 0.004
            if (cost < least) {
                least = cost
                best = y
            }
        }
        return Touch(best, least)
    }

    private class Touch(val y: Double, val cost: Double)

    fun touchY(palm: Palm, key: Key) = touch(palm, turned(palm), wrist(palm), key).y

    /**
     * Moves the hand from [start] to where all [keys] are easiest to hold at the same time. For
     * wide chords that means more than a shift: the wrist sinks, turns and leans as well.
     */
    fun settle(start: Palm, keys: List<Key>): Palm = settled(start, keys).first

    /** Like [settle], together with how uncomfortable the best place still is. */
    fun settled(start: Palm, keys: List<Key>): Pair<Palm, Double> {
        var turn = start
        var hand = turned(start)

        /** Stops counting when it is worse than [limit]. */
        fun strain(p: Palm, limit: Double): Double {
            if (p.yaw != turn.yaw || p.roll != turn.roll) {
                turn = p
                hand = turned(p)
            }
            val wrist = wrist(p)
            val turned = (p.yaw - start.yaw) * 180 / PI
            val leant = (p.roll - start.roll) * 180 / PI
            val sunk = p.height - start.height
            var sum = (p.x - start.x) * (p.x - start.x) * 0.03 + (p.y - start.y) * (p.y - start.y) * 0.05 +
                sunk * sunk * 0.03 + turned * turned * 0.06 + leant * leant * 0.12 +
                // Further in is the wood of the piano. Rather than go there, the hand turns or sinks to reach its keys.
                maxOf(0.0, p.y - DEEPEST).let { it * it * 0.6 }
            for (k in keys) if (sum < limit) sum += touch(p, hand, wrist, k).cost
            return sum
        }
        var best = start
        var least = strain(start, Double.MAX_VALUE)
        // Most grips only need a shift. The rest is for the ones that stay hard.
        for (moves in listOf(SHIFTS, SHIFTS + TURNS)) {
            var step = 16.0
            while (step > 0.4) {
                var moved = false
                for (m in moves) {
                    val p = Palm(
                        best.x + m[0] * step, best.y + m[1] * step, (best.height + m[2] * step).coerceIn(LOWEST, HIGHEST),
                        (best.yaw + m[3] * step).coerceIn(start.yaw - MOST_TURN, start.yaw + MOST_TURN), (best.roll + m[4] * step).coerceIn(-MOST_LEAN, MOST_LEAN),
                    )
                    val s = strain(p, least)
                    if (s < least - 1e-9) {
                        best = p
                        least = s
                        moved = true
                    }
                }
                if (!moved) step /= 2
            }
            if (least < EASY) break
        }
        return best to least
    }

    /** The shortest a finger gets when it bends as far as it can. */
    private val shortest = DoubleArray(5) {
        val c = curl(lengths[it], if (it == 0) THUMB_FOLLOWS else FINGERS_FOLLOW, if (it == 0) THUMB_BENDS else FINGERS_BEND)
        sqrt(c[0] * c[0] + c[1] * c[1]) * 1.01
    }

    /**
     * How far in finger [f] holds a key that it pressed at [x], [y]. When the arm falls into the keys, a finger that is
     * already bent slides along its key a little instead of folding up.
     */
    fun slide(f: Int, palm: Palm, x: Double, y: Double, z: Double): Double {
        val root = place(turned(palm), model.heads[1 + f * 3], wrist(palm))
        val dx = x - root[0]
        val dz = z - root[2]
        val room = shortest[f] * shortest[f] - dx * dx - dz * dz
        return if (room <= 0) y else (root[1] + sqrt(room)).coerceIn(y, y + SLIDE)
    }

    /**
     * Keeps fingertip [f] of [tips] where a finger of this hand can really be, neither longer than
     * it is nor bent sideways too far. Returns by how many millimetres the tip had to come back.
     */
    fun restrain(f: Int, palm: Palm, tips: DoubleArray, pressing: Boolean): Double {
        val root = place(turned(palm), model.heads[1 + f * 3], wrist(palm))
        val dx = tips[f * 3] - root[0]
        val dy = tips[f * 3 + 1] - root[1]
        val dz = tips[f * 3 + 2] - root[2]
        val flat = sqrt(dx * dx + dy * dy)
        val slack = if (pressing) 12.0 else 3.0
        val angle = atan2(dx, dy) - palm.yaw
        val kept = angle.coerceIn((SPREAD_IN[f] - slack) * PI / 180, (SPREAD_OUT[f] + slack) * PI / 180)
        val longest = reach[f] * if (pressing) 0.9995 else 0.96
        val most = sqrt(maxOf(0.0, longest * longest - dz * dz))
        val length = flat.coerceIn(minOf(reach[f] * (if (f == 0) 0.6 else 0.3), most), most)
        if (kept == angle && length == flat) return 0.0
        val x = root[0] + sin(kept + palm.yaw) * length
        val y = root[1] + cos(kept + palm.yaw) * length
        val back = sqrt((x - tips[f * 3]) * (x - tips[f * 3]) + (y - tips[f * 3 + 1]) * (y - tips[f * 3 + 1]))
        tips[f * 3] = x
        tips[f * 3 + 1] = y
        return back
    }

    /** Where the tip of a finger is, seen along its first part, when its middle joint bends by [a]. */
    private fun curl(length: DoubleArray, follow: Double, a: Double): DoubleArray {
        val b = a * (1 + follow)
        return doubleArrayOf(length[0] + length[1] * cos(a) + length[2] * cos(b), -length[1] * sin(a) - length[2] * sin(b))
    }

    private fun bend(f: Int, first: Int, hand: DoubleArray, root: DoubleArray, target: DoubleArray, out: FloatArray): Double {
        val to = DoubleArray(3) { target[it] - root[it] }
        val wanted = norm(to)
        val length = lengths[f]
        val full = length.sum()
        val along = DoubleArray(3) { to[it] / wanted }

        // Which way the knuckles stand out: up for the fingers, up and sideways for the thumb.
        val thumb = f == 0
        val bulge = if (thumb) column(hand, 0).let { x -> DoubleArray(3) { -x[it] * 0.62 + (if (it == 2) 0.8 else 0.0) } }
        else doubleArrayOf(0.0, 0.0, 1.0)
        val dot = bulge[0] * along[0] + bulge[1] * along[1] + bulge[2] * along[2]
        for (i in 0..2) bulge[i] -= dot * along[i]
        val n = norm(bulge)
        for (i in 0..2) bulge[i] /= n

        // The last joint follows the middle one, as tendons make it do.
        val follow = if (thumb) THUMB_FOLLOWS else FINGERS_FOLLOW
        val most = if (thumb) THUMB_BENDS else FINGERS_BEND
        fun shape(a: Double) = curl(length, follow, a)
        var lo = 0.03
        var hi = most
        val want = wanted.coerceAtMost(full * 0.9995)
        repeat(24) {
            val mid = (lo + hi) / 2
            val s = shape(mid)
            if (sqrt(s[0] * s[0] + s[1] * s[1]) > want) lo = mid else hi = mid
        }
        val a = (lo + hi) / 2
        val s = shape(a)
        val lift = atan2(-s[1], s[0])
        val angles = doubleArrayOf(lift, lift - a, lift - a * (1 + follow))

        var at = root
        for (j in 0..2) {
            val c = cos(angles[j])
            val k = sin(angles[j])
            val dir = DoubleArray(3) { along[it] * c + bulge[it] * k }
            // A thumb plays on its side, so its nail looks up and away from the other fingers.
            val up = if (thumb) column(hand, 0).let { x -> DoubleArray(3) { -x[it] * sin(LEAN[j]) + (if (it == 2) cos(LEAN[j]) else 0.0) } } else DoubleArray(3) { bulge[it] * c - along[it] * k }
            val now = frame(dir, up)
            val rest = frame(DoubleArray(3) { model.tails[first + j][it] - model.heads[first + j][it] }, doubleArrayOf(0.0, 0.0, 1.0))
            put(out, first + j, timesTransposed(now, rest), model.heads[first + j], at)
            val from = at
            at = DoubleArray(3) { from[it] + dir[it] * length[j] }
        }
        return distance(at, target)
    }

    // ---- Small matrix helpers. Matrices are 9 numbers, row by row. ----

    private fun turn(yaw: Double, pitch: Double, roll: Double): DoubleArray {
        val cy = cos(yaw); val sy = sin(yaw)
        val cp = cos(pitch); val sp = sin(pitch)
        val cr = cos(roll); val sr = sin(roll)
        // The three turns multiplied: about the hand's length, then up, then to the side.
        return doubleArrayOf(
            cy * cr + sy * sp * sr, sy * cp, cy * sr - sy * sp * cr,
            -sy * cr + cy * sp * sr, cy * cp, -sy * sr - cy * sp * cr,
            -cp * sr, sp, cp * cr,
        )
    }

    private fun timesTransposed(a: DoubleArray, b: DoubleArray) =
        DoubleArray(9) { i -> a[i / 3 * 3] * b[i % 3 * 3] + a[i / 3 * 3 + 1] * b[i % 3 * 3 + 1] + a[i / 3 * 3 + 2] * b[i % 3 * 3 + 2] }

    private fun column(m: DoubleArray, c: Int) = doubleArrayOf(m[c], m[3 + c], m[6 + c])

    /** Columns: side, direction, up. */
    private fun frame(direction: DoubleArray, up: DoubleArray): DoubleArray {
        val l = norm(direction)
        val d = DoubleArray(3) { direction[it] / l }
        val s = doubleArrayOf(d[1] * up[2] - d[2] * up[1], d[2] * up[0] - d[0] * up[2], d[0] * up[1] - d[1] * up[0])
        val n = norm(s)
        for (i in 0..2) s[i] /= n
        val u = doubleArrayOf(s[1] * d[2] - s[2] * d[1], s[2] * d[0] - s[0] * d[2], s[0] * d[1] - s[1] * d[0])
        return doubleArrayOf(s[0], d[0], u[0], s[1], d[1], u[1], s[2], d[2], u[2])
    }

    private fun place(m: DoubleArray, p: DoubleArray, at: DoubleArray) = doubleArrayOf(
        at[0] + scale * (m[0] * p[0] + m[1] * p[1] + m[2] * p[2]),
        at[1] + scale * (m[3] * p[0] + m[4] * p[1] + m[5] * p[2]),
        at[2] + scale * (m[6] * p[0] + m[7] * p[1] + m[8] * p[2]),
    )

    /** Turns about [pivot] in the model and moves that point to [at]. */
    private fun put(out: FloatArray, bone: Int, m: DoubleArray, pivot: DoubleArray, at: DoubleArray) {
        for (r in 0..2) {
            var move = at[r]
            for (c in 0..2) {
                val v = m[r * 3 + c] * scale
                out[bone * 12 + r * 4 + c] = v.toFloat()
                move -= v * pivot[c]
            }
            out[bone * 12 + r * 4 + 3] = move.toFloat()
        }
    }

    private fun norm(a: DoubleArray) = sqrt(a[0] * a[0] + a[1] * a[1] + a[2] * a[2])
    private fun distance(a: DoubleArray, b: DoubleArray) = norm(DoubleArray(3) { a[it] - b[it] })

    companion object {
        /** Five neighbouring white keys, with the thumb and little finger nearer to the player. */
        private val REST_X = doubleArrayOf(-46.0, -22.5, 0.0, 22.0, 44.0)
        private val REST_Y = doubleArrayOf(-45.5, -5.0, 0.0, -5.0, -22.0)
        private const val MIDDLE_REACH = 162.5
        private const val PITCH = 6.0 * PI / 180

        /** How far fingers turn sideways with ease, in degrees from the line of the hand. */
        private val SPREAD_IN = doubleArrayOf(-72.0, -26.0, -14.0, -12.0, -8.0)
        private val SPREAD_OUT = doubleArrayOf(34.0, 14.0, 14.0, 20.0, 36.0)

        /** How far each part of the thumb is turned onto its side. */
        private val LEAN = doubleArrayOf(0.12, 0.36, 0.56)

        /** Ways to move a hand that looks for its place: along x and y, up, turning and leaning. */
        private val SHIFTS = moves(1.0 to 0, 1.0 to 1)
        private val TURNS = moves(0.6 to 2, 0.012 to 3, 0.006 to 4)
        private fun moves(vararg ways: Pair<Double, Int>) =
            ways.flatMap { (size, way) -> listOf(size, -size).map { s -> DoubleArray(5) { if (it == way) s else 0.0 } } }

        /** Below this a grip needs no better place. */
        private const val EASY = 6.0
        private const val LOWEST = 20.0
        private const val HIGHEST = 50.0
        private const val MOST_TURN = 0.4
        private const val MOST_LEAN = 0.2

        // How far the middle joints bend, and how much further the last ones go along.
        private const val THUMB_BENDS = 0.95
        private const val THUMB_FOLLOWS = 0.8
        private const val FINGERS_BEND = 1.9
        private const val FINGERS_FOLLOW = 0.3

        /** Millimetres a finger may slide in along its key. */
        private const val SLIDE = 14.0

        /** How much of its length a finger uses before the hand rather comes closer. A straight finger looks and feels stretched. */
        private val EASILY = doubleArrayOf(0.925, 0.94, 0.94, 0.94, 0.925)

        /** Furthest in that the middle finger of a hand rests at ease. Beyond it the long fingers would touch the wood. */
        const val DEEPEST = 102.0

        /** Height of the wrist above the keys. */
        const val HEIGHT = 36.0
    }
}
