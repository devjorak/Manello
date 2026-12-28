package com.manello.piano

import android.media.midi.MidiDeviceService
import android.media.midi.MidiDeviceStatus
import android.media.midi.MidiReceiver
import android.os.Handler
import android.os.Looper

/** Holds a C major chord with both hands as soon as somebody listens. */
class TestPiano : MidiDeviceService() {
    override fun onGetInputPortReceivers(): Array<MidiReceiver> = emptyArray()

    override fun onDeviceStatusChanged(status: MidiDeviceStatus) {
        if (status.getOutputPortOpenCount(0) == 0) return
        Handler(Looper.getMainLooper()).postDelayed({
            val keys = listOf(48, 64, 67, 72).flatMap { listOf(0x90.toByte(), it.toByte(), 90) }.toByteArray()
            outputPortReceivers[0].send(keys, 0, keys.size)
        }, 1_500)
    }
}
