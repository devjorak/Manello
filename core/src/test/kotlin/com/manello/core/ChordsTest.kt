package com.manello.core

import org.junit.Assert.assertEquals
import org.junit.Test

class ChordsTest {
    private fun song(fifths: Int, vararg bars: List<Int>): Song {
        val notes = bars.flatMapIndexed { i, chord -> chord.map { Note(it, i * 2.0, i * 2 + 2.0, beat = i * 4.0, beats = 4.0) } }
        return Song("", notes, listOf(Track(0, "", 0, false, notes.size)), bars.indices.map { Measure(it * 4.0, 4.0, 4, 4, fifths) }, TempoMap(listOf(0.0 to 0.5)))
    }

    private fun names(fifths: Int, vararg bars: List<Int>) = Harmonies.of(song(fifths, *bars)).map { it.name }

    @Test
    fun `common chords have their usual names`() {
        assertEquals(listOf("C", "Am", "Dm7", "G7", "Cmaj7"), names(0, listOf(48, 64, 67, 72), listOf(45, 60, 64), listOf(50, 60, 65, 69), listOf(43, 59, 62, 65), listOf(48, 64, 67, 71)))
        assertEquals(listOf("Bdim", "Csus4", "Dsus2", "Caug"), names(0, listOf(47, 62, 65), listOf(48, 65, 67), listOf(50, 64, 69), listOf(48, 64, 68)))
    }

    @Test
    fun `a chord on another bass says so, spelled from its root`() {
        assertEquals(listOf("A/E", "F♯7/A♯"), names(3, listOf(40, 57, 61, 64), listOf(46, 54, 61, 64)))
        assertEquals(listOf("E♭/G", "A♭"), names(-3, listOf(43, 58, 63), listOf(44, 60, 63)))
    }

    @Test
    fun `a chord that stays has one name, and silence has none`() {
        val all = Harmonies.of(song(0, listOf(48, 64, 67), listOf(48, 64, 67), emptyList(), listOf(48, 64, 67)))
        assertEquals(listOf(0.0 to 8.0, 12.0 to 16.0), all.map { it.beat to it.end })
        assertEquals(emptyList<Harmony>(), Harmonies.of(song(0)))
    }
}
