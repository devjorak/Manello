package com.manello.piano.ui

import androidx.compose.animation.core.withInfiniteAnimationFrameNanos
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableDoubleStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import com.manello.core.NoteLabels
import com.manello.piano.BuildConfig
import com.manello.piano.VideoMaker
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** How far a video is. */
sealed interface VideoState {
    class Making(val part: Float) : VideoState

    /** [isInGallery] is false on old phones, where the user picks the place. */
    class Ready(val name: String, val isInGallery: Boolean) : VideoState
    class Failed(val reason: String) : VideoState
}

/** Makes videos and hands them out. */
interface VideoStudio {
    val state: VideoState?
    fun make(plan: VideoPlan)
    fun close()
    fun share()
    fun save()
}

/** Where a video may begin, and how long it may be, in seconds of video. */
private enum class Start(val label: String) { BEGINNING("The beginning"), HERE("Here"), LOOP("The repeated bars") }

private val LENGTHS = listOf(15, 30, 60, 0)

/** Asks what the video should look like, with a preview that moves. */
@Composable
fun VideoPanel(
    song: LoadedSong, now: Double, speed: Double, loop: ClosedFloatingPointRange<Double>?, labels: NoteLabels, picture: String?, strength: Float, musicFont: FontFamily,
    onMake: (VideoPlan) -> Unit, onClose: () -> Unit,
    /** Offers to remove the watermark. Null when that is done. */
    onShop: (() -> Unit)? = null,
    onStage: (StageLook) -> Unit = {},
) {
    val end = song.analysis.song.duration
    var shape by rememberSaveable { mutableStateOf(VideoShape.TALL) }
    var start by rememberSaveable { mutableStateOf(if (loop != null) Start.LOOP else Start.BEGINNING) }
    var length by rememberSaveable { mutableIntStateOf(if (end / speed <= 62) 0 else 30) }
    var hasHands by rememberSaveable { mutableStateOf(true) }
    var hasSheet by rememberSaveable { mutableStateOf(false) }
    var hasTitle by rememberSaveable { mutableStateOf(true) }
    // The name of a file is of no use to those who watch. The name of a composer is.
    val isFile = song.isFile
    var hasAbout by rememberSaveable { mutableStateOf(!isFile) }
    var wantsName by rememberSaveable { mutableStateOf(false) }
    val hasName = onShop != null || BuildConfig.TESTER || wantsName
    var isSmooth by rememberSaveable { mutableStateOf(true) }

    val from = when (start) { Start.BEGINNING -> 0.0; Start.HERE -> now; Start.LOOP -> loop?.start ?: 0.0 }
    val to = if (start == Start.LOOP && loop != null) loop.endInclusive else if (length == 0) end else minOf(end, from + length * speed)
    val plan = VideoPlan(shape, from, to, hasHands, hasSheet, hasTitle, hasAbout, hasName, isSmooth)

    BoxWithConstraints(Modifier.fillMaxSize(), contentAlignment = Alignment.BottomCenter) {
        val short = maxHeight < 480.dp
        Box(Modifier.fillMaxSize().background(Color.Black.copy(alpha = 0.55f)).clickable(onClickLabel = "Close", onClick = onClose))
        Surface(
            Modifier.widthIn(max = if (short) 960.dp else 640.dp).fillMaxWidth().fillMaxHeight(if (short) 0.96f else 0.94f),
            color = Palette.Panel, shape = RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp),
        ) {
            val choices: @Composable (Modifier) -> Unit = { modifier ->
                LazyColumn(modifier.testTag("video options"), contentPadding = PaddingValues(bottom = 12.dp)) {
                    item {
                        LazyRow(contentPadding = PaddingValues(horizontal = 20.dp, vertical = 8.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                            items(VideoShape.entries) { s -> ShapeTile(s, s == shape) { shape = s } }
                        }
                    }
                    item {
                        val starts = Start.entries.filter { it == Start.BEGINNING || it == Start.HERE && now > 0.5 && now < end - 1 || it == Start.LOOP && loop != null }
                        if (starts.size > 1) Choices("Start at", null, starts, start, { if (it == Start.HERE) "Here, ${clock(now)}" else it.label }) { start = it }
                        val lengths = LENGTHS.filter { it == 0 || from + it * speed < end - 0.5 }
                        if (start != Start.LOOP && lengths.size > 1) {
                            Choices("How long", null, lengths, if (length in lengths) length else 0, { if (it == 0) (if (from > 0) "To the end" else "All of it") + ", ${clock((end - from) / speed)}" else "$it seconds" }) { length = it }
                        }
                    }
                    item { SwitchLine("Hands", null, hasHands) { hasHands = it } }
                    item { SwitchLine("Sheet music", "On a strip above the falling notes", hasSheet) { hasSheet = it } }
                    if (hasSheet) item { SheetChoices(LocalStageLook.current, onStage) }
                    item { SwitchLine("Title", song.title, hasTitle) { hasTitle = it } }
                    if (hasTitle && song.about.isNotEmpty()) item { SwitchLine(if (isFile) "File name" else "Composer", "${song.about}, below the title", hasAbout) { hasAbout = it } }
                    item {
                        if (onShop != null) Way("Remove the watermark", "The name ${BuildConfig.APP_NAME} above the keys", Icons.Stars, onShop)
                        else if (!BuildConfig.TESTER) SwitchLine("Made with ${BuildConfig.APP_NAME}", "A small name above the keys", wantsName) { wantsName = it }
                    }
                    item { SwitchLine("Extra smooth", "60 pictures a second, the most that TikTok and YouTube show. Without it, the video is ready in half the time", isSmooth) { isSmooth = it } }
                }
            }
            val make: @Composable (Modifier) -> Unit = { modifier ->
                Button({ onMake(plan) }, modifier.heightIn(min = 52.dp)) { Text("Make video, ${clock((to - from) / speed + 1)}", style = MaterialTheme.typography.titleMedium) }
            }
            Column {
                PanelTitle("Make a video", onClose)
                val preview: @Composable (Modifier) -> Unit = { VideoPreview(song, plan, speed, labels, picture, strength, musicFont, it) }
                if (short) Row {
                    Box(Modifier.weight(0.8f).fillMaxHeight().padding(12.dp), contentAlignment = Alignment.Center) { preview(Modifier.fillMaxHeight()) }
                    Column(Modifier.weight(1.4f)) {
                        choices(Modifier.weight(1f))
                        make(Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 8.dp))
                    }
                } else {
                    Box(Modifier.fillMaxWidth().fillMaxHeight(0.42f).padding(horizontal = 20.dp), contentAlignment = Alignment.Center) {
                        preview(if (shape == VideoShape.WIDE) Modifier.fillMaxWidth() else Modifier.fillMaxHeight())
                    }
                    choices(Modifier.weight(1f))
                    make(Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 12.dp))
                }
            }
        }
    }
}

@Composable
private fun ShapeTile(shape: VideoShape, chosen: Boolean, onClick: () -> Unit) {
    val corner = RoundedCornerShape(14.dp)
    Row(
        Modifier.clip(corner).border(if (chosen) 2.dp else 1.dp, if (chosen) Palette.Gold else Palette.Line, corner).selectable(chosen, role = Role.RadioButton, onClick = onClick).padding(12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(Modifier.size(36.dp), contentAlignment = Alignment.Center) {
            val ratio = shape.width / shape.height.toFloat()
            Box((if (ratio < 1) Modifier.fillMaxHeight() else Modifier.fillMaxWidth()).aspectRatio(ratio).border(2.dp, if (chosen) Palette.Gold else Palette.Muted, RoundedCornerShape(4.dp)))
        }
        Column(Modifier.padding(start = 10.dp)) {
            Text(shape.title, style = MaterialTheme.typography.labelLarge, color = if (chosen) Palette.Gold else Palette.Ivory)
            Text(shape.detail, style = MaterialTheme.typography.bodySmall, color = Palette.Muted)
        }
    }
}

/** The first seconds of the video, over and over, without sound. */
@Composable
private fun VideoPreview(song: LoadedSong, plan: VideoPlan, speed: Double, labels: NoteLabels, picture: String?, strength: Float, musicFont: FontFamily, modifier: Modifier) {
    val context = LocalContext.current
    val pictures = LocalPictures.current
    val look = LocalHandLook.current
    val stage = LocalStageLook.current
    BoxWithConstraints(modifier.aspectRatio(plan.shape.width / plan.shape.height.toFloat()).clip(RoundedCornerShape(12.dp)).background(Palette.Night).testTag("preview")) {
        val width = constraints.maxWidth
        val height = Math.round(width * plan.shape.height / plan.shape.width.toFloat())
        val made by produceState<VideoPicture?>(null, plan.copy(isSmooth = false, to = 0.0), width, look, stage, labels, picture) {
            value = withContext(Dispatchers.Default) { VideoPicture(context, plan, song, look, labels, stage, pictures, picture, strength, musicFont, width, height) }
        }
        var since by remember(plan.from) { mutableDoubleStateOf(0.0) }
        LaunchedEffect(plan.from) {
            val start = withInfiniteAnimationFrameNanos { it }
            while (true) withInfiniteAnimationFrameNanos { since = (it - start) / 1e9 % 9.0 }
        }
        fun time() = plan.from + (since - VideoMaker.LEAD) * speed
        val shown = made ?: return@BoxWithConstraints
        Canvas(Modifier.fillMaxSize().clipToBounds()) { with(shown) { paint(time(), since) } }
        if (plan.hasHands) {
            val density = LocalDensity.current
            val top = with(density) { shown.keyTop.toDp() }
            val room = with(density) { (height - shown.keyTop).toDp() }
            val above = with(density) { (shown.keyTop - shown.handTop).toDp() }
            AndroidView(::HandsView, Modifier.fillMaxWidth().offset(y = top - above).height(room + above), update = { layer -> shown.hands(time())?.let(layer::show) })
            Canvas(Modifier.fillMaxWidth().offset(y = top).height(room)) { with(shown) { paintNumbers(time()) } }
        }
    }
}

/** Shows how far the video is, and what to do with it in the end. */
@Composable
fun VideoDialog(state: VideoState, studio: VideoStudio) {
    AlertDialog(
        onDismissRequest = { if (state !is VideoState.Making) studio.close() },
        containerColor = Palette.Panel,
        title = {
            Text(
                when (state) {
                    is VideoState.Making -> "Making your video"
                    is VideoState.Ready -> "Your video is ready"
                    is VideoState.Failed -> "No video this time"
                },
            )
        },
        text = {
            Column {
                when (state) {
                    is VideoState.Making -> {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            LinearProgressIndicator({ state.part }, Modifier.weight(1f), color = Palette.Gold, trackColor = Palette.Raised)
                            Text("${(state.part * 100).toInt()}%", Modifier.width(52.dp), color = Palette.Ivory, textAlign = TextAlign.End)
                        }
                        Text("Keep ${BuildConfig.APP_NAME} open until it is done.", Modifier.padding(top = 12.dp), color = Palette.Muted)
                    }
                    is VideoState.Ready -> Text(if (state.isInGallery) "It is in your gallery, in the folder Movies/${BuildConfig.APP_NAME}." else "Share it, or save it on your phone.", color = Palette.Muted)
                    is VideoState.Failed -> Text(state.reason, color = Palette.Muted)
                }
            }
        },
        confirmButton = {
            when (state) {
                is VideoState.Making -> TextButton(studio::close) { Text("Stop") }
                is VideoState.Ready -> Button(studio::share) { Text("Share") }
                is VideoState.Failed -> TextButton(studio::close) { Text("OK") }
            }
        },
        dismissButton = {
            if (state is VideoState.Ready) Row {
                if (!state.isInGallery) TextButton(studio::save) { Text("Save") }
                TextButton(studio::close) { Text("Close") }
            }
        },
    )
}
