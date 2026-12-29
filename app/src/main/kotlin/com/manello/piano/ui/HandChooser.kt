package com.manello.piano.ui

import androidx.compose.animation.core.withInfiniteAnimationFrameNanos
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableDoubleStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import com.manello.core.Analyzer
import com.manello.core.Demos
import com.manello.core.Finish
import com.manello.core.HandLook
import com.manello.core.HandSize
import com.manello.core.HandStyle
import com.manello.core.Keyboard
import com.manello.core.Tint
import com.manello.piano.R
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** The chosen hands and notes at play, on a small piano. */
@Composable
internal fun StagePreview(hands: HandLook, stage: StageLook, modifier: Modifier) {
    val scene by produceState<StageScene?>(null) {
        value = withContext(Dispatchers.Default) {
            val song = Demos.all.first { it.id == "ode" }.song()
            StageScene(Analyzer.analyze(song, HandSize.MEDIUM).fingering.notes, song.duration)
        }
    }
    var time by remember { mutableDoubleStateOf(0.0) }
    val shown = scene
    LaunchedEffect(shown) {
        if (shown == null) return@LaunchedEffect
        val start = withInfiniteAnimationFrameNanos { it }
        while (true) withInfiniteAnimationFrameNanos { time = (it - start) / 1e9 % 15.0 }
    }
    Box(modifier.background(Palette.Night)) {
        if (shown != null) CompositionLocalProvider(LocalHandLook provides hands, LocalStageLook provides stage, LocalWatermark provides false) {
            Stage(shown, { time }, {}, {}, {}, Modifier.fillMaxSize(), window = { Keyboard.x(45) - 12 to 17 * Keyboard.WHITE_WIDTH }, hasBigKeys = true)
        }
    }
}

/** Everything about the hands: which ones, their colours, and how they shine. */
@Composable
internal fun HandChoices(look: HandLook, onChange: (HandLook) -> Unit) = Column {
    // Opens with the chosen hand in view.
    LazyRow(Modifier.testTag("hand styles"), rememberLazyListState(maxOf(0, look.style.ordinal - 1)), contentPadding = PaddingValues(horizontal = 20.dp, vertical = 10.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        items(HandStyle.entries, key = { it.name }) { style -> StyleTile(style, look.style == style) { if (look.style != style) onChange(look.with(style)) } }
    }
    val natural = look.finish != Finish.GALAXY && look.finish != Finish.RAINBOW
    if (natural) Swatches(colourName(look.style), look.style.colours, look.colour) { onChange(look.copy(colour = it)) }
    if (natural && look.style.extras.isNotEmpty()) Swatches(look.style.extraName, look.style.extras, look.extra) { onChange(look.copy(extra = it)) }
    Label("Finish")
    LazyRow(Modifier.testTag("finishes"), rememberLazyListState(maxOf(0, look.finish.ordinal - 1)), contentPadding = PaddingValues(horizontal = 20.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        items(Finish.entries, key = { it.name }) { f -> FilterChip(look.finish == f, { onChange(look.copy(finish = f)) }, { Text(f.title) }) }
    }
}

private fun colourName(style: HandStyle) = when (style) {
    HandStyle.SLIM, HandStyle.STRONG, HandStyle.GLAM, HandStyle.GHOUL, HandStyle.ANIME -> "Skin"
    HandStyle.CARTOON -> "Glove"
    HandStyle.CAT -> "Fur"
    HandStyle.ROBOT -> "Metal"
    HandStyle.SKELETON -> "Bones"
}

@Composable
internal fun Label(text: String) = Text(text, Modifier.padding(start = 20.dp, top = 12.dp, bottom = 4.dp), style = MaterialTheme.typography.titleMedium, color = Palette.Ivory)

@Composable
private fun StyleTile(style: HandStyle, chosen: Boolean, onClick: () -> Unit) {
    val shape = RoundedCornerShape(16.dp)
    val picture = when (style) {
        HandStyle.SLIM -> R.drawable.hand_slim
        HandStyle.STRONG -> R.drawable.hand_strong
        HandStyle.GLAM -> R.drawable.hand_glam
        HandStyle.GHOUL -> R.drawable.hand_ghoul
        HandStyle.ANIME -> R.drawable.hand_anime
        HandStyle.CARTOON -> R.drawable.hand_cartoon
        HandStyle.CAT -> R.drawable.hand_cat
        HandStyle.ROBOT -> R.drawable.hand_robot
        HandStyle.SKELETON -> R.drawable.hand_skeleton
    }
    Column(Modifier.width(80.dp).clip(shape).selectable(chosen, role = Role.RadioButton, onClick = onClick), horizontalAlignment = Alignment.CenterHorizontally) {
        Box(
            Modifier.size(80.dp, 112.dp).clip(shape).background(Brush.verticalGradient(listOf(Color(0xFF343A52), Color(0xFF1C1F2C))))
                .border(if (chosen) 3.dp else 1.dp, if (chosen) Palette.Gold else Palette.Line, shape),
        ) { Image(painterResource(picture), null, Modifier.fillMaxSize().padding(top = 8.dp), contentScale = ContentScale.Fit, alignment = Alignment.BottomCenter) }
        Text(style.title, Modifier.padding(vertical = 6.dp), style = MaterialTheme.typography.labelMedium, color = if (chosen) Palette.Gold else Palette.Ivory, maxLines = 1)
    }
}

@Composable
private fun Swatches(title: String, colours: List<Tint>, chosen: Int, onPick: (Int) -> Unit) {
    Label(title)
    LazyRow(Modifier.fillMaxWidth().testTag(title), contentPadding = PaddingValues(horizontal = 14.dp)) {
        itemsIndexed(colours, key = { _, c -> c.name }) { i, c ->
            Box(Modifier.size(48.dp).clip(CircleShape).selectable(i == chosen, role = Role.RadioButton) { onPick(i) }.describe(c.name), contentAlignment = Alignment.Center) {
                val fill = Brush.linearGradient(0.55f to Color(0xFF000000 or c.lit.toLong()), 1f to Color(0xFF000000 or c.shaded.toLong()))
                Box(Modifier.size(38.dp).border(if (i == chosen) 3.dp else 1.dp, if (i == chosen) Palette.Gold else Palette.Line, CircleShape).padding(if (i == chosen) 5.dp else 1.dp).background(fill, CircleShape))
            }
        }
    }
}
