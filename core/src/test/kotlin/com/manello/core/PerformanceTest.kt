package com.manello.core

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** What a score asks for has to be heard. */
class PerformanceTest {
    private fun line(vararg marks: Mark, bars: Int = 8, style: Performance.Style = Performance.Style()): Song {
        val notes = (0 until bars * 4).map { Note(72 + it % 3, it * 0.5, it * 0.5 + 0.5, 80, 0, it.toDouble(), 1.0, Hand.RIGHT, voice = 1) }
        val s = Song("x", notes, listOf(Track(0, "Right hand", 0, false, notes.size)), MidiReader.measures(bars * 4.0, listOf(Triple(0.0, 4, 4)), emptyList()), TempoMap(listOf(0.0 to 0.5)), marks = marks.toList())
        return Performance(style).play(s)
    }

    private fun Song.bar(i: Int) = notes.filter { it.beat >= i * 4 && it.beat < i * 4 + 4 }.map { it.velocity }.average()
    private fun Song.length(beat: Int) = tempo.toSeconds(beat + 1.0) - tempo.toSeconds(beat.toDouble())

    @Test fun `letters and hairpins are heard`() {
        val s = line(Mark(Sort.LOUDNESS, 0, 0.0, text = "pp"), Mark(Sort.LOUDER, 0, 8.0, 16.0), Mark(Sort.LOUDNESS, 0, 16.0, text = "f"), Mark(Sort.LOUDNESS, 0, 24.0, text = "p"))
        assertTrue(s.bar(0) < 56 && s.bar(4) > 80 && s.bar(6) < 72)
        assertTrue(s.bar(1) < s.bar(2) && s.bar(2) < s.bar(3) && s.bar(3) < s.bar(4))
    }

    @Test fun `accents stand out, dots are short, and the last note of a slur is lighter`() {
        val plain = line()
        val s = Ornaments.play(line(Mark(Sort.ACCENT, 0, 5.0), Mark(Sort.STACCATO, 0, 6.0), Mark(Sort.SLUR, 0, 8.0, 11.0, voice = 1)))
        assertTrue(s.notes[5].velocity >= plain.notes[5].velocity + 10)
        assertTrue(s.notes[6].run { end - start } < 0.3)
        assertEquals(s.notes[10].start, s.notes[9].end, 1e-6)
        assertTrue(s.notes[11].velocity < plain.notes[11].velocity && s.notes[11].end < s.notes[12].start - 0.02)
    }

    @Test fun `the beat slows down for a rit, holds a fermata, and comes back`() {
        val s = line(Mark(Sort.WORDS, 0, 12.0, text = "rit."), Mark(Sort.WORDS, 0, 16.0, text = "a tempo"), Mark(Sort.FERMATA, 0, 27.0))
        assertEquals(0.5, s.length(4), 1e-6)
        assertTrue(s.length(13) < s.length(14) && s.length(14) < s.length(15) && s.length(15) > 0.6)
        assertEquals(0.5, s.length(16), 1e-6)
        assertTrue(s.length(27) > 0.8)
        assertEquals(0.5, s.length(28), 1e-6)
        // Notes and bars move together.
        for (n in s.notes) assertEquals(s.tempo.toSeconds(n.beat), n.start, 1e-6)
    }

    @Test fun `free phrases keep the tempo as a whole`() {
        val s = line(bars = 16, style = Performance.Style(rubato = 1.0))
        assertEquals(32.0, s.tempo.toSeconds(64.0), 0.7)
        assertTrue((0 until 64).map { s.length(it) }.let { it.max() / it.min() } in 1.1..1.6)
        // The music breathes, but it never drifts away from its meter.
        for (bar in 0..16) assertEquals(bar * 2.0, s.tempo.toSeconds(bar * 4.0), 0.5)
    }

    @Test fun `hands are not a machine, and the sheet and the keys don't notice`() {
        val s = line(bars = 16, style = Performance.Style(rubato = 0.6))
        assertTrue(s.notes.map { it.lean }.distinct().size > 20)
        for (n in s.notes) {
            assertEquals(s.tempo.toSeconds(n.beat), n.start, 1e-6)
            assertTrue(kotlin.math.abs(n.soundStart - n.start) <= 0.036)
        }
        // A key comes up before it is struck again.
        for (same in s.notes.groupBy { it.pitch }.values) for ((a, b) in same.zipWithNext()) assertTrue(a.soundEnd < b.soundStart)
        val exact = line(bars = 16)
        assertTrue(exact.notes.all { it.lean == 0.0 && it.linger == 0.0 })
    }

    @Test fun `every piece has a style, a life of its own, and the marks of its score`() {
        val folder = File("../app/src/main/assets/songs")
        val styles = SongReader.paces(File(folder, "style.tsv").readText())
        val paces = SongReader.paces(File(folder, "pace.tsv").readText())
        val files = folder.listFiles()!!.filter { it.extension == "mid" || it.extension == "mxl" }
        assertEquals(files.map { it.nameWithoutExtension }.toSet(), styles.keys)
        files.parallelStream().forEach { f ->
            val id = f.nameWithoutExtension
            val s = SongReader.readOwn(f.readBytes(), id, paces[id], styles[id])
            assertTrue("$id: one loudness", s.notes.map { it.velocity }.distinct().size >= 12)
            assertTrue("$id: notes end before they start", s.notes.all { it.end > it.start })
            val again = SongReader.readOwn(f.readBytes(), id, paces[id], styles[id])
            assertEquals(s.notes, again.notes)
        }
    }
}
