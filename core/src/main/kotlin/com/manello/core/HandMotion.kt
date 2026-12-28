package com.manello.core

/** Where one hand is at a moment. Arrays are indexed by finger, 0 = thumb. Units are millimetres. */
class HandPose(val tips: DoubleArray, val pressed: BooleanArray, val onBlack: DoubleArray, val palm: Double)

/** Turns a fingering into smooth movement for drawing one hand. */
class HandMotion(notes: List<PlayedNote>, private val hand: Hand) {
    private class Key(val time: Double, val tips: DoubleArray, val black: BooleanArray, val palm: Double, val heldUntil: DoubleArray)

    private val mine = notes.filter { it.hand == hand }
    private val keys = buildKeys()

    /** Presses per finger, sorted by time. */
    private val presses = Array(5) { f -> mine.filter { it.finger == f + 1 } }

    val isUsed get() = keys.isNotEmpty()

    private fun buildKeys(): List<Key> {
        val out = ArrayList<Key>()
        val down = arrayOfNulls<PlayedNote>(5)
        var i = 0
        while (i < mine.size) {
            val t = mine[i].note.start
            var j = i
            while (j < mine.size && mine[j].note.start - t < 0.015) j++
            for (f in 0..4) down[f]?.let { if (it.releaseAt <= t + 0.01) down[f] = null }
            for (k in i until j) down[mine[k].finger - 1] = mine[k]
            val used = (0..4).filter { down[it] != null }
            val palm = used.map { Keyboard.x(down[it]!!.note.pitch) - natural(it) }.average()
            val tips = DoubleArray(5) { f -> down[f]?.let { Keyboard.x(it.note.pitch) } ?: (palm + natural(f)) }
            relaxFreeFingers(tips, used)
            out += Key(
                t, tips, BooleanArray(5) { f -> down[f]?.let { Keyboard.isBlack(it.note.pitch) } ?: false }, palm,
                DoubleArray(5) { f -> down[f]?.releaseAt ?: t },
            )
            i = j
        }
        return out
    }

    private val direction get() = if (hand == Hand.RIGHT) 1.0 else -1.0

    /** Finger position relative to the palm centre when the hand rests on five white keys. */
    private fun natural(f: Int) = (f - 2) * Keyboard.WHITE_WIDTH * direction

    /** Free fingers sit between their busy neighbours, so they never cross on screen. */
    private fun relaxFreeFingers(tips: DoubleArray, used: List<Int>) {
        for (f in 1..4) if (f !in used) {
            val before = used.lastOrNull { it in 1 until f }
            val after = used.firstOrNull { it > f }
            if (before != null && after != null) {
                tips[f] = tips[before] + (tips[after] - tips[before]) * (f - before) / (after - before)
            } else if (before != null) {
                tips[f] = tips[before] + (f - before) * Keyboard.WHITE_WIDTH * direction
            } else if (after != null) {
                tips[f] = tips[after] - (after - f) * Keyboard.WHITE_WIDTH * direction
            }
        }
    }

    fun at(time: Double): HandPose? {
        if (keys.isEmpty()) return null
        val found = keys.binarySearchBy(time) { it.time }
        val i = if (found >= 0) found else -found - 2
        val pressed = BooleanArray(5) { f -> isPressed(f, time) }
        if (i < 0) return pose(keys[0], pressed)
        val from = keys[i]
        val to = keys.getOrNull(i + 1) ?: return pose(from, pressed)

        // Leave late enough to look unhurried, but never before the key is let go.
        val earliest = maxOf(from.time + 0.04, to.time - 0.4)
        fun progress(heldUntil: Double): Double {
            val leave = minOf(maxOf(earliest, heldUntil), to.time - 0.03)
            val u = ((time - leave) / (to.time - 0.01 - leave)).coerceIn(0.0, 1.0)
            return u * u * (3 - 2 * u)
        }
        val tips = DoubleArray(5)
        val black = DoubleArray(5)
        for (f in 0..4) {
            val u = progress(from.heldUntil[f])
            tips[f] = from.tips[f] + (to.tips[f] - from.tips[f]) * u
            black[f] = (if (from.black[f]) 1 - u else 0.0) + (if (to.black[f]) u else 0.0)
        }
        val u = progress(from.time)
        return HandPose(tips, pressed, black, from.palm + (to.palm - from.palm) * u)
    }

    private fun pose(k: Key, pressed: BooleanArray) =
        HandPose(k.tips, pressed, DoubleArray(5) { if (k.black[it]) 1.0 else 0.0 }, k.palm)

    private fun isPressed(f: Int, time: Double): Boolean {
        val list = presses[f]
        val found = list.binarySearchBy(time) { it.note.start }
        val i = if (found >= 0) found else -found - 2
        // The thumb can hold two keys, so look one further back.
        return (i downTo maxOf(0, i - 1)).any { list[it].releaseAt > time }
    }
}
