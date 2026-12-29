package com.manello.core

import kotlin.math.abs

/** How a hand makes room for the other one: away from where it would be alone, in millimetres. */
internal class Shift(val out: Double, val deep: Double, val up: Double)

/**
 * Two hands that share a keyboard. When they come close, one passes over the other, as pianists do:
 * it lifts its wrist and plays further in, while the other stays low near the edge of the keys.
 */
internal object Passing {
    /** Distance between the middle fingers at which hands start to give way, and where they are fully out of each other's way. */
    private const val NEAR = 135.0
    private const val CLOSE = 80.0

    /** How much they are in each other's way, from 0 to 1. [apart] is negative when the hands are crossed. */
    fun closeness(apart: Double) = ease((NEAR - apart) / (NEAR - CLOSE))

    /** What the hand on top or below does, for an [amount] from 0 to 1. */
    fun shift(isOver: Boolean, amount: Double, apart: Double): Shift {
        // Side by side both lean away. Once crossed, there is no side to lean to, only up and down.
        val side = 9.0 * ease(apart / 60)
        val crossed = ease((70 - apart) / 90)
        return if (isOver) Shift(side * amount, (10 + 6 * crossed) * amount, (17 + 13 * crossed) * amount)
        else Shift(side * amount, -(9 + 5 * crossed) * amount, -(6 + 4 * crossed) * amount)
    }
}

/** Both hands of a song, out of each other's way. */
class Duet(notes: List<PlayedNote>, size: HandSize = HandSize.MEDIUM) {
    private val left = HandMotion(notes, Hand.LEFT, size)
    private val right = HandMotion(notes, Hand.RIGHT, size)

    /** A stretch of time in which the hands are close. Nobody changes places in the middle of it. */
    private inner class Meeting(val from: Double, private val until: Double) {
        private val count = Math.round((until - from) / STEP).toInt() + 1
        val to get() = from + (count - 1) * STEP

        // Worked out when the music comes near, so that a long piece opens at once.
        val over: Hand by lazy { onTop(from, count) }
        private val left by lazy { amounts(this@Duet.left, over == Hand.LEFT, from, count) }
        private val right by lazy { amounts(this@Duet.right, over == Hand.RIGHT, from, count) }

        fun amount(hand: Hand, time: Double): Double {
            val list = if (hand == Hand.LEFT) left else right
            val at = ((time - from) / STEP).coerceIn(0.0, list.size - 1.0)
            val i = at.toInt()
            val next = list[minOf(i + 1, list.size - 1)]
            return list[i] + (next - list[i]) * (at - i)
        }
    }

    private val meetings = ArrayList<Meeting>()

    init {
        if (left.isUsed && right.isUsed) {
            val end = notes.maxOf { maxOf(it.note.end, it.releaseAt) } + 1.5
            var from = Double.NaN
            var t = -1.5
            while (t < end + STEP) {
                val isClose = t < end && Passing.closeness(apart(t)) > 0
                if (isClose && from.isNaN()) from = t
                if (!isClose && !from.isNaN()) {
                    meetings += Meeting(from, t)
                    from = Double.NaN
                }
                t += STEP
            }
        }
    }

    /** How far the right hand is to the right of the left one. */
    private fun apart(time: Double) = right.placeAt(time).first + left.placeAt(time).first

    /** The hand that passes over the other one. */
    private fun onTop(from: Double, n: Int): Hand {
        // The hand that plays further in goes over. If one of them comes from the other side, it does.
        var deeper = 0.0
        var nearest = Double.MAX_VALUE
        for (i in 0 until n) {
            val t = from + i * STEP
            deeper += (right.placeAt(t).second - left.placeAt(t).second) / n
            nearest = minOf(nearest, apart(t))
        }
        if (nearest < 40) {
            fun travel(m: HandMotion) = (0 until n).map { m.placeAt(from + it * STEP).first }.let { it.max() - it.min() }
            deeper += (travel(right) - travel(left)) * 0.15
        }
        return if (deeper >= 0) Hand.RIGHT else Hand.LEFT
    }

    /** How much a hand gives way at each moment of a meeting. */
    private fun amounts(motion: HandMotion, isOver: Boolean, from: Double, n: Int): FloatArray {
        val close = DoubleArray(n) { Passing.closeness(apart(from + it * STEP)) }
        // Never so far that a finger would lose its key.
        val free = DoubleArray(n) { i ->
            val t = from + i * STEP
            val gap = apart(t)
            close[i] * (TRIES.firstOrNull { motion.canShift(t, Passing.shift(isOver, close[i] * it, gap)) } ?: 0.0)
        }
        val low = DoubleArray(n) { i -> (maxOf(0, i - WIDE)..minOf(n - 1, i + WIDE)).minOf { free[it] } }
        return FloatArray(n) { i ->
            var sum = 0.0
            for (k in -WIDE..WIDE) sum += low.getOrElse(i + k) { 0.0 }
            (sum / (2 * WIDE + 1)).toFloat()
        }
    }

    /** The hands at one moment. One that passes over the other comes last. */
    fun at(time: Double): List<HandPose> {
        val i = meetings.binarySearchBy(time) { it.from }.let { if (it >= 0) it else -it - 2 }
        val meeting = meetings.getOrNull(i)?.takeIf { time <= it.to } ?: return listOfNotNull(left.at(time), right.at(time))
        val gap = apart(time)
        fun pose(motion: HandMotion, hand: Hand) = motion.at(time, Passing.shift(hand == meeting.over, meeting.amount(hand, time), gap))
        val poses = listOfNotNull(pose(left, Hand.LEFT), pose(right, Hand.RIGHT))
        return if (meeting.over == Hand.LEFT) poses.reversed() else poses
    }

    private companion object {
        const val STEP = 0.04
        const val WIDE = 4
        val TRIES = doubleArrayOf(1.0, 0.8, 0.6, 0.4, 0.2)
    }
}

/** The same for hands that nobody can plan, because the player decides as they go. */
internal class LivePassing {
    private var over = Hand.RIGHT
    private var isMeeting = false
    private val amount = DoubleArray(2)

    /** Poses in the order to draw them. [pose] makes one hand, given how to make room. */
    fun poses(time: Double, step: Double, left: LiveHands.Side, right: LiveHands.Side): List<HandPose> {
        left.move(time)
        right.move(time)
        val gap = right.x + left.x
        val close = Passing.closeness(gap)
        if (close == 0.0) isMeeting = false
        else if (!isMeeting) {
            isMeeting = true
            over = if (abs(right.y - left.y) < 4) (if (right.pace > left.pace) Hand.RIGHT else Hand.LEFT) else if (right.y > left.y) Hand.RIGHT else Hand.LEFT
        }
        val quick = 1 - Math.exp(-step * 14)
        val poses = listOf(left, right).mapIndexed { i, side ->
            val hand = Hand.entries[i]
            val most = if (close == 0.0) 0.0 else close * (doubleArrayOf(1.0, 0.7, 0.4).firstOrNull { side.canShift(Passing.shift(hand == over, close * it, gap)) } ?: 0.0)
            amount[i] += (most - amount[i]) * if (most < amount[i]) minOf(1.0, quick * 3) else quick
            side.pose(Passing.shift(hand == over, amount[i], gap))
        }
        return if (over == Hand.LEFT) poses.reversed() else poses
    }
}
