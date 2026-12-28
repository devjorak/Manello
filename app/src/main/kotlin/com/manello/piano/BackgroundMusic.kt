package com.manello.piano

import android.content.Context
import android.media.MediaPlayer
import android.net.Uri
import android.provider.OpenableColumns
import android.util.Log
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableDoubleStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.manello.core.Hand
import com.manello.core.PlayedNote
import com.manello.piano.ui.Trimmer
import java.io.File
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Music that plays while nobody practises: on the home screen and under free playing. It comes from
 * the pieces in the app, played by its own piano, or from a sound file of the user.
 */
class BackgroundMusic(
    private val context: Context, private val songs: Songs, private val library: Library, private val audio: AudioEngine, private val scope: CoroutineScope,
    /** False while a song is open or the app is hidden. */
    private val mayPlay: () -> Boolean,
) : Trimmer {
    private val own = File(context.filesDir, "background.audio")
    private var file: MediaPlayer? = null
    private var loading: Job? = null

    /** The piece the piano has ready. */
    private var ready: String? = null
    private var history = emptyList<String>()

    var choice by mutableStateOf(library.music)
        private set
    var volume by mutableStateOf(library.musicVolume)
        private set

    /** Whether it can be heard now. */
    override val isSounding get() = audio.music?.isPlaying == true || file?.isPlaying == true

    /** Name of the user's own sound file. */
    var ownName by mutableStateOf(library.musicName.takeIf { own.exists() })
        private set

    init {
        scope.launch {
            // Looks after itself: starts when it may, and picks the next piece when one ends.
            while (true) {
                refresh()
                repeat(16) {
                    fade()
                    delay(30)
                }
            }
        }
    }

    /** The part that plays, in seconds, or null for the whole song. */
    override var part by mutableStateOf(library.trim(library.music))
        private set

    /** Length of the song in seconds, once it is known. */
    override var length by mutableDoubleStateOf(0.0)
        private set

    /** How loud the song is from start to end, from 0 to 1. Grows while a file is being read. */
    override var shape by mutableStateOf<FloatArray?>(null)
        private set
    private var measuring: Job? = null

    override val position: Double get() = file?.let { it.currentPosition / 1000.0 } ?: audio.music?.position ?: 0.0

    override fun changePart(value: ClosedFloatingPointRange<Double>?) {
        part = value
        library.keepTrim(choice, value)
        audio.music?.loop = value
        // Let the user hear at once what the change does.
        if (value != null && position !in value) seek(value.start)
    }

    override fun seek(second: Double) {
        file?.seekTo((second * 1000).toLong(), MediaPlayer.SEEK_CLOSEST) ?: audio.music?.seek(second)
        if (audio.music?.isPlaying == false) refresh()
    }

    fun choose(id: String) {
        choice = id
        library.music = id
        stop()
        part = library.trim(id)
        refresh()
    }

    fun changeVolume(value: Float) {
        volume = value
        library.musicVolume = value
        audio.music?.volume = loudness()
        fade()
    }

    /** Ears hear loudness in steps, so half way up has to be much less than half. */
    private fun loudness() = volume * volume

    private fun stop() {
        loading?.cancel()
        loading = null
        measuring?.cancel()
        measuring = null
        shape = null
        length = 0.0
        ready = null
        audio.music?.pause()
        file?.release()
        file = null
    }

    /** Starts, pauses or moves on, whatever is due. */
    fun refresh() {
        val piano = audio.music
        if (!mayPlay() || choice == OFF) {
            if (piano?.isPlaying == true) piano.pause()
            file?.let { if (it.isPlaying) it.pause() }
            return
        }
        if (choice == OWN) {
            val player = file ?: openOwn() ?: return
            if (!player.isPlaying) player.start()
            return
        }
        if (piano == null || loading?.isActive == true) return
        piano.volume = loudness()
        val now = ready
        if (now == null || piano.duration > 0 && piano.position >= piano.duration) next()
        else if (!piano.isPlaying) piano.play()
    }

    /** Goes back to the start of the part when it is over, and softens both ends so that the cut can't be heard. */
    private fun fade() {
        val player = file ?: return
        val range = part ?: 0.0..Double.MAX_VALUE
        val now = player.currentPosition / 1000.0
        if (player.isPlaying && (now >= range.endInclusive || now < range.start - 0.5)) {
            player.seekTo((range.start * 1000).toLong(), MediaPlayer.SEEK_CLOSEST)
            player.setVolume(0f, 0f)
            return
        }
        val soft = if (part == null) 1.0 else minOf((now - range.start + 0.05) / FADE_IN, (range.endInclusive - now) / FADE_OUT, 1.0).coerceAtLeast(0.0)
        val v = loudness() * soft.toFloat()
        player.setVolume(v, v)
    }

    private fun next() {
        val id = if (choice == MIX) {
            val pool = songs.calm.filter { it !in history }.ifEmpty { songs.calm }
            pool.random()
        } else choice
        history = (history + id).takeLast(songs.calm.size / 2)
        loading = scope.launch {
            try {
                val (notes, pedals) = withContext(Dispatchers.Default) {
                    val song = songs.open(id)
                    song.notes.map { PlayedNote(it, it.writtenFor ?: Hand.RIGHT, 0, it.end) } to song.pedals
                }
                val piano = audio.music ?: return@launch
                piano.load(notes, pedals)
                ready = id
                length = notes.maxOf { it.note.end }
                shape = withContext(Dispatchers.Default) { outline(notes, length) }
                // A mix goes on to the next piece, so only a piece that was chosen can be cut.
                piano.loop = part.takeIf { choice != MIX }
                part?.let { if (choice != MIX) piano.seek(it.start) }
                piano.play()
            } catch (gone: java.io.IOException) {
                Log.w("Manello", "No background piece $id", gone)
                choose(OFF)
            }
        }
    }

    private fun openOwn(): MediaPlayer? = try {
        MediaPlayer().apply {
            setDataSource(own.path)
            isLooping = true
            prepare()
            part?.let { seekTo((it.start * 1000).toLong(), MediaPlayer.SEEK_CLOSEST) }
        }.also {
            file = it
            length = it.duration / 1000.0
            fade()
            measuring?.cancel()
            measuring = scope.launch { measure() }
        }
    } catch (e: Exception) {
        Log.w("Manello", "Can't play the background file", e)
        choose(OFF)
        null
    }

    /** Draws the user's song. It is kept, because reading a whole song takes a few seconds. */
    private suspend fun measure() {
        val kept = File(context.filesDir, "background.shape")
        shape = withContext(Dispatchers.IO) {
            try {
                if (kept.exists() && kept.lastModified() >= own.lastModified()) kept.readText().split(' ').map { it.toFloat() }.toFloatArray() else null
            } catch (damaged: Exception) {
                null
            }
        }
        if (shape != null) return
        val done = withContext(Dispatchers.Default) {
            try {
                Loudness.read(own.path, SHAPE, { !isActive }) { partial -> scope.launch { if (choice == OWN) shape = partial } }
            } catch (e: Exception) {
                Log.w("Manello", "Can't measure the background file", e)
                null
            }
        } ?: return
        shape = done
        withContext(Dispatchers.IO) { kept.writeText(done.joinToString(" ")) }
    }

    /** The same for a piece on the piano: how much sounds at each moment. */
    private fun outline(notes: List<PlayedNote>, length: Double): FloatArray {
        val out = FloatArray(SHAPE)
        for (n in notes) {
            val first = (n.note.start / length * SHAPE).toInt().coerceIn(0, SHAPE - 1)
            for (i in first..(n.note.end / length * SHAPE).toInt().coerceIn(first, SHAPE - 1)) out[i] += n.note.velocity / 127f / (1 + (i - first) * 0.5f)
        }
        return Loudness.level(out)
    }

    /** Copies a sound file into the app, so that it keeps working when the original moves. Returns false if it can't be played. */
    suspend fun keepOwn(uri: Uri): Boolean {
        val name = withContext(Dispatchers.IO) {
            val fresh = File(context.filesDir, "background.new.audio")
            try {
                context.contentResolver.openInputStream(uri)!!.use { from -> fresh.outputStream().use { from.copyTo(it) } }
                MediaPlayer().run {
                    try {
                        setDataSource(fresh.path)
                        prepare()
                    } finally {
                        release()
                    }
                }
                fresh.renameTo(own)
                context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use {
                    if (it.moveToFirst()) it.getString(0) else null
                }?.substringBeforeLast('.') ?: "Your music"
            } catch (e: Exception) {
                Log.w("Manello", "Can't use $uri as background music", e)
                fresh.delete()
                null
            }
        } ?: return false
        library.musicName = name
        library.keepTrim(OWN, null)
        ownName = name
        choose(OWN)
        return true
    }

    fun close() = stop()

    companion object {
        const val OFF = ""

        /** Calm pieces in a different order every time. */
        const val MIX = "mix"
        const val OWN = "own"
        private const val FADE_IN = 0.5
        private const val FADE_OUT = 1.2

        /** Bars in the picture of a song. */
        private const val SHAPE = 160
    }
}
