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
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import com.manello.piano.Pictures
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlin.math.roundToInt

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
    // Sheet music would cover the face of a composer, so the stage shows it where the notes fall.
    val isPortrait = LocalPictures.current?.faceIn(id) != null
    val image = if (isPortrait) null else picture(id, 1200)
    Box(modifier.fillMaxSize().background(Palette.Night).clipToBounds()) {
        if (image != null) {
            // Scenes move up, clear of the keys.
            Image(image, null, Modifier.fillMaxSize(), alignment = LOWER, contentScale = ContentScale.Crop, alpha = 0.25f + 0.75f * strength)
            Canvas(Modifier.fillMaxSize()) { drawShade(strength) }
        } else if (!isPortrait) {
            Canvas(Modifier.fillMaxSize()) { drawNight(0.0) }
        }
    }
}

/** Shows composer [id] with the face in view, however flat the space is. Draws nothing for a scene. */
@Composable
fun ComposerBehind(id: String?, strength: Float, modifier: Modifier, melts: Boolean = false) {
    val face = LocalPictures.current?.faceIn(id) ?: return
    val image = picture(id, 1200) ?: return
    // A tiny head between the notes would look odd. The bar at the top shows it then.
    Canvas(modifier.clipToBounds()) { if (size.height >= 90.dp.toPx()) drawComposer(image, face, strength, melts) }
}

/** Dims a scene, most of all where words and keys are. */
private fun DrawScope.drawShade(strength: Float) {
    val shade = 0.72f - 0.68f * strength
    drawRect(
        Brush.verticalGradient(
            0f to Palette.Night.copy(alpha = minOf(1f, shade + 0.25f)), 0.3f to Palette.Night.copy(alpha = shade * 0.75f),
            0.75f to Palette.Night.copy(alpha = shade), 1f to Palette.Night.copy(alpha = minOf(1f, shade + 0.3f)),
        ),
    )
}

/** What [Backdrop] shows, for pictures that are not on the screen. */
internal fun DrawScope.drawBackdrop(image: ImageBitmap?, strength: Float) {
    drawRect(Palette.Night)
    if (image == null) return drawNight(0.0)
    val scale = maxOf(size.width / image.width, size.height / image.height)
    val width = image.width * scale
    val height = image.height * scale
    drawImage(
        image, dstOffset = IntOffset(((size.width - width) / 2).roundToInt(), ((size.height - height) * 0.65f).roundToInt()), dstSize = IntSize(width.roundToInt(), height.roundToInt()),
        alpha = 0.25f + 0.75f * strength, filterQuality = FilterQuality.Medium,
    )
    drawShade(strength)
}

internal fun DrawScope.drawComposer(image: ImageBitmap, face: Pictures.Face, strength: Float, melts: Boolean = false) {
    run {
        val fills = maxOf(size.width / image.width, size.height / image.height)
        val scale = minOf(fills, (if (size.width < size.height * 2.2f) 0.86f else 1.1f) * size.height / (face.size * image.height))
        val width = image.width * scale
        val height = image.height * scale
        val left = if (width >= size.width) (size.width / 2 - face.x * width).coerceIn(size.width - width, 0f) else (size.width - width) / 2
        val top = (size.height * 0.47f - face.y * height).coerceIn(size.height - height, 0f)
        drawImage(
            image, dstOffset = IntOffset(left.roundToInt(), top.roundToInt()), dstSize = IntSize(width.roundToInt(), height.roundToInt()),
            alpha = 0.3f + 0.7f * strength, filterQuality = FilterQuality.Medium,
        )
        val shade = 0.5f - 0.46f * strength
        drawRect(Brush.verticalGradient(0f to Palette.Night.copy(alpha = shade), 0.6f to Palette.Night.copy(alpha = shade), 1f to Palette.Night.copy(alpha = shade + 0.35f)))
        if (melts) drawRect(Brush.verticalGradient(listOf(Palette.Night, Color.Transparent), 0f, size.height * 0.3f), Offset(0f, -1f), Size(size.width, size.height * 0.3f + 1))
        // A narrow picture melts into the dark on both sides.
        if (width < size.width) {
            val melt = width * 0.22f
            drawRect(Brush.horizontalGradient(listOf(Palette.Night, Color.Transparent), left - 1, left + melt), Offset(left - 1, 0f), Size(melt + 1, size.height))
            drawRect(Brush.horizontalGradient(listOf(Color.Transparent, Palette.Night), left + width - melt, left + width + 1), Offset(left + width - melt, 0f), Size(melt + 1, size.height))
        }
    }
}

internal fun Pictures.faceIn(id: String?) = all.firstOrNull { it.id == id }?.face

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
