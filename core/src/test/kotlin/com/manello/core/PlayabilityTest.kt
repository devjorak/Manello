package com.manello.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.random.Random

class PlayabilityTest {
    private fun verdict(song: Song, size: HandSize = HandSize.MEDIUM) = Analyzer.analyze(song, size).verdict

    @Test fun `ten notes in two hands is possible, thirteen is not`() {
        assertEquals(Verdict.POSSIBLE, verdict(song("C2+D2+E2+F2+G2+C4+D4+E4+F4+G4")))
        assertEquals(Verdict.NOT_POSSIBLE, verdict(song("C2+D2+E2+F2+G2+A2+C4+D4+E4+F4+G4+A4+B4")))
    }

    @Test fun `three far apart places need three hands`() {
        assertEquals(Verdict.NOT_POSSIBLE, verdict(song("C2+C4+C6")))
        assertEquals(Verdict.NOT_POSSIBLE, verdict(song("C2+C4+C6", 1.0), HandSize.EXTRA_LARGE))
    }

    @Test fun `a tenth depends on the hand`() {
        val s = song("C2+E3")
        // One tenth can be shared between the hands, two at once can't.
        assertEquals(Verdict.POSSIBLE, verdict(s, HandSize.SMALL))
        val two = song("C2+E3+C5+E6")
        assertEquals(Verdict.POSSIBLE, verdict(two, HandSize.LARGE))
        assertEquals(Verdict.POSSIBLE_WITH_ROLLS, verdict(two, HandSize.MEDIUM))
    }

    @Test fun `rolled chords are staggered in the song that comes back`() {
        val a = Analyzer.analyze(song("C2+E3+C5+E6"), HandSize.MEDIUM)
        assertEquals(1, a.rolledChords.size)
        assertEquals(4, a.song.notes.map { it.start }.distinct().size)
    }

    @Test fun `speed limits`() {
        val scale = List(3) { "C4 D4 E4 F4 G4 A4 B4 C5 D5 E5 F5 G5 A5 B5 C6" }.joinToString(" ")
        assertTrue(Analyzer.analyze(song(scale, 0.08), HandSize.MEDIUM).canPlay)
        assertEquals(Verdict.NOT_POSSIBLE, verdict(song(scale, 0.02)))
        assertEquals(Verdict.NOT_POSSIBLE, verdict(song(List(12) { "G4" }.joinToString(" "), 0.03)))
    }

    @Test fun `too fast leaps say how much slower would work`() {
        val s = SongBuilder().line("C2 C5 C2 C5 C2 C5", .1).line("C4 C7 C4 C7 C4 C7", .1).line("E4 E7 E4 E7 E4 E7", .1).build()
        val a = Analyzer.analyze(s, HandSize.MEDIUM)
        assertEquals(Verdict.NOT_POSSIBLE, a.verdict)
        assertTrue("${a.worksAtSpeed}", a.worksAtSpeed in 25..90)
    }

    @Test fun `a long bass note under a leaping hand needs the pedal`() {
        val s = SongBuilder().line("C2 -", 2.0).line("- E3+G3 E3+G3 E3+G3", .5).line("C5+E5+G5+C6 -", 2.0).build()
        assertEquals(Verdict.POSSIBLE_WITH_PEDAL, verdict(s))
    }

    @Test fun `every yes survives the referee, on random music`() {
        val random = Random(7)
        var yes = 0
        repeat(150) {
            val step = listOf(0.06, 0.1, 0.2, 0.4).random(random)
            val names = arrayOf("C", "C#", "D", "D#", "E", "F", "F#", "G", "G#", "A", "A#", "B")
            val text = List(24) {
                List(1 + random.nextInt(5)) { 40 + random.nextInt(44) }.distinct().joinToString("+") { names[it % 12] + (it / 12 - 1) }
            }.joinToString(" ")
            val size = HandSize.entries.random(random)
            val a = Analyzer.analyze(song(text, step), size)
            if (a.canPlay) {
                yes++
                assertEquals(emptyList<Problem>(), Referee.check(a.song, a.fingering, size, 1.0))
                assertFalse(a.fingering.notes.any { it.hand == null })
            } else {
                assertTrue(a.fingering.problems.isNotEmpty())
            }
        }
        assertTrue("only $yes of 150 were playable", yes > 10)
    }

    @Test fun `the referee catches a bad fingering`() {
        val s = song("C4+E4 G4", 0.05)
        fun by(vararg f: Int) = Fingering(s.notes.mapIndexed { i, n -> PlayedNote(n, Hand.RIGHT, f[i], n.end) }, emptyList(), 0, 0.0)
        assertEquals(emptyList<Problem>(), Referee.check(s, by(1, 3, 5), HandSize.MEDIUM, 1.0))
        assertTrue("fingers in the wrong order", Referee.check(s, by(3, 1, 5), HandSize.MEDIUM, 1.0).isNotEmpty())
        assertTrue("same finger on two keys", Referee.check(s, by(2, 2, 5), HandSize.MEDIUM, 1.0).isNotEmpty())
        assertTrue("finger reused too soon", Referee.check(s, by(1, 3, 3), HandSize.MEDIUM, 1.0).isNotEmpty())
    }
}
