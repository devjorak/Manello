package com.manello.core

/** The pedals of a piano, with the number that each has in MIDI. */
enum class Pedal(val controller: Int) {
    /** The right one lifts all dampers, so that every string rings on. */
    SUSTAIN(64),

    /** The middle one keeps only those keys ringing that are down at that moment. */
    SOSTENUTO(66),

    /** The left one makes the sound softer and darker. */
    SOFT(67),
}

/** Understands what a connected piano sends, however the cable cuts it into pieces. */
class MidiStream(private val onKey: (pitch: Int, velocity: Int) -> Unit, private val onPedal: (Pedal, depth: Float) -> Unit) {
    private var status = 0
    private var first = -1
    private var inSystemMessage = false
    private val down = BooleanArray(128)

    /** Velocity 0 means that the key came up. Pedals go from 0 to 1, and many pianos send all the steps between. */
    fun receive(data: ByteArray, offset: Int, count: Int) {
        for (i in offset until offset + count) {
            val b = data[i].toInt() and 0xFF
            when {
                // The piano was reset, so nothing is down any more.
                b == 0xFF -> release()
                // Clock ticks and the like may appear anywhere, even inside another message.
                b >= 0xF8 -> Unit
                b >= 0x80 -> {
                    inSystemMessage = b == 0xF0
                    status = if (b >= 0xF0) 0 else b
                    first = -1
                }
                inSystemMessage || status == 0 -> Unit
                status and 0xE0 == 0xC0 -> Unit // Program change and channel pressure carry one byte.
                first < 0 -> first = b
                else -> {
                    when (status and 0xF0) {
                        0x90 -> key(first, b)
                        0x80 -> key(first, 0)
                        0xB0 -> control(first, b)
                    }
                    first = -1 // The next pair may come without a new status byte.
                }
            }
        }
    }

    private fun key(pitch: Int, velocity: Int) {
        down[pitch] = velocity > 0
        onKey(pitch, velocity)
    }

    private fun control(number: Int, value: Int) {
        // 120 to 127 stop every note.
        if (number >= 120) release() else Pedal.entries.firstOrNull { it.controller == number }?.let { onPedal(it, value / 127f) }
    }

    /** Lets go of everything, also when the piano goes away in the middle of a chord. */
    fun release() {
        for (p in down.indices) if (down[p]) key(p, 0)
        for (p in Pedal.entries) onPedal(p, 0f)
    }
}
