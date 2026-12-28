package com.manello.piano.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.TextMeasurer
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.dp
import com.manello.core.Bar
import com.manello.core.Chord
import com.manello.core.Engraver
import com.manello.core.Head
import com.manello.core.PlayedNote
import com.manello.core.Score
import com.manello.core.TempoMap

/** Where the music plays, as a part of the width. */
private const val PLAYHEAD = 0.3f

/** Where the two staves sit, in staff spaces from the top. High and low notes push them apart. */
private class Frame(bars: List<Bar>) {
    val upper: Float
    val lower: Float
    val height: Float

    init {
        fun steps(staff: Int) = bars.asSequence().flatMap { it.chords[staff] }.flatMap { it.heads }.map { it.step }
        val high = steps(0).maxOrNull() ?: 0
        val low = steps(0).minOrNull() ?: 0
        val lowerHigh = steps(1).maxOrNull() ?: 0
        val lowerLow = steps(1).minOrNull() ?: 0
        upper = maxOf(7.5f, high / 2f + 6.5f)
        lower = upper + maxOf(10.5f, (lowerHigh - low) / 2f + 3f).coerceAtMost(18f)
        height = lower + maxOf(7.5f, -lowerLow / 2f + 6f)
    }
}

private fun Score.beatAt(x: Double): Double {
    var low = 0.0
    var high = bars.lastOrNull()?.let { it.measure.beat + it.measure.beats } ?: 0.0
    repeat(40) { ((low + high) / 2).let { if (xAt(it) < x) low = it else high = it } }
    return low
}

/** The score on one long line that slides past a fixed playhead. */
@Composable
fun SheetLine(
    score: Score,
    notes: List<PlayedNote>,
    tempo: TempoMap,
    time: () -> Double,
    musicFont: FontFamily,
    onSeek: (Double) -> Unit,
    modifier: Modifier = Modifier,
    playhead: Float = PLAYHEAD,
) {
    val measurer = rememberTextMeasurer(cacheSize = 128)
    val frame = remember(score) { Frame(score.bars) }
    val brush = remember(musicFont, measurer, frame) { SheetBrush(measurer, musicFont, frame) }
    val now by rememberUpdatedState(time)
    val seek by rememberUpdatedState(onSeek)

    // Never underneath the clefs, which stay in place on the left.
    fun playheadAt(width: Float, space: Float) = maxOf(width * playhead, (Engraver.HEADER.toFloat() + 1.5f) * space)

    Canvas(
        modifier.clipToBounds()
            .pointerInput(score) {
                detectHorizontalDragGestures { change, dx ->
                    change.consume()
                    val x = score.xAt(tempo.toBeats(now())) - dx / (size.height / frame.height)
                    seek(tempo.toSeconds(score.beatAt(x)))
                }
            }
            .pointerInput(score) {
                detectTapGestures { at ->
                    val space = size.height / frame.height
                    val x = score.xAt(tempo.toBeats(now())) + (at.x - playheadAt(size.width.toFloat(), space)) / space
                    seek(tempo.toSeconds(score.beatAt(x)))
                }
            },
    ) {
        val t = time()
        val space = size.height / frame.height
        drawRect(Palette.Paper)
        with(brush) { drawLine(score, notes, score.xAt(tempo.toBeats(t)), playheadAt(size.width, space), space, t) }
    }
}

/** The sliding score for pictures that are not on the screen. */
internal class SheetStrip(private val score: Score, private val notes: List<PlayedNote>, private val tempo: TempoMap, measurer: TextMeasurer, musicFont: FontFamily) {
    private val frame = Frame(score.bars)
    private val brush = SheetBrush(measurer, musicFont, frame)

    /** Fills all of the space. */
    fun DrawScope.draw(time: Double) {
        val space = size.height / frame.height
        drawRect(Palette.Paper)
        val playhead = maxOf(size.width * PLAYHEAD, (Engraver.HEADER.toFloat() + 1.5f) * space)
        with(brush) { drawLine(score, notes, score.xAt(tempo.toBeats(maxOf(0.0, time))), playhead, space, time) }
    }
}

/** The score as lines on a page. Scrolls by hand, and turns itself while the song plays. */
@Composable
fun SheetPage(
    score: Score,
    notes: List<PlayedNote>,
    tempo: TempoMap,
    time: () -> Double,
    isPlaying: Boolean,
    musicFont: FontFamily,
    onSeek: (Double) -> Unit,
    modifier: Modifier = Modifier,
) {
    val measurer = rememberTextMeasurer(cacheSize = 256)
    BoxWithConstraints(modifier.background(Palette.Paper)) {
        val room = maxWidth / SPACE - 1
        val systems = remember(score, room) { breakIntoSystems(score, room.toDouble()) }
        val list = rememberLazyListState()
        val current by remember(systems) {
            derivedStateOf {
                val beat = tempo.toBeats(time()) + 1e-6
                systems.indexOfLast { it.first().measure.beat <= beat }.coerceAtLeast(0)
            }
        }
        LaunchedEffect(current, isPlaying) { if (isPlaying) list.animateScrollToItem(current) }

        LazyColumn(state = list, modifier = Modifier.fillMaxSize()) {
            itemsIndexed(systems) { i, bars ->
                val frame = remember(bars) { Frame(bars) }
                val brush = remember(musicFont, measurer, frame) { SheetBrush(measurer, musicFont, frame) }
                val needed = Engraver.HEADER + bars.sumOf { it.width }
                // One crowded bar can be wider than the screen. Shrink that line to fit.
                val space = SPACE * minOf(1.0, (room / needed)).toFloat()
                Canvas(
                    Modifier.fillMaxWidth().height(space * frame.height).pointerInput(bars) {
                        detectTapGestures { at ->
                            val x = bars[0].x + at.x / space.toPx() - Engraver.HEADER - 0.5
                            onSeek(tempo.toSeconds(score.beatAt(x).coerceAtMost(bars.last().measure.let { it.beat + it.beats } - 1e-3)))
                        }
                    },
                ) {
                    // Only the line being played has to be redrawn for every frame.
                    val t = if (i == current) time() else -1.0
                    val x = if (i == current) score.xAt(tempo.toBeats(t)) else null
                    with(brush) { drawSystem(bars, notes, x, space.toPx(), t) }
                }
            }
        }
    }
}

private val SPACE = 6.dp

private fun breakIntoSystems(score: Score, room: Double): List<List<Bar>> {
    val out = ArrayList<MutableList<Bar>>()
    var used = 0.0
    for (bar in score.bars) {
        if (out.isEmpty() || used + bar.width > room) {
            out += mutableListOf<Bar>()
            used = Engraver.HEADER
        }
        out.last() += bar
        used += bar.width
    }
    return out
}

private class SheetBrush(private val text: TextMeasurer, private val font: FontFamily, private val frame: Frame) {
    private val upper = frame.upper
    private val lower = frame.lower

    private object Glyph {
        const val TREBLE = "\uE050"
        const val BASS = "\uE062"
        val HEADS = mapOf(1 to "\uE0A2", 2 to "\uE0A3")
        const val BLACK_HEAD = "\uE0A4"
        val FLAG_UP = mapOf(8 to "\uE240", 16 to "\uE242", 32 to "\uE244")
        val FLAG_DOWN = mapOf(8 to "\uE241", 16 to "\uE243", 32 to "\uE245")
        val RESTS = mapOf(1 to "\uE4E3", 2 to "\uE4E4", 4 to "\uE4E5", 8 to "\uE4E6", 16 to "\uE4E7", 32 to "\uE4E8")
        val ACCIDENTALS = mapOf(-2 to "\uE264", -1 to "\uE260", 0 to "\uE261", 1 to "\uE262", 2 to "\uE263")
        fun digits(n: Int) = n.toString().map { '\uE080' + (it - '0') }.joinToString("")
    }

    private var space = 1f

    /** Draws a music glyph with its origin at [x], [y]. Music fonts are four spaces to the em. */
    private fun DrawScope.glyph(value: String, x: Float, y: Float, color: Color, scale: Float = 1f): Float {
        val laid = text.measure(value, TextStyle(fontFamily = font, fontSize = (space * 4 * scale).toSp(), color = color), softWrap = false)
        drawText(laid, topLeft = Offset(x, y - laid.firstBaseline))
        return laid.size.width.toFloat()
    }

    private fun DrawScope.words(value: String, center: Offset, size: Float, color: Color) {
        val laid = text.measure(value, TextStyle(fontSize = size.toSp(), fontWeight = FontWeight.Bold, color = color))
        drawText(laid, topLeft = Offset(center.x - laid.size.width / 2f, center.y - laid.size.height / 2f))
    }

    fun DrawScope.drawLine(score: Score, notes: List<PlayedNote>, now: Double, playhead: Float, space: Float, time: Double) {
        this@SheetBrush.space = space
        val origin = playhead - (now * space).toFloat()
        val thin = maxOf(1f, space * 0.13f)
        staves(maxOf(0f, origin), minOf(size.width, origin + (score.width * space).toFloat()), thin)
        highlight(playhead)

        val from = -origin / space - 4
        val to = (size.width - origin) / space + 4
        for (bar in score.bars) {
            if (bar.x + bar.width < from) continue
            if (bar.x > to) break
            drawBar(bar, notes, origin, time, thin)
        }

        // Clefs and key signature stay in view at the left edge.
        val fifths = (score.bars.lastOrNull { it.x <= now } ?: score.bars.firstOrNull())?.measure?.fifths ?: 0
        val left = maxOf(0f, origin)
        val width = Engraver.HEADER.toFloat() * space
        drawRect(Palette.Paper, Offset(left, 0f), Size(width, size.height))
        header(fifths, left, width, thin)
        drawLine(Palette.Ink.copy(alpha = 0.12f), Offset(left + width, 0f), Offset(left + width, size.height), thin)
    }

    fun DrawScope.drawSystem(bars: List<Bar>, notes: List<PlayedNote>, now: Double?, space: Float, time: Double) {
        this@SheetBrush.space = space
        val thin = maxOf(1f, space * 0.13f)
        val left = space * 0.5f
        val header = Engraver.HEADER.toFloat() * space
        val origin = left + header - (bars[0].x * space).toFloat()
        val end = origin + ((bars.last().x + bars.last().width) * space).toFloat()
        staves(left, end, thin)
        if (now != null) highlight(origin + (now * space).toFloat())
        header(bars[0].measure.fifths, left, header, thin)
        for ((i, bar) in bars.withIndex()) drawBar(bar, notes, origin, time, thin, firstOnLine = i == 0)
    }

    private fun DrawScope.staves(from: Float, to: Float, thin: Float) {
        for (middle in listOf(upper, lower)) for (line in -2..2) {
            val y = (middle + line) * space
            drawLine(Palette.Ink.copy(alpha = 0.55f), Offset(from, y), Offset(to, y), thin)
        }
    }

    private fun DrawScope.highlight(x: Float) =
        drawRect(Palette.Right.copy(alpha = 0.22f), Offset(x - space * 0.4f, 0f), Size(space * 2.2f, size.height))

    private fun DrawScope.header(fifths: Int, left: Float, width: Float, thin: Float) {
        staves(left, left + width, thin)
        glyph(Glyph.TREBLE, left + space * 0.6f, (upper + 1) * space, Palette.Ink)
        glyph(Glyph.BASS, left + space * 0.6f, (lower - 1) * space, Palette.Ink)
        key(fifths, left + space * 3.7f)
        drawLine(Palette.Ink, Offset(left, (upper - 2) * space), Offset(left, (lower + 2) * space), thin * 2)
    }

    private fun DrawScope.key(fifths: Int, x: Float) {
        val steps = if (fifths > 0) SHARPS else FLATS
        for (i in 0 until Math.abs(fifths)) {
            val sign = Glyph.ACCIDENTALS.getValue(if (fifths > 0) 1 else -1)
            glyph(sign, x + i * space * 0.72f, (upper - steps[i] / 2f) * space, Palette.Ink)
            glyph(sign, x + i * space * 0.72f, (lower - (steps[i] - 2) / 2f) * space, Palette.Ink)
        }
    }

    private fun DrawScope.drawBar(bar: Bar, notes: List<PlayedNote>, origin: Float, time: Double, thin: Float, firstOnLine: Boolean = false) {
        val left = origin + (bar.x * space).toFloat()
        val right = left + (bar.width * space).toFloat()
        drawLine(Palette.Ink, Offset(right, (upper - 2) * space), Offset(right, (lower + 2) * space), thin)
        words("${bar.number}", Offset(left + space * 0.9f, (upper - 3.2f) * space), space * 1.3f, Palette.Ink.copy(alpha = 0.45f))

        var x = left + space * 0.8f
        if (bar.showKey) {
            if (!firstOnLine) key(bar.measure.fifths, x)
            x += (1 + Math.abs(bar.measure.fifths)) * space
        }
        if (bar.showMeter) for (middle in listOf(upper, lower)) {
            glyph(Glyph.digits(bar.measure.numerator), x, (middle - 1) * space, Palette.Ink)
            glyph(Glyph.digits(bar.measure.denominator), x, (middle + 1) * space, Palette.Ink)
        }

        for (staff in 0..1) {
            val middle = if (staff == 0) upper else lower
            for (r in bar.rests[staff]) {
                val y = if (r.value == 1) middle - 1 else middle
                glyph(Glyph.RESTS.getValue(r.value), origin + (r.x * space).toFloat(), y * space, Palette.Ink.copy(alpha = 0.7f))
            }
            val beams = bar.chords[staff].filter { it.beam >= 0 }.groupBy { it.beam }.mapValues { (_, group) -> drawBeams(group, middle, origin) }
            for (c in bar.chords[staff]) drawChord(c, beams[c.beam] ?: stemEnd(c, middle), staff, middle, notes, origin, time, thin)
        }
    }

    private fun stemX(c: Chord, origin: Float) = origin + (c.x * space).toFloat() + if (c.stemUp) space * 1.12f else space * 0.06f

    private fun stemEnd(c: Chord, middle: Float): Float {
        val far = if (c.stemUp) c.heads.last().step else c.heads.first().step
        val end = middle - far / 2f + if (c.stemUp) -3.5f else 3.5f
        // Stems of notes far from the staff reach back to the middle line.
        return if (c.stemUp) minOf(end, middle) else maxOf(end, middle)
    }

    /** Returns the height of the beam, in staff spaces. */
    private fun DrawScope.drawBeams(group: List<Chord>, middle: Float, origin: Float): Float {
        val up = group[0].stemUp
        val y = group.map { stemEnd(it, middle) }.let { if (up) it.min() else it.max() }
        val thick = space * 0.5f
        val inward = if (up) 1f else -1f
        for (level in 0..2) {
            val need = 8 shl level
            var i = 0
            while (i < group.size) {
                if (group[i].value < need) {
                    i++
                    continue
                }
                var j = i
                while (j + 1 < group.size && group[j + 1].value >= need) j++
                val from = stemX(group[i], origin)
                val to = if (j > i) stemX(group[j], origin) else from + space * if (i == 0) 1.1f else -1.1f
                val top = y * space + level * inward * space * 0.75f - if (up) 0f else thick
                drawRect(Palette.Ink, Offset(minOf(from, to) - space * 0.06f, top), Size(Math.abs(to - from) + space * 0.12f, thick))
                i = j + 1
            }
        }
        for (c in group) {
            val near = if (up) c.heads.first().step else c.heads.last().step
            drawLine(Palette.Ink, Offset(stemX(c, origin), (middle - near / 2f) * space), Offset(stemX(c, origin), y * space), space * 0.13f)
        }
        return y
    }

    private fun DrawScope.drawChord(c: Chord, stemTip: Float, staff: Int, middle: Float, notes: List<PlayedNote>, origin: Float, time: Double, thin: Float) {
        val x = origin + (c.x * space).toFloat()
        val low = c.heads.first().step
        val high = c.heads.last().step
        for (s in (6..high step 2) + (-6 downTo low step 2)) {
            val y = (middle - s / 2f) * space
            drawLine(Palette.Ink.copy(alpha = 0.7f), Offset(x - space * 0.4f, y), Offset(x + space * 1.6f, y), thin)
        }
        if (c.value > 1 && c.beam < 0) {
            val sx = stemX(c, origin)
            val near = if (c.stemUp) low else high
            drawLine(Palette.Ink, Offset(sx, (middle - near / 2f) * space), Offset(sx, stemTip * space), space * 0.13f)
            (if (c.stemUp) Glyph.FLAG_UP else Glyph.FLAG_DOWN)[c.value]?.let { glyph(it, sx, stemTip * space, Palette.Ink) }
        }
        var previous: Head? = null
        var accidentals = 0
        for (h in c.heads) {
            val note = notes[h.index]
            val y = (middle - h.step / 2f) * space
            // Neighbouring notes can't share a side of the stem.
            val aside = previous != null && h.step - previous.step == 1
            val sounding = time >= note.note.start - 0.02 && time < maxOf(note.note.end, note.note.start + 0.12)
            val color = when {
                note.hand == null -> Palette.Trouble
                sounding -> if (staff == 0) SOUNDING_RIGHT else SOUNDING_LEFT
                else -> Palette.Ink
            }
            val hx = x + if (aside) space * 1.1f else 0f
            glyph(Glyph.HEADS[c.value] ?: Glyph.BLACK_HEAD, hx, y, color)
            val accidental = h.accidental
            if (accidental != null) {
                glyph(Glyph.ACCIDENTALS.getValue(accidental.coerceIn(-2, 2)), x - space * (1.2f + 0.9f * (accidentals % 2)), y, color)
                accidentals++
            }
            if (c.dots > 0) drawCircle(color, space * 0.2f, Offset(hx + space * 1.7f, y - if (h.step % 2 == 0) space * 0.5f else 0f))
            if (h.tiedToNext || h.isContinuation) tie(hx, y, c.stemUp, h)
            previous = if (aside) null else h
        }
        val fingers = c.heads.filter { it.finger > 0 }.map { it.finger }
        for ((i, f) in (if (staff == 0) fingers else fingers.reversed()).withIndex()) {
            // Clear of the notes, the stem and the beam.
            val y = if (staff == 0) {
                val top = minOf(middle - high / 2f - 1.5f, middle - 3.2f, if (c.stemUp && c.value > 1) stemTip - 1.1f else 99f)
                top - i * 1.55f
            } else {
                val bottom = maxOf(middle - low / 2f + 1.5f, middle + 3.2f, if (!c.stemUp && c.value > 1) stemTip + 1.1f else -99f)
                bottom + i * 1.55f
            }
            words("$f", Offset(x + space * 0.6f, y * space), space * 1.5f, if (staff == 0) SOUNDING_RIGHT else SOUNDING_LEFT)
        }
    }

    private fun DrawScope.tie(x: Float, y: Float, stemUp: Boolean, h: Head) {
        val bend = if (stemUp) 1f else -1f
        val from = if (h.isContinuation) x - space * 2f else x + space * 1.3f
        val to = if (h.isContinuation) x - space * 0.2f else x + space * 3.2f
        val path = Path().apply {
            moveTo(from, y + bend * space * 0.6f)
            quadraticTo((from + to) / 2, y + bend * space * 1.2f, to, y + bend * space * 0.6f)
        }
        drawPath(path, Palette.Ink, style = Stroke(space * 0.16f))
    }

    private companion object {
        val SHARPS = intArrayOf(4, 1, 5, 2, -1, 3, 0)
        val FLATS = intArrayOf(0, 3, -1, 2, -2, 1, -3)
        val SOUNDING_RIGHT = Color(0xFF0B8A62)
        val SOUNDING_LEFT = Color(0xFFB36A00)
    }
}
