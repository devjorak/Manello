package com.manello.piano.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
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
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.manello.core.Pedal
import com.manello.core.pitchName
import com.manello.piano.BuildConfig

/** A piano that was found over Bluetooth. */
class NearPiano(val address: String, val name: String, val state: State) {
    enum class State { NEAR, CONNECTING, CONNECTED, FAILED }
}

/** How a connected piano and the app share the work. */
data class PianoLink(
    /** The app sounds when the piano is played. */
    val isHeard: Boolean = true,
    /** The piano plays the pieces instead of the phone. */
    val plays: Boolean = false,
    /** Some pedals say "down" when they are up. */
    val isPedalTurned: Boolean = false,
)

/** Everything about connecting a piano. */
interface Connection {
    val piano: String?

    /** Whether the connected piano can play by itself. */
    val canPlay: Boolean
    val link: PianoLink
    fun changeLink(value: PianoLink)

    /** How far each pedal is down, and the last key, to see that they arrive. */
    val pedals: Map<Pedal, Float>
    val lastKey: Int?

    val hasBluetooth: Boolean
    val isSearching: Boolean
    val near: List<NearPiano>

    /** Asks for what it needs first. */
    fun search()
    fun connect(piano: NearPiano)
    fun disconnect(piano: NearPiano)
}

@Composable
fun ConnectPanel(connection: Connection, onClose: () -> Unit) {
    BackHandler(onBack = onClose)
    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.BottomCenter) {
        Box(Modifier.fillMaxSize().background(Color.Black.copy(alpha = 0.55f)).clickable(onClickLabel = "Close", onClick = onClose))
        Surface(Modifier.widthIn(max = 640.dp).fillMaxWidth().fillMaxHeight(0.88f), color = Palette.Panel, shape = RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp)) {
            Column {
                PanelTitle("Connect your piano", onClose)
                LazyColumn(Modifier.testTag("connect"), contentPadding = PaddingValues(bottom = 20.dp)) {
                    item { if (connection.piano != null) Connected(connection) else ByCable() }
                    if (connection.hasBluetooth) {
                        item { Bluetooth(connection) }
                        items(connection.near, key = { it.address }) { Near(it, connection) }
                    }
                    item {
                        HorizontalDivider(Modifier.padding(horizontal = 20.dp, vertical = 12.dp), color = Palette.Line)
                        val link = connection.link
                        SwitchLine("Hear the app when I play", "Turn this off if your piano makes the sound itself", link.isHeard) { connection.changeLink(link.copy(isHeard = it)) }
                        SwitchLine(
                            "Let my piano play the pieces", if (connection.piano != null && !connection.canPlay) "This piano can't be played from outside" else "They sound from the piano and not from the phone",
                            link.plays,
                        ) { connection.changeLink(link.copy(plays = it)) }
                        SwitchLine("My pedal works the wrong way round", "For pedals that hold the sound until you press them", link.isPedalTurned) { connection.changeLink(link.copy(isPedalTurned = it)) }
                    }
                }
            }
        }
    }
}

@Composable
private fun Connected(connection: Connection) = Surface(Modifier.padding(horizontal = 20.dp, vertical = 6.dp).fillMaxWidth(), color = Palette.Raised, shape = RoundedCornerShape(18.dp)) {
    Column(Modifier.padding(16.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.size(10.dp).background(Palette.Right, CircleShape))
            Text(connection.piano.orEmpty(), Modifier.weight(1f).padding(start = 10.dp), style = MaterialTheme.typography.titleMedium, color = Palette.Ivory, maxLines = 1, overflow = TextOverflow.Ellipsis)
            connection.lastKey?.let { Text(pitchName(it), style = MaterialTheme.typography.titleMedium, color = Palette.Gold) }
        }
        Text("Press a key and each pedal to see that they arrive.", Modifier.padding(top = 6.dp, bottom = 12.dp), style = MaterialTheme.typography.bodyMedium, color = Palette.Muted)
        // As they lie under a piano, from left to right.
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            for ((pedal, name) in listOf(Pedal.SOFT to "Soft", Pedal.SOSTENUTO to "Middle", Pedal.SUSTAIN to "Sustain")) {
                val depth = connection.pedals[pedal] ?: 0f
                Column(Modifier.weight(1f), horizontalAlignment = Alignment.CenterHorizontally) {
                    Box(Modifier.fillMaxWidth().height(40.dp)) {
                        Box(Modifier.align(Alignment.BottomCenter).fillMaxWidth().height(40.dp - 12.dp * depth).background(lerp(Palette.Line, Palette.Gold, depth), RoundedCornerShape(topStart = 8.dp, topEnd = 8.dp, bottomStart = 16.dp, bottomEnd = 16.dp)))
                    }
                    Text(name, Modifier.padding(top = 6.dp), style = MaterialTheme.typography.labelMedium, color = if (depth > 0) Palette.Gold else Palette.Muted)
                }
            }
        }
    }
}

@Composable
private fun ByCable() = Column(Modifier.padding(horizontal = 20.dp, vertical = 6.dp)) {
    Text("With a cable", style = MaterialTheme.typography.titleMedium, color = Palette.Ivory)
    Text(
        "Plug the USB cable of your piano into this phone. Pianos with a square USB port need a small USB-C adapter. ${BuildConfig.APP_NAME} finds it by itself.",
        Modifier.padding(top = 4.dp), style = MaterialTheme.typography.bodyMedium, color = Palette.Muted,
    )
}

@Composable
private fun Bluetooth(connection: Connection) = Column(Modifier.padding(horizontal = 20.dp, vertical = 12.dp)) {
    Text("With Bluetooth", style = MaterialTheme.typography.titleMedium, color = Palette.Ivory)
    Text(
        "Switch on Bluetooth MIDI on your piano, then look for it here and not in the settings of the phone.",
        Modifier.padding(top = 4.dp, bottom = 10.dp), style = MaterialTheme.typography.bodyMedium, color = Palette.Muted,
    )
    Button(connection::search, enabled = !connection.isSearching) {
        if (connection.isSearching) {
            CircularProgressIndicator(Modifier.size(18.dp), color = Palette.Muted, strokeWidth = 2.dp)
            Spacer(Modifier.width(10.dp))
            Text("Looking for pianos")
        } else Text(if (connection.near.isEmpty()) "Find my piano" else "Look again")
    }
}

@Composable
private fun Near(piano: NearPiano, connection: Connection) {
    val (does, detail) = when (piano.state) {
        NearPiano.State.NEAR -> "Connect" to null
        NearPiano.State.CONNECTING -> null to "Connecting"
        NearPiano.State.CONNECTED -> "Disconnect" to "Connected"
        NearPiano.State.FAILED -> "Try again" to "It did not answer. Switch the piano off and on, and make sure that no other app uses it."
    }
    Row(
        Modifier.fillMaxWidth().clickable(does != null, onClickLabel = does, role = Role.Button) { if (piano.state == NearPiano.State.CONNECTED) connection.disconnect(piano) else connection.connect(piano) }
            .heightIn(min = 60.dp).padding(horizontal = 20.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(Icons.Keys, null, Modifier.size(24.dp), tint = if (piano.state == NearPiano.State.CONNECTED) Palette.Gold else Palette.Muted)
        Column(Modifier.weight(1f).padding(horizontal = 16.dp, vertical = 8.dp)) {
            Text(piano.name, style = MaterialTheme.typography.bodyLarge, color = Palette.Ivory, maxLines = 1, overflow = TextOverflow.Ellipsis)
            if (detail != null) Text(detail, style = MaterialTheme.typography.bodySmall, color = Palette.Muted)
        }
        if (does != null) Text(does, style = MaterialTheme.typography.labelLarge, color = Palette.Gold) else CircularProgressIndicator(Modifier.size(20.dp), color = Palette.Gold, strokeWidth = 2.dp)
    }
}
