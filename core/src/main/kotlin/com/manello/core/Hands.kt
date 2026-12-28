package com.manello.core

/**
 * How far a hand can stretch. [span] is the widest thumb-to-little-finger distance in
 * millimetres, measured between key centres.
 */
enum class HandSize(val span: Double, val reach: String) {
    SMALL(167.0, "an octave"),
    MEDIUM(190.0, "a ninth"),
    LARGE(214.0, "a tenth"),
    EXTRA_LARGE(237.0, "an eleventh"),
    ;

    val scale get() = span / MEDIUM.span
}

/**
 * The physical limits every fingering has to obey. They are the outer edge of what trained
 * pianists do, not what is comfortable, so that "not possible" is only said when it is true.
 * Comfort is handled separately by [Comfort].
 *
 * They were checked against about 80 scores and recordings of concert pianists: what those
 * players really did has to come out as possible.
 *
 * Distances are along the keyboard, from the lower-numbered finger to the higher one, and
 * positive in the direction the fingers naturally point (up for the right hand).
 */
object Limits {
    private fun table(vararg v: Double) = v

    // Finger pairs:                1-2    1-3    1-4    1-5    2-3   2-4    2-5    3-4   3-5   4-5
    private val WIDEST = table(145.0, 165.0, 179.0, 190.0, 74.0, 110.0, 150.0, 61.0, 102.0, 74.0)
    private val NARROWEST = table(7.5, 7.5, 7.5, 14.0, 7.5, 14.0, 20.0, 7.5, 14.0, 7.5)

    /** With one key already down, the thumb can pass under, or the hand over the thumb. */
    private val CROSSED = table(-70.0, -56.0, -42.0, -14.0, 7.5, 14.0, 20.0, 7.5, 14.0, 7.5)

    internal fun pair(a: Int, b: Int) = when (a) {
        1 -> b - 2
        2 -> b + 1
        3 -> b + 3
        else -> 9
    }

    fun widest(a: Int, b: Int, size: HandSize) = WIDEST[pair(a, b)] * size.scale
    fun narrowest(a: Int, b: Int) = NARROWEST[pair(a, b)]
    fun crossed(a: Int, b: Int) = CROSSED[pair(a, b)]

    /** The same finger can't strike twice faster than this, even on one key. */
    const val FINGER_REPEAT = 0.08

    /** A piano key can't sound again faster than this, whoever plays it. */
    const val KEY_REPEAT = 0.045

    /** A single hand can't strike [strikes] times in a row with less than [step] seconds between them on average. */
    class Run(val strikes: Int, val step: Double)

    val RUNS = listOf(Run(8, 0.036), Run(16, 0.048))

    /** One line of notes stays impossible above this speed even when two hands take turns on it. */
    val SHARED_LINE = Run(16, 0.042)

    /** Seconds for one finger to lift off a key, move [mm] sideways and strike again. */
    fun fingerTime(mm: Double) = maxOf(FINGER_REPEAT, 0.035 + mm / HAND_SPEED)

    /** Seconds for the hand to bring its other fingers [mm] past what it already covers. */
    fun travelTime(mm: Double) = if (mm <= 0.5) 0.0 else 0.012 + mm / HAND_SPEED

    /** Millimetres a second. */
    private const val HAND_SPEED = 2600.0

    /** Letting go this much before the written end is normal touch, not a dropped note. */
    fun slack(duration: Double) = maxOf(0.06, duration * 0.15)

    /** The thumb can press two white keys that touch. */
    fun thumbCanPressBoth(low: Int, high: Int) =
        !Keyboard.isBlack(low) && !Keyboard.isBlack(high) && Keyboard.whiteIndex(high) - Keyboard.whiteIndex(low) == 1
}

/**
 * What feels good under the hand. Based on the ergonomic model of Parncutt, Sloboda, Clarke,
 * Raekallio and Desain (1997), "An Ergonomic Model of Keyboard Fingering for Melodic Fragments".
 * Lower is better.
 */
class Comfort(private val w: DoubleArray = LEARNED) {
    /** Cost of [semitones] between fingers [a] < [b], measured in the hand's own direction. */
    fun span(a: Int, b: Int, semitones: Int, size: HandSize, together: Boolean): Double {
        val i = Limits.pair(a, b)
        val d = if (semitones > 0) semitones / size.scale else semitones.toDouble()
        val relaxed = w[if (together) (if (a == 1) CHORD_THUMB else CHORD_RELAXED) else if (a == 1) RELAXED_THUMB else RELAXED]
        val stretch = w[if (together) CHORD_STRETCH else STRETCH]
        var cost = if (together) 0.0 else w[PAIRS + i]
        if (d > MAX_COMFORT[i]) cost += stretch * (d - MAX_COMFORT[i])
        if (d < MIN_COMFORT[i]) cost += stretch * (MIN_COMFORT[i] - d)
        if (d > MAX_RELAXED[i]) cost += relaxed * (d - MAX_RELAXED[i])
        if (d < MIN_RELAXED[i]) cost += relaxed * (MIN_RELAXED[i] - d)
        return cost
    }

    /** Cost of passing the thumb under [finger], or that finger over the thumb. */
    fun crossing(finger: Int, semitones: Int): Double =
        (if (finger == 5) 10.0 else w[CROSS_2 + finger - 2]) + w[CROSS_FAR] * maxOf(0, semitones - 2)

    /** How far [semitones] is outside what the pair covers without moving the hand. */
    fun beyond(a: Int, b: Int, semitones: Int): Double {
        val i = Limits.pair(a, b)
        return maxOf(0, semitones - MAX_COMFORT[i], MIN_COMFORT[i] - semitones).toDouble()
    }

    operator fun get(i: Int) = w[i]

    companion object {
        // Semitones, same pair order as [Limits].
        private val MIN_COMFORT = intArrayOf(-3, -2, -1, 1, 1, 1, 2, 1, 1, 1)
        private val MIN_RELAXED = intArrayOf(1, 3, 5, 7, 1, 3, 5, 1, 3, 1)
        private val MAX_RELAXED = intArrayOf(5, 7, 9, 10, 2, 4, 6, 2, 4, 2)
        private val MAX_COMFORT = intArrayOf(8, 10, 12, 13, 3, 5, 8, 2, 5, 3)

        // What each weight in [LEARNED] is for.
        const val SINGLE_4 = 0
        const val SINGLE_5 = 1
        const val CHORD_4 = 2
        const val CHORD_5 = 3
        const val THUMB_BLACK_SINGLE = 4
        const val THUMB_BLACK_CHORD = 5
        const val FIFTH_BLACK = 6
        const val SLIDE = 7
        const val SLIDE_FAR = 8
        const val CHORD_SLIDE = 9
        const val CHORD_SLIDE_FAR = 10
        const val CROSS_2 = 11
        const val CROSS_3 = 12
        const val CROSS_4 = 13
        const val CROSS_FAR = 14
        const val THREE_FOUR = 15
        const val FOURTH_BLACK = 16
        const val THUMB_FROM_BLACK = 17
        const val FIFTH_FROM_BLACK = 18
        const val CROSS_BLACK = 19
        const val CROSS_THUMB_BLACK = 20
        const val MOVE = 21
        const val MOVE_FAR = 22
        const val SAME_AFTER_ONE = 23
        const val CHANGE_AFTER_ONE = 24
        const val REPEAT_FAST = 25
        const val REPEAT_MEDIUM = 26
        const val CHANGE_FAST = 27
        const val CHANGE_SLOW = 28
        const val STRETCH = 29
        const val RELAXED_THUMB = 30
        const val RELAXED = 31
        const val REPEAT_OUTWARD = 32
        const val LET_GO = 33
        const val LET_GO_LONG = 34
        const val LEAP = 35
        const val CHORD_SHARE = 36
        const val CHORD_OUTER = 37
        const val LEAP_FINGER = 38
        const val OTHER_OCTAVE = 39
        const val OTHER_FINGER = 40
        const val SINGLE_1 = 41
        const val CHORD_THUMB = 44
        const val CHORD_RELAXED = 45
        const val CHORD_STRETCH = 46
        const val PAIRS = 47
        const val BLACK_1 = 57
        const val CHORD_THREE_FOUR = 62

        val LEARNED = doubleArrayOf(
            0.42, 0.40, 0.39, 0.51, 0.65, 0.50, 0.31, 7.31, 0.00, 2.07,
            0.28, 3.14, 2.65, 3.06, 0.81, 0.31, 0.37, 0.89, 0.48, 0.79,
            2.84, 0.00, 0.23, 0.69, 0.01, 7.96, 1.94, 0.59, 0.53, 0.56,
            0.09, 0.11, 0.00, 1.33, 2.97, 0.10, 1.00, 0.22, 0.30, 0.33,
            0.05, 0.16, 0.26, 0.19, 0.60, 0.37, 1.52, 0.43, 0.35, 0.54,
            0.47, 0.50, 0.50, 0.77, 0.20, 0.66, 0.45, -0.15, 0.38, 0.40,
            0.40, 0.01, -0.06,
        )
    }
}
