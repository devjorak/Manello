package com.manello.piano

import android.content.res.AssetManager
import com.manello.core.Demos
import com.manello.core.Pedalling
import com.manello.core.Performance
import com.manello.core.Plan
import com.manello.core.Song
import com.manello.core.SongReader
import com.manello.core.Tunes
import com.manello.piano.ui.Shelf
import com.manello.piano.ui.SongRow

/** The music that comes with the app. */
class Songs(private val assets: AssetManager, private val pictures: Pictures? = null) {
    private class Entry(val id: String, val section: String, val title: String, val composer: String, val typesetter: String, val licence: String, val folder: String)

    private val entries = assets.open("songs/index.tsv").bufferedReader().useLines { lines ->
        lines.filter { it.isNotEmpty() }.map { it.split('\t') }.map { Entry(it[0], it[1], it[2], it[3], it[4], it[5], it[6]) }.toList()
    }

    private val paces = SongReader.paces(assets.open("songs/pace.tsv").bufferedReader().use { it.readText() })
    private val styles = SongReader.paces(assets.open("songs/style.tsv").bufferedReader().use { it.readText() })
    private val files = assets.list("songs").orEmpty().toSet()

    private fun row(id: String, title: String, composer: String) = SongRow(id, title, composer, false, pictures?.matching(composer))

    private fun shelf(title: String, ids: List<String>, areSongs: Boolean) =
        Shelf(title, ids.map { id -> Demos.all.first { it.id == id }.let { row(it.id, it.title, it.composer) } }, areSongs)

    /** Everything that comes with the app, in the order to show it: classical pieces first, then songs. */
    val sections: List<Shelf> = entries.groupBy { it.section }.map { (title, pieces) -> Shelf(title, pieces.map { row(it.id, it.title, it.composer) }) }.toMutableList().apply {
        add(0, shelf("Start here", START, false))
        add(2, shelf("Classics made easy", Tunes.classics, false))
    } + Tunes.sections.map { (title, ids) -> shelf(title, ids, true) }

    /** Pieces that do well in the background. */
    val calm: List<String> = entries.filter { it.section == "Calm" || it.id in CALM_TOO }.map { it.id }

    /** Who wrote a piece that comes with the app. */
    fun composer(id: String): String? = Demos.all.firstOrNull { it.id == id }?.composer ?: entries.firstOrNull { it.id == id }?.composer

    fun title(id: String): String? = Demos.all.firstOrNull { it.id == id }?.title ?: entries.firstOrNull { it.id == id }?.title

    fun open(id: String): Song {
        Demos.all.firstOrNull { it.id == id }?.let { return Performance(Performance.Style(level = 76)).play(it.song(), timed = false) }
        val song = SongReader.readOwn(assets.open(if ("$id.mxl" in files) "songs/$id.mxl" else "songs/$id.mid").use { it.readBytes() }, title(id)!!, paces[id], styles[id])
        return if (id in PEDALLED) song.withPedals(Pedalling.byEar(song)) else song
    }

    /** The checked fingering for a medium hand, so that long pieces open at once. */
    fun plan(id: String): Plan? = try {
        assets.open("songs/$id.plan").bufferedReader().use { Plan.decode(it.readText()) }
    } catch (none: java.io.FileNotFoundException) {
        null
    }

    /** The licences ask to name who made each edition. */
    fun credits() = entries.joinToString("\n") {
        "${it.title}, ${it.composer}. Typeset by ${it.typesetter}, ${it.licence}, ${if ("noctavepiano" in it.folder) it.folder else "mutopiaproject.org/ftp/${it.folder}"}"
    }

    private companion object {
        /** Scores without pedal marks, of music that nobody plays without the pedal. */
        val PEDALLED = setOf(
            "arabesque-1", "ballade-2", "consolation-1", "consolation-4", "brahms-intermezzo", "brahms-waltz", "clair-de-lune", "gnossienne-1", "gnossienne-3", "gymnopedie-1", "gymnopedie-3", "impromptu-2",
            "impromptu-3", "impromptu-4", "mendelssohn-19-1", "moonlight-1", "nocturne-9-2", "pathetique-2", "rach-c-sharp-minor", "scriabin-etude", "strange-lands", "traumerei",
        )
        val CALM_TOO = listOf("gymnopedie-1", "clair-de-lune", "moonlight-1", "nocturne-9-2", "prelude-c-major")
        val START = listOf("ode", "carousel", "threehands")
    }
}
