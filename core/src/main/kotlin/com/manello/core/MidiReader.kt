package com.manello.core

import java.io.ByteArrayOutputStream

/** Reads standard MIDI files (formats 0, 1 and 2). */
object MidiReader {
    fun looksLikeMidi(bytes: ByteArray) = tag(bytes, 0) == "MThd" || (tag(bytes, 0) == "RIFF" && tag(bytes, 8) == "RMID")

    private fun tag(b: ByteArray, at: Int) = if (b.size >= at + 4) String(b, at, 4, Charsets.ISO_8859_1) else ""

    private class RawNote(val pitch: Int, val velocity: Int, val start: Long, var end: Long, val source: Int, val level: Double)

    private class Voice(val name: String, val channel: Int, var program: Int, var count: Int = 0)

    fun read(bytes: ByteArray, fallbackTitle: String): Song {
        if (!looksLikeMidi(bytes)) throw SongFormatException("This is not a MIDI file.")
        val headerAt = if (tag(bytes, 0) == "RIFF") indexOf(bytes, "MThd") else 0
        if (headerAt < 0 || bytes.size < headerAt + 14) throw SongFormatException("This MIDI file is damaged.")

        val header = Cursor(bytes, headerAt + 4, bytes.size)
        val headerLength = header.int32()
        header.int16()
        header.int16()
        val division = header.int16()

        val raw = ArrayList<RawNote>()
        val voices = ArrayList<Voice>()
        val tempos = ArrayList<Pair<Long, Double>>()
        val meters = ArrayList<Triple<Long, Int, Int>>()
        val keys = ArrayList<Pair<Long, Int>>()
        val feet = ArrayList<Triple<Long, Int, Boolean>>()

        var at = headerAt + 8 + headerLength
        while (at + 8 <= bytes.size) {
            val chunk = Cursor(bytes, at + 4, bytes.size)
            val length = chunk.int32()
            if (length < 0) break
            // Some exporters write a wrong length for the last track. Read what is there.
            val end = minOf(bytes.size.toLong(), at + 8L + length).toInt()
            if (tag(bytes, at) == "MTrk") {
                readTrack(Cursor(bytes, at + 8, end), raw, voices, tempos, meters, keys, feet)
            }
            at = end
        }
        if (raw.isEmpty()) throw SongFormatException("This MIDI file has no notes in it.")

        val smpte = division and 0x8000 != 0
        val ticksPerBeat: Double
        val tempo: TempoMap
        if (smpte) {
            val fps = when (val f = 256 - (division shr 8 and 0xFF)) {
                29 -> 29.97
                else -> f.toDouble()
            }
            // Clock time does not depend on tempo, so call half a second one beat.
            ticksPerBeat = fps * (division and 0xFF) / 2
            tempo = TempoMap(emptyList())
        } else {
            ticksPerBeat = division.toDouble()
            tempo = TempoMap(tempos.sortedBy { it.first }.map { it.first / ticksPerBeat to it.second })
        }
        if (ticksPerBeat <= 0) throw SongFormatException("This MIDI file is damaged.")

        // Volume and expression fade a part in and out. They count as how hard the keys are struck.
        val loudest = raw.maxOf { it.level }
        val notes = raw.map {
            val velocity = if (loudest > 0) Math.round(it.velocity * it.level / loudest).toInt().coerceAtLeast(1) else it.velocity
            val beat = it.start / ticksPerBeat
            val endBeat = maxOf(it.end / ticksPerBeat, beat + 1.0 / 32)
            Note(it.pitch, tempo.toSeconds(beat), tempo.toSeconds(endBeat), velocity, it.source, beat, endBeat - beat)
        }.sortedWith(noteOrder)

        val tracks = voices.mapIndexed { i, v ->
            Track(i, v.name.ifBlank { "Part ${i + 1}" }, v.program, v.channel == 9, v.count)
        }
        val measures = measures(
            notes.maxOf { it.beat + it.beats },
            meters.sortedBy { it.first }.map { Triple(it.first / ticksPerBeat, it.second, it.third) },
            keys.sortedBy { it.first }.map { it.first / ticksPerBeat to it.second },
        )
        return Song(fallbackTitle, withWrittenHands(notes, tracks), tracks, measures, tempo, pedals = pedals(feet, notes.maxOf { it.end }) { tempo.toSeconds(it / ticksPerBeat) })
    }

    /** When the pedal is down. Files with one channel for each hand often press it in only one of them. */
    private fun pedals(feet: List<Triple<Long, Int, Boolean>>, end: Double, seconds: (Long) -> Double): List<ClosedFloatingPointRange<Double>> {
        val out = ArrayList<ClosedFloatingPointRange<Double>>()
        val down = HashSet<Int>()
        var since = 0.0
        for ((tick, channel, isDown) in feet.sortedBy { it.first }) {
            val was = down.isNotEmpty()
            if (isDown) down += channel else down -= channel
            if (!was && down.isNotEmpty()) since = seconds(tick)
            if (was && down.isEmpty() && seconds(tick) > since) out += since..seconds(tick)
        }
        if (down.isNotEmpty() && end > since) out += since..end
        return out
    }

    private fun indexOf(b: ByteArray, what: String): Int {
        for (i in 0..minOf(b.size - 4, 4096)) if (tag(b, i) == what) return i
        return -1
    }

    private fun readTrack(
        c: Cursor,
        raw: MutableList<RawNote>,
        voices: MutableList<Voice>,
        tempos: MutableList<Pair<Long, Double>>,
        meters: MutableList<Triple<Long, Int, Int>>,
        keys: MutableList<Pair<Long, Int>>,
        feet: MutableList<Triple<Long, Int, Boolean>>,
    ) {
        var tick = 0L
        var status = 0
        var name = ""
        val programs = IntArray(16)
        val volume = IntArray(16) { 100 }
        val expression = IntArray(16) { 127 }
        val voiceOf = arrayOfNulls<Int>(16)
        val open = HashMap<Int, ArrayDeque<RawNote>>()

        fun close(channel: Int, pitch: Int) {
            val n = open[channel * 128 + pitch]?.removeFirstOrNull() ?: return
            n.end = tick
            raw += n
            voices[n.source].count++
        }

        while (c.hasMore()) {
            tick += c.varInt()
            if (!c.hasMore()) break
            val first = c.peek()
            if (first >= 0x80) {
                status = first
                c.byte()
            }
            when {
                status == 0xFF -> {
                    val type = c.byte()
                    val data = c.bytes(c.varInt().toInt())
                    when {
                        type == 0x2F -> break
                        type == 0x03 && name.isEmpty() -> name = String(data, Charsets.UTF_8).trim()
                        type == 0x51 && data.size >= 3 ->
                            tempos += tick to (data.u(0) * 65536 + data.u(1) * 256 + data.u(2)) / 1e6
                        type == 0x58 && data.size >= 2 && data.u(0) > 0 && data.u(1) <= 6 ->
                            meters += Triple(tick, data.u(0), 1 shl data.u(1))
                        type == 0x59 && data.isNotEmpty() -> keys += tick to data[0].toInt().coerceIn(-7, 7)
                    }
                    status = 0
                }
                status == 0xF0 || status == 0xF7 -> {
                    c.bytes(c.varInt().toInt())
                    status = 0
                }
                status < 0x80 -> c.byte()
                else -> {
                    val channel = status and 0x0F
                    val kind = status and 0xF0
                    val a = c.byte() and 0x7F
                    val b = if (kind == 0xC0 || kind == 0xD0) 0 else c.byte() and 0x7F
                    when {
                        kind == 0xC0 -> {
                            programs[channel] = a
                            voiceOf[channel]?.let { if (voices[it].count == 0) voices[it].program = a }
                        }
                        kind == 0x90 && b > 0 -> {
                            val v = voiceOf[channel] ?: voices.size.also {
                                voices += Voice(name, channel, programs[channel])
                                voiceOf[channel] = it
                            }
                            open.getOrPut(channel * 128 + a) { ArrayDeque() }.addLast(RawNote(a, b, tick, tick, v, volume[channel] * expression[channel] / (127.0 * 127)))
                        }
                        kind == 0xB0 && a == 7 -> volume[channel] = b
                        kind == 0xB0 && a == 11 -> expression[channel] = b
                        kind == 0xB0 && a == 64 -> feet += Triple(tick, channel, b >= 64)
                        kind == 0x80 || kind == 0x90 -> close(channel, a)
                    }
                }
            }
        }
        // Notes the file never switched off end with the track.
        for ((key, queue) in open) while (queue.isNotEmpty()) close(key / 128, key % 128)
    }

    private fun ByteArray.u(i: Int) = this[i].toInt() and 0xFF

    /** Uses track names, or a two-track piano layout, to learn which hand the file means. */
    private fun withWrittenHands(notes: List<Note>, tracks: List<Track>): List<Note> {
        val left = Regex("""\b(left|lh|l\.h\.?|bass|gauche|links|izquierda|sinistra)\b""", RegexOption.IGNORE_CASE)
        val right = Regex("""\b(right|rh|r\.h\.?|treble|droite|rechts|derecha|destra)\b""", RegexOption.IGNORE_CASE)
        val hands = HashMap<Int, Hand>()
        val piano = tracks.filter { it.isPiano && it.noteCount > 0 }
        for (t in piano) when {
            left.containsMatchIn(t.name) -> hands[t.index] = Hand.LEFT
            right.containsMatchIn(t.name) -> hands[t.index] = Hand.RIGHT
        }
        if (hands.isEmpty() && piano.size == 2) {
            val average = piano.associate { t -> t.index to notes.filter { it.track == t.index }.map { it.pitch }.average() }
            val (a, b) = piano.map { it.index }
            if (Math.abs(average.getValue(a) - average.getValue(b)) > 5) {
                val aIsHigher = average.getValue(a) > average.getValue(b)
                hands[a] = if (aIsHigher) Hand.RIGHT else Hand.LEFT
                hands[b] = if (aIsHigher) Hand.LEFT else Hand.RIGHT
            }
        }
        return if (hands.isEmpty()) notes else notes.map { it.copy(writtenFor = hands[it.track]) }
    }

    internal fun measures(
        totalBeats: Double,
        meters: List<Triple<Double, Int, Int>>,
        keys: List<Pair<Double, Int>>,
    ): List<Measure> {
        val out = ArrayList<Measure>()
        var beat = 0.0
        while (beat < totalBeats - 1e-6 && out.size < 20_000) {
            val meter = meters.lastOrNull { it.first <= beat + 1e-6 } ?: Triple(0.0, 4, 4)
            val beats = meter.second * 4.0 / meter.third
            out += Measure(beat, beats, meter.second, meter.third, keys.lastOrNull { it.first <= beat + 1e-6 }?.second ?: 0)
            beat += beats
        }
        return out
    }

    private class Cursor(private val b: ByteArray, private var at: Int, private val end: Int) {
        fun hasMore() = at < end
        fun peek() = b[at].toInt() and 0xFF
        fun byte(): Int = if (at < end) b[at++].toInt() and 0xFF else 0
        fun int16() = byte() * 256 + byte()
        fun int32() = int16() * 65536 + int16()

        fun varInt(): Long {
            var v = 0L
            repeat(4) {
                val x = byte()
                v = v * 128 + (x and 0x7F)
                if (x < 0x80) return v
            }
            return v
        }

        fun bytes(n: Int): ByteArray {
            val out = ByteArrayOutputStream()
            var left = n
            while (left-- > 0 && at < end) out.write(byte())
            return out.toByteArray()
        }
    }
}
