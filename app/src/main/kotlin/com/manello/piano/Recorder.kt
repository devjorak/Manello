package com.manello.piano

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.manello.core.Engraver
import com.manello.core.KeyPress
import com.manello.core.Meter
import com.manello.core.MusicXmlWriter
import com.manello.core.Score
import com.manello.core.Transcriber
import com.manello.piano.ui.Trail
import com.manello.piano.ui.Writing
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Listens to the keys and keeps their sheet music up to date. */
class Recorder(
    private val audio: AudioEngine, scope: CoroutineScope, private val clock: () -> Double,
    private val onSave: (String) -> Unit, private val onShare: (String) -> Unit,
) : Writing {
    /** [began] is when the first note was played. */
    class Sheet(val written: Transcriber.Written, val score: Score, val began: Double)

    private val keys = ArrayList<Trail>()
    private val feet = ArrayList<Pair<Double, Boolean>>()
    private val changes = Channel<Unit>(Channel.CONFLATED)

    override var isOn by mutableStateOf(false)
        private set
    override var sheet by mutableStateOf(blank())
        private set
    override var meter by mutableStateOf(Meter.FOUR)
        private set

    /** Beats a minute of the metronome, and whether it clicks. */
    override var bpm by mutableStateOf(80)
        private set
    override var isClicking by mutableStateOf(false)
        private set
    private var scale = 1.0

    override val hasNotes get() = sheet.written.notes.isNotEmpty()

    init {
        // One at a time, and only for the latest keys. Long pieces take a moment.
        scope.launch {
            for (change in changes) {
                val now = clock()
                val played = keys.map { KeyPress(it.pitch, it.from, it.to ?: now, it.velocity, it.hand, it.finger) }
                val steady = if (isClicking) 60.0 / bpm else null
                val (m, s) = meter to scale
                val pedals = pedals(now)
                val fresh = withContext(Dispatchers.Default) { engrave("", played, pedals, m, steady, s) }
                if (keys.isNotEmpty() || played.isEmpty()) sheet = fresh
            }
        }
    }

    private fun engrave(title: String, played: List<KeyPress>, pedals: List<ClosedFloatingPointRange<Double>>, meter: Meter, steady: Double?, scale: Double): Sheet {
        val w = Transcriber.write(title, played, meter, steady, scale, pedals)
        return Sheet(w, Engraver.engrave(w.song, w.notes), played.minOfOrNull { it.from } ?: 0.0)
    }

    private fun blank() = engrave("", emptyList(), emptyList(), Meter.FOUR, null, 1.0)

    private fun update() {
        changes.trySend(Unit)
    }

    override fun start() {
        isOn = true
        applyMetronome()
    }

    /** Stops listening and forgets everything. */
    override fun stop() {
        isOn = false
        clear()
        applyMetronome()
    }

    override fun clear() {
        keys.clear()
        feet.clear()
        sheet = blank()
        scale = 1.0
        update()
    }

    fun add(key: Trail) {
        if (!isOn) return
        keys += key
        update()
    }

    /** The right pedal went down or came up at [time] on the same clock as the keys. */
    fun pedal(isDown: Boolean, time: Double) {
        if (feet.lastOrNull()?.second ?: false == isDown) return
        // It may be down already when writing begins.
        if (!isOn) feet.clear()
        feet += time to isDown
        if (isOn && keys.isNotEmpty()) update()
    }

    private fun pedals(now: Double) = feet.mapIndexedNotNull { i, (at, isDown) -> if (isDown) at..maxOf(at, feet.getOrNull(i + 1)?.first ?: now) else null }

    fun lifted() {
        if (isOn) update()
    }

    /** Takes back the last key, or the whole chord if several went down together. */
    override fun undo() {
        val last = keys.lastOrNull() ?: return
        while (keys.isNotEmpty() && last.from - keys.last().from < 0.06) keys.removeAt(keys.size - 1)
        if (keys.isEmpty()) sheet = blank()
        update()
    }

    override fun changeMeter(value: Meter) {
        meter = value
        applyMetronome()
        update()
    }

    /** Writes everything with notes twice as long, or half as long. */
    override fun stretch(factor: Double) {
        scale = (scale * factor).coerceIn(0.25, 4.0)
        update()
    }

    override fun changeBpm(value: Int) {
        bpm = value.coerceIn(30, 220)
        applyMetronome()
        update()
    }

    override fun click(on: Boolean) {
        isClicking = on
        applyMetronome()
        update()
    }

    override fun save(title: String) = onSave(title)
    override fun share(title: String) = onShare(title)

    private fun applyMetronome() {
        audio.player?.metronome = if (isOn && isClicking) 60.0 / bpm * (if (meter == Meter.SIX) 0.5 else 1.0) to meter.top else null
    }

    /** The finished piece as a MusicXML file. */
    suspend fun file(title: String): ByteArray {
        val now = clock()
        val played = keys.map { KeyPress(it.pitch, it.from, it.to ?: now, it.velocity, it.hand, it.finger) }
        val pedals = pedals(now)
        return withContext(Dispatchers.Default) {
            val w = Transcriber.write(title, played, meter, if (isClicking) 60.0 / bpm else null, scale, pedals)
            MusicXmlWriter.write(w.song, w.notes, w.beat)
        }
    }
}
