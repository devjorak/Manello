package com.manello.piano.ui

import androidx.compose.runtime.Immutable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.toArgb
import com.manello.core.Hand

/**
 * The colours of both hands: for the falling notes, for the sheet on a dark picture, and darker ones to read on paper.
 *
 * Some pairs flow: they go through a row of colours while the music plays, and begin again. The colour of a note
 * follows from the time it is struck, so it is the same on the stage, on the sheet and in a video.
 */
@Immutable
class NoteColours private constructor(val id: String, val title: String, lefts: List<Color>, rights: List<Color>) {
    private class Shades(row: List<Color>) {
        private val steps = if (row.size == 1) 1 else STEPS
        private val plain = List(steps) { i ->
            val at = i * row.size / steps.toFloat()
            lerp(row[at.toInt()], row[(at.toInt() + 1) % row.size], at % 1)
        }
        private val inks = plain.map(::inkOf)
        private val lights = plain.map(::lightOf)

        private fun at(time: Double) = if (steps == 1) 0 else Math.floorMod((time / PERIOD * steps).toInt(), steps)
        fun plain(time: Double) = plain[at(time)]
        fun ink(time: Double) = inks[at(time)]
        fun light(time: Double) = lights[at(time)]
    }

    private val leftShades = Shades(lefts)
    private val rightShades = Shades(rights)

    val left = lefts[0]
    val right = rights[0]
    val flows = lefts.size > 1

    /** What stands for this pair in a small picture, from left to right. */
    val samples = if (flows) lefts else listOf(left, right)
    val isOwn get() = id[0] == '#'

    private fun shades(hand: Hand) = if (hand == Hand.LEFT) leftShades else rightShades

    /** For a note that is struck at [time]. */
    fun of(hand: Hand?, time: Double) = if (hand == null) Palette.Trouble else shades(hand).plain(time)

    /** On white paper. */
    fun ink(hand: Hand?, time: Double) = if (hand == null) Palette.Trouble else shades(hand).ink(time)

    /** On a dark picture. */
    fun light(hand: Hand?, time: Double) = if (hand == null) Palette.Trouble else shades(hand).light(time)

    override fun equals(other: Any?) = other is NoteColours && other.id == id
    override fun hashCode() = id.hashCode()
    override fun toString() = id

    companion object {
        private const val STEPS = 120

        /** Seconds until a flowing pair begins again. */
        private const val PERIOD = 60.0

        private fun pair(id: String, title: String, left: Long, right: Long) = NoteColours(id, title, listOf(Color(left)), listOf(Color(right)))

        /** The right hand is a little ahead of the left one, so that the two can be told apart. */
        private fun flow(id: String, title: String, vararg row: Long) = row.map { Color(it) }.let { NoteColours(id, title, it, it.drop(1) + it[0]) }

        val STARLIGHT = pair("STARLIGHT", "Violet and ice", 0xFF8B7BFF, 0xFF8FD6FF)
        val ROSE = pair("ROSE", "Violet and rose", 0xFFB195FF, 0xFFFF8FB8)
        val RAINBOW = flow("RAINBOW", "Rainbow", 0xFFFF5D6C, 0xFFFF9F45, 0xFFFFE05C, 0xFF6BE675, 0xFF4FD8F0, 0xFF6C8CFF, 0xFFB877FF, 0xFFFF77C8)

        val entries = listOf(
            STARLIGHT,
            pair("CLASSIC", "Blue and green", 0xFF63B4FF, 0xFF86E65A),
            RAINBOW,
            flow("AURORA", "Aurora", 0xFF4DE8A0, 0xFF3FD6D0, 0xFF5AA2FF, 0xFF8E7BFF, 0xFF5AA2FF, 0xFF3FD6D0),
            flow("SUNSET", "Sunset", 0xFFFFC857, 0xFFFF9152, 0xFFFF6B7D, 0xFFC76BFF, 0xFFFF6B7D, 0xFFFF9152),
            flow("SEASONS", "Four seasons", 0xFFFF9EC4, 0xFF7BE07A, 0xFFFFA24D, 0xFF9CCBFF),
            pair("MINT", "Gold and mint", 0xFFF4B44E, 0xFF52D6AA),
            pair("ICE", "Fire and ice", 0xFFFF8A4C, 0xFF55D3FF),
            ROSE,
            pair("SAKURA", "Sakura", 0xFFFF7FAF, 0xFFFFD3E2),
            pair("ISLANDS", "Sea and sun", 0xFF4F8DFF, 0xFFFFD23F),
            pair("BASIL", "Basil and tomato", 0xFF4CCB7B, 0xFFFF6A5C),
            pair("RUBY", "Ruby and sapphire", 0xFFFF4D6D, 0xFF5686FF),
            pair("NEON", "Neon city", 0xFFFF45E0, 0xFF3DF0FF),
            pair("LAVA", "Lava", 0xFFFF5426, 0xFFFFC23D),
            pair("OCEAN", "Ocean", 0xFF2E8FFF, 0xFF3DE8D0),
            pair("GRAPE", "Grape", 0xFF8E4DFF, 0xFFEE7BFF),
            pair("FOREST", "Forest", 0xFF2FAF6A, 0xFFC5E86C),
            pair("CANDY", "Lemon and aqua", 0xFFFFE066, 0xFF5CE8E0),
            pair("MOON", "Silver and gold", 0xFFC8D2EA, 0xFFF2D08A),
            pair("SNOW", "Snow", 0xFFBFD4F5, 0xFFFFFFFF),
            pair("GOLD", "All gold", 0xFFE9B44C, 0xFFFFD98A),
        )

        fun own(left: Color, right: Color) = NoteColours(hex(left) + hex(right), "Your own", listOf(left.copy(alpha = 1f)), listOf(right.copy(alpha = 1f)))

        fun of(id: String?): NoteColours? = entries.firstOrNull { it.id == id } ?: id?.takeIf { it.length == 14 }?.let {
            val left = colour(it.substring(0, 7))
            val right = colour(it.substring(7))
            if (left != null && right != null) own(left, right) else null
        }
    }
}

/** Such as #8B7BFF. */
internal fun hex(color: Color) = "#%06X".format(color.toArgb() and 0xFFFFFF)

/** Reads what [hex] writes, with or without the sign, or null. */
internal fun colour(text: String): Color? = text.trim().removePrefix("#").takeIf { it.length == 6 }?.toIntOrNull(16)?.let { Color(0xFF000000.toInt() or it) }

/** The same colour, dark enough to be read on the paper. */
private fun inkOf(color: Color): Color {
    var ink = color
    repeat(40) { if ((Palette.Paper.luminance() + 0.05f) / (ink.luminance() + 0.05f) < 4.6f) ink = lerp(ink, Color(0xFF120A1E), 0.06f) }
    return ink
}

/** The same colour, bright enough to be read on a dark picture. */
private fun lightOf(color: Color): Color {
    var light = color
    repeat(40) { if (light.luminance() < 0.34f) light = lerp(light, Color.White, 0.06f) }
    return light
}
