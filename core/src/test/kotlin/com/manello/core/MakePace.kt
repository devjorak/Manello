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
    fun text() = parts.joinToString(" ") { p -> "%s-%s:%.3f".format(java.util.Locale.ROOT, short(p.from), if (p.to > 1e6) "" else short(p.to), p.factor) }
    val base = parts.size
    for (round in 0..14) {
        val song = SongReader.readOwn(file.readBytes(), id, text())
        val a = Analyzer.analyze(song, HandSize.MEDIUM)
        val troubles = a.fingering.problems.map { song.tempo.toBeats(it.time) }.distinct().sorted()
        System.err.println("$id round $round: ${a.verdict} ${a.difficulty.label}, ${troubles.size} troubles, ${"%.0f".format(song.duration)} s, bars ${a.fingering.problems.map { song.measureAt(it.time) }.distinct()}")
        if (a.canPlay) break
        // One place after the other, and a run as a whole.
        val places = ArrayList<Pair<Double, Double>>()
        for (t in troubles) {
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
