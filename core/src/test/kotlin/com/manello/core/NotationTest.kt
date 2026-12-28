package com.manello.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Random
import kotlin.math.abs
import kotlin.math.sin

/** MIDI files that the user brings. */
class NotationTest {
    /** The waltz as somebody might play it: chords not quite together, a tempo that sways, keys let go early or late. */
    private fun played(): Song {
        val random = Random(4)
        val exact = Demos.all.first { it.id == "carousel" }.song()
        fun sway(t: Double) = t + 0.4 * sin(t / 9) + 0.3
        val notes = exact.notes.map { n ->
            val start = maxOf(0.0, sway(n.start) + random.nextGaussian() * 0.008)
            val end = start + maxOf(0.06, (sway(n.end) - sway(n.start)) * (0.7 + 0.5 * random.nextDouble()))
            Note(n.pitch, start, end, 50 + random.nextInt(50), 0, start * 2, (end - start) * 2)
        }.sortedWith(noteOrder)
        val bars = MidiReader.measures(notes.maxOf { it.beat + it.beats }, emptyList(), emptyList())
        return Song("Played", notes, listOf(Track(0, "Piano", 0, false, notes.size)), bars, TempoMap(emptyList()), true, listOf(2.0..3.0))
    }

    @Test fun `a played waltz is written as a waltz`() {
        val song = Notation.tidy(played())
        val exact = Demos.all.first { it.id == "carousel" }.song()
        assertEquals(3, song.measures[0].numerator)
        assertEquals(exact.measures[0].fifths, song.measures[0].fifths)
        // Every beat sits where the composer wrote it, or a whole number of beats away.
        val off = song.notes.sortedWith(compareBy({ Math.round(it.beat * 4) }, { it.pitch })).zip(exact.notes.sortedWith(compareBy({ Math.round(it.beat * 4) }, { it.pitch })))
        val right = off.count { (a, b) -> a.pitch == b.pitch && abs(a.beat - b.beat) < 0.01 }
        assertTrue("$right of ${off.size} notes are where they belong", right > off.size * 0.95)
        assertTrue(song.measures.size <= exact.measures.size + 1)
    }

    @Test fun `the ear gets exactly what the file says`() {
        val file = played()
        val song = Notation.tidy(file)
        val heard = Analyzer.analyze(song, HandSize.MEDIUM).song.notes
        val first = file.notes[0].start
        val order = compareBy<Note>({ it.soundStart }, { it.pitch })
        assertEquals(file.notes.size, heard.size)
        for ((a, b) in file.notes.sortedWith(order).zip(heard.sortedWith(order))) {
            assertEquals(a.pitch, b.pitch)
            assertEquals(a.velocity, b.velocity)
            assertEquals(a.start - first, b.soundStart, 1e-9)
            assertEquals(a.end - first, b.soundEnd, 1e-9)
            // What is seen may tidy up a chord, but never by more than the eye forgives.
            assertTrue(abs(b.start - b.soundStart) < 0.06)
        }
        assertEquals(2.0 - first, song.pedals.single().start, 1e-9)
    }

    @Test fun `a file from a notation app stays as it is`() {
        val exact = Demos.all.first { it.id == "ode" }.song()
        val file = Song(exact.title, exact.notes, exact.tracks, exact.measures, exact.tempo, true)
        val song = Notation.tidy(file)
        assertEquals(exact.notes.map { it.beat to it.beats }, song.notes.map { it.beat to it.beats })
        assertEquals(exact.measures.map { it.numerator to it.fifths }, song.measures.map { it.numerator to it.fifths })
    }

    @Test fun `the user can say how many beats a bar has`() {
        val song = Notation.tidy(played(), Reading(Meter.FOUR))
        assertEquals(4, song.measures[3].numerator)
    }

    @Test fun `the pedal of the file keeps strings ringing`() {
        val sample = Sample(60, 1000, ShortArray(9000) { 20_000 })
        fun loudAt(second: Double, pedals: List<ClosedFloatingPointRange<Double>>): Float {
            val player = Player(listOf(sample), 1000)
            val note = Note(60, 0.0, 0.5)
            val later = Note(60, 3.0, 3.5)
            player.load(listOf(note, later).map { PlayedNote(it, Hand.RIGHT, 1, it.end) }, pedals)
            player.play()
            val out = FloatArray((second * 1000).toInt())
            player.render(out)
            return abs(out.last())
        }
        assertTrue(loudAt(1.8, emptyList()) < 0.001f)
        assertTrue(loudAt(1.8, listOf(0.2..2.0)) > 0.05f)
        assertTrue(loudAt(2.9, listOf(0.2..2.0)) < 0.001f)
    }
}
