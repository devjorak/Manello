package com.manello.core

import java.util.Random
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** Playing on the keys has to come out as the sheet music a teacher would write. */
class WritingTest {
    /** Somebody plays [song] by heart: a little early or late, lifting before the next note, and with a drifting tempo. */
    private fun play(song: Song, seed: Long, loose: Double, drift: Double): List<KeyPress> {
        val random = Random(seed)
        return song.notes.map { n ->
            fun real(t: Double) = t * (1 + drift * Math.sin(t / 9)) + 3.7
            val from = real(n.start) + random.nextGaussian() * loose
            val hold = (real(n.end) - real(n.start)) * (0.82 + random.nextDouble() * 0.16)
            KeyPress(n.pitch, from, from + hold, 80, n.writtenFor ?: if (n.pitch >= 60) Hand.RIGHT else Hand.LEFT, 1)
        }
    }

    private fun agreement(original: Song, written: Song): Double {
        // The first note may be an upbeat, so only distances between notes count.
        val shift = original.notes.first().beat - written.notes.first().beat
        val there = written.notes.map { it.pitch to Math.round((it.beat + shift) * 12) }.toSet()
        return original.notes.count { it.pitch to Math.round(it.beat * 12) in there }.toDouble() / original.notes.size
    }

    @Test fun `a melody is written with the lengths that were held`() {
        val beat = 0.6
        val lengths = listOf(1.0, 1.0, 0.5, 0.5, 2.0, 1.0, 3.0, 0.25, 0.25, 0.5, 4.0)
        var at = 0.0
        val keys = lengths.mapIndexed { i, l ->
            val from = at
            at += l * beat
            KeyPress(60 + i, from + if (i % 2 == 0) 0.012 else -0.01, from + l * beat * 0.9, 80, Hand.RIGHT, 1)
        }
        val w = Transcriber.write("x", keys)
        assertEquals(beat, w.beat, 0.03)
        assertEquals(lengths, w.notes.map { it.note.beats })
    }

    @Test fun `short touches get a dot and rests stay rests`() {
        fun keys(hold: Double) = (0 until 8).map { KeyPress(60 + it, it * 0.5, it * 0.5 + hold, 80, Hand.RIGHT, 1) }
        // A teacher writes a quarter with a dot, and not a sixteenth with rests behind it.
        val short = Transcriber.write("x", keys(0.1), steady = 0.5)
        for (n in short.notes.dropLast(1)) assertEquals(1.0, n.note.beats, 1e-9)
        assertEquals(7, short.song.marks.count { it.sort == Sort.STACCATO })
        val half = Transcriber.write("x", keys(0.25), steady = 0.5)
        for (n in half.notes) assertEquals(0.5, n.note.beats, 1e-9)
        assertTrue(half.song.marks.none { it.sort == Sort.STACCATO })
    }

    @Test fun `a bass note held under a melody keeps its length`() {
        val keys = listOf(KeyPress(48, 0.0, 2.3, 80, Hand.LEFT, 5)) + (0 until 4).map { KeyPress(60 + it, it * 0.6, it * 0.6 + 0.55, 80, Hand.RIGHT, 1) }
        val w = Transcriber.write("x", keys)
        assertEquals(4.0, w.notes.first { it.note.pitch == 48 }.note.beats, 1e-9)
    }

    @Test fun `loose playing with a drifting tempo still lands on the beat`() {
        for (id in listOf("ode", "elise", "carousel")) for (seed in 1L..3L) {
            val song = Demos.all.first { it.id == id }.song()
            // The same rhythm counted twice as fast or slow is right as well.
            val score = listOf(1.0, 2.0, 0.5).maxOf { f -> agreement(song, Transcriber.write("x", play(song, seed, 0.012, 0.05), scale = f).song) }
            assertTrue("$id: $score", score > 0.95)
        }
    }

    @Test fun `the key signature is found`() {
        for ((tonic, fifths) in listOf(60 to 0, 67 to 1, 62 to 2, 65 to -1, 63 to -3)) {
            val scale = listOf(0, 2, 4, 5, 7, 9, 11, 12, 7, 4, 0)
            assertEquals(fifths, Transcriber.guessKey(scale.mapIndexed { i, s -> KeyPress(tonic + s, i * 0.5, i * 0.5 + 0.4, 80, Hand.RIGHT, 1) }))
        }
    }

    @Test fun `written music opens again as the same music`() {
        for (id in listOf("ode", "elise", "carousel", "prelude")) {
            val w = Transcriber.write("Mine & yours <1>", play(Demos.all.first { it.id == id }.song(), 5, 0.01, 0.03), Meter.THREE)
            val back = SongReader.read(MusicXmlWriter.write(w.song, w.notes, w.beat), "x.musicxml")
            assertEquals("Mine & yours <1>", back.title)
            fun List<Note>.look() = map { listOf(it.pitch, Math.round(it.beat * 12), Math.round(it.beats * 12), if (it.writtenFor == Hand.LEFT) 0 else 1) }.sortedBy { it.toString() }
            assertEquals(w.song.notes.look(), back.notes.look())
            assertEquals(w.song.measures.size, back.measures.size)
        }
    }

    @Test fun `the pedal is written down, opens again, and rings`() {
        val keys = (0 until 8).map { KeyPress(60 + it, 10 + it * 0.5, 10.3 + it * 0.5, 80, Hand.RIGHT, 1) }
        val w = Transcriber.write("x", keys, steady = 0.5, pedals = listOf(10.08..12.0, 12.1..13.9))
        assertEquals(listOf(0.0 to 4.0, 4.0 to 7.5), w.song.marks.filter { it.sort == Sort.PEDAL }.map { it.beat to it.end })
        val back = SongReader.read(MusicXmlWriter.write(w.song, w.notes, w.beat), "x.musicxml")
        assertEquals(listOf(0.0 to 4.0, 4.0 to 7.5), back.marks.filter { it.sort == Sort.PEDAL }.map { it.beat to it.end })
        assertEquals(0.0..2.0, back.pedals[0])
    }

    @Test fun `nothing played is an empty bar`() {
        val w = Transcriber.write("x", emptyList())
        assertEquals(1, w.song.measures.size)
        assertEquals(0, Engraver.engrave(w.song, w.notes).bars[0].chords.flatten().size)
    }

    @Test fun `loud, soft, short and stressed notes are written, and open again as they were played`() {
        // Four bars that grow from soft to loud, one accent, and a bar of short notes.
        val levels = listOf(42, 42, 58, 72, 90, 90)
        val keys = (0 until 24).map { i ->
            val loud = levels[i / 4] + if (i == 6) 30 else 0
            KeyPress(60 + i % 5, i * 0.5, i * 0.5 + if (i / 4 == 5) 0.12 else 0.45, loud, Hand.RIGHT, 1)
        }
        val w = Transcriber.write("x", keys, steady = 0.5)
        fun look(marks: List<Mark>) = marks.filter { it.sort != Sort.WORDS && it.sort != Sort.CLEF }.map { "${it.sort} ${it.beat} ${it.end} ${it.text}".trim() }.sorted()
        val marks = look(w.song.marks)
        assertEquals(listOf("LOUDNESS 0.0 0.0 p", "LOUDNESS 16.0 16.0 f"), marks.filter { it.startsWith("LOUDNESS 0.0") || it.startsWith("LOUDNESS 16.0") })
        assertTrue("$marks", marks.any { it.startsWith("LOUDER") } && "ACCENT 6.0 6.0" in marks && marks.count { it.startsWith("STACCATO") } == 3)
        val back = SongReader.read(MusicXmlWriter.write(w.song, w.notes, w.beat), "x.musicxml")
        assertEquals(marks, look(back.marks))
        assertEquals(Touch.PLAYED, back.touch)
        for ((a, b) in w.song.notes.zip(back.notes)) assertEquals(a.velocity.toDouble(), b.velocity.toDouble(), 1.0)
    }
}
