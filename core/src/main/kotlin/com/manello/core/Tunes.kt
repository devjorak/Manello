package com.manello.core

/**
 * Tunes that everybody knows, arranged for two hands here, and pop pieces written for this app.
 * The tunes are traditional, or their composers died so long ago that they belong to everyone.
 */
object Tunes {
    /** What the left hand does with a chord. */
    private enum class Style { WALTZ, MARCH, FLOW, SIX, POP, STILL, CARPET }

    /**
     * [melody] is written like in [Demos], with "|" between bars. [chords] has the same bars, with one or
     * more chords in each. They share the bar evenly.
     */
    private class Tune(
        val id: String, val title: String, val composer: String, val bpm: Double, val top: Int, val bottom: Int, val fifths: Int, val style: Style,
        val melody: String, val chords: String, val pickup: Double = 0.0, val upbeat: String = "", val times: Int = 1,
        /** Plain tunes sound better with a second note below the first beat of every bar. */
        val isFull: Boolean = true,
    )

    val all get() = tunes.map { t -> Demos.Demo(t.id, t.title, t.composer) { arrange(t) } }

    /** Classical pieces in an easy version for two hands, by id. */
    val classics = listOf("canon", "swan-lake", "cancan")

    /** Songs under these headings, by id. */
    val sections: List<Pair<String, List<String>>> get() = listOf(
        "Original pop songs" to listOf("neon-rain", "slow-sunset", "runaway", "after-two"),
        "Songs everybody knows" to listOf("greensleeves", "scarborough", "sakura", "korobeiniki", "amazing-grace", "saints", "auld-lang-syne", "birthday", "twinkle"),
        "Christmas" to listOf("bells", "jingle-bells", "silent-night", "deck-the-halls", "joy-to-the-world", "merry-christmas"),
    )

    private fun bars(text: String) = text.split('|').map { it.trim() }.filter { it.isNotEmpty() }

    private fun arrange(t: Tune): Song {
        val full = t.top * 4.0 / t.bottom
        val tune = bars(t.melody)
        val harmony = bars(t.chords)
        val writer = Demos.Writer(t.title, t.bpm, t.top, t.bottom, t.pickup, t.fifths)
        val right = StringBuilder(t.upbeat)
        val left = StringBuilder(if (t.pickup > 0) "-/${t.pickup}" else "")
        val inner = StringBuilder(left)
        for (time in 1..t.times) for ((i, bar) in tune.withIndex()) {
            val names = harmony[i % harmony.size].split(' ')
            val isLast = time == t.times && i == tune.size - 1
            right.append(' ').append(bar)
            // Around the bar, not only in it: the upbeat of the next time belongs to the last bar.
            for (name in names) {
                left.append(' ').append(accompany(Chord.of(name), full / names.size, if (isLast) Style.STILL else t.style))
            }
            inner.append(' ').append(if (t.isFull) support(bar, Chord.of(names[0]), full) else "-/$full")
        }
        writer.part(Hand.RIGHT, 88, right.toString()).part(Hand.RIGHT, 62, inner.toString()).part(Hand.LEFT, 62, left.toString())
        return writer.song()
    }

    private class Chord(val root: Int, val third: Int, val fifth: Int, val seventh: Int?) {
        companion object {
            /** "Am", "Bb", "G7", "Cmaj7", "E5". */
            fun of(name: String): Chord {
                val long = name.length > 1 && name[1] in "#b"
                val step = intArrayOf(9, 11, 0, 2, 4, 5, 7)[name[0] - 'A'] + if (!long) 0 else if (name[1] == '#') 1 else -1
                val kind = name.drop(if (long) 2 else 1)
                val root = Math.floorMod(step, 12)
                val third = if (kind == "5") 7 else if (kind == "m" || kind == "m7") 3 else 4
                return Chord(root, third, 7, if (kind == "maj7") 11 else if (kind.endsWith("7")) 10 else null)
            }
        }

        /** The bass lies between E2 and D sharp 3. */
        val bass = if (root >= 4) 36 + root else 48 + root
        val pitches get() = listOfNotNull(root, (root + third) % 12, (root + fifth) % 12, seventh?.let { (root + it) % 12 })
        fun key(up: Int) = pitchName(bass + up).replace('♯', '#')
    }

    private fun accompany(c: Chord, beats: Double, style: Style): String {
        val low = c.key(0)
        // Close above the bass a third sounds muddy, so chords sit higher when the bass is low.
        val body = listOf(c.third, c.seventh ?: c.fifth, c.fifth).distinct().map { if (c.bass + it < 48) it + 12 else it }.sorted().take(2).joinToString("+") { c.key(it) }
        fun repeat(pattern: List<Int>, step: Double): String {
            val n = Math.round(beats / step).toInt()
            return (0 until n).joinToString(" ") { c.key(pattern[it % pattern.size]) + "/$step" }
        }
        return when (style) {
            Style.STILL -> "$low+${c.key(c.fifth)}/$beats"
            Style.WALTZ -> if (beats < 2) "$low+${c.key(c.fifth)}/$beats" else "$low/1 " + List(Math.round(beats).toInt() - 1) { "$body/1" }.joinToString(" ")
            Style.MARCH -> if (beats < 2) "$low+${c.key(c.fifth)}/$beats" else List(Math.round(beats / 2).toInt()) { "${if (it % 2 == 0) low else c.key(c.fifth - 12).takeIf { _ -> c.bass + c.fifth - 12 >= 36 } ?: c.key(c.fifth)}/1 $body/1" }.joinToString(" ")
            Style.FLOW -> repeat(listOf(0, c.fifth, 12, c.fifth), 0.5)
            Style.SIX -> repeat(listOf(0, c.fifth, 12), 0.5)
            Style.POP -> if (beats < 4) repeat(listOf(0, c.fifth, 12, c.fifth), 0.5) else repeat(listOf(0, c.fifth, 12, 12 + c.third, 12, c.fifth, 12, c.fifth), 0.5)
            Style.CARPET -> "$low+${c.key(c.fifth)}/${beats * 0.375} ${c.key(12)}/${beats * 0.125} ${c.key(c.fifth)}/${beats * 0.25} $body/${beats * 0.25}"
        }
    }

    /** One quiet chord note below the tune where a bar begins, for as long as the first tune note lasts. */
    private fun support(bar: String, chord: Chord, full: Double): String {
        val first = bar.split(' ')[0]
        val key = first.substringBefore('/')
        val length = first.substringAfter('/', "1").toDouble()
        if (key == "-" || '+' in key || length < 0.75) return "-/$full"
        val top = Demos.pitch(key)
        val below = (top - 9..top - 3).lastOrNull { it % 12 in chord.pitches && it >= 60 } ?: return "-/$full"
        val rest = full - length
        return pitchName(below).replace('♯', '#') + "/$length" + if (rest > 0) " -/$rest" else ""
    }

    private const val CANON_TUNE = """F#5/2 E5 | D5/2 C#5 | B4/2 A4 | B4/2 C#5
        | D5/2 C#5 | B4/2 A4 | G4/2 F#4 | G4/2 E4
        | D4/1 F#4 A4 G4 | F#4/1 D4 F#4 E4 | D4/1 B3 D4 A4 | G4/1 B4 A4 G4
        | F#4/1 D4 E4 C#5 | D5/1 F#5 A5 A4 | B4/1 G4 A4 F#4 | D4/1 D5 D5/1.5 C#5/0.5
        | A5/0.5 F#5/0.25 G5 A5/0.5 F#5/0.25 G5 A5/0.25 A4 B4 C#5 D5 E5 F#5 G5
        | F#5/0.5 D5/0.25 E5 F#5/0.5 F#4/0.25 G4 A4 B4 A4 G4 A4 F#4 G4 A4
        | G4/0.5 B4/0.25 A4 G4/0.5 F#4/0.25 E4 F#4 E4 D4 E4 F#4 G4 A4 B4
        | G4/0.5 B4/0.25 A4 B4/0.5 C#5/0.25 D5 A4 B4 C#5 D5 E5 F#5 G5 A5
        | F#5/2 E5 | D5/2 C#5 | B4/2 A4 | B4/2 C#5 | D5+F#4/4"""

    private val tunes = listOf(
        Tune("canon", "Canon in D, easy", "Pachelbel, easy", 72.0, 4, 4, 2, Style.FLOW, CANON_TUNE, List(6) { "D A | Bm F#m | G D | G A" }.joinToString(" | ") + " | D", isFull = false),
        Tune(
            "greensleeves", "Greensleeves", "English, traditional", 96.0, 6, 8, 0, Style.SIX,
            """C5/1 D5/0.5 E5/0.75 F5/0.25 E5/0.5 | D5/1 B4/0.5 G4/0.75 A4/0.25 B4/0.5 | C5/1 A4/0.5 A4/0.75 G#4/0.25 A4/0.5 | B4/1 G#4/0.5 E4/1 A4/0.5
             | C5/1 D5/0.5 E5/0.75 F5/0.25 E5/0.5 | D5/1 B4/0.5 G4/0.75 A4/0.25 B4/0.5 | C5/0.75 B4/0.25 A4/0.5 G#4/0.75 F#4/0.25 G#4/0.5 | A4/3
             | G5/1.5 G5/0.75 F#5/0.25 E5/0.5 | D5/1 B4/0.5 G4/0.75 A4/0.25 B4/0.5 | C5/1 A4/0.5 A4/0.75 G#4/0.25 A4/0.5 | B4/1 G#4/0.5 E4/1.5
             | G5/1.5 G5/0.75 F#5/0.25 E5/0.5 | D5/1 B4/0.5 G4/0.75 A4/0.25 B4/0.5 | C5/0.75 B4/0.25 A4/0.5 G#4/0.75 F#4/0.25 G#4/0.5 | A4/3""",
            "Am | G | Am F | E | Am | G | Am E | Am | C | G | Am F | E | C | G | Am E | Am", 0.5, "A4/0.5",
        ),
        Tune(
            "scarborough", "Scarborough Fair", "English, traditional", 108.0, 3, 4, 0, Style.WALTZ,
            """A4/2 A4/1 | E5/1 E5 E5 | B4/1.5 C5/0.5 B4/1 | A4/3 | -/1 E5 G5 | A5/2 G5/1 | E5/1 F#5 D5 | E5/3
             | -/2 A5/1 | A5/2 A5/1 | G5/2 E5/1 | E5/1 D5 C5 | B4/1 G4/2 | A4/2 E5/1 | D5/2 C5/1 | B4/1 A4 G4 | A4/3""",
            "Am | Am | G | Am | C | Am | D | Am | Am | C | C | G | G | Am | G | G | Am",
        ),
        Tune(
            "sakura", "Sakura Sakura", "Japanese, traditional", 84.0, 4, 4, 0, Style.FLOW,
            """A4/1 A4 B4/2 | A4/1 A4 B4/2 | A4/1 B4 C5 B4 | A4/1 B4/0.5 A4 F4/2 | E4/1 C4 E4 F4 | E4/1 E4/0.5 C4 B3/2
             | A4/1 B4 C5 B4 | A4/1 B4/0.5 A4 F4/2 | E4/1 C4 E4 F4 | E4/1 E4/0.5 C4 B3/2 | A4/1 A4 B4/2 | A4/1 A4 B4/2 | E4/1 F4 B4/0.5 A4 F4/1 | E4/4""",
            "A5 | A5 | A5 | F | A5 | E5 | A5 | F | A5 | E5 | A5 | A5 | F | E5", isFull = false,
        ),
        Tune(
            "korobeiniki", "Korobeiniki", "Russian, traditional", 138.0, 4, 4, 0, Style.MARCH,
            """E5/1 B4/0.5 C5 D5/1 C5/0.5 B4 | A4/1 A4/0.5 C5 E5/1 D5/0.5 C5 | B4/1.5 C5/0.5 D5/1 E5 | C5/1 A4 A4/2
             | -/0.5 D5/1 F5/0.5 A5/1 G5/0.5 F5 | E5/1.5 C5/0.5 E5/1 D5/0.5 C5 | B4/1 B4/0.5 C5 D5/1 E5 | C5/1 A4 A4/2
             | E5/1 B4/0.5 C5 D5/1 C5/0.5 B4 | A4/1 A4/0.5 C5 E5/1 D5/0.5 C5 | B4/1.5 C5/0.5 D5/1 E5 | C5/1 A4 A4/2
             | -/0.5 D5/1 F5/0.5 A5/1 G5/0.5 F5 | E5/1.5 C5/0.5 E5/1 D5/0.5 C5 | B4/1 B4/0.5 C5 D5/1 E5 | C5/1 A4 A4/2
             | E5/2 C5 | D5/2 B4 | C5/2 A4 | G#4/2 B4 | E5/2 C5 | D5/2 B4 | C5/1 E5 A5/2 | G#5/4
             | E5/1 B4/0.5 C5 D5/1 C5/0.5 B4 | A4/1 A4/0.5 C5 E5/1 D5/0.5 C5 | B4/1.5 C5/0.5 D5/1 E5 | C5/1 A4 A4/2
             | -/0.5 D5/1 F5/0.5 A5/1 G5/0.5 F5 | E5/1.5 C5/0.5 E5/1 D5/0.5 C5 | B4/1 B4/0.5 C5 D5/1 E5 | C5/1 A4 A4/2""",
            "E | Am | E | Am | Dm | C | E | Am | E | Am | E | Am | Dm | C | E | Am | Am | E | Am | E | Am | E | Am | E | E | Am | E | Am | Dm | C | E | Am",
        ),
        Tune(
            "amazing-grace", "Amazing Grace", "American, traditional", 84.0, 3, 4, 1, Style.WALTZ,
            """G4/2 B4/0.5 G4 | B4/2 A4/1 | G4/2 E4/1 | D4/2 D4/1 | G4/2 B4/0.5 G4 | B4/2 A4/1 | D5/3 | -/2 B4/1
             | D5/2 B4/0.5 G4 | B4/2 A4/1 | G4/2 E4/1 | D4/2 D4/1 | G4/2 B4/0.5 G4 | B4/2 A4/1 | G4/3""",
            "G | G | C | G | G | A7 | D | D7 | G | G7 | C | G | Em | D7 | G", 1.0, "D4/1",
        ),
        Tune(
            "saints", "When the Saints Go Marching In", "American, traditional", 160.0, 4, 4, 0, Style.MARCH,
            """G4/4 | -/1 C4 E4 F4 | G4/4 | -/1 C4 E4 F4 | G4/2 E4 | C4/2 E4 | D4/4 | -/1 E4 E4 D4
             | C4/3 C4/1 | E4/1 G4/2 G4/1 | F4/4 | -/2 E4/1 F4 | G4/2 E4 | C4/2 D4 | C4/4""",
            "C | C | C | C | C | C | G7 | G7 | C | C7 | F | F | C | G7 | C", 3.0, "C4/1 E4 F4",
        ),
        Tune(
            "auld-lang-syne", "Auld Lang Syne", "Scottish, traditional", 92.0, 4, 4, -1, Style.FLOW,
            """F4/1.5 F4/0.5 F4/1 A4 | G4/1.5 F4/0.5 G4/1 A4 | F4/1.5 F4/0.5 A4/1 C5 | D5/3 D5/1 | C5/1.5 A4/0.5 A4/1 F4 | G4/1.5 F4/0.5 G4/1 A4
             | F4/1.5 D4/0.5 D4/1 C4 | F4/3 D5/1 | C5/1.5 A4/0.5 A4/1 F4 | G4/1.5 F4/0.5 G4/1 D5 | C5/1.5 A4/0.5 A4/1 C5 | D5/3 D5/1
             | C5/1.5 A4/0.5 A4/1 F4 | G4/1.5 F4/0.5 G4/1 A4 | F4/1.5 D4/0.5 D4/1 C4 | F4/3""",
            "F | C7 | F | Bb | F | C7 | Bb C | F | F | C7 | F | Bb | F | C7 | Bb C | F", 1.0, "C4/1",
        ),
        Tune(
            "birthday", "Happy Birthday", "Patty and Mildred Hill", 112.0, 3, 4, -1, Style.WALTZ,
            "D4/1 C4 F4 | E4/2 C4/0.75 C4/0.25 | D4/1 C4 G4 | F4/2 C4/0.75 C4/0.25 | C5/1 A4 F4 | E4/1 D4 Bb4/0.75 Bb4/0.25 | A4/1 F4 G4 | F4/2",
            "F | C7 | C7 | F | F | Bb | F C7 | F", 1.0, "C4/0.75 C4/0.25",
        ),
        Tune(
            "twinkle", "Twinkle, Twinkle, Little Star", "French, traditional", 100.0, 4, 4, 0, Style.FLOW,
            """C4/1 C4 G4 G4 | A4/1 A4 G4/2 | F4/1 F4 E4 E4 | D4/1 D4 C4/2 | G4/1 G4 F4 F4 | E4/1 E4 D4/2 | G4/1 G4 F4 F4 | E4/1 E4 D4/2
             | C4/1 C4 G4 G4 | A4/1 A4 G4/2 | F4/1 F4 E4 E4 | D4/1 D4 C4/2""",
            "C | F C | F C | G7 C | C F | C G | C F | C G | C | F C | F C | G7 C", isFull = false,
        ),
        Tune(
            "cancan", "Can-can", "Offenbach", 132.0, 2, 4, 0, Style.MARCH,
            """C5/2 | D5/0.5 F5 E5 D5 | G5/1 G5 | G5/0.5 A5 E5 F5 | D5/1 D5 | D5/0.5 F5 E5 D5 | C5/0.5 C6 B5 A5 | G5/0.5 F5 E5 D5
             | C5/2 | D5/0.5 F5 E5 D5 | G5/1 G5 | G5/0.5 A5 E5 F5 | D5/1 D5 | D5/0.5 F5 E5 D5 | C5/0.5 G5 D5 E5 | C5/2""",
            "C | G7 | C | C | G7 | G7 | C | G7 | C | G7 | C | C | G7 | G7 | C | C", times = 2, isFull = false,
        ),
        Tune(
            "swan-lake", "Swan Lake, main theme", "Tchaikovsky", 88.0, 4, 4, 0, Style.POP,
            """E5/2 A4/0.5 B4 C5 D5 | E5/1.5 C5/0.5 E5/1.5 C5/0.5 | E5/1.5 A4/0.5 C5 A4 F4 C5 | A4/2.5 D5/0.5 C5 B4
             | E5/2 A4/0.5 B4 C5 D5 | E5/1.5 C5/0.5 E5/1.5 C5/0.5 | E5/1.5 A4/0.5 C5 A4 F4 C5 | A4/4""",
            "Am | Am | F Dm | Am | Am | Am | F Dm | Am", times = 2,
        ),

        Tune(
            "bells", "Carol of the Bells", "Leontovych", 168.0, 3, 4, -2, Style.STILL,
            List(8) { "Bb4/1 A4/0.5 Bb4 G4/1" }.joinToString(" | ") + " | " + List(4) { "D5+Bb4/1 C5/0.5 D5 Bb4/1" }.joinToString(" | ") + " | " +
                List(4) { "G5+Bb4/1 F5/0.5 G5 D5/1" }.joinToString(" | ") + " | " + List(4) { "D5+Bb4/1 C5/0.5 D5 Bb4/1" }.joinToString(" | ") + " | " +
                List(4) { "Bb4/1 A4/0.5 Bb4 G4/1" }.joinToString(" | ") + " | G4/3",
            List(6) { "Gm | F5 | Eb | D5" }.joinToString(" | ") + " | Gm", isFull = false,
        ),
        Tune(
            "jingle-bells", "Jingle Bells", "James Pierpont", 176.0, 4, 4, -1, Style.MARCH,
            """C4/1 A4 G4 F4 | C4/3 C4/0.5 C4 | C4/1 A4 G4 F4 | D4/4 | D4/1 Bb4 A4 G4 | E4/4 | C5/1 C5 Bb4 G4 | A4/4
             | C4/1 A4 G4 F4 | C4/4 | C4/1 A4 G4 F4 | D4/3 D4/1 | D4/1 Bb4 A4 G4 | C5/1 C5 C5 C5 | D5/1 C5 Bb4 G4 | F4/2 C5
             | A4/1 A4 A4/2 | A4/1 A4 A4/2 | A4/1 C5 F4/1.5 G4/0.5 | A4/4 | Bb4/1 Bb4 Bb4/1.5 Bb4/0.5 | Bb4/1 A4 A4 A4/0.5 A4 | A4/1 G4 G4 A4 | G4/2 C5
             | A4/1 A4 A4/2 | A4/1 A4 A4/2 | A4/1 C5 F4/1.5 G4/0.5 | A4/4 | Bb4/1 Bb4 Bb4/1.5 Bb4/0.5 | Bb4/1 A4 A4 A4/0.5 A4 | C5/1 C5 Bb4 G4 | F4/4""",
            "F | F | F | Bb | Gm | C7 | C7 | F | F | F | F | Bb | Gm | C7 | C7 | F | F | F | F | F | Bb | F | G7 | C7 | F | F | F | F | Bb | F | C7 | F",
        ),
        Tune(
            "silent-night", "Silent Night", "Franz Xaver Gruber", 66.0, 6, 8, 0, Style.SIX,
            """G4/0.75 A4/0.25 G4/0.5 E4/1.5 | G4/0.75 A4/0.25 G4/0.5 E4/1.5 | D5/1 D5/0.5 B4/1.5 | C5/1 C5/0.5 G4/1.5
             | A4/1 A4/0.5 C5/0.75 B4/0.25 A4/0.5 | G4/0.75 A4/0.25 G4/0.5 E4/1.5 | A4/1 A4/0.5 C5/0.75 B4/0.25 A4/0.5 | G4/0.75 A4/0.25 G4/0.5 E4/1.5
             | D5/1 D5/0.5 F5/0.75 D5/0.25 B4/0.5 | C5/1.5 E5/1.5 | C5/0.75 G4/0.25 E4/0.5 G4/0.75 F4/0.25 D4/0.5 | C4/3""",
            "C | C | G7 | C | F | C | F | C | G7 | C | C G7 | C",
        ),
        Tune(
            "deck-the-halls", "Deck the Halls", "Welsh, traditional", 144.0, 4, 4, -1, Style.MARCH,
            """C5/1.5 Bb4/0.5 A4/1 G4 | F4/1 G4 A4 F4 | G4/0.5 A4 Bb4 G4 A4/1.5 G4/0.5 | F4/1 E4 F4/2 | C5/1.5 Bb4/0.5 A4/1 G4 | F4/1 G4 A4 F4
             | G4/0.5 A4 Bb4 G4 A4/1.5 G4/0.5 | F4/1 E4 F4/2 | G4/1.5 A4/0.5 Bb4/1 G4 | A4/1.5 Bb4/0.5 C5/1 G4 | A4/0.5 B4 C5/1 D5/0.5 E5 F5/1 | E5/1 D5 C5/2
             | C5/1.5 Bb4/0.5 A4/1 G4 | F4/1 G4 A4 F4 | D5/0.5 D5 D5 D5 C5/1.5 Bb4/0.5 | A4/1 G4 F4/2""",
            "F | F | C7 F | C7 F | F | F | C7 F | C7 F | C7 | F C | F G7 | G7 C | F | F | Bb F | C7 F",
        ),
        Tune(
            "joy-to-the-world", "Joy to the World", "after Handel", 88.0, 2, 4, 0, Style.FLOW,
            """C5/1 B4/0.75 A4/0.25 | G4/1.5 F4/0.5 | E4/1 D4 | C4/1.5 G4/0.5 | A4/1.5 A4/0.5 | B4/1.5 B4/0.5 | C5/1.5 C5/0.5 | C5/0.5 B4 A4 G4
             | G4/0.75 F4/0.25 E4/0.5 C5 | C5/0.5 B4 A4 G4 | G4/0.75 F4/0.25 E4/0.5 E4 | E4/0.5 E4 E4 E4/0.25 F4 | G4/1.5 F4/0.25 E4 | D4/0.5 D4 D4 D4/0.25 E4
             | F4/1.5 E4/0.25 D4 | C4/0.5 C5/1 A4/0.5 | G4/0.75 F4/0.25 E4/0.5 F4 | E4/1 D4 | C4/2""",
            "C | G | C G | C | F | G | C | C | C | C | C | C | C | G | G | C F | C | C G | C",
        ),
        Tune(
            "merry-christmas", "We Wish You a Merry Christmas", "English, traditional", 160.0, 3, 4, 1, Style.WALTZ,
            """G4/1 G4/0.5 A4 G4 F#4 | E4/1 E4 E4 | A4/1 A4/0.5 B4 A4 G4 | F#4/1 D4 D4 | B4/1 B4/0.5 C5 B4 A4 | G4/1 E4 D4/0.5 D4 | E4/1 A4 F#4 | G4/2 D4/1
             | G4/1 G4 G4 | F#4/2 F#4/1 | G4/1 F#4 E4 | D4/2 A4/1 | B4/1 A4 G4 | D5/1 D4 D4/0.5 D4 | E4/1 A4 F#4 | G4/2""",
            "G | C | A7 | D | B7 | Em | D7 | G | G | D | A7 | D | D7 | G | D7 | G", 1.0, "D4/1",
        ),

        Tune(
            "neon-rain", "Neon Rain", "Pop ballad, an original", 84.0, 4, 4, 0, Style.POP,
            """-/0.5 E5 E5 D5 C5/1 A4 | -/0.5 C5 C5 B4 A4/1 F4 | -/0.5 G4 C5 D5 E5/1.5 D5/0.5 | D5/3 B4/0.5 C5
             | -/0.5 E5 E5 D5 C5/1 A4 | -/0.5 C5 C5 D5 E5/1 F5 | E5/1 D5 C5 G4 | B4/4
             | A5/1.5 G5/0.5 E5/1 C5/0.5 D5 | F5/1.5 E5/0.5 C5/1 A4/0.5 C5 | G5/1.5 E5/0.5 D5/1 C5/0.5 D5 | D5/2 -/0.5 B4 C5 D5
             | A5/1.5 G5/0.5 E5/1 C5/0.5 D5 | F5/1.5 G5/0.5 A5/1 C6 | B5/1 A5 G5 E5 | D5/2 -/0.5 B4 C5 D5
             | A5/0.5 G5 E5 C5 A5 G5 E5 C5 | A5/0.5 F5 C5 A4 A5 F5 E5 C5 | G5/0.5 E5 C5 G4 G5 E5 D5 C5 | D5/0.5 B4 G4 B4 D5 G5 F5 D5
             | -/0.5 E5 E5 D5 C5/1 A4 | -/0.5 C5 C5 B4 A4/1 F4 | G4/1 A4 B4 G4 | A4+E4/4""",
            "Am | F | C | G | Am | F | C | G | Am | F | C | G | Am | F | C | G | Am | F | C | G | Am | F | G | Am",
        ),
        Tune(
            "slow-sunset", "Slow Sunset", "Lo-fi, an original", 72.0, 4, 4, -1, Style.CARPET,
            """A4/1.5 C5/0.5 E5/1 D5/0.5 C5 | D5/1.5 A4/0.5 F4/2 | Bb4/1.5 D5/0.5 F5/1 E5/0.5 D5 | E5/1 C5 G4/2
             | A4/1.5 C5/0.5 E5/1 G5/0.5 E5 | F5/1.5 D5/0.5 A4/2 | Bb4/0.5 C5 D5 F5 E5/1 D5 | C5/4
             | -/0.5 A5 G5 E5 C5/1 D5 | -/0.5 F5 E5 D5 A4/2 | -/0.5 D5 F5 A5 G5/1 F5 | E5/1.5 C5/0.5 G4/2
             | -/0.5 A5 G5 E5 C5/1 E5 | F5/1 E5/0.5 D5 A4/2 | Bb4/1 D5 C5 E5 | F4+A4/4""",
            "Fmaj7 | Dm7 | Bbmaj7 | C7 | Fmaj7 | Dm7 | Gm7 | C7 | Fmaj7 | Dm7 | Bbmaj7 | C7 | Fmaj7 | Dm7 | Gm7 C7 | F",
        ),
        Tune(
            "runaway", "Runaway Summer", "Dance pop, an original", 122.0, 4, 4, 1, Style.MARCH,
            """B4/0.5 D5 D5 E5 D5/1 B4 | A4/0.5 B4 D5 B4 A4/1 F#4 | G4/0.5 B4 B4 D5 E5/1 D5/0.5 B4 | C5/1 B4 A4 G4
             | B4/0.5 D5 D5 E5 G5/1 E5 | D5/0.5 E5 F#5 D5 A4/1 D5 | E5/0.5 D5 B4 G4 B4/1 D5 | E5/1 D5 C5 E5
             | G5/1 D5/0.5 G5 -/0.5 G5 F#5 D5 | F#5/1 D5/0.5 F#5 -/0.5 F#5 E5 D5 | E5/1 B4/0.5 E5 -/0.5 G5 F#5 E5 | E5/1 C5/0.5 E5 -/0.5 D5 E5 F#5
             | G5/1 D5/0.5 G5 -/0.5 G5 A5 B5 | A5/1 F#5/0.5 A5 -/0.5 F#5 E5 D5 | E5/0.5 G5 F#5 E5 B4/1 E5 | D5/1 C5 B4 A4
             | B4/0.5 D5 D5 E5 D5/1 B4 | A4/0.5 B4 D5 B4 A4/1 F#4 | G4/0.5 B4 B4 D5 E5/1 D5/0.5 B4 | C5/1 B4 A4 F#4 | G4+B4/4""",
            "G | D | Em | C | G | D | Em | C | G | D | Em | C | G | D | Em | C | G | D | Em | C D | G", isFull = false,
        ),
        Tune(
            "after-two", "City Lights After Two", "Dark pop, an original", 96.0, 4, 4, -3, Style.FLOW,
            """G4/0.5 C5 Eb5 D5 C5/1 G4 | Ab4/0.5 C5 Eb5 C5 Bb4/1 Ab4 | G4/0.5 Bb4 Eb5 F5 G5/1 Eb5 | D5/1 Bb4 B4 D5
             | G4/0.5 C5 Eb5 G5 F5/1 Eb5 | Ab5/1 G5 Eb5 C5 | Bb4/0.5 Eb5 G5 F5 Eb5/1 Bb4 | B4/2 D5
             | C6/1 Bb5/0.5 G5 Eb5/1 G5 | Ab5/1 G5/0.5 Eb5 C5/1 Eb5 | G5/1 F5/0.5 Eb5 Bb4/1 Eb5 | D5/0.5 Eb5 F5 D5 B4/1 G4
             | C6/1 Bb5/0.5 G5 Eb5/1 G5 | Ab5/0.5 G5 Eb5 C5 Ab4/1 C5 | Eb5/1 D5 C5 Bb4 | B4/1 D5 G5 F5
             | G4/0.5 C5 Eb5 D5 C5/1 G4 | Ab4/0.5 C5 Eb5 C5 Bb4/1 Ab4 | G4/1 F4 Eb4 D4 | C4+G4/4""",
            "Cm | Ab | Eb | G | Cm | Ab | Eb | G7 | Cm | Ab | Eb | G | Cm | Ab | Eb Bb | G7 | Cm | Ab | Ab G | Cm",
        ),
    )
}
