package com.manello.core

import java.io.File
import kotlin.math.abs
import kotlin.math.pow
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** Reads the finished score back the way a pianist does, and compares it with the music. */
class EngraverTest {
    private val songs = File("../app/src/main/assets/songs").listFiles().orEmpty().filter { it.extension == "mid" || it.extension == "mxl" }.sorted()

    private fun played(song: Song) = song.notes.map { PlayedNote(it, it.writtenFor ?: if (it.pitch >= 60) Hand.RIGHT else Hand.LEFT, 1, it.end) }

    private fun engrave(song: Song) = Engraver.engrave(song, played(song))

    private val scores by lazy { songs.parallelStream().map { f -> SongReader.readOwn(f.readBytes(), f.nameWithoutExtension).let { it to engrave(it) } }.toList() }

    private fun everyHead(score: Score, see: (Bar, Int, Chord, Head) -> Unit) {
        for (bar in score.bars) for (staff in 0..1) for (c in bar.chords[staff]) for (h in c.heads) see(bar, staff, c, h)
    }

    @Test
    fun `every note is written once, at its place`() {
        for ((song, score) in scores) {
            val seen = IntArray(song.notes.size)
            everyHead(score) { bar, _, c, h ->
                if (!h.isContinuation) {
                    seen[h.index]++
                    val off = abs(c.beat - song.notes[h.index].beat)
                    assertTrue("${song.title} bar ${bar.number}: off by $off", off < 0.06)
                }
            }
            // The same key twice at one moment, for two voices, can share a head.
            val lost = seen.withIndex().filter { (i, times) -> times != (if (song.notes[i].isPrinted) 1 else 0) && song.notes.none { it !== song.notes[i] && it.pitch == song.notes[i].pitch && abs(it.beat - song.notes[i].beat) < 0.02 } }
            assertEquals("${song.title}: ${lost.take(3).map { song.measureAt(song.notes[it.index].start) }}", 0, lost.size)
        }
    }

    @Test
    fun `lines, clefs, key and accidentals give the right keys`() {
        val white = intArrayOf(0, 2, 4, 5, 7, 9, 11)
        val sharps = intArrayOf(3, 0, 4, 1, 5, 2, 6)
        for ((song, score) in scores) for (bar in score.bars) for (staff in 0..1) {
            val shown = HashMap<Int, Int>()
            val fifths = bar.measure.fifths
            for (group in bar.chords[staff].sortedWith(compareBy({ it.beat }, { !it.isGrace }, { it.x })).groupBy { Triple(it.beat, it.isGrace, if (it.isGrace) it.x else 0.0) }.values) {
                val now = HashMap<Int, Int>()
                for (c in group) for (h in c.heads) if (h.accidental != null) now[h.step + score.clefAt(staff, c.beat).middle] = h.accidental
                shown += now
                for (c in group) for (h in c.heads) {
                    val key = h.step + score.clefAt(staff, c.beat).middle
                    val name = Math.floorMod(key, 7)
                    val inKey = if (fifths > 0 && sharps.indexOf(name) < fifths) 1 else if (fifths < 0 && sharps.reversed().indexOf(name) < -fifths) -1 else 0
                    // A tied note keeps its sharp or flat in the next bar.
                    if (h.isContinuation) continue
                    val octaves = score.shiftAt(staff, c.beat) / 7
                    val pitch = octaves * 12 + Math.floorDiv(key, 7) * 12 + 12 + white[name] + (h.accidental ?: shown[key] ?: inKey)
                    val wanted = song.notes[h.index].pitch
                    assertEquals("${song.title} bar ${bar.number} at ${c.beat - bar.measure.beat}", wanted, pitch)
                }
            }
        }
    }

    @Test
    fun `every tie joins its two notes`() {
        for ((song, score) in scores) {
            val places = HashMap<Int, ArrayList<Pair<Chord, Head>>>()
            everyHead(score) { _, _, c, h -> places.getOrPut(h.index) { ArrayList() } += c to h }
            var ties = 0
            for (t in score.curves.filter { it.isTie }) {
                ties++
                val near = { x: Double -> places.getValue(t.from).minOf { (c, h) -> abs(c.x + h.dx + c.headWidth / 2 - x) } }
                assertTrue("${song.title}: a tie starts ${near(t.x1)} from its note", near(t.x1) < 2.2)
                assertTrue("${song.title}: a tie ends ${near(t.x2)} from its note", near(t.x2) < 1.3)
                assertTrue(t.x2 > t.x1)
            }
            val joints = places.values.sumOf { list -> list.count { it.second.isContinuation } }
            assertTrue("${song.title}: $ties ties for $joints joints", ties >= joints * 0.99 && ties <= joints)
        }
    }

    @Test
    fun `note values are as long as the notes`() {
        for ((song, score) in scores) for (bar in score.bars) for (staff in 0..1) for (c in bar.chords[staff]) if (!c.isGrace) {
            val plain = 4.0 / c.value * (2 - 0.5.pow(c.dots))
            val beats = plain * (c.tuplet?.let { it.normal.toDouble() / it.count } ?: 1.0)
            assertEquals("${song.title} bar ${bar.number}", c.beats, beats, 0.021)
        }
    }

    @Test
    fun `a page has every bar, and its lines are full`() {
        for ((song, score) in scores.take(12)) {
            val page = Engraver.page(score, 90.0)
            assertEquals(song.title, score.bars.map { it.number }, page.lines.flatten().map { it.number })
            for (line in page.lines.dropLast(1)) {
                val used = Engraver.HEADER + line.sumOf { it.width }
                assertTrue("${song.title}: $used", used > 89.0 && (used < 91.0 || line.size == 1))
            }
        }
    }

    @Test
    fun `an upbeat stands before the first bar`() {
        val (song, score) = scores.first { it.first.title == "fur-elise" }
        assertEquals(0.5, song.measures[0].beats, 0.0)
        assertTrue(song.measures[0].isUpbeat)
        // The famous first bar: E, D sharp, E, B, D, C.
        assertEquals(listOf(76, 75, 76, 71, 74, 72), score.bars[1].chords[0].flatMap { it.heads }.map { song.notes[it.index].pitch })
        // The upbeat is counted as the end of a bar, never as a first beat.
        assertEquals(false, song.beats()[0].second)
    }

    @Test
    fun `a sheet music file keeps its slurs and voices through a repeat`() {
        val xml = """<score-partwise><part-list><score-part id="P1"><part-name>Piano</part-name></score-part></part-list><part id="P1">
            <measure number="1"><barline><repeat direction="forward"/></barline><attributes><divisions>1</divisions><staves>2</staves><time><beats>2</beats><beat-type>4</beat-type></time>
            <clef number="1"><sign>G</sign><line>2</line></clef><clef number="2"><sign>F</sign><line>4</line></clef></attributes>
            <direction><direction-type><dynamics><p/></dynamics></direction-type><staff>1</staff></direction>
            <note><pitch><step>C</step><octave>5</octave></pitch><duration>1</duration><voice>1</voice><staff>1</staff><notations><slur number="1" type="start"/><articulations><staccato/></articulations></notations></note>
            <note><pitch><step>D</step><octave>5</octave></pitch><duration>1</duration><voice>1</voice><staff>1</staff></note><backup><duration>2</duration></backup>
            <note><pitch><step>E</step><octave>4</octave></pitch><duration>2</duration><voice>2</voice><staff>1</staff></note></measure>
            <measure number="2"><note><pitch><step>E</step><octave>5</octave></pitch><duration>2</duration><voice>1</voice><staff>1</staff><notations><slur number="1" type="stop"/><fermata/></notations></note>
            <barline><repeat direction="backward"/></barline></measure></part></score-partwise>"""
        val song = MusicXmlReader.read(xml.toByteArray(), "x")
        assertEquals(listOf(0.0 to 2.0, 4.0 to 6.0), song.marks.filter { it.sort == Sort.SLUR }.map { it.beat to it.end })
        assertEquals(2, song.marks.count { it.sort == Sort.STACCATO })
        assertEquals(50, song.notes[0].velocity)
        val score = engrave(song)
        assertEquals(2, score.curves.count { !it.isTie })
        val first = score.bars[0].chords[0]
        assertTrue(first.filter { it.line == 1 }.all { it.stemUp } && first.count { it.line == 2 && !it.stemUp } == 1)
    }
}
