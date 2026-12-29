package com.manello.piano.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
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
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.manello.core.HandPose
import com.manello.core.Keyboard
import com.manello.core.Meter
import com.manello.piano.Recorder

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

/** Writes down what is played. */
interface Writing {
    val isOn: Boolean
    val sheet: Recorder.Sheet
    val meter: Meter
    val bpm: Int
    val isClicking: Boolean
    val hasNotes: Boolean
    fun start()
    fun stop()
    fun clear()
    fun undo()
    fun changeMeter(value: Meter)
    fun stretch(factor: Double)
    fun changeBpm(value: Int)
    fun click(on: Boolean)
    fun save(title: String)
    fun share(title: String)
}

@Composable
fun FreePlayScreen(
    play: FreePlay, writing: Writing, musicFont: FontFamily, onBack: () -> Unit,
    onLook: () -> Unit = {}, picture: String? = null, pictureStrength: Float = 0.5f, onConnect: () -> Unit = {},
) {
    val empty = remember { StageScene(emptyList(), 1.0) }
    var finishing by remember { mutableStateOf(false) }
    // Never lose a piece by leaving.
    val leave = { if (writing.isOn && writing.hasNotes) finishing = true else onBack() }
    BackHandler(onBack = leave)
    Box(Modifier.fillMaxSize()) {
        Backdrop(picture, pictureStrength)
        BoxWithConstraints(Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.safeDrawing)) {
            val piano = play.piano
            val short = maxHeight < 480.dp
            val isWide = maxWidth >= 600.dp
            // How many white keys fill the screen. Fewer keys are wider and easier to touch.
            val usual = (maxWidth / 34.dp).toInt().coerceIn(10, 38)
            var whites by rememberSaveable(usual) { mutableIntStateOf(usual) }
            // Middle C starts in the middle. It is the 24th white key of the piano.
            var first by rememberSaveable(usual) { mutableIntStateOf((23 - usual / 2).coerceIn(0, 52 - usual)) }
            fun zoom(count: Int) {
                val centre = first + whites / 2.0
                whites = count.coerceIn(8, 52)
                first = Math.round(centre - whites / 2.0).toInt().coerceIn(0, 52 - whites)
            }
            val keyButtons = @Composable {
                Pill {
                    IconButton({ first = maxOf(0, first - 7) }, enabled = first > 0) { Icon(Icons.Previous, "Lower keys", tint = Palette.Ivory) }
                    IconButton({ first = minOf(52 - whites, first + 7) }, enabled = first < 52 - whites) { Icon(Icons.Next, "Higher keys", tint = Palette.Ivory) }
                }
                Spacer(Modifier.width(8.dp))
                Pill {
                    IconButton({ zoom(whites + maxOf(2, whites / 4)) }, enabled = whites < 52) { Icon(Icons.Minus, "More keys", tint = Palette.Ivory) }
                    IconButton({ zoom(whites - maxOf(2, whites / 5)) }, enabled = whites > 8) { Icon(Icons.Plus, "Bigger keys", tint = Palette.Ivory) }
                }
            }
            val sheetHeight = if (short) (maxHeight * 0.28f).coerceIn(84.dp, 116.dp) else 190.dp
            Column(Modifier.fillMaxSize()) {
                Row(Modifier.fillMaxWidth().height(if (short) 48.dp else 60.dp), verticalAlignment = Alignment.CenterVertically) {
                    IconButton(leave) { Icon(Icons.Back, "Back to the library", tint = Palette.Ivory) }
                    if (short && writing.isOn) {
                        // Every line above the keys takes room from the hands.
                        WritingControls(writing, Modifier.weight(1f), { finishing = true }) { if (piano == null) keyButtons() }
                    } else {
                        if (isWide || piano != null) {
                            Text("Play the piano", Modifier.weight(1f), style = MaterialTheme.typography.titleMedium, color = Palette.Ivory, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        } else Spacer(Modifier.weight(1f))
                        if (piano != null) PianoBadge(piano, onConnect) else keyButtons()
                    }
                    Spacer(Modifier.width(8.dp))
                    if (!writing.isOn) Surface(writing::start, shape = CircleShape, color = Palette.Gold, contentColor = Palette.Ink) {
                        Row(Modifier.heightIn(min = 40.dp).padding(horizontal = 14.dp), verticalAlignment = Alignment.CenterVertically) {
                            Icon(Icons.Note, null, Modifier.size(20.dp))
                            Spacer(Modifier.width(6.dp))
                            Text(if (isWide) "Write sheet music" else "Write", style = MaterialTheme.typography.labelLarge)
                        }
                    }
                    IconButton(onLook) { Icon(Icons.Paint, "Hands, picture and music", tint = Palette.Ivory) }
                }
                if (writing.isOn) {
                    val sheet = writing.sheet
                    val isPaper = LocalStageLook.current.sheet == SheetStyle.PAPER
                    Box(Modifier.fillMaxWidth().height(sheetHeight)) {
                        SheetLine(
                            sheet.score, sheet.written.notes, sheet.written.song.tempo,
                            { (play.time - sheet.began).coerceIn(0.0, sheet.written.song.duration) }, musicFont, {}, Modifier.fillMaxSize(), playhead = 0.72f,
                        )
                        if (!writing.hasNotes) Text(
                            "Play, and your notes appear here", Modifier.align(Alignment.Center).background(if (isPaper) Palette.Paper else Palette.Night, CircleShape).padding(horizontal = 16.dp, vertical = 6.dp),
                            color = if (isPaper) Palette.Ink else Palette.Ivory, style = MaterialTheme.typography.titleSmall,
                        )
                    }
                    if (!short) WritingControls(writing, Modifier.fillMaxWidth().background(Palette.Panel.copy(alpha = 0.92f)), { finishing = true })
                } else if (piano == null && !short) {
                    Text(
                        "Touch the keys, or connect your piano by cable or Bluetooth. The hands play along with you.",
                        Modifier.clickable(role = Role.Button, onClickLabel = "Connect your piano", onClick = onConnect).padding(horizontal = 20.dp, vertical = 12.dp),
                        style = MaterialTheme.typography.bodyMedium, color = Palette.Ivory.copy(alpha = 0.8f),
                    )
                }
                Stage(
                    empty, { play.time }, {}, play::press, play::lift, Modifier.weight(1f).fillMaxWidth(),
                    hands = play::hands, held = { play.held }, trails = { play.trails },
                    window = if (piano != null) play::window else { _ -> first * Keyboard.WHITE_WIDTH to whites * Keyboard.WHITE_WIDTH },
                    hasBigKeys = true, picture = picture, pictureStrength = pictureStrength,
                )
            }
        }
        if (finishing) Finish(writing, onStay = { finishing = false }, onDiscard = {
            finishing = false
            writing.stop()
        })
    }
}

@Composable
private fun Pill(content: @Composable () -> Unit) =
    Row(Modifier.clip(CircleShape).background(Palette.Night.copy(alpha = 0.6f)), verticalAlignment = Alignment.CenterVertically) { content() }

@Composable
private fun WritingControls(writing: Writing, modifier: Modifier, onDone: () -> Unit, more: @Composable () -> Unit = {}) {
    Row(modifier.padding(horizontal = 8.dp), verticalAlignment = Alignment.CenterVertically) {
        Row(Modifier.weight(1f).horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
            IconButton(writing::undo, enabled = writing.hasNotes) { Icon(Icons.Undo, "Take back the last note", tint = Palette.Ivory) }
            FilterChip(false, { writing.changeMeter(Meter.entries[(writing.meter.ordinal + 1) % Meter.entries.size]) }, { Text("${writing.meter.label} time") })
            FilterChip(writing.isClicking, { writing.click(!writing.isClicking) }, { Text("Metronome") })
            if (writing.isClicking) {
                IconButton({ writing.changeBpm(writing.bpm - 5) }) { Icon(Icons.Minus, "Slower", tint = Palette.Ivory) }
                Text("${writing.bpm}", style = MaterialTheme.typography.labelLarge, color = Palette.Ivory)
                IconButton({ writing.changeBpm(writing.bpm + 5) }) { Icon(Icons.Plus, "Faster", tint = Palette.Ivory) }
            } else {
                // The same rhythm can be counted at twice or half the speed.
                FilterChip(false, { writing.stretch(2.0) }, { Text("Longer notes") }, enabled = writing.hasNotes)
                FilterChip(false, { writing.stretch(0.5) }, { Text("Shorter notes") }, enabled = writing.hasNotes)
            }
            FilterChip(false, writing::clear, { Text("Start over") }, enabled = writing.hasNotes)
            more()
        }
        TextButton({ if (writing.hasNotes) onDone() else writing.stop() }) { Text(if (writing.hasNotes) "Done" else "Close", color = Palette.Gold) }
    }
}

@Composable
private fun Finish(writing: Writing, onStay: () -> Unit, onDiscard: () -> Unit) {
    var title by rememberSaveable { mutableStateOf("") }
    BackHandler(onBack = onStay)
    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        Box(Modifier.fillMaxSize().background(Palette.Night.copy(alpha = 0.7f)).clickable(onClickLabel = "Keep playing", onClick = onStay))
        Surface(Modifier.windowInsetsPadding(WindowInsets.safeDrawing).padding(16.dp).widthIn(max = 520.dp), shape = RoundedCornerShape(24.dp), color = Palette.Panel) {
            Column(Modifier.verticalScroll(rememberScrollState()).padding(20.dp)) {
                Text("Your sheet music", style = MaterialTheme.typography.titleLarge, color = Palette.Ivory)
                OutlinedTextField(
                    title, { title = it.take(80) }, Modifier.fillMaxWidth().padding(top = 12.dp),
                    placeholder = { Text("Name it, or leave it as My music") }, singleLine = true, shape = RoundedCornerShape(14.dp),
                )
                Text(
                    "Saved music is under Your music, with a finger for every note. Send it to open it in MuseScore or another notation app.",
                    Modifier.padding(top = 12.dp), style = MaterialTheme.typography.bodyMedium, color = Palette.Muted,
                )
                Row(Modifier.fillMaxWidth().padding(top = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                    TextButton(onDiscard) { Text("Throw away", color = Palette.Trouble) }
                    Spacer(Modifier.weight(1f))
                    TextButton({ writing.share(title) }) { Text("Send") }
                    Button({ writing.save(title) }) { Text("Save") }
                }
            }
        }
    }
}
