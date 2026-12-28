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
        val block = FloatArray(400)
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
                    val pose = motion.at(n.note.start + 0.004)!!
                    val miss = DoubleArray(5)
                    pose.bones(miss)
                    assertTrue("${d.title} ${n.note.start} finger ${n.finger} misses by ${miss[n.finger - 1]}", miss[n.finger - 1] < 6)
                }
            }
        }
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
}
