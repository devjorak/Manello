package com.manello.piano

import android.app.Application
import android.net.Uri
import android.util.Log
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableDoubleStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.manello.core.Analyzer
import com.manello.core.Demos
import com.manello.core.Engraver
import com.manello.core.Hand
import com.manello.core.HandSize
import com.manello.core.Song
import com.manello.core.SongFormatException
import com.manello.core.SongReader
import com.manello.piano.ui.LoadedSong
import com.manello.piano.ui.SongRow
import com.manello.piano.ui.StageScene
import com.manello.piano.ui.Transport
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class AppModel(app: Application) : AndroidViewModel(app), Transport {
    sealed interface Screen {
        data object Home : Screen
        data object FreePlay : Screen
        class Working(val title: String) : Screen
        class Playing(val song: LoadedSong) : Screen
    }

    /** A file with several instruments, waiting for the user to pick some. */
    class Choice(val song: Song, val fileName: String, val bytes: ByteArray)

    private val library = Library(app)
    private val audio = AudioEngine(app)
    private var current: Song? = null
    private var work: Job? = null

    var screen by mutableStateOf<Screen>(Screen.Home)
        private set
    var choice by mutableStateOf<Choice?>(null)
        private set
    var message by mutableStateOf<Pair<String, String>?>(null)
        private set
    var yours by mutableStateOf(rows())
        private set
    val demos = Demos.all.map { SongRow(it.id, it.title, it.composer, false) }

    init {
        // Slow on some devices, so songs open without waiting for it.
        viewModelScope.launch {
            withContext(Dispatchers.IO) { audio.load { !isActive } }
            soundReady()
        }
    }

    /** Hands the piano whatever the user opened and set while the sounds were still loading. */
    private fun soundReady() {
        val p = audio.player ?: return
        p.speed = speed
        p.muted = muted
        p.loop = loop
        val open = screen as? Screen.Playing ?: return
        p.load(open.song.analysis.fingering.notes)
        p.seek(time)
        if (isPlaying) {
            settle()
            p.play()
        }
    }

    private fun rows() = library.entries().map { SongRow(it.id, it.title, it.fileName, true) }

    // ---- Opening songs ----

    fun open(uri: Uri) {
        start("Opening") {
            val (name, bytes) = withContext(Dispatchers.IO) { library.read(uri) }
            val song = withContext(Dispatchers.Default) { SongReader.read(bytes, name) }
            if (song.tracks.count { it.noteCount > 0 && !it.isDrums } > 2) {
                choice = Choice(song, name, bytes)
                screen = Screen.Home
            } else {
                keep(song, name, bytes, song.tracks.map { it.index }.toSet())
            }
        }
    }

    fun choose(tracks: Set<Int>) {
        val c = choice ?: return
        choice = null
        start(c.song.title) { keep(c.song, c.fileName, c.bytes, tracks) }
    }

    fun cancelChoice() {
        choice = null
    }

    private suspend fun keep(song: Song, name: String, bytes: ByteArray, tracks: Set<Int>) {
        withContext(Dispatchers.IO) { library.add(song.title, name, tracks, bytes) }
        yours = rows()
        analyze(song.withTracks(tracks))
    }

    fun open(id: String) {
        val demo = Demos.all.firstOrNull { it.id == id }
        val entry = if (demo == null) library.entries().firstOrNull { it.id == id } ?: return else null
        start(demo?.title ?: entry!!.title) {
            val song = withContext(Dispatchers.Default) {
                demo?.song?.invoke() ?: SongReader.read(library.bytes(entry!!), entry.fileName).withTracks(entry.tracks)
            }
            analyze(song)
        }
    }

    fun remove(id: String) {
        library.remove(id)
        yours = rows()
    }

    fun changeHandSize(size: HandSize) {
        library.handSize = size
        val song = current ?: return
        start(song.title) { analyze(song) }
    }

    private fun start(title: String, block: suspend () -> Unit) {
        work?.cancel()
        stopPlaying()
        screen = Screen.Working(title)
        work = viewModelScope.launch {
            try {
                block()
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (e: SongFormatException) {
                fail(e.message ?: "This file could not be read.")
            } catch (e: Exception) {
                Log.w("Manello", "Could not open $title", e)
                fail("Something in this file could not be read.")
            }
        }
    }

    private fun fail(text: String) {
        message = "Can't open this file" to text
        screen = Screen.Home
    }

    private suspend fun analyze(song: Song) {
        if (song.notes.isEmpty()) throw SongFormatException("The parts you picked have no notes.")
        screen = Screen.Working(song.title)
        current = song
        val size = library.handSize
        val loaded = withContext(Dispatchers.Default) {
            val analysis = Analyzer.analyze(song, size) { !isActive }
            if (!isActive) throw CancellationException()
            val notes = analysis.fingering.notes
            LoadedSong(song.title, analysis, Engraver.engrave(analysis.song, notes), StageScene(notes, analysis.song.duration))
        }
        audio.player?.load(loaded.analysis.fingering.notes)
        time = 0.0
        isPlaying = false
        muted = emptySet()
        audio.player?.muted = muted
        changeLoop(null)
        screen = Screen.Playing(loaded)
    }

    fun freePlay() {
        screen = Screen.FreePlay
    }

    fun home() {
        work?.cancel()
        stopPlaying()
        current = null
        screen = Screen.Home
    }

    fun say(title: String, text: String) {
        message = title to text
    }

    fun dismissMessage() {
        message = null
    }

    // ---- Playing ----

    override var time by mutableDoubleStateOf(0.0)
        private set
    override var isPlaying by mutableStateOf(false)
        private set
    override var speed by mutableDoubleStateOf(1.0)
        private set
    override var loop by mutableStateOf<ClosedFloatingPointRange<Double>?>(null)
        private set
    override var muted by mutableStateOf<Set<Hand>>(emptySet())
        private set

    /** After a jump the speaker still has old sound queued. Until then, show the target. */
    private var settleAt = 0L

    /** Called for every drawn frame while the song plays. */
    fun onFrame() {
        val p = audio.player ?: return
        if (System.nanoTime() < settleAt) return
        isPlaying = p.isPlaying
        time = if (p.isPlaying) audio.audiblePosition() else p.position
    }

    private fun settle() {
        settleAt = System.nanoTime() + 150_000_000L
    }

    override fun togglePlay() {
        if (isPlaying) {
            stopPlaying()
        } else {
            settle()
            isPlaying = true
            // Without a piano yet, the song starts by itself as soon as there is one.
            audio.player?.play()
        }
    }

    private fun stopPlaying() {
        isPlaying = false
        audio.player?.pause()
    }

    override fun seek(second: Double) {
        val end = (screen as? Screen.Playing)?.song?.analysis?.song?.duration ?: 0.0
        time = second.coerceIn(0.0, end)
        settle()
        audio.player?.seek(time)
    }

    override fun changeSpeed(value: Double) {
        speed = value
        audio.player?.speed = value
    }

    override fun changeLoop(range: ClosedFloatingPointRange<Double>?) {
        loop = range
        audio.player?.loop = range
    }

    override fun mute(hands: Set<Hand>) {
        muted = hands
        audio.player?.muted = hands
    }

    override fun press(pitch: Int) {
        audio.player?.press(pitch)
    }

    override fun lift(pitch: Int) {
        audio.player?.lift(pitch)
    }

    fun onVisible() = audio.start()

    fun onHidden() {
        stopPlaying()
        audio.stop()
    }

    override fun onCleared() = audio.stop()
}
