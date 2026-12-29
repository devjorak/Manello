package com.manello.piano.ui

import androidx.compose.ui.zIndex
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import com.manello.core.Engraver
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.manello.core.Accidentals
import com.manello.core.Analysis
import com.manello.core.Difficulty
import com.manello.core.Hand
import com.manello.core.HandPose
import com.manello.core.HandSize
import com.manello.core.Keyboard
import com.manello.core.Level
import com.manello.core.Meter
import com.manello.core.NameStyle
import com.manello.core.Note
import com.manello.core.NoteLabels
import com.manello.core.PlayedNote
import com.manello.core.Reading
import com.manello.core.Score
import com.manello.core.Song
import com.manello.core.Verdict
import com.manello.piano.BuildConfig

enum class View(val label: String) { FALLING("Falling notes"), BOTH("Both"), SHEET("Sheet music") }

/** [about] says who wrote it, as far as anybody knows. */
class LoadedSong(
    val title: String, val analysis: Analysis, val score: Score, val scene: StageScene, val about: String = "",
    /** The parts of the file that the user did not pick. */
    val others: List<Note> = emptyList(),
    /** Notes whose finger the user chose, by index in the fingering. */
    val own: Set<Int> = emptySet(),
    plain: Score? = null,
) {
    /** Whether [about] is only the name of the file, because nobody knows more. */
    val isFile get() = about.substringAfterLast('.', "").lowercase() in setOf("mid", "midi", "kar", "mxl", "musicxml", "xml")

    /** The sheet without finger numbers, which leaves more room for the notes. Takes a moment the first time. */
    val plain by lazy { plain ?: Engraver.engrave(analysis.song, analysis.fingering.notes, hasFingers = false) }

    /** Beats a minute at the original tempo: what most of the piece has. */
    val bpm: Double = analysis.song.run {
        val bar = measures.first { !it.isUpbeat || measures.size == 1 }
        val beat = 4.0 / bar.denominator * if (bar.denominator >= 8 && bar.numerator % 3 == 0) 3 else 1
        val end = maxOf(1, (measures.last().beat + measures.last().beats).toInt())
        60 / (0 until end).map { tempo.toSeconds(it + 1.0) - tempo.toSeconds(it.toDouble()) }.sorted()[end / 2] / beat
    }
}

/** How well somebody played along: [percent] of right keys, and the best so far, if there is one. */
class Result(val percent: Int, val right: Int, val wrong: Int, val before: Int?)

/** Transport state the song screen reads every frame. */
interface Transport {
    val time: Double
    val isPlaying: Boolean
    val speed: Double
    val loop: ClosedFloatingPointRange<Double>?
    val muted: Set<Hand>
    fun togglePlay()
    fun seek(second: Double)
    fun changeSpeed(value: Double)
    fun changeLoop(range: ClosedFloatingPointRange<Double>?)
    fun mute(hands: Set<Hand>)
    fun press(pitch: Int)
    fun lift(pitch: Int)

    /** The music repeats and gets faster every time, until it has its original tempo. */
    val isBuildingUp: Boolean get() = false
    fun buildUp(on: Boolean) = Unit

    /** Name of the connected piano, or null. */
    val piano: String? get() = null

    /** The song waits for the player instead of running by itself. */
    val isFollowing: Boolean get() = false
    fun follow(on: Boolean) = Unit

    /** Keys the player holds down, and keys the song waits for. */
    val held: Map<Int, Held> get() = emptyMap()
    val wanted: Set<Int> get() = emptySet()

    /** Null shows the hands of the song. */
    fun hands(): List<HandPose>? = null

    /** How much of the piece is left to play. */
    val level: Level get() = Level.ORIGINAL
    fun changeLevel(value: Level) = Unit

    /** How a MIDI file is written down. Null for music that came as a score. */
    val reading: Reading? get() = null
    fun changeReading(value: Reading) = Unit

    /** What the falling notes say. */
    val labels: NoteLabels get() = NoteLabels()
    fun changeLabels(value: NoteLabels) = Unit

    /** Gives one note another finger, or the best one again when [hand] is null. */
    fun changeFinger(index: Int, hand: Hand?, finger: Int) = Unit
    fun resetFingers() = Unit

    /** A metronome that goes with the song. */
    val isCounting: Boolean get() = false
    fun count(on: Boolean) = Unit

    /** The parts that were not picked sound too. */
    val hearsOthers: Boolean get() = false
    fun hearOthers(on: Boolean) = Unit

    val isFavourite: Boolean get() = false
    fun favour(on: Boolean) = Unit

    /** Keys that were hit and missed so far, and how it went at the end. */
    val right: Int get() = 0
    val wrong: Int get() = 0
    val result: Result? get() = null
    fun closeResult() = Unit
}

// ---- Verdict wording ------------------------------------------------------------------------------

fun Analysis.headline() = when (verdict) {
    Verdict.POSSIBLE, Verdict.POSSIBLE_WITH_PEDAL, Verdict.POSSIBLE_WITH_ROLLS -> "Possible"
    Verdict.NEEDS_BIGGER_HANDS -> "Needs bigger hands"
    Verdict.NOT_POSSIBLE -> "Not possible"
}

private fun count(n: Int, one: String, many: String = one + "s") = if (n == 1) "1 $one" else "$n $many"

fun Analysis.explanation(): String {
    val rolls = count(rolledChords.size, "wide chord")
    val pedal = count(fingering.pedalNotes, "long note")
    return when (verdict) {
        Verdict.POSSIBLE -> "Two hands can play every note, and each finger has time to get to its next key."
        Verdict.POSSIBLE_WITH_PEDAL -> "Two hands can play every note. Hold the sustain pedal for $pedal your fingers have to let go of early."
        Verdict.POSSIBLE_WITH_ROLLS ->
            "Two hands can play it if you roll $rolls quickly from bottom to top, because your hand can't press all the keys at once." +
                if (fingering.pedalNotes > 0) " Use the sustain pedal for $pedal." else ""
        Verdict.NEEDS_BIGGER_HANDS ->
            "With hands that reach ${handSize.reach}, ${count(fingering.problems.size, "spot")} can't be played. Hands that reach ${neededSize?.reach} can play all of it."
        Verdict.NOT_POSSIBLE -> {
            val spots = count(fingering.problems.size, "spot")
            val tail = when {
                worksAtSpeed != null -> "At $worksAtSpeed% speed it does work."
                unplayable > 0 -> "Leave out the ${count(unplayable, "red note")} and two hands can play the rest."
                else -> ""
            }
            "Two hands can't play this as written. $spots can't be done. $tail".trim()
        }
    }
}

private fun Analysis.color() = when {
    canPlay -> Palette.Right
    verdict == Verdict.NEEDS_BIGGER_HANDS -> Palette.Left
    else -> Palette.Trouble
}

fun clock(second: Double): String {
    val s = second.coerceAtLeast(0.0).toInt()
    return "${s / 60}:${(s % 60).toString().padStart(2, '0')}"
}

// ---- Dialogs --------------------------------------------------------------------------------------

/** Files with many instruments: pick the parts the two hands should play. */
@Composable
fun TrackPicker(song: Song, onDone: (Set<Int>) -> Unit, onCancel: () -> Unit) {
    var chosen by remember(song) { mutableStateOf(song.defaultTracks()) }
    AlertDialog(
        onDismissRequest = onCancel,
        containerColor = Palette.Panel,
        title = { Text("Which parts do you want to play?") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                for (t in song.tracks.filter { it.noteCount > 0 && !it.isDrums }) {
                    val on = t.index in chosen
                    val toggle = { chosen = if (on) chosen - t.index else chosen + t.index }
                    Row(Modifier.fillMaxWidth().clickable(role = Role.Checkbox, onClick = toggle), verticalAlignment = Alignment.CenterVertically) {
                        Checkbox(on, { toggle() })
                        Column(Modifier.padding(vertical = 8.dp)) {
                            Text(t.name, color = Palette.Ivory)
                            Text(count(t.noteCount, "note") + if (t.isPiano) ", piano" else "", style = MaterialTheme.typography.bodySmall, color = Palette.Muted)
                        }
                    }
                }
            }
        },
        confirmButton = { TextButton({ onDone(chosen) }, enabled = chosen.isNotEmpty()) { Text("Continue") } },
        dismissButton = { TextButton(onCancel) { Text("Cancel") } },
    )
}

@Composable
fun MessageDialog(title: String, message: String, onClose: () -> Unit) = AlertDialog(
    onDismissRequest = onClose,
    containerColor = Palette.Panel,
    title = { Text(title) },
    text = { Text(message, Modifier.verticalScroll(rememberScrollState())) },
    confirmButton = { TextButton(onClose) { Text("OK") } },
)

@Composable
fun WorkingScreen(title: String, onCancel: () -> Unit) {
    Column(
        Modifier.fillMaxSize().background(Palette.Night).padding(32.dp),
        verticalArrangement = Arrangement.Center, horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        CircularProgressIndicator(color = Palette.Gold)
        Spacer(Modifier.height(24.dp))
        Text("Finding the best fingers", style = MaterialTheme.typography.titleLarge, color = Palette.Ivory)
        Text(title, Modifier.padding(top = 4.dp), color = Palette.Muted, maxLines = 2, overflow = TextOverflow.Ellipsis)
        Text("Long, hard pieces can take a minute.", Modifier.padding(top = 4.dp), color = Palette.Muted, style = MaterialTheme.typography.bodySmall)
        TextButton(onCancel, Modifier.padding(top = 16.dp)) { Text("Cancel") }
    }
}

// ---- Song -----------------------------------------------------------------------------------------

@Composable
fun SongScreen(
    song: LoadedSong,
    transport: Transport,
    musicFont: FontFamily,
    onHandSize: (HandSize) -> Unit,
    onBack: () -> Unit,
    startWithDetails: Boolean = false,
    onLook: () -> Unit = {},
    onConnect: () -> Unit = {},
    /** Turns the screen on its side for a wide piano. Null where that makes no difference. */
    onWide: (() -> Unit)? = null,
    picture: String? = null,
    pictureStrength: Float = 0.5f,
    /** Makes videos, where that is possible. */
    studio: VideoStudio? = null,
    /** Offers to remove the watermark. Null when that is done. */
    onShop: (() -> Unit)? = null,
    onStage: (StageLook) -> Unit = {},
) {
    val stage = LocalStageLook.current
    var filming by rememberSaveable { mutableStateOf(false) }
    var picked by rememberSaveable { mutableStateOf<View?>(null) }
    var details by remember { mutableStateOf(startWithDetails) }
    var options by remember { mutableStateOf(false) }
    /** The note that gets another finger. */
    var editing by remember { mutableStateOf<Int?>(null) }
    val analysis = song.analysis

    Box(Modifier.fillMaxSize()) {
        Backdrop(picture, pictureStrength)
        BoxWithConstraints(Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.safeDrawing)) {
            // A phone on its side. Every line above the keys takes room from the hands there.
            val short = maxHeight < 480.dp
            // An upright phone has no room for the title beside everything else.
            val narrow = maxWidth < 480.dp
            val view = picked ?: if (short) View.FALLING else View.BOTH
            Column(Modifier.fillMaxSize()) {
                if (short) {
                    ShortBar(song, transport, onBack, { details = true }, { options = true }, onWide)
                } else {
                    TopBar(song, transport, narrow, picture, onBack, { details = true }, onWide, onLook, onConnect)
                }
                BoxWithConstraints(Modifier.weight(1f).fillMaxWidth()) {
                    val sheetHeight = if (short) (maxHeight * 0.32f).coerceIn(84.dp, 120.dp) else (maxHeight * 0.36f).coerceIn(110.dp, 230.dp)
                    Column {
                        val notes = analysis.fingering.notes
                        val tempo = analysis.song.tempo
                        val score by produceState(if (stage.hasFingers) song.score else null, song, stage.hasFingers) { value = if (stage.hasFingers) song.score else withContext(Dispatchers.Default) { song.plain } }
                        if (view == View.BOTH) {
                            Box(Modifier.fillMaxWidth().height(sheetHeight).zIndex(1f)) { score?.let { SheetLine(it, notes, tempo, { transport.time }, musicFont, transport::seek, Modifier.fillMaxSize()) } }
                        }
                        if (view == View.SHEET) {
                            score?.let { SheetPage(it, notes, tempo, { transport.time }, transport.isPlaying, musicFont, transport::seek, Modifier.fillMaxSize()) { zoom -> onStage(stage.copy(zoom = zoom)) } }
                        } else {
                            Stage(
                                song.scene, { transport.time }, transport::seek, transport::press, transport::lift,
                                Modifier.weight(1f).fillMaxWidth(),
                                hands = { transport.hands() ?: song.scene.hands(transport.time) },
                                held = { transport.held }, wanted = { transport.wanted }, hasBigKeys = short, labels = transport.labels,
                                onNote = {
                                    if (transport.isPlaying) transport.togglePlay()
                                    editing = it
                                },
                                picture = picture, pictureStrength = pictureStrength,
                                peek = if (view == View.BOTH && stage.sheet == SheetStyle.LIGHT) sheetHeight * PEEK else 0.dp,
                            )
                        }
                    }
                    if (view == View.SHEET && LocalWatermark.current) if (BuildConfig.TESTER) BigWatermark(Modifier.fillMaxSize(), if (stage.sheet == SheetStyle.PAPER) Palette.Ink else Palette.Ivory) else Watermark(Modifier.align(Alignment.BottomEnd).padding(end = 14.dp, bottom = 10.dp).size(140.dp, 24.dp), if (stage.sheet == SheetStyle.PAPER) Palette.Ink else Palette.Ivory)
                }
                if (!short) Controls(song, transport) { options = true }
            }
            if (options) Options(song, transport, view, { picked = it }, if (short) onLook else null, onConnect, if (studio != null) ({ filming = true }) else null, onShop, onStage) { options = false }
        }
        editing?.let { index -> song.analysis.fingering.notes.getOrNull(index)?.let { FingerPicker(song, it, index, transport) { editing = null } } }
        if (details) Details(song, transport, onHandSize) { details = false }
        transport.result?.let { ResultDialog(it, song.title, transport) }
        if (studio != null) {
            if (filming) {
                BackHandler { filming = false }
                VideoPanel(song, transport.time, transport.speed, transport.loop, transport.labels, picture, pictureStrength, musicFont, { filming = false; studio.make(it) }, { filming = false }, onShop, onStage)
            }
            studio.state?.let { VideoDialog(it, studio) }
        }
    }
}

@Composable
private fun TopBar(
    song: LoadedSong, transport: Transport, narrow: Boolean, picture: String?, onBack: () -> Unit, onDetails: () -> Unit, onWide: (() -> Unit)?, onLook: () -> Unit, onConnect: () -> Unit,
) {
    Row(Modifier.fillMaxWidth().height(if (narrow) 48.dp else 64.dp), verticalAlignment = Alignment.CenterVertically) {
        IconButton(onBack) { Icon(Icons.Back, "Back to the library", tint = Palette.Ivory) }
        if (!narrow && LocalPictures.current?.faceIn(picture) != null) {
            Portrait(picture, "", Modifier.padding(end = 12.dp).size(36.dp).clip(CircleShape).border(1.dp, Palette.Gold, CircleShape))
        }
        Column(Modifier.weight(1f)) {
            Text(song.title, style = MaterialTheme.typography.titleMedium, color = Palette.Ivory, maxLines = 1, overflow = TextOverflow.Ellipsis)
            if (!narrow && song.about.isNotEmpty()) {
                Text(song.about, style = MaterialTheme.typography.bodySmall, color = Palette.Ivory.copy(alpha = 0.7f), maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
        if (!narrow) {
            if (transport.piano != null) PianoBadge("MIDI", onConnect)
            VerdictChip(song.analysis, onDetails)
        }
        IconButton({ transport.favour(!transport.isFavourite) }) {
            if (transport.isFavourite) Icon(Icons.Heart, "Remove from favourites", tint = Palette.Gold) else Icon(Icons.HeartLine, "Add to favourites", tint = Palette.Ivory)
        }
        if (onWide != null) IconButton(onWide) { Icon(Icons.Turn, "Turn the screen", tint = Palette.Ivory) }
        IconButton(onLook) { Icon(Icons.Paint, "Hands, picture and music", tint = Palette.Ivory) }
    }
    if (narrow) Row(Modifier.fillMaxWidth().padding(start = 16.dp, end = 12.dp, bottom = 8.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(song.about, Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium, color = Palette.Ivory.copy(alpha = 0.7f), maxLines = 1, overflow = TextOverflow.Ellipsis)
        if (transport.piano != null) PianoBadge("MIDI", onConnect)
        VerdictChip(song.analysis, onDetails)
    }
}

/** Everything a phone on its side needs, in one line. */
@Composable
private fun ShortBar(song: LoadedSong, transport: Transport, onBack: () -> Unit, onDetails: () -> Unit, onOptions: () -> Unit, onWide: (() -> Unit)?) {
    Row(Modifier.fillMaxWidth().height(48.dp).background(Palette.Night.copy(alpha = 0.55f)), verticalAlignment = Alignment.CenterVertically) {
        IconButton(onBack) { Icon(Icons.Back, "Back to the library", tint = Palette.Ivory) }
        IconButton({ transport.seek(0.0) }) { Icon(Icons.Restart, "Back to the start", tint = Palette.Ivory) }
        PlayButton(transport, 40.dp)
        SeekBar(song, transport, Modifier.weight(1f).padding(start = 10.dp))
        Clock(song, transport)
        VerdictChip(song.analysis, onDetails)
        if (onWide != null) IconButton(onWide) { Icon(Icons.Turn, "Turn the screen", tint = Palette.Ivory) }
        IconButton(onOptions) { Icon(Icons.Look, "Options", tint = Palette.Ivory) }
    }
}

@Composable
private fun VerdictChip(analysis: Analysis, onClick: () -> Unit) {
    val color = analysis.color()
    Surface(onClick, shape = CircleShape, color = Palette.Night.copy(alpha = 0.6f), contentColor = color) {
        Row(Modifier.heightIn(min = 40.dp).padding(horizontal = 14.dp), verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.size(8.dp).background(color, CircleShape))
            Spacer(Modifier.width(8.dp))
            Text(analysis.headline(), style = MaterialTheme.typography.labelLarge)
        }
    }
}

@Composable
private fun PlayButton(transport: Transport, size: Dp) = IconButton(transport::togglePlay, Modifier.size(size).background(Palette.Gold, CircleShape)) {
    Icon(if (transport.isPlaying) Icons.Pause else Icons.Play, if (transport.isPlaying) "Pause" else "Play", tint = Palette.Ink)
}

@Composable
private fun SeekBar(song: LoadedSong, transport: Transport, modifier: Modifier) {
    val duration = maxOf(0.1f, song.analysis.song.duration.toFloat())
    // The knob moves in small steps. To build it anew for every picture would take the time that the notes need.
    val step = maxOf(0.1f, duration / 500)
    val at by remember(transport, duration) { derivedStateOf { (Math.round(transport.time / step) * step).coerceIn(0f, duration) } }
    Slider(at, { transport.seek(it.toDouble()) }, modifier.describe("Place in the music"), valueRange = 0f..duration, colors = sliderColors())
}

@Composable
private fun Clock(song: LoadedSong, transport: Transport) = Text(
    remember(song, transport) { derivedStateOf { "${clock(transport.time)} / ${clock(song.analysis.song.duration)}" } }.value, Modifier.padding(horizontal = 8.dp),
    style = MaterialTheme.typography.labelMedium.copy(fontFeatureSettings = "tnum"), color = Palette.Muted, maxLines = 1,
)

@Composable
private fun Controls(song: LoadedSong, transport: Transport, onOptions: () -> Unit) {
    Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(topStart = 22.dp, topEnd = 22.dp)).background(Palette.Panel.copy(alpha = 0.94f)).padding(horizontal = 10.dp, vertical = 6.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            IconButton({ transport.seek(0.0) }) { Icon(Icons.Restart, "Back to the start", tint = Palette.Ivory) }
            PlayButton(transport, 52.dp)
            SeekBar(song, transport, Modifier.weight(1f).padding(start = 8.dp))
            Clock(song, transport)
        }
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Speed(song, transport)
            Spacer(Modifier.width(8.dp))
            FilterChip(transport.isFollowing, { transport.follow(!transport.isFollowing) }, { Text("Wait for me") })
            Spacer(Modifier.weight(1f))
            Surface(onOptions, shape = CircleShape, color = Palette.Raised, contentColor = Palette.Ivory) {
                BoxWithConstraints {
                    val room = maxWidth
                    Row(Modifier.heightIn(min = 44.dp).padding(horizontal = 14.dp), verticalAlignment = Alignment.CenterVertically) {
                        Icon(Icons.Look, if (room < 100.dp) "Options" else null, Modifier.size(20.dp))
                        if (room >= 100.dp) Text("Options", Modifier.padding(start = 8.dp), style = MaterialTheme.typography.labelLarge, maxLines = 1)
                    }
                }
            }
        }
    }
}

@Composable
private fun Speed(song: LoadedSong, transport: Transport) {
    val percent = Math.round(transport.speed * 100).toInt()
    Row(Modifier.clip(CircleShape).background(Palette.Raised), verticalAlignment = Alignment.CenterVertically) {
        IconButton({ transport.changeSpeed((percent - 10).coerceAtLeast(20) / 100.0) }) { Icon(Icons.Previous, "Slower", tint = Palette.Ivory) }
        // A touch brings the original tempo back.
        Column(
            Modifier.clip(RoundedCornerShape(8.dp)).clickable(role = Role.Button, onClickLabel = "Back to the original tempo") { transport.changeSpeed(1.0) },
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Text("$percent%", style = MaterialTheme.typography.labelLarge, color = if (percent == 100) Palette.Gold else Palette.Ivory)
            Text("${Math.round(song.bpm * transport.speed)} bpm", style = MaterialTheme.typography.labelSmall, color = Palette.Muted, maxLines = 1)
        }
        IconButton({ transport.changeSpeed((percent + 10).coerceAtMost(200) / 100.0) }) { Icon(Icons.Next, "Faster", tint = Palette.Ivory) }
    }
}

/** Everything that can be set about playing this piece, in words and in one place. */
@Composable
private fun Options(song: LoadedSong, transport: Transport, view: View, onView: (View) -> Unit, onLook: (() -> Unit)?, onConnect: () -> Unit, onVideo: (() -> Unit)?, onShop: (() -> Unit)?, onStage: (StageLook) -> Unit, onClose: () -> Unit) {
    BackHandler(onBack = onClose)
    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.BottomCenter) {
        Box(Modifier.fillMaxSize().background(Color.Black.copy(alpha = 0.55f)).clickable(onClickLabel = "Close", onClick = onClose))
        Surface(
            Modifier.widthIn(max = 640.dp).fillMaxWidth().fillMaxHeight(0.86f),
            color = Palette.Panel, shape = RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp),
        ) {
            Column {
                PanelTitle("Options", onClose)
                LazyColumn(Modifier.testTag("options"), contentPadding = PaddingValues(bottom = 16.dp)) {
                    item {
                        Column {
                            if (onVideo != null) Way("Make a video", "For TikTok, Shorts, Instagram or YouTube", Icons.Film) {
                                onClose()
                                if (transport.isPlaying) transport.togglePlay()
                                onVideo()
                            }
                            if (onLook != null) Way("Hands, picture and music", null, Icons.Paint) {
                                onClose()
                                onLook()
                            }
                            if (onShop != null) Way("Remove the watermark", "From the screen and from your videos", Icons.Stars) {
                                onClose()
                                onShop()
                            }
                            Way("Connect your piano", if (transport.piano == null) "By cable or Bluetooth" else "${transport.piano} is connected", Icons.Plug) {
                                onClose()
                                onConnect()
                            }
                            HorizontalDivider(Modifier.padding(horizontal = 20.dp, vertical = 8.dp), color = Palette.Line)
                        }
                    }
                    item {
                        Choices("How hard", "The tune and the bass stay. Less in between.", Level.entries, transport.level, { it.label }) {
                            onClose()
                            transport.changeLevel(it)
                        }
                    }
                    item { Choices("Show", null, View.entries, view, { it.label }, onView) }
                    if (view != View.FALLING) item {
                        val stage = LocalStageLook.current
                        SheetChoices(stage, onStage)
                        if (view == View.SHEET) Choices("Size of the notes", "Or pull two fingers apart on the sheet.", ZOOMS, ZOOMS.minBy { Math.abs(it.first - stage.zoom) }, { it.second }) { onStage(stage.copy(zoom = it.first)) }
                    }
                    item {
                        // The hand you practise goes silent, so you play it and the app plays the other one.
                        Choices("Practise", "The app plays the other hand.", listOf(emptySet(), setOf(Hand.LEFT), setOf(Hand.RIGHT)), transport.muted, {
                            if (it.isEmpty()) "Both hands" else if (Hand.LEFT in it) "Left hand" else "Right hand"
                        }) { transport.mute(it) }
                    }
                    item {
                        Heading("Speed", "100% is the original tempo, ${Math.round(song.bpm)} beats a minute.")
                        Row(Modifier.padding(horizontal = 20.dp)) { Speed(song, transport) }
                        Spacer(Modifier.height(8.dp))
                    }
                    item { SwitchLine("Build up the speed", "Repeats, a little faster each time, from 60% to the original tempo", transport.isBuildingUp) { transport.buildUp(it) } }
                    item { SwitchLine("Wait for me", "The music stops until you press the right keys", transport.isFollowing) { transport.follow(it) } }
                    item {
                        SwitchLine("Repeat 4 bars", "From where you are now", transport.loop != null) {
                            transport.changeLoop(if (it) fourBars(song.analysis.song, transport.time) else null)
                        }
                    }
                    item { SwitchLine("Metronome", "Clicks along with the music", transport.isCounting) { transport.count(it) } }
                    item {
                        val labels = transport.labels
                        HorizontalDivider(Modifier.padding(horizontal = 20.dp, vertical = 12.dp), color = Palette.Line)
                        Text("On the falling notes", Modifier.padding(horizontal = 20.dp), style = MaterialTheme.typography.titleLarge, color = Palette.Ivory)
                        SwitchLine("Finger numbers", "1 is the thumb, 5 is the little finger", labels.fingers) { transport.changeLabels(labels.copy(fingers = it)) }
                        Choices("Note names", "Also on the keys", NameStyle.entries, labels.names, { it.label }) { transport.changeLabels(labels.copy(names = it)) }
                        if (labels.names != NameStyle.NONE) Choices("Black keys", null, Accidentals.entries, labels.accidentals, { it.label }) { transport.changeLabels(labels.copy(accidentals = it)) }
                    }
                    item {
                        HorizontalDivider(Modifier.padding(horizontal = 20.dp, vertical = 12.dp), color = Palette.Line)
                        Text("Your own fingers", Modifier.padding(horizontal = 20.dp), style = MaterialTheme.typography.titleLarge, color = Palette.Ivory)
                        Text(
                            if (song.own.isEmpty()) "Touch a falling note to give it another finger." else "You chose ${count(song.own.size, "finger")}. Touch a falling note to change more.",
                            Modifier.padding(horizontal = 20.dp, vertical = 4.dp), style = MaterialTheme.typography.bodyMedium, color = Palette.Muted,
                        )
                        if (song.own.isNotEmpty()) TextButton({
                            onClose()
                            transport.resetFingers()
                        }, Modifier.padding(horizontal = 8.dp)) { Text("Go back to the best fingers") }
                    }
                    if (song.others.isNotEmpty()) item { SwitchLine("Hear the other parts", "The instruments you did not pick, on the piano", transport.hearsOthers) { transport.hearOthers(it) } }
                    transport.reading?.let { reading ->
                        item {
                            HorizontalDivider(Modifier.padding(horizontal = 20.dp, vertical = 12.dp), color = Palette.Line)
                            Text("Does the sheet music look wrong?", Modifier.padding(horizontal = 20.dp), style = MaterialTheme.typography.titleMedium, color = Palette.Ivory)
                            Text(
                                "A MIDI file does not say how it wants to be written, so ${BuildConfig.APP_NAME} listens for the beat. You can help. The sound stays the same.",
                                Modifier.padding(horizontal = 20.dp, vertical = 4.dp), style = MaterialTheme.typography.bodyMedium, color = Palette.Muted,
                            )
                            Choices("Beats in a bar", null, listOf(null) + Meter.entries, reading.meter, { it?.label ?: "Automatic" }) {
                                onClose()
                                transport.changeReading(reading.copy(meter = it))
                            }
                            Choices("Note lengths", null, listOf(0.5, 1.0, 2.0), reading.scale, { if (it < 1) "Shorter" else if (it > 1) "Longer" else "Automatic" }) {
                                onClose()
                                transport.changeReading(reading.copy(scale = it))
                            }
                        }
                    }
                }
            }
        }
    }
}

private val ZOOMS = listOf(0.8f to "Small", 1f to "Medium", 1.3f to "Large", 1.7f to "Very large")

/** White paper, or the animated sheet. */
@Composable
internal fun SheetChoices(stage: StageLook, onStage: (StageLook) -> Unit) {
    Choices("Style of the sheet", if (stage.sheet == SheetStyle.LIGHT) "Lights jump from note to note, over your picture." else "Black on white, as in print.", SheetStyle.entries, stage.sheet, { it.title }) { onStage(stage.copy(sheet = it)) }
    SwitchLine("Finger numbers on the sheet", "Without them the notes are larger", stage.hasFingers) { onStage(stage.copy(hasFingers = it)) }
    if (stage.sheet == SheetStyle.LIGHT) SwitchLine("Chord names", "Above the notes, such as Am7", stage.hasChords) { onStage(stage.copy(hasChords = it)) }
}

/** A line that leads somewhere else. */
@Composable
internal fun Way(title: String, detail: String?, icon: androidx.compose.ui.graphics.vector.ImageVector, onClick: () -> Unit) = Row(
    Modifier.fillMaxWidth().clickable(role = Role.Button, onClick = onClick).heightIn(min = 56.dp).padding(horizontal = 20.dp), verticalAlignment = Alignment.CenterVertically,
) {
    Icon(icon, null, Modifier.padding(end = 16.dp).size(24.dp), tint = Palette.Gold)
    Column(Modifier.weight(1f)) {
        Text(title, style = MaterialTheme.typography.bodyLarge, color = Palette.Gold)
        if (detail != null) Text(detail, style = MaterialTheme.typography.bodySmall, color = Palette.Muted)
    }
    Icon(Icons.Next, null, tint = Palette.Muted)
}

/** The top line of a panel. It stays while the rest scrolls, so that the way out is always there. */
@Composable
internal fun PanelTitle(text: String, onClose: () -> Unit) =
    Row(Modifier.padding(start = 20.dp, end = 8.dp, top = 12.dp, bottom = 4.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(text, Modifier.weight(1f), style = MaterialTheme.typography.titleLarge, color = Palette.Ivory)
        IconButton(onClose) { Icon(Icons.Close, "Close", tint = Palette.Ivory) }
    }

@Composable
private fun Heading(title: String, detail: String?) = Column(Modifier.padding(start = 20.dp, end = 20.dp, top = 10.dp, bottom = 4.dp)) {
    Text(title, style = MaterialTheme.typography.titleMedium, color = Palette.Ivory)
    if (detail != null) Text(detail, style = MaterialTheme.typography.bodySmall, color = Palette.Muted)
}

/** A question with a few answers side by side. */
@Composable
internal fun <T> Choices(title: String, detail: String?, all: List<T>, chosen: T, label: (T) -> String, onPick: (T) -> Unit) {
    Heading(title, detail)
    Row(Modifier.horizontalScroll(rememberScrollState()).padding(horizontal = 20.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        for (x in all) FilterChip(x == chosen, { if (x != chosen) onPick(x) }, { Text(label(x)) })
    }
}

/** Asks which finger plays a note. */
@Composable
private fun FingerPicker(song: LoadedSong, note: PlayedNote, index: Int, transport: Transport, onClose: () -> Unit) {
    val name = NoteLabels(names = transport.labels.names.takeIf { it != NameStyle.NONE } ?: NameStyle.LETTERS, accidentals = transport.labels.accidentals)
        .name(note.note.pitch, note.note.writtenAlter, song.scene.isFlat(note.note))
    val colours = LocalStageLook.current.colours
    fun pick(hand: Hand?, finger: Int) {
        onClose()
        transport.changeFinger(index, hand, finger)
    }
    AlertDialog(
        onDismissRequest = onClose,
        containerColor = Palette.Panel,
        title = { Text("Finger for $name") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                if (!song.analysis.canPlay) Text("Fingers can be changed in pieces that two hands can play. Try an easier version of this one in Options.", color = Palette.Ivory)
                else {
                    for (hand in listOf(Hand.RIGHT, Hand.LEFT)) {
                        Text(if (hand == Hand.LEFT) "Left hand" else "Right hand", Modifier.padding(top = 4.dp, bottom = 6.dp), style = MaterialTheme.typography.labelLarge, color = Palette.Muted)
                        Row(Modifier.fillMaxWidth().padding(bottom = 10.dp), horizontalArrangement = Arrangement.SpaceBetween) {
                            // As the fingers lie on the keys, with the thumbs in the middle.
                            for (f in if (hand == Hand.LEFT) 5 downTo 1 else 1..5) {
                                val chosen = note.hand == hand && note.finger == f
                                Surface(
                                    { if (chosen) onClose() else pick(hand, f) }, Modifier.size(48.dp).describe("${if (hand == Hand.LEFT) "Left" else "Right"} finger $f"),
                                    shape = CircleShape, color = if (chosen) colours.of(hand, note.note.start) else Palette.Raised, contentColor = if (chosen) Palette.Ink else colours.of(hand, note.note.start),
                                ) { Box(contentAlignment = Alignment.Center) { Text("$f", style = MaterialTheme.typography.titleLarge) } }
                            }
                        }
                    }
                    Text("The fingers around it change along when they have to.", style = MaterialTheme.typography.bodySmall, color = Palette.Muted)
                }
            }
        },
        confirmButton = { TextButton(onClose) { Text("Close") } },
        dismissButton = if (index !in song.own) null else {
            { TextButton({ pick(null, 0) }) { Text("Best finger") } }
        },
    )
}

@Composable
private fun ResultDialog(result: Result, title: String, transport: Transport) = AlertDialog(
    onDismissRequest = transport::closeResult,
    containerColor = Palette.Panel,
    title = {
        Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
            val stars = if (result.percent >= 97) 3 else if (result.percent >= 88) 2 else if (result.percent >= 70) 1 else 0
            Row(Modifier.describe("$stars of 3 stars")) {
                for (i in 1..3) Icon(Icons.Star, null, Modifier.size(if (i == 2) 56.dp else 44.dp), tint = if (i <= stars) Palette.Gold else Palette.Line)
            }
            Text("${result.percent}%", style = MaterialTheme.typography.displayMedium, color = Palette.Ivory)
        }
    },
    text = {
        val before = result.before
        Text(
            "You hit ${count(result.right, "right key")} and ${count(result.wrong, "wrong one")} in $title." +
                if (before == null) "" else if (result.percent > before) " That beats your best, which was $before%." else " Your best is $before%.",
            color = Palette.Ivory,
        )
    },
    confirmButton = {
        TextButton({
            transport.closeResult()
            transport.seek(0.0)
        }) { Text("Play again") }
    },
    dismissButton = { TextButton(transport::closeResult) { Text("Done") } },
)

private fun fourBars(song: Song, now: Double): ClosedFloatingPointRange<Double> {
    val first = (song.measureAt(now) - 1).coerceIn(0, song.measures.size - 1)
    val last = song.measures[(first + 3).coerceAtMost(song.measures.size - 1)]
    return song.tempo.toSeconds(song.measures[first].beat)..minOf(song.duration, song.tempo.toSeconds(last.beat + last.beats))
}

@Composable
private fun Details(song: LoadedSong, transport: Transport, onHandSize: (HandSize) -> Unit, onClose: () -> Unit) {
    val a = song.analysis
    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.BottomCenter) {
        Box(Modifier.fillMaxSize().background(Color.Black.copy(alpha = 0.6f)).clickable(onClickLabel = "Close", onClick = onClose))
        Surface(
            Modifier.widthIn(max = 640.dp).fillMaxWidth().fillMaxHeight(0.86f),
            color = Palette.Panel, shape = RoundedCornerShape(topStart = 24.dp, topEnd = 24.dp),
        ) {
            LazyColumn(contentPadding = PaddingValues(20.dp)) {
                item {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(a.headline(), Modifier.weight(1f), style = MaterialTheme.typography.headlineMedium, color = a.color())
                        IconButton(onClose) { Icon(Icons.Close, "Close", tint = Palette.Ivory) }
                    }
                    Text(a.explanation(), style = MaterialTheme.typography.bodyLarge, color = Palette.Ivory)
                    if (a.canPlay) Text("Difficulty: ${a.difficulty.label}", Modifier.padding(top = 10.dp), color = Palette.Muted)
                    val lighter = Level.entries.getOrNull(transport.level.ordinal + 1)
                    if (lighter != null && (!a.canPlay || a.difficulty >= Difficulty.HARD)) Button({
                        onClose()
                        transport.changeLevel(lighter)
                    }, Modifier.padding(top = 12.dp)) { Text("Play an easier version") }
                    HorizontalDivider(Modifier.padding(vertical = 16.dp), color = Palette.Line)
                    Text("How far can your hand reach?", style = MaterialTheme.typography.titleMedium, color = Palette.Ivory)
                    Text("Thumb to little finger, on white keys.", color = Palette.Muted, style = MaterialTheme.typography.bodyMedium)
                    Row(Modifier.horizontalScroll(rememberScrollState()).padding(top = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        for (s in HandSize.entries) FilterChip(
                            s == a.handSize, { if (s != a.handSize) onHandSize(s) },
                            { Text(s.reach.substringAfter(' ').replaceFirstChar { it.uppercase() } + " (${Math.round(s.span / Keyboard.WHITE_WIDTH).toInt() + 1} keys)") },
                        )
                    }
                }
                val rolls = a.rolledChords
                if (a.fingering.problems.isNotEmpty()) {
                    item { ListTitle("Spots that can't be played") }
                    items(a.fingering.problems) { p -> Spot("Bar ${p.measure}, ${clock(p.time)}", p.message, transport, p.time, onClose) }
                }
                if (rolls.isNotEmpty()) {
                    item { ListTitle("Chords to roll") }
                    items(rolls) { t -> Spot("Bar ${a.song.measureAt(t)}, ${clock(t)}", "Play it quickly from the lowest key to the highest.", transport, t, onClose) }
                }
            }
        }
    }
}

@Composable
private fun ListTitle(text: String) =
    Text(text, Modifier.padding(top = 24.dp, bottom = 4.dp), style = MaterialTheme.typography.titleMedium, color = Palette.Ivory)

@Composable
private fun Spot(where: String, what: String, transport: Transport, time: Double, onClose: () -> Unit) {
    Column(
        Modifier.fillMaxWidth().clickable {
            transport.seek(maxOf(0.0, time - 1.0))
            onClose()
        }.padding(vertical = 10.dp),
    ) {
        Text(where, style = MaterialTheme.typography.labelLarge, color = Palette.Ivory)
        Text(what, style = MaterialTheme.typography.bodyMedium, color = Palette.Muted)
    }
}

/** Says which piano is connected. */
@Composable
internal fun PianoBadge(name: String, onClick: () -> Unit = {}) = Row(
    Modifier.clickable(role = Role.Button, onClickLabel = "Connect your piano", onClick = onClick).heightIn(min = 48.dp).padding(horizontal = 8.dp).widthIn(max = 200.dp), verticalAlignment = Alignment.CenterVertically,
) {
    Box(Modifier.size(8.dp).background(Palette.Right, CircleShape))
    Spacer(Modifier.width(6.dp))
    Text(name, style = MaterialTheme.typography.labelMedium, color = Palette.Muted, maxLines = 1, overflow = TextOverflow.Ellipsis)
}

@Composable
internal fun sliderColors() = SliderDefaults.colors(thumbColor = Palette.Gold, activeTrackColor = Palette.Gold, inactiveTrackColor = Palette.Line)

internal fun Modifier.describe(what: String) = semantics { contentDescription = what }
