package com.manello.core

import kotlin.math.abs

/**
 * Keeps the song where the player is. Time runs on at the song's speed up to the next notes the
 * player has to play and waits there. Playing ahead pulls it forward, and playing further on in
 * the song for a moment makes it jump there.
 */
class Follower(notes: List<PlayedNote>, private val yours: Set<Hand>) {
    private class Step(val time: Double, val keys: Set<Int>)

    private val steps: List<Step>
    private val others = notes.filter { it.hand != null && it.hand !in yours }
    private var step = 0
    private val done = HashSet<Int>()

    /** The strokes of trills and turns. They may be played as often as the player likes, or left out. */
    private val loose = notes.filter { it.hand != null && it.hand in yours && !it.note.isPrinted }

    /** Recent keys that did not belong here, to notice when the player moved on. */
    private val stray = ArrayDeque<Int>()
    private var nextOther = 0

    /** How many keys there are to play from start to end. */
    val keys get() = steps.sumOf { it.keys.size }

    var time = 0.0
        private set

    /** Keys to press now, for lighting them up. */
    val wanted: Set<Int> get() = steps.getOrNull(step)?.keys.orEmpty() - done

    val isWaiting get() = step < steps.size && time >= steps[step].time - WAIT_AT
    val isFinished get() = step >= steps.size

    init {
        val out = ArrayList<Step>()
        val mine = notes.filter { it.hand != null && it.hand in yours && it.note.isPrinted }
        var i = 0
        while (i < mine.size) {
            var j = i
            while (j < mine.size && mine[j].note.start - mine[i].note.start < TOGETHER) j++
            out += Step(mine[i].note.start, (i until j).map { mine[it].note.pitch }.toSet())
            i = j
        }
        steps = out
    }

    fun seek(second: Double) {
        time = second
        step = steps.indexOfFirst { it.time >= second - 0.01 }.let { if (it < 0) steps.size else it }
        nextOther = others.indexOfFirst { it.note.start >= second - 0.01 }.let { if (it < 0) others.size else it }
        done.clear()
        stray.clear()
    }

    /** The player pressed a key. Returns false when it is not what the song has here. */
    fun press(pitch: Int): Boolean {
        val now = steps.getOrNull(step) ?: return false
        if (pitch in now.keys && pitch !in done) {
            done += pitch
            stray.clear()
            if (done.size == now.keys.size) advance(step + 1)
            return true
        }
        // The first key of the next notes, while one of these was left out.
        val next = steps.getOrNull(step + 1)
        if (next != null && done.isNotEmpty() && pitch in next.keys) {
            advance(step + 1)
            done += pitch
            if (done.size == next.keys.size) advance(step + 1)
            return true
        }
        if (isOrnament(pitch)) return true
        stray.addLast(pitch)
        if (stray.size > MOVED_ON) stray.removeFirst()
        if (stray.size == MOVED_ON) findStray()?.let {
            advance(it)
            stray.clear()
            return true
        }
        return false
    }

    private fun isOrnament(pitch: Int): Boolean {
        val since = steps.getOrNull(step - 1)?.time ?: 0.0
        return loose.any { it.note.start > since - 0.2 && it.note.start < steps[step].time + 0.2 && abs(it.note.pitch - pitch) <= 2 }
    }

    private fun advance(to: Int) {
        val from = steps[step].time
        step = to
        done.clear()
        time = maxOf(time, if (to > 0) steps[to - 1].time else from)
    }

    /** Looks for the last few keys as consecutive notes a little further on, or a little back. */
    private fun findStray(): Int? {
        for (away in 0..LOOK * 2) {
            val at = step + if (away % 2 == 0) away / 2 else -(away + 1) / 2
            var s = at
            val left = HashSet<Int>()
            val fits = at >= 0 && stray.all { p ->
                if (left.isEmpty()) left += steps.getOrNull(s++)?.keys.orEmpty()
                left.remove(p)
            }
            if (fits) {
                if (s <= step) {
                    // Going back to repeat a passage.
                    time = steps[s - 1].time
                    step = s - 1
                }
                return s
            }
        }
        return null
    }

    /**
     * Moves time on by [seconds] of song. Returns the notes of the hand the player leaves to the
     * app, as they come up.
     */
    fun tick(seconds: Double): List<PlayedNote> {
        val limit = steps.getOrNull(step)?.time?.minus(WAIT_AT)
        if (limit == null) time += seconds else if (time < limit) time = minOf(limit, time + seconds)
        val out = ArrayList<PlayedNote>()
        // With both hands starting together, the app waits for the player.
        while (nextOther < others.size && others[nextOther].note.start <= time) out += others[nextOther++]
        return out
    }

    private companion object {
        const val TOGETHER = 0.03

        /** Waits with the fingers just above the keys. */
        const val WAIT_AT = 0.03
        const val MOVED_ON = 3
        const val LOOK = 24
    }
}
