package com.manello.piano

import android.content.Context
import android.content.pm.PackageManager
import android.media.midi.MidiDevice
import android.media.midi.MidiDeviceInfo
import android.media.midi.MidiInputPort
import android.media.midi.MidiManager
import android.media.midi.MidiReceiver
import android.os.Handler
import android.os.Looper
import android.util.Log
import com.manello.core.MidiStream
import com.manello.core.Pedal
import java.io.IOException

/** Listens to every piano that is plugged into the phone or connected by Bluetooth, and can play on them. */
class MidiPianos(context: Context, private val listener: Listener) {
    interface Listener {
        /** Comes from a thread of the system, the moment the key moves. Velocity 0 is a key coming up. */
        fun onKey(pitch: Int, velocity: Int)
        fun onPedal(pedal: Pedal, depth: Float)

        /** Comes on the main thread. Null when nothing is connected any more. */
        fun onPiano(name: String?)

        /** Comes on the main thread when a piano goes away. */
        fun onGone(info: MidiDeviceInfo)
    }

    private val main = Handler(Looper.getMainLooper())
    private val manager = if (context.packageManager.hasSystemFeature(PackageManager.FEATURE_MIDI)) context.getSystemService(MidiManager::class.java) else null
    private class Open(val device: MidiDevice, val streams: List<MidiStream>, val input: MidiInputPort?)

    private val open = LinkedHashMap<Int, Open?>()
    private var started = false

    /** The ways to every piano that can play by itself. The sound thread reads this. */
    @Volatile private var inputs = emptyList<MidiInputPort>()

    private val callback = object : MidiManager.DeviceCallback() {
        override fun onDeviceAdded(device: MidiDeviceInfo) = connect(device)

        override fun onDeviceRemoved(device: MidiDeviceInfo) {
            open.remove(device.id)?.let(::close)
            tell()
            listener.onGone(device)
        }
    }

    @Suppress("DEPRECATION") // The replacement needs Android 13.
    fun start() {
        val m = manager ?: return
        if (started) return
        started = true
        m.registerDeviceCallback(callback, main)
        for (d in m.devices) connect(d)
    }

    fun stop() {
        if (!started) return
        started = false
        manager?.unregisterDeviceCallback(callback)
        open.values.forEach { it?.let(::close) }
        open.clear()
        tell()
    }

    /** Listens to [info] if that is not done already. */
    fun connect(info: MidiDeviceInfo) {
        // An "output" port is one that the piano sends on.
        if (!started || info.outputPortCount == 0 || info.id in open) return
        open[info.id] = null
        try {
            manager?.openDevice(info, { opened(info, it) }, main)
        } catch (gone: RuntimeException) {
            // Pulled out in the same moment. The phone still told us about it, but it is no longer there.
            Log.w("Manello", "${name(info)} is gone already", gone)
            open.remove(info.id)
        }
    }

    private fun opened(info: MidiDeviceInfo, device: MidiDevice?) {
        if (device == null) {
            Log.w("Manello", "Could not open ${name(info)}")
            open.remove(info.id)
        } else if (!started || info.id !in open) {
            shut(device)
        } else {
            val streams = info.ports.filter { it.type == MidiDeviceInfo.PortInfo.TYPE_OUTPUT }.mapNotNull { port ->
                val stream = MidiStream(listener::onKey, listener::onPedal)
                val from = device.openOutputPort(port.portNumber) ?: return@mapNotNull null
                from.connect(object : MidiReceiver() {
                    override fun onSend(data: ByteArray, offset: Int, count: Int, timestamp: Long) = stream.receive(data, offset, count)
                })
                stream
            }
            // Another app may use the way to the piano already. Listening still works then.
            open[info.id] = Open(device, streams, if (info.inputPortCount > 0) device.openInputPort(0) else null)
        }
        tell()
    }

    /** Whether a connected piano can play by itself. */
    val canPlay get() = inputs.isNotEmpty()

    /** Presses a key of every connected piano, or lets go of it with velocity 0. */
    fun send(pitch: Int, velocity: Int) = send(byteArrayOf((if (velocity > 0) 0x90 else 0x80).toByte(), pitch.toByte(), velocity.coerceIn(0, 127).toByte()))

    /** Presses or lifts the right pedal of every connected piano. */
    fun tread(isDown: Boolean) = send(byteArrayOf(0xB0.toByte(), Pedal.SUSTAIN.controller.toByte(), if (isDown) 127 else 0))

    private fun send(message: ByteArray) {
        for (input in inputs) try {
            input.send(message, 0, message.size)
        } catch (e: IOException) {
            Log.w("Manello", "Could not play on the piano", e)
        }
    }

    private fun close(piano: Open) {
        // A piano that goes away in the middle of a chord never says that its keys came up.
        piano.streams.forEach { it.release() }
        try {
            piano.input?.close()
        } catch (e: IOException) {
            Log.w("Manello", "Could not close the way to a piano", e)
        }
        shut(piano.device)
    }

    private fun shut(device: MidiDevice) = try {
        device.close()
    } catch (e: IOException) {
        Log.w("Manello", "Could not close a piano", e)
    }

    private fun tell() {
        inputs = open.values.mapNotNull { it?.input }
        listener.onPiano(open.values.lastOrNull { it != null }?.let { name(it.device.info) })
    }

    private fun name(info: MidiDeviceInfo): String = info.properties.getString(MidiDeviceInfo.PROPERTY_NAME)?.trim().takeUnless { it.isNullOrEmpty() } ?: "Piano"
}
