package com.manello.piano

import android.app.Application
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.util.Log
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableDoubleStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.manello.core.Analyzer
import com.manello.core.Engraver
import com.manello.core.Follower
import com.manello.core.Hand
import com.manello.core.HandPose
import com.manello.core.HandSize
import com.manello.core.PlayedNote
import com.manello.core.Song
import com.manello.core.SongFormatException
import com.manello.core.SongReader
import com.manello.piano.ui.FreePlay
import com.manello.piano.ui.Held
import com.manello.piano.ui.LoadedSong
import com.manello.piano.ui.LookChoices
import com.manello.piano.ui.SongRow
import com.manello.piano.ui.StageScene
import com.manello.piano.ui.Trail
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
    val pictures = Pictures(app)
    val songs = Songs(app.assets, pictures)
    private val audio = AudioEngine(app)
    private var current: Song? = null
    private var currentId = ""

    /** File names often say who wrote a piece. */
    private val fileNames = HashMap<String, String>()
    private var work: Job? = null
    private val main = Handler(Looper.getMainLooper())

    /** What the player does, with fingers for it. */
    private var live = listen(library.handSize)
    val recorder: Recorder = Recorder(audio, viewModelScope, { live.clock() }, ::saveSheet, ::shareSheet)

    private fun listen(size: HandSize): LivePiano = LivePiano(size, { recorder.add(it) }, { recorder.lifted() })

    private var isVisible = false
    val music = BackgroundMusic(app, songs, library, audio, viewModelScope) { isVisible && screen !is Screen.Playing }

    /** The picture behind the music, and how clearly it shows. */
    var picture by mutableStateOf(library.picture)
        private set
    var pictureStrength by mutableStateOf(library.pictureStrength)
        private set
    private val midi = MidiInput(app, object : MidiInput.Listener {
        override fun onKey(pitch: Int, velocity: Int) {
            // Sound first, straight from the cable.
            if (velocity > 0) audio.player?.press(pitch, velocity) else audio.player?.lift(pitch)
            main.post { if (velocity > 0) played(pitch, velocity) else live.lift(pitch) }
        }

        override fun onPedal(down: Boolean) {
            audio.player?.pedal(down)
        }

        override fun onPiano(name: String?) {
            if (name != null && piano == null) follow(true)
            if (name == null && piano != null) follow(false)
            piano = name
        }
    })

    /** False until the piano sounds are loaded. */
    val isReady get() = audio.player != null

    override var piano by mutableStateOf<String?>(null)
        private set

    var screen by mutableStateOf<Screen>(Screen.Home)
        private set
    var choice by mutableStateOf<Choice?>(null)
        private set
    var message by mutableStateOf<Pair<String, String>?>(null)
        private set
    var yours by mutableStateOf<List<SongRow>>(emptyList())
        private set

    init {
        yours = rows()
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
        if (isPlaying && !isFollowing) {
            settle()
            p.play()
        }
    }

    private fun rows() = library.entries().map { SongRow(it.id, it.title, it.fileName, true, pictures.matching(it.title + " " + it.fileName)) }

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
        val entry = withContext(Dispatchers.IO) { library.add(song.title, name, tracks, bytes) }
        yours = rows()
        fileNames[entry.id] = name
        analyze(song.withTracks(tracks), entry.id)
    }

    fun open(id: String) {
        val included = songs.title(id)
        if (included != null) {
            start(included) { analyze(withContext(Dispatchers.Default) { songs.open(id) }, id) }
            return
        }
        val entry = library.entries().firstOrNull { it.id == id } ?: return
        fileNames[id] = entry.fileName
        start(entry.title) {
            analyze(withContext(Dispatchers.Default) { SongReader.read(library.bytes(entry), entry.fileName).withTracks(entry.tracks) }, id)
        }
    }

    fun remove(id: String) {
        library.remove(id)
        yours = rows()
    }

    fun changeHandSize(size: HandSize) {
        library.handSize = size
        live.close()
        live = listen(size)
        val song = current ?: return
        start(song.title) { analyze(song, currentId) }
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

    private suspend fun analyze(song: Song, id: String) {
        if (song.notes.isEmpty()) throw SongFormatException("The parts you picked have no notes.")
        screen = Screen.Working(song.title)
        current = song
        currentId = id
        val size = library.handSize
        val loaded = withContext(Dispatchers.Default) {
            val known = library.plan(id, size) ?: if (size == HandSize.MEDIUM) songs.plan(id) else null
            val analysis = Analyzer.analyze(song, size, known) { !isActive }
            if (!isActive) throw CancellationException()
            library.keep(id, size, analysis.plan)
            val notes = analysis.fingering.notes
            LoadedSong(
                song.title, analysis, Engraver.engrave(analysis.song, notes), StageScene(notes, analysis.song.duration, size),
                about = songs.composer(id) ?: fileNames[id].orEmpty(),
            )
        }
        audio.player?.load(loaded.analysis.fingering.notes)
        time = 0.0
        isPlaying = false
        muted = emptySet()
        audio.player?.muted = muted
        changeLoop(null)
        follower = null
        if (isFollowing) startFollower(loaded)
        screen = Screen.Playing(loaded)
        music.refresh()
    }

    fun freePlay() {
        screen = Screen.FreePlay
    }

    fun home() {
        work?.cancel()
        recorder.stop()
        stopPlaying()
        current = null
        screen = Screen.Home
    }

    // ---- Sheet music from playing ----

    /** Keeps what was written down as one of the user's songs, and opens it. */
    private fun saveSheet(title: String) {
        viewModelScope.launch {
            val name = title.trim().ifEmpty { "My music" }
            val bytes = recorder.file(name)
            recorder.stop()
            start(name) {
                val song = withContext(Dispatchers.Default) { SongReader.read(bytes, "$name.musicxml") }
                keep(song, "Written by you", bytes, song.tracks.map { it.index }.toSet())
            }
        }
    }

    /** A file that other apps may read, waiting to be sent. */
    var sending by mutableStateOf<Uri?>(null)
        private set

    fun sent() {
        sending = null
    }

    private fun shareSheet(title: String) {
        viewModelScope.launch {
            val name = title.trim().ifEmpty { "My music" }
            val bytes = recorder.file(name)
            val app = getApplication<Application>()
            val file = withContext(Dispatchers.IO) {
                val folder = java.io.File(app.cacheDir, "sheets").apply { mkdirs() }
                java.io.File(folder, name.map { if (it.isLetterOrDigit() || it in " -_") it else '_' }.joinToString("").take(60) + ".musicxml").apply { writeBytes(bytes) }
            }
            sending = androidx.core.content.FileProvider.getUriForFile(app, app.packageName + ".files", file)
        }
    }

    // ---- Look and sound ----

    val look = object : LookChoices {
        override val picture get() = this@AppModel.picture
        override val pictureStrength get() = this@AppModel.pictureStrength
        override fun choosePicture(id: String) = this@AppModel.choosePicture(id)
        override fun changePictureStrength(value: Float) = this@AppModel.changePictureStrength(value)
        override fun pickPicture() {
            picking = Picking.PICTURE
        }

        override val music get() = this@AppModel.music.choice
        override val musicVolume get() = this@AppModel.music.volume
        override val musicName get() = this@AppModel.music.ownName
        override val pieces = songs.sections.flatMap { it.second }.filter { it.id != "threehands" }
        override fun chooseMusic(id: String) = this@AppModel.music.choose(id)
        override fun changeMusicVolume(value: Float) = this@AppModel.music.changeVolume(value)
        override fun pickMusic() {
            picking = Picking.MUSIC
        }
    }

    /** A file the user is about to pick. */
    enum class Picking { PICTURE, MUSIC }

    var picking by mutableStateOf<Picking?>(null)

    fun choosePicture(id: String) {
        picture = id
        library.picture = id
    }

    fun changePictureStrength(value: Float) {
        pictureStrength = value
        library.pictureStrength = value
    }

    fun ownPicture(uri: Uri) {
        viewModelScope.launch {
            try {
                withContext(Dispatchers.IO) { pictures.keepOwn(uri) }
                // The choice may already be "own". Going away and back shows the new one.
                picture = Pictures.SKY
                kotlinx.coroutines.yield()
                choosePicture(Pictures.OWN)
            } catch (e: Exception) {
                Log.w("Manello", "Can't use this picture", e)
                message = "Can't use this picture" to "Pick a photo or another picture file."
            }
        }
    }

    fun ownMusic(uri: Uri) {
        viewModelScope.launch {
            if (!music.keepOwn(uri)) message = "Can't play this file" to "Pick a sound file, such as an MP3."
        }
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

    /** Called for every drawn frame while something may move. */
    fun onFrame() {
        val now = System.nanoTime()
        val step = ((now - lastFrame) / 1e9).coerceIn(0.0, 0.1)
        lastFrame = now
        if (isFollowing || screen == Screen.FreePlay) live.onFrame()
        val f = follower
        if (isFollowing && f != null) {
            if (isPlaying) onFollowed(f, step)
            return
        }
        val p = audio.player ?: return
        if (!isPlaying || now < settleAt) return
        isPlaying = p.isPlaying
        time = if (p.isPlaying) audio.audiblePosition() else p.position
    }

    /** Whether the picture can change without a touch on the screen. */
    val isMoving get() = isPlaying || isFollowing || screen == Screen.FreePlay

    // ---- Following the player ----

    private var lastFrame = 0L
    private var follower: Follower? = null
    private val accompaniment = ArrayList<PlayedNote>()

    /** How much the hands show what is really played instead of what the song has here. */
    private var astray = 0.0
    private var isAstray = false

    override var isFollowing by mutableStateOf(false)
        private set
    override var wanted by mutableStateOf<Set<Int>>(emptySet())
        private set
    override val held get() = live.held

    override fun follow(on: Boolean) {
        if (on == isFollowing) return
        stopPlaying()
        isFollowing = on
        wanted = emptySet()
        follower = null
        val open = screen as? Screen.Playing ?: return
        if (on) startFollower(open.song) else audio.player?.seek(time)
    }

    private fun startFollower(song: LoadedSong) {
        val yours = muted.ifEmpty { Hand.entries.toSet() }
        hush()
        follower = Follower(song.analysis.fingering.notes, yours).also {
            it.seek(time)
            wanted = it.wanted
        }
        isAstray = false
    }

    private fun hush() {
        for (n in accompaniment) audio.player?.lift(n.note.pitch)
        accompaniment.clear()
    }

    private fun onFollowed(f: Follower, step: Double) {
        for (n in f.tick(step * speed)) {
            audio.player?.press(n.note.pitch, n.note.velocity)
            accompaniment += n
        }
        accompaniment.removeAll { n -> (n.note.end <= f.time).also { if (it) audio.player?.lift(n.note.pitch) } }
        // Glide when the player is ahead, so that the hands move there instead of jumping.
        val gap = f.time - time
        time = if (Math.abs(gap) < 0.004) f.time else time + gap * (1 - Math.exp(-step * 28))
        astray += ((if (isAstray) 1.0 else 0.0) - astray) * (1 - Math.exp(-step * 14))
        wanted = f.wanted
        val again = loop
        val end = (screen as? Screen.Playing)?.song?.analysis?.song?.duration ?: return
        if (again != null && f.time >= again.endInclusive - 0.04) seek(again.start)
        else if (f.isFinished && f.time >= end) {
            hush()
            isPlaying = false
        }
    }

    /** A key went down, on the piano or on the screen. */
    private fun played(pitch: Int, velocity: Int) {
        live.press(pitch, velocity)
        val f = follower ?: return
        if (!isFollowing || screen !is Screen.Playing) return
        if (f.isFinished) f.seek(loop?.start ?: 0.0)
        // Playing is the best way to say "go".
        isPlaying = true
        isAstray = !f.press(pitch)
        wanted = f.wanted
    }

    override fun hands(): List<HandPose>? {
        if (!isFollowing) return null
        val song = (screen as? Screen.Playing)?.song ?: return null
        val planned = song.scene.hands(time)
        live.time // Keeps the picture moving while the song waits.
        if (astray < 0.01) return planned
        val real = live.hands()
        return Hand.entries.mapNotNull { hand ->
            val a = planned.firstOrNull { it.hand == hand }
            val b = real.firstOrNull { it.hand == hand }
            if (a != null && b != null) a.towards(b, astray) else b ?: a
        }
    }

    val freePlay = object : FreePlay {
        override val time get() = live.time
        override val piano get() = this@AppModel.piano
        override val held get() = live.held
        override val trails get() = live.trails
        override fun hands() = live.hands()
        override fun window(smallest: Double) = live.window(smallest)
        override fun press(pitch: Int) = this@AppModel.press(pitch)
        override fun lift(pitch: Int) = this@AppModel.lift(pitch)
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
            follower?.let {
                if (it.isFinished) seek(loop?.start ?: 0.0)
                return
            }
            // Without a piano yet, the song starts by itself as soon as there is one.
            audio.player?.play()
        }
    }

    private fun stopPlaying() {
        isPlaying = false
        hush()
        audio.player?.pause()
    }

    override fun seek(second: Double) {
        val end = (screen as? Screen.Playing)?.song?.analysis?.song?.duration ?: 0.0
        time = second.coerceIn(0.0, end)
        settle()
        follower?.let {
            hush()
            it.seek(time)
            isAstray = false
            wanted = it.wanted
        }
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
        if (isFollowing) (screen as? Screen.Playing)?.let { startFollower(it.song) }
    }

    override fun press(pitch: Int) {
        audio.player?.press(pitch)
        played(pitch, 90)
    }

    override fun lift(pitch: Int) {
        audio.player?.lift(pitch)
        live.lift(pitch)
    }

    fun onVisible() {
        isVisible = true
        audio.start()
        midi.start()
        music.refresh()
    }

    fun onHidden() {
        isVisible = false
        music.refresh()
        stopPlaying()
        midi.stop()
        audio.stop()
    }

    override fun onCleared() {
        music.close()
        midi.stop()
        audio.stop()
        live.close()
    }
}
