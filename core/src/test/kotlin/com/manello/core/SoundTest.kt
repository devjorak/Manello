package com.manello.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.nio.ShortBuffer
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.sin
import kotlin.math.sqrt

class SoundTest {
    private val rate = 44_100

    /** A string in three strengths. The left side is louder, and [bright] adds a high tone that grows with the strength. */
    private fun strings() = listOf(36, 60, 84).flatMap { pitch ->
        (2..4).map { layer ->
            val f = 440 * Math.pow(2.0, (pitch - 69) / 12.0)
            val data = ShortArray(rate * 3 * 2) { i ->
                val t = i / 2 / rate.toDouble()
                val x = exp(-t) * (sin(2 * Math.PI * f * t) + (layer - 1) * 0.12 * sin(2 * Math.PI * 6000 * t))
                (x * if (i % 2 == 0) 14_000 else 9_000).toInt().toShort()
            }
            Sample(pitch, rate, ShortBuffer.wrap(data), 2, layer)
        }
    }

    private fun loud(out: FloatArray, from: Double, to: Double, side: Int = 0): Double {
        var sum = 0.0
        val range = (from * rate).toInt() until (to * rate).toInt()
        for (i in range) sum += out[i * 2 + side] * out[i * 2 + side]
        return sqrt(sum / range.count())
    }

    private fun play(isPiano: Boolean, seconds: Double, play: Player.(FloatArray) -> Unit): FloatArray {
        val player = Player(strings(), rate, isPiano)
        val out = FloatArray((seconds * rate).toInt() * 2)
        player.play(out)
        return out
    }

    @Test fun `left and right stay apart`() {
        val out = play(false, 0.5) { press(60, 90); render(it) }
        assertTrue(loud(out, 0.05, 0.4, 0) > 1.4 * loud(out, 0.05, 0.4, 1))
    }

    @Test fun `a harder touch is louder and brighter, without a jump`() {
        var before = 0.0
        for (v in 8..127 step 7) {
            val out = play(true, 0.3) { press(60, v); render(it) }
            val now = loud(out, 0.02, 0.25)
            assertTrue("$v: $before to $now", now > before && (before == 0.0 || now < before * 1.6))
            before = now
        }
        fun high(v: Int): Double {
            val out = play(false, 0.3) { press(60, v); render(it) }
            var edge = 0.0
            for (i in 2000 until 12_000) edge += abs(out[i * 2] - 2 * out[i * 2 - 2] + out[i * 2 - 4])
            return edge / loud(out, 0.05, 0.25)
        }
        assertTrue(high(120) > 1.5 * high(70) && high(70) > 1.2 * high(25))
    }

    @Test fun `a string stops when its key comes up, and the room hardly answers`() {
        val player = Player(strings(), rate, isPiano = true)
        val first = FloatArray(rate)
        player.press(60, 100)
        player.render(first)
        player.lift(60)
        val rest = FloatArray(rate * 2).also(player::render)
        assertTrue(loud(rest, 0.6, 0.8) < 0.002 * loud(first, 0.1, 0.4))
    }

    /** Everything at once as loud as it goes. */
    @Test fun `big chords stay clean`() {
        val out = play(true, 2.0) { out ->
            for (p in 30..90 step 4) press(p, 127)
            pedal(Pedal.SUSTAIN, 1f)
            render(out)
        }
        assertTrue(out.all { abs(it) <= 1.3f && !it.isNaN() })
        val clipped = out.count { abs(it) > 1f }
        assertTrue("$clipped", clipped < out.size / 200)
    }

    @Test fun `silence stays silent`() {
        val player = Player(strings(), rate, true)
        val out = FloatArray(2048)
        repeat(20) { player.render(out) }
        assertEquals(0f, out.maxOf { abs(it) }, 1e-7f)
    }

    @Test fun `better recordings can take over while the music plays`() {
        val player = Player(strings().filter { it.pitch == 60 && it.layer == 3 }, rate, true)
        player.press(60, 90)
        val out = FloatArray(rate / 2)
        player.render(out)
        player.use(strings())
        val more = FloatArray(rate / 2)
        player.render(more)
        assertTrue(more.maxOf { abs(it) } > 0.3f * out.maxOf { abs(it) })
        player.press(84, 90)
        player.render(more)
        assertTrue(more.all { abs(it) < 1.3f } && more.any { it != 0f })
    }
}
