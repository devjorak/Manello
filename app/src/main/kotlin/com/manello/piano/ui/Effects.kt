package com.manello.piano.ui

import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.unit.dp
import com.manello.core.Hand
import com.manello.core.Keyboard
import kotlin.math.PI
import kotlin.math.exp
import kotlin.math.sin

/** The colours of both hands: for the falling notes, and darker ones to read on paper. */
enum class NoteColours(val title: String, val left: Color, val right: Color, val leftInk: Color, val rightInk: Color) {
    CLASSIC("Blue and green", Color(0xFF63B4FF), Color(0xFF86E65A), Color(0xFF1D64C8), Color(0xFF2C7F12)),
    MINT("Gold and mint", Color(0xFFF4B44E), Color(0xFF52D6AA), Color(0xFFB36A00), Color(0xFF0B8A62)),
    ICE("Fire and ice", Color(0xFFFF8A4C), Color(0xFF55D3FF), Color(0xFFC24A08), Color(0xFF0B76A8)),
    ROSE("Violet and rose", Color(0xFFB195FF), Color(0xFFFF8FB8), Color(0xFF6B45CF), Color(0xFFC02A68)),
    CANDY("Lemon and aqua", Color(0xFFFFE066), Color(0xFF5CE8E0), Color(0xFF8E6E00), Color(0xFF0B7F7A)),
    MOON("Silver and gold", Color(0xFFC8D2EA), Color(0xFFF2D08A), Color(0xFF55627F), Color(0xFF956300));

    fun of(hand: Hand?) = when (hand) {
        Hand.RIGHT -> right
        Hand.LEFT -> left
        null -> Palette.Trouble
    }

    fun ink(hand: Hand?) = when (hand) {
        Hand.RIGHT -> rightInk
        Hand.LEFT -> leftInk
        null -> Palette.Trouble
    }
}

/** What happens where a note strikes its key. */
enum class Effect(val title: String) { FLARE("Flare"), SPARKS("Sparks"), PETALS("Petals"), RIPPLES("Ripples"), CALM("Calm") }

/** How the notes look on the stage and on the sheet. */
data class StageLook(val colours: NoteColours = NoteColours.CLASSIC, val effect: Effect = Effect.FLARE) {
    fun code() = "${colours.name},${effect.name}"

    companion object {
        fun of(code: String?): StageLook {
            val parts = code.orEmpty().split(',')
            return StageLook(
                NoteColours.entries.firstOrNull { it.name == parts[0] } ?: NoteColours.CLASSIC,
                Effect.entries.firstOrNull { it.name == parts.getOrNull(1) } ?: Effect.FLARE,
            )
        }
    }
}

val LocalStageLook = staticCompositionLocalOf { StageLook() }

/**
 * One key that a note strikes.
 *
 * Everything drawn for it follows from the time alone, so a video shows the same as the screen, and going back in
 * a piece shows it again.
 */
private class Strike(
    val x: Float, val floor: Float, val wide: Float, val color: Color,
    /** Seconds since the key went down, and since it came up again. The second one is negative while it is down. */
    val age: Float, val lifted: Float,
    /** How hard the key was struck, around 1. */
    val power: Float, val seed: Int, val time: Double,
) {
    val hit = exp(-age * 6f)

    /** The light of the sounding note: a flash, then a steady glow that flickers, then dark. */
    val light = maxOf(hit, 0.55f + 0.06f * sin(time * 23 + seed).toFloat()) * if (lifted > 0) exp(-lifted * 14f) else 1f
    val hot = lerp(color, Color.White, 0.72f)
}

/** How long the longest effect lasts after the key went down. */
private const val LONGEST = 1.7f

internal fun DrawScope.drawStrikes(scene: StageScene, trails: List<Trail>, time: Double, view: Pair<Double, Double>, look: StageLook) {
    val scale = size.width / view.second.toFloat()
    // Keys can be tiny on a screen that shows them all. The light is not.
    val wide = maxOf(Keyboard.WHITE_WIDTH.toFloat() * scale, 13.dp.toPx())
    fun strike(pitch: Int, hand: Hand?, from: Double, to: Double?, velocity: Int) {
        val age = (time - from).toFloat()
        if (age < 0) return
        val s = Strike(
            ((Keyboard.x(pitch) - view.first) * scale).toFloat(), size.height, wide, look.colours.of(hand),
            age, if (to == null) -1f else (time - to).toFloat(), 0.62f + 0.55f * velocity / 100f, pitch * 131 + (from * 100).toInt(), time,
        )
        if (s.x < -wide * 5 || s.x > size.width + wide * 5) return
        if (s.light > 0.02f) glow(s, if (look.effect == Effect.FLARE) 1f else 0.6f)
        when (look.effect) {
            Effect.FLARE -> { blades(s); embers(s) }
            Effect.SPARKS -> sparks(s)
            Effect.PETALS -> petals(s)
            Effect.RIPPLES -> ripples(s)
            Effect.CALM -> Unit
        }
    }
    scene.forEachBetween(time - LONGEST, time) { strike(it.note.pitch, it.hand, it.note.start, it.releaseAt, it.note.velocity) }
    for (t in trails) if (t.to.let { it == null || time - it < LONGEST }) strike(t.pitch, t.hand, t.from, t.to, t.velocity)
    // The line where notes meet the keys.
    drawRect(Brush.verticalGradient(listOf(Color.Transparent, Palette.Ivory.copy(alpha = 0.35f)), size.height - 3.dp.toPx(), size.height), Offset(0f, size.height - 3.dp.toPx()))
}

/** Light that adds up: a wide haze in the colour of the hand, a streak along the keys, and a white-hot heart. */
private fun DrawScope.glow(s: Strike, strength: Float) {
    val at = Offset(s.x, s.floor)
    val light = s.light * strength
    fun round(radius: Float, alpha: Float, vararg stops: Pair<Float, Color>) =
        drawCircle(Brush.radialGradient(*stops, center = at, radius = radius), radius, at, alpha.coerceIn(0f, 1f), blendMode = BlendMode.Plus)

    val haze = s.wide * (2.1f + 1.9f * s.hit) * s.power
    round(haze, light, 0f to s.color.copy(alpha = 0.6f), 0.4f to s.color.copy(alpha = 0.24f), 1f to Color.Transparent)
    scale(1f, 0.13f, at) { round(s.wide * (3f + 3.5f * s.hit) * s.power, light * 0.9f, 0f to s.hot, 0.35f to s.color.copy(alpha = 0.5f), 1f to Color.Transparent) }
    round(s.wide * (0.75f + 0.75f * s.hit) * s.power, light * 1.25f, 0f to Color.White, 0.42f to s.hot.copy(alpha = 0.7f), 1f to Color.Transparent)
}

/** Blades of light that shoot up like grass and shrink again. Short ones stay as long as the key is down. */
private fun DrawScope.blades(s: Strike) {
    if (s.light < 0.05f) return
    val rise = minOf(1f, s.age * 22f)
    val path = Path()
    val count = 11
    var highest = 0f
    for (i in 0 until count) {
        val place = (i + 0.5f) / count * 2 - 1
        val middle = 1 - 0.65f * place * place
        val dance = 0.75f + 0.25f * sin(s.time * (13 + 9 * chance(s.seed, i)) + i * 2.1).toFloat()
        val tall = s.wide * middle * (0.45f + 1.15f * chance(s.seed, i + 60)) * (0.5f + 1.4f * s.hit) * dance * rise * s.power * minOf(1f, s.light * 2.2f)
        val foot = s.x + place * s.wide * 0.95f
        val half = s.wide * 0.085f
        path.moveTo(foot - half, s.floor)
        path.lineTo(foot + place * tall * 0.55f, s.floor - tall)
        path.lineTo(foot + half, s.floor)
        path.close()
        highest = maxOf(highest, tall)
    }
    if (highest < 1f) return
    drawPath(path, Brush.verticalGradient(0f to s.color.copy(alpha = 0f), 0.45f to s.hot.copy(alpha = 0.75f), 1f to Color.White, startY = s.floor - highest, endY = s.floor), minOf(1f, s.light * 1.5f), blendMode = BlendMode.Plus)
}

/** A few glowing specks that float up and go out. */
private fun DrawScope.embers(s: Strike) {
    val count = (5 * s.power).toInt() + 2
    for (i in 0 until count) {
        val life = 0.6f + 0.9f * chance(s.seed, i)
        if (s.age > life) continue
        val gone = s.age / life
        val sway = sin(s.age * (3 + 4 * chance(s.seed, i + 10)) + i.toDouble()).toFloat() * s.wide * 0.25f
        val at = Offset(
            s.x + (chance(s.seed, i + 20) - 0.5f) * s.wide * (1.2f + 2.2f * gone) + sway,
            s.floor - s.wide * (1f + 3.4f * chance(s.seed, i + 40)) * (1 - (1 - gone) * (1 - gone)) * s.power,
        )
        val radius = (0.8f + 1.1f * chance(s.seed, i + 80)).dp.toPx() * (1 - 0.6f * gone)
        drawCircle(s.color.copy(alpha = 0.35f * (1 - gone)), radius * 2.6f, at, blendMode = BlendMode.Plus)
        drawCircle(s.hot.copy(alpha = 1 - gone), radius, at)
    }
}

/** A burst that flies up and falls back, each spark with a tail. */
private fun DrawScope.sparks(s: Strike) {
    fun place(i: Int, t: Float): Offset {
        val side = (chance(s.seed, i + 20) - 0.5f) * s.wide * 8
        val up = s.wide * (4f + 7f * chance(s.seed, i + 40)) * s.power
        return Offset(s.x + side * t, minOf(s.floor, s.floor - up * t + s.wide * 8.5f * t * t))
    }
    for (i in 0 until (15 * s.power).toInt()) {
        val life = 0.45f + 0.55f * chance(s.seed, i)
        if (s.age > life) continue
        val rest = 1 - s.age / life
        drawLine(
            lerp(s.color, Color.White, 0.65f * rest).copy(alpha = rest), place(i, maxOf(0f, s.age - 0.06f)), place(i, s.age),
            (1.5f + 1.6f * chance(s.seed, i + 80)).dp.toPx(), StrokeCap.Round, blendMode = BlendMode.Plus,
        )
    }
}

/** Cherry petals that drift up and turn. */
private fun DrawScope.petals(s: Strike) {
    val pink = lerp(Color(0xFFFF9EC4), s.color, 0.25f)
    for (i in 0 until (4 * s.power).toInt() + 1) {
        val life = 1f + 0.7f * chance(s.seed, i)
        if (s.age > life) continue
        val gone = s.age / life
        val at = Offset(
            s.x + (chance(s.seed, i + 20) - 0.5f) * s.wide * 5 * gone + sin(gone * 7 + i.toDouble()).toFloat() * s.wide * 0.35f,
            s.floor - s.wide * (2f + 3.6f * chance(s.seed, i + 40)) * (1 - (1 - gone) * (1 - gone)),
        )
        val long = s.wide * (0.2f + 0.14f * chance(s.seed, i + 60))
        // Turning in the air makes it narrow and wide by turns.
        val across = long * (0.25f + 0.4f * Math.abs(sin(s.age * 4 + i * 1.7)).toFloat())
        val petal = Path().apply {
            moveTo(at.x, at.y + long)
            cubicTo(at.x - across * 2, at.y, at.x - across, at.y - long, at.x, at.y - long * 0.72f)
            cubicTo(at.x + across, at.y - long, at.x + across * 2, at.y, at.x, at.y + long)
            close()
        }
        val fade = minOf(1f, (1 - gone) * 2.5f)
        rotate(360 * chance(s.seed, i + 70) + 140 * gone, at) { drawPath(petal, Brush.verticalGradient(listOf(lerp(pink, Color.White, 0.75f), pink), at.y - long, at.y + long), fade * 0.95f) }
    }
}

/** Rings that spread like a drop in still water, and a beam of light above the key. */
private fun DrawScope.ripples(s: Strike) {
    if (s.light > 0.03f) {
        val half = s.wide * 0.5f
        val tall = s.wide * (3f + 3f * s.hit) * s.power
        drawRect(Brush.verticalGradient(listOf(Color.Transparent, s.color.copy(alpha = 0.5f * s.light)), s.floor - tall, s.floor), Offset(s.x - half, s.floor - tall), Size(half * 2, tall), blendMode = BlendMode.Plus)
    }
    for (i in 0..2) {
        val t = (s.age - i * 0.13f) / 0.85f
        if (t <= 0 || t >= 1) continue
        val radius = s.wide * 3.4f * s.power * sin(t * PI / 2).toFloat()
        val fade = (1 - t) * (1 - t)
        scale(1f, 0.55f, Offset(s.x, s.floor)) {
            drawCircle(s.color.copy(alpha = 0.3f * fade), radius, Offset(s.x, s.floor), style = Stroke(5.dp.toPx()), blendMode = BlendMode.Plus)
            drawCircle(s.hot.copy(alpha = fade), radius, Offset(s.x, s.floor), style = Stroke(1.6.dp.toPx()), blendMode = BlendMode.Plus)
        }
    }
}

/** The same light, where it falls on the keys. They are white, so light can't add up there. The top of the canvas is where the notes strike. */
internal fun DrawScope.drawStrikeLight(scene: StageScene, trails: List<Trail>, time: Double, view: Pair<Double, Double>, height: Float, look: StageLook) {
    val scale = size.width / view.second.toFloat()
    val wide = Keyboard.WHITE_WIDTH.toFloat() * scale
    fun fall(pitch: Int, hand: Hand?, from: Double, to: Double?, velocity: Int) {
        val s = Strike(((Keyboard.x(pitch) - view.first) * scale).toFloat(), 0f, wide, look.colours.of(hand), (time - from).toFloat(), if (to == null) -1f else (time - to).toFloat(), 0.62f + 0.55f * velocity / 100f, 0, time)
        if (s.age < 0 || s.light < 0.03f) return
        val radius = minOf(wide * (1.6f + 1.6f * s.hit) * s.power, height)
        val at = Offset(s.x, 0f)
        drawCircle(Brush.radialGradient(0f to s.hot.copy(alpha = 0.85f), 0.3f to s.color.copy(alpha = 0.45f), 1f to Color.Transparent, center = at, radius = radius), radius, at, minOf(1f, s.light))
    }
    scene.forEachBetween(time - 0.4, time) { fall(it.note.pitch, it.hand, it.note.start, it.releaseAt, it.note.velocity) }
    for (t in trails) if (t.to.let { it == null || time - it < 0.4 }) fall(t.pitch, t.hand, t.from, t.to, t.velocity)
}
