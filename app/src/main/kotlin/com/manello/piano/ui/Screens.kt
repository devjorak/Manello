package com.manello.piano.ui

import androidx.compose.foundation.background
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
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.manello.core.Analysis
import com.manello.core.Hand
import com.manello.core.HandPose
import com.manello.core.HandSize
import com.manello.core.Keyboard
import com.manello.core.Score
import com.manello.core.Song
import com.manello.core.Verdict

/** A row on the home screen. */
class SongRow(val id: String, val title: String, val subtitle: String, val canDelete: Boolean)

enum class View(val label: String) { FALLING("Falling notes"), BOTH("Both"), SHEET("Sheet music") }

class LoadedSong(val title: String, val analysis: Analysis, val score: Score, val scene: StageScene)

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

// ---- Home -----------------------------------------------------------------------------------------

@Composable
fun HomeScreen(
    yours: List<SongRow>,
    sections: List<Pair<String, List<SongRow>>>,
    onOpenFile: () -> Unit,
    onFreePlay: () -> Unit,
    onOpen: (String) -> Unit,
    onDelete: (String) -> Unit,
    onAbout: () -> Unit,
) {
    var deleting by remember { mutableStateOf<SongRow?>(null) }
    var search by rememberSaveable { mutableStateOf("") }
    fun List<SongRow>.found() = filter { s -> plain(search).split(' ').all { it in plain("${s.title} ${s.subtitle}") } }
    Box(Modifier.fillMaxSize().background(Palette.Stage), contentAlignment = Alignment.TopCenter) {
        LazyColumn(
            Modifier.widthIn(max = 640.dp).fillMaxSize(),
            contentPadding = WindowInsets.safeDrawing.asPaddingValues(),
        ) {
            item {
                Column(Modifier.padding(start = 20.dp, end = 20.dp, top = 28.dp, bottom = 20.dp)) {
                    Text("Manello", style = MaterialTheme.typography.displaySmall, color = Palette.Ivory)
                    Spacer(Modifier.height(6.dp))
                    Text(
                        "Open a song and see which finger plays every note, or find out that two hands can't play it.",
                        style = MaterialTheme.typography.bodyLarge, color = Palette.Muted,
                    )
                    Spacer(Modifier.height(20.dp))
                    Button(onOpenFile, Modifier.fillMaxWidth().height(56.dp), shape = RoundedCornerShape(14.dp)) {
                        Text("Open MIDI or sheet music", style = MaterialTheme.typography.titleMedium)
                    }
                    Spacer(Modifier.height(10.dp))
                    OutlinedButton(onFreePlay, Modifier.fillMaxWidth().height(52.dp), shape = RoundedCornerShape(14.dp)) {
                        Text("Play the piano", color = Palette.Ivory)
                    }
                    Text(
                        "Works with .mid, .musicxml and .mxl files",
                        Modifier.padding(top = 12.dp), style = MaterialTheme.typography.bodySmall, color = Palette.Muted,
                    )
                }
            }
            item {
                OutlinedTextField(
                    search, { search = it }, Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 4.dp),
                    placeholder = { Text("Search songs or composers") }, singleLine = true, shape = RoundedCornerShape(14.dp),
                )
            }
            val mine = yours.found()
            val shown = sections.map { (name, songs) -> name to songs.found() }.filter { it.second.isNotEmpty() }
            if (mine.isNotEmpty()) {
                item { SectionTitle("Your songs") }
                items(mine, key = { "yours ${it.id}" }) { SongLine(it, onOpen) { deleting = it } }
            }
            for ((name, songs) in shown) {
                item(key = name) { SectionTitle(name) }
                items(songs, key = { it.id }) { SongLine(it, onOpen, null) }
            }
            if (mine.isEmpty() && shown.isEmpty()) item {
                Text(
                    "No song with that name here. You can open a MIDI or sheet music file of it above.",
                    Modifier.padding(horizontal = 20.dp, vertical = 16.dp), color = Palette.Muted,
                )
            }
            item {
                TextButton(onAbout, Modifier.padding(horizontal = 8.dp, vertical = 12.dp)) { Text("About and credits", color = Palette.Muted) }
            }
        }
    }
    deleting?.let { song ->
        AlertDialog(
            onDismissRequest = { deleting = null },
            title = { Text("Remove ${song.title}?") },
            text = { Text("It is removed from Manello. The file you opened it from stays where it is.") },
            confirmButton = {
                TextButton({
                    deleting = null
                    onDelete(song.id)
                }) { Text("Remove", color = Palette.Trouble) }
            },
            dismissButton = { TextButton({ deleting = null }) { Text("Keep") } },
            containerColor = Palette.Panel,
        )
    }
}

/** Without capitals and accents, so that "fur elise" finds "Für Elise". */
private fun plain(text: String) = java.text.Normalizer.normalize(text.trim().lowercase(), java.text.Normalizer.Form.NFD).filter { it.code < 0x300 || it.code > 0x36F }

@Composable
private fun SectionTitle(text: String) = Text(
    text, Modifier.padding(start = 20.dp, end = 20.dp, top = 16.dp, bottom = 4.dp),
    style = MaterialTheme.typography.titleMedium, color = Palette.Ivory,
)

@Composable
private fun SongLine(song: SongRow, onOpen: (String) -> Unit, onDelete: (() -> Unit)?) {
    Row(
        Modifier.fillMaxWidth().clickable(role = Role.Button) { onOpen(song.id) }.heightIn(min = 64.dp).padding(start = 20.dp, end = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f).padding(vertical = 10.dp)) {
            Text(song.title, style = MaterialTheme.typography.bodyLarge, color = Palette.Ivory, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(song.subtitle, style = MaterialTheme.typography.bodyMedium, color = Palette.Muted, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        if (onDelete != null) IconButton(onDelete) { Icon(Icons.Delete, "Remove ${song.title}", tint = Palette.Muted) }
        else Icon(Icons.Next, null, Modifier.padding(end = 12.dp), tint = Palette.Muted)
    }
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
        Modifier.fillMaxSize().background(Palette.Stage).padding(32.dp),
        verticalArrangement = Arrangement.Center, horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        CircularProgressIndicator(color = Palette.Right)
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
) {
    var view by remember { mutableStateOf(View.BOTH) }
    var details by remember { mutableStateOf(startWithDetails) }
    val analysis = song.analysis

    BoxWithConstraints(Modifier.fillMaxSize().background(Palette.Stage).windowInsetsPadding(WindowInsets.safeDrawing)) {
        val short = maxHeight < 480.dp
        Column(Modifier.fillMaxSize()) {
            Row(Modifier.fillMaxWidth().height(if (short) 48.dp else 60.dp), verticalAlignment = Alignment.CenterVertically) {
                IconButton(onBack) { Icon(Icons.Back, "Back to songs", tint = Palette.Ivory) }
                Text(
                    song.title, Modifier.weight(1f), style = MaterialTheme.typography.titleMedium, color = Palette.Ivory,
                    maxLines = 1, overflow = TextOverflow.Ellipsis,
                )
                transport.piano?.let { PianoBadge(it, compact = true) }
                VerdictChip(analysis) { details = true }
                Spacer(Modifier.width(8.dp))
            }
            BoxWithConstraints(Modifier.weight(1f).fillMaxWidth()) {
                val all = maxHeight
                Column {
                    val notes = analysis.fingering.notes
                    val tempo = analysis.song.tempo
                    if (view == View.BOTH) {
                        SheetLine(
                            song.score, notes, tempo, { transport.time }, musicFont, transport::seek,
                            Modifier.fillMaxWidth().height((all * 0.36f).coerceIn(110.dp, 230.dp)),
                        )
                    }
                    if (view == View.SHEET) {
                        SheetPage(song.score, notes, tempo, { transport.time }, transport.isPlaying, musicFont, transport::seek, Modifier.fillMaxSize())
                    }
                    if (view != View.SHEET) {
                        Stage(
                            song.scene, { transport.time }, transport::seek, transport::press, transport::lift,
                            Modifier.weight(1f).fillMaxWidth(),
                            hands = { transport.hands() ?: song.scene.hands(transport.time) },
                            held = { transport.held }, wanted = { transport.wanted },
                        )
                    }
                }
            }
            Controls(song, transport, view, { view = it }, short)
        }
        if (details) Details(song, transport, onHandSize) { details = false }
    }
}

@Composable
private fun VerdictChip(analysis: Analysis, onClick: () -> Unit) {
    val color = analysis.color()
    Surface(onClick, shape = CircleShape, color = color.copy(alpha = 0.16f), contentColor = color) {
        Row(Modifier.heightIn(min = 40.dp).padding(horizontal = 14.dp), verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.size(8.dp).background(color, CircleShape))
            Spacer(Modifier.width(8.dp))
            Text(analysis.headline(), style = MaterialTheme.typography.labelLarge)
        }
    }
}

@Composable
private fun Controls(song: LoadedSong, transport: Transport, view: View, onView: (View) -> Unit, short: Boolean) {
    val duration = song.analysis.song.duration
    Column(Modifier.fillMaxWidth().background(Palette.Panel).padding(horizontal = 8.dp, vertical = 4.dp)) {
        val row = @Composable {
            IconButton({ transport.seek(0.0) }) { Icon(Icons.Restart, "Back to the start", tint = Palette.Ivory) }
            IconButton(
                transport::togglePlay,
                Modifier.size(if (short) 44.dp else 52.dp).background(Palette.Ivory, CircleShape),
            ) {
                Icon(if (transport.isPlaying) Icons.Pause else Icons.Play, if (transport.isPlaying) "Pause" else "Play", tint = Palette.Ink)
            }
        }
        val seekBar = @Composable { modifier: Modifier ->
            Slider(
                transport.time.toFloat().coerceIn(0f, duration.toFloat()), { transport.seek(it.toDouble()) }, modifier,
                valueRange = 0f..maxOf(0.1f, duration.toFloat()),
                colors = SliderDefaults.colors(thumbColor = Palette.Ivory, activeTrackColor = Palette.Ivory, inactiveTrackColor = Palette.Line),
            )
        }
        val time = @Composable {
            Text(
                "${clock(transport.time)} / ${clock(duration)}", Modifier.padding(horizontal = 8.dp),
                style = MaterialTheme.typography.labelMedium.copy(fontFeatureSettings = "tnum"), color = Palette.Muted,
            )
        }
        if (short) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                row()
                time()
                seekBar(Modifier.weight(1f))
                Chips(song, transport, view, onView, Modifier.weight(1.4f).padding(start = 8.dp))
            }
        } else {
            Row(verticalAlignment = Alignment.CenterVertically) {
                row()
                seekBar(Modifier.weight(1f).padding(start = 8.dp))
                time()
            }
            Chips(song, transport, view, onView, Modifier.fillMaxWidth())
        }
    }
}

@Composable
private fun Chips(song: LoadedSong, transport: Transport, view: View, onView: (View) -> Unit, modifier: Modifier) {
    Row(modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
        val percent = Math.round(transport.speed * 100).toInt()
        Row(Modifier.clip(CircleShape).background(Palette.Raised), verticalAlignment = Alignment.CenterVertically) {
            IconButton({ transport.changeSpeed((percent - 10).coerceAtLeast(20) / 100.0) }) { Icon(Icons.Previous, "Slower", tint = Palette.Ivory) }
            Text("$percent%", style = MaterialTheme.typography.labelLarge, color = Palette.Ivory)
            IconButton({ transport.changeSpeed((percent + 10).coerceAtMost(200) / 100.0) }) { Icon(Icons.Next, "Faster", tint = Palette.Ivory) }
        }
        FilterChip(transport.isFollowing, { transport.follow(!transport.isFollowing) }, { Text("Wait for me") })
        for (v in View.entries) FilterChip(view == v, { onView(v) }, { Text(v.label) })
        // The hand you practise goes silent, so you play it and the app plays the other one.
        for (hand in listOf(Hand.LEFT, Hand.RIGHT)) {
            val on = hand in transport.muted
            FilterChip(on, { transport.mute(if (on) emptySet() else setOf(hand)) }, { Text(if (hand == Hand.LEFT) "Practise left" else "Practise right") })
        }
        FilterChip(
            transport.loop != null, { transport.changeLoop(if (transport.loop != null) null else fourBars(song.analysis.song, transport.time)) },
            { Text("Repeat 4 bars") }, leadingIcon = { Icon(Icons.Repeat, null, Modifier.size(18.dp)) },
        )
    }
}

private fun fourBars(song: Song, now: Double): ClosedFloatingPointRange<Double> {
    val first = (song.measureAt(now) - 1).coerceIn(0, song.measures.size - 1)
    val last = song.measures[(first + 3).coerceAtMost(song.measures.size - 1)]
    return song.tempo.toSeconds(song.measures[first].beat)..minOf(song.duration, song.tempo.toSeconds(last.beat + last.beats))
}

@Composable
private fun Details(song: LoadedSong, transport: Transport, onHandSize: (HandSize) -> Unit, onClose: () -> Unit) {
    val a = song.analysis
    Box(Modifier.fillMaxSize().background(Color.Black.copy(alpha = 0.6f)).clickable(onClickLabel = "Close", onClick = onClose), contentAlignment = Alignment.BottomCenter) {
        Surface(
            Modifier.widthIn(max = 640.dp).fillMaxWidth().fillMaxHeight(0.86f).clickable(enabled = false) {},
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

// ---- Free play ------------------------------------------------------------------------------------

/** Says which piano is connected. */
@Composable
private fun PianoBadge(name: String, compact: Boolean = false) = Row(
    Modifier.padding(horizontal = 8.dp).widthIn(max = if (compact) 110.dp else 200.dp), verticalAlignment = Alignment.CenterVertically,
) {
    Box(Modifier.size(8.dp).background(Palette.Right, CircleShape))
    Spacer(Modifier.width(6.dp))
    Text(name, style = MaterialTheme.typography.labelMedium, color = Palette.Muted, maxLines = 1, overflow = TextOverflow.Ellipsis)
}

/** What the free play screen shows while keys go up and down. */
interface FreePlay {
    val time: Double
    val piano: String?
    val held: Map<Int, Held>
    val trails: List<Trail>
    fun hands(): List<HandPose>
    fun window(smallest: Double): Pair<Double, Double>
    fun press(pitch: Int)
    fun lift(pitch: Int)
}

@Composable
fun FreePlayScreen(play: FreePlay, onBack: () -> Unit) {
    val empty = remember { StageScene(emptyList(), 1.0) }
    BoxWithConstraints(Modifier.fillMaxSize().background(Palette.Stage).windowInsetsPadding(WindowInsets.safeDrawing)) {
        val whites = (maxWidth / 48.dp).toInt().coerceIn(7, 22)
        var octave by remember { mutableIntStateOf(3) }
        // C1 is the third white key of the piano.
        val first = (2 + (octave - 1) * 7).coerceIn(0, 52 - whites)
        val piano = play.piano
        Column(Modifier.fillMaxSize()) {
            Row(Modifier.fillMaxWidth().height(56.dp), verticalAlignment = Alignment.CenterVertically) {
                IconButton(onBack) { Icon(Icons.Back, "Back to songs", tint = Palette.Ivory) }
                Text("Play the piano", Modifier.weight(1f), style = MaterialTheme.typography.titleMedium, color = Palette.Ivory)
                if (piano != null) {
                    PianoBadge(piano)
                } else {
                    IconButton({ octave-- }, enabled = octave > 1) { Icon(Icons.Previous, "Lower keys", tint = Palette.Ivory) }
                    Text("C$octave", color = Palette.Muted)
                    IconButton({ octave++ }, enabled = octave < 7) { Icon(Icons.Next, "Higher keys", tint = Palette.Ivory) }
                }
            }
            if (piano == null) {
                Text(
                    "Plug in a piano with a USB cable and the hands will play along with you.",
                    Modifier.padding(horizontal = 20.dp, vertical = 4.dp), style = MaterialTheme.typography.bodyMedium, color = Palette.Muted,
                )
            }
            Stage(
                empty, { play.time }, {}, play::press, play::lift, Modifier.weight(1f).fillMaxWidth(),
                // Your own fingers are on the glass when no piano is connected.
                hands = if (piano != null) play::hands else null,
                held = { play.held }, trails = { play.trails },
                window = if (piano != null) play::window else { _ -> first * Keyboard.WHITE_WIDTH to whites * Keyboard.WHITE_WIDTH },
                bigKeys = piano == null,
            )
        }
    }
}
