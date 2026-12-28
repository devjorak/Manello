package com.manello.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

class ReaderTest {
    private fun bytes(vararg v: Int) = ByteArray(v.size) { v[it].toByte() }

    private fun midi(track: ByteArray): ByteArray =
        "MThd".toByteArray() + bytes(0, 0, 0, 6, 0, 0, 0, 1, 0, 96) + "MTrk".toByteArray() + bytes(0, 0, 0, track.size) + track

    @Test fun `midi with tempo, running status and note-on as note-off`() {
        val s = MidiReader.read(
            midi(
                bytes(
                    0, 0xFF, 0x51, 3, 0x0F, 0x42, 0x40, // 60 beats a minute
                    0, 0x90, 60, 100, 96, 60, 0, // C4 for one beat
                    0, 64, 90, 0x81, 0x40, 64, 0, // E4 for two beats
                    0, 0xFF, 0x2F, 0,
                ),
            ),
            "x",
        )
        assertEquals(listOf(60, 64), s.notes.map { it.pitch })
        assertEquals(1.0, s.notes[0].end, 1e-9)
        assertEquals(3.0, s.notes[1].end, 1e-9)
        assertEquals(1, s.measures.size)
    }

    @Test fun `damaged files give a clear message instead of a crash`() {
        assertThrows(SongFormatException::class.java) { SongReader.read(byteArrayOf(1, 2, 3), "a.mid") }
        assertThrows(SongFormatException::class.java) { SongReader.read("%PDF-1.7 hello".toByteArray(), "a.pdf") }
        assertThrows(SongFormatException::class.java) { SongReader.read("<score-partwise><part".toByteArray(), "a.xml") }
        val good = midi(bytes(0, 0x90, 60, 100, 96, 60, 0, 0, 0xFF, 0x2F, 0))
        for (cut in 0 until good.size) try {
            SongReader.read(good.copyOf(cut), "a.mid")
        } catch (expected: SongFormatException) {
        }
    }

    private fun note(step: String, octave: Int, duration: Int, staff: Int = 1, extra: String = "") =
        "<note>$extra<pitch><step>$step</step><octave>$octave</octave></pitch><duration>$duration</duration><staff>$staff</staff></note>"

    private fun score(measures: String) = """<?xml version="1.0"?>
        <!DOCTYPE score-partwise PUBLIC "-//Recordare//DTD MusicXML 4.0 Partwise//EN" "http://www.musicxml.org/dtds/partwise.dtd">
        <score-partwise><work><work-title>Test piece</work-title></work>
        <part-list><score-part id="P1"><part-name>Piano</part-name></score-part></part-list><part id="P1">$measures</part></score-partwise>"""

    private val attributes = "<attributes><divisions>1</divisions><key><fifths>-1</fifths></key><time><beats>4</beats><beat-type>4</beat-type></time><staves>2</staves></attributes>"

    @Test fun `musicxml staves become hands, chords and ties are joined`() {
        val s = SongReader.read(
            score(
                """<measure>$attributes<sound tempo="60"/>${note("C", 5, 4)}${note("E", 5, 4, extra = "<chord/>")}
                <backup><duration>4</duration></backup>
                <note><pitch><step>C</step><octave>3</octave></pitch><duration>4</duration><tie type="start"/><staff>2</staff></note></measure>
                <measure><note><pitch><step>C</step><octave>3</octave></pitch><duration>4</duration><tie type="stop"/><staff>2</staff></note></measure>""",
            ).toByteArray(),
            "x.musicxml",
        )
        assertEquals("Test piece", s.title)
        assertEquals(3, s.notes.size)
        assertEquals(8.0, s.notes.first { it.pitch == 48 }.duration, 1e-9)
        assertEquals(Hand.LEFT, s.notes.first { it.pitch == 48 }.writtenFor)
        assertEquals(Hand.RIGHT, s.notes.first { it.pitch == 72 }.writtenFor)
        assertEquals(-1, s.measures[0].fifths)
    }

    @Test fun `repeats with first and second endings are written out`() {
        val m = { step: String, before: String, after: String -> "<measure>$before${note(step, 4, 4)}$after</measure>" }
        val s = SongReader.read(
            score(
                m("C", attributes, "") +
                    m("D", """<barline><ending number="1" type="start"/></barline>""", """<barline location="right"><ending number="1" type="stop"/><repeat direction="backward"/></barline>""") +
                    m("E", """<barline><ending number="2" type="start"/></barline>""", "") + m("F", "", ""),
            ).toByteArray(),
            "x.xml",
        )
        assertEquals(listOf(60, 62, 60, 64, 65), s.notes.map { it.pitch })
    }

    @Test fun `compressed mxl`() {
        val out = ByteArrayOutputStream()
        ZipOutputStream(out).use { z ->
            z.putNextEntry(ZipEntry("META-INF/container.xml"))
            z.write("""<container><rootfiles><rootfile full-path="s.xml"/></rootfiles></container>""".toByteArray())
            z.putNextEntry(ZipEntry("s.xml"))
            z.write(score("<measure>$attributes${note("G", 4, 4)}</measure>").toByteArray())
        }
        assertEquals(67, SongReader.read(out.toByteArray(), "s.mxl").notes.single().pitch)
    }

    @Test fun `tempo map goes both ways`() {
        val t = TempoMap(listOf(0.0 to 1.0, 4.0 to 0.5))
        assertEquals(5.0, t.toSeconds(6.0), 1e-9)
        assertEquals(6.0, t.toBeats(5.0), 1e-9)
        assertTrue(t.toBeats(t.toSeconds(3.3)) in 3.299..3.301)
    }
}
