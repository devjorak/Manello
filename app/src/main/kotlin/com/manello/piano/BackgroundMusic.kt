package com.manello.piano

import android.content.Context
import android.media.MediaPlayer
import android.net.Uri
import android.provider.OpenableColumns
import android.util.Log
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.manello.core.Hand
import com.manello.core.PlayedNote
import java.io.File
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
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
) {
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
    val isSounding get() = audio.music?.isPlaying == true || file?.isPlaying == true

    /** Name of the user's own sound file. */
    var ownName by mutableStateOf(library.musicName.takeIf { own.exists() })
        private set

    init {
        scope.launch {
            // Looks after itself: starts when it may, and picks the next piece when one ends.
            while (true) {
                refresh()
                delay(500)
            }
        }
    }

    fun choose(id: String) {
        choice = id
        library.music = id
        stop()
        refresh()
    }

    fun changeVolume(value: Float) {
        volume = value
        library.musicVolume = value
        audio.music?.volume = loudness()
        file?.setVolume(loudness(), loudness())
    }

    /** Ears hear loudness in steps, so half way up has to be much less than half. */
    private fun loudness() = volume * volume * 0.8f

    private fun stop() {
        loading?.cancel()
        loading = null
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

    private fun next() {
        val id = if (choice == MIX) {
            val pool = songs.calm.filter { it !in history }.ifEmpty { songs.calm }
            pool.random()
        } else choice
        history = (history + id).takeLast(songs.calm.size / 2)
        loading = scope.launch {
            try {
                val notes = withContext(Dispatchers.Default) {
                    songs.open(id).notes.map { PlayedNote(it, it.writtenFor ?: Hand.RIGHT, 0, it.end) }
                }
                val piano = audio.music ?: return@launch
                piano.load(notes)
                ready = id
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
            setVolume(loudness(), loudness())
        }.also { file = it }
    } catch (e: Exception) {
        Log.w("Manello", "Can't play the background file", e)
        choose(OFF)
        null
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
    }
}
