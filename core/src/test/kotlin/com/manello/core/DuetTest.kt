package com.manello.core

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class DuetTest {
    private fun note(pitch: Int, beat: Int, hand: Hand, finger: Int) = PlayedNote(Note(pitch, beat * 0.5, beat * 0.5 + 0.45, 80, writtenFor = hand), hand, finger, beat * 0.5 + 0.45)

    /** The left hand crosses over the right one, and goes back. */
    private val crossing = listOf(note(48, 0, Hand.LEFT, 5), note(60, 0, Hand.RIGHT, 1)) +
        (1..8).map { note(if (it % 2 == 0) 64 else 60, it, Hand.RIGHT, if (it % 2 == 0) 3 else 1) } +
        listOf(note(76, 3, Hand.LEFT, 2), note(79, 4, Hand.LEFT, 1), note(76, 5, Hand.LEFT, 2), note(48, 8, Hand.LEFT, 5))

    @Test fun `one hand passes over the other and stays there until they part`() {
        val duet = Duet(crossing.sortedBy { it.note.start })
        var orders = 0
        var last: Hand? = null
        var t = 0.5
        while (t < 4) {
            val poses = duet.at(t)
            val apart = poses.first { it.hand == Hand.RIGHT }.palm.x + poses.first { it.hand == Hand.LEFT }.palm.x
            if (apart < 120) {
                if (poses.last().hand != last) orders++
                last = poses.last().hand
            }
            if (apart < 0) assertTrue("over ${poses[1].palm.height}, under ${poses[0].palm.height}", poses[1].palm.height > poses[0].palm.height + 10)
            t += 0.02
        }
        assertEquals(1, orders)
        assertEquals(Hand.LEFT, last)
    }

    @Test fun `making room never takes a finger off its key`() {
        for (d in Demos.all.filter { it.id != "threehands" }.take(8)) {
            val notes = Analyzer.analyze(d.song(), HandSize.MEDIUM).fingering.notes
            val duet = Duet(notes)
            val alone = Hand.entries.associateWith { HandMotion(notes, it) }
            for (n in notes) for (pose in duet.at(n.note.start + 0.01)) {
                val own = alone.getValue(pose.hand).at(n.note.start + 0.01)!!
                assertArrayEquals(own.pressed, pose.pressed)
                val miss = DoubleArray(5)
                val before = DoubleArray(5)
                pose.bones(miss)
                own.bones(before)
                for (f in 0..4) if (pose.pressed[f]) assertTrue("${d.id} ${n.note.start} ${pose.hand} ${f + 1}: ${miss[f]}", miss[f] < before[f] + 1.5)
            }
        }
    }

    @Test fun `moving hands do not jump when they meet`() {
        val duet = Duet(crossing.sortedBy { it.note.start })
        var before: Map<Hand, HandPose> = emptyMap()
        for (i in 0..240) {
            val now = duet.at(i / 60.0).associateBy { it.hand }
            for ((hand, p) in now) before[hand]?.let { assertTrue(Math.abs(p.palm.height - it.palm.height) < 6 && Math.abs(p.palm.y - it.palm.y) < 6) }
            before = now
        }
    }

    @Test fun `every style has the same joints, and every look can be kept`() {
        val first = HandModel.of(HandStyle.SLIM)
        for (s in HandStyle.entries) {
            val m = HandModel.of(s)
            for (i in first.heads.indices) assertArrayEquals(first.heads[i], m.heads[i], 1e-4)
            assertTrue(m.vertexCount < 65_536)
            for (c in s.colours.indices) for (e in 0..maxOf(0, s.extras.size - 1)) for (f in Finish.entries) {
                val look = HandLook(s, c, e, f)
                assertEquals(look, HandLook.of(look.code()))
                assertEquals(18, look.tints().size)
                for (other in HandStyle.entries) look.with(other).run { assertTrue(colour in style.colours.indices && (style.extras.isEmpty() || extra in style.extras.indices)) }
            }
        }
        assertEquals(HandLook(), HandLook.of("NOBODY,99"))
        assertEquals(HandLook(), HandLook.of(null))
    }
}
