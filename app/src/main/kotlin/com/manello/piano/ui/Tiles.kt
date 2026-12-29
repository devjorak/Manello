package com.manello.piano.ui

import android.graphics.Bitmap
import android.graphics.BitmapShader
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.graphics.Shader
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.LinearGradientShader
import androidx.compose.ui.graphics.ShaderBrush
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.unit.dp
import com.manello.core.Keyboard
import kotlin.math.PI
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.pow
import kotlin.math.sin

/** What the falling notes are made of. */
enum class TileStyle(
    val title: String,
    /** How solid the glass is, from 0 to 1. */
    internal val body: Float,
    /** How bright the ornament and the rim are. */
    internal val ornament: Float, internal val rim: Float,
) {
    BAROQUE("Baroque", 0.42f, 0.92f, 0.95f),
    BLOSSOM("Blossom", 0.46f, 0.9f, 0.9f),
    STARS("Stars", 0.40f, 1f, 0.9f),
    CRYSTAL("Crystal", 0.7f, 0.9f, 1f),
    GLASS("Glass", 0.92f, 0f, 0.8f),
    NEON("Neon", 0.16f, 0f, 1f),
}

/** A gradient that is made once and used for every note that looks alike, instead of anew for every note in every picture. */
private class Ready(private val made: Shader) : ShaderBrush() {
    override fun createShader(size: Size) = made
}

private val gradients = ThreadLocal.withInitial {
    object : LinkedHashMap<List<Number>, Ready>(64, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<List<Number>, Ready>) = size > 160
    }
}

/** From 0 to [length], to the right or down. [key] tells [stops] apart. */
private inline fun gradient(vararg key: Number, length: Float, isDown: Boolean, stops: () -> Array<Pair<Float, Color>>): Brush = gradients.get()!!.getOrPut(key.asList() + length) {
    val all = stops()
    Ready(LinearGradientShader(Offset.Zero, if (isDown) Offset(0f, length) else Offset(length, 0f), all.map { it.second }, all.map { it.first }))
}

/** Width of a tile in millimetres of keyboard. Notes for black keys are narrower, but never thin. */
internal fun tileWidth(pitch: Int, scale: Float, density: Float): Float {
    val black = Keyboard.isBlack(pitch)
    val key = (if (black) 15.5f else Keyboard.WHITE_WIDTH.toFloat() - 1.2f) * scale
    // On a screen that shows many keys, tiles may lap over the edges of their keys a little.
    return maxOf(key, minOf(key * 1.35f, (if (black) 13.5f else 17f) * density))
}

/**
 * One note as a bar of dark glass with a bright rim and an ornament inside.
 *
 * [heat] goes from 0 to 1 while it sounds: its lower end burns white. [turn] moves the ornament, so that no two
 * neighbours look the same.
 */
internal fun DrawScope.drawTile(style: TileStyle, color: Color, corner: Offset, body: Size, black: Boolean, heat: Float, turn: Int, rimColor: Color? = null) {
    val w = body.width
    val radius = CornerRadius(minOf(w * 0.36f, body.height / 2))
    val deep = deep(color)
    val pale = lerp(color, Color.White, 0.72f)
    // A soft halo, brighter while it sounds.
    val halo = if (style == TileStyle.NEON) 0.2f else 0.1f
    for (i in 1..3) {
        val out = i * w * 0.075f
        drawRoundRect(
            color.copy(alpha = (halo + 0.13f * heat) / i), corner - Offset(out, out), Size(w + out * 2, body.height + out * 2),
            CornerRadius(radius.x + out), style = Stroke(w * 0.15f), blendMode = BlendMode.Plus,
        )
    }
    // Dark glass that lets a little of the picture through, lit from its rims.
    val base = if (style == TileStyle.GLASS || style == TileStyle.CRYSTAL) lerp(deep, color, (if (black) 0.25f else 0.62f) * if (style == TileStyle.CRYSTAL) 0.45f else 1f) else lerp(Color(0xFF070812), deep, if (black) 0.28f else 0.42f)
    drawRoundRect(base.copy(alpha = maxOf(0.8f, style.body)), corner, body, radius)
    val edge = color.copy(alpha = 0.55f * style.body + 0.12f)
    val lit = gradient(1, style.ordinal, color.toArgb(), length = w, isDown = false) {
        arrayOf(0f to edge, 0.3f to color.copy(alpha = 0.06f), 0.7f to color.copy(alpha = 0.03f), 1f to edge.copy(alpha = edge.alpha * 0.8f))
    }
    translate(corner.x, corner.y) { drawRoundRect(lit, Offset.Zero, body, radius) }
    if (heat > 0) drawRoundRect(color.copy(alpha = 0.22f * heat), corner, body, radius, blendMode = BlendMode.Plus)
    if (style.ornament > 0) drawOrnament(style, lerp(pale, Color.White, 0.5f * heat).copy(alpha = style.ornament * if (black) 0.88f else 1f), corner, body, radius.x, turn)
    if (style == TileStyle.GLASS) {
        val gloss = gradient(2, length = w, isDown = false) { arrayOf(0f to Color.White.copy(alpha = 0.34f), 0.35f to Color.White.copy(alpha = 0.05f), 1f to Color.Black.copy(alpha = 0.18f)) }
        translate(corner.x, corner.y) { drawRoundRect(gloss, Offset.Zero, body, radius) }
    }
    if (heat > 0) {
        // The end on the keys melts into white light.
        val floor = corner.y + body.height
        val reach = maxOf(w, 12.dp.toPx()) * 3.4f
        val melt = gradient(3, pale.toArgb(), length = reach, isDown = true) {
            arrayOf(0f to Color.Transparent, 0.45f to pale.copy(alpha = 0.34f), 0.8f to Color.White.copy(alpha = 0.86f), 1f to Color.White)
        }
        translate(corner.x, floor - reach) { drawRoundRect(melt, Offset(0f, reach - body.height), body, radius, heat) }
    }
    val line = maxOf(1.1.dp.toPx(), w * 0.055f) * if (rimColor != null) 1.6f else 1f
    val inset = line / 2
    drawRoundRect(
        (rimColor ?: lerp(pale, Color.White, 0.4f)).copy(alpha = style.rim), corner + Offset(inset, inset), Size(w - line, maxOf(0.5f, body.height - line)),
        CornerRadius(maxOf(0f, radius.x - inset)), style = Stroke(line),
    )
}

/** The same colour, darker and richer. */
internal fun deep(c: Color) = Color(c.red.pow(1.9f) * 0.85f, c.green.pow(1.9f) * 0.85f, c.blue.pow(1.9f) * 0.85f)

private val brush = ThreadLocal.withInitial { Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG) }

private fun DrawScope.drawOrnament(style: TileStyle, color: Color, corner: Offset, body: Size, radius: Float, turn: Int) {
    val wanted = body.width
    val size = SIZES.firstOrNull { it >= wanted } ?: SIZES.last()
    val shader = Ornaments.of(style, size)
    val scale = wanted / size
    val period = size * Ornaments.PERIOD
    val shift = (turn * 0.37f % 1f) * period
    drawIntoCanvas {
        val canvas = it.nativeCanvas
        val paint = brush.get()!!
        paint.shader = shader
        paint.color = color.toArgb()
        canvas.save()
        canvas.translate(corner.x, corner.y)
        // Mirrored for every other note.
        if (turn % 2 == 0) canvas.scale(scale, scale) else {
            canvas.translate(wanted, 0f)
            canvas.scale(-scale, scale)
        }
        canvas.translate(0f, -shift)
        canvas.drawRoundRect(0f, shift, size.toFloat(), shift + body.height / scale, radius / scale, radius / scale, paint)
        canvas.restore()
        paint.shader = null
    }
}

private val SIZES = intArrayOf(32, 48, 72, 108, 160)

/** Ornaments that repeat without a seam. They are drawn once in several sizes, as white shapes to be tinted. */
private object Ornaments {
    /** How long an ornament is against its width. */
    const val PERIOD = 2.5f
    private const val FINE = 3

    private val made = java.util.concurrent.ConcurrentHashMap<Pair<TileStyle, Int>, Shader>()

    fun of(style: TileStyle, size: Int): Shader = made.getOrPut(style to size) {
        val high = (size * PERIOD).toInt()
        val large = Bitmap.createBitmap(size * FINE, high * FINE, Bitmap.Config.ARGB_8888)
        val pen = Pen(Canvas(large), size * FINE.toFloat())
        when (style) {
            TileStyle.BAROQUE -> pen.scrolls()
            TileStyle.BLOSSOM -> pen.blossoms()
            TileStyle.STARS -> pen.stars()
            TileStyle.CRYSTAL -> pen.facets()
            else -> Unit
        }
        // Drawn large and then made small, so that fine lines stay smooth.
        val small = Bitmap.createScaledBitmap(large, size, high, true)
        BitmapShader(small.extractAlpha(), Shader.TileMode.CLAMP, Shader.TileMode.REPEAT)
    }

    private class Curve(val at: (Float) -> FloatArray) {
        fun angle(t: Float): Float {
            val a = at(maxOf(0f, t - 0.01f))
            val b = at(minOf(1f, t + 0.01f))
            return atan2(b[1] - a[1], b[0] - a[0])
        }
    }

    /** Draws in units of the width of a tile, and once more above and below, so that the pattern closes. */
    private class Pen(val canvas: Canvas, val unit: Float) {
        val ink = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = android.graphics.Color.WHITE }

        /** Every second half of the pattern is mirrored. */
        var isMirrored = false

        fun dot(x: Float, y: Float, r: Float) {
            val across = if (isMirrored) 1 - x else x
            for (o in -1..1) canvas.drawCircle(across * unit, (y + o * PERIOD) * unit, r * unit, ink)
        }

        /** A line that swells from [a] to [b] and thins to [c]. */
        fun line(curve: Curve, a: Float, b: Float, c: Float, steps: Int = 260) {
            for (i in 0..steps) {
                val t = i / steps.toFloat()
                val (x, y) = curve.at(t)
                dot(x, y, (if (t < 0.5f) a + (b - a) * 2 * t else b + (c - b) * (2 * t - 1)) / 2)
            }
        }

        fun bend(vararg points: Float) = Curve { t ->
            val p = points.copyOf()
            var n = p.size / 2
            while (n > 1) {
                for (i in 0 until (n - 1) * 2) p[i] += (p[i + 2] - p[i]) * t
                n--
            }
            floatArrayOf(p[0], p[1])
        }

        fun coil(x: Float, y: Float, from: Float, turns: Float, a: Float, b: Float, side: Int, power: Float = 1f) = Curve { t ->
            val r = a + (b - a) * t.pow(power)
            val angle = from + side * 2 * PI.toFloat() * turns * t
            floatArrayOf(x + r * cos(angle), y + r * sin(angle))
        }

        /** An acanthus leaf that leaves a stem at [t] and curls. */
        fun leaf(stem: Curve, t: Float, side: Int, long: Float, wide: Float, turn: Float, curl: Float) {
            val (x, y) = stem.at(t)
            val a = stem.angle(t) + side * turn
            val mx = x + cos(a) * long * 0.55f
            val my = y + sin(a) * long * 0.55f
            val b = a + side * curl
            line(bend(x, y, mx, my, mx + cos(b) * long * 0.5f, my + sin(b) * long * 0.5f), wide * 0.5f, wide, 0.01f, 90)
        }

        /** Scrollwork like on an old gilded frame. */
        fun scrolls() {
            for (k in 0..1) {
                isMirrored = k == 1
                val y = k * PERIOD / 2
                val end = y + PERIOD / 2
                val stem = bend(0.13f, y - 0.12f, 0.06f, y + 0.22f, 0.6f, y, 0.9f, y + 0.2f, 1f, y + 0.78f, 0.87f, end - 0.12f)
                line(stem, 0.03f, 0.08f, 0.03f)
                val scroll = coil(0.47f, y + 0.66f, -1.25f, 1.62f, 0.41f, 0.045f, -1, 0.8f)
                line(scroll, 0.085f, 0.05f, 0.022f)
                dot(0.47f, y + 0.66f, 0.06f)
                val tendril = coil(0.79f, y + 1.07f, 2.75f, 1.15f, 0.16f, 0.03f, 1)
                line(tendril, 0.05f, 0.03f, 0.018f)
                dot(0.79f, y + 1.07f, 0.036f)
                leaf(scroll, 0.13f, 1, 0.27f, 0.085f, 0.3f, 1.15f)
                leaf(scroll, 0.27f, 1, 0.33f, 0.095f, 0.3f, 1.15f)
                leaf(scroll, 0.40f, 1, 0.27f, 0.085f, 0.3f, 1.15f)
                leaf(scroll, 0.30f, -1, 0.20f, 0.06f, 0.35f, 0.6f)
                leaf(scroll, 0.52f, -1, 0.16f, 0.05f, 0.35f, 0.6f)
                leaf(stem, 0.34f, -1, 0.30f, 0.085f, 0.3f, 1f)
                leaf(stem, 0.80f, 1, 0.22f, 0.06f, 0.3f, 0.9f)
                leaf(tendril, 0.20f, 1, 0.16f, 0.05f, 0.3f, 1f)
                dot(0.10f, y + 1f, 0.026f)
                dot(0.16f, y + 1.08f, 0.018f)
            }
        }

        private fun flower(x: Float, y: Float, r: Float, turn: Float) {
            ink.alpha = 210
            for (i in 0..4) {
                val a = turn + i * 2 * PI.toFloat() / 5
                val side = a + PI.toFloat() / 2
                val shape = Path()
                fun p(along: Float, across: Float) = floatArrayOf(x + (cos(a) * along + cos(side) * across) * r, y + (sin(a) * along + sin(side) * across) * r)
                val s = p(0.14f, 0f)
                val c = arrayOf(p(0.35f, -0.62f), p(0.95f, -0.52f), p(1f, -0.12f), p(0.84f, 0f), p(1f, 0.12f), p(0.95f, 0.52f), p(0.35f, 0.62f))
                for (o in -1..1) {
                    val down = o * PERIOD
                    fun ax(q: FloatArray) = (if (isMirrored) 1 - q[0] else q[0]) * unit
                    fun ay(q: FloatArray) = (q[1] + down) * unit
                    shape.reset()
                    shape.moveTo(ax(s), ay(s))
                    shape.cubicTo(ax(c[0]), ay(c[0]), ax(c[1]), ay(c[1]), ax(c[2]), ay(c[2]))
                    shape.lineTo(ax(c[3]), ay(c[3]))
                    shape.lineTo(ax(c[4]), ay(c[4]))
                    shape.cubicTo(ax(c[5]), ay(c[5]), ax(c[6]), ay(c[6]), ax(s), ay(s))
                    canvas.drawPath(shape, ink)
                }
            }
            ink.alpha = 255
            dot(x, y, r * 0.13f)
        }

        /** Cherry flowers on a thin branch. */
        fun blossoms() {
            for (k in 0..1) {
                isMirrored = k == 1
                val y = k * PERIOD / 2
                val branch = bend(0.18f, y - 0.05f, 0.1f, y + 0.4f, 0.98f, y + 0.7f, 0.82f, y + PERIOD / 2 - 0.05f)
                line(branch, 0.045f, 0.06f, 0.045f)
                line(bend(0.45f, y + 0.55f, 0.2f, y + 0.75f, 0.22f, y + 1f), 0.035f, 0.03f, 0.02f, 120)
                line(bend(0.35f, y + 0.4f, 0.6f, y + 0.3f, 0.8f, y + 0.18f), 0.035f, 0.03f, 0.02f, 120)
                flower(0.40f, y + 0.36f, 0.31f, 0.3f)
                flower(0.24f, y + 1.0f, 0.21f, 0.9f)
                flower(0.84f, y + 0.12f, 0.17f, 0.1f)
                leaf(branch, 0.62f, -1, 0.2f, 0.07f, 0.7f, 0.5f)
                dot(0.70f, y + 0.95f, 0.045f)
                dot(0.60f, y + 1.1f, 0.03f)
                dot(0.12f, y + 0.68f, 0.028f)
            }
        }

        /** A star with four long rays. */
        private fun star(x: Float, y: Float, r: Float) {
            val shape = Path()
            for (o in -1..1) {
                for (i in 0..7) {
                    val a = i * PI.toFloat() / 4
                    val long = if (i % 2 == 0) r else r * 0.18f
                    val px = (x + cos(a) * long * if (i % 4 == 0) 0.72f else 1f) * unit
                    val py = (y + o * PERIOD + sin(a) * long) * unit
                    if (i == 0) shape.moveTo(px, py) else shape.lineTo(px, py)
                }
                shape.close()
            }
            canvas.drawPath(shape, ink)
        }

        /** Stars that a fine line joins, like on an old map of the sky. */
        fun stars() {
            val places = listOf(0.3f to 0.15f, 0.7f to 0.55f, 0.42f to 1.02f, 0.76f to 1.42f, 0.28f to 1.8f, 0.62f to 2.25f)
            ink.alpha = 130
            for (i in places.indices) {
                val (ax, ay) = places[i]
                val (bx, by) = places.getOrNull(i + 1) ?: (places[0].first to places[0].second + PERIOD)
                line(bend(ax, ay, bx, by), 0.018f, 0.018f, 0.018f, 400)
            }
            ink.alpha = 255
            for ((i, p) in places.withIndex()) star(p.first, p.second, if (i % 2 == 0) 0.3f else 0.2f)
            for (i in 0..21) dot(chance(7, i), chance(8, i) * PERIOD, 0.012f + 0.016f * chance(9, i))
        }

        /** The flat faces of a cut stone, each catching the light in its own way. */
        fun facets() {
            val rows = 2
            val step = PERIOD / rows
            fun face(light: Float, vararg p: Float) {
                val shape = Path()
                for (o in -1..1) {
                    shape.moveTo(p[0] * unit, (p[1] + o * PERIOD) * unit)
                    for (i in 2 until p.size step 2) shape.lineTo(p[i] * unit, (p[i + 1] + o * PERIOD) * unit)
                    shape.close()
                }
                ink.alpha = (light * 255).toInt()
                canvas.drawPath(shape, ink)
            }
            for (k in 0 until rows) {
                val y = k * step
                val e = y + step
                // The point where the faces meet lies to one side, by turns.
                val x = if (k == 0) 0.36f else 0.64f
                val m = y + step * if (k == 0) 0.42f else 0.55f
                val l = 0.2f
                val r = 0.8f
                face(0.10f, 0f, y, l, y + 0.2f, l, e - 0.2f, 0f, e)
                face(0.34f, 1f, y, r, y + 0.2f, r, e - 0.2f, 1f, e)
                face(0.62f, 0f, y, 1f, y, r, y + 0.2f, l, y + 0.2f)
                face(0.05f, l, e - 0.2f, r, e - 0.2f, 1f, e, 0f, e)
                face(0.42f, l, y + 0.2f, r, y + 0.2f, x, m)
                face(0.16f, r, y + 0.2f, r, e - 0.2f, x, m)
                face(0.55f, l, y + 0.2f, x, m, l, e - 0.2f)
                face(0.26f, l, e - 0.2f, x, m, r, e - 0.2f)
                // Edges sparkle.
                for (c in listOf(floatArrayOf(l, y + 0.2f), floatArrayOf(r, y + 0.2f), floatArrayOf(l, e - 0.2f), floatArrayOf(r, e - 0.2f))) {
                    ink.alpha = 120
                    line(bend(c[0], c[1], x, m), 0.012f, 0.02f, 0.012f, 160)
                }
                ink.alpha = 255
                star(x, m, 0.13f)
                line(bend(0f, y, l, y + 0.2f), 0.015f, 0.015f, 0.015f, 60)
                line(bend(1f, y, r, y + 0.2f), 0.015f, 0.015f, 0.015f, 60)
            }
            ink.alpha = 255
        }
    }
}
