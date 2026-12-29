package com.manello.piano.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.TextMeasurer
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.manello.core.Bar
import com.manello.core.Chord
import com.manello.core.Engraver
import com.manello.core.Clef
import com.manello.core.Curve
import com.manello.core.Hand
import com.manello.core.Harmony
import com.manello.core.Ink
import com.manello.core.Line
import com.manello.core.Rule
import com.manello.core.PlayedNote
import com.manello.core.Score
import com.manello.core.TempoMap
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlin.math.floor

/** Where the music plays, as a part of the width. */
private fun playheadOf(style: SheetStyle) = if (style == SheetStyle.LIGHT) 0.42f else 0.3f

/** Room for the names of the chords above everything else, in staff spaces. */
private const val CHORD_ROOM = 2.7f

/**
 * What of the [score] is at the playhead. Notes lie unevenly on the page, so following them exactly would speed up and
 * slow down all the time. This looks a little back and ahead, and the sheet glides.
 */
private fun glide(score: Score, tempo: TempoMap, time: Double): Double {
    val reach = minOf(0.45, time)
    if (reach <= 0) return score.xAt(tempo.toBeats(time))
    var sum = 0.0
    for (i in -5..5) sum += score.xAt(tempo.toBeats(time + reach * i / 6)) * (6 - Math.abs(i))
    return sum / 36
}

/** Seconds that the name of a chord flies. */
private const val FLIGHT = 1.2f

/** Where the two staves sit, in staff spaces from the top. High and low notes push them apart. */
private class Frame(val upper: Float, val lower: Float, val height: Float) {
    companion object {
        private fun of(above: Double, between: Double, below: Double): Frame {
            val upper = above.toFloat().coerceAtLeast(4.4f) + 0.7f
            val lower = upper + between.toFloat().coerceAtLeast(8f) + 0.8f
            return Frame(upper, lower, lower + below.toFloat().coerceAtLeast(3.6f) + 0.7f)
        }

        fun of(bars: List<Bar>) = of(bars.maxOfOrNull { it.above[0] } ?: 3.0, bars.maxOfOrNull { it.below[0] + it.above[1] } ?: 6.0, bars.maxOfOrNull { it.below[1] } ?: 3.0)

        /** Room for most of the bars. */
        fun usual(bars: List<Bar>): Frame {
            fun most(of: (Bar) -> Double) = bars.map(of).sorted().let { if (it.isEmpty()) 3.0 else it[(it.size - 1) * 4 / 5] }
            return of(most { it.above[0] }, most { it.below[0] + it.above[1] }, most { it.below[1] })
        }

        fun mix(a: Frame, b: Frame, u: Float) = Frame(a.upper + (b.upper - a.upper) * u, a.lower + (b.lower - a.lower) * u, a.height + (b.height - a.height) * u)
    }

    /** Room above for the names of the chords. */
    fun raised(by: Float) = Frame(upper + by, lower + by, height + by)

    fun atLeast(o: Frame): Frame {
        val upper = maxOf(upper, o.upper)
        val lower = upper + maxOf(lower - this.upper, o.lower - o.upper)
        return Frame(upper, lower, lower + maxOf(height - this.lower, o.height - o.lower))
    }
}

/** The frame of the sliding line. One very high note must not make the whole piece small, so it only gives way around it. */
private class Frames(private val bars: List<Bar>, room: Float) {
    private val frames = Frame.usual(bars).let { usual -> bars.indices.map { i -> Frame.of(bars.subList(maxOf(0, i - 2), minOf(bars.size, i + 5))).atLeast(usual).raised(room) } }

    fun at(x: Double): Frame {
        if (frames.isEmpty()) return Frame.of(bars).raised(CHORD_ROOM)
        val i = bars.binarySearchBy(x) { it.x }.let { if (it >= 0) it else -it - 2 }.coerceIn(0, bars.size - 1)
        val u = ((x - bars[i].x) / bars[i].width).toFloat().coerceIn(0f, 1f)
        return Frame.mix(frames[i], frames[minOf(i + 1, frames.size - 1)], u * u * (3 - 2 * u))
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
    playhead: Float? = null,
) {
    val measurer = rememberTextMeasurer(cacheSize = 256)
    val look = LocalStageLook.current
    val frames = remember(score, look.namesChords) { Frames(score.bars, if (look.namesChords) CHORD_ROOM else 0f) }
    val harmonies = harmoniesOf(score, look)
    val dance = remember(score, notes, look.sheet) { if (look.sheet == SheetStyle.LIGHT) Dance(score, notes, tempo) else null }
    val brush = remember(musicFont, measurer, score, look, harmonies) { SheetBrush(measurer, musicFont, look, tempo, score, harmonies, dance) }
    val now by rememberUpdatedState(time)
    val seek by rememberUpdatedState(onSeek)

    // Never underneath the clefs, which stay in place on the left.
    fun playheadAt(width: Float, space: Float) = maxOf(width * (playhead ?: playheadOf(look.sheet)), (Engraver.HEADER.toFloat() + 1.5f) * space)

    Canvas(
        modifier
            .pointerInput(score) {
                detectHorizontalDragGestures { change, dx ->
                    change.consume()
                    val x = score.xAt(tempo.toBeats(now()))
                    seek(tempo.toSeconds(score.beatAt(x - dx / (size.height / frames.at(x).height))))
                }
            }
            .pointerInput(score) {
                detectTapGestures { at ->
                    val x = score.xAt(tempo.toBeats(now()))
                    val space = size.height / frames.at(x).height
                    seek(tempo.toSeconds(score.beatAt(x + (at.x - playheadAt(size.width.toFloat(), space)) / space)))
                }
            },
    ) {
        val t = time()
        val x = glide(score, tempo, t)
        brush.frame = frames.at(x)
        val space = size.height / brush.frame.height
        with(brush) {
            ground(isStrip = true)
            drawLine(notes, x, playheadAt(size.width, space), space, t)
        }
    }
}

/** The names of the chords, found away from the screen. A long piece has thousands. */
@Composable
private fun harmoniesOf(score: Score, look: StageLook) = produceState(emptyList<Harmony>(), score, look.namesChords) {
    value = if (look.namesChords) withContext(Dispatchers.Default) { score.harmonies } else emptyList()
}.value

private val StageLook.namesChords get() = sheet == SheetStyle.LIGHT && hasChords

/** The sliding score for pictures that are not on the screen. */
internal class SheetStrip(private val score: Score, private val notes: List<PlayedNote>, private val tempo: TempoMap, measurer: TextMeasurer, musicFont: FontFamily, private val look: StageLook) {
    private val frames = Frames(score.bars, if (look.namesChords) CHORD_ROOM else 0f)
    private val brush = SheetBrush(measurer, musicFont, look, tempo, score, if (look.namesChords) score.harmonies else emptyList(), if (look.sheet == SheetStyle.LIGHT) Dance(score, notes, tempo) else null)

    /** Fills all of the space. */
    fun DrawScope.draw(time: Double) {
        val x = glide(score, tempo, maxOf(0.0, time))
        brush.frame = frames.at(x)
        val space = size.height / brush.frame.height
        val playhead = maxOf(size.width * playheadOf(look.sheet), (Engraver.HEADER.toFloat() + 1.5f) * space)
        with(brush) {
            ground(isStrip = true)
            drawLine(notes, x, playhead, space, time)
        }
    }
}

/** The score as lines on a page. Scrolls by hand, and turns itself while the song plays. */
@Composable
fun SheetPage(
    natural: Score,
    notes: List<PlayedNote>,
    tempo: TempoMap,
    time: () -> Double,
    isPlaying: Boolean,
    musicFont: FontFamily,
    onSeek: (Double) -> Unit,
    modifier: Modifier = Modifier,
    /** Two fingers make the notes larger or smaller. */
    onZoom: (Float) -> Unit = {},
) {
    val measurer = rememberTextMeasurer(cacheSize = 512)
    val look = LocalStageLook.current
    val lights = look.sheet == SheetStyle.LIGHT
    val density = LocalDensity.current
    var pinch by remember { mutableFloatStateOf(1f) }
    val zoom by rememberUpdatedState(look.zoom)
    val change by rememberUpdatedState(onZoom)
    BoxWithConstraints(modifier.background(if (lights) Palette.Night.copy(alpha = 0.36f) else Palette.Paper).clipToBounds().pointerInput(Unit) {
        awaitEachGesture {
            awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
            do {
                val event = awaitPointerEvent(PointerEventPass.Initial)
                if (event.changes.count { it.pressed } >= 2) {
                    pinch = (zoom * pinch * event.calculateZoom()).coerceIn(StageLook.ZOOM) / zoom
                    event.changes.forEach { it.consume() }
                }
            } while (event.changes.any { it.pressed })
            if (pinch != 1f) change(zoom * pinch)
            pinch = 1f
        }
    }) {
        // Whole pixels between the lines of a staff, so that every line is as sharp as the screen can draw it.
        val usual = with(density) { Math.round((if (maxWidth > 700.dp) BIG_SPACE else SPACE).toPx() * look.zoom).coerceAtLeast(3).toDp() }
        val room = maxWidth / usual - 2
        val page = remember(natural, room) { Engraver.page(natural, room.toDouble()) }
        val score = page.score
        val systems = page.lines
        val harmonies = harmoniesOf(score, look)
        val dance = remember(score, notes, lights) { if (lights) Dance(score, notes, tempo) else null }
        val current by remember(systems) {
            derivedStateOf {
                val beat = tempo.toBeats(time()) + 1e-6
                systems.indexOfLast { it.first().measure.beat <= beat }.coerceAtLeast(0)
            }
        }
        val list = remember(systems) { LazyListState(current) }
        LaunchedEffect(current, isPlaying) { if (isPlaying) list.animateScrollToItem(current) }

        LazyColumn(state = list, modifier = Modifier.fillMaxSize().graphicsLayer {
            transformOrigin = TransformOrigin(0.5f, 0f)
            scaleX = pinch
            scaleY = pinch
        }, contentPadding = PaddingValues(vertical = usual * 2)) {
            itemsIndexed(systems) { i, bars ->
                val frame = remember(bars, look.namesChords) { Frame.of(bars).raised(if (look.namesChords) CHORD_ROOM else 0f) }
                val brush = remember(musicFont, measurer, frame, look, harmonies) { SheetBrush(measurer, musicFont, look, tempo, score, harmonies, dance).also { it.frame = frame } }
                val needed = Engraver.HEADER + bars.sumOf { it.width }
                // One crowded bar can be wider than the screen. Shrink that line to fit.
                val space = usual * minOf(1.0, (room / needed)).toFloat()
                Canvas(
                    Modifier.fillMaxWidth().height(space * frame.height).pointerInput(bars) {
                        detectTapGestures { at ->
                            val x = bars[0].x + at.x / space.toPx() - Engraver.HEADER - 1.4
                            onSeek(tempo.toSeconds(score.beatAt(x).coerceAtMost(bars.last().measure.let { it.beat + it.beats } - 1e-3)))
                        }
                    },
                ) {
                    // Only the line being played has to be redrawn for every frame.
                    val t = if (i == current) time() else if (i < current) Double.MAX_VALUE else -1.0
                    val x = if (i == current) score.xAt(tempo.toBeats(t)) else null
                    with(brush) { drawSystem(bars, notes, x, space.toPx(), t) }
                }
            }
        }
    }
}

/** The gap between two lines of a staff when only the sheet shows, on a phone and on a tablet. */
private val SPACE = 7.dp
private val BIG_SPACE = 8.5.dp

/** The notes of the animated sheet. */
private val CHALK = Color(0xFFFCFAF4)

private val BOLD = TextStyle(fontWeight = FontWeight.Bold)
private val TEMPO = TextStyle(fontFamily = FontFamily.Serif, fontWeight = FontWeight.Bold)
private val MANNER = TextStyle(fontFamily = FontFamily.Serif, fontStyle = FontStyle.Italic, fontWeight = FontWeight.Medium)

private class SheetBrush(
    private val text: TextMeasurer, private val font: FontFamily, look: StageLook, private val tempo: TempoMap, private val score: Score,
    private val harmonies: List<Harmony>, private val dance: Dance?,
) {
    private val lights = look.sheet == SheetStyle.LIGHT
    private val colours = look.colours
    var frame = Frame.of(emptyList())
    private val upper get() = frame.upper
    private val lower get() = frame.lower
    private var space = 1f
    private var time = 0.0
    private var now = 0.0
    private lateinit var notes: List<PlayedNote>
    private val path = Path()

    /** Notes of the sliding line come in and go out softly between these. */
    private var fadeFrom = 0f
    private var fadeTo = Float.MAX_VALUE

    /** On a whole pixel, for sharp lines. */
    private fun middle(staff: Int) = Math.round((if (staff == 0) upper else lower) * space).toFloat()
    private fun s(x: Double) = (x * space).toFloat()

    /** What is printed is black on paper, and white on a picture. */
    private fun pen(x: Float = Float.NaN, alpha: Float = 1f) = if (!lights) Palette.Ink.copy(alpha = alpha) else CHALK.copy(alpha = alpha * near(x))

    private fun near(x: Float) = if (x.isNaN() || fadeTo == Float.MAX_VALUE) 1f else
        (((x - fadeFrom) / (space * 5)).coerceIn(0f, 1f) * ((fadeTo - x) / (space * 5)).coerceIn(0f, 1f))

    private fun Color.faded(x: Float) = if (lights) copy(alpha = alpha * near(x)) else this

    /** Behind the music: paper, or some shade over the picture. */
    fun DrawScope.ground(isStrip: Boolean) {
        if (!lights) drawRect(Palette.Paper)
        else if (isStrip) drawRect(Brush.verticalGradient(0f to Color.Transparent, 0.3f to Palette.Night.copy(alpha = 0.3f), 0.7f to Palette.Night.copy(alpha = 0.26f), 1f to Color.Transparent))
    }

    /** Draws a music glyph with its origin at [x], [y]. Music fonts are four spaces to the em. */
    private fun DrawScope.glyph(value: String, x: Float, y: Float, color: Color, scale: Float = 1f, isCentred: Boolean = false) {
        val laid = text.measure(value, TextStyle(fontFamily = font, fontSize = (space * 4 * scale).toSp()), softWrap = false)
        drawText(laid, color, topLeft = Offset(if (isCentred) x - laid.size.width / 2f else x, y - laid.firstBaseline))
    }

    private fun DrawScope.words(value: String, center: Offset, size: Float, color: Color, look: TextStyle = BOLD) {
        val laid = text.measure(value, look.copy(fontSize = size.toSp()), softWrap = false)
        drawText(laid, color, topLeft = Offset(center.x - laid.size.width / 2f, center.y - laid.size.height / 2f))
    }

    /** The music stays inside its strip. Names of chords fly out of it. */
    fun DrawScope.drawLine(notes: List<PlayedNote>, seen: Double, playhead: Float, space: Float, time: Double) {
        clipRect { drawMusic(notes, seen, playhead, space, time) }
        flights(playhead)
    }

    private fun DrawScope.drawMusic(notes: List<PlayedNote>, seen: Double, playhead: Float, space: Float, time: Double) {
        val now = score.xAt(tempo.toBeats(time))
        begin(notes, space, time, now)
        val origin = playhead - s(seen)
        val left = maxOf(0f, origin)
        val width = Engraver.HEADER.toFloat() * space
        if (lights) {
            fadeFrom = left + width - space
            fadeTo = size.width + space * 2
            // Unbroken from the clefs to the far end, so that notes slide away under the key signature.
            staves(left, minOf(size.width, origin + s(score.width)))
        }
        val from = (-origin / space - 6).toDouble()
        val to = ((size.width - origin) / space + 6).toDouble()
        clipRect(left = if (lights) left + width - space else 0f) {
            if (!lights) staves(maxOf(0f, origin), minOf(size.width, origin + s(score.width)))
            if (dance != null) with(dance) { drawGlow(time, origin, space, middles(), colours) } else highlight(origin + s(now))
            for (bar in score.bars) {
                if (bar.x + bar.width < from) continue
                if (bar.x > to) break
                drawBar(bar, origin, isLast = bar === score.bars.last())
            }
            across(score, from, to, origin)
            names(from, to, origin, flies = true)
        }
        if (dance != null) with(dance) { drawLights(time, origin, space, middles(), colours) }

        // Clefs and key signature stay in view at the left edge.
        // They belong to the music that slides under them, not to what sounds further right.
        val edge = ((left + width - origin) / space).toDouble()
        val at = score.bars.indexOfLast { it.x <= edge }.coerceAtLeast(0)
        val current = score.bars.getOrNull(at)
        if (!lights) drawRect(Palette.Paper, Offset(left, 0f), Size(width, size.height))
        fadeTo = Float.MAX_VALUE
        header(current, maxOf(current?.measure?.beat ?: 0.0, score.beatAt(edge)), left, width, score.bars.getOrNull(at - 1), ((edge - (current?.x ?: 0.0)) / 4).toFloat().coerceIn(0f, 1f), hasLines = !lights)
        if (!lights) drawLine(Palette.Ink.copy(alpha = 0.12f), Offset(left + width, 0f), Offset(left + width, size.height), thin)
    }

    fun DrawScope.drawSystem(bars: List<Bar>, notes: List<PlayedNote>, now: Double?, space: Float, time: Double) {
        begin(notes, space, time, now ?: if (time < 0) Double.NEGATIVE_INFINITY else Double.POSITIVE_INFINITY)
        val left = space * 1.4f
        val header = Engraver.HEADER.toFloat() * space
        val origin = left + header - s(bars[0].x)
        val end = origin + s(bars.last().x + bars.last().width)
        val last = bars.last().x + bars.last().width
        staves(left + header, end)
        if (now != null) if (dance != null) with(dance) { drawGlow(time, origin, space, middles(), colours) } else highlight(origin + s(now))
        header(bars[0], bars[0].measure.beat, left, header)
        for ((i, bar) in bars.withIndex()) drawBar(bar, origin, isLast = bar === score.bars.last(), isPage = true, isFirstOnLine = i == 0)
        // Curves that go on in the next line leave here at the edge, and come in there behind the clefs.
        clipRect(left = left + header - space * 0.6f, right = end + space * 0.4f) { across(score, bars[0].x, last, origin) }
        names(bars[0].x, last - 0.5, origin, flies = false)
        if (now != null && dance != null) with(dance) { drawLights(time, origin, space, middles(), colours, bars[0].x, last) }
    }

    private fun middles() = floatArrayOf(middle(0), middle(1))

    /** The chords above the upper staff. On the sliding line a name takes off when its chord sounds, see [flights]. */
    private fun DrawScope.names(from: Double, to: Double, origin: Float, flies: Boolean) {
        val big = maxOf(space * 2.05f, if (flies) 0f else 12.sp.toPx())
        val y = space * 1.5f
        var free = Float.NEGATIVE_INFINITY
        var i = harmonies.binarySearchBy(from) { score.xAt(it.beat) }.let { if (it >= 0) it else -it - 1 }
        while (i < harmonies.size) {
            val h = harmonies[i++]
            val place = score.xAt(h.beat)
            if (place > to) break
            val x = origin + s(place)
            val start = tempo.toSeconds(h.beat)
            val age = (time - start).toFloat()
            val laid = text.measure(h.name, MANNER.copy(fontSize = big.toSp()), softWrap = false)
            if (flies && age > 0) continue
            if (x < free) continue
            free = x + laid.size.width + space * 0.6f
            val isNow = age >= 0 && time < tempo.toSeconds(h.end)
            drawText(laid, if (isNow) colours.light(Hand.RIGHT, start) else pen(x, 0.92f), Offset(x, y - laid.size.height / 2f))
        }
    }

    /** Names of chords on their way up from the [playhead]. They fade out in the air, and nothing cuts them off. */
    private fun DrawScope.flights(playhead: Float) {
        val big = space * 2.05f
        var i = harmonies.binarySearchBy(tempo.toBeats(time)) { it.beat }.let { if (it >= 0) it else -it - 2 }
        while (i >= 0) {
            val h = harmonies[i--]
            val start = tempo.toSeconds(h.beat)
            val u = (time - start).toFloat() / FLIGHT
            if (u >= 1) break
            if (u <= 0) continue
            val laid = text.measure(h.name, MANNER.copy(fontSize = big.toSp()), softWrap = false)
            val color = lerp(colours.light(Hand.RIGHT, start), Color.White, 0.35f * (1 - u)).copy(alpha = 1 - u * u)
            // It starts right where it stood on the sheet.
            val x = playhead + s(score.xAt(h.beat) - glide(score, tempo, start))
            withTransform({
                translate(x + space * 1.6f * u, space * 1.5f - space * 3.4f * u * u)
                rotate(-16f * u, Offset.Zero)
                scale(1 + 0.25f * u, 1 + 0.25f * u, Offset.Zero)
            }) { drawText(laid, color, Offset(0f, -laid.size.height / 2f)) }
        }
    }

    private val thin get() = maxOf(1f, Math.round(space * 0.13f).toFloat())

    private fun begin(notes: List<PlayedNote>, space: Float, time: Double, now: Double) {
        this.notes = notes
        this.space = space
        this.time = time
        this.now = now
        fadeTo = Float.MAX_VALUE
    }

    /** Lines on whole pixels. */
    private fun DrawScope.staves(from: Float, to: Float) {
        if (to <= from) return
        val brush = if (fadeTo == Float.MAX_VALUE) SolidColor(pen(alpha = if (lights) 0.6f else 0.68f))
        else Brush.horizontalGradient(0f to CHALK.copy(alpha = 0.6f), 1 - 5 * space / (fadeTo - fadeFrom) to CHALK.copy(alpha = 0.6f), 1f to CHALK.copy(alpha = 0f), startX = fadeFrom, endX = fadeTo)
        for (staff in 0..1) for (line in -2..2) {
            val y = Math.round(middle(staff) + line * space - thin / 2).toFloat()
            drawRect(brush, Offset(from, y), Size(to - from, thin))
        }
    }

    private fun DrawScope.highlight(x: Float) =
        drawRect(colours.of(Hand.RIGHT, time).copy(alpha = 0.28f), Offset(x - space * 0.4f, 0f), Size(space * 2.2f, size.height))

    /** A new key signature takes over from the one of the bar [before] little by little, as far as [part]. */
    private fun DrawScope.header(bar: Bar?, beat: Double, left: Float, width: Float, before: Bar? = null, part: Float = 1f, hasLines: Boolean = true) {
        if (hasLines) staves(left, left + width)
        val old = before?.measure?.fifths
        val new = bar?.measure?.fifths ?: 0
        for (staff in 0..1) {
            val clef = score.clefAt(staff, beat)
            clef(clef, left + space * 0.6f, staff, 1f)
            if (old != null && old != new && part < 1) {
                key(old, left + space * 3.9f, staff, clef, alpha = 1 - part)
                key(new, left + space * 3.9f, staff, clef, alpha = part)
            } else key(new, left + space * 3.9f, staff, clef)
        }
        drawLine(pen(), Offset(left, middle(0) - 2 * space), Offset(left, middle(1) + 2 * space), thin * 1.6f)
        // The brace stretches over both staves.
        val tall = (lower - upper + 4) * space
        if (left > space) withTransform({ translate(left - space * 1.3f, middle(1) + 2 * space); scale(2.6f, tall / (space * 4), Offset.Zero) }) { glyph(BRACE, 0f, 0f, pen()) }
    }

    private fun DrawScope.clef(clef: Clef, x: Float, staff: Int, scale: Float) =
        if (clef == Clef.TREBLE) glyph(TREBLE, x, middle(staff) + space, pen(x), scale) else glyph(BASS, x, middle(staff) - space, pen(x), scale)

    private fun DrawScope.key(fifths: Int, x: Float, staff: Int, clef: Clef, isTakenBack: Boolean = false, alpha: Float = 1f) {
        val steps = if (fifths > 0) SHARPS else FLATS
        val sign = ACCIDENTALS.getValue(if (isTakenBack) 0 else if (fifths > 0) 1 else -1)
        for (i in 0 until Math.abs(fifths)) {
            val step = steps[i] - if (clef == Clef.BASS) 2 else 0
            glyph(sign, x + i * space * if (fifths > 0) 0.98f else 0.88f, middle(staff) - step / 2f * space, pen(x, alpha), KEY_SCALE)
        }
    }

    private fun DrawScope.drawBar(bar: Bar, origin: Float, isLast: Boolean, isPage: Boolean = false, isFirstOnLine: Boolean = false) {
        val left = origin + s(bar.x)
        val right = left + s(bar.width)
        val top = middle(0) - 2 * space
        val bottom = middle(1) + 2 * space
        val since = tempo.toSeconds(bar.measure.beat)
        if (isLast) {
            // The piece ends with a thin line and a thick one.
            drawLine(pen(right), Offset(right - space * 0.95f, top), Offset(right - space * 0.95f, bottom), thin)
            drawRect(pen(right), Offset(right - space * 0.5f, top), Size(space * 0.5f, bottom - top))
        } else if (!bar.measure.goesOn) drawLine(pen(right), Offset(right, top), Offset(right, bottom), thin)
        if (isFirstOnLine || !isPage && bar.number > 1 && bar.measure.before == 0.0) words("${bar.number}", Offset(left + space * 0.4f, middle(0) + s(bar.numberY)), space * 1.25f, pen(left, 0.55f))

        for (staff in 0..1) {
            var x = left + space * 1.1f
            if (bar.showKey) {
                val fifths = if (bar.oldFifths != 0) bar.oldFifths else bar.measure.fifths
                val clef = clefNow(bar, staff)
                if (!isFirstOnLine) key(fifths, x, staff, clef, isTakenBack = bar.oldFifths != 0)
                x += (0.6f + Math.abs(fifths)) * space
            }
            if (bar.showMeter) {
                val wide = maxOf(digits(bar.measure.numerator).length, digits(bar.measure.denominator).length) * 0.85f * space
                glyph(digits(bar.measure.numerator), x + wide, middle(staff) - space, pen(x), isCentred = true)
                glyph(digits(bar.measure.denominator), x + wide, middle(staff) + space, pen(x), isCentred = true)
            }
            for ((at, clef) in bar.clefs[staff]) clef(clef, origin + s(at), staff, 0.78f)
            for (r in bar.rests[staff]) {
                val rx = origin + s(r.x)
                val y = middle(staff) + s(r.y)
                glyph(RESTS.getValue(r.value.coerceAtMost(128)), rx, y, pen(rx))
                repeat(r.dots) { drawCircle(pen(rx), space * 0.2f, Offset(rx + space * (1.65f + 0.6f * it), y - space * 0.5f)) }
            }
            for (b in bar.beams[staff]) {
                val y = middle(staff)
                path.reset()
                path.moveTo(origin + s(b.x1), y + s(b.y1))
                path.lineTo(origin + s(b.x2), y + s(b.y2))
                path.lineTo(origin + s(b.x2), y + s(b.y2 + b.thick))
                path.lineTo(origin + s(b.x1), y + s(b.y1 + b.thick))
                path.close()
                val x1 = origin + s(b.x1)
                val x2 = origin + s(b.x2)
                drawPath(path, if (fadeTo == Float.MAX_VALUE || x1 > fadeFrom + 5 * space && x2 < fadeTo - 5 * space) SolidColor(pen()) else Brush.horizontalGradient(listOf(pen(x1), pen(x2)), x1, x2))
                // A beam takes on colour as far as its notes have been played.
                if (lights && b.x1 <= now) clipRect(right = minOf(size.width, maxOf(0f, origin + s(minOf(now, b.x2 + 1) + 0.1)))) {
                    val color = colours.light(HANDS[staff], since)
                    drawPath(path, if (x1 > fadeFrom + 5 * space || fadeTo == Float.MAX_VALUE) SolidColor(color) else Brush.horizontalGradient(listOf(color.faded(x1), color.faded(x2)), x1, x2))
                }
            }
            for (c in bar.chords[staff]) drawChord(c, staff, origin)
            for (sign in bar.signs[staff]) {
                val at = Offset(origin + s(sign.x), middle(staff) + s(sign.y))
                when (sign.ink) {
                    Ink.MUSIC -> glyph(sign.text, at.x, at.y, pen(at.x), isCentred = true)
                    Ink.SMALL_MUSIC -> glyph(sign.text, at.x, at.y, pen(at.x), 0.7f, isCentred = true)
                    Ink.NUMBER -> glyph(sign.text.map { '\uE880' + (it - '0') }.joinToString(""), at.x, at.y + space * 0.72f, pen(at.x), isCentred = true)
                    Ink.FINGER, Ink.SMALL_FINGER -> words(sign.text, at, space * if (sign.ink == Ink.FINGER) 1.5f else 1.1f, if (lights) colours.light(sign.hand, since).faded(at.x) else colours.ink(sign.hand, since))
                    // As in print: a new tempo stands upright and bold, and how to play is in italics.
                    Ink.WORDS -> if (sign.text[0].isUpperCase()) words(sign.text, at, space * 1.85f, pen(at.x), TEMPO) else words(sign.text, at, space * 1.8f, pen(at.x), MANNER)
                }
            }
        }
        for (r in bar.rules) rule(r, origin)
    }

    /** The clef at the start of a bar: before any change inside it. */
    private fun clefNow(bar: Bar, staff: Int) = score.clefAt(staff, bar.measure.beat)

    private fun DrawScope.rule(r: Rule, origin: Float) {
        val y = middle(r.staff)
        val from = Offset(origin + s(r.x1), y + s(r.y1))
        val to = Offset(origin + s(r.x2), y + s(r.y2))
        when (r.line) {
            Line.PLAIN -> drawLine(pen((from.x + to.x) / 2), from, to, space * 0.14f)
            Line.DASHED -> {
                // An octave line can go on for many bars. Only the dashes in sight are drawn.
                val step = space * 1.2f
                val begin = if (from.x < -step) from.x + floor(-from.x / step) * step else from.x
                val end = minOf(to.x, size.width + step)
                if (end > begin || from.x == to.x) drawLine(pen(alpha = 0.9f), Offset(begin, from.y), Offset(end, to.y), space * 0.14f, pathEffect = PathEffect.dashPathEffect(floatArrayOf(space * 0.7f, space * 0.5f)))
            }
            Line.WAVE -> {
                path.reset()
                path.moveTo(from.x, from.y)
                var at = from.y
                var side = 1
                while (at < to.y) {
                    path.quadraticTo(from.x + side * space * 0.45f, at + space * 0.25f, from.x, at + space * 0.5f)
                    at += space * 0.5f
                    side = -side
                }
                drawPath(path, pen(from.x), style = Stroke(space * 0.17f))
            }
        }
    }

    /** What reaches over bar lines: ties, slurs, octave signs and loudness. */
    private fun DrawScope.across(score: Score, from: Double, to: Double, origin: Float) {
        for (r in score.spans) if (maxOf(r.x1, r.x2) >= from && minOf(r.x1, r.x2) <= to) rule(r, origin)
        for (c in score.curves) if (c.x2 >= from && c.x1 <= to) curve(c, origin)
    }

    /** A curve that swells from thin ends to a thick middle, as an engraver cuts it. */
    private fun DrawScope.curve(c: Curve, origin: Float) {
        val y = middle(c.staff)
        val x1 = origin + s(c.x1)
        val x2 = origin + s(c.x2)
        val y1 = y + s(c.y1)
        val y2 = y + s(c.y2)
        val run = x2 - x1
        val near = s(c.bend)
        val swell = Math.signum(near) * space * if (c.isTie) 0.3f else 0.36f
        val part = if (c.isTie) 0.28f else 0.3f
        val a = y1 + (y2 - y1) * part
        val b = y1 + (y2 - y1) * (1 - part)
        path.reset()
        path.moveTo(x1, y1)
        path.cubicTo(x1 + run * part, a + near + swell / 2, x2 - run * part, b + near + swell / 2, x2, y2)
        path.cubicTo(x2 - run * part, b + near - swell / 2, x1 + run * part, a + near - swell / 2, x1, y1)
        path.close()
        val ink = if (c.isTie && c.from >= 0) inkOf(c.from, c.staff, x1) else pen(alpha = 0.92f)
        val color = if (fadeTo == Float.MAX_VALUE || x1 > fadeFrom + 5 * space && x2 < fadeTo - 5 * space) SolidColor(ink) else {
            fun at(x: Float) = ink.copy(alpha = near(x))
            val a1 = maxOf(x1, fadeFrom)
            val a2 = minOf(x2, fadeTo).coerceAtLeast(a1 + 1)
            Brush.horizontalGradient(0f to at(a1), 0.12f to at(a1 + (a2 - a1) * 0.12f), 0.5f to at((a1 + a2) / 2), 0.88f to at(a1 + (a2 - a1) * 0.88f), 1f to at(a2), startX = a1, endX = a2)
        }
        drawPath(path, color)
        // Rounded ends, which also keep the tips from fading away on small screens.
        drawPath(path, color, style = Stroke(space * 0.1f, join = StrokeJoin.Round))
    }

    /** Notes light up in the colour of their staff while they sound. On the animated sheet they stay coloured. */
    private fun inkOf(index: Int, staff: Int, x: Float): Color {
        val note = notes[index]
        val start = note.note.start
        val isOver = time >= maxOf(score.endOf(index), start + 0.12)
        return when {
            note.hand == null -> Palette.Trouble.faded(x)
            time < start - 0.02 -> pen(x)
            lights -> lerp(colours.light(HANDS[staff], start), Color.White, if (isOver) 0f else 0.25f + 0.6f * (1 - (time - start).toFloat() / 0.3f).coerceIn(0f, 1f)).faded(x)
            isOver -> pen(x)
            else -> colours.ink(HANDS[staff], start)
        }
    }

    private fun DrawScope.drawChord(c: Chord, staff: Int, origin: Float) {
        val x = origin + s(c.x)
        val mid = middle(staff)
        val scale = c.scale.toFloat()
        val low = c.heads.first().step
        val high = c.heads.last().step
        val wide = c.heads.maxOf { it.dx } + c.headWidth
        val narrow = c.heads.minOf { it.dx }
        val stem = if (lights) inkOf(c.heads[0].index, staff, x) else pen(x)
        for (step in (6..high step 2) + (-6 downTo low step 2)) {
            val y = mid - step / 2f * space
            drawLine(pen(x, 0.8f), Offset(x + s(narrow - 0.38 * c.scale), y), Offset(x + s(wide + 0.38 * c.scale), y), thin * 1.25f)
        }
        if (c.value > 1) {
            val near = if (c.stemUp) low else high
            val sx = origin + s(c.stemX)
            // The stem meets the head at its side, a little above or below its middle.
            val foot = mid - near / 2f * space + (if (c.stemUp) -0.16f else 0.16f) * space * scale
            val tip = mid + s(c.tip)
            drawLine(stem, Offset(sx, foot), Offset(sx, tip), space * 0.12f)
            if (c.value >= 8 && !c.hasBeam) (if (c.stemUp) FLAG_UP else FLAG_DOWN)[c.value]?.let { glyph(it, sx - space * 0.06f, tip, stem, scale) }
            if (c.hasSlash) drawLine(stem, Offset(sx - space * 0.55f, tip + space * 1.45f), Offset(sx + space * 0.85f, tip + space * 0.45f), space * 0.12f)
        }
        for (h in c.heads) {
            val y = mid + s(h.y)
            val color = inkOf(h.index, staff, x)
            val hx = x + s(h.dx)
            glyph(HEADS[c.value] ?: BLACK_HEAD, hx, y, color, scale)
            h.accidental?.let { glyph(ACCIDENTALS.getValue(it.coerceIn(-2, 2)), x + s(h.accidentalX), y, color, scale) }
            // Dots go into the space above when the head is on a line.
            repeat(c.dots) { drawCircle(color, space * 0.2f, Offset(x + s(wide + 0.45 + 0.6 * it), y - if (h.step % 2 == 0) space * 0.5f else 0f)) }
        }
    }

    private companion object {
        val HANDS = arrayOf(Hand.RIGHT, Hand.LEFT)
        const val TREBLE = "\uE050"
        const val BASS = "\uE062"
        const val BRACE = "\uE000"
        const val BLACK_HEAD = "\uE0A4"
        const val KEY_SCALE = 1f
        val HEADS = mapOf(1 to "\uE0A2", 2 to "\uE0A3")
        val FLAG_UP = mapOf(8 to "\uE240", 16 to "\uE242", 32 to "\uE244", 64 to "\uE246", 128 to "\uE248")
        val FLAG_DOWN = mapOf(8 to "\uE241", 16 to "\uE243", 32 to "\uE245", 64 to "\uE247", 128 to "\uE249")
        val RESTS = mapOf(1 to "\uE4E3", 2 to "\uE4E4", 4 to "\uE4E5", 8 to "\uE4E6", 16 to "\uE4E7", 32 to "\uE4E8", 64 to "\uE4E9", 128 to "\uE4EA")
        val ACCIDENTALS = mapOf(-2 to "\uE264", -1 to "\uE260", 0 to "\uE261", 1 to "\uE262", 2 to "\uE263")
        fun digits(n: Int) = n.toString().map { '\uE080' + (it - '0') }.joinToString("")
        val SHARPS = intArrayOf(4, 1, 5, 2, -1, 3, 0)
        val FLATS = intArrayOf(0, 3, -1, 2, -2, 1, -3)
    }
}
