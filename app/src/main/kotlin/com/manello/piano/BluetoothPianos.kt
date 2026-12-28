package com.manello.piano

import android.Manifest
import android.annotation.SuppressLint
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothManager
import android.bluetooth.le.ScanCallback
import android.bluetooth.le.ScanFilter
import android.bluetooth.le.ScanResult
import android.bluetooth.le.ScanSettings
import android.content.Context
import android.content.pm.PackageManager
import android.media.midi.MidiDevice
import android.media.midi.MidiDeviceInfo
import android.media.midi.MidiManager
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.ParcelUuid
import android.util.Log
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.manello.piano.ui.NearPiano
import java.io.IOException

/**
 * Finds pianos that send MIDI over Bluetooth, and keeps the connection. The keys then arrive through [MidiPianos] like
 * those of any other piano, which [onOpen] tells about it.
 *
 * Pianos that were connected once are found again by themselves.
 */
@SuppressLint("MissingPermission") // [isAllowed] is checked before every use.
class BluetoothPianos(private val context: Context, private val library: Library, private val onOpen: (MidiDeviceInfo) -> Unit) {
    private val main = Handler(Looper.getMainLooper())

    /** Never cleared, because a piano that answers after the app was left still has to be closed. */
    private val answers = Handler(Looper.getMainLooper())
    private val has = context.packageManager.hasSystemFeature(PackageManager.FEATURE_MIDI) && context.packageManager.hasSystemFeature(PackageManager.FEATURE_BLUETOOTH_LE)
    private val adapter = if (has) context.getSystemService(BluetoothManager::class.java)?.adapter else null
    private val midi = if (has) context.getSystemService(MidiManager::class.java) else null
    private val links = HashMap<String, MidiDevice>()
    private val waiting = HashSet<String>()
    private var isVisible = false

    val isThere get() = adapter != null && midi != null
    val isOn get() = adapter?.isEnabled == true

    var found by mutableStateOf<List<NearPiano>>(emptyList())
        private set
    var isSearching by mutableStateOf(false)
        private set

    /** What the system has to ask the user before Bluetooth can be used. */
    val permissions: Array<String> =
        if (Build.VERSION.SDK_INT >= 31) arrayOf(Manifest.permission.BLUETOOTH_SCAN, Manifest.permission.BLUETOOTH_CONNECT) else arrayOf(Manifest.permission.ACCESS_FINE_LOCATION)
    val isAllowed get() = permissions.all { context.checkSelfPermission(it) == PackageManager.PERMISSION_GRANTED }

    private val scanner = object : ScanCallback() {
        override fun onScanResult(type: Int, result: ScanResult) {
            val address = result.device.address
            if (found.none { it.address == address }) found += NearPiano(address, result.scanRecord?.deviceName ?: result.device.name ?: "Piano", stateOf(address))
        }

        override fun onScanFailed(error: Int) {
            Log.w("Manello", "Could not search for pianos: $error")
            isSearching = false
        }
    }

    private val giveUp = Runnable { stopSearch() }

    fun search() {
        if (!isThere || !isOn || !isAllowed) return
        stopSearch()
        // Connected pianos fall silent, so a search does not find them again.
        found = found.filter { it.address in links }
        val filter = ScanFilter.Builder().setServiceUuid(ParcelUuid.fromString(MIDI_SERVICE)).build()
        val scan = adapter?.bluetoothLeScanner ?: return
        scan.startScan(listOf(filter), ScanSettings.Builder().setScanMode(ScanSettings.SCAN_MODE_LOW_LATENCY).build(), scanner)
        isSearching = true
        main.postDelayed(giveUp, SEARCH)
    }

    fun stopSearch() {
        main.removeCallbacks(giveUp)
        if (isSearching && isOn && isAllowed) adapter?.bluetoothLeScanner?.stopScan(scanner)
        isSearching = false
    }

    fun connect(address: String) {
        stopSearch()
        open(address, isWished = true)
    }

    fun disconnect(address: String) {
        library.bluetoothPianos -= address
        links.remove(address)?.let(::close)
        show(address)
    }

    /** Looks for the pianos of last time. */
    fun onVisible() {
        isVisible = true
        if (isThere && isOn && isAllowed) for (address in library.bluetoothPianos) open(address, isWished = false)
    }

    fun onHidden() {
        isVisible = false
        stopSearch()
        main.removeCallbacksAndMessages(null)
        links.values.forEach(::close)
        links.clear()
        waiting.clear()
        found = emptyList()
    }

    /** A piano was switched off or went out of reach. It may come back. */
    fun onGone(info: MidiDeviceInfo) {
        val address = links.entries.firstOrNull { it.value.info.id == info.id }?.key ?: return
        links.remove(address)?.let(::close)
        show(address)
        if (address in library.bluetoothPianos) again(address, 1)
    }

    private fun again(address: String, turn: Int) {
        if (turn <= TRIES) main.postDelayed({ if (isVisible && address !in links && address in library.bluetoothPianos) open(address, false, turn) }, 4000L * turn)
    }

    private fun open(address: String, isWished: Boolean, turn: Int = 0) {
        if (!isOn || !isAllowed || address in links) return
        val device: BluetoothDevice = adapter?.getRemoteDevice(address) ?: return
        if (!waiting.add(address)) return
        show(address)
        midi?.openBluetoothDevice(device, { opened ->
            val isExpected = waiting.remove(address)
            when {
                opened == null -> {
                    Log.w("Manello", "Could not connect to a Bluetooth piano")
                    if (isWished) fail(address) else {
                        show(address)
                        again(address, turn + 1)
                    }
                }
                // The app was left, or the user changed their mind.
                !isVisible || !isExpected -> close(opened)
                else -> {
                    links[address] = opened
                    library.bluetoothPianos += address
                    if (found.none { it.address == address }) found += NearPiano(address, opened.info.properties.getString(MidiDeviceInfo.PROPERTY_NAME) ?: "Piano", NearPiano.State.CONNECTED)
                    show(address)
                    onOpen(opened.info)
                }
            }
        }, answers)
    }

    private fun stateOf(address: String) = if (address in links) NearPiano.State.CONNECTED else if (address in waiting) NearPiano.State.CONNECTING else NearPiano.State.NEAR

    private fun show(address: String) {
        found = found.map { if (it.address == address) NearPiano(address, it.name, stateOf(address)) else it }
    }

    private fun fail(address: String) {
        found = found.map { if (it.address == address) NearPiano(address, it.name, NearPiano.State.FAILED) else it }
    }

    private fun close(device: MidiDevice) = try {
        device.close()
    } catch (e: IOException) {
        Log.w("Manello", "Could not close a Bluetooth piano", e)
    }

    private companion object {
        /** What every piano with MIDI over Bluetooth says about itself. */
        const val MIDI_SERVICE = "03B80E5A-EDE8-4B33-A751-6CE34EC4C700"
        const val SEARCH = 25_000L
        const val TRIES = 5
    }
}
