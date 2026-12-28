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

    /** What a finger is asked to press: where the key lies, and how far in it may be touched. */
    class Key(val finger: Int, val x: Double, val near: Double, val far: Double, val height: Double)

    /** The best place on [key] for its finger, and how uncomfortable that is for a hand held like [palm]. */
    private fun touch(palm: Palm, hand: DoubleArray, wrist: DoubleArray, key: Key): Pair<Double, Double> {
        val f = key.finger
        val root = place(hand, model.heads[1 + f * 3], wrist)
        val natural = (palm.y + restY(f, palm)).coerceIn(key.near, key.far)
        var best = natural
        var least = Double.MAX_VALUE
        for (step in 0..6) {
            val y = if (step == 6) natural else key.near + (key.far - key.near) * step / 5
            val dx = key.x - root[0]
            val dy = y - root[1]
            val dz = root[2] - key.height
            val flat = sqrt(dx * dx + dy * dy)
            val short = maxOf(0.0, sqrt(flat * flat + dz * dz) - lengths[f].sum() * 0.985)
            val cramped = maxOf(0.0, lengths[f].sum() * (if (f == 0) 0.72 else 0.36) - flat)
            val angle = (atan2(dx, dy) - palm.yaw) * 180 / PI
            val spread = maxOf(0.0, angle - SPREAD_OUT[f], SPREAD_IN[f] - angle)
            val cost = short * short * 4 + cramped * cramped * 0.3 + spread * spread * 0.6 + (y - natural) * (y - natural) * 0.02 + angle * angle * 0.004
            if (cost < least) {
                least = cost
                best = y
            }
        }
        return best to least
    }

    fun touchY(palm: Palm, key: Key) = touch(palm, turned(palm), wrist(palm), key).first

    /** Moves the hand from [start] to where all [keys] are easiest to hold at the same time. */
    fun settle(start: Palm, keys: List<Key>): Palm {
        fun strain(p: Palm): Double {
            val hand = turned(p)
            val wrist = wrist(p)
            var sum = ((p.x - start.x) * (p.x - start.x) + (p.y - start.y) * (p.y - start.y)) * 0.03
            for (k in keys) sum += touch(p, hand, wrist, k).second
            return sum
        }
        var best = start
        var least = strain(start)
        var step = 16.0
        while (step > 0.4) {
            var moved = false
            for ((dx, dy) in AROUND) {
                val p = Palm(best.x + dx * step, best.y + dy * step, best.height, best.yaw, best.roll)
                val s = strain(p)
                if (s < least - 1e-9) {
                    best = p
                    least = s
                    moved = true
                }
            }
            if (!moved) step /= 2
        }
        return best
    }

    private fun bend(f: Int, first: Int, hand: DoubleArray, root: DoubleArray, target: DoubleArray, out: FloatArray): Double {
        val to = DoubleArray(3) { target[it] - root[it] }
        val wanted = norm(to)
        // Joints and skin give a little when a finger stretches all the way, and the hand opens
        // at its base for the outer two.
        val give = (wanted / lengths[f].sum()).coerceIn(1.0, if (f == 0 || f == 4) 1.13 else 1.05)
        val length = DoubleArray(3) { lengths[f][it] * give }
        val full = length.sum()
        val along = DoubleArray(3) { to[it] / wanted }

        // Which way the knuckles stand out: up for the fingers, sideways for the thumb.
        val thumb = f == 0
        val bulge = if (thumb) column(hand, 0).let { x -> DoubleArray(3) { -x[it] * 0.9 + (if (it == 2) 0.45 else 0.0) } }
        else doubleArrayOf(0.0, 0.0, 1.0)
        val dot = bulge[0] * along[0] + bulge[1] * along[1] + bulge[2] * along[2]
        for (i in 0..2) bulge[i] -= dot * along[i]
        val n = norm(bulge)
        for (i in 0..2) bulge[i] /= n

        // The last joint follows the middle one, as tendons make it do.
        val follow = if (thumb) 1.1 else 0.55
        val most = if (thumb) 0.95 else 1.9
        fun shape(a: Double): DoubleArray {
            val b = a * (1 + follow)
            val x = length[0] + length[1] * cos(a) + length[2] * cos(b)
            val y = -length[1] * sin(a) - length[2] * sin(b)
            return doubleArrayOf(x, y)
        }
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
            val up = if (thumb) doubleArrayOf(0.0, 0.0, 1.0) else DoubleArray(3) { bulge[it] * c - along[it] * k }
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
        val z = doubleArrayOf(cy, sy, 0.0, -sy, cy, 0.0, 0.0, 0.0, 1.0)
        val x = doubleArrayOf(1.0, 0.0, 0.0, 0.0, cp, -sp, 0.0, sp, cp)
        val y = doubleArrayOf(cr, 0.0, sr, 0.0, 1.0, 0.0, -sr, 0.0, cr)
        return times(z, times(x, y))
    }

    private fun times(a: DoubleArray, b: DoubleArray) =
        DoubleArray(9) { i -> (0..2).sumOf { a[i / 3 * 3 + it] * b[it * 3 + i % 3] } }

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

    private fun place(m: DoubleArray, p: DoubleArray, at: DoubleArray) =
        DoubleArray(3) { at[it] + scale * (m[it * 3] * p[0] + m[it * 3 + 1] * p[1] + m[it * 3 + 2] * p[2]) }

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
        private val REST_Y = doubleArrayOf(-42.0, -5.0, 0.0, -5.0, -22.0)
        private const val MIDDLE_REACH = 157.0
        private const val PITCH = 6.0 * PI / 180

        /** How far fingers turn sideways with ease, in degrees from the line of the hand. */
        private val SPREAD_IN = doubleArrayOf(-72.0, -26.0, -14.0, -12.0, -8.0)
        private val SPREAD_OUT = doubleArrayOf(34.0, 14.0, 14.0, 20.0, 36.0)
        private val AROUND = listOf(1.0 to 0.0, -1.0 to 0.0, 0.0 to 1.0, 0.0 to -1.0)

        /** Height of the wrist above the keys. */
        const val HEIGHT = 36.0
    }
}
