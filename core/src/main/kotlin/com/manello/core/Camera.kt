package com.manello.core

/**
 * Decides which part of the keyboard to show. It follows the music calmly and always has
 * every note of the next few seconds in view.
 */
class Camera(notes: List<Note>, private val duration: Double) {
    private val low: DoubleArray
    private val high: DoubleArray

    init {
        val size = (duration / STEP).toInt() + 2
        val lo = DoubleArray(size) { Double.NaN }
        val hi = DoubleArray(size) { Double.NaN }
        for (n in notes) {
            val x = Keyboard.x(n.pitch)
            val from = ((n.start - AHEAD) / STEP).toInt().coerceIn(0, size - 1)
            val to = ((n.end + BEHIND) / STEP).toInt().coerceIn(0, size - 1)
            for (i in from..to) {
                if (!(lo[i] <= x)) lo[i] = x
                if (!(hi[i] >= x)) hi[i] = x
            }
        }
        fillGaps(lo)
        fillGaps(hi)
        low = smooth(lo)
        high = smooth(hi)
    }

    private fun fillGaps(a: DoubleArray) {
        val first = a.firstOrNull { !it.isNaN() } ?: Keyboard.x(60)
        var last = first
        for (i in a.indices) if (a[i].isNaN()) a[i] = last else last = a[i]
    }

    private fun smooth(a: DoubleArray): DoubleArray {
        val sums = DoubleArray(a.size + 1)
        for (i in a.indices) sums[i + 1] = sums[i] + a[i]
        return DoubleArray(a.size) { i ->
            val from = maxOf(0, i - RADIUS)
            val to = minOf(a.size, i + RADIUS + 1)
            (sums[to] - sums[from]) / (to - from)
        }
    }

    /** Left edge and width in millimetres, at least [minWidth] wide. */
    fun viewAt(time: Double, minWidth: Double): Pair<Double, Double> {
        val at = (time / STEP).coerceIn(0.0, (low.size - 1).toDouble())
        val i = at.toInt().coerceAtMost(low.size - 2)
        val u = at - i
        val l = low[i] + (low[i + 1] - low[i]) * u
        val h = high[i] + (high[i + 1] - high[i]) * u
        val width = maxOf(minWidth, h - l + 4 * Keyboard.WHITE_WIDTH).coerceAtMost(FULL)
        return ((l + h) / 2 - width / 2).coerceIn(0.0, FULL - width) to width
    }

    companion object {
        const val FULL = 52 * Keyboard.WHITE_WIDTH
        private const val STEP = 0.25
        private const val AHEAD = 5.0
        private const val BEHIND = 2.5
        private const val RADIUS = 8
    }
}
