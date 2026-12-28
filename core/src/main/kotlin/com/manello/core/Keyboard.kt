package com.manello.core

/** Real key positions of an 88-key piano, in millimetres from the left edge of A0. */
object Keyboard {
    const val LOWEST = 21
    const val HIGHEST = 108
    const val WHITE_WIDTH = 23.5
    const val BLACK_WIDTH = 13.7

    private val WHITE_INDEX = intArrayOf(0, 0, 1, 1, 2, 3, 3, 4, 4, 5, 5, 6)

    /** Black keys do not sit exactly between their neighbours. */
    private val BLACK_SHIFT = doubleArrayOf(0.0, -3.0, 0.0, 3.0, 0.0, 0.0, -4.0, 0.0, 0.0, 0.0, 4.0, 0.0)

    fun isBlack(pitch: Int) = when (pitch.mod(12)) {
        1, 3, 6, 8, 10 -> true
        else -> false
    }

    /** Counts white keys from C-1, so neighbours differ by one. */
    fun whiteIndex(pitch: Int) = Math.floorDiv(pitch, 12) * 7 + WHITE_INDEX[pitch.mod(12)]

    private val centers = DoubleArray(128) { p ->
        val left = (whiteIndex(p) - whiteIndex(LOWEST)) * WHITE_WIDTH
        if (isBlack(p)) left + WHITE_WIDTH + BLACK_SHIFT[p % 12] else left + WHITE_WIDTH / 2
    }

    /** Centre of the key. */
    fun x(pitch: Int) = centers[pitch.coerceIn(0, 127)]
}
