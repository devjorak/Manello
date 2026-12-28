package com.manello.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class LiveTest {
    private fun notes(text: String, step: Double = 0.5) = Analyzer.analyze(song(text, step), HandSize.MEDIUM).fingering.notes

    @Test fun `midi keys survive any cut, running status and clock ticks`() {
        val bytes = byteArrayOf(0x90.toByte(), 60, 90, 64, 80, 0xF8.toByte(), 60, 0, 0xB0.toByte(), 64, 127, 64, 0, 0xC0.toByte(), 5, 0xF0.toByte(), 1, 2, 0xF7.toByte(), 0x80.toByte(), 64, 33)
        val wanted = listOf("60 90", "64 80", "60 0", "SUSTAIN 1.0", "SUSTAIN 0.0", "64 0")
        for (size in 1..bytes.size) {
            val got = ArrayList<String>()
            val stream = MidiStream({ p, v -> got += "$p $v" }, { p, d -> got += "$p $d" })
            for (i in bytes.indices step size) stream.receive(bytes, i, minOf(size, bytes.size - i))
            assertEquals("pieces of $size", wanted, got)
        }
    }

    @Test fun `all three pedals are heard, and a piano that goes away lets go of everything`() {
        val got = ArrayList<String>()
        val stream = MidiStream({ p, v -> got += "$p $v" }, { p, d -> got += "$p ${"%.2f".format(java.util.Locale.ROOT, d)}" })
        fun send(vararg bytes: Int) = stream.receive(ByteArray(bytes.size) { bytes[it].toByte() }, 0, bytes.size)
        send(0xB0, 64, 40, 66, 127, 67, 127, 11, 90)
        assertEquals(listOf("SUSTAIN 0.31", "SOSTENUTO 1.00", "SOFT 1.00"), got)
        send(0x90, 60, 90, 64, 90, 60, 0)
        got.clear()
        send(0xB0, 123, 0)
        assertEquals(listOf("64 0", "SUSTAIN 0.00", "SOSTENUTO 0.00", "SOFT 0.00"), got)
    }

    @Test fun `the song waits for the player`() {
        val f = Follower(notes("C4 D4+F4 E4 F4"), Hand.entries.toSet())
        repeat(100) { f.tick(0.02) }
        assertTrue(f.isWaiting && f.time < 0.01)
        assertTrue(f.press(60))
        repeat(100) { f.tick(0.02) }
        assertEquals(0.47, f.time, 0.001)
        assertEquals(setOf(62, 65), f.wanted)
        assertTrue(f.press(65))
        assertFalse(f.press(61))
        assertEquals(setOf(62), f.wanted)
        assertTrue(f.press(62))
        repeat(100) { f.tick(0.02) }
        assertEquals(0.97, f.time, 0.001)
    }

    @Test fun `playing ahead pulls the song along`() {
        val f = Follower(notes("C4 D4 E4 F4 G4 A4"), Hand.entries.toSet())
        for (k in listOf(60, 62, 64)) f.press(k)
        assertEquals(1.0, f.time, 0.001)
        assertEquals(setOf(65), f.wanted)
    }

    @Test fun `it finds the player further on and further back`() {
        val f = Follower(notes("C4 D4 E4 F4 G4 A4 B4 C5 D5 E5"), Hand.entries.toSet())
        for (k in listOf(69, 71, 72)) f.press(k)
        assertEquals(setOf(74), f.wanted)
        for (k in listOf(62, 64, 65)) f.press(k)
        assertEquals(setOf(67), f.wanted)
        assertEquals(1.5, f.time, 0.01)
    }

    @Test fun `the app plays the hand you leave out`() {
        val s = SongBuilder().line("C5 D5 E5 F5", 0.5, hand = Hand.RIGHT).line("C3 G3 E3 G3", 0.5, hand = Hand.LEFT).build()
        val f = Follower(Analyzer.analyze(s, HandSize.MEDIUM).fingering.notes, setOf(Hand.RIGHT))
        val heard = ArrayList<Int>()
        for (k in listOf(72, 74, 76, 77)) {
            repeat(50) { f.tick(0.02).forEach { heard += it.note.pitch } }
            assertTrue(f.press(k))
        }
        repeat(50) { f.tick(0.02).forEach { heard += it.note.pitch } }
        assertEquals(listOf(48, 55, 52, 55), heard)
        assertTrue(f.isFinished)
    }

    @Test fun `live hands take sensible fingers`() {
        val live = LiveHands(HandSize.MEDIUM)
        // A chord arrives key by key, like from a real piano.
        for ((i, p) in listOf(60, 64, 67).withIndex()) live.press(p, 80, 1 + i * 0.004)
        assertEquals(listOf("RIGHT1", "RIGHT3", "RIGHT5"), live.held().map { "${it.hand}${it.finger}" })
        live.press(36, 80, 1.02)
        assertEquals(Hand.LEFT, live.held().last().hand)
        for (p in listOf(60, 64, 67, 36)) live.lift(p, 1.4)
        assertTrue(live.held().isEmpty())
        // Whatever is held down lies under the finger that is shown.
        var t = 2.0
        for (p in listOf(60, 62, 64, 65, 67, 69, 71, 72, 74, 76)) {
            live.press(p, 80, t)
            repeat(12) { live.poses(t + it * 0.016) }
            val n = live.held().single()
            val pose = live.poses(t + 0.2).single { it.hand == n.hand }
            assertEquals("key $p", Keyboard.x(p), pose.x(n.finger - 1), 5.0)
            assertTrue(pose.pressed[n.finger - 1])
            live.lift(p, t + 0.22)
            t += 0.25
        }
    }
}
