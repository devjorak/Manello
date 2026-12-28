package com.manello.core

import java.io.File

/** Works out the fingering of every song that comes with the app. Run it with ./gradlew :core:plans */
fun main(args: Array<String>) {
    val songs = File(args[0]).listFiles().orEmpty().filter { it.extension == "mid" }
    // Longest first, so that no processor is left with a big one at the end.
    songs.sortedByDescending { it.length() }.parallelStream().forEach { file ->
        val a = Analyzer.analyze(MidiReader.read(file.readBytes(), file.name), HandSize.MEDIUM)
        check(a.canPlay) { "${file.name}: ${a.verdict} ${a.fingering.problems.take(3).map { "${it.time} ${it.message}" }}" }
        File(file.path.removeSuffix(".mid") + ".plan").writeText(a.plan.encode())
        println("${file.nameWithoutExtension} ${a.verdict} ${a.difficulty.label}")
    }
}
