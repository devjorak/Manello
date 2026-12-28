package com.manello.piano.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableDoubleStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import com.manello.piano.Loudness
import kotlinx.coroutines.delay

/** A song that can be cut to the part somebody likes. Times are in seconds. */
interface Trimmer {
    val length: Double
    val part: ClosedFloatingPointRange<Double>?

    /** Loudness from start to end, or null while it is measured. */
    val shape: FloatArray?
    val position: Double
    val isSounding: Boolean
    fun changePart(value: ClosedFloatingPointRange<Double>?)
    fun seek(second: Double)
}

/** The shortest part that still makes sense. */
private const val SHORTEST = 2.0

/** "1:07.3", because a cut has to be exact. */
private fun fine(second: Double): String {
    val tenths = Math.round(second * 10)
    return "${tenths / 600}:${(tenths / 10 % 60).toString().padStart(2, '0')}.${tenths % 10}"
}

/** The song as a picture, with a handle at both ends of the part that plays. */
@Composable
fun TrimCard(song: Trimmer, onTrimming: (Boolean) -> Unit) {
    val length = song.length
    var position by remember { mutableDoubleStateOf(0.0) }
    var sounds by remember { mutableStateOf(song.isSounding) }
    LaunchedEffect(song) {
        while (true) {
            position = song.position
            sounds = song.isSounding
            delay(60)
        }
    }
    DisposableEffect(song) { onDispose { onTrimming(false) } }

    Column(Modifier.padding(horizontal = 20.dp, vertical = 8.dp).fillMaxWidth().clip(RoundedCornerShape(20.dp)).background(Palette.Night).padding(vertical = 12.dp)) {
        Row(Modifier.padding(start = 16.dp, end = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text("Which part should play?", style = MaterialTheme.typography.titleMedium, color = Palette.Ivory)
                Text(
                    if (length <= 0) "Reading the song" else song.part?.let { "${Math.round(it.endInclusive - it.start)} seconds, again and again" } ?: "The whole song. Pull the ends to cut it.",
                    style = MaterialTheme.typography.bodySmall, color = Palette.Muted,
                )
            }
            if (!sounds) IconButton({ onTrimming(true) }, Modifier.background(Palette.Gold, CircleShape)) { Icon(Icons.Play, "Listen", tint = Palette.Ink) }
        }
        if (length <= SHORTEST) return@Column

        // While a finger moves an end, only the picture follows. The song changes when it lets go.
        var draft by remember(song.part, length) { mutableStateOf(song.part ?: 0.0..length) }
        Outline(song.shape, length, draft, position, { draft = it }, {
            onTrimming(true)
            song.changePart(if (draft.start < 0.05 && draft.endInclusive > length - 0.05) null else draft)
        }, {
            onTrimming(true)
            song.seek(it)
        })
        fun move(from: Double, to: Double) {
            onTrimming(true)
            val start = from.coerceIn(0.0, length - SHORTEST)
            song.changePart(start..to.coerceIn(start + SHORTEST, length))
        }
        Row(Modifier.fillMaxWidth().padding(horizontal = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            Nudge("start", draft.start) { move(minOf(draft.start + it, draft.endInclusive - SHORTEST), draft.endInclusive) }
            Spacer(Modifier.weight(1f))
            Nudge("end", draft.endInclusive) { move(draft.start, draft.endInclusive + it) }
        }
        Row(Modifier.horizontalScroll(rememberScrollState()).padding(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            FilterChip(false, { move(position, if (draft.endInclusive - position < SHORTEST) length else draft.endInclusive) }, { Text("Start here") })
            FilterChip(false, { move(if (position - draft.start < SHORTEST) 0.0 else draft.start, position) }, { Text("End here") })
            val shape = song.shape
            if (shape != null && length > BEST * 1.5) FilterChip(false, {
                val from = Loudness.best(shape, length, BEST) * length
                move(from, from + BEST)
            }, { Text("Find the best part") })
            if (song.part != null) FilterChip(false, { song.changePart(null) }, { Text("Whole song") })
        }
    }
}

/** Seconds that the app picks by itself. */
private const val BEST = 30.0

/** One end of the part, with buttons that move it by a tenth of a second. */
@Composable
private fun Nudge(name: String, at: Double, onMove: (Double) -> Unit) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        IconButton({ onMove(-0.1) }) { Icon(Icons.Previous, "Move the $name back a little", tint = Palette.Muted) }
        Text(fine(at), style = MaterialTheme.typography.titleSmall.copy(fontFeatureSettings = "tnum"), color = Palette.Gold)
        IconButton({ onMove(0.1) }) { Icon(Icons.Next, "Move the $name on a little", tint = Palette.Muted) }
    }
}

@Composable
private fun Outline(
    shape: FloatArray?, length: Double, part: ClosedFloatingPointRange<Double>, position: Double,
    onMove: (ClosedFloatingPointRange<Double>) -> Unit, onDone: () -> Unit, onSeek: (Double) -> Unit,
) {
    val now by rememberUpdatedState(part)
    val move by rememberUpdatedState(onMove)
    val done by rememberUpdatedState(onDone)
    val seek by rememberUpdatedState(onSeek)
    Canvas(
        Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 10.dp).height(84.dp).testTag("trim").pointerInput(length) {
            awaitEachGesture {
                val down = awaitFirstDown()
                val edge = EDGE.dp.toPx()
                val wide = size.width - 2 * edge
                fun x(second: Double) = (edge + second / length * wide).toFloat()
                fun second(x: Float) = ((x - edge) / wide * length).coerceIn(0.0, length)
                val toStart = Math.abs(down.position.x - x(now.start))
                val toEnd = Math.abs(down.position.x - x(now.endInclusive))
                val isStart = toStart < toEnd || toStart == toEnd && down.position.x < x(now.start)
                // Anywhere else a touch listens from there.
                val grabbed = minOf(toStart, toEnd) < 28.dp.toPx()
                val off = if (isStart) down.position.x - x(now.start) else down.position.x - x(now.endInclusive)
                down.consume()
                var last = down.position.x
                while (true) {
                    val change = awaitPointerEvent().changes.firstOrNull { it.id == down.id } ?: break
                    last = change.position.x
                    change.consume()
                    if (grabbed) {
                        val at = second(last - off)
                        move(if (isStart) minOf(at, now.endInclusive - SHORTEST).coerceAtLeast(0.0)..now.endInclusive else now.start..maxOf(at, now.start + SHORTEST).coerceAtMost(length))
                    }
                    if (!change.pressed) break
                }
                if (grabbed) done() else seek(second(last))
            }
        },
    ) {
        val edge = EDGE.dp.toPx()
        val wide = size.width - 2 * edge
        fun x(second: Double) = (edge + second / length * wide).toFloat()
        val from = x(part.start)
        val to = x(part.endInclusive)
        drawRoundRect(Palette.Raised, Offset(from, 0f), Size(to - from, size.height), CornerRadius(6.dp.toPx()))
        val bars = shape ?: FloatArray(80) { 0.12f }
        val step = wide / bars.size
        for ((i, v) in bars.withIndex()) {
            val left = edge + i * step
            val tall = maxOf(3.dp.toPx(), v * size.height * 0.82f)
            val inside = left + step / 2 in from..to
            drawRoundRect(
                if (inside) Palette.Gold else Palette.Muted.copy(alpha = 0.35f), Offset(left + step * 0.15f, (size.height - tall) / 2), Size(step * 0.7f, tall), CornerRadius(step * 0.35f),
            )
        }
        if (position > 0) drawLine(Color.White, Offset(x(position.coerceAtMost(length)), 0f), Offset(x(position.coerceAtMost(length)), size.height), 2.dp.toPx())
        for ((at, side) in listOf(from to -1f, to to 1f)) {
            val w = 12.dp.toPx()
            val left = if (side < 0) at - w else at
            drawRoundRect(Palette.Ivory, Offset(left, 0f), Size(w, size.height), CornerRadius(5.dp.toPx()))
            drawLine(Palette.Night, Offset(left + w / 2, size.height * 0.36f), Offset(left + w / 2, size.height * 0.64f), 2.dp.toPx())
        }
    }
}

/** Room for the handles beside the song. */
private const val EDGE = 12
