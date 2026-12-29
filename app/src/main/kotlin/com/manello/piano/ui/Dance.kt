package com.manello.piano.ui

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.lerp
import com.manello.core.Hand
import com.manello.core.PlayedNote
import com.manello.core.Score
import com.manello.core.TempoMap
import kotlin.math.cos
import kotlin.math.sin

/**
 * The lights that jump from note to note on the animated sheet, one for each staff, and one for each head of a chord.
 *
 * Where a light is follows from the time alone, so videos show the same as the screen. Along the staff it goes with
 * the music, and up and down it flies in an arc that lands on the next head at the moment that head sounds.
 */
internal class Dance(private val score: Score, notes: List<PlayedNote>, private val tempo: TempoMap) {
    /** Heads that sound together. [x] is the middle of the heads, [ys] count down from the middle line of the staff, in spaces. */
    private class Stop(var time: Double, val x: Double, val ys: DoubleArray, val end: Double)

    private val stops: List<List<Stop>> = (0..1).map { staff ->
        class Struck(val time: Double, val x: Double, val y: Double, val end: Double)
        val heads = score.bars.flatMap { bar -> bar.chords[staff] }.flatMap { c ->
            c.heads.filter { !it.isContinuation }.map { h -> Struck(notes[h.index].note.start, c.x + h.dx + c.headWidth / 2, h.y, score.endOf(h.index)) }
        }.sortedBy { it.time }
        val all = ArrayList<Stop>()
        var i = 0
        while (i < heads.size) {
            var j = i + 1
            while (j < heads.size && heads[j].time - heads[i].time < TOGETHER) j++
            val group = heads.subList(i, j)
            all += Stop(group[0].time, group.map { it.x }.average(), group.map { it.y }.distinct().sorted().toDoubleArray(), group.maxOf { it.end })
            i = j
        }
        all
    }

    private fun lastAt(staff: Int, time: Double) = stops[staff].let { all ->
        var low = 0
        var high = all.size
        while (low < high) ((low + high) / 2).let { if (all[it].time <= time) low = it + 1 else high = it }
        low - 1
    }

    /** How far a head lies from where the music is at its moment. */
    private fun shift(s: Stop) = s.x - place(s.time)
    private fun place(time: Double) = score.xAt(tempo.toBeats(time))

    private val path = Path()

    /** The glow around notes that sound. Goes behind the notes. */
    fun DrawScope.drawGlow(time: Double, origin: Float, space: Float, middles: FloatArray, colours: NoteColours) {
        for (staff in 0..1) {
            var i = lastAt(staff, time)
            var seen = 0
            while (i >= 0 && seen < 12) {
                val s = stops[staff][i]
                val age = (time - s.time).toFloat()
                val rest = (time - s.end).toFloat()
                if (rest < 0.25f) {
                    val color = colours.light(HANDS[staff], s.time)
                    val light = (0.34f + 0.5f * (1 - age / 0.4f).coerceAtLeast(0f)) * (1 - rest / 0.25f).coerceIn(0f, 1f)
                    val glow = light / kotlin.math.sqrt(s.ys.size.toFloat())
                    val radius = space * (1.7f + 1.1f * (1 - age / 0.35f).coerceAtLeast(0f))
                    for (y in s.ys) {
                        val at = Offset(origin + (s.x * space).toFloat(), middles[staff] + (y * space).toFloat())
                        if (at.x < -radius || at.x > size.width + radius) continue
                        drawCircle(Brush.radialGradient(0f to color.copy(alpha = glow), 0.45f to color.copy(alpha = glow * 0.45f), 1f to Color.Transparent, center = at, radius = radius), radius, at, blendMode = BlendMode.Plus)
                    }
                }
                i--
                seen++
            }
        }
    }

    /** The lights, their trails and the sparks where they land. [from] and [to] are the places the page or line shows. */
    fun DrawScope.drawLights(time: Double, origin: Float, space: Float, middles: FloatArray, colours: NoteColours, from: Double = Double.NEGATIVE_INFINITY, to: Double = Double.POSITIVE_INFINITY) {
        for (staff in 0..1) {
            val all = stops[staff].ifEmpty { null } ?: continue
            val now = lastAt(staff, time)
            fun at(x: Double, y: Double) = Offset(origin + (x * space).toFloat(), middles[staff] + (y * space).toFloat())
            for (i in now downTo maxOf(0, now - 6)) if (time - all[i].time < BURST && all[i].x in from..to) for (y in all[i].ys) burst(at(all[i].x, y), (time - all[i].time).toFloat() / BURST.toFloat(), colours.light(HANDS[staff], all[i].time), space, i)
            // The trail may reach back over several notes when they are fast.
            for (i in now downTo -1) {
                if (i >= 0 && i < now && all[i + 1].time < time - TRAIL) break
                val b = all.getOrNull(i + 1) ?: continue
                // Out of nowhere at the start, on a new line and after a long silence, or else from the note before.
                val a = all.getOrNull(i)?.takeIf { b.time - it.time < LONG && (it.x in from..to) } ?: b.takeIf { it.x in from..to }?.let { Stop(it.time - LEAD, it.x - 6, DoubleArray(it.ys.size) { n -> it.ys[n] - 4 }, it.time) } ?: continue
                val end = minOf(time, b.time)
                val begin = maxOf(time - TRAIL, a.time)
                if (end <= begin) continue
                val color = colours.light(HANDS[staff], b.time)
                val count = maxOf(a.ys.size, b.ys.size)
                // Light adds up. A chord must not burn white.
                val glow = 1 / kotlin.math.sqrt(count.toFloat())
                val isIntro = a.end == b.time && a.x == b.x - 6
                val rise = (1.3 + 0.32 * (b.x - a.x)).coerceIn(1.5, 4.6)
                val shiftA = shift(a)
                val shiftB = shift(b)
                for (n in 0 until count) {
                    val ya = a.ys[n * a.ys.size / count]
                    val yb = b.ys[n * b.ys.size / count]
                    fun where(t: Double): Offset {
                        val u = (t - a.time) / (b.time - a.time)
                        val x = if (isIntro) a.x + (b.x - a.x) * u else place(t) + shiftA + (shiftB - shiftA) * u
                        return at(x, ya + (yb - ya) * u - rise * 4 * u * (1 - u))
                    }
                    trail(begin, end, time, color, space, glow, ::where)
                    if (time < b.time) light(where(time), color, space, glow, if (isIntro) ((time - a.time) / 0.3).toFloat().coerceIn(0f, 1f) else 1f)
                }
            }
        }
    }

    /** Thin and faint where it began, and thick and bright at the light. */
    private fun DrawScope.trail(begin: Double, end: Double, now: Double, color: Color, space: Float, glow: Float, where: (Double) -> Offset) {
        val points = Array(SAMPLES + 1) { where(begin + (end - begin) * it / SAMPLES) }
        val first = points[0]
        val last = points[SAMPLES]
        if (last.x < -space || first.x > size.width + space || last.x - first.x < 0.5f) return
        fun strength(i: Int) = (1 - (now - (begin + (end - begin) * i / SAMPLES)) / TRAIL).toFloat().coerceIn(0f, 1f)
        fun shape(wide: Float) {
            path.reset()
            for (side in intArrayOf(1, -1)) for (k in 0..SAMPLES) {
                val i = if (side == 1) k else SAMPLES - k
                val p = points[maxOf(0, i - 1)]
                val q = points[minOf(SAMPLES, i + 1)]
                val length = (q - p).getDistance().coerceAtLeast(0.01f)
                val half = side * space * wide * (0.04f + 0.96f * strength(i) * strength(i)) / 2
                val x = points[i].x - (q.y - p.y) / length * half
                val y = points[i].y + (q.x - p.x) / length * half
                if (side == 1 && k == 0) path.moveTo(x, y) else path.lineTo(x, y)
            }
            path.close()
        }
        val s0 = strength(0)
        val s1 = strength(SAMPLES)
        shape(1.15f)
        drawPath(path, Brush.horizontalGradient(listOf(color.copy(alpha = 0.03f * s0 * glow), color.copy(alpha = 0.3f * s1 * glow)), first.x, last.x), blendMode = BlendMode.Plus)
        shape(0.42f)
        drawPath(path, Brush.horizontalGradient(0f to color.copy(alpha = 0.25f * s0), 0.7f to color.copy(alpha = 0.25f * s0 + 0.55f * s1), 1f to lerp(color, Color.White, 0.6f).copy(alpha = s1), startX = first.x, endX = last.x))
    }

    private fun DrawScope.light(at: Offset, color: Color, space: Float, glow: Float, strength: Float) {
        val radius = space * 1.7f
        drawCircle(Brush.radialGradient(0f to color.copy(alpha = 0.85f * strength * glow), 0.35f to color.copy(alpha = 0.4f * strength * glow), 1f to Color.Transparent, center = at, radius = radius), radius, at, blendMode = BlendMode.Plus)
        drawCircle(lerp(color, Color.White, 0.85f).copy(alpha = strength), space * 0.42f, at)
    }

    private fun DrawScope.burst(at: Offset, u: Float, color: Color, space: Float, seed: Int) {
        if (at.x < -space * 3 || at.x > size.width + space * 3) return
        val fade = (1 - u) * (1 - u)
        val flown = 1 - fade
        drawCircle(lerp(color, Color.White, 0.4f).copy(alpha = 0.75f * fade), space * (0.7f + 1.5f * flown), at, style = Stroke(space * 0.16f * (1 - u) + 0.5f))
        for (k in 0..5) {
            val angle = (k * 1.05f + seed * 2.4f)
            val far = space * (0.9f + 2.1f * flown * (0.6f + 0.4f * ((seed * 7 + k * 5) % 5) / 4f))
            drawCircle(lerp(color, Color.White, 0.55f).copy(alpha = fade), space * 0.17f * (1 - u * 0.6f), at + Offset(cos(angle) * far, sin(angle) * far + space * 0.9f * u * u))
        }
    }

    private companion object {
        val HANDS = arrayOf(Hand.RIGHT, Hand.LEFT)
        const val TOGETHER = 0.035
        const val TRAIL = 0.55
        const val BURST = 0.5
        const val LEAD = 0.9

        /** After a silence as long as this, a light goes out and comes in anew. */
        const val LONG = 4.0
        const val SAMPLES = 14
    }
}
