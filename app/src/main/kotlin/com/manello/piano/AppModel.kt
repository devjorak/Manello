package com.manello.piano

import android.app.Application
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.util.Log
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableDoubleStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.manello.core.Analyzer
import com.manello.core.Engraver
import com.manello.core.Follower
import com.manello.core.Hand
import com.manello.core.HandLook
import com.manello.core.PianoSound
import com.manello.core.keySpans
import com.manello.core.HandPose
import com.manello.core.HandSize
import com.manello.core.Level
import com.manello.core.Notation
import com.manello.core.NoteLabels
import com.manello.core.Pedal
import com.manello.core.PlayedNote
import com.manello.core.Reading
import com.manello.core.Simplifier
import com.manello.core.Song
import com.manello.core.SongFormatException
import com.manello.core.SongReader
import com.manello.piano.ui.FreePlay
import com.manello.piano.ui.Held
import com.manello.piano.ui.LoadedSong
import com.manello.piano.ui.Connection
import com.manello.piano.ui.LookChoices
import com.manello.piano.ui.NearPiano
import com.manello.piano.ui.PianoLink
import com.manello.piano.ui.StageLook
import com.manello.piano.ui.Result
import com.manello.piano.ui.SongRow
import com.manello.piano.ui.StageScene
import com.manello.piano.ui.Trail
import com.manello.piano.ui.Transport
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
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
    private val audio = AudioEngine(app).also { it.sound = library.sound }
    /** The open song as the file has it. [parts] are the tracks to play. */
    private class Source(val id: String, val song: Song, val parts: Set<Int>)

    private var current: Source? = null

    /** File names often say who wrote a piece. */
    private val fileNames = HashMap<String, String>()
    private var work: Job? = null
    private val main = Handler(Looper.getMainLooper())

    /** What the player does, with fingers for it. */
    private var live = listen(library.handSize)
    val recorder: Recorder = Recorder(audio, viewModelScope, { live.clock() }, ::saveSheet, ::shareSheet)

    private fun listen(size: HandSize): LivePiano = LivePiano(size, { recorder.add(it) }, { recorder.lifted() })

    private var isVisible = false
    private var isTrimming = false
    val music = BackgroundMusic(app, songs, library, audio, viewModelScope) { isVisible && (screen !is Screen.Playing || library.musicInPieces || isTrimming) }

    /** What is behind the music where a piece has no picture of its own, and how clearly it shows. */
    var picture by mutableStateOf(library.picture.takeIf { it != Pictures.OWN } ?: Pictures.AUTO) // Up to version 1.4, one photo was behind everything.
        private set
    var pictureStrength by mutableStateOf(library.pictureStrength)
        private set
    var pianoVolume by mutableStateOf(library.pianoVolume)
        private set
    private val midi: MidiPianos = MidiPianos(app, object : MidiPianos.Listener {
        override fun onKey(pitch: Int, velocity: Int) {
            // Sound first, straight from the cable.
            if (velocity > 0) audio.player?.press(pitch, velocity, isSilent = !connection.link.isHeard) else audio.player?.lift(pitch)
            val now = System.nanoTime()
            main.post {
                if (velocity > 0) {
                    played(pitch, velocity, now)
                    lastKey = pitch
                } else live.lift(pitch, now)
            }
        }

        override fun onPedal(pedal: Pedal, depth: Float) {
            val real = if (pedal == Pedal.SUSTAIN && connection.link.isPedalTurned) 1 - depth else depth
            audio.player?.pedal(pedal, real)
            main.post { showPedal(pedal, real) }
        }

        override fun onPiano(name: String?) {
            if (name != null && piano == null) follow(true)
            if (name == null && piano != null) follow(false)
            piano = name
            if (name == null) {
                for (p in Pedal.entries) {
                    audio.player?.pedal(p, 0f)
                    showPedal(p, 0f)
                }
                lastKey = null
            }
            playOnPiano()
        }

        override fun onGone(info: android.media.midi.MidiDeviceInfo) = bluetooth.onGone(info)
    })
    private val bluetooth: BluetoothPianos = BluetoothPianos(app, library) { midi.connect(it) }
    private var lastKey by mutableStateOf<Int?>(null)
    private var pedals by mutableStateOf(emptyMap<Pedal, Float>())

    private fun showPedal(pedal: Pedal, depth: Float) {
        pedals = pedals + (pedal to depth)
        if (pedal == Pedal.SUSTAIN) recorder.pedal(depth >= 0.5f, live.clock())
    }

    /** Lets the connected piano play the songs, if the user wants that and it can. */
    private fun playOnPiano() {
        val wanted = connection.link.plays && midi.canPlay
        if (wanted == isPianoPlaying) return
        val player = audio.player ?: return
        isPianoPlaying = wanted
        player.playOn(if (wanted) midi::send else null, if (wanted) midi::tread else null)
    }

    private var isPianoPlaying = false

    /** What the system has to ask before a search for pianos can begin. */
    var isAskingForBluetooth by mutableStateOf(false)
    val bluetoothPermissions get() = bluetooth.permissions
    val isBluetoothOn get() = bluetooth.isOn
    val isBluetoothAllowed get() = bluetooth.isAllowed
    fun searchPianos() = bluetooth.search()

    val connection = object : Connection {
        override val piano get() = this@AppModel.piano
        override val canPlay get() = midi.canPlay
        override var link by mutableStateOf(library.pianoLink)
            private set

        override fun changeLink(value: PianoLink) {
            link = value
            library.pianoLink = value
            playOnPiano()
        }

        override val pedals get() = this@AppModel.pedals
        override val lastKey get() = this@AppModel.lastKey
        override val hasBluetooth get() = bluetooth.isThere
        override val isSearching get() = bluetooth.isSearching
        override val near get() = bluetooth.found

        override fun search() {
            if (bluetooth.isAllowed && bluetooth.isOn) bluetooth.search() else isAskingForBluetooth = true
        }

        override fun connect(piano: NearPiano) = bluetooth.connect(piano.address)
        override fun disconnect(piano: NearPiano) = bluetooth.disconnect(piano.address)
    }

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

    /** Hands the piano whatever the user opened and set while the sounds were still loading. */
    private fun soundReady() {
        val p = audio.player ?: return
        p.speed = speed
        p.muted = muted
        p.loop = loop
        playOnPiano()
        val open = screen as? Screen.Playing ?: return
        p.volume = pianoVolume
        p.isCounting = isCounting
        fill(p, open.song)
        p.seek(time)
        if (isPlaying && !isFollowing) {
            settle()
            p.play()
        }
    }

    private fun rows() = library.entries().map { SongRow(it.id, it.title, it.fileName, true, pictures.matching(it.title + " " + it.fileName)) }

    private fun fill(player: com.manello.core.Player, song: LoadedSong) {
        val written = song.analysis.song
        val others = if (hearsOthers) song.others else emptyList()
        player.load(song.analysis.fingering.notes + others.map { PlayedNote(it, null, 0, it.end) }, written.pedals, written.beats())
    }

    /** Pieces to come back to. */
    var favourites by mutableStateOf(library.favourites)
        private set
    var recent by mutableStateOf(library.recent)
        private set

    private fun row(id: String): SongRow? = yours.firstOrNull { it.id == id } ?: songs.sections.firstNotNullOfOrNull { (_, all) -> all.firstOrNull { it.id == id } }
    val recentRows get() = recent.mapNotNull(::row).take(8)
    val favouriteRows get() = favourites.mapNotNull(::row)

    fun favour(id: String, on: Boolean) {
        favourites = if (on) listOf(id) + (favourites - id) else favourites - id
        library.favourites = favourites
    }

    // ---- Opening songs ----

    fun open(uri: Uri) {
        start("Opening") {
            val (name, bytes) = withContext(Dispatchers.IO) { library.read(uri) }
            val song = withContext(Dispatchers.Default) { SongReader.read(bytes, name) }
            val playable = song.tracks.filter { it.noteCount > 0 && !it.isDrums }
            if (playable.isEmpty()) throw SongFormatException("This file only has drums in it.")
            if (playable.size > 2) {
                choice = Choice(song, name, bytes)
                screen = Screen.Home
            } else {
                keep(song, name, bytes, playable.map { it.index }.toSet())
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
        analyze(Source(entry.id, song, tracks))
    }

    fun open(id: String) {
        val included = songs.title(id)
        if (included != null) {
            start(included) {
                val song = withContext(Dispatchers.Default) { songs.open(id) }
                analyze(Source(id, song, song.tracks.map { it.index }.toSet()))
            }
            return
        }
        val entry = library.entries().firstOrNull { it.id == id } ?: return
        fileNames[id] = entry.fileName
        start(entry.title) {
            analyze(Source(id, withContext(Dispatchers.Default) { SongReader.read(library.bytes(entry), entry.fileName) }, entry.tracks))
        }
    }

    fun remove(id: String) {
        val photos = listOf(ownPictures[id], ownIcons[id])
        library.remove(id)
        ownPictures = library.ownPictures
        ownIcons = library.ownIcons
        photos.forEach(::forget)
        yours = rows()
        favourites = library.favourites
        recent = library.recent
    }

    fun changeHandSize(size: HandSize) {
        library.handSize = size
        live.close()
        live = listen(size)
        again()
    }

    /** Works the open song out again after a choice, and goes on where it was. */
    private fun again() {
        val source = current ?: return
        val at = if (time > 0) time / maxOf(0.1, (screen as? Screen.Playing)?.song?.analysis?.song?.duration ?: 0.1) else 0.0
        start(source.song.title) { analyze(source, at) }
    }

    override var level by mutableStateOf(Level.ORIGINAL)
        private set

    override fun changeLevel(value: Level) {
        val source = current ?: return
        if (value == level) return
        library.keepLevel(source.id, value)
        again()
    }

    override var reading by mutableStateOf<Reading?>(null)
        private set

    override fun changeReading(value: Reading) {
        val source = current ?: return
        if (value == reading) return
        library.keepReading(source.id, value)
        again()
    }

    override var labels by mutableStateOf(library.labels)
        private set

    override fun changeLabels(value: NoteLabels) {
        labels = value
        library.labels = value
    }

    // ---- Fingers that the user chose ----

    /** What the fingers of the open piece are kept under. It differs for every version of a piece. */
    private var kind = ""
    private var changing: Job? = null

    override fun changeFinger(index: Int, hand: Hand?, finger: Int) {
        val open = (screen as? Screen.Playing)?.song ?: return
        val own = open.own - index
        changing?.cancel()
        changing = viewModelScope.launch {
            val new = withContext(Dispatchers.Default) { Analyzer.refinger(open.analysis, index, hand, finger, own) { !isActive } }
            if (screen.let { it !is Screen.Playing || it.song !== open }) return@launch
            if (new == null) {
                message = "This finger can't play it" to
                    "Finger $finger of the ${if (hand == Hand.LEFT) "left" else "right"} hand can't get to this key in time, or can't reach it together with the notes around it. Nothing was changed."
                return@launch
            }
            replace(open, new, if (hand == null) own else own + index)
        }
    }

    override fun resetFingers() {
        val open = (screen as? Screen.Playing)?.song ?: return
        library.keepOwnFingers(kind, open.analysis.handSize, open.analysis.plan, emptySet())
        again()
    }

    /** Shows the same music at the same place with other fingers. */
    private suspend fun replace(open: LoadedSong, new: com.manello.core.Analysis, own: Set<Int>) {
        val fresh = withContext(Dispatchers.Default) {
            library.keepOwnFingers(kind, new.handSize, new.plan, own)
            show(open.title, new, open.about, open.others, own)
        }
        if (screen.let { it !is Screen.Playing || it.song !== open }) return
        stopPlaying()
        audio.player?.let {
            fill(it, fresh)
            it.seek(time)
        }
        screen = Screen.Playing(fresh)
        if (isFollowing) startFollower(fresh)
    }

    /** Everything the screen needs. The sheet and the hands are the long part, and neither needs the other. */
    private suspend fun show(title: String, analysis: com.manello.core.Analysis, about: String, others: List<com.manello.core.Note>, own: Set<Int>): LoadedSong = coroutineScope {
        val notes = analysis.fingering.notes
        val song = analysis.song
        val sheet = async { Engraver.engrave(song, notes) }
        val stage = StageScene(notes, song.duration, analysis.handSize, own, { (song.measures.getOrNull(song.measureAt(it.start) - 1)?.fifths ?: 0) < 0 }, song.keySpans())
        LoadedSong(title, analysis, sheet.await(), stage, about, others, own)
    }

    override var isCounting by mutableStateOf(false)
        private set

    override fun count(on: Boolean) {
        isCounting = on
        audio.player?.isCounting = on
    }

    override var hearsOthers by mutableStateOf(false)
        private set

    override fun hearOthers(on: Boolean) {
        hearsOthers = on
        val open = screen as? Screen.Playing ?: return
        val wasPlaying = isPlaying && !isFollowing
        audio.player?.let {
            fill(it, open.song)
            it.seek(time)
            settle()
            if (wasPlaying) it.play()
        }
    }

    override val isFavourite get() = current?.id in favourites

    override fun favour(on: Boolean) {
        current?.let { favour(it.id, on) }
    }

    private fun start(title: String, block: suspend () -> Unit) {
        work?.cancel()
        studio.close()
        stopPlaying()
        // Until the new piece is there, no choice may bring back the old one.
        current = null
        screen = Screen.Working(title)
        work = viewModelScope.launch {
            audio.isWaiting = true
            val began = System.nanoTime()
            try {
                block()
                Log.i("Manello", "$title was ready after ${(System.nanoTime() - began) / 1_000_000} ms")
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (e: SongFormatException) {
                fail(e.message ?: "This file could not be read.")
            } catch (e: Exception) {
                Log.w("Manello", "Could not open $title", e)
                fail("Something in this file could not be read.")
            } finally {
                // Another piece may be opening by now.
                if (screen !is Screen.Working) audio.isWaiting = false
            }
        }
    }

    private fun fail(text: String) {
        message = "Can't open this file" to text
        screen = Screen.Home
    }

    /** Opens [source] at a share [at] of its length. */
    private suspend fun analyze(source: Source, at: Double = 0.0) {
        val id = source.id
        val picked = source.song.withTracks(source.parts)
        if (picked.notes.isEmpty()) throw SongFormatException("The parts you picked have no notes.")
        screen = Screen.Working(source.song.title)
        // Every piece begins at its original tempo, whatever the one before was practised at.
        if (current?.id != id) {
            isBuildingUp = false
            changeSpeed(1.0)
        }
        current = source
        val size = library.handSize
        val chosen = library.level(id)
        val wish = library.reading(id)
        val loaded = withContext(Dispatchers.Default) {
            val whole = Notation.tidy(picked, wish)
            val song = Simplifier.simplify(whole, chosen)
            val kind = id + (if (chosen == Level.ORIGINAL) "" else "-$chosen") + (if (wish == Reading()) "" else "-${wish.meter}-${wish.scale}")
            // What came with this version of the app fits its pieces. What an older one kept may not.
            val chosenFingers = library.ownFingers(kind, size)
            val known = chosenFingers?.first ?: (if (size == HandSize.MEDIUM && kind == id) songs.plan(id) else null) ?: library.plan(kind, size)
            val analysis = Analyzer.analyze(song, size, known) { !isActive }
            if (!isActive) throw CancellationException()
            this@AppModel.kind = kind
            // A newer version of the app may be stricter than the one that kept these.
            val own = chosenFingers?.second.orEmpty().takeIf { chosenFingers != null && analysis.plan.fingers.contentEquals(chosenFingers.first.fingers) }.orEmpty()
            if (own.isEmpty()) library.keep(kind, size, analysis.plan)
            // The silence before the first note may be gone.
            val moved = picked.notes[0].start - whole.notes[0].soundStart
            val others = source.song.notes.filter { n -> n.track !in source.parts && source.song.tracks.none { it.index == n.track && it.isDrums } }
                .map { it.copy(start = it.start - moved, end = it.end - moved, writtenFor = null) }.filter { it.start >= 0 && it.start < song.duration }
            show(song.title, analysis, songs.composer(id) ?: fileNames[id].orEmpty(), others, own)
        }
        level = chosen
        reading = wish.takeIf { source.song.isLoose }
        hearsOthers = false
        recent = (listOf(id) + (recent - id)).take(12)
        library.recent = recent
        audio.player?.let { fill(it, loaded) }
        time = at * loaded.analysis.song.duration
        if (time > 0) audio.player?.seek(time)
        isPlaying = false
        result = null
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
        studio.close()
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

    /** A file that other apps may read, waiting to be sent, and its type. */
    var sending by mutableStateOf<Pair<Uri, String>?>(null)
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
                java.io.File(folder, plainName(name) + ".musicxml").apply { writeBytes(bytes) }
            }
            sending = androidx.core.content.FileProvider.getUriForFile(app, app.packageName + ".files", file) to "application/vnd.recordare.musicxml+xml"
        }
    }

    // ---- The watermark ----

    val shop = PlayShop(app, library, viewModelScope, ::say)

    // ---- Videos ----

    val studio = Studio(app, viewModelScope, audio) { sending = it to "video/mp4" }

    fun makeVideo(wished: com.manello.piano.ui.VideoPlan) {
        val plan = wished.copy(hasName = wished.hasName || !shop.isClean)
        val song = (screen as? Screen.Playing)?.song ?: return
        stopPlaying()
        val behind = behind(song)
        val look = look.hands
        val labels = labels
        val stage = this.look.stage
        val strength = pictureStrength
        studio.make(plan, song, speed) { w, h ->
            com.manello.piano.ui.VideoPicture(getApplication(), plan, song, look, labels, stage, pictures, behind, strength, FontFamily(Font("fonts/Bravura.otf", getApplication<Application>().assets)), w, h)
        }
    }

    // ---- Look and sound ----

    val look = object : LookChoices {
        override var hands by mutableStateOf(library.hands)
            private set

        override fun changeHands(value: HandLook) {
            hands = value
            library.hands = value
        }

        override var stage by mutableStateOf(library.stage)
            private set

        override fun changeStage(value: StageLook) {
            stage = value
            library.stage = value
        }

        override var sound by mutableStateOf(library.sound)
            private set
        private var sample: Job? = null

        override fun changeSound(value: PianoSound) {
            sound = value
            library.sound = value
            audio.sound = value
            // A few notes, to hear the difference.
            sample?.cancel()
            if (audio.player?.isPlaying != false) return
            sample = viewModelScope.launch {
                val chord = listOf(48 to 58, 55 to 50, 64 to 62, 67 to 54, 72 to 78, 76 to 70)
                try {
                    for ((pitch, velocity) in chord) {
                        audio.player?.press(pitch, velocity)
                        delay(150)
                    }
                    delay(1500)
                } finally {
                    for ((pitch, _) in chord) audio.player?.lift(pitch)
                }
            }
        }

        override val picture get() = chosenFor(subject?.first)
        override val pictureOf get() = subject?.second
        override val icon get() = subject?.let { ownIcons[it.first] }
        override fun chooseIcon(id: String?) {
            subject?.let { chooseIcon(id, it.first) }
        }
        override fun pickIcon() {
            picking = Picking.ICON
        }
        override val pictureStrength get() = this@AppModel.pictureStrength
        override fun choosePicture(id: String) = this@AppModel.choosePicture(id)
        override fun changePictureStrength(value: Float) = this@AppModel.changePictureStrength(value)
        override fun pickPicture() {
            picking = Picking.PICTURE
        }

        override val music get() = this@AppModel.music.choice
        override val musicVolume get() = this@AppModel.music.volume
        override val musicName get() = this@AppModel.music.ownName
        override val pieces = songs.sections.flatMap { it.rows }.filter { it.id != "threehands" }
        override fun chooseMusic(id: String) = this@AppModel.music.choose(id)
        override fun changeMusicVolume(value: Float) = this@AppModel.music.changeVolume(value)
        override fun pickMusic() {
            picking = Picking.MUSIC
        }

        override var musicInPieces by mutableStateOf(library.musicInPieces)
            private set

        override fun playMusicInPieces(on: Boolean) {
            musicInPieces = on
            library.musicInPieces = on
            this@AppModel.music.refresh()
        }

        override val pianoVolume get() = this@AppModel.pianoVolume
        override fun changePianoVolume(value: Float) {
            this@AppModel.pianoVolume = value
            library.pianoVolume = value
            audio.player?.volume = value
        }

        override val trimmer get() = this@AppModel.music
        override fun trimming(on: Boolean) {
            isTrimming = on
            if (on) stopPlaying()
            this@AppModel.music.refresh()
        }
    }

    /** A file the user is about to pick. */
    enum class Picking { PICTURE, ICON, MUSIC }

    /** The pictures of single pieces. Such a picture is also what the piece looks like in the library. */
    private var ownPictures by mutableStateOf(library.ownPictures)

    /** Pieces that have another picture on their card than behind the music. */
    private var ownIcons by mutableStateOf(library.ownIcons)

    /** The piece in the library whose picture is being changed. */
    var pictureFor by mutableStateOf<SongRow?>(null)

    /** The piece that a new picture is for, by id and title. Null outside of pieces. */
    private val subject: Pair<String, String>?
        get() = pictureFor?.let { it.id to it.title } ?: (screen as? Screen.Playing)?.let { s -> current?.id?.let { it to s.song.title } }

    private fun chosenFor(id: String?) = ownPictures[id] ?: picture

    /** The picture behind a piece that is open. */
    fun behind(song: LoadedSong) = pictures.behind(chosenFor(current?.id), song.about + " " + song.title)

    /** What a piece looks like in the library. */
    fun iconOf(row: SongRow) = (ownIcons[row.id] ?: ownPictures[row.id])?.let { pictures.behind(it, row.subtitle + " " + row.title) } ?: row.picture

    var picking by mutableStateOf<Picking?>(null)

    /** For the piece that is open or picked, and for no other. Outside of pieces, for all that have none of their own. */
    fun choosePicture(id: String) = choosePicture(id, subject?.first)

    private fun choosePicture(id: String, piece: String?) {
        val old = if (piece == null) picture else ownPictures[piece]
        if (piece == null) {
            picture = id
            library.picture = id
        } else {
            library.givePicture(piece, id)
            ownPictures = library.ownPictures
        }
        forget(old)
    }

    /** What is on the card of the piece, or null for the picture behind its music. */
    private fun chooseIcon(id: String?, piece: String) {
        val old = ownIcons[piece]
        library.giveIcon(piece, id)
        ownIcons = library.ownIcons
        forget(old)
    }

    /** Deletes a photo of the user that nothing shows any more. */
    private fun forget(photo: String?) {
        if (photo != null && photo != picture && photo !in ownPictures.values && photo !in ownIcons.values) pictures.forget(photo)
    }

    fun changePictureStrength(value: Float) {
        pictureStrength = value
        library.pictureStrength = value
    }

    fun ownPicture(uri: Uri, isIcon: Boolean) {
        val piece = subject?.first
        viewModelScope.launch {
            try {
                val photo = withContext(Dispatchers.IO) { pictures.keepOwn(uri) }
                if (isIcon && piece != null) chooseIcon(photo, piece) else choosePicture(photo, piece)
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
        val before = time
        time = if (p.isPlaying) audio.audiblePosition() else p.position
        loop?.let { if (isPlaying && time < before - (it.endInclusive - it.start) / 2) wentRound() }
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
        right = 0
        wrong = 0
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
        if (again != null && f.time >= again.endInclusive - 0.04) {
            seek(again.start)
            wentRound()
        }
        else if (f.isFinished && f.time >= end) {
            hush()
            if (isPlaying) finish(f)
            isPlaying = false
        }
    }

    /** Keys hit and missed since the player began. */
    override var right by mutableIntStateOf(0)
        private set
    override var wrong by mutableIntStateOf(0)
        private set
    override var result by mutableStateOf<Result?>(null)
        private set

    override fun closeResult() {
        result = null
    }

    /** Says how it went, but only to somebody who played most of the piece. */
    private fun finish(f: Follower) {
        val id = current?.id ?: return
        if (right >= f.keys * 0.8 && loop == null) {
            val percent = Math.round(100.0 * right / maxOf(1, f.keys + wrong)).toInt().coerceAtMost(100)
            val before = library.best(id, level)
            if (percent > (before ?: -1)) library.keepBest(id, level, percent)
            result = Result(percent, right, wrong, before)
        }
        right = 0
        wrong = 0
    }

    /** A key went down, on the piano or on the screen. */
    private fun played(pitch: Int, velocity: Int, nano: Long = System.nanoTime()) {
        live.press(pitch, velocity, nano)
        val f = follower ?: return
        if (!isFollowing || screen !is Screen.Playing) return
        if (f.isFinished) f.seek(loop?.start ?: 0.0)
        result = null
        // Playing is the best way to say "go".
        isPlaying = true
        val isRight = f.press(pitch)
        if (isRight) right++ else wrong++
        isAstray = !isRight
        wanted = f.wanted
    }

    override fun hands(): List<HandPose>? {
        if (!isFollowing) return null
        val song = (screen as? Screen.Playing)?.song ?: return null
        val planned = song.scene.hands(time)
        live.time // Keeps the picture moving while the song waits.
        if (astray < 0.01) return planned
        val real = live.hands()
        // The hand that passes over the other stays last.
        return (if (astray < 0.5 && planned.size == 2) planned else real).map { it.hand }.mapNotNull { hand ->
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
        if (range == null) isBuildingUp = false
        loop = range
        audio.player?.loop = range
    }

    override var isBuildingUp by mutableStateOf(false)
        private set
    private var ownLoop = false

    override fun buildUp(on: Boolean) {
        if (on == isBuildingUp) return
        if (on) {
            val end = (screen as? Screen.Playing)?.song?.analysis?.song?.duration ?: return
            ownLoop = loop == null
            if (ownLoop) changeLoop(0.0..end)
            changeSpeed(BUILD_FROM)
            isBuildingUp = true
        } else {
            isBuildingUp = false
            if (ownLoop) changeLoop(null)
            changeSpeed(1.0)
        }
    }

    /** The music begins again. While the speed builds up, it is a little faster every time, up to the original tempo. */
    private fun wentRound() {
        if (isBuildingUp && speed < 1) changeSpeed(minOf(1.0, Math.round((speed + BUILD_STEP) * 100) / 100.0))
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
        bluetooth.onVisible()
        shop.refresh()
        music.refresh()
    }

    fun onHidden() {
        isVisible = false
        music.refresh()
        stopPlaying()
        bluetooth.onHidden()
        midi.stop()
        audio.stop()
    }

    private companion object {
        /** The first round of "Build up the speed", and how much every round adds. */
        const val BUILD_FROM = 0.6
        const val BUILD_STEP = 0.05
    }

    /** Stays last, because the sounds can be there at once and everything above has to be ready for them. */
    init {
        yours = rows()
        // Slow on some devices, so songs open without waiting for it.
        viewModelScope.launch {
            withContext(Dispatchers.IO) { audio.load({ !isActive }) { launch(Dispatchers.Main) { soundReady() } } }
        }
    }

    override fun onCleared() {
        shop.close()
        music.close()
        bluetooth.onHidden()
        midi.stop()
        audio.stop()
        live.close()
    }
}
