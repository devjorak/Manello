package com.manello.core

/** A colour in the light and in the shade, as 0xRRGGBB. */
class Tint(val name: String, val lit: Int, val shaded: Int)

/** The hands to choose from. All share one skeleton, so every hand plays every piece. */
enum class HandStyle(
    val title: String,
    /** Colours of the hand itself. */
    val colours: List<Tint>,
    /** What the second choice of colour is for, and its colours. Empty when there is none. */
    val extraName: String,
    val extras: List<Tint>,
    internal val usual: Finish,
) {
    SLIM("Slim", SKINS, "Nails", NAILS, Finish.NATURAL),
    STRONG("Strong", SKINS, "Nails", NAILS, Finish.NATURAL),
    GLAM("Glam", SKINS, "Nails", NAILS.drop(1), Finish.NATURAL),
    GHOUL("Ghoul", GHOSTS, "Claws", CLAWS, Finish.NATURAL),
    ANIME("Anime", SKINS, "Sleeve", CLOTHS, Finish.DRAWN),
    CARTOON("Cartoon", GLOVES, "Arm", ARMS, Finish.DRAWN),
    CAT("Cat", FURS, "Stripes", STRIPES, Finish.NATURAL),
    ROBOT("Robot", METALS, "Lights", LIGHTS, Finish.SHINY),
    SKELETON("Skeleton", BONES, "Cuff", CUFFS, Finish.DRAWN);

    val file = "hand-${name.lowercase()}"

    /** Whether it has bare skin that folds over the joints. */
    val hasFolds get() = this == SLIM || this == STRONG || this == GLAM || this == GHOUL
}

/** How the surface looks. */
enum class Finish(val title: String) {
    NATURAL("Soft"), DRAWN("Drawn"), SHINY("Shiny"), GLASS("Glass"), NEON("Neon"), GALAXY("Galaxy"), RAINBOW("Rainbow");

    /** Whether it moves by itself, so that it has to be drawn all the time. */
    val isAlive get() = this == GALAXY || this == RAINBOW
}

/** One choice of hands. */
data class HandLook(val style: HandStyle = HandStyle.SLIM, val colour: Int = 1, val extra: Int = 0, val finish: Finish = style.usual) {
    fun code() = "${style.name},$colour,$extra,${finish.name}"

    /** The same colours on other hands where that makes sense, or the usual ones. */
    fun with(style: HandStyle) = HandLook(
        style,
        if (style.colours === this.style.colours) colour else if (style.colours === SKINS) 1 else 0,
        if (style.extraName == this.style.extraName && this.style != HandStyle.GLAM && style != HandStyle.GLAM) extra else 0,
        if (finish == this.style.usual) style.usual else finish,
    )

    /** Lit and shaded: the hand, the first and the second extra colour. Six colours of three parts. */
    fun tints(): FloatArray {
        val main = style.colours[colour]
        val pick = style.extras.getOrNull(extra)
        val (first, second) = when (style) {
            HandStyle.SLIM, HandStyle.STRONG -> (if (extra == 0) nail(main) else pick!!) to main
            HandStyle.GLAM -> pick!! to GOLD
            HandStyle.GHOUL -> pick!! to IRON
            HandStyle.ANIME -> (if (pick!!.name == "White") NAVY else WHITE) to pick
            HandStyle.CARTOON -> Tint("", mix(main.shaded, 0x101018, 0.55), mix(main.shaded, 0x101018, 0.7)) to pick!!
            HandStyle.CAT -> CLAW to pick!!
            HandStyle.ROBOT -> pick!! to RUBBER
            HandStyle.SKELETON -> pick!! to COAT
        }
        val all = when (finish) {
            Finish.NEON -> {
                val bright = if (style == HandStyle.ROBOT) pick!!.lit else vivid(main.lit)
                listOf(mix(bright, 0x05060C, 0.72), mix(bright, 0x05060C, 0.9), bright, bright, mix(bright, 0x05060C, 0.6), mix(bright, 0x05060C, 0.85))
            }
            Finish.GALAXY -> listOf(0x3A2E86, 0x15103F, 0xC24BC8, 0x8A2FB0, 0x4C3FA8, 0x1D1650)
            else -> listOf(main.lit, main.shaded, first.lit, first.shaded, second.lit, second.shaded)
        }
        return FloatArray(18) { part(all[it / 3], it % 3) }
    }

    fun ink(): FloatArray {
        val main = style.colours[colour]
        val line = when (finish) {
            Finish.NEON -> if (style == HandStyle.ROBOT) style.extras[extra].lit else vivid(main.lit)
            Finish.GALAXY -> 0xB9A4FF
            Finish.GLASS -> mix(main.lit, 0xFFFFFF, 0.5)
            Finish.NATURAL -> mix(main.shaded, 0x1A0C10, 0.5)
            else -> mix(main.shaded, 0x120A10, 0.68)
        }
        return FloatArray(3) { part(line, it) }
    }

    /** Crisp steps, gloss, see-through, own light of the first extra colour. */
    fun surface() = floatArrayOf(
        if (finish == Finish.DRAWN) 1f else 0f,
        if (finish == Finish.SHINY) 0.7f else if (finish == Finish.GLASS) 0.6f else 0f,
        if (finish == Finish.GLASS) 1f else 0f,
        if (style == HandStyle.ROBOT) 1f else 0f,
    )

    val effect get() = when (finish) { Finish.NEON -> 1f; Finish.GALAXY -> 2f; Finish.RAINBOW -> 3f; else -> 0f }

    companion object {
        /** Reads what [code] wrote. Anything else gives the usual hands. */
        fun of(code: String?): HandLook {
            val p = code?.split(',') ?: return HandLook()
            return try {
                val style = HandStyle.valueOf(p[0])
                HandLook(style, p[1].toInt().coerceIn(style.colours.indices), p[2].toInt().coerceIn(0, maxOf(0, style.extras.size - 1)), Finish.valueOf(p[3]))
            } catch (old: RuntimeException) {
                HandLook()
            }
        }

        /** The colour a natural nail has on this skin. */
        private fun nail(skin: Tint) = Tint("", mix(skin.lit, 0xFFDCDA, 0.6), mix(skin.shaded, 0xCC8C88, 0.45))

        private fun part(c: Int, i: Int) = (c shr (16 - i * 8) and 255) / 255f

        private fun mix(a: Int, b: Int, t: Double): Int {
            var out = 0
            for (s in intArrayOf(16, 8, 0)) out = out or (((a shr s and 255) * (1 - t) + (b shr s and 255) * t).toInt() shl s)
            return out
        }

        /** Pushes a colour as far as it goes from grey. */
        private fun vivid(c: Int): Int {
            val p = IntArray(3) { c shr (16 - it * 8) and 255 }
            val low = p.min()
            val span = maxOf(1, p.max() - low)
            // A colour that is nearly grey has no hue to push. It glows in ice blue.
            if (span < 16) return 0x9FE8FF
            var out = 0
            for (i in 0..2) out = out or ((70 + (p[i] - low) * 185 / span) shl (16 - i * 8))
            return out
        }
    }
}

private val SKINS = listOf(
    Tint("Porcelain", 0xFFEFE6, 0xCB9488), Tint("Peach", 0xFFE6CC, 0xB27566), Tint("Golden", 0xFAD7AE, 0xA86C4A), Tint("Honey", 0xEDBE8C, 0x935C38),
    Tint("Caramel", 0xD9A06E, 0x7E4A2C), Tint("Bronze", 0xB97F52, 0x633820), Tint("Cocoa", 0x8E5B3B, 0x452616), Tint("Ebony", 0x64402C, 0x2C1810),
    Tint("Lavender", 0xDCCBFF, 0x8B74C9), Tint("Frost", 0xC4E6FF, 0x5B8CC4), Tint("Mint", 0xC2F0CF, 0x57A07E), Tint("Rose", 0xFFC4D6, 0xC96488),
)

private val NAILS = listOf(
    Tint("Natural", 0xFFDCDA, 0xCC8C88), Tint("Red", 0xE8203C, 0x8C0A20), Tint("Rose", 0xFF8FB4, 0xC44E7C), Tint("Nude", 0xF2C4AE, 0xB07F6C), Tint("White", 0xFFFFFF, 0xB9B6C6),
    Tint("Black", 0x3A3844, 0x100E16), Tint("Gold", 0xFFD873, 0xA87418), Tint("Sky", 0x6CC8FF, 0x2874B8), Tint("Mint", 0x7FE8C2, 0x2F9A78), Tint("Violet", 0xB88CFF, 0x6A3EC0),
)

private val CLOTHS = listOf(
    Tint("Navy", 0x3E568F, 0x1E2A52), Tint("White", 0xFFFFFF, 0xB4BCD6), Tint("Black", 0x44424F, 0x18161F), Tint("Red", 0xE84558, 0x8E1C34), Tint("Pink", 0xFFA8C8, 0xC8648E),
    Tint("Green", 0x58B088, 0x24604A), Tint("Purple", 0x9A78E0, 0x523A98), Tint("Orange", 0xFF9E4A, 0xB85A1C),
)

private val GLOVES = listOf(
    Tint("White", 0xFFFFFF, 0xB8C2DC), Tint("Cream", 0xFFF3D2, 0xCDB182), Tint("Yellow", 0xFFDC4A, 0xCC8E14), Tint("Red", 0xFF5A52, 0xA82236), Tint("Blue", 0x62B4FF, 0x2662B8),
    Tint("Green", 0x7EDC72, 0x2E8A48), Tint("Pink", 0xFFA6CE, 0xCE5E96), Tint("Purple", 0xB490FF, 0x6440B4),
)

private val ARMS = listOf(
    Tint("Black", 0x3C3A48, 0x16141E), Tint("Brown", 0xA8734C, 0x5E3A24), Tint("Red", 0xE84558, 0x8E1C34), Tint("Blue", 0x4C84E0, 0x24428C), Tint("Green", 0x4CAC64, 0x1E5E38), Tint("Yellow", 0xFFD04A, 0xC08414),
)

private val FURS = listOf(
    Tint("Ginger", 0xFFC27E, 0xC26E30), Tint("Cream", 0xFFF2DC, 0xCBA988), Tint("Grey", 0xC6CAD6, 0x737A8E), Tint("Black", 0x4C4A58, 0x1C1A24), Tint("White", 0xFFFFFF, 0xB6BACE), Tint("Brown", 0xB98660, 0x6A4228), Tint("Pink", 0xFFC2DC, 0xCC6E9C),
)

private val STRIPES = listOf(
    Tint("Rust", 0xDE8440, 0x8C4416), Tint("Dark", 0x55525F, 0x201E28), Tint("Brown", 0x8A5C3C, 0x462A18), Tint("White", 0xFFFFFF, 0xB6BACE), Tint("Violet", 0xA884F0, 0x5E3EAC),
)

private val METALS = listOf(
    Tint("Steel", 0xE6EDF6, 0x6E7C94), Tint("Graphite", 0x757F92, 0x272C3A), Tint("Gold", 0xFFDF92, 0x9A6A1C), Tint("Rose gold", 0xFFCDBE, 0xA8645C), Tint("Red", 0xFF6A5C, 0x8E1A28), Tint("Blue", 0x7AAEFF, 0x24458E), Tint("White", 0xFFFFFF, 0xA9B2C8),
)

private val LIGHTS = listOf(
    Tint("Cyan", 0x5CF2FF, 0x5CF2FF), Tint("Magenta", 0xFF5CD0, 0xFF5CD0), Tint("Lime", 0xA6FF5C, 0xA6FF5C), Tint("Orange", 0xFFA73C, 0xFFA73C), Tint("Red", 0xFF4A4A, 0xFF4A4A), Tint("Violet", 0xB07CFF, 0xB07CFF),
)

private val BONES = listOf(
    Tint("Ivory", 0xFFF8E6, 0xA8967C), Tint("Snow", 0xFFFFFF, 0x9AA4BC), Tint("Slime", 0xB4FF8A, 0x3E9A46), Tint("Ghost", 0xA6ECFF, 0x3E82B8), Tint("Candy", 0xFFACD6, 0xC0508E), Tint("Coal", 0x625E6E, 0x211E2A),
)

private val GHOSTS = listOf(
    Tint("Pale", 0xECE8EC, 0x746C84), Tint("Ash", 0xD6D6DE, 0x60606F), Tint("Moon", 0xDDE8F7, 0x687A9E), Tint("Peach", 0xFBE3D2, 0xAC7568), Tint("Shadow", 0x77727F, 0x2A2731),
)

private val CLAWS = listOf(
    Tint("Black", 0x2C2A34, 0x08070B), Tint("Blood", 0xC01428, 0x4E0410), Tint("Bone", 0xFFFDF4, 0xB4A696), Tint("Violet", 0x7A48D8, 0x2E1468), Tint("Silver", 0xE6EDF6, 0x6E7C94),
)

private val CUFFS = listOf(
    Tint("Wine", 0xC2304E, 0x701430), Tint("Violet", 0x9466E0, 0x4A2C90), Tint("Sea", 0x3FB4A8, 0x176460), Tint("Royal", 0x4A78E0, 0x213C92), Tint("Moss", 0x7EA050, 0x3E5828), Tint("Gold", 0xF2BE4A, 0xA06A18), Tint("White", 0xFFFFFF, 0xB4BCD6),
)

private val COAT = Tint("Coat", 0x3A3644, 0x15121C)
private val IRON = Tint("Iron", 0x676B77, 0x15161B)
private val WHITE = Tint("White", 0xFFFFFF, 0xC0C8DE)
private val NAVY = Tint("Navy", 0x3E568F, 0x1E2A52)
private val GOLD = Tint("Gold", 0xFFE08A, 0xA87A20)
private val CLAW = Tint("Claw", 0xFFFDF4, 0xC8B8A6)
private val RUBBER = Tint("Rubber", 0x4A5064, 0x1C2030)
