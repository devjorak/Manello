package com.manello.piano

import android.content.Context
import android.content.pm.PackageManager
import android.media.midi.MidiDevice
import android.media.midi.MidiDeviceInfo
import android.media.midi.MidiManager
import android.media.midi.MidiReceiver
import android.os.Handler
import android.os.Looper
import android.util.Log
import com.manello.core.MidiStream

/** Listens to every piano plugged into the phone. */
class MidiInput(context: Context, private val listener: Listener) {
    interface Listener {
        /** Comes from a thread of the system, the moment the key moves. Velocity 0 is a key coming up. */
        fun onKey(pitch: Int, velocity: Int)
        fun onPedal(down: Boolean)

        /** Comes on the main thread. Null when nothing is connected any more. */
        fun onPiano(name: String?)
    }

    private val main = Handler(Looper.getMainLooper())
    private val manager = if (context.packageManager.hasSystemFeature(PackageManager.FEATURE_MIDI)) context.getSystemService(MidiManager::class.java) else null
    private val open = LinkedHashMap<Int, MidiDevice?>()
    private var started = false

    private val callback = object : MidiManager.DeviceCallback() {
        override fun onDeviceAdded(device: MidiDeviceInfo) = connect(device)

        override fun onDeviceRemoved(device: MidiDeviceInfo) {
            open.remove(device.id)?.let(::close)
            tell()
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
        open.values.forEach { if (it != null) close(it) }
        open.clear()
        tell()
    }

    private fun connect(info: MidiDeviceInfo) {
        // An "output" port is one that the piano sends on.
        if (info.outputPortCount == 0 || info.id in open) return
        open[info.id] = null
        manager?.openDevice(info, { device ->
            if (device == null) {
                Log.w("Manello", "Could not open ${name(info)}")
                open.remove(info.id)
            } else if (!started || info.id !in open) {
                close(device)
            } else {
                open[info.id] = device
                for (port in info.ports) if (port.type == MidiDeviceInfo.PortInfo.TYPE_OUTPUT) {
                    val stream = MidiStream(listener::onKey, listener::onPedal)
                    device.openOutputPort(port.portNumber)?.connect(object : MidiReceiver() {
                        override fun onSend(data: ByteArray, offset: Int, count: Int, timestamp: Long) = stream.receive(data, offset, count)
                    })
                }
            }
            tell()
        }, main)
    }

    private fun close(device: MidiDevice) = try {
        device.close()
    } catch (e: java.io.IOException) {
        Log.w("Manello", "Could not close a piano", e)
    }

    private fun tell() = listener.onPiano(open.values.lastOrNull { it != null }?.let { name(it.info) })

    private fun name(info: MidiDeviceInfo): String = info.properties.getString(MidiDeviceInfo.PROPERTY_NAME)?.trim().takeUnless { it.isNullOrEmpty() } ?: "Piano"
}
