package com.manello.core

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** What a score only hints at: trills, tremolos, tuplets in rounded numbers, and time for a cadenza. */
class OrnamentsTest {
    private fun note(step: String, octave: Int, duration: Int, type: String, extra: String = "", voice: Int = 1) =
        "<note><pitch><step>$step</step><octave>$octave</octave></pitch><duration>$duration</duration><voice>$voice</voice><type>$type</type>$extra</note>"

    private fun song(body: String, divisions: Int = 480) = MusicXmlReader.read(
        """<score-partwise><part-list><score-part id="P1"><part-name>Piano</part-name></score-part></part-list><part id="P1"><measure number="1">
        <attributes><divisions>$divisions</divisions><key><fifths>1</fifths></key><time><beats>4</beats><beat-type>4</beat-type></time></attributes>$body</measure></part></score-partwise>""".toByteArray(), "x",
    )

    @Test fun `a trill alternates with the next note of the key and prints one note`() {
        val s = song(note("E", 5, 960, "half", "<notations><ornaments><trill-mark/></ornaments></notations>") + note("D", 5, 960, "half"))
        val trill = s.notes.filter { it.start < 0.99 }
        assertTrue(trill.size in 9..13)
        assertEquals(setOf(76, 78), trill.map { it.pitch }.toSet())
        assertEquals(76, trill.last().pitch)
        assertEquals(1, trill.count { it.isPrinted })
        assertEquals(2.0, trill.first { it.isPrinted }.beats, 1e-9)
        trill.zipWithNext { a, b -> assertEquals(a.end, b.start, 1e-6) }
        val plain = Ornaments.leaveOut(s)
        assertEquals(listOf(76, 74), plain.map { it.pitch })
        assertEquals(1.0, plain[0].end, 1e-6)
    }

    @Test fun `the player may trill as often as they like`() {
        val s = song(note("E", 5, 960, "half", "<notations><ornaments><trill-mark/></ornaments></notations>") + note("D", 5, 960, "half"))
        val follower = Follower(s.notes.map { PlayedNote(it, Hand.RIGHT, 1, it.end) }, setOf(Hand.RIGHT))
        assertEquals(2, follower.keys)
        for (pitch in listOf(76, 78, 76, 78, 76, 78, 76)) assertTrue(follower.press(pitch))
        assertFalse(follower.press(60))
        assertTrue(follower.press(74))
        assertTrue(follower.isFinished)
    }

    @Test fun `tremolos are played out`() {
        val two = "<time-modification><actual-notes>2</actual-notes><normal-notes>1</normal-notes></time-modification>"
        fun shake(type: String) = "$two<notations><ornaments><tremolo type=\"$type\">3</tremolo></ornaments></notations>"
        val s = song(note("C", 4, 480, "half", shake("start")) + note("G", 4, 480, "half", shake("stop")) + note("D", 4, 960, "half", "<notations><ornaments><tremolo type=\"single\">1</tremolo></ornaments></notations>"))
        assertEquals(List(16) { if (it % 2 == 0) 60 else 67 }, s.notes.filter { it.beat < 2 }.map { it.pitch })
        assertEquals(listOf(2.0, 2.5, 3.0, 3.5), s.notes.filter { it.beat >= 2 }.map { it.beat })
    }

    @Test fun `tuplets keep their printed rhythm although the file rounds them`() {
        val run = (0 until 17).joinToString("") { i ->
            val sign = if (i == 0) "<notations><tuplet type=\"start\"/></notations>" else if (i == 16) "<notations><tuplet type=\"stop\"/></notations>" else ""
            note("CDEFGAB"[i % 7].toString(), 4 + i / 7, 56, "32nd", "<time-modification><actual-notes>17</actual-notes><normal-notes>16</normal-notes></time-modification>$sign")
        }
        val s = song("$run<forward><duration>8</duration></forward>" + note("C", 5, 960, "half"))
        assertEquals(2.0, s.notes.last().beat, 1e-9)
        val a = Analyzer.analyze(s, HandSize.MEDIUM)
        val chords = Engraver.engrave(a.song, a.fingering.notes).bars[0].chords.flatten().sortedBy { it.beat }
        assertEquals(18, chords.size)
        assertTrue(chords.take(17).all { it.value == 32 && it.dots == 0 && it.tuplet!!.count == 17 })
    }

    @Test fun `a cadenza runs over several lines and stays one bar`() {
        val s = song((0 until 100).joinToString("") { note("CDEFGAB"[it % 7].toString(), 4 + it / 7 % 3, 60, "32nd") } + "<!-- -->")
        val a = Analyzer.analyze(s, HandSize.MEDIUM)
        val bars = Engraver.engrave(a.song, a.fingering.notes).bars
        assertTrue(bars.size >= 3)
        assertTrue(bars.all { it.number == 1 })
        assertEquals(listOf(true, false), listOf(bars[0].measure.goesOn, bars.last().measure.goesOn))
        assertEquals(100, bars.sumOf { it.chords.sumOf { c -> c.size } })
    }

    @Test fun `a pace takes time only where it says so`() {
        val s = song((0 until 4).joinToString("") { note("C", 5, 480, "quarter") })
        val slow = Pace.read("0-:0.5 2-3:0.5").apply(s)
        assertEquals(listOf(0.0, 1.0, 2.0, 4.0), slow.notes.map { Math.round(it.start * 1e6) / 1e6 })
        assertEquals(s.notes.map { it.beat }, slow.notes.map { it.beat })
    }

    @Test fun `the Liszt pieces are the full originals`() {
        val folder = File("../app/src/main/assets/songs")
        val paces = SongReader.paces(File(folder, "pace.tsv").readText())
        for ((id, notes) in mapOf("la-campanella" to 4200, "mazeppa" to 7300, "hungarian-2" to 6700, "hungarian-6" to 5100, "liebestraum-3" to 1900)) {
            val s = SongReader.readOwn(File(folder, "$id.mxl").readBytes(), id, paces[id])
            assertTrue("$id ${s.notes.size}", s.notes.size >= notes)
            assertTrue(s.marks.any { it.sort == Sort.TUPLET })
        }
    }
}
