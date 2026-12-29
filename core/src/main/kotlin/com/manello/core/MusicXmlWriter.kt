package com.manello.core

/** Saves a song as MusicXML on two staves, which every notation program can open. */
object MusicXmlWriter {
    /** Steps in a quarter note. Twelve fit sixteenths and triplets alike. */
    private const val STEPS = 12

    private class Part(val from: Int, val to: Int, val notes: List<PlayedNote>)

    /** Lengths that one note head can show, with its name, dots and whether it is part of a triplet. */
    private class Shape(val steps: Int, val type: String, val dotted: Boolean = false, val triplet: Boolean = false)

    private val SHAPES = listOf(
        Shape(48, "whole"), Shape(36, "half", dotted = true), Shape(24, "half"), Shape(18, "quarter", dotted = true), Shape(12, "quarter"),
        Shape(9, "eighth", dotted = true), Shape(8, "quarter", triplet = true), Shape(6, "eighth"), Shape(4, "eighth", triplet = true),
        Shape(3, "16th"), Shape(2, "16th", triplet = true), Shape(1, "32nd", triplet = true),
    )

    /** [beat] is the length of a quarter note in seconds. */
    fun write(song: Song, notes: List<PlayedNote>, beat: Double): ByteArray {
        val out = StringBuilder()
        out.append("""<?xml version="1.0" encoding="UTF-8"?>
<!DOCTYPE score-partwise PUBLIC "-//Recordare//DTD MusicXML 4.0 Partwise//EN" "http://www.musicxml.org/dtds/partwise.dtd">
<score-partwise version="4.0">
<work><work-title>${escape(song.title)}</work-title></work>
<identification><encoding><software>Manello</software></encoding></identification>
<part-list><score-part id="P1"><part-name>Piano</part-name></score-part></part-list>
<part id="P1">
""")
        val lines = (0..1).map { staff -> lines(notes.filter { it.note.isPrinted && staffOf(it) == staff }) }
        val signs = song.marks.filter { it.sort == Sort.ACCENT || it.sort == Sort.STACCATO }.groupBy({ it.staff to steps(it.beat) }, { it.sort }).mapValues { it.value.distinct() }
        for ((m, bar) in song.measures.withIndex()) {
            val from = steps(bar.beat)
            val to = steps(bar.beat + bar.beats)
            out.append("<measure number=\"${m + 1}\">\n")
            if (m == 0) {
                out.append("<attributes><divisions>$STEPS</divisions><key><fifths>${bar.fifths}</fifths></key>")
                out.append("<time><beats>${bar.numerator}</beats><beat-type>${bar.denominator}</beat-type></time><staves>2</staves>")
                out.append("<clef number=\"1\"><sign>G</sign><line>2</line></clef><clef number=\"2\"><sign>F</sign><line>4</line></clef></attributes>\n")
                val bpm = Math.round(60 / beat)
                out.append("<direction placement=\"above\"><direction-type><metronome><beat-unit>quarter</beat-unit><per-minute>$bpm</per-minute></metronome></direction-type><sound tempo=\"$bpm\"/></direction>\n")
            }
            val feet = song.marks.filter { it.sort == Sort.PEDAL }.flatMap { listOf(steps(it.end) to "stop", steps(it.beat) to "start") }
            // Where the pedal changes, it comes up before it goes down.
            for ((at, type) in feet.filter { (at, type) -> if (type == "stop") at in from + 1..to else at in from until to }.sortedWith(compareBy({ it.first }, { it.second == "start" }))) pedal(out, type, at - from)
            for (d in song.marks) {
                if (d.sort == Sort.LOUDNESS && steps(d.beat) in from until to) direction(out, "<dynamics><${d.text}/></dynamics>", steps(d.beat) - from)
                if (d.sort == Sort.LOUDER || d.sort == Sort.SOFTER) {
                    if (steps(d.beat) in from until to) direction(out, "<wedge type=\"${if (d.sort == Sort.LOUDER) "crescendo" else "diminuendo"}\"/>", steps(d.beat) - from)
                    if (steps(d.end) in from + 1..to) direction(out, "<wedge type=\"stop\"/>", steps(d.end) - from)
                }
            }
            var first = true
            for (staff in 0..1) for ((v, line) in lines[staff].withIndex()) {
                val here = line.filter { it.to > from && it.from < to }
                if (here.isEmpty() && v > 0) continue
                if (!first) out.append("<backup><duration>${to - from}</duration></backup>\n")
                first = false
                val voice = staff * 4 + v + 1
                var at = from
                for (p in here) {
                    val start = maxOf(p.from, from)
                    fill(out, start - at, voice, staff + 1, v > 0)
                    val end = minOf(p.to, to)
                    sound(out, p, start, end, bar.fifths, voice, staff + 1, signs[staff to p.from].orEmpty())
                    at = end
                }
                fill(out, to - at, voice, staff + 1, v > 0)
            }
            out.append("</measure>\n")
        }
        out.append("</part>\n</score-partwise>\n")
        return out.toString().toByteArray(Charsets.UTF_8)
    }

    private fun pedal(out: StringBuilder, type: String, offset: Int) =
        out.append("<direction placement=\"below\"><direction-type><pedal type=\"$type\" line=\"no\" sign=\"yes\"/></direction-type><offset>$offset</offset><staff>2</staff></direction>\n")

    private fun direction(out: StringBuilder, what: String, offset: Int) =
        out.append("<direction placement=\"below\"><direction-type>$what</direction-type><offset>$offset</offset><staff>1</staff></direction>\n")

    private fun steps(beat: Double) = Math.round(beat * STEPS).toInt()

    private fun staffOf(n: PlayedNote) = when (n.hand ?: n.note.writtenFor) {
        Hand.RIGHT -> 0
        Hand.LEFT -> 1
        null -> if (n.note.pitch >= 60) 0 else 1
    }

    /** Sorts the notes of a staff into lines in which nothing overlaps. Up to four fit on a staff. */
    private fun lines(notes: List<PlayedNote>): List<List<Part>> {
        val chords = notes.groupBy { n -> steps(n.note.beat).let { it to maxOf(it + 1, steps(n.note.beat + n.note.beats)) } }
            .map { (span, chord) -> Part(span.first, span.second, chord.sortedBy { it.note.pitch }) }
            .sortedWith(compareBy({ it.from }, { it.to }))
        val lines = mutableListOf(ArrayList<Part>())
        for (c in chords) {
            val free = lines.firstOrNull { it.isEmpty() || it.last().to <= c.from }
            when {
                free != null -> free += c
                lines.size < 4 -> lines += arrayListOf(c)
                else -> {
                    // No line is left, so the note that ends first makes room.
                    val line = lines.minByOrNull { it.last().to }!!
                    val cut = line.removeAt(line.size - 1)
                    if (cut.from < c.from) line += Part(cut.from, c.from, cut.notes)
                    line += c
                }
            }
        }
        return lines
    }

    private fun shapes(steps: Int): List<Shape> {
        val out = ArrayList<Shape>()
        var left = steps
        while (left > 0) SHAPES.first { it.steps <= left }.let {
            out += it
            left -= it.steps
        }
        return out
    }

    private fun fill(out: StringBuilder, steps: Int, voice: Int, staff: Int, hidden: Boolean) {
        if (steps <= 0) return
        if (hidden) {
            out.append("<forward><duration>$steps</duration><voice>$voice</voice><staff>$staff</staff></forward>\n")
            return
        }
        for (s in shapes(steps).reversed()) {
            out.append("<note><rest/><duration>${s.steps}</duration><voice>$voice</voice>${look(s)}<staff>$staff</staff></note>\n")
        }
    }

    private fun sound(out: StringBuilder, part: Part, from: Int, to: Int, fifths: Int, voice: Int, staff: Int, signs: List<Sort>) {
        var at = from
        for (s in shapes(to - from)) {
            val stop = at > part.from
            at += s.steps
            val start = at < part.to
            for ((i, n) in part.notes.withIndex()) {
                val (white, alter) = Engraver.spell(n.note.pitch, fifths)
                out.append("<note dynamics=\"${"%.1f".format(java.util.Locale.ROOT, n.note.velocity / 0.9)}\">")
                if (i > 0) out.append("<chord/>")
                out.append("<pitch><step>${"CDEFGAB"[Math.floorMod(white, 7)]}</step>")
                if (alter != 0) out.append("<alter>$alter</alter>")
                out.append("<octave>${Math.floorDiv(white, 7)}</octave></pitch><duration>${s.steps}</duration>")
                if (stop) out.append("<tie type=\"stop\"/>")
                if (start) out.append("<tie type=\"start\"/>")
                out.append("<voice>$voice</voice>${look(s)}<staff>$staff</staff>")
                val marks = (if (stop) "<tied type=\"stop\"/>" else "") + (if (start) "<tied type=\"start\"/>" else "") +
                    (if (stop || i > 0 || signs.isEmpty()) "" else signs.joinToString("", "<articulations>", "</articulations>") { if (it == Sort.ACCENT) "<accent/>" else "<staccato/>" }) +
                    if (!stop && n.finger > 0) "<technical><fingering>${n.finger}</fingering></technical>" else ""
                if (marks.isNotEmpty()) out.append("<notations>$marks</notations>")
                out.append("</note>\n")
            }
        }
    }

    private fun look(s: Shape) = "<type>${s.type}</type>" + (if (s.dotted) "<dot/>" else "") +
        if (s.triplet) "<time-modification><actual-notes>3</actual-notes><normal-notes>2</normal-notes></time-modification>" else ""

    private fun escape(text: String) = text.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;").filter { it >= ' ' }
}
