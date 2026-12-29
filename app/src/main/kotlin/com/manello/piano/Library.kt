package com.manello.piano

import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import com.manello.core.Accidentals
import com.manello.core.HandLook
import com.manello.core.HandSize
import com.manello.core.Level
import com.manello.core.Meter
import com.manello.core.NameStyle
import com.manello.core.NoteLabels
import com.manello.core.Plan
import com.manello.core.Reading
import com.manello.core.SongFormatException
import com.manello.piano.ui.PianoLink
import com.manello.core.PianoSound
import com.manello.piano.ui.StageLook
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

    /** Which hands play, and in which colours. */
    var hands: HandLook
        get() = HandLook.of(settings.getString("hands", null))
        set(value) = settings.edit().putString("hands", value.code()).apply()

    /** The colours of the notes and what happens when they strike. */
    var stage: StageLook
        get() = StageLook.of(settings.getString("stage", null))
        set(value) = settings.edit().putString("stage", value.code()).apply()

    /** Which picture is behind the music, and how clearly it shows, from 0 to 1. */
    var picture: String
        get() = settings.getString("picture", null) ?: Pictures.AUTO
        set(value) = settings.edit().putString("picture", value).apply()

    /** The picture the user gave one piece, or null when it has none of its own. */
    fun pictureOf(id: String): String? = pieces.getString("picture $id", null)
    fun givePicture(id: String, picture: String?) = pieces.edit().putString("picture $id", picture).apply()

    /** The picture on the card of a piece, where it is not the one behind the music. */
    fun giveIcon(id: String, picture: String?) = pieces.edit().putString("icon $id", picture).apply()

    /** Every piece with a picture of its own, and every one with another on its card. */
    val ownPictures: Map<String, String> get() = kept("picture ")
    val ownIcons: Map<String, String> get() = kept("icon ")

    private fun kept(kind: String) = pieces.all.filterKeys { it.startsWith(kind) }.entries.associate { (key, value) -> key.removePrefix(kind) to value.toString() }

    var pictureStrength: Float
        get() = settings.getFloat("pictureStrength", 0.55f)
        set(value) = settings.edit().putFloat("pictureStrength", value).apply()

    /** What the falling notes say. */
    var labels: NoteLabels
        get() = NoteLabels(
            settings.getBoolean("fingerNumbers", true),
            NameStyle.entries.firstOrNull { it.name == settings.getString("names", null) } ?: NameStyle.NONE,
            Accidentals.entries.firstOrNull { it.name == settings.getString("accidentals", null) } ?: Accidentals.WRITTEN,
        )
        set(value) = settings.edit().putBoolean("fingerNumbers", value.fingers).putString("names", value.names.name).putString("accidentals", value.accidentals.name).apply()

    /** Whether the watermark was paid away, as Google Play last said. */
    var isClean: Boolean
        get() = settings.getBoolean("isClean", false)
        set(value) = settings.edit().putBoolean("isClean", value).apply()

    /** Bluetooth addresses of pianos that were connected before. */
    var bluetoothPianos: Set<String>
        get() = settings.getStringSet("bluetoothPianos", null).orEmpty().toSet()
        set(value) = settings.edit().putStringSet("bluetoothPianos", value).apply()

    /** How a connected piano works together with the app. */
    var pianoLink: PianoLink
        get() = PianoLink(settings.getBoolean("pianoSounds", true), settings.getBoolean("pianoPlays", false), settings.getBoolean("pedalTurned", false))
        set(value) = settings.edit().putBoolean("pianoSounds", value.isHeard).putBoolean("pianoPlays", value.plays).putBoolean("pedalTurned", value.isPedalTurned).apply()
    var sound: PianoSound
        get() = PianoSound.entries.firstOrNull { it.name == settings.getString("sound", null) } ?: PianoSound.CONCERT
        set(value) = settings.edit().putString("sound", value.name).apply()

    var pianoVolume: Float
        get() = settings.getFloat("pianoVolume", 1f)
        set(value) = settings.edit().putFloat("pianoVolume", value).apply()

    // ---- What is remembered about each piece ----

    private val pieces = context.getSharedPreferences("pieces", Context.MODE_PRIVATE)

    fun level(id: String): Level = Level.entries.firstOrNull { it.name == pieces.getString("level $id", null) } ?: Level.ORIGINAL
    fun keepLevel(id: String, level: Level) = pieces.edit().putString("level $id", level.name).apply()

    /** How the user wants a MIDI file to be written down. */
    fun reading(id: String) = Reading(Meter.entries.firstOrNull { it.name == pieces.getString("meter $id", null) }, pieces.getFloat("scale $id", 1f).toDouble())
    fun keepReading(id: String, reading: Reading) =
        pieces.edit().putString("meter $id", reading.meter?.name).putFloat("scale $id", reading.scale.toFloat()).apply()

    /** Best share of right keys so far, in percent. */
    fun best(id: String, level: Level): Int? = pieces.getInt("best $id $level", -1).takeIf { it >= 0 }
    fun keepBest(id: String, level: Level, percent: Int) = pieces.edit().putInt("best $id $level", percent).apply()

    var favourites: List<String>
        get() = list("favourites")
        set(value) = pieces.edit().putString("favourites", value.joinToString("\n")).apply()

    /** Pieces that were opened lately, the last one first. */
    var recent: List<String>
        get() = list("recent")
        set(value) = pieces.edit().putString("recent", value.take(12).joinToString("\n")).apply()

    private fun list(name: String) = pieces.getString(name, null).orEmpty().split("\n").filter { it.isNotEmpty() }

    /** The part of a background song to play, in seconds, or null for all of it. */
    fun trim(music: String): ClosedFloatingPointRange<Double>? =
        settings.getString("trim $music", null)?.split(' ')?.mapNotNull { it.toDoubleOrNull() }?.takeIf { it.size == 2 && it[0] < it[1] }?.let { it[0]..it[1] }
    fun keepTrim(music: String, part: ClosedFloatingPointRange<Double>?) =
        settings.edit().putString("trim $music", part?.let { "${it.start} ${it.endInclusive}" }).apply()

    /** The background goes on while a piece is open. */
    var musicInPieces: Boolean
        get() = settings.getBoolean("musicInPieces", false)
        set(value) = settings.edit().putBoolean("musicInPieces", value).apply()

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

    /** Keeps a song. The same file with the same parts is the same song, with the fingers and scores it had. */
    fun add(title: String, fileName: String, tracks: Set<Int>, bytes: ByteArray): Entry {
        val all = entries()
        all.firstOrNull { it.fileName == fileName && it.tracks == tracks && File(folder, it.id).run { length() == bytes.size.toLong() && readBytes().contentEquals(bytes) } }?.let {
            save(listOf(it) + (all - it))
            return it
        }
        val entry = Entry(UUID.randomUUID().toString(), title, fileName, tracks)
        File(folder, entry.id).writeBytes(bytes)
        save(listOf(entry) + all)
        return entry
    }

    fun remove(id: String) {
        save(entries().filter { it.id != id })
        File(folder, id).delete()
        File(context.filesDir, "fingers").listFiles()?.forEach { if (it.name.startsWith(id)) it.delete() }
        favourites -= id
        recent -= id
        pieces.edit().apply { for (key in pieces.all.keys) if (key.split(' ').getOrNull(1) == id) remove(key) }.apply()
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

    // ---- Fingers that the user chose ----

    private fun fingerFile(kind: String, size: HandSize) = File(File(context.filesDir, "fingers").apply { mkdirs() }, "$kind-$size")

    /** The user's own fingering of a piece, and which of its notes the user decided. */
    fun ownFingers(kind: String, size: HandSize): Pair<Plan, Set<Int>>? {
        val text = fingerFile(kind, size).takeIf { it.exists() }?.readText() ?: return null
        val plan = Plan.decode(text.substringAfter('\n')) ?: return null
        return plan to text.substringBefore('\n').split(' ').mapNotNull { it.toIntOrNull() }.toSet()
    }

    fun keepOwnFingers(kind: String, size: HandSize, plan: Plan, own: Set<Int>) {
        val file = fingerFile(kind, size)
        if (own.isEmpty()) file.delete() else file.writeText(own.joinToString(" ") + "\n" + plan.encode())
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
        } ?: uri.lastPathSegment ?: "Music"
        val bytes = context.contentResolver.openInputStream(uri)?.use { input ->
            val out = java.io.ByteArrayOutputStream()
            val buffer = ByteArray(16_384)
            while (true) {
                val n = input.read(buffer)
                if (n < 0) break
                out.write(buffer, 0, n)
                if (out.size() > LARGEST) throw SongFormatException("This file is too big to be music.")
            }
            out.toByteArray()
        } ?: throw SongFormatException("This file could not be opened.")
        return name to bytes
    }

    private companion object {
        const val LARGEST = 30_000_000
    }
}
