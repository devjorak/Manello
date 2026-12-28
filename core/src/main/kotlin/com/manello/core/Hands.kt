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
internal object Comfort {
    // Semitones, same pair order as [Limits].
    private val MIN_COMFORT = intArrayOf(-3, -2, -1, 1, 1, 1, 2, 1, 1, 1)
    private val MIN_RELAXED = intArrayOf(1, 3, 5, 7, 1, 3, 5, 1, 3, 1)
    private val MAX_RELAXED = intArrayOf(5, 7, 9, 10, 2, 4, 6, 2, 4, 2)
    private val MAX_COMFORT = intArrayOf(8, 10, 12, 13, 3, 5, 8, 2, 5, 3)

    /** Cost of [semitones] between fingers [a] < [b], measured in the hand's own direction. */
    fun span(a: Int, b: Int, semitones: Int, size: HandSize): Double {
        val i = Limits.pair(a, b)
        val d = if (semitones > 0) semitones / size.scale else semitones.toDouble()
        val w = if (a == 1) 1.0 else 2.0
        var cost = 0.0
        if (d > MAX_COMFORT[i]) cost += 2 * (d - MAX_COMFORT[i])
        if (d < MIN_COMFORT[i]) cost += 2 * (MIN_COMFORT[i] - d)
        if (d > MAX_RELAXED[i]) cost += w * (d - MAX_RELAXED[i])
        if (d < MIN_RELAXED[i]) cost += w * (MIN_RELAXED[i] - d)
        return cost
    }

    /** Cost of passing the thumb under [finger], or that finger over the thumb. */
    fun crossing(finger: Int, semitones: Int): Double {
        val base = when (finger) {
            2 -> 4.2
            3 -> 3.0
            4 -> 3.8
            else -> 10.0
        }
        return base + 0.8 * maxOf(0, semitones - 2)
    }

    /** How far [semitones] is outside what the pair covers without moving the hand. */
    fun beyond(a: Int, b: Int, semitones: Int): Double {
        val i = Limits.pair(a, b)
        return maxOf(0, semitones - MAX_COMFORT[i], MIN_COMFORT[i] - semitones).toDouble()
    }
}
