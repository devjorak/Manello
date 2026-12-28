package com.manello.piano.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.BiasAlignment
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.unit.dp
import com.manello.piano.Pictures
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** Where screens get their pictures. Without one they stay plain, as in a preview. */
val LocalPictures = staticCompositionLocalOf<Pictures?> { null }

/** The picture named [id], as soon as it is read. */
@Composable
fun picture(id: String?, size: Int): ImageBitmap? {
    val pictures = LocalPictures.current
    if (id == null || pictures == null) return null
    val found by produceState(pictures.cached(id, size)?.asImageBitmap(), id, pictures) {
        value = withContext(Dispatchers.IO) { pictures.load(id, size) }?.asImageBitmap()
    }
    return found
}

/** Fills the space with picture [id]. [strength] says how clearly it shows, so that notes stay easy to read. */
@Composable
fun Backdrop(id: String?, strength: Float, modifier: Modifier = Modifier) {
    val image = picture(id, 1200)
    val isPortrait = LocalPictures.current?.all?.firstOrNull { it.id == id }?.isComposer != false
    Box(modifier.fillMaxSize().background(Palette.Night).clipToBounds()) {
        if (image != null) {
            // Faces are in the upper half of a portrait. Scenes move up, clear of the keys.
            Image(image, null, Modifier.fillMaxSize(), alignment = if (isPortrait) UPPER else LOWER, contentScale = ContentScale.Crop, alpha = 0.25f + 0.75f * strength)
            Canvas(Modifier.fillMaxSize()) {
                val shade = 0.72f - 0.68f * strength
                drawRect(
                    Brush.verticalGradient(
                        0f to Palette.Night.copy(alpha = minOf(1f, shade + 0.25f)), 0.3f to Palette.Night.copy(alpha = shade * 0.75f),
                        0.75f to Palette.Night.copy(alpha = shade), 1f to Palette.Night.copy(alpha = minOf(1f, shade + 0.3f)),
                    ),
                )
            }
        } else {
            Canvas(Modifier.fillMaxSize()) { drawNight(0.0) }
        }
    }
}

private val UPPER: Alignment = BiasAlignment(0f, -0.45f)
private val LOWER: Alignment = BiasAlignment(0f, 0.3f)

/** Any number between 0 and 1 that is always the same for the same input. */
internal fun chance(a: Int, b: Int): Float {
    var h = a * 374_761_393 + b * 668_265_263
    h = (h xor (h ushr 13)) * 1_274_126_177
    return ((h xor (h ushr 16)) and 0xFFFF) / 65535f
}

private fun DrawScope.drawNight(time: Double) {
    drawRect(Brush.verticalGradient(listOf(Color(0xFF090B16), Color(0xFF141729))))
    drawStars(time, 1f)
}

/** Stars, or dust in the light of a lamp, that drift slowly with the music. */
internal fun DrawScope.drawStars(time: Double, bright: Float) {
    for (i in 0 until 70) {
        val depth = 0.3f + 0.7f * chance(i, 3)
        val y = (chance(i, 2) + time.toFloat() * 0.006f * depth) % 1f
        val twinkle = 0.55f + 0.45f * Math.sin(time * (0.6 + chance(i, 4)) + i).toFloat()
        drawCircle(Color.White.copy(alpha = 0.45f * depth * twinkle * bright), 1.1.dp.toPx() * depth, Offset(chance(i, 1) * size.width, y * size.height))
    }
}
