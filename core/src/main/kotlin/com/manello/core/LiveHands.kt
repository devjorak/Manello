package com.manello.core

import kotlin.math.abs

/**
 * Hands for free playing on a connected piano. Every key gets the finger a trained pianist would
 * take, judged by what was played just before, because nobody can know what comes next.
 */
class LiveHands(private val size: HandSize) {
    private class Key(val pitch: Int, val from: Double, var to: Double, val velocity: Int, val hand: Hand, val finger: Int)

    private val poser = HandPoser(size)
    private val recent = ArrayList<Key>()
    private val sides = Hand.entries.associateWith { Side(it) }

    /**
     * Finds the finger for a key that just went down. [time] is in seconds and never goes back.
     * Call this and [lift] from one thread. Drawing may go on in another while it thinks.
     */
    fun press(pitch: Int, velocity: Int, time: Double): PlayedNote? {
        lift(pitch, time)
        synchronized(this) { while (recent.size > KEEP) recent.removeAt(0) }
        val first = recent.firstOrNull()?.from ?: time
        // Keys of one chord arrive a few thousandths of a second apart. They are chosen together.
        val old = recent.map { k ->
            val from = if (time - k.from < CHORD) time else k.from
            Triple(k, Note(k.pitch, from - first, maxOf(minOf(k.to, time + HOLD), from + 0.05) - first, k.velocity, writtenFor = k.hand), time - k.from >= CHORD)
        }
        val new = Note(pitch, time - first, time - first + HOLD, velocity)
        val all = (old.map { it.second } + new).sortedWith(noteOrder)
        val fixed = IntArray(all.size) { i -> old.firstOrNull { it.second === all[i] && it.third }?.first?.finger ?: 0 }
        val song = Song("", all, emptyList(), MidiReader.measures(1.0, emptyList(), emptyList()), TempoMap(emptyList()))
        fun solve(decided: IntArray?) = FingeringSolver(song, size, decided = decided).solve().notes
        var found = solve(fixed)
        if (found.any { it.note === new && it.hand == null }) found = solve(null)
        synchronized(this) { for (n in found) {
            val hand = n.hand ?: continue
            if (n.note === new) {
                recent += Key(pitch, time, Double.MAX_VALUE, velocity, hand, n.finger)
            } else {
                // A new key can change the best grip for a chord that is still being pressed.
                val o = old.firstOrNull { it.second === n.note && !it.third }?.first ?: continue
                val i = recent.indexOf(o)
                if (i >= 0 && (o.finger != n.finger || o.hand != hand)) recent[i] = Key(o.pitch, o.from, o.to, o.velocity, hand, n.finger)
            }
        } }
        val mine = recent.lastOrNull()?.takeIf { it.pitch == pitch && it.from == time } ?: return null
        return PlayedNote(new, mine.hand, mine.finger, Double.MAX_VALUE)
    }

    @Synchronized
    fun lift(pitch: Int, time: Double) {
        for (k in recent) if (k.pitch == pitch && k.to > time) k.to = time
    }

    /** Keys that are down, with the hand and finger that hold them. */
    @Synchronized
    fun held(): List<PlayedNote> = recent.filter { it.to == Double.MAX_VALUE }.map { PlayedNote(Note(it.pitch, it.from, it.from + 1, it.velocity), it.hand, it.finger, it.to) }

    @Synchronized
    fun poses(time: Double): List<HandPose> {
        val step = if (last.isNaN()) 0.0 else (time - last).coerceIn(0.0, 0.1)
        last = time
        return passing.poses(time, step, sides.getValue(Hand.LEFT), sides.getValue(Hand.RIGHT))
    }

    private val passing = LivePassing()
    private var last = Double.NaN

    /** Follows the keys with the weight of a real arm instead of jumping. */
    internal inner class Side(private val hand: Hand) {
        private val direction = if (hand == Hand.RIGHT) 1.0 else -1.0
        private val elbow = direction * Keyboard.x(62) + 170.0
        private var last = Double.NaN
        private val place = DoubleArray(5)
        private val speed = DoubleArray(5)
        private val tips = DoubleArray(15)
        private val busy = DoubleArray(5)

        private var down = emptyList<Key>()
        private var keys = emptyList<HandPoser.Key>()
        private var step = -1.0
        private var palm = HandPoser.Palm(0.0, 0.0, 0.0, 0.0, 0.0)

        /** Where the hand is, and how fast it goes along the keys. */
        val x get() = palm.x
        val y get() = palm.y
        val pace get() = abs(speed[0])

        fun canShift(shift: Shift): Boolean {
            if (down.isEmpty()) return true
            val moved = palm.moved(shift)
            val spots = DoubleArray(15)
            return keys.all { k ->
                spots[k.finger * 3] = k.x
                spots[k.finger * 3 + 1] = poser.touchY(moved, k)
                spots[k.finger * 3 + 2] = k.height
                poser.restrain(k.finger, moved, spots, true) < 1.0
            }
        }

        /** Brings the arm to where it is at [time]. */
        fun move(time: Double) {
            val mine = recent.filter { it.hand == hand }
            down = mine.filter { it.to > time }
            val focus = down.ifEmpty { mine.filter { it.from >= mine.maxOf { k -> k.from } - 0.05 } }.groupBy { it.finger - 1 }.toSortedMap()
            val deep = Landing.deep(focus.keys.toList(), focus.values.map { k -> k.any { Keyboard.isBlack(it.pitch) } })
            keys = focus.map { (f, k) -> Landing.key(f, direction * k.map { Keyboard.x(it.pitch) }.average(), k.any { Keyboard.isBlack(it.pitch) }, deep) }
            val guess = if (keys.isEmpty()) direction * Keyboard.x(if (hand == Hand.RIGHT) 67 else 53) else keys.map { it.x - poser.restX(it.finger, HandPoser.Palm(0.0, 0.0, 0.0, 0.0, 0.0)) }.average()
            val yaw = Landing.yaw(guess, elbow)
            val goal = if (keys.isEmpty()) HandPoser.Palm(guess, Landing.HOME, HandPoser.HEIGHT, yaw, 0.0) else poser.settle(
                HandPoser.Palm(guess, Landing.palmY(keys.map { it.finger }, keys.map { it.height > Landing.DOWN }, poser), HandPoser.HEIGHT, yaw, Landing.roll(keys.map { it.finger })),
                keys,
            )
            val target = doubleArrayOf(goal.x, goal.y, goal.roll, goal.height, goal.yaw - Landing.yaw(goal.x, elbow))
            step = if (last.isNaN()) -1.0 else (time - last).coerceIn(0.0, 0.1)
            last = time
            for (i in place.indices) {
                if (step < 0) {
                    place[i] = target[i]
                    continue
                }
                // A critically damped spring, solved exactly so that slow frames stay stable.
                val off = place[i] - target[i]
                val pull = speed[i] + STIFF * off
                val fade = Math.exp(-STIFF * step)
                place[i] = target[i] + (off + pull * step) * fade
                speed[i] = (speed[i] - STIFF * pull * step) * fade
            }
            val chord = mine.groupBy { Math.round(it.from / CHORD) }.values
            val sunk = chord.maxOfOrNull { k -> ArmWeight.sink(time - k.minOf { it.from }, ArmWeight.force(k.maxOf { it.velocity }, k.size)) } ?: 0.0
            palm = HandPoser.Palm(place[0], place[1] + sunk * ArmWeight.FORWARD, place[3] + minOf(20.0, abs(speed[0]) * 0.012) - sunk, Landing.yaw(place[0], elbow) + place[4], place[2])
        }

        fun pose(shift: Shift): HandPose {
            val palm = palm.moved(shift)
            val pressed = BooleanArray(5)
            val quick = if (step < 0) 1.0 else 1 - Math.exp(-step * 45)
            for (f in 0..4) {
                val key = keys.firstOrNull { it.finger == f }?.takeIf { down.isNotEmpty() }
                pressed[f] = key != null
                val x: Double
                val y: Double
                val z: Double
                if (key != null) {
                    x = Landing.x(f, key.x, key.height > Landing.DOWN, palm, poser)
                    y = poser.touchY(palm, key)
                    z = key.height
                } else {
                    x = palm.x + poser.restX(f, palm)
                    y = palm.y + poser.restY(f, palm)
                    z = Landing.hover(y)
                }
                busy[f] += ((if (key != null) 1.0 else 0.0) - busy[f]) * quick
                // A key goes down at once. Everything else takes a moment.
                val part = if (key != null) maxOf(quick, 0.6) else quick
                for ((k, v) in doubleArrayOf(x, y, z).withIndex()) tips[f * 3 + k] += (v - tips[f * 3 + k]) * part
            }
            val shown = tips.copyOf()
            Landing.relax(poser, palm, shown, pressed, busy)
            return HandPose(poser, hand, palm, shown, pressed)
        }
    }

    private companion object {
        const val CHORD = 0.045
        const val KEEP = 14
        const val HOLD = 0.4
        const val STIFF = 22.0
    }
}
