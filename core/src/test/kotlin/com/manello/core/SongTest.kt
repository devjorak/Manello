package com.manello.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SongTest {
    @Test fun `demo songs get the verdict they promise`() {
        for (d in Demos.all) {
            val a = Analyzer.analyze(d.song(), HandSize.MEDIUM)
            assertEquals(d.title, d.id != "threehands", a.canPlay)
        }
    }

    @Test fun `spelling follows the key`() {
        // White keys count from C0, so C4 is 28.
        assertEquals(28 to 1, Engraver.spell(61, 0))
        assertEquals(29 to -1, Engraver.spell(61, -4))
        assertEquals(28 to 0, Engraver.spell(60, 0))
        assertEquals(27 to 1, Engraver.spell(60, 7))
        assertEquals(34 to -1, Engraver.spell(70, -1))
    }

    @Test fun `every note is on the staff exactly once, left to right`() {
        for (d in Demos.all) {
            val a = Analyzer.analyze(d.song(), HandSize.MEDIUM)
            val score = Engraver.engrave(a.song, a.fingering.notes)
            val heads = score.bars.flatMap { b -> b.chords.flatten().flatMap { it.heads } }.filter { !it.isContinuation }
            assertEquals(a.song.notes.indices.toList(), heads.map { it.index }.sorted())
            val xs = (0..200).map { score.xAt(it * a.song.measures.last().beat / 200) }
            assertEquals(xs.sorted(), xs)
        }
    }

    @Test fun `fingertips are on the right keys when they press`() {
        val a = Analyzer.analyze(Demos.all[1].song(), HandSize.MEDIUM)
        for (hand in Hand.entries) {
            val motion = HandMotion(a.fingering.notes, hand)
            for (n in a.fingering.notes.filter { it.hand == hand }) {
                val pose = motion.at(n.note.start + 0.005)
                assertNotNull(pose)
                assertEquals(Keyboard.x(n.note.pitch), pose!!.x(n.finger - 1), 4.5)
                assertTrue(pose.pressed[n.finger - 1])
            }
        }
    }

    @Test fun `player keeps time, applies speed and stops at the end`() {
        val rate = 8000
        val p = Player(listOf(Sample(60, rate, ShortArray(rate * 4) { (8000 * Math.sin(it * 0.2)).toInt().toShort() })), rate)
        val a = Analyzer.analyze(song("C4 D4 E4 F4", 0.5), HandSize.MEDIUM)
        p.load(a.fingering.notes)
        p.speed = 0.5
        p.play()
        val block = FloatArray(800)
        var loudest = 0f
        repeat(20) {
            p.render(block)
            loudest = maxOf(loudest, block.maxOf { x -> Math.abs(x) })
        }
        assertEquals(0.5, p.position, 0.002)
        assertTrue(loudest > 0.05f && loudest <= 1.3f)
        repeat(100) { p.render(block) }
        assertTrue(!p.isPlaying)
        assertEquals(2.0, p.position, 1e-6)
        p.loop = 0.5..1.0
        p.seek(0.5)
        p.play()
        repeat(100) { p.render(block) }
        assertTrue(p.isPlaying && p.position in 0.5..1.01)
    }
}

/** The drawn hand has to reach what the fingering promises, on every kind of music that comes with the app. */
class HandTest {
    @Test fun `every pressed key is under its fingertip`() {
        for (d in Demos.all.filter { it.id != "threehands" }) {
            val a = Analyzer.analyze(d.song(), HandSize.MEDIUM)
            for (hand in Hand.entries) {
                val motion = HandMotion(a.fingering.notes, hand)
                for (n in a.fingering.notes.filter { it.hand == hand }) {
                    // Also when the arm has sunk deepest.
                    for (after in listOf(0.004, 0.075)) {
                        val pose = motion.at(n.note.start + after)!!
                        if (!pose.pressed[n.finger - 1]) continue
                        val miss = DoubleArray(5)
                        pose.bones(miss)
                        assertTrue("${d.title} ${n.note.start} finger ${n.finger} misses by ${miss[n.finger - 1]}", miss[n.finger - 1] < 6)
                    }
                }
            }
        }
    }

    @Test fun `no finger is ever stretched or bent sideways too far`() {
        // A wide waltz bass, octaves, tenths with the pedal, and a chord held under a melody.
        val hard = song("C3 G3 E4 C5 G2 D3 B3 G4 C3 C4 E3 E4 G3 G4 C2 E3", 0.3, hand = Hand.LEFT)
        for (s in Demos.all.filter { it.id != "threehands" }.map { it.song() } + hard) {
            val a = Analyzer.analyze(s, HandSize.MEDIUM)
            for (hand in Hand.entries) {
                val motion = HandMotion(a.fingering.notes, hand)
                if (!motion.isUsed) continue
                var t = 0.0
                while (t < s.duration + 1) {
                    val strain = motion.at(t)!!.strain()
                    for (f in 0..4) assertTrue("${s.title} $hand finger ${f + 1} at $t: ${strain[f]}", strain[f] <= 1.0001)
                    for (f in 2..4) assertTrue("${s.title} $hand fingers $f and ${f + 1} at $t", strain[5 + f] - strain[4 + f] < 66)
                    t += 0.03
                }
            }
        }
    }

    @Test(timeout = 10_000) fun `notes that start almost together do not trap a hand`() {
        val notes = listOf(60, 64, 67, 71).mapIndexed { i, p -> PlayedNote(Note(p, i * 0.018, 2.0), Hand.RIGHT, i + 1, 2.0) } +
            PlayedNote(Note(72, 0.08, 1.0), Hand.RIGHT, 1, 1.0)
        assertTrue(HandMotion(notes.sortedBy { it.note.start }, Hand.RIGHT).at(1.0) != null)
    }

    @Test fun `the arm falls into loud keys and floats back up`() {
        fun low(velocity: Int, count: Int): Double {
            val notes = listOf(60, 64, 67).take(count).mapIndexed { i, p -> PlayedNote(Note(p, 2.0, 4.0, velocity), Hand.RIGHT, i * 2 + 1, 4.0) }
            val motion = HandMotion(notes, Hand.RIGHT)
            assertTrue("rises first", motion.at(1.85)!!.palm.height > motion.at(3.5)!!.palm.height + 1)
            return motion.at(3.5)!!.palm.height - motion.at(2.08)!!.palm.height
        }
        assertTrue(low(80, 1) in 4.0..12.0)
        assertTrue(low(110, 1) > low(80, 1) + 2)
        assertTrue(low(80, 3) > low(80, 1) + 1)
        assertTrue(low(40, 1) < 4)
    }

    @Test fun `hands never jerk`() {
        val a = Analyzer.analyze(Demos.all[1].song(), HandSize.MEDIUM)
        for (hand in Hand.entries) {
            val motion = HandMotion(a.fingering.notes, hand)
            var before = motion.at(0.0)!!
            var t = 0.0
            while (t < a.song.duration) {
                t += 1 / 60.0
                val now = motion.at(t)!!
                assertTrue("at $t", Math.abs(now.palm.x - before.palm.x) < 60)
                before = now
            }
        }
    }

    @Test fun `the well-known tunes fit their bars and can be played`() {
        assertEquals(Tunes.all.map { it.id }.toSet(), (Tunes.classics + Tunes.sections.flatMap { it.second }).toSet())
        for (t in Tunes.all) {
            val song = t.song()
            // A tune with a wrong note length would drift away from its own left hand.
            val ends = Hand.entries.map { h -> song.notes.filter { it.writtenFor == h }.maxOf { it.beat + it.beats } }
            assertEquals(t.title, ends[0], ends[1], 1.01)
            val a = Analyzer.analyze(song, HandSize.SMALL)
            assertTrue("${t.title}: ${a.verdict}, ${a.fingering.problems.firstOrNull()?.message}", a.canPlay)
        }
    }
}
