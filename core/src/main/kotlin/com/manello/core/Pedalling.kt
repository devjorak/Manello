package com.manello.core

/**
 * Finds out where a pianist would use the right pedal in music that needs it, but whose score takes it for granted.
 *
 * The rule is the one every student learns: the foot comes up as a new bass or harmony sounds, and goes down again
 * right after, so that the sound never stops and never blurs.
 */
object Pedalling {
    fun byEar(song: Song): List<ClosedFloatingPointRange<Double>> {
        val out = ArrayList<ClosedFloatingPointRange<Double>>()
        var down: Double? = null
        val ringing = HashSet<Int>()
        var quiet = 0.0
        val bars = song.measures.map { song.tempo.toSeconds(it.beat) }
        var bar = 0

        fun lift(at: Double) {
            down?.let { if (at > it) out += it..at }
            down = null
            ringing.clear()
        }

        for (group in Ornaments.leaveOut(song).filter { !it.isGrace }.groupBy { Math.round(it.start * 100) }.values) {
            val at = group.minOf { it.start }
            // In a real rest the music is silent.
            if (quiet > 0 && at > quiet + REST) lift(quiet + 0.05)
            var isNewBar = false
            while (bar < bars.size && bars[bar] <= at + 1e-3) {
                bar++
                isNewBar = true
            }
            val lowest = ringing.minOrNull() ?: 128
            val isNewBass = group.minOf { it.pitch } < lowest && lowest != 128
            if (isNewBar || isNewBass || group.sumOf { n -> clashes(n.pitch, ringing) } >= 2) {
                lift(at + 0.02)
                down = at + CHANGE
            }
            if (down == null) down = at + CHANGE
            group.mapTo(ringing) { it.pitch }
            quiet = maxOf(quiet, group.maxOf { it.end })
        }
        lift(quiet + 0.6)
        return out
    }

    /** Neighbouring notes blur, and the lower they are the more. High up a melody may pass. */
    private fun clashes(pitch: Int, ringing: Set<Int>): Int {
        val near = ringing.count { Math.abs(it - pitch) in 1..2 }
        return if (near == 0) 0 else if (pitch < 60) 2 else if (pitch < 79) 1 else 0
    }

    /** Seconds without any key down that are a rest, and not only a new breath. */
    private const val REST = 0.35

    /** Seconds after a new harmony at which the foot is down again. */
    private const val CHANGE = 0.07
}
