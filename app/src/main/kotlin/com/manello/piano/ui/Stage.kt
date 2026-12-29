package com.manello.piano.ui

import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.graphics.drawscope.inset
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.runtime.Composable
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.input.pointer.PointerId
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.TextMeasurer
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import com.manello.piano.BuildConfig
import com.manello.core.Camera
import com.manello.core.Duet
import com.manello.core.Hand
import com.manello.core.HandLook
import com.manello.core.HandPose
import com.manello.core.HandSize
import com.manello.core.KeySpan
import com.manello.core.Keyboard
import com.manello.core.NameStyle
import com.manello.core.Note
import com.manello.core.NoteLabels
import com.manello.core.PlayedNote
import com.manello.core.pitchName
import kotlin.math.pow

/** The hands that play everywhere in the app. */
val LocalHandLook = compositionLocalOf { HandLook() }

/** Everything the stage needs, worked out once per song. */
class StageScene(
    val notes: List<PlayedNote>, duration: Double, size: HandSize = HandSize.MEDIUM,
    /** Notes whose finger the user chose. */
    own: Set<Int> = emptySet(),
    /** Whether the key signature at a note has flats. */
    val isFlat: (Note) -> Boolean = { false },
    private val keys: List<KeySpan> = emptyList(),
) {
    /** The key the song is in at a time, like "C♯ minor", when that is clear. */
    fun keyAt(time: Double): String? = keys.lastOrNull { it.from <= time + 1e-3 }?.name

    val own: Set<PlayedNote> = own.mapNotNull { notes.getOrNull(it) }.toSet()
    private val duet = Duet(notes, size)
    val camera = Camera(notes.map { it.note }, duration)
    private val longest = notes.maxOfOrNull { it.note.duration } ?: 0.0

    private var last: Pair<Double, List<HandPose>>? = null

    /** Several layers ask for the same moment, so it is only worked out once. */
    fun hands(time: Double): List<HandPose> {
        last?.let { if (it.first == time) return it.second }
        return duet.at(time).also { last = time to it }
    }

    /** Notes that sound or start between two times. */
    inline fun forEachBetween(from: Double, to: Double, action: (PlayedNote) -> Unit) {
        for (i in firstIndex(from) until notes.size) {
            val n = notes[i]
            if (n.note.start > to) break
            if (n.note.end >= from) action(n)
        }
    }

    fun firstIndex(from: Double): Int {
        val i = notes.binarySearchBy(from - longest) { it.note.start }
        var at = if (i >= 0) i else -i - 1
        while (at > 0 && notes[at - 1].note.start >= from - longest) at--
        return at
    }
}

/** Seconds of music visible above the keys. Low windows show less, so short notes stay readable. */
private fun lookAhead(height: Dp) = (height / 145.dp).toDouble().coerceIn(1.1, 2.6)

private val WHITE = Color(0xFFF7F3EA)
private val BLACK = Color(0xFF1A1C23)

/** A key the player holds down. No hand means that the song does not want it here. */
class Held(val hand: Hand?, val finger: Int)

/** A key played freely. It rises from the keyboard like smoke. [to] is null while it is down. */
class Trail(val pitch: Int, val hand: Hand?, val finger: Int, val from: Double, var to: Double?, val velocity: Int = 80)

/** Falling notes above a keyboard, with both hands on the keys. */
@Composable
fun Stage(
    scene: StageScene,
    time: () -> Double,
    onSeek: (Double) -> Unit,
    onPress: (Int) -> Unit,
    onLift: (Int) -> Unit,
    modifier: Modifier = Modifier,
    /** Null leaves the hands out. */
    hands: (() -> List<HandPose>)? = { scene.hands(time()) },
    /** Keys the player holds down, by pitch. */
    held: () -> Map<Int, Held> = { emptyMap() },
    /** Keys the song waits for. */
    wanted: () -> Set<Int> = { emptySet() },
    trails: () -> List<Trail> = { emptyList() },
    /** Left edge and width to show in millimetres, given the smallest good width. */
    window: ((Double) -> Pair<Double, Double>)? = null,
    /** The keys and hands get more room than the notes: to play on the glass, and on low screens. */
    hasBigKeys: Boolean = false,
    labels: NoteLabels = NoteLabels(),
    /** A falling note was touched, by index in the scene. */
    onNote: ((Int) -> Unit)? = null,
    /** Shown where the notes fall, if it is a composer. */
    picture: String? = null,
    pictureStrength: Float = 0.5f,
    /** Height of the sheet above the stage that lets the picture and the first notes through. */
    above: Dp = 0.dp,
) {
    val text = rememberTextMeasurer(cacheSize = 64)
    val look = LocalStageLook.current
    val hasWatermark = LocalWatermark.current
    val touched = remember { mutableStateMapOf<Int, Int>() }
    BoxWithConstraints(modifier.drawWithContent { clipRect(top = -above.toPx()) { this@drawWithContent.drawContent() } }) {
        val density = LocalDensity.current
        val widthPx = with(density) { maxWidth.toPx() }
        // Keys stay wide enough to read a finger number on them.
        val minWidth = (maxWidth / if (maxWidth < 500.dp) 19.5.dp else 29.dp).toDouble().coerceAtMost(52.0) * Keyboard.WHITE_WIDTH
        fun view(t: Double) = window?.invoke(minWidth) ?: scene.camera.viewAt(t, minWidth)

        val widest = window?.invoke(minWidth)?.second ?: minWidth
        val keyHeight = minOf(keyboardHeight(maxHeight, hasBigKeys), maxWidth * (KEY_LENGTH / widest).toFloat())
        val handRoom = if (hands != null) keyHeight * (if (hasBigKeys) 0.8f else 1f) else 0.dp
        val top = maxHeight - keyHeight - handRoom

        // Keys get shorter when more of them are in view, so that hands keep their shape.
        val keyPx = with(density) { keyHeight.toPx() }
        fun frontAt(view: Pair<Double, Double>) = minOf(keyPx, (widthPx / view.second * KEY_LENGTH).toFloat())

        val ahead = lookAhead(top)

        ComposerBehind(picture, pictureStrength, Modifier.fillMaxWidth().height(top + above).offset(y = -above), melts = above > 0.dp)

        val now by rememberUpdatedState(time)
        val seek by rememberUpdatedState(onSeek)
        val touch by rememberUpdatedState(onNote)
        val peek = above * PEEK
        if (above > 0.dp) Canvas(Modifier.fillMaxWidth().height(peek).offset(y = -peek).graphicsLayer(compositingStrategy = CompositingStrategy.Offscreen).clipToBounds()) {
            drawPeek(top.toPx(), ahead) { drawFalling(scene, time(), it, view(time()), text, labels, look) }
        }
        Canvas(Modifier.fillMaxWidth().height(top).clipToBounds()) {
            val t = time()
            val v = view(t)
            drawStars(t, 0.8f)
            drawLanes(v)
            if (hasWatermark && BuildConfig.TESTER) drawBigWatermark(text)
            drawKeyName(scene.keyAt(t), text)
            drawMist(scene, trails(), t, v, look)
            drawFalling(scene, t, ahead, v, text, labels, look)
            drawRising(trails(), t, ahead, v, look)
            drawStrikes(scene, trails(), t, v, look)
            if (hasWatermark && !BuildConfig.TESTER) drawWatermark(text, Offset(size.width - 12.dp.toPx(), size.height - 40.dp.toPx()))
        }

        Canvas(Modifier.fillMaxWidth().height(keyHeight + handRoom).offset(y = top)) {
            val t = time()
            val v = view(t)
            drawKeyboard(scene, t, v, frontAt(v), touched, held(), wanted(), hands?.invoke(), text, labels, trails(), look)
        }

        if (hands != null) {
            val poses by rememberUpdatedState(hands)
            val skin = LocalHandLook.current
            // A hand that passes over the other rises above the far end of the keys.
            val reach = minOf(keyHeight * HAND_REACH, top)
            val reachPx = with(density) { reach.toPx() }
            AndroidView(
                ::HandsView, Modifier.fillMaxWidth().height(keyHeight + handRoom + reach).offset(y = top - reach),
                // Runs again whenever the time it reads moves on.
                update = { layer ->
                    val v = view(time())
                    val front = frontAt(v)
                    layer.show(HandsFrame(skin, v.first.toFloat(), (widthPx / v.second).toFloat(), front / KEY_LENGTH.toFloat(), front + reachPx, poses().map { shape(it, look.colours, time()) }))
                },
            )
            Canvas(Modifier.fillMaxWidth().height(keyHeight + handRoom).offset(y = top)) {
                val v = view(time())
                drawFingerNumbers(poses(), v, frontAt(v), text, look.colours, time())
            }
        }

        // Above the hands, which would keep every touch to themselves.
        Box(
            Modifier.fillMaxWidth().height(top).testTag("falling").pointerInput(scene, ahead) {
                detectVerticalDragGestures { change, dy ->
                    change.consume()
                    seek(now() + dy / size.height * ahead)
                }
            }.pointerInput(scene, ahead, onNote != null) {
                if (onNote != null) detectTapGestures { at -> noteAt(scene, now(), ahead, view(now()), at, size.width.toFloat(), size.height.toFloat(), 14.dp.toPx())?.let { touch?.invoke(it) } }
            },
        )

        val press by rememberUpdatedState(onPress)
        val lift by rememberUpdatedState(onLift)
        Box(
            Modifier.fillMaxWidth().height(keyHeight).offset(y = top).pointerInput(scene, minWidth, window != null, keyPx) {
                awaitEachGesture {
                    val fingers = HashMap<PointerId, Int>()
                    do {
                        val event = awaitPointerEvent()
                        for (c in event.changes) {
                            val v = view(now())
                            val front = frontAt(v)
                            val inside = c.position.y >= 0 && c.position.y <= front
                            val key = if (c.pressed && inside) keyAt(c.position, v, widthPx, front) else null
                            val old = fingers[c.id]
                            if (key != old) {
                                if (old != null) {
                                    fingers.remove(c.id)
                                    touched.remove(old)
                                    lift(old)
                                }
                                if (key != null) {
                                    fingers[c.id] = key
                                    touched[key] = key
                                    press(key)
                                }
                            }
                            c.consume()
                        }
                    } while (event.changes.any { it.pressed })
                    for (key in fingers.values) {
                        touched.remove(key)
                        lift(key)
                    }
                }
            },
        )
    }
}

/** Packs a pose for the graphics chip. */
internal fun shape(pose: HandPose, colours: NoteColours, time: Double): HandsFrame.Shape {
    val c = colours.of(pose.hand, time)
    return HandsFrame.Shape(
        pose.hand, pose.bones(),
        FloatArray(20) { if (it % 4 == 3) (if (pose.pressed[it / 4]) 1f else 0f) else pose.tips[it / 4 * 3 + it % 4].toFloat() },
        floatArrayOf(c.red, c.green, c.blue),
    )
}

/** Length of a white key in millimetres. */
internal const val KEY_LENGTH = 150.0

/** How far hands may reach past the far end of the keys, as a part of the length of a key. The highest crossing in the library needs 0.68. */
internal const val HAND_REACH = 0.75f

private fun keyboardHeight(available: Dp, big: Boolean): Dp =
    (available * if (big) 0.4f else 0.3f).coerceIn(72.dp, if (big) 230.dp else 170.dp)

private const val BLACK_LENGTH = 100f / 150f

private fun keyAt(at: Offset, view: Pair<Double, Double>, width: Float, height: Float): Int? {
    val mm = view.first + at.x / width * view.second
    val keys = Keyboard.LOWEST..Keyboard.HIGHEST
    if (at.y < height * BLACK_LENGTH) {
        keys.firstOrNull { Keyboard.isBlack(it) && Math.abs(Keyboard.x(it) - mm) <= Keyboard.BLACK_WIDTH / 2 }?.let { return it }
    }
    return keys.firstOrNull { !Keyboard.isBlack(it) && Math.abs(Keyboard.x(it) - mm) <= Keyboard.WHITE_WIDTH / 2 }
}

private fun DrawScope.label(text: TextMeasurer, value: String, center: Offset, sizePx: Float, color: Color) {
    val laid = text.measure(value, TextStyle(fontSize = (Math.round(sizePx * 2) / 2f).toSp(), fontWeight = FontWeight.Bold, color = color))
    drawText(laid, topLeft = Offset(center.x - laid.size.width / 2f, center.y - laid.size.height / 2f))
}

/** The key of the music, small and quiet in the corner. */
internal fun DrawScope.drawKeyName(name: String?, text: TextMeasurer) {
    if (name == null || size.height < 90.dp.toPx()) return
    val laid = text.measure(name, TextStyle(fontSize = 12.sp, fontWeight = FontWeight.Medium, color = Palette.Ivory.copy(alpha = 0.6f)))
    drawText(laid, topLeft = Offset(10.dp.toPx(), size.height - laid.size.height - 6.dp.toPx()))
}

private fun DrawScope.drawRising(trails: List<Trail>, time: Double, ahead: Double, view: Pair<Double, Double>, look: StageLook) {
    val scale = size.width / view.second.toFloat()
    val perSecond = size.height / ahead.toFloat()
    for (t in trails) {
        val bottom = size.height - ((time - (t.to ?: time)) * perSecond).toFloat()
        val top = size.height - ((time - t.from) * perSecond).toFloat()
        if (bottom < 0) continue
        val width = tileWidth(t.pitch, scale, density)
        val height = maxOf(bottom - top, width * 0.6f)
        val heat = if (t.to == null) 1f else 0f
        drawTile(look.tile, look.colours.of(t.hand, t.from), Offset(((Keyboard.x(t.pitch) - view.first) * scale).toFloat() - width / 2, bottom - height), Size(width, height), Keyboard.isBlack(t.pitch), heat, t.pitch * 7 + (t.from * 10).toInt())
    }
}

internal fun DrawScope.drawFingerNumbers(hands: List<HandPose>, view: Pair<Double, Double>, front: Float, text: TextMeasurer, colours: NoteColours, time: Double) {
    val scale = size.width / view.second.toFloat()
    val deep = front / KEY_LENGTH.toFloat()
    val radius = (8.5f * scale).coerceIn(7.dp.toPx(), 12.dp.toPx())
    for (hand in hands) for (f in 0..4) if (hand.pressed[f]) {
        // Just past the fingertip, where the hand does not cover it.
        val at = Offset(((hand.x(f) - view.first) * scale).toFloat(), maxOf(radius, front - hand.y(f).toFloat() * deep - 15 * deep - radius))
        drawCircle(Color(0xCC101218), radius, at)
        label(text, "${f + 1}", at, radius * 1.35f, lerp(colours.of(hand.hand, time), Color.White, 0.35f))
    }
}

internal fun DrawScope.drawLanes(view: Pair<Double, Double>) {
    val scale = size.width / view.second.toFloat()
    for (p in Keyboard.LOWEST..Keyboard.HIGHEST) if (p % 12 == 0 || p % 12 == 5) {
        val x = ((Keyboard.x(p) - Keyboard.WHITE_WIDTH / 2 - view.first) * scale).toFloat()
        drawLine(Palette.Line.copy(alpha = if (p % 12 == 0) 0.5f else 0.22f), Offset(x, 0f), Offset(x, size.height), 1f)
    }
}

internal fun DrawScope.drawFalling(scene: StageScene, time: Double, ahead: Double, view: Pair<Double, Double>, text: TextMeasurer, labels: NoteLabels, look: StageLook) {
    val colours = look.colours
    val scale = size.width / view.second.toFloat()
    fun px(mm: Double) = ((mm - view.first) * scale).toFloat()
    val perSecond = size.height / ahead.toFloat()
    // White-key notes first, so the narrow black-key ones stay on top.
    for (black in listOf(false, true)) scene.forEachBetween(time, time + ahead) { n ->
        if (Keyboard.isBlack(n.note.pitch) != black) return@forEachBetween
        val width = tileWidth(n.note.pitch, scale, density)
        val bottom = size.height - ((n.note.start - time) * perSecond).toFloat()
        val height = maxOf((n.note.duration * perSecond).toFloat() - 2.dp.toPx(), width * 0.7f)
        val x = px(Keyboard.x(n.note.pitch)) - width / 2
        val heat = if (n.note.start > time) 0f else minOf(1f, ((time - n.note.start) * 14).toFloat() + 0.35f)
        drawTile(look.tile, colours.of(n.hand, n.note.start), Offset(x, bottom - height), Size(width, height), black, heat, n.note.pitch * 7 + (n.note.start * 10).toInt(), if (n in scene.own) Palette.Ivory else null)
        if (bottom <= size.height + 1f) {
            val name = labels.name(n.note.pitch, n.note.writtenAlter, scene.isFlat(n.note))
            val number = if (n.hand == null) "✕" else if (labels.fingers) "${n.finger}" else ""
            val digit = minOf(width * if (black) 0.86f else 0.72f, 19.dp.toPx(), maxOf(height * 0.8f, 9.dp.toPx()))
            val ink = Color.White
            val low = bottom - minOf(digit * 0.86f, height / 2)
            val middle = x + width / 2
            // The ornament makes way for what has to be read.
            if (number.isNotEmpty() || name.isNotEmpty()) {
                val rim = 1.5.dp.toPx()
                val tall = minOf(height - rim * 2, digit * if (number.isNotEmpty() && name.isNotEmpty() && height > digit * 2.5f) 2.5f else 1.4f)
                val shade = lerp(Color(0xFF05060D), deep(colours.of(n.hand, n.note.start)), 0.3f).copy(alpha = 0.78f)
                drawRoundRect(shade, Offset(x + rim, bottom - rim - tall), Size(width - rim * 2, tall), CornerRadius(minOf(width * 0.32f, tall / 2)))
            }
            if (number.isNotEmpty()) label(text, number, Offset(middle, low), digit, ink)
            if (name.isNotEmpty()) {
                // Inside the note when there is room, or else above it, where names like "Sol♯" can still be read.
                val size = minOf(digit, width * 1.5f / maxOf(1.5f, wide(name)))
                val y = if (number.isEmpty()) low else bottom - digit * 1.85f
                if (size >= 8.5.dp.toPx() && (number.isEmpty() || height > digit * 2.5f)) label(text, name, Offset(middle, y), size, if (number.isEmpty()) ink else ink.copy(alpha = 0.8f))
                else {
                    val big = 11.5.dp.toPx()
                    val at = Offset(middle, bottom - height - big * 0.75f)
                    label(text, name, at + Offset(0f, 1.dp.toPx()), big, Color.Black.copy(alpha = 0.7f))
                    label(text, name, at, big, lerp(colours.of(n.hand, n.note.start), Color.White, 0.6f))
                }
            }
        }
    }
}

/** Roughly how wide a name is, in letters. */
private fun wide(name: String) = name.sumOf { if (it == '♯' || it == '♭') 0.8 else if (it.code > 0x3000) 1.7 else 1.0 }.toFloat()

/** The falling note at a place on the screen, with a little room for thick fingers. */
private fun noteAt(scene: StageScene, time: Double, ahead: Double, view: Pair<Double, Double>, at: Offset, width: Float, height: Float, room: Float): Int? {
    var best: Int? = null
    var least = room
    for (i in scene.firstIndex(time) until scene.notes.size) {
        val n = scene.notes[i].note
        if (n.start > time + ahead) break
        if (n.end < time) continue
        val x = ((Keyboard.x(n.pitch) - view.first) / view.second * width).toFloat()
        val half = (Keyboard.WHITE_WIDTH / 2 / view.second * width).toFloat()
        val bottom = height - ((n.start - time) / ahead * height).toFloat()
        val top = minOf(height - ((n.end - time) / ahead * height).toFloat(), bottom - half)
        val off = maxOf(maxOf(Math.abs(at.x - x) - half, 0f), maxOf(at.y - bottom, top - at.y, 0f))
        if (off < least) {
            least = off
            best = i
        }
    }
    return best
}

/** The colour of the hand that has to play a key next. */
private fun hint(scene: StageScene, pitch: Int, time: Double, colours: NoteColours): Color {
    scene.forEachBetween(time, time + 0.5) { if (it.note.pitch == pitch && it.note.start > time) return colours.of(it.hand, it.note.start) }
    return Palette.Ivory
}

internal fun DrawScope.drawKeyboard(
    scene: StageScene, time: Double, view: Pair<Double, Double>, height: Float, touched: Map<Int, Int>,
    held: Map<Int, Held>, wanted: Set<Int>, hands: List<HandPose>?, text: TextMeasurer, labels: NoteLabels,
    trails: List<Trail>, look: StageLook,
) {
    val scale = size.width / view.second.toFloat()
    val pressed = HashMap<Int, Color>()
    scene.forEachBetween(time, time) { n ->
        if (n.note.start > time || n.releaseAt <= time) return@forEachBetween
        // A key that only the pedal holds is back up, and glows faintly.
        val hand = hands?.firstOrNull { it.hand == n.hand }
        val f = n.finger - 1
        // The finger may be on another key by now.
        val isDown = hand == null || f !in hand.pressed.indices || hand.pressed[f] && Math.abs(hand.x(f) - Keyboard.x(n.note.pitch)) < Keyboard.WHITE_WIDTH * 0.75
        pressed[n.note.pitch] = if (isDown) look.colours.of(n.hand, n.note.start) else lerp(if (Keyboard.isBlack(n.note.pitch)) BLACK else WHITE, look.colours.of(n.hand, n.note.start), 0.3f)
    }
    for (p in wanted) if (p !in pressed) pressed[p] = lerp(if (Keyboard.isBlack(p)) BLACK else WHITE, hint(scene, p, time, look.colours), 0.5f)
    for (p in touched.keys) if (p !in held) pressed[p] = Palette.Ivory.copy(red = 0.75f)
    for ((p, h) in held) pressed[p] = look.colours.of(h.hand, time)

    drawRect(Color.Black, size = Size(size.width, height))
    // Keys at rest look alike, so they share their colours.
    val ivory = Brush.verticalGradient(0f to lerp(WHITE, Color.Black, 0.16f), 0.35f to WHITE, 0.95f to WHITE, 1f to lerp(WHITE, Color.Black, 0.18f), endY = height)
    val ebony = Brush.verticalGradient(listOf(Color(0xFF23262F), Color(0xFF454A58)), endY = height * BLACK_LENGTH * 0.9f)
    // The far ends of the keys are round as well, but out of sight.
    clipRect(bottom = height) { for (black in listOf(false, true)) for (p in Keyboard.LOWEST..Keyboard.HIGHEST) {
        if (Keyboard.isBlack(p) != black) continue
        val w = (if (black) Keyboard.BLACK_WIDTH else Keyboard.WHITE_WIDTH - 1.0).toFloat() * scale
        val x = ((Keyboard.x(p) - view.first) * scale).toFloat() - w / 2
        if (x > size.width || x + w < 0) continue
        val h = if (black) height * BLACK_LENGTH else height
        val color = pressed[p]
        val radius = CornerRadius(w * 0.14f)
        val corner = Offset(x, -radius.x)
        val body = Size(w, h + radius.x)
        if (black) {
            // Black keys stand up: a shadow beside them, lit sides, and a shiny top that ends before the front.
            if (color == null) drawRect(Color.Black.copy(alpha = 0.22f), Offset(x + w, 0f), Size(w * 0.22f, h * 0.97f))
            drawRoundRect(color?.let { lerp(deep(it), Color.Black, 0.45f) } ?: BLACK, corner, body, radius)
            val end = h * if (color == null) 0.9f else 0.95f
            drawRoundRect(color?.let { Brush.verticalGradient(listOf(deep(it), lerp(deep(it), it, 0.6f)), endY = end) } ?: ebony, Offset(x + w * 0.14f, 0f), Size(w * 0.72f, end), radius)
        } else {
            if (color == null) drawRoundRect(ivory, corner, body, radius)
            else {
                // A key that is down is lower than its neighbours. They cast a shadow on it, and its front edge is out of sight.
                drawRoundRect(Brush.verticalGradient(0f to lerp(deep(color), color, 0.35f), 0.55f to color, 1f to lerp(color, Color.White, 0.18f), endY = h), corner, body, radius)
                val shade = w * 0.2f
                drawRect(Brush.horizontalGradient(listOf(Color.Black.copy(alpha = 0.42f), Color.Transparent), x, x + shade), Offset(x, 0f), Size(shade, h))
                drawRect(Brush.horizontalGradient(listOf(Color.Transparent, Color.Black.copy(alpha = 0.28f)), x + w - shade, x + w), Offset(x + w - shade, 0f), Size(shade, h))
            }
            val name = if (labels.names == NameStyle.NONE) (if (p % 12 == 0) pitchName(p) else "") else labels.name(p)
            if (name.isNotEmpty() && w > 12.dp.toPx()) {
                // Middle C stands out, to find the way.
                val strength = if (labels.names != NameStyle.NONE && p % 12 == 0) 0.85f else 0.55f
                label(text, name, Offset(x + w / 2, h - w * 0.45f), minOf(w * 0.84f / maxOf(1.6f, wide(name)), 13.dp.toPx()), Palette.Ink.copy(alpha = strength))
            }
        }
    } }
    drawRect(Brush.verticalGradient(listOf(Color.Black.copy(alpha = 0.5f), Color.Transparent), endY = height * 0.14f), size = Size(size.width, height * 0.14f))
    drawStrikeLight(scene, trails, time, view, height, look)
    // The strip of felt where keys meet the piano.
    drawRect(Color(0xFF8E1F2D), size = Size(size.width, 2.5.dp.toPx()))
    // The wood in front of the keys, for hands to rest over.
    drawRect(Brush.verticalGradient(listOf(Color(0xFF17181F), Color(0xF00B0C11)), height, size.height), Offset(0f, height), Size(size.width, size.height - height))
    drawRect(Palette.Ivory.copy(alpha = 0.14f), Offset(0f, height), Size(size.width, 1.dp.toPx()))
}

/**
 * Notes on their way down to a stage that is [below] high and shows the next [ahead] seconds, for the strip right above
 * it. They come out of nothing, so that the sheet music in front of them stays easy to read.
 */
internal fun DrawScope.drawPeek(below: Float, ahead: Double, falling: DrawScope.(Double) -> Unit) {
    val all = below + size.height
    inset(0f, 0f, 0f, -below) { falling(ahead * all / below) }
    drawRect(Brush.verticalGradient(0f to Color.Transparent, 0.55f to Color.Black.copy(alpha = 0.22f), 1f to Color.Black.copy(alpha = 0.65f)), blendMode = BlendMode.DstIn)
}

/** How much of the height of the sheet the notes pass behind. */
internal const val PEEK = 0.42f
