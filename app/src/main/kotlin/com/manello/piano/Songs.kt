package com.manello.piano

import android.content.res.AssetManager
import com.manello.core.Demos
import com.manello.core.MidiReader
import com.manello.core.Plan
import com.manello.core.Song
import com.manello.piano.ui.SongRow

/** The music that comes with the app. */
class Songs(private val assets: AssetManager) {
    private class Entry(val id: String, val section: String, val title: String, val composer: String, val typesetter: String, val licence: String, val folder: String)

    private val entries = assets.open("songs/index.tsv").bufferedReader().useLines { lines ->
        lines.filter { it.isNotEmpty() }.map { it.split('\t') }.map { Entry(it[0], it[1], it[2], it[3], it[4], it[5], it[6]) }.toList()
    }

    /** Section titles with their songs, in the order to show them. */
    val sections: List<Pair<String, List<SongRow>>> =
        listOf("Start here" to START.map { id -> Demos.all.first { it.id == id }.let { SongRow(it.id, it.title, it.composer, false) } }) +
            entries.groupBy { it.section }.map { (section, songs) -> section to songs.map { SongRow(it.id, it.title, it.composer, false) } }

    fun title(id: String): String? = Demos.all.firstOrNull { it.id == id }?.title ?: entries.firstOrNull { it.id == id }?.title

    fun open(id: String): Song {
        Demos.all.firstOrNull { it.id == id }?.let { return it.song() }
        return MidiReader.read(assets.open("songs/$id.mid").use { it.readBytes() }, title(id)!!)
    }

    /** The checked fingering for a medium hand, so that long pieces open at once. */
    fun plan(id: String): Plan? = try {
        assets.open("songs/$id.plan").bufferedReader().use { Plan.decode(it.readText()) }
    } catch (none: java.io.FileNotFoundException) {
        null
    }

    /** The licences ask to name who made each edition. */
    fun credits() = entries.joinToString("\n") {
        "${it.title}, ${it.composer}. Typeset by ${it.typesetter}, ${it.licence}, mutopiaproject.org/ftp/${it.folder}"
    }

    private companion object {
        val START = listOf("ode", "carousel", "threehands")
    }
}
