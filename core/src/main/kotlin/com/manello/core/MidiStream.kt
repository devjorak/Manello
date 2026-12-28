package com.manello.core

/** Understands what a connected piano sends, however the cable cuts it into pieces. */
class MidiStream(private val onKey: (pitch: Int, velocity: Int) -> Unit, private val onPedal: (Boolean) -> Unit) {
    private var status = 0
    private var first = -1
    private var inSystemMessage = false

    /** Velocity 0 means that the key came up. */
    fun receive(data: ByteArray, offset: Int, count: Int) {
        for (i in offset until offset + count) {
            val b = data[i].toInt() and 0xFF
            when {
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
                        0x90 -> onKey(first, b)
                        0x80 -> onKey(first, 0)
                        0xB0 -> if (first == 64) onPedal(b >= 64)
                    }
                    first = -1 // The next pair may come without a new status byte.
                }
            }
        }
    }
}
