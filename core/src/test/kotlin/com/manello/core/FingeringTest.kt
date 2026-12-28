package com.manello.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** Fingerings every piano method book agrees on. */
class FingeringTest {
    private val right = Hand.RIGHT
    private val left = Hand.LEFT

    @Test fun `C major scale, right hand, two octaves`() {
        val up = "C4 D4 E4 F4 G4 A4 B4 C5 D5 E5 F5 G5 A5 B5 C6"
        assertEquals("1 2 3 1 2 3 4 1 2 3 1 2 3 4 5", fingers(up, right))
        assertEquals("5 4 3 2 1 3 2 1 4 3 2 1 3 2 1", fingers(up.split(" ").reversed().joinToString(" "), right))
    }

    @Test fun `G, F and B major scales, right hand`() {
        assertEquals("1 2 3 1 2 3 4 5", fingers("G4 A4 B4 C5 D5 E5 F#5 G5", right))
        assertEquals("1 2 3 4 1 2 3 4", fingers("F4 G4 A4 Bb4 C5 D5 E5 F5", right))
        assertEquals("1 2 3 1 2 3 4 5", fingers("B3 C#4 D#4 E4 F#4 G#4 A#4 B4", right))
    }

    @Test fun `E major scale, left hand`() {
        assertEquals("5 4 3 2 1 3 2 1", fingers("E2 F#2 G#2 A2 B2 C#3 D#3 E3", left))
    }

    /** Two octaves up and down, with the thumb tucks that every method book prints. */
    @Test fun `scales in both hands`() {
        val steps = intArrayOf(0, 2, 4, 5, 7, 9, 11, 12, 14, 16, 17, 19, 21, 23, 24)
        val names = arrayOf("C", "C#", "D", "D#", "E", "F", "F#", "G", "G#", "A", "A#", "B")
        fun check(root: Int, hand: Hand, up: String) {
            val keys = steps.map { root + it }.map { names[it % 12] + (it / 12 - 1) }
            assertEquals("up from ${keys[0]}, $hand", up, fingers(keys.joinToString(" "), hand).replace(" ", ""))
            assertEquals("down to ${keys[0]}, $hand", up.reversed(), fingers(keys.reversed().joinToString(" "), hand).replace(" ", ""))
        }
        for (root in listOf(0, 2, 4, 7, 9)) {
            check(60 + root, right, "123123412312345")
            check(36 + root, left, "543213214321321")
        }
        check(59, right, "123123412312345")
        check(47, left, "432143213214321")
        check(41, left, "543213214321321")
    }

    @Test fun `triads and their inversions`() {
        assertEquals("135", fingers("C4+E4+G4", right))
        assertEquals("125", fingers("E4+G4+C5", right))
        assertEquals("135", fingers("G4+C5+E5", right))
        assertEquals("531", fingers("C3+E3+G3", left))
    }

    @Test fun `octaves use thumb and little finger`() {
        assertEquals("15 15 15 15", fingers("C4+C5 D4+D5 E4+E5 F4+F5", right, 0.3))
    }

    @Test fun `waltz bass keeps the little finger on the low note`() {
        assertEquals("5 21 21 5 21 21", fingers("C2 E3+G3 E3+G3 G2 E3+G3 E3+G3", left, 0.35))
    }

    @Test fun `both hands share a two-part song`() {
        val s = SongBuilder().line("C5 D5 E5 F5", 0.5).line("C3 G3 E3 G3", 0.5).build()
        val f = FingeringSolver(s, HandSize.MEDIUM).solve()
        assertEquals(setOf(right), f.notes.filter { it.note.pitch >= 72 }.map { it.hand }.toSet())
        assertEquals(setOf(left), f.notes.filter { it.note.pitch < 60 }.map { it.hand }.toSet())
    }

    @Test fun `the user can choose a finger and the hand adapts`() {
        val song = Demos.all.first { it.id == "elise" }.song()
        val before = Analyzer.analyze(song, HandSize.MEDIUM)
        val at = before.fingering.notes.indexOfFirst { it.hand == Hand.RIGHT && it.note.start > 2 }
        val old = before.fingering.notes[at]
        val other = (1..5).filter { it != old.finger }.mapNotNull { f -> Analyzer.refinger(before, at, Hand.RIGHT, f, emptySet())?.let { f to it } }
        assertTrue("no other finger works at all", other.isNotEmpty())
        for ((finger, after) in other) {
            assertEquals(finger, after.fingering.notes[at].finger)
            assertTrue(after.canPlay)
            assertTrue(Referee.check(after.song, after.fingering, HandSize.MEDIUM, 1.0).isEmpty())
            // Kept as a plan, it comes back the same.
            val again = Analyzer.analyze(song, HandSize.MEDIUM, after.plan)
            assertEquals(after.fingering.notes.map { it.finger }, again.fingering.notes.map { it.finger })
            // And the best one is one step away.
            assertEquals(old.finger, Analyzer.refinger(after, at, null, 0, emptySet())!!.fingering.notes[at].finger)
        }
    }

    @Test fun `a finger that can't be there in time is refused`() {
        val chord = listOf(60, 64, 67, 72)
        val song = Song("Chord", chord.map { Note(it, 0.0, 1.0, writtenFor = Hand.RIGHT) }, listOf(Track(0, "Piano", 0, false, 4)), listOf(Measure(0.0, 4.0, 4, 4, 0)), TempoMap(emptyList()))
        val a = Analyzer.analyze(song, HandSize.MEDIUM)
        // The little finger can't play the lowest key while the rest of the hand is above it.
        assertEquals(null, Analyzer.refinger(a, 0, Hand.RIGHT, 5, setOf(1, 2, 3)))
    }

    @Test fun `notes are called what people call them`() {
        val letters = NoteLabels(names = NameStyle.LETTERS)
        assertEquals("C", letters.name(60))
        assertEquals("C♯", letters.name(61))
        assertEquals("D♭", letters.name(61, isFlatKey = true))
        assertEquals("D♭", letters.name(61, alter = -1))
        assertEquals("E♯", letters.name(65, alter = 1))
        assertEquals("F", letters.copy(accidentals = Accidentals.SHARPS).name(65, alter = 1))
        assertEquals("ファ♯", NoteLabels(names = NameStyle.KANA).name(66))
        assertEquals("シ♭", NoteLabels(names = NameStyle.KANA, accidentals = Accidentals.FLATS).name(70, alter = 1))
        assertEquals("Sol", NoteLabels(names = NameStyle.SOLFEGE).name(67))
        assertEquals("", NoteLabels().name(67))
    }
}
