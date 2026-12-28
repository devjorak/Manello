package com.manello.piano

import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import com.manello.core.HandSize
import com.manello.core.Plan
import com.manello.core.SongFormatException
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.UUID

/** Songs the user opened, copied into the app so they stay available offline. */
class Library(private val context: Context) {
    class Entry(val id: String, val title: String, val fileName: String, val tracks: Set<Int>)

    private val folder = File(context.filesDir, "songs").apply { mkdirs() }
    private val index = File(folder, "index.json")
    private val settings = context.getSharedPreferences("settings", Context.MODE_PRIVATE)

    var handSize: HandSize
        get() = HandSize.entries.firstOrNull { it.name == settings.getString("handSize", null) } ?: HandSize.MEDIUM
        set(value) = settings.edit().putString("handSize", value.name).apply()

    /** Which picture is behind the music, and how clearly it shows, from 0 to 1. */
    var picture: String
        get() = settings.getString("picture", null) ?: Pictures.AUTO
        set(value) = settings.edit().putString("picture", value).apply()
    var pictureStrength: Float
        get() = settings.getFloat("pictureStrength", 0.55f)
        set(value) = settings.edit().putFloat("pictureStrength", value).apply()

    /** Music in the background. It is off until somebody wants it. */
    var music: String
        get() = settings.getString("music", null) ?: BackgroundMusic.OFF
        set(value) = settings.edit().putString("music", value).apply()
    var musicVolume: Float
        get() = settings.getFloat("musicVolume", 0.5f)
        set(value) = settings.edit().putFloat("musicVolume", value).apply()
    var musicName: String?
        get() = settings.getString("musicName", null)
        set(value) = settings.edit().putString("musicName", value).apply()

    fun entries(): List<Entry> = try {
        val all = JSONArray(index.readText())
        List(all.length()) { i ->
            val o = all.getJSONObject(i)
            val tracks = o.getJSONArray("tracks")
            Entry(o.getString("id"), o.getString("title"), o.getString("file"), List(tracks.length()) { tracks.getInt(it) }.toSet())
        }
    } catch (none: Exception) {
        emptyList()
    }

    fun add(title: String, fileName: String, tracks: Set<Int>, bytes: ByteArray): Entry {
        val entry = Entry(UUID.randomUUID().toString(), title, fileName, tracks)
        File(folder, entry.id).writeBytes(bytes)
        save(listOf(entry) + entries())
        return entry
    }

    fun remove(id: String) {
        save(entries().filter { it.id != id })
        File(folder, id).delete()
    }

    fun bytes(entry: Entry): ByteArray = File(folder, entry.id).readBytes()

    /** Fingerings that were worked out before. A new version of the app may know better, so it starts over. */
    private fun planFile(id: String, size: HandSize): File {
        val version = context.packageManager.getPackageInfo(context.packageName, 0).lastUpdateTime
        return File(context.cacheDir, "plans/$version/$id-$size")
    }

    fun plan(id: String, size: HandSize): Plan? = planFile(id, size).takeIf { it.exists() }?.let { Plan.decode(it.readText()) }

    fun keep(id: String, size: HandSize, plan: Plan) {
        val file = planFile(id, size)
        file.parentFile!!.parentFile!!.listFiles()?.forEach { if (it != file.parentFile) it.deleteRecursively() }
        file.parentFile!!.mkdirs()
        file.writeText(plan.encode())
    }

    private fun save(entries: List<Entry>) {
        val all = JSONArray()
        for (e in entries) all.put(
            JSONObject().put("id", e.id).put("title", e.title).put("file", e.fileName).put("tracks", JSONArray(e.tracks.toList())),
        )
        // Write beside the old file first, so a crash can't lose the list.
        val fresh = File(folder, "index.new")
        fresh.writeText(all.toString())
        fresh.renameTo(index)
    }

    /** Reads a file the user picked. Returns its name and contents. */
    fun read(uri: Uri): Pair<String, ByteArray> {
        val name = context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use {
            if (it.moveToFirst()) it.getString(0) else null
        } ?: uri.lastPathSegment ?: "Song"
        val bytes = context.contentResolver.openInputStream(uri)?.use { input ->
            val out = java.io.ByteArrayOutputStream()
            val buffer = ByteArray(16_384)
            while (true) {
                val n = input.read(buffer)
                if (n < 0) break
                out.write(buffer, 0, n)
                if (out.size() > LARGEST) throw SongFormatException("This file is too big to be a song.")
            }
            out.toByteArray()
        } ?: throw SongFormatException("This file could not be opened.")
        return name to bytes
    }

    private companion object {
        const val LARGEST = 30_000_000
    }
}
