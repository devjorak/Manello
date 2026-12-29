package com.manello.core

import java.io.File

/** Works out the fingering of every song that comes with the app. Run it with ./gradlew :core:plans */
fun main(args: Array<String>) {
    val folder = File(args[0])
    val paces = SongReader.paces(File(folder, "pace.tsv").readText())
    val styles = SongReader.paces(File(folder, "style.tsv").readText())
    // Longest first, so that no processor is left with a big one at the end.
    val files = folder.listFiles().orEmpty().filter { it.extension == "mid" || it.extension == "mxl" }.sortedByDescending { it.length() }
        .map { it.nameWithoutExtension to { SongReader.readOwn(it.readBytes(), it.name, paces[it.nameWithoutExtension], styles[it.nameWithoutExtension]) } }
    val tunes = Demos.all.filter { it.id != "threehands" }.map { it.id to { it.song() } }
    val asked = args.drop(1).toSet()
    val failed = java.util.concurrent.ConcurrentLinkedQueue<String>()
    (files + tunes).filter { asked.isEmpty() || it.first in asked }.parallelStream().forEach { (id, open) ->
        val a = Analyzer.analyze(open(), HandSize.MEDIUM)
        if (!a.canPlay) {
            failed += "$id: ${a.verdict} ${a.fingering.problems.take(6).map { "beat ${"%.2f".format(a.song.tempo.toBeats(it.time))} ${it.message}" }}"
            return@forEach
        }
        File(folder, "$id.plan").writeText(a.plan.encode())
        println("$id ${a.verdict} ${a.difficulty.label}")
    }
    check(failed.isEmpty()) { failed.joinToString("\n") }
}
