package com.manello.core

import java.io.File

/**
 * Finds out where a performer has to take time in a piece, and prints a line for pace.tsv.
 * Arguments: the folder with the songs, the id, and the speed to begin with, such as "0-:0.85".
 */
fun main(args: Array<String>) {
    val (folder, id, start) = args
    val file = listOf("mxl", "mid").map { File(folder, "$id.$it") }.first { it.exists() }
    val parts = Pace.read(start).parts.toMutableList()
    val leaps = Pace.read(start).leaps.associate { it.beat to it.seconds }.toSortedMap()
    fun text() = parts.joinToString(" ") { p -> "%s-%s:%.3f".format(java.util.Locale.ROOT, short(p.from), if (p.to > 1e6) "" else short(p.to), p.factor) } + leaps.entries.joinToString("") { (beat, seconds) -> " %s<%.2f".format(java.util.Locale.ROOT, short(beat), seconds) }
    val base = parts.size
    val style = SongReader.paces(File(folder, "style.tsv").readText())[id]
    for (round in 0..11) {
        val song = SongReader.readOwn(file.readBytes(), id, text(), style)
        val a = Analyzer.analyze(song, HandSize.MEDIUM, isQuick = true)
        val troubles = a.fingering.problems.map { song.tempo.toBeats(it.time) }.distinct().sorted()
        System.err.println("$id round $round: ${a.verdict} ${a.difficulty.label}, ${troubles.size} troubles, ${"%.0f".format(song.duration)} s, bars ${a.fingering.problems.map { song.measureAt(it.time) }.distinct()}")
        if (a.canPlay) break
        // The bass of a chord that is too wide comes first. So it does where more time alone doesn't help.
        val broken = HashSet<Double>()
        for (p in a.fingering.problems) {
            val t = song.tempo.toBeats(p.time)
            val chord = a.song.notes.filter { !it.isGrace && kotlin.math.abs(it.start - p.time) < 0.06 }.groupBy { it.beat }.maxByOrNull { it.value.size }?.value ?: continue
            val isWide = Keyboard.x(chord.maxOf { it.pitch }) - Keyboard.x(chord.minOf { it.pitch }) > 200
            val given = parts.drop(base).filter { t >= it.from && t < it.to }.minOfOrNull { it.factor } ?: 1.0
            if (!isWide || p.kind != ProblemKind.TOO_WIDE && given > 0.75) continue
            val beat = chord[0].beat
            leaps[beat] = leaps[beat]?.let { it + 0.1 }?.coerceAtMost(0.8) ?: 0.3
            if (leaps.getValue(beat) < 0.6) broken += t
        }
        // One place after the other, and a run as a whole.
        val places = ArrayList<Pair<Double, Double>>()
        for (t in troubles - broken) {
            val from = Math.floor(t * 4 - 1.5) / 4
            val to = Math.ceil(t * 4 + 0.5) / 4
            if (places.isNotEmpty() && from <= places.last().second + 0.5) places[places.size - 1] = places.last().first to to else places += maxOf(0.0, from) to to
        }
        for ((from, to) in places) {
            val known = parts.drop(base).filter { it.from < to && it.to > from }
            parts -= known.toSet()
            parts += Pace.Part(minOf(from, known.minOfOrNull { it.from } ?: from), maxOf(to, known.maxOfOrNull { it.to } ?: to), (known.minOfOrNull { it.factor } ?: 1.0) * 0.85)
        }
    }
    println("$id\t${text()}")
}

private fun short(beat: Double) = if (beat == Math.rint(beat)) "${beat.toInt()}" else "$beat"
