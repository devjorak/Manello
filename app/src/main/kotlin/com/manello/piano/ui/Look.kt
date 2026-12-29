package com.manello.piano.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.manello.core.HandLook
import com.manello.piano.BackgroundMusic
import com.manello.piano.Pictures

/** What the user can change about how the app looks and sounds. */
interface LookChoices {
    val hands: HandLook get() = HandLook()
    fun changeHands(value: HandLook) = Unit

    val stage: StageLook get() = StageLook()
    fun changeStage(value: StageLook) = Unit

    val picture: String
    /** The piece that the picture is for, or null when it is for all without one of their own. */
    val pictureOf: String?
    /** The picture on the card of that piece, or null when it is the one behind the music. */
    val icon: String?
    fun chooseIcon(id: String?)
    fun pickIcon()
    val pictureStrength: Float
    fun choosePicture(id: String)
    fun changePictureStrength(value: Float)
    fun pickPicture()

    val music: String
    val musicVolume: Float
    val musicName: String?
    val pieces: List<SongRow>
    fun chooseMusic(id: String)
    fun changeMusicVolume(value: Float)
    fun pickMusic()

    /** Cuts the chosen song. */
    val trimmer: Trimmer? get() = null

    /** Lets the song be heard while it is cut, also over an open piece. */
    fun trimming(on: Boolean) = Unit

    val musicInPieces: Boolean get() = false
    fun playMusicInPieces(on: Boolean) = Unit
    val pianoVolume: Float get() = 1f
    fun changePianoVolume(value: Float) = Unit
}

/** The parts of [LookPanel]. */
enum class LookTab(val label: String) { HANDS("Hands"), NOTES("Notes"), PICTURE("Picture"), MUSIC("Music") }

@Composable
fun LookPanel(choices: LookChoices, start: LookTab = LookTab.HANDS, onClose: () -> Unit) {
    var tab by rememberSaveable { mutableStateOf(start) }
    BoxWithConstraints(Modifier.fillMaxSize(), contentAlignment = Alignment.BottomCenter) {
        val short = maxHeight < 480.dp
        // Beside the panel and not around it, or a screen reader takes the whole panel for one button.
        Box(Modifier.fillMaxSize().background(Color.Black.copy(alpha = 0.55f)).clickable(onClickLabel = "Close", onClick = onClose))
        Surface(
            Modifier.widthIn(max = if (short) 960.dp else 640.dp).fillMaxWidth().fillMaxHeight(if (short) 0.96f else 0.88f),
            color = Palette.Panel, shape = RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp),
        ) {
            Column {
                Row(Modifier.padding(start = 16.dp, end = 8.dp, top = if (short) 4.dp else 12.dp, bottom = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                    Row(Modifier.weight(1f).horizontalScroll(rememberScrollState()).testTag("tabs"), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        for (t in LookTab.entries) FilterChip(tab == t, { tab = t }, { Text(t.label) })
                    }
                    IconButton(onClose) { Icon(Icons.Close, "Close", tint = Palette.Ivory) }
                }
                when (tab) {
                    LookTab.HANDS -> WithPreview(choices, short) { HandChoices(choices.hands, choices::changeHands) }
                    LookTab.NOTES -> WithPreview(choices, short) { StageChoices(choices.stage, choices::changeStage) }
                    LookTab.PICTURE -> LazyColumn(contentPadding = PaddingValues(bottom = 16.dp)) {
                        item { choices.pictureOf.let { Title(if (it == null) "Background picture" else "Picture of this piece", if (it == null) "For free play and for all pieces that have no picture of their own." else "Only for $it. Behind the music.") } }
                        item { PictureRow("pictures", choices.picture, choices::choosePicture, choices::pickPicture) }
                        item { LabelledSlider("Dim", "Clear", choices.pictureStrength, choices::changePictureStrength, "How clearly the picture shows") }
                        if (choices.pictureOf != null) {
                            item { Title("Picture on its card", "What it looks like in your library.") }
                            item { PictureRow("icons", choices.icon, choices::chooseIcon, choices::pickIcon) { Tile("Same as above", choices.picture.takeIf { it != Pictures.AUTO && it != Pictures.SKY }, choices.icon == null, Icons.Paint) { choices.chooseIcon(null) } } }
                        }
                    }
                    LookTab.MUSIC -> MusicTab(choices)
                }
            }
        }
    }
}

@Composable
private fun Title(text: String, detail: String) = Column(Modifier.padding(horizontal = 20.dp, vertical = 6.dp)) {
    Text(text, style = MaterialTheme.typography.titleLarge, color = Palette.Ivory)
    Text(detail, Modifier.padding(top = 4.dp), style = MaterialTheme.typography.bodyMedium, color = Palette.Muted)
}

/** Hands and notes stay in sight while their looks change. */
@Composable
private fun WithPreview(choices: LookChoices, short: Boolean, content: @Composable () -> Unit) {
    val preview = Modifier.padding(horizontal = 20.dp, vertical = 6.dp).clip(RoundedCornerShape(18.dp))
    if (short) Row {
        StagePreview(choices.hands, choices.stage, preview.weight(1f).fillMaxHeight())
        LazyColumn(Modifier.weight(1.2f), contentPadding = PaddingValues(bottom = 16.dp)) { item { content() } }
    } else {
        StagePreview(choices.hands, choices.stage, preview.fillMaxWidth().height(230.dp))
        LazyColumn(contentPadding = PaddingValues(bottom = 24.dp)) { item { content() } }
    }
}

/** The colours of the notes, and what happens when they strike. */
@Composable
private fun StageChoices(look: StageLook, onChange: (StageLook) -> Unit) = Column {
    Label("Colours, left and right")
    val own = look.own ?: NoteColours.own(Color(0xFFFF5FA2), Color(0xFF5FE3FF))
    Pair(own, look.colours.isOwn, Modifier.fillMaxWidth().padding(horizontal = 16.dp), "Your own colours") { onChange(look.copy(colours = own, own = own)) }
    if (look.colours.isOwn) Mixer(look.colours) { onChange(look.copy(colours = it, own = it)) }
    for (pair in NoteColours.entries.chunked(2)) Row(Modifier.padding(horizontal = 16.dp)) {
        for (c in pair) Pair(c, look.colours == c, Modifier.weight(1f)) { onChange(look.copy(colours = c)) }
    }
    Label("Notes")
    Row(Modifier.horizontalScroll(rememberScrollState()).padding(horizontal = 20.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        for (t in TileStyle.entries) FilterChip(look.tile == t, { onChange(look.copy(tile = t)) }, { Text(t.title) })
    }
    Label("When a note strikes")
    Row(Modifier.horizontalScroll(rememberScrollState()).padding(horizontal = 20.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        for (e in Effect.entries) FilterChip(look.effect == e, { onChange(look.copy(effect = e)) }, { Text(e.title) })
    }
}

/** One pair of colours to choose. A pair that flows shows all that it goes through. */
@Composable
private fun Pair(c: NoteColours, chosen: Boolean, modifier: Modifier, title: String = c.title, onClick: () -> Unit) = Row(
    modifier.clip(RoundedCornerShape(14.dp)).selectable(chosen, role = Role.RadioButton, onClick = onClick).heightIn(min = 52.dp).padding(horizontal = 6.dp),
    verticalAlignment = Alignment.CenterVertically,
) {
    Row(Modifier.border(if (chosen) 2.dp else 1.dp, if (chosen) Palette.Gold else Palette.Line, RoundedCornerShape(10.dp)).padding(5.dp), horizontalArrangement = Arrangement.spacedBy(3.dp)) {
        if (c.flows) Box(Modifier.size(29.dp, 24.dp).background(Brush.horizontalGradient(c.samples), RoundedCornerShape(4.dp)))
        else for (tint in c.samples) Box(Modifier.size(13.dp, 24.dp).background(tint, RoundedCornerShape(4.dp)))
    }
    Text(title, Modifier.padding(start = 10.dp), style = MaterialTheme.typography.bodyMedium, color = if (chosen) Palette.Gold else Palette.Ivory)
}

/** Mixes any colour for each hand. */
@Composable
private fun Mixer(colours: NoteColours, onChange: (NoteColours) -> Unit) = Column(
    Modifier.padding(horizontal = 20.dp, vertical = 6.dp).background(Palette.Raised, RoundedCornerShape(18.dp)).padding(horizontal = 16.dp, vertical = 12.dp),
) {
    var isLeft by rememberSaveable { mutableStateOf(false) }
    val color = if (isLeft) colours.left else colours.right
    fun use(c: Color) = onChange(if (isLeft) NoteColours.own(c, colours.right) else NoteColours.own(colours.left, c))
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        for (left in listOf(true, false)) FilterChip(isLeft == left, { isLeft = left }, { Text(if (left) "Left hand" else "Right hand") }, leadingIcon = {
            Box(Modifier.size(18.dp).background(if (left) colours.left else colours.right, RoundedCornerShape(5.dp)))
        })
    }
    // Grey has no hue, and black no strength. What the fingers chose must not be lost on the way through them.
    var hsv by remember(isLeft) { mutableStateOf(hsv(color)) }
    if (hex(mixed(hsv)) != hex(color)) hsv = hsv(color)
    fun change(value: Triple<Float, Float, Float>) {
        hsv = value
        use(mixed(value))
    }
    val (hue, strength, light) = hsv
    Band("Colour", hue / 360f, List(13) { Color.hsv(it * 30f % 360f, 1f, 1f) }) { change(Triple(it * 359.9f, strength, light)) }
    Band("Strength", strength, listOf(Color.hsv(hue, 0f, light), Color.hsv(hue, 1f, light))) { change(Triple(hue, it, light)) }
    Band("Brightness", (light - DARKEST) / (1 - DARKEST), listOf(Color.hsv(hue, strength, DARKEST), Color.hsv(hue, strength, 1f))) { change(Triple(hue, strength, DARKEST + it * (1 - DARKEST))) }
    var text by remember(hex(color)) { mutableStateOf(hex(color)) }
    OutlinedTextField(
        text, { typed ->
            text = typed.take(7)
            colour(text)?.let { c -> use(hsv(c).let { (h, s, v) -> mixed(Triple(h, s, maxOf(v, DARKEST))) }) }
        }, Modifier.padding(top = 4.dp).width(150.dp), label = { Text("Colour code") }, singleLine = true,
    )
}

/** Darker notes could not be seen on the dark stage. */
private const val DARKEST = 0.3f

private fun mixed(hsv: Triple<Float, Float, Float>) = Color.hsv(hsv.first.coerceIn(0f, 360f), hsv.second.coerceIn(0f, 1f), hsv.third.coerceIn(0f, 1f))
private fun hsv(color: Color) = FloatArray(3).also { android.graphics.Color.colorToHSV(color.toArgb(), it) }.let { Triple(it[0], it[1], it[2]) }

/** A slider on a band of the colours it leads to. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun Band(name: String, value: Float, colours: List<Color>, onChange: (Float) -> Unit) = Column(Modifier.padding(top = 8.dp)) {
    Text(name, style = MaterialTheme.typography.labelLarge, color = Palette.Muted)
    Slider(
        value.coerceIn(0f, 1f), onChange, Modifier.fillMaxWidth().height(40.dp).describe(name),
        thumb = { Box(Modifier.size(28.dp).background(Palette.Ivory, CircleShape).padding(3.dp).background(at(colours, value), CircleShape)) },
        track = { Box(Modifier.fillMaxWidth().height(18.dp).background(Brush.horizontalGradient(colours), CircleShape)) },
    )
}

private fun at(colours: List<Color>, value: Float): Color {
    val x = value.coerceIn(0f, 1f) * (colours.size - 1)
    val i = x.toInt().coerceAtMost(colours.size - 2)
    return lerp(colours[i], colours[i + 1], x - i)
}

@Composable
private fun MusicTab(choices: LookChoices) = LazyColumn(Modifier.testTag("music"), contentPadding = PaddingValues(bottom = 16.dp)) {
    item {
        Title("Background music", "Plays on the home screen and while you play freely.")
        if (choices.music != BackgroundMusic.OFF) {
            Volume("Music", choices.musicVolume, choices::changeMusicVolume, "Volume of the background music")
            Volume("Piano", choices.pianoVolume, choices::changePianoVolume, "Volume of the piano")
            SwitchLine("Keep it on while a piece is open", null, choices.musicInPieces, choices::playMusicInPieces)
        }
    }
    val trimmer = choices.trimmer
    if (trimmer != null && choices.music != BackgroundMusic.OFF && choices.music != BackgroundMusic.MIX) item(key = "trim") { TrimCard(trimmer, choices::trimming) }
    item { MusicLine("Off", null, choices.music == BackgroundMusic.OFF) { choices.chooseMusic(BackgroundMusic.OFF) } }
    item { MusicLine("Calm mix", "A different calm piece every time", choices.music == BackgroundMusic.MIX) { choices.chooseMusic(BackgroundMusic.MIX) } }
    choices.musicName?.let { name ->
        item { MusicLine(name, "Your file", choices.music == BackgroundMusic.OWN) { choices.chooseMusic(BackgroundMusic.OWN) } }
    }
    item {
        Row(
            Modifier.fillMaxWidth().clickable(role = Role.Button, onClick = choices::pickMusic).heightIn(min = 56.dp).padding(horizontal = 20.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(Icons.Open, null, Modifier.padding(start = 12.dp, end = 24.dp).size(24.dp), tint = Palette.Gold)
            Text("Pick a song from this device", color = Palette.Gold, style = MaterialTheme.typography.bodyLarge)
        }
    }
    items(choices.pieces, key = { it.id }) { p -> MusicLine(p.title, p.subtitle, choices.music == p.id) { choices.chooseMusic(p.id) } }
}

/** All pictures in a row. [first] comes before them. */
@Composable
private fun PictureRow(tag: String, chosen: String?, onChoose: (String) -> Unit, onPick: () -> Unit, first: (@Composable () -> Unit)? = null) {
    val pictures = LocalPictures.current
    LazyRow(Modifier.testTag(tag), contentPadding = PaddingValues(horizontal = 20.dp, vertical = 10.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        if (first != null) item { first() } else item { Tile("Match the piece", null, chosen == Pictures.AUTO, Icons.Note) { onChoose(Pictures.AUTO) } }
        item { (chosen != null && Pictures.isOwn(chosen)).let { Tile("My photo", if (it) chosen else null, it, Icons.Photo, onPick) } }
        for (e in pictures?.all.orEmpty().sortedBy { it.isComposer }) item(key = e.id) { Tile(e.name, e.id, chosen == e.id, null) { onChoose(e.id) } }
        if (first == null) item { Tile("Night sky", null, chosen == Pictures.SKY, Icons.Stars) { onChoose(Pictures.SKY) } }
    }
}

@Composable
private fun Tile(name: String, picture: String?, chosen: Boolean, icon: ImageVector?, onClick: () -> Unit) {
    val shape = RoundedCornerShape(16.dp)
    Column(Modifier.width(88.dp).clip(shape).selectable(chosen, role = Role.RadioButton, onClick = onClick), horizontalAlignment = Alignment.CenterHorizontally) {
        Box(Modifier.size(88.dp, 112.dp).clip(shape).border(if (chosen) 3.dp else 1.dp, if (chosen) Palette.Gold else Palette.Line, shape), contentAlignment = Alignment.Center) {
            Portrait(picture, if (icon == null) name else "", Modifier.fillMaxSize())
            if (icon != null) Icon(icon, null, Modifier.size(28.dp), tint = Palette.Ivory)
        }
        Text(
            name, Modifier.padding(vertical = 6.dp).height(34.dp), style = MaterialTheme.typography.labelMedium, textAlign = TextAlign.Center,
            color = if (chosen) Palette.Gold else Palette.Ivory, maxLines = 2, overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
private fun LabelledSlider(low: String, high: String, value: Float, onChange: (Float) -> Unit, what: String) {
    Row(Modifier.fillMaxWidth().padding(horizontal = 20.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(low, style = MaterialTheme.typography.labelMedium, color = Palette.Muted)
        Slider(value, onChange, Modifier.weight(1f).padding(horizontal = 12.dp).describe(what), colors = sliderColors())
        Text(high, style = MaterialTheme.typography.labelMedium, color = Palette.Muted)
    }
}

/** A volume from silent to full, with the number beside it. */
@Composable
private fun Volume(name: String, value: Float, onChange: (Float) -> Unit, what: String) {
    Row(Modifier.fillMaxWidth().padding(horizontal = 20.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(name, Modifier.width(52.dp), style = MaterialTheme.typography.labelLarge, color = Palette.Ivory)
        Slider(value, onChange, Modifier.weight(1f).padding(horizontal = 12.dp).describe(what), colors = sliderColors())
        Text("${Math.round(value * 100)}%", Modifier.width(44.dp), style = MaterialTheme.typography.labelLarge, color = Palette.Muted, textAlign = TextAlign.End)
    }
}

@Composable
internal fun SwitchLine(title: String, detail: String?, on: Boolean, onChange: (Boolean) -> Unit) {
    Row(
        Modifier.fillMaxWidth().toggleable(on, role = Role.Switch, onValueChange = onChange).heightIn(min = 56.dp).padding(horizontal = 20.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f).padding(vertical = 6.dp, horizontal = 0.dp)) {
            Text(title, style = MaterialTheme.typography.bodyLarge, color = Palette.Ivory)
            if (detail != null) Text(detail, style = MaterialTheme.typography.bodySmall, color = Palette.Muted)
        }
        Switch(
            on, null, Modifier.padding(start = 12.dp),
            colors = SwitchDefaults.colors(checkedTrackColor = Palette.Gold, checkedThumbColor = Palette.Ink, uncheckedThumbColor = Palette.Muted, uncheckedTrackColor = Palette.Raised, uncheckedBorderColor = Palette.Muted),
        )
    }
}

@Composable
private fun MusicLine(title: String, detail: String?, chosen: Boolean, onClick: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().selectable(chosen, role = Role.RadioButton, onClick = onClick).heightIn(min = 56.dp).padding(horizontal = 20.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        RadioButton(chosen, null, Modifier.padding(start = 12.dp, end = 24.dp))
        Column(Modifier.padding(vertical = 6.dp)) {
            Text(title, style = MaterialTheme.typography.bodyLarge, color = if (chosen) Palette.Gold else Palette.Ivory, maxLines = 1, overflow = TextOverflow.Ellipsis)
            if (detail != null) Text(detail, style = MaterialTheme.typography.bodySmall, color = Palette.Muted, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
    }
}
