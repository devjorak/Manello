package com.manello.core

/** Songs written out in code. They are in the public domain or made for this app. */
object Demos {
    class Demo(val id: String, val title: String, val composer: String, val song: () -> Song)

    val all = listOf(
        Demo("ode", "Ode to Joy", "Beethoven, easy") { odeToJoy() },
        Demo("elise", "Für Elise, opening", "Beethoven") { furElise() },
        Demo("prelude", "Prelude in C major", "Bach") { prelude() },
        Demo("carousel", "Midnight Carousel", "Dark waltz, made for Manello") { carousel() },
        Demo("threehands", "Three Hands Needed", "Made to be impossible") { threeHands() },
    ) + Tunes.all

    internal fun pitch(name: String): Int {
        val step = intArrayOf(9, 11, 0, 2, 4, 5, 7)[name[0] - 'A']
        return (name.last().digitToInt() + 1) * 12 + step + name.count { it == '#' } - name.count { it == 'b' }
    }

    internal class Writer(
        val title: String, private val bpm: Double, private val top: Int, private val bottom: Int, private val pickup: Double = 0.0,
        /** Sharps in the key when positive, flats when negative. */
        private val fifths: Int = 0,
    ) {
        private val notes = ArrayList<Note>()

        /** "E4 F4/2 C3+E3/4": keys joined by "+", a new length in quarter notes after "/", "-" is a rest. */
        fun part(hand: Hand, velocity: Int, text: String): Writer {
            var beat = 0.0
            var length = 1.0
            for (word in text.trim().split(Regex("\\s+"))) {
                val keys = word.substringBefore('/')
                if ('/' in word) length = word.substringAfter('/').toDouble()
                if (keys != "-") for (k in keys.split('+')) {
                    val s = 60 / bpm
                    notes += Note(pitch(k), beat * s, (beat + length) * s, velocity, if (hand == Hand.RIGHT) 0 else 1, beat, length, hand, k.count { it == '#' } - k.count { it == 'b' })
                }
                beat += length
            }
            return this
        }

        fun song(): Song {
            // Two hands can't share a key. The right one has the tune, so it wins.
            val right = notes.filter { it.track == 0 }
            notes.removeAll { n -> n.track == 1 && right.any { it.pitch == n.pitch && it.beat < n.beat + n.beats - 1e-6 && it.beat + it.beats > n.beat + 1e-6 } }
            val sorted = notes.sortedWith(noteOrder)
            val full = top * 4.0 / bottom
            val total = sorted.maxOf { it.beat + it.beats }
            val measures = ArrayList<Measure>()
            if (pickup > 0) measures += Measure(0.0, pickup, top, bottom, fifths)
            while (measures.sumOf { it.beats } < total - 1e-6) measures += Measure(measures.sumOf { it.beats }, full, top, bottom, fifths)
            val tracks = listOf(
                Track(0, "Right hand", 0, false, notes.count { it.track == 0 }),
                Track(1, "Left hand", 0, false, notes.count { it.track == 1 }),
            )
            return Song(title, sorted, tracks, measures, TempoMap(listOf(0.0 to 60 / bpm)))
        }
    }

    /** An original waltz in the mood of old French street music. */
    private fun carousel(): Song {
        val chords = mapOf(
            "Dm" to "D3 F3+A3 F3+A3", "Bb" to "Bb2 F3+Bb3 F3+Bb3", "Gm" to "G2 D3+Bb3 D3+Bb3", "A" to "A2 G3+C#4 G3+C#4",
            "F" to "F2 C3+A3 C3+A3", "C" to "C3 E3+G3 E3+G3", "Eo" to "E3 G3+Bb3 G3+Bb3",
        )
        val verse = "Dm Dm Bb Bb Gm Gm A A Dm F Bb Gm Eo A Dm Dm"
        val bridge = "F C Gm Dm Bb F Eo A F C Gm Dm Gm Dm A Dm"
        val left = "$verse $bridge $verse".split(' ').dropLast(1).joinToString(" ") { chords.getValue(it) }
        return Writer("Midnight Carousel", 176.0, 3, 4, fifths = -1)
            .part(
                Hand.RIGHT, 92,
                """A4/1 D5/0.5 E5 F5/1  E5/0.5 F5 E5/1 D5  D5/1.5 C#5/0.5 D5/1  F5/2 D5/1
                   Bb4/1 D5/0.5 E5 G5/1  F5/0.5 G5 F5/1 E5  E5/1.5 D5/0.5 C#5/1  A4/3
                   A4/1 D5/0.5 E5 F5/1  A5/2 G5/1  F5/0.5 E5 F5/1 D5  Bb5/2 A5/1
                   G5/0.5 F5 E5/1 Bb4  A4/0.5 C#5 E5/1 G5  F5/1 E5/0.5 C#5 D5/1  D5/2 -/1
                   C5/1 F5 A5  G5/1.5 F5/0.5 E5/1  Bb4/1 D5 G5  F5/1.5 E5/0.5 D5/1
                   D5/0.5 F5 Bb5/1 A5  A5/0.5 G5 F5/1 C5  E5/0.5 F5 G5/1 Bb5  A5/1 G#5/0.5 A5 C#5/1
                   C5/1 F5 A5  G5/1.5 F5/0.5 E5/1  Bb4/1 D5 G5  F5/1.5 E5/0.5 D5/1
                   G5/0.5 A5 Bb5/1 G5  F5/0.5 G5 A5/1 D5  E5/0.5 D5 C#5/1 E5  D5/3
                   A4/0.5 C#5 D5 E5 F5 A5  G5 F5 E5 F5 E5 D5  D5 C#5 D5 F5 Bb5 A5  F5 E5 F5 D5 Bb4 D5
                   Bb4 D5 G5 A5 Bb5 G5  F5 E5 F5 G5 F5 E5  C#5 D5 E5 G5 F5 E5  A5/2 A4/1
                   A4/0.5 C#5 D5 E5 F5 A5  A5 G5 F5 G5 A5 C6  Bb5 A5 F5 E5 F5 D5  Bb5 A5 G5 F5 G5 D5
                   G5 F5 E5 D5 C5 Bb4  A4 C#5 E5 G5 Bb5 A5  F5 E5 D5 C#5 D5 A4  D4+A4+D5/3""",
            )
            .part(Hand.LEFT, 64, "$left D2+D3/3".replaceFirst("D3 ", "D3/1 "))
            .song()
    }

    private fun odeToJoy() = Writer("Ode to Joy", 108.0, 4, 4)
        .part(
            Hand.RIGHT, 88,
            """E4/1 E4 F4 G4 G4 F4 E4 D4 C4 C4 D4 E4 E4/1.5 D4/0.5 D4/2
               E4/1 E4 F4 G4 G4 F4 E4 D4 C4 C4 D4 E4 D4/1.5 C4/0.5 C4/2
               D4/1 D4 E4 C4 D4 E4/0.5 F4 E4/1 C4 D4 E4/0.5 F4 E4/1 D4 C4 D4 G3/2
               E4/1 E4 F4 G4 G4 F4 E4 D4 C4 C4 D4 E4 D4/1.5 C4/0.5 C4/2""",
        )
        .part(
            Hand.LEFT, 66,
            """C3+E3/4 G2+F3 C3+E3 G2+F3 C3+E3 G2+F3 C3+E3 G2+F3/2 C3+E3
               G2+F3/4 G2+F3 C3+E3 G2+F3 C3+E3 G2+F3 C3+E3 G2+F3/2 C3+E3""",
        )
        .song()

    private fun furElise(): Song {
        val first = "B4/0.25 D5 C5 A4/0.5 -/0.25 C4 E4 A4 B4/0.5 -/0.25 E4 G#4 B4 C5/0.5 -/0.25 E4 E5 D#5 E5 D#5 E5"
        val second = "B4/0.25 D5 C5 A4/0.5 -/0.25 C4 E4 A4 B4/0.5 -/0.25 E4 C5 B4 A4/1"
        val bass = "A2/0.25 E3 A3 -/0.75 E2/0.25 E3 G#3 -/0.75 A2/0.25 E3 A3 -/0.75"
        return Writer("Für Elise, opening", 72.0, 3, 8, pickup = 0.5)
            .part(Hand.RIGHT, 80, "E5/0.25 D#5 E5 D#5 E5 $first $second")
            .part(Hand.LEFT, 62, "-/0.5 -/1.5 $bass -/1.5 A2/0.25 E3 A3 -/0.75 E2/0.25 E3 G#3 -/0.75 A2/1")
            .song()
    }

    private fun prelude(): Song {
        val bars = """C4 E4 G4 C5 E5|C4 D4 A4 D5 F5|B3 D4 G4 D5 F5|C4 E4 G4 C5 E5|C4 E4 A4 E5 A5|C4 D4 F#4 A4 D5|B3 D4 G4 D5 G5|
            B3 C4 E4 G4 C5|A3 C4 E4 G4 C5|D3 A3 D4 F#4 C5|G3 B3 D4 G4 B4|G3 Bb3 E4 G4 C#5|F3 A3 D4 A4 D5|F3 Ab3 D4 F4 B4|
            E3 G3 C4 G4 C5|E3 F3 A3 C4 F4|D3 F3 A3 C4 F4|G2 D3 G3 B3 F4""".split("|").map { it.trim().split(" ") }
        val w = Writer("Prelude in C major", 66.0, 4, 4)
        val right = StringBuilder()
        val low = StringBuilder()
        val inner = StringBuilder()
        for (b in bars) repeat(2) {
            right.append("-/0.5 ${b[2]}/0.25 ${b[3]} ${b[4]} ${b[2]} ${b[3]} ${b[4]} ")
            low.append("${b[0]}/2 ")
            inner.append("-/0.25 ${b[1]}/1.75 ")
        }
        return w.part(Hand.RIGHT, 70, "${right}G3+C4+E4/4").part(Hand.LEFT, 72, "${low}C3/4").part(Hand.LEFT, 64, "$inner-/4").song()
    }

    private fun threeHands() = Writer("Three Hands Needed", 120.0, 4, 4)
        .part(Hand.RIGHT, 88, "C6/0.5 D6 E6 G6 E6 D6 C6 G5 A5 C6 E6 A6 G6 E6 D6 C6 C6/4")
        .part(Hand.LEFT, 74, "C4+E4+G4/1 G3+B3+D4 C4+E4+G4 G3+B3+D4 A3+C4+E4 F3+A3+C4 G3+B3+D4 G3+B3+D4 C4+E4+G4/4")
        .part(Hand.LEFT, 74, "C1+C2/1 G1+G2 C1+C2 G1+G2 A0+A1 F1+F2 G1+G2 G1+G2 C1+C2/4")
        .song()
}
