package com.manello.piano.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.runtime.Composable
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
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.input.pointer.PointerId
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.TextMeasurer
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.manello.core.Camera
import com.manello.core.Hand
import com.manello.core.HandMotion
import com.manello.core.HandPose
import com.manello.core.Keyboard
import com.manello.core.PlayedNote
import com.manello.core.pitchName

/** Everything the stage needs, worked out once per song. */
class StageScene(val notes: List<PlayedNote>, duration: Double) {
    val left = HandMotion(notes, Hand.LEFT)
    val right = HandMotion(notes, Hand.RIGHT)
    val camera = Camera(notes.map { it.note }, duration)
    private val longest = notes.maxOfOrNull { it.note.duration } ?: 0.0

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
private fun lookAhead(height: Dp) = (height / 120.dp).toDouble().coerceIn(1.2, 2.8)

private val WHITE = Color(0xFFF7F3EA)
private val BLACK = Color(0xFF1A1C23)

/** Falling notes above a keyboard, with both hands on the keys. */
@Composable
fun Stage(
    scene: StageScene,
    time: () -> Double,
    showHands: Boolean,
    onSeek: (Double) -> Unit,
    onPress: (Int) -> Unit,
    onLift: (Int) -> Unit,
    modifier: Modifier = Modifier,
    fixedView: Pair<Double, Double>? = null,
) {
    val text = rememberTextMeasurer(cacheSize = 64)
    val touched = remember { mutableStateMapOf<Int, Int>() }
    BoxWithConstraints(modifier.clipToBounds()) {
        val density = LocalDensity.current
        val widthPx = with(density) { maxWidth.toPx() }
        // Keys stay wide enough to read a finger number on them.
        val minWidth = (maxWidth / if (maxWidth < 500.dp) 19.dp else 28.dp).toDouble().coerceAtMost(52.0) * Keyboard.WHITE_WIDTH
        fun view(t: Double) = fixedView ?: scene.camera.viewAt(t, minWidth)

        val keyHeight = keyboardHeight(maxHeight, fixedView != null)
        val handRoom = if (showHands) keyHeight * 0.5f else 0.dp
        val top = maxHeight - keyHeight - handRoom

        val ahead = lookAhead(top)

        val now by rememberUpdatedState(time)
        val seek by rememberUpdatedState(onSeek)
        Canvas(
            Modifier.fillMaxWidth().height(top).pointerInput(scene, ahead) {
                detectVerticalDragGestures { change, dy ->
                    change.consume()
                    seek(now() + dy / size.height * ahead)
                }
            },
        ) { drawFalling(scene, time(), ahead, view(time()), text) }

        Canvas(Modifier.fillMaxWidth().height(keyHeight + handRoom).offset(y = top)) {
            val t = time()
            val v = view(t)
            val keys = keyHeight.toPx()
            drawKeyboard(scene, t, v, keys, touched, text)
            if (showHands) {
                val scale = size.width / v.second.toFloat()
                for (motion in listOf(scene.left, scene.right)) {
                    val hand = if (motion === scene.left) Hand.LEFT else Hand.RIGHT
                    motion.at(t)?.let { drawHand(it, hand, v.first, scale, keys, text) }
                }
            }
        }

        val press by rememberUpdatedState(onPress)
        val lift by rememberUpdatedState(onLift)
        Box(
            Modifier.fillMaxWidth().height(keyHeight).offset(y = top).pointerInput(fixedView, minWidth) {
                awaitEachGesture {
                    val fingers = HashMap<PointerId, Int>()
                    do {
                        val event = awaitPointerEvent()
                        for (c in event.changes) {
                            val inside = c.position.y >= 0 && c.position.y <= size.height
                            val key = if (c.pressed && inside) keyAt(c.position, view(now()), widthPx, size.height.toFloat()) else null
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

private fun keyboardHeight(available: Dp, playing: Boolean): Dp =
    (available * if (playing) 0.62f else 0.3f).coerceIn(72.dp, if (playing) 260.dp else 170.dp)

private const val BLACK_LENGTH = 0.62f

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

private fun DrawScope.drawFalling(scene: StageScene, time: Double, ahead: Double, view: Pair<Double, Double>, text: TextMeasurer) {
    val scale = size.width / view.second.toFloat()
    fun px(mm: Double) = ((mm - view.first) * scale).toFloat()
    for (p in Keyboard.LOWEST..Keyboard.HIGHEST) if (p % 12 == 0 || p % 12 == 5) {
        val x = px(Keyboard.x(p) - Keyboard.WHITE_WIDTH / 2)
        drawLine(Palette.Line.copy(alpha = if (p % 12 == 0) 0.7f else 0.3f), Offset(x, 0f), Offset(x, size.height), 1f)
    }
    val perSecond = size.height / ahead.toFloat()
    // White-key notes first, so the narrow black-key ones stay on top.
    for (black in listOf(false, true)) scene.forEachBetween(time, time + ahead) { n ->
        if (Keyboard.isBlack(n.note.pitch) != black) return@forEachBetween
        val width = (if (black) Keyboard.BLACK_WIDTH else Keyboard.WHITE_WIDTH - 1.5).toFloat() * scale
        val bottom = size.height - ((n.note.start - time) * perSecond).toFloat()
        val height = maxOf((n.note.duration * perSecond).toFloat() - 2f, width * 0.5f)
        val x = px(Keyboard.x(n.note.pitch)) - width / 2
        val color = Palette.of(n.hand).let { if (black) lerp(it, Color.Black, 0.3f) else it }
        val radius = CornerRadius(minOf(width * 0.3f, 8.dp.toPx()))
        drawRoundRect(color, Offset(x, bottom - height), Size(width, height), radius)
        if (black) drawRoundRect(Palette.of(n.hand), Offset(x, bottom - height), Size(width, height), radius, style = Stroke(1.dp.toPx()))
        if (bottom <= size.height + 1f) {
            val mark = if (n.hand == null) "✕" else "${n.finger}"
            val digit = minOf(width * if (black) 0.95f else 0.72f, 20.dp.toPx(), maxOf(height * 0.85f, 9.dp.toPx()))
            label(text, mark, Offset(x + width / 2, bottom - minOf(digit * 0.72f, height / 2)), digit, if (black) Color.White else Palette.Ink)
        }
    }
}

private fun DrawScope.drawKeyboard(scene: StageScene, time: Double, view: Pair<Double, Double>, height: Float, touched: Map<Int, Int>, text: TextMeasurer) {
    val scale = size.width / view.second.toFloat()
    val pressed = HashMap<Int, Color>()
    scene.forEachBetween(time, time) { if (it.note.start <= time && it.releaseAt > time) pressed[it.note.pitch] = Palette.of(it.hand) }
    for (p in touched.keys) pressed[p] = Palette.Ivory.copy(red = 0.75f)

    drawRect(Color.Black, size = Size(size.width, height))
    for (black in listOf(false, true)) for (p in Keyboard.LOWEST..Keyboard.HIGHEST) {
        if (Keyboard.isBlack(p) != black) continue
        val w = (if (black) Keyboard.BLACK_WIDTH else Keyboard.WHITE_WIDTH - 1.0).toFloat() * scale
        val x = ((Keyboard.x(p) - view.first) * scale).toFloat() - w / 2
        if (x > size.width || x + w < 0) continue
        val h = if (black) height * BLACK_LENGTH else height
        val color = pressed[p]
        val radius = CornerRadius(w * 0.14f)
        val body = Path().apply {
            addRoundRect(
                androidx.compose.ui.geometry.RoundRect(x, 0f, x + w, h, CornerRadius.Zero, CornerRadius.Zero, radius, radius),
            )
        }
        if (black) {
            drawPath(body, color?.let { lerp(it, Color.Black, 0.25f) } ?: BLACK)
            if (color == null) drawRoundRect(Color(0xFF343844), Offset(x + w * 0.16f, 0f), Size(w * 0.68f, h * 0.9f), radius)
        } else {
            drawPath(body, color ?: WHITE)
            if (p % 12 == 0 && w > 12.dp.toPx()) {
                label(text, pitchName(p), Offset(x + w / 2, h - w * 0.45f), minOf(w * 0.42f, 13.dp.toPx()), Palette.Ink.copy(alpha = 0.55f))
            }
        }
    }
    drawRect(Brush.verticalGradient(listOf(Color.Black.copy(alpha = 0.45f), Color.Transparent), endY = height * 0.12f), size = Size(size.width, height * 0.12f))
}

/** A gloved hand seen from above. All lengths are millimetres until they meet [scale]. */
private fun DrawScope.drawHand(pose: HandPose, hand: Hand, viewLeft: Double, scale: Float, keys: Float, text: TextMeasurer) {
    val side = if (hand == Hand.RIGHT) 1f else -1f
    fun px(mm: Double) = ((mm - viewLeft) * scale).toFloat()
    // Depth is squeezed the same way the drawn keys are.
    val deep = keys / 150f
    val centre = px(pose.palm)
    val color = Palette.of(hand)
    val glove = lerp(color, Color.White, 0.62f)
    val shade = lerp(color, Color.Black, 0.45f)
    val outline = Stroke(1.6.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round)
    val thick = 15.5f * scale

    val knuckleY = keys + 6 * deep
    val knuckles = arrayOf(
        Offset(centre - 34 * scale * side, keys + 50 * deep),
        Offset(centre - 27 * scale * side, knuckleY + 4 * deep),
        Offset(centre - 8.5f * scale * side, knuckleY - 2 * deep),
        Offset(centre + 10 * scale * side, knuckleY + 1 * deep),
        Offset(centre + 27 * scale * side, knuckleY + 11 * deep),
    )

    fun finger(f: Int) {
        val down = pose.pressed[f]
        val rest = if (f == 0) 0.86f else floatArrayOf(0f, 0.72f, 0.66f, 0.7f, 0.8f)[f]
        val reach = rest + ((if (f == 0) 0.56f else 0.44f) - rest) * pose.onBlack[f].toFloat()
        val tip = Offset(px(pose.tips[f]), keys * reach + if (down) 0f else -3 * deep)
        val from = knuckles[f]
        val width = thick * floatArrayOf(1.12f, 1f, 1.03f, 0.98f, 0.86f)[f]
        val bend = Offset((from.x * 0.42f + tip.x * 0.58f) + (if (f == 0) -5 * scale * side else 0f), from.y * 0.46f + tip.y * 0.54f)
        val line = Path().apply {
            moveTo(from.x, from.y)
            quadraticTo(bend.x, bend.y, tip.x, tip.y)
        }
        drawPath(line, shade, style = Stroke(width + outline.width * 2, cap = StrokeCap.Round, join = StrokeJoin.Round))
        drawPath(line, if (down) color else glove, style = Stroke(width, cap = StrokeCap.Round, join = StrokeJoin.Round))
        val badge = maxOf(width * 0.95f, 9.dp.toPx())
        label(text, "${f + 1}", tip, minOf(badge, 17.dp.toPx()), if (down) Palette.Ink else shade)
    }

    finger(0)
    for (f in 4 downTo 1) finger(f)

    val bottom = keys + 130 * deep
    fun at(x: Float, y: Float) = Offset(centre + x * scale * side, keys + y * deep)
    val palm = Path().apply {
        val a = at(-37f, 14f)
        moveTo(a.x, a.y)
        at(-20f, -3f).let { b -> at(-6f, -1f).let { c -> quadraticTo(b.x, b.y, c.x, c.y) } }
        at(22f, 1f).let { b -> at(36f, 16f).let { c -> quadraticTo(b.x, b.y, c.x, c.y) } }
        at(43f, 40f).let { b -> at(34f, 78f).let { c -> quadraticTo(b.x, b.y, c.x, c.y) } }
        lineTo(at(26f, 0f).x, bottom)
        lineTo(at(-24f, 0f).x, bottom)
        at(-28f, 86f).let { b -> at(-42f, 56f).let { c -> quadraticTo(b.x, b.y, c.x, c.y) } }
        at(-45f, 30f).let { b -> quadraticTo(b.x, b.y, a.x, a.y) }
        close()
    }
    drawPath(palm, glove)
    drawPath(palm, shade, style = outline)
}
