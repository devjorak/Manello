package com.manello.core

import java.io.ByteArrayInputStream
import java.io.StringReader
import java.util.zip.ZipInputStream
import javax.xml.parsers.DocumentBuilderFactory
import org.w3c.dom.Element
import org.xml.sax.InputSource
import kotlin.math.abs

/**
 * Reads sheet music saved as MusicXML, plain (.musicxml, .xml) or compressed (.mxl).
 * Repeats and first/second endings are written out, so the song plays as printed.
 */
object MusicXmlReader {
    private const val MAX_UNPACKED = 40_000_000

    fun looksLikeMusicXml(bytes: ByteArray): Boolean {
        if (isZip(bytes)) return true
        val head = decode(bytes.copyOf(minOf(bytes.size, 2000)))
        return "<score-partwise" in head || "<score-timewise" in head
    }

    private fun isZip(b: ByteArray) = b.size > 4 && b[0] == 'P'.code.toByte() && b[1] == 'K'.code.toByte()

    private fun decode(b: ByteArray): String {
        val utf16 = b.size > 2 && (b[0].toInt() and 0xFF).let { it == 0xFE || it == 0xFF }
        return String(b, if (utf16) Charsets.UTF_16 else Charsets.UTF_8)
    }

    fun read(bytes: ByteArray, fallbackTitle: String, play: ((Song) -> Song)? = null): Song {
        val xml = if (isZip(bytes)) unzip(bytes) else bytes
        val root = try {
            val factory = DocumentBuilderFactory.newInstance()
            factory.isNamespaceAware = false
            factory.isExpandEntityReferences = false
            val builder = factory.newDocumentBuilder()
            // Scores name a DTD on the web. Never fetch it.
            builder.setEntityResolver { _, _ -> InputSource(StringReader("")) }
            builder.setErrorHandler(null)
            builder.parse(ByteArrayInputStream(xml)).documentElement
        } catch (e: Exception) {
            throw SongFormatException("This sheet music file is damaged and can't be read.")
        }
        when (root.tagName) {
            "score-partwise" -> Unit
            "score-timewise" -> throw SongFormatException("This file uses the rare \"timewise\" layout. Export it again as normal MusicXML.")
            else -> throw SongFormatException("This is not a sheet music file.")
        }
        val song = Reader(root, fallbackTitle).song()
        return Ornaments.play(play?.invoke(song) ?: song)
    }

    private fun unzip(bytes: ByteArray): ByteArray {
        val files = LinkedHashMap<String, ByteArray>()
        var total = 0
        try {
            ZipInputStream(ByteArrayInputStream(bytes)).use { zip ->
                while (true) {
                    val entry = zip.nextEntry ?: break
                    if (entry.isDirectory || !(entry.name.endsWith("xml", true))) continue
                    val out = java.io.ByteArrayOutputStream()
                    val buffer = ByteArray(16_384)
                    while (true) {
                        val n = zip.read(buffer)
                        if (n < 0) break
                        total += n
                        if (total > MAX_UNPACKED) throw SongFormatException("This sheet music file is too big.")
                        out.write(buffer, 0, n)
                    }
                    files[entry.name] = out.toByteArray()
                }
            }
        } catch (e: java.io.IOException) {
            throw SongFormatException("This sheet music file is damaged and can't be read.")
        }
        val container = files["META-INF/container.xml"]?.let(::decode)
        val named = container?.let { Regex("""full-path\s*=\s*["']([^"']+)["']""").find(it)?.groupValues?.get(1) }
        return files[named]
            ?: files.entries.firstOrNull { !it.key.startsWith("META-INF") }?.value
            ?: throw SongFormatException("There is no sheet music in this file.")
    }

    private fun Element.all(tag: String): List<Element> {
        val out = ArrayList<Element>()
        var n = firstChild
        while (n != null) {
            if (n is Element && n.tagName == tag) out += n
            n = n.nextSibling
        }
        return out
    }

    private fun Element.one(tag: String): Element? {
        var n = firstChild
        while (n != null) {
            if (n is Element && n.tagName == tag) return n
            n = n.nextSibling
        }
        return null
    }

    private fun Element.text(tag: String) = one(tag)?.textContent?.trim()
    private fun Element.children(): List<Element> {
        val out = ArrayList<Element>()
        var n = firstChild
        while (n != null) {
            if (n is Element) out += n
            n = n.nextSibling
        }
        return out
    }

    /** A note inside one printed bar, before repeats are written out. */
    private class Printed(
        val pitch: Int, val at: Double, val beats: Double, val velocity: Int, val source: Int,
        val staff: Int, val tieStart: Boolean, val tieStop: Boolean, val rollIndex: Int, val graceIndex: Int, val alter: Int, val voice: Int,
        /** Quarter notes from one stroke of a tremolo to the next, or 0. It can be shared with the chord after it. */
        val stroke: Double = 0.0, val isShared: Boolean = false,
    ) {
        fun stroke(at: Double, beats: Double) = Printed(pitch, at, beats, velocity, source, staff, false, false, 0, 0, alter, voice)
    }

    /** A printed mark, before repeats are written out. It can end in a later bar. */
    private class PrintedMark(val sort: Sort, val source: Int, val staff: Int, val at: Double, val voice: Int, val text: String, var endBar: Int, var endAt: Double) {
        var isBracketed = false
    }

    private class Bar {
        var beats = 0.0
        var numerator = 4
        var denominator = 4
        var fifths = 0
        val notes = ArrayList<Printed>()
        val tempos = ArrayList<Pair<Double, Double>>()
        val marks = ArrayList<PrintedMark>()
        var repeatStart = false
        var repeatEnd = 0
        var endings: Set<Int>? = null
    }

    private class Reader(private val root: Element, private val fallbackTitle: String) {
        private val bars = ArrayList<Bar>()
        private val tracks = ArrayList<Track>()
        private val twoStaves = HashSet<Int>()

        /** Notes that say by themselves how hard they were struck. */
        private var touched = 0

        fun song(): Song {
            val names = root.one("part-list")?.all("score-part").orEmpty().associateBy { it.getAttribute("id") }
            for ((index, part) in root.all("part").withIndex()) {
                val info = names[part.getAttribute("id")]
                val program = info?.one("midi-instrument")?.text("midi-program")?.toIntOrNull()?.minus(1)
                val drums = info?.one("midi-instrument")?.text("midi-channel") == "10"
                val count = readPart(part, index)
                val name = info?.text("part-name")?.ifBlank { null } ?: "Part ${index + 1}"
                val pianoLike = index in twoStaves || name.contains("piano", true)
                tracks += Track(index, name, program ?: if (pianoLike) 0 else 48, drums, count)
            }
            if (bars.all { it.notes.isEmpty() }) throw SongFormatException("This sheet music has no notes in it.")
            val title = root.one("work")?.text("work-title")?.ifBlank { null }
                ?: root.text("movement-title")?.ifBlank { null }
                ?: fallbackTitle
            return build(title)
        }

        private fun readPart(part: Element, source: Int): Int {
            var divisions = 1.0
            var numerator = 4
            var denominator = 4
            var fifths = 0
            var velocity = 80
            var count = 0
            val open = HashMap<String, PrintedMark>()
            for ((i, measure) in part.all("measure").withIndex()) {
                val bar = bars.getOrNull(i) ?: Bar().also { bars += it }
                var at = 0.0
                // Where the file's own whole numbers say we are, and the places they really mean.
                var counted = 0.0
                val places = arrayListOf(0.0 to 0.0)
                fun jump(length: Double) {
                    counted += length
                    val known = places.minByOrNull { abs(it.first - counted) }!!
                    if (abs(known.first - counted) < DRIFT) {
                        counted = known.first
                        at = known.second
                    } else at = maxOf(0.0, at + length).let { if (length < 0) counted.coerceAtLeast(0.0) else it }
                }
                var longest = 0.0
                var chordAt = 0.0
                var chordSize = 0
                var graces = 0

                fun mark(sort: Sort, staff: Int, where: Double, voice: Int = 0, text: String = "") =
                    PrintedMark(sort, source, staff, where, voice, text, i, where).also { bar.marks += it }

                /** Marks with a length begin at one place and end at another. */
                fun begin(key: String, sort: Sort, staff: Int, where: Double, voice: Int = 0, text: String = "") {
                    open[key] = mark(sort, staff, where, voice, text)
                }

                fun finish(key: String, where: Double) {
                    val m = open.remove(key) ?: return
                    m.endBar = i
                    m.endAt = where
                }

                val spans = ArrayList<Triple<Double, Int, Element>>()

                fun words(text: String, staff: Int, where: Double) {
                    // Some programs write music signs and dashed lines as letters.
                    val clean = text.replace(Regex("[\\uE000-\\uF8FF]"), "").replace(Regex("\\s+"), " ").replace(Regex("( -)+ ?$"), "").trim()
                    if (clean.length <= 60 && (clean == "a" || clean.count { it.isLetter() } > 1)) mark(Sort.WORDS, staff, where, text = clean)
                }

                fun span(at: Double, staff: Int, kind: Element) {
                    val type = kind.getAttribute("type")
                    val number = kind.getAttribute("number")
                    val name = kind.tagName + number
                    // Both staves can have a sign with the same number.
                    fun end() = finish(if ("$name/$staff" in open) "$name/$staff" else "$name/${3 - staff}", at)
                    when (kind.tagName) {
                        "wedge" -> when (type) {
                            "crescendo" -> begin("$name/$staff", Sort.LOUDER, staff, at)
                            "diminuendo" -> begin("$name/$staff", Sort.SOFTER, staff, at)
                            "stop" -> end()
                        }
                        "octave-shift" -> {
                            val isWide = kind.getAttribute("size") == "15"
                            when (type) {
                                "down" -> begin("$name/$staff", Sort.OCTAVE, staff, at, text = if (isWide) "15ma" else "8va")
                                "up" -> begin("$name/$staff", Sort.OCTAVE, staff, at, text = if (isWide) "15mb" else "8vb")
                                "stop" -> end()
                            }
                        }
                        "pedal" -> {
                            if (type == "stop" || type == "change") finish("pedal", at)
                            if (type == "start" || type == "change") begin("pedal", Sort.PEDAL, 2, at)
                        }
                    }
                }

                fun direction(e: Element) {
                    val staff = e.text("staff")?.toIntOrNull() ?: 1
                    val at = maxOf(0.0, at + (e.text("offset")?.toDoubleOrNull() ?: 0.0) / divisions)
                    for (kind in e.all("direction-type").flatMap { it.children() }) {
                        when (kind.tagName) {
                            "dynamics" -> for (d in kind.children()) if (d.tagName == "other-dynamics") words(d.textContent, staff, at) else {
                                mark(Sort.LOUDNESS, staff, at, text = d.tagName)
                                if (e.one("sound")?.hasAttribute("dynamics") != true) LOUDNESS[d.tagName]?.let { velocity = it }
                            }
                            // Files list the lines of a bar one after the other, so that an end can stand before the beginning.
                            "wedge", "octave-shift", "pedal" -> spans += Triple(at, staff, kind)
                            "words" -> words(kind.textContent, staff, at)
                        }
                    }
                }

                /** Tuplets as the file brackets them, or as many notes as fill one where it doesn't. */
                fun tuplet(note: Element, where: Double, beats: Double, staff: Int, voice: Int) {
                    val key = "tuplet$voice"
                    val ratio = note.one("time-modification")
                    val actual = ratio?.text("actual-notes")?.toIntOrNull()
                    val normal = ratio?.text("normal-notes")?.toIntOrNull()
                    // Two chords in a tremolo share their time as well, but that is not a tuplet.
                    if (actual == null || normal == null || actual < 2 || normal < 1 || note.tremolo() != null) return
                    val signs = note.all("notations").flatMap { it.all("tuplet") }.filter { it.getAttribute("number").ifEmpty { "1" } == "1" }.map { it.getAttribute("type") }
                    val known = open[key]
                    if (known == null || known.source != source || known.endBar != i || "start" in signs && known.at < where) begin(key, Sort.TUPLET, staff, where, voice, "$actual:$normal")
                    val now = open.getValue(key)
                    now.endAt = where + beats
                    val unit = beats * actual / normal
                    val full = unit * normal
                    val isFull = signs.isEmpty() && !now.isBracketed && abs((now.endAt - now.at) / full - Math.round((now.endAt - now.at) / full)) < 0.01
                    if ("start" in signs) now.isBracketed = true
                    if ("stop" in signs || isFull) open.remove(key)
                }

                fun notations(note: Element, where: Double, staff: Int, voice: Int) {
                    for (n in note.all("notations").flatMap { it.children() }) when (n.tagName) {
                        "slur" -> {
                            val key = "slur" + n.getAttribute("number").ifEmpty { "1" }
                            // One can end on the note where the next begins, in either order.
                            if (n.getAttribute("type") == "stop") finish(key, where)
                            if (n.getAttribute("type") == "start") begin(key, Sort.SLUR, staff, where, voice)
                        }
                        "articulations", "ornaments" -> for (a in n.children()) {
                            for (sort in SIGNS[a.tagName].orEmpty()) mark(sort, staff, where, voice)
                        }
                        "fermata" -> mark(Sort.FERMATA, staff, where, voice)
                        "arpeggiate" -> if (bar.marks.none { it.sort == Sort.ROLL && it.at == where && it.staff == staff && it.voice == voice }) mark(Sort.ROLL, staff, where, voice)
                    }
                }

                for (e in measure.children()) when (e.tagName) {
                    "attributes" -> {
                        e.text("divisions")?.toDoubleOrNull()?.let { if (it > 0) divisions = it }
                        e.one("key")?.text("fifths")?.toIntOrNull()?.let { fifths = it.coerceIn(-7, 7) }
                        e.one("time")?.let { t ->
                            val top = t.text("beats")?.split('+')?.sumOf { it.trim().toIntOrNull() ?: 0 } ?: 0
                            val bottom = t.text("beat-type")?.toIntOrNull() ?: 0
                            if (top > 0 && bottom > 0) {
                                numerator = top
                                denominator = bottom
                            }
                        }
                        for (c in e.all("clef")) {
                            val sign = c.text("sign")
                            if (sign == "G" || sign == "F") mark(Sort.CLEF, c.getAttribute("number").toIntOrNull() ?: 1, at, text = if (sign == "F") "bass" else "treble")
                        }
                        if ((e.text("staves")?.toIntOrNull() ?: 1) >= 2) twoStaves += source
                    }
                    "backup" -> jump(-(e.text("duration")?.toDoubleOrNull() ?: 0.0) / divisions)
                    "forward" -> {
                        jump((e.text("duration")?.toDoubleOrNull() ?: 0.0) / divisions)
                        longest = maxOf(longest, at)
                    }
                    "direction", "sound" -> {
                        if (e.tagName == "direction") direction(e)
                        val sound = if (e.tagName == "sound") e else e.one("sound")
                        val metronome = e.all("direction-type").firstNotNullOfOrNull { it.one("metronome") }
                        val bpm = sound?.getAttribute("tempo")?.toDoubleOrNull() ?: metronome?.let(::quarterBpm)
                        if (bpm != null && bpm > 0) bar.tempos += at to 60.0 / bpm
                        sound?.getAttribute("dynamics")?.toDoubleOrNull()?.let {
                            velocity = (it * 0.9).toInt().coerceIn(20, 120)
                        }
                    }
                    "barline" -> {
                        e.one("repeat")?.let { r ->
                            if (r.getAttribute("direction") == "forward") bar.repeatStart = true
                            else bar.repeatEnd = (r.getAttribute("times").toIntOrNull() ?: 2).coerceIn(2, 8)
                        }
                        e.one("ending")?.let { x ->
                            if (x.getAttribute("type") == "start") {
                                bar.endings = x.getAttribute("number").split(',', ' ').mapNotNull { it.trim().toIntOrNull() }.toSet()
                            }
                        }
                    }
                    "note" -> {
                        val inChord = e.one("chord") != null
                        val grace = e.one("grace") != null
                        val told = (e.text("duration")?.toDoubleOrNull() ?: 0.0) / divisions
                        val beats = if (grace) told else exact(e, told)
                        if (inChord) chordSize++ else {
                            chordAt = at
                            chordSize = 0
                            if (grace) graces++
                        }
                        val pitch = e.one("pitch")?.let(::midiPitch)
                        if (pitch != null && e.one("cue") == null && pitch in 0..127) {
                            val ties = e.all("tie").map { it.getAttribute("type") }
                            val rolled = e.all("notations").any { it.one("arpeggiate") != null }
                            val staff = e.text("staff")?.toIntOrNull() ?: 1
                            val voice = (e.text("voice")?.toIntOrNull() ?: 1).coerceAtLeast(1)
                            if (!grace) notations(e, chordAt, staff, voice)
                            // Per cent of a forte, which is a velocity of 90.
                            val own = e.getAttribute("dynamics").toDoubleOrNull()?.let { Math.round(it * 0.9).toInt().coerceIn(1, 127) }
                            bar.notes += Printed(
                                pitch, chordAt, beats, own?.also { touched++ } ?: velocity, source, staff,
                                "start" in ties, "stop" in ties, if (rolled) chordSize else 0, if (grace) graces else 0,
                                Math.round(e.one("pitch")?.text("alter")?.toDoubleOrNull() ?: 0.0).toInt(), voice,
                                if (grace) 0.0 else stroke(e), e.tremolo()?.getAttribute("type") in setOf("start", "stop"),
                            )
                            count++
                        }
                        if (!grace) {
                            if (!inChord) tuplet(e, at, beats, e.text("staff")?.toIntOrNull() ?: 1, (e.text("voice")?.toIntOrNull() ?: 1).coerceAtLeast(1))
                            graces = 0
                            if (!inChord) {
                                at += beats
                                counted += told
                                places += counted to at
                            }
                            longest = maxOf(longest, at)
                        }
                    }
                }
                for ((where, staff, kind) in spans.sortedWith(compareBy({ it.first }, { it.third.getAttribute("type") != "stop" }))) span(where, staff, kind)
                playTremolos(bar, source)
                val full = numerator * 4.0 / denominator
                if (source == 0) {
                    bar.numerator = numerator
                    bar.denominator = denominator
                    bar.fifths = fifths
                }
                // A pickup or split bar is as long as the notes in it.
                val beats = if (longest > 0) longest else full
                bar.beats = maxOf(bar.beats, beats)
            }
            return count
        }

        /** Programs round the lengths of tuplets to whole numbers. The kind of note tells the true length. */
        private fun exact(note: Element, told: Double): Double {
            val plain = VALUES[note.text("type")] ?: return told
            val ratio = note.one("time-modification")
            val dots = note.all("dot").size
            val length = plain * (2 - Math.pow(0.5, dots.toDouble())) * (ratio?.text("normal-notes")?.toDoubleOrNull() ?: 1.0) / (ratio?.text("actual-notes")?.toDoubleOrNull() ?: 1.0)
            return if (abs(length - told) < minOf(0.02, told * 0.1)) length else told
        }

        private fun Element.tremolo() = all("notations").flatMap { it.all("ornaments") }.firstNotNullOfOrNull { it.one("tremolo") }

        private fun stroke(note: Element): Double {
            val bars = note.tremolo()?.textContent?.trim()?.toIntOrNull()?.takeIf { it in 1..5 } ?: return 0.0
            val flags = when (note.text("type")) {
                "eighth" -> 1
                "16th" -> 2
                "32nd" -> 3
                else -> 0
            }
            return Math.pow(0.5, (bars + flags).coerceAtMost(5).toDouble())
        }

        /** Writes the strokes of a tremolo out: one chord again and again, or two in turn. */
        private fun playTremolos(bar: Bar, source: Int) {
            val marked = bar.notes.filter { it.source == source && it.stroke > 0 }
            if (marked.isEmpty()) return
            bar.notes -= marked.toSet()
            for (line in marked.groupBy { it.staff to it.voice }.values) {
                val chords = line.groupBy { it.at }.toSortedMap().values.toList()
                var i = 0
                while (i < chords.size) {
                    val one = chords[i++]
                    val two = if (one[0].isShared && i < chords.size) chords[i++] else null
                    val stroke = one[0].stroke
                    val count = Math.round((one[0].beats + (two?.get(0)?.beats ?: 0.0)) / stroke).toInt().coerceIn(1, 256)
                    for (k in 0 until count) for (n in if (two != null && k % 2 == 1) two else one) bar.notes += n.stroke(one[0].at + k * stroke, stroke)
                }
            }
        }

        private fun quarterBpm(m: Element): Double? {
            val perMinute = m.text("per-minute")?.let { Regex("""\d+(\.\d+)?""").find(it)?.value?.toDouble() } ?: return null
            val unit = when (m.text("beat-unit")) {
                "whole" -> 4.0
                "half" -> 2.0
                "eighth" -> 0.5
                "16th" -> 0.25
                else -> 1.0
            }
            return perMinute * unit * if (m.one("beat-unit-dot") != null) 1.5 else 1.0
        }

        private fun midiPitch(p: Element): Int? {
            val step = when (p.text("step")) {
                "C" -> 0; "D" -> 2; "E" -> 4; "F" -> 5; "G" -> 7; "A" -> 9; "B" -> 11
                else -> return null
            }
            val octave = p.text("octave")?.toIntOrNull() ?: return null
            return (octave + 1) * 12 + step + Math.round(p.text("alter")?.toDoubleOrNull() ?: 0.0).toInt()
        }

        /** The order bars are played in, with repeats written out. */
        private fun playOrder(): List<Int> {
            // An ending bracket covers every bar until its repeat sign or the next bracket.
            val endings = arrayOfNulls<Set<Int>>(bars.size)
            var current: Set<Int>? = null
            for ((i, b) in bars.withIndex()) {
                if (b.endings != null) current = b.endings
                endings[i] = current
                if (b.repeatEnd > 0) current = null
                // The last ending has no repeat sign, and only its first bar needs marking.
                else if (b.endings != null && bars.drop(i).takeWhile { !it.repeatStart }.none { it.repeatEnd > 0 }) current = null
            }
            val order = ArrayList<Int>()
            var i = 0
            var from = 0
            var pass = 1
            while (i < bars.size && order.size < 5_000) {
                val b = bars[i]
                if (b.repeatStart && i != from) {
                    from = i
                    pass = 1
                }
                val skip = endings[i]?.let { it.isNotEmpty() && pass !in it } == true
                if (!skip) order += i
                if (!skip && b.repeatEnd > 0) {
                    val lastPass = maxOf(b.repeatEnd, (endings[i]?.maxOrNull() ?: 0) + if (endings[i] != null) 1 else 0)
                    if (pass < lastPass) {
                        pass++
                        i = from
                        continue
                    }
                    from = i + 1
                    pass = 1
                }
                i++
            }
            return order
        }

        private fun build(title: String): Song {
            val order = playOrder()
            val measures = ArrayList<Measure>()
            val tempos = ArrayList<Pair<Double, Double>>()
            var beat = 0.0
            for (i in order) {
                val b = bars[i]
                measures += Measure(beat, b.beats, b.numerator, b.denominator, b.fifths)
                // Going back over a repeat must bring the earlier tempo back too.
                val inherited = bars.take(i).flatMap { it.tempos }.lastOrNull()?.second ?: 0.5
                if (b.tempos.none { it.first == 0.0 }) tempos += beat to inherited
                for ((at, spb) in b.tempos) tempos += beat + at to spb
                beat += b.beats
            }
            val tempo = TempoMap(tempos)

            val notes = ArrayList<Note>()
            val tied = HashMap<Triple<Int, Int, Int>, Int>()
            for ((m, i) in measures.zip(order)) for (p in bars[i].notes) {
                val key = Triple(p.source, p.staff, p.pitch)
                val start = m.beat + p.at
                val open = if (p.tieStop) tied.remove(key) else null
                if (open != null && Math.abs(notes[open].beat + notes[open].beats - start) < 0.02) {
                    val n = notes[open]
                    val beats = start + p.beats - n.beat
                    notes[open] = n.copy(beats = beats, end = tempo.toSeconds(n.beat + beats))
                    if (p.tieStart) tied[key] = open
                    continue
                }
                val hand = if (p.source in twoStaves) (if (p.staff == 1) Hand.RIGHT else Hand.LEFT) else null
                val written = tempo.toSeconds(start)
                var to = tempo.toSeconds(start + p.beats)
                var from = written + p.rollIndex * minOf(ROLL_STEP, (to - written) / 8, if (p.rollIndex > 0) tempo.toSeconds(start + room(bars[i], p)) - written else ROLL_STEP)
                if (p.graceIndex > 0) {
                    val inGroup = bars[i].notes.filter { it.graceIndex > 0 && it.at == p.at && it.source == p.source && it.staff == p.staff }
                        .maxOf { it.graceIndex }
                    // Fit the grace notes between the note before them and the one they lead to.
                    val before = notes.lastOrNull { it.start < from - 0.01 && it.track == p.source && it.beats > 0 && (hand == null || it.writtenFor == hand) }
                    val room = if (before != null) from - before.start else from
                    val step = minOf(GRACE_STEP, room / (inGroup + 1))
                    from -= (inGroup - p.graceIndex + 1) * step
                    to = from + step
                }
                notes += Note(p.pitch, from, maxOf(to, from + 0.03), p.velocity, p.source, start, maxOf(p.beats, 0.0), hand, p.alter, voice = p.voice)
                if (p.tieStart) tied[key] = notes.size - 1
            }
            return Song(title, notes.sortedWith(noteOrder), tracks, measures, tempo, marks = marks(order, measures), touch = if (touched * 2 > notes.size) Touch.PLAYED else Touch.STEPS)
        }

        /** The part of the time to the next chord that one note of a rolled chord may take. */
        private fun room(bar: Bar, p: Printed): Double {
            val next = bar.notes.filter { it.source == p.source && it.graceIndex == 0 && it.at > p.at + 1e-6 }.minOfOrNull { it.at } ?: bar.beats
            val size = bar.notes.count { it.source == p.source && it.staff == p.staff && it.at == p.at && it.rollIndex > 0 } + 1
            return (next - p.at) / 2 / size
        }

        /** Writes the marks out along with the bars that they stand in. */
        private fun marks(order: List<Int>, measures: List<Measure>): List<Mark> {
            val out = ArrayList<Mark>()
            for ((k, i) in order.withIndex()) for (m in bars[i].marks) {
                val staff = if (m.source in twoStaves) (m.staff - 1).coerceIn(0, 1) else m.source.coerceAtMost(1)
                val from = measures[k].beat + m.at
                // A mark that ends in a bar that is not played next, because of a repeat, ends with its own bar.
                val last = k + m.endBar - i
                val to = if (order.getOrNull(last) == m.endBar && last >= k) measures[last].beat + m.endAt else measures[k].beat + measures[k].beats
                out += Mark(m.sort, staff, from, maxOf(from, to), m.voice, m.text, m.source)
                // Notes of a tuplet can stand on both staves.
                if (m.sort == Sort.TUPLET && m.source in twoStaves) out += Mark(m.sort, 1 - staff, from, maxOf(from, to), m.voice, m.text, m.source)
            }
            return out.distinct()
        }
    }

    private val LOUDNESS = mapOf("ppp" to 28, "pp" to 38, "p" to 50, "mp" to 62, "mf" to 76, "f" to 92, "ff" to 108, "fff" to 118)
    private val SIGNS = mapOf(
        "staccato" to listOf(Sort.STACCATO), "staccatissimo" to listOf(Sort.STACCATISSIMO), "spiccato" to listOf(Sort.STACCATISSIMO),
        "accent" to listOf(Sort.ACCENT), "strong-accent" to listOf(Sort.MARCATO), "tenuto" to listOf(Sort.TENUTO),
        "detached-legato" to listOf(Sort.TENUTO, Sort.STACCATO), "trill-mark" to listOf(Sort.TRILL), "turn" to listOf(Sort.TURN),
        "mordent" to listOf(Sort.MORDENT), "inverted-mordent" to listOf(Sort.PRALL),
    )

    /** Quarter notes that rounded lengths can be off by at the end of a bar. */
    private const val DRIFT = 0.04
    private val VALUES = mapOf("breve" to 8.0, "whole" to 4.0, "half" to 2.0, "quarter" to 1.0, "eighth" to 0.5, "16th" to 0.25, "32nd" to 0.125, "64th" to 0.0625, "128th" to 0.03125)
    private const val ROLL_STEP = 0.045
    private const val GRACE_STEP = 0.075
}

/** Opens any file the app understands. */
object SongReader {
    /** Reads a song that comes with the app. Its notes are exactly what is printed, also in the MIDI files. */
    fun readOwn(bytes: ByteArray, title: String, pace: String? = null, style: String? = null): Song {
        val performance = Performance(style?.let(Performance.Style::read) ?: Performance.Style())
        fun play(song: Song) = performance.play(pace?.let { Pace.read(it).apply(song) } ?: song)
        return if (MidiReader.looksLikeMidi(bytes)) MidiReader.read(bytes, title, ::play) else MusicXmlReader.read(bytes, title, ::play).withTitle(title)
    }

    /** What pace.tsv or style.tsv says about each song that comes with the app. */
    fun paces(text: String): Map<String, String> = text.lines().filter { '\t' in it }.associate { it.substringBefore('\t') to it.substringAfter('\t') }

    fun read(bytes: ByteArray, fileName: String): Song {
        val title = fileName.substringAfterLast('/').substringBeforeLast('.').replace('_', ' ').trim().ifEmpty { "Untitled" }
        return when {
            MidiReader.looksLikeMidi(bytes) -> MidiReader.read(bytes, title).let { Song(it.title, it.notes, it.tracks, it.measures, it.tempo, true, it.pedals) }
            MusicXmlReader.looksLikeMusicXml(bytes) -> MusicXmlReader.read(bytes, title) { Performance().play(it) }
            bytes.size > 4 && String(bytes, 0, 4, Charsets.ISO_8859_1) == "%PDF" -> throw SongFormatException(
                "Notes can't be read from a PDF yet. Export the piece as MusicXML or MIDI, for example from MuseScore, and open that.",
            )
            else -> throw SongFormatException("This app opens MIDI files (.mid) and sheet music files (.musicxml, .mxl).")
        }
    }
}
