package com.manello.piano.ui

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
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
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.manello.piano.BuildConfig
import com.manello.piano.plain

/** A song to pick. [picture] is what it looks like. */
class SongRow(val id: String, val title: String, val subtitle: String, val canDelete: Boolean, val picture: String? = null)

/** Some music under one heading. A piece is written for the piano or an orchestra, a song for a voice. */
data class Shelf(val title: String, val rows: List<SongRow>, val areSongs: Boolean = false)

/** What a piece looks like in the library: the picture the user gave it, or else its own. */
val LocalIcon = staticCompositionLocalOf<(SongRow) -> String?> { { it.picture } }

@Composable
fun HomeScreen(
    yours: List<SongRow>,
    sections: List<Shelf>,
    onOpenFile: () -> Unit,
    onFreePlay: () -> Unit,
    onOpen: (String) -> Unit,
    onDelete: (String) -> Unit,
    onAbout: () -> Unit,
    onLook: () -> Unit = {},
    onConnect: () -> Unit = {},
    /** Name of the connected piano, or null. */
    piano: String? = null,
    /** Offers to remove the watermark. Null when that is done. */
    onShop: (() -> Unit)? = null,
    /** The picture behind the title. */
    hero: String? = "candles",
    recent: List<SongRow> = emptyList(),
    favourites: List<SongRow> = emptyList(),
    /** Looks for a song that is not here on the web. */
    onFind: (String) -> Unit = {},
    /** Changes the picture of one of the user's own pieces. */
    onPicture: (SongRow) -> Unit = {},
) {
    var deleting by remember { mutableStateOf<SongRow?>(null) }
    var search by rememberSaveable { mutableStateOf("") }
    /** Null for everything, or whether to show songs or pieces only. */
    var shown by rememberSaveable { mutableStateOf<Boolean?>(null) }
    fun List<SongRow>.found() = filter { s -> plain(search).split(' ').all { it in plain("${s.title} ${s.subtitle}") } }
    BoxWithConstraints(Modifier.fillMaxSize().background(Palette.Night)) {
        val insets = WindowInsets.safeDrawing.asPaddingValues()
        val heroHeight = minOf(maxHeight * 0.56f, 430.dp)
        val side = maxOf(20.dp, (maxWidth - 1100.dp) / 2)
        LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(bottom = insets.calculateBottomPadding() + 16.dp)) {
            item { Hero(hero, heroHeight, insets.calculateTopPadding(), side, onOpenFile, onFreePlay, onLook, onConnect, piano) }
            item {
                OutlinedTextField(
                    search, { search = it }, Modifier.fillMaxWidth().padding(horizontal = side, vertical = 12.dp),
                    placeholder = { Text("Search pieces, songs or composers") }, singleLine = true, shape = CircleShape,
                    leadingIcon = { Icon(Icons.Search, null, tint = Palette.Muted) },
                    trailingIcon = if (search.isEmpty()) null else {
                        { IconButton({ search = "" }) { Icon(Icons.Close, "Clear search", tint = Palette.Muted) } }
                    },
                )
            }
            if (search.isBlank()) {
                item {
                    Row(Modifier.padding(horizontal = side), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        for ((label, value) in listOf("Everything" to null, "Pieces" to false, "Songs" to true)) FilterChip(shown == value, { shown = value }, { Text(label) })
                    }
                }
                if (shown != true) item { Composers(sections.flatMap { it.rows }, side) { search = it } }
                for ((name, songs) in listOf("Continue" to recent, "Favourites" to favourites)) if (shown == null && songs.isNotEmpty()) {
                    item(key = name) { SectionTitle(name, side) }
                    item(key = "$name songs") { Cards(songs, side, onOpen) }
                }
                if (shown == null && yours.isNotEmpty()) {
                    item { SectionTitle("Your music", side) }
                    item { Cards(yours, side, onOpen, onPicture) { deleting = it } }
                }
                for (areSongs in listOf(false, true)) if (shown == null || shown == areSongs) {
                    if (shown == null) item(key = "all $areSongs") { Category(if (areSongs) "Songs" else "Pieces", if (areSongs) "Pop, folk and Christmas" else "Classical music, as the composer wrote it", side) }
                    for ((name, rows) in sections.filter { it.areSongs == areSongs }) {
                        item(key = name) { SectionTitle(name, side) }
                        item(key = "$name songs") { Cards(rows, side, onOpen) }
                    }
                }
            } else {
                val mine = yours.found()
                val found = sections.flatMap { it.rows }.found()
                items(mine, key = { "yours ${it.id}" }) { SongLine(it, side, onOpen, { onPicture(it) }) { deleting = it } }
                items(found, key = { it.id }) { SongLine(it, side, onOpen) }
                if (mine.isEmpty() && found.isEmpty()) item {
                    Column(Modifier.padding(horizontal = side, vertical = 16.dp)) {
                        Text("Not in the app, but you can play it all the same: find a MIDI or MusicXML file of it, then open it here.", color = Palette.Muted)
                        Button({ onFind(search.trim()) }, Modifier.padding(top = 12.dp)) { Text("Find a MIDI file on the web", maxLines = 1) }
                    }
                }
            }
            item {
                Row(Modifier.padding(start = side - 12.dp, top = 12.dp)) {
                    if (onShop != null) TextButton(onShop) { Text("Remove the watermark") }
                    TextButton(onAbout) { Text("About and credits", color = Palette.Muted) }
                }
            }
        }
    }
    deleting?.let { song ->
        AlertDialog(
            onDismissRequest = { deleting = null },
            title = { Text("Remove ${song.title}?") },
            text = { Text("It is removed from ${BuildConfig.APP_NAME}. A file you opened it from stays where it is.") },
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

@Composable
private fun Hero(picture: String?, height: Dp, top: Dp, side: Dp, onOpenFile: () -> Unit, onFreePlay: () -> Unit, onLook: () -> Unit, onConnect: () -> Unit, piano: String?) {
    Box(Modifier.fillMaxWidth().height(height)) {
        val image = picture(picture, 1200)
        if (image != null) Image(image, null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
        Box(
            Modifier.fillMaxSize().background(
                Brush.verticalGradient(0f to Palette.Night.copy(alpha = 0.55f), 0.3f to Color.Transparent, 0.55f to Palette.Night.copy(alpha = 0.35f), 1f to Palette.Night),
            ),
        )
        Row(Modifier.align(Alignment.TopEnd).padding(top = top + 8.dp, end = 12.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            IconButton(onConnect, Modifier.background(Palette.Night.copy(alpha = 0.5f), CircleShape)) {
                Icon(Icons.Plug, if (piano == null) "Connect your piano" else "Connected to $piano", tint = if (piano == null) Palette.Ivory else Palette.Right)
            }
            IconButton(onLook, Modifier.background(Palette.Night.copy(alpha = 0.5f), CircleShape)) { Icon(Icons.Paint, "Hands, picture and music", tint = Palette.Ivory) }
        }
        Column(Modifier.align(Alignment.BottomStart).fillMaxWidth().padding(horizontal = side)) {
            Text(BuildConfig.APP_NAME, style = MaterialTheme.typography.displayMedium, color = Palette.Ivory)
            Text("Himig, mano, kanade. Hands that play a melody.", Modifier.padding(top = 2.dp), style = MaterialTheme.typography.bodyLarge, color = Palette.Ivory.copy(alpha = 0.85f))
            Row(Modifier.fillMaxWidth().padding(top = 18.dp, bottom = 6.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Action("Play the piano", "With both hands", Icons.Keys, Palette.Gold, Palette.Ink, Modifier.weight(1f), onFreePlay)
                Action("Open a file", "MIDI or MusicXML", Icons.Open, Palette.Raised, Palette.Ivory, Modifier.weight(1f), onOpenFile)
            }
        }
    }
}

@Composable
private fun Action(title: String, detail: String, icon: ImageVector, color: Color, text: Color, modifier: Modifier, onClick: () -> Unit) {
    Surface(onClick, modifier.height(104.dp), shape = RoundedCornerShape(20.dp), color = color, contentColor = text) {
        Column(Modifier.padding(horizontal = 12.dp, vertical = 12.dp), verticalArrangement = Arrangement.SpaceBetween) {
            Icon(icon, null, Modifier.size(26.dp))
            Column {
                Text(title, style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(detail, style = MaterialTheme.typography.bodySmall, color = text.copy(alpha = 0.72f), maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
    }
}

/** Round portraits. One tap shows everything by that composer. */
@Composable
private fun Composers(songs: List<SongRow>, side: Dp, onPick: (String) -> Unit) {
    val pictures = LocalPictures.current ?: return
    val shown = remember(songs, pictures) {
        val here = songs.mapNotNull { it.picture }.toSet()
        pictures.all.filter { it.isComposer && it.id in here }
    }
    if (shown.isEmpty()) return
    LazyRow(contentPadding = PaddingValues(horizontal = side, vertical = 8.dp), horizontalArrangement = Arrangement.spacedBy(14.dp)) {
        items(shown, key = { it.id }) { c ->
            Column(
                Modifier.width(72.dp).clip(RoundedCornerShape(12.dp)).clickable(role = Role.Button, onClickLabel = "Show pieces by ${c.name}") { onPick(c.name) },
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Portrait(c.id, c.name, Modifier.size(64.dp).clip(CircleShape).border(1.5.dp, Palette.Gold.copy(alpha = 0.6f), CircleShape))
                Text(
                    c.name, Modifier.padding(top = 6.dp, bottom = 4.dp), style = MaterialTheme.typography.labelMedium, color = Palette.Ivory,
                    maxLines = 1, overflow = TextOverflow.Ellipsis, textAlign = TextAlign.Center,
                )
            }
        }
    }
}

/** A picture, or the first letter of [name] until there is one. */
@Composable
fun Portrait(id: String?, name: String, modifier: Modifier) {
    val image = picture(id, 220)
    Box(modifier.background(Brush.linearGradient(listOf(Palette.Raised, Palette.Panel))), contentAlignment = Alignment.Center) {
        if (image != null) Image(image, null, Modifier.fillMaxSize(), alignment = Alignment.TopCenter, contentScale = ContentScale.Crop)
        else Text(name.take(1), style = MaterialTheme.typography.headlineMedium, color = Palette.Muted)
    }
}

@Composable
private fun Category(title: String, about: String, side: Dp) = Column(Modifier.padding(start = side, end = side, top = 30.dp)) {
    Text(title, style = MaterialTheme.typography.headlineLarge, color = Palette.Gold)
    Text(about, style = MaterialTheme.typography.bodyMedium, color = Palette.Muted)
}

@Composable
private fun SectionTitle(text: String, side: Dp) = Text(
    text, Modifier.padding(start = side, end = side, top = 22.dp, bottom = 10.dp),
    style = MaterialTheme.typography.titleLarge, color = Palette.Ivory,
)

@Composable
private fun Cards(songs: List<SongRow>, side: Dp, onOpen: (String) -> Unit, onPicture: (SongRow) -> Unit = {}, onDelete: ((SongRow) -> Unit)? = null) {
    LazyRow(contentPadding = PaddingValues(horizontal = side), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        items(songs, key = { it.id }) { song ->
            Box(Modifier.width(148.dp).height(190.dp).clip(RoundedCornerShape(18.dp)).clickable(role = Role.Button) { onOpen(song.id) }) {
                Portrait(LocalIcon.current(song), song.title, Modifier.fillMaxSize())
                Box(Modifier.fillMaxSize().background(Brush.verticalGradient(0.25f to Color.Transparent, 0.62f to Palette.Night.copy(alpha = 0.78f), 1f to Palette.Night.copy(alpha = 0.95f))))
                Column(Modifier.align(Alignment.BottomStart).padding(12.dp)) {
                    Text(song.title, style = MaterialTheme.typography.titleSmall, color = Palette.Ivory, maxLines = 3, overflow = TextOverflow.Ellipsis)
                    Text(song.subtitle, Modifier.padding(top = 2.dp), style = MaterialTheme.typography.bodySmall, color = Palette.Ivory.copy(alpha = 0.7f), maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
                if (onDelete != null && song.canDelete) IconButton({ onPicture(song) }, Modifier.align(Alignment.TopStart)) {
                    Icon(Icons.Photo, "Change the picture of ${song.title}", Modifier.background(Palette.Night.copy(alpha = 0.55f), CircleShape).padding(6.dp).size(18.dp), tint = Palette.Ivory)
                }
                if (onDelete != null && song.canDelete) IconButton({ onDelete(song) }, Modifier.align(Alignment.TopEnd)) {
                    Icon(Icons.Delete, "Remove ${song.title}", Modifier.background(Palette.Night.copy(alpha = 0.55f), CircleShape).padding(6.dp).size(18.dp), tint = Palette.Ivory)
                }
            }
        }
    }
}

@Composable
private fun SongLine(song: SongRow, side: Dp, onOpen: (String) -> Unit, onPicture: (() -> Unit)? = null, onDelete: (() -> Unit)? = null) {
    Row(
        Modifier.fillMaxWidth().clickable(role = Role.Button) { onOpen(song.id) }.heightIn(min = 68.dp).padding(start = side, end = side - 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Portrait(LocalIcon.current(song), song.title, Modifier.size(48.dp).clip(RoundedCornerShape(12.dp)))
        Column(Modifier.weight(1f).padding(horizontal = 14.dp, vertical = 10.dp)) {
            Text(song.title, style = MaterialTheme.typography.bodyLarge, color = Palette.Ivory, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(song.subtitle, style = MaterialTheme.typography.bodyMedium, color = Palette.Muted, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        if (onPicture != null) IconButton(onPicture) { Icon(Icons.Photo, "Change the picture of ${song.title}", tint = Palette.Muted) }
        if (onDelete != null) IconButton(onDelete) { Icon(Icons.Delete, "Remove ${song.title}", tint = Palette.Muted) }
        else Icon(Icons.Next, null, Modifier.padding(end = 12.dp), tint = Palette.Muted)
    }
}
