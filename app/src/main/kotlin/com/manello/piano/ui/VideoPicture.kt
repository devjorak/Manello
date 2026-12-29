package com.manello.piano.ui

import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Paint
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import android.content.Context
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Canvas
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.CanvasDrawScope
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.drawscope.inset
import androidx.compose.ui.text.TextMeasurer
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.font.createFontFamilyResolver
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.manello.piano.BuildConfig
import com.manello.core.HandLook
import com.manello.core.HandPose
import com.manello.core.Keyboard
import com.manello.core.NoteLabels
import com.manello.piano.Pictures

/** The sizes that the big sites want. */
enum class VideoShape(val title: String, val detail: String, val width: Int, val height: Int, internal val across: Double, internal val whites: Int) {
    TALL("TikTok, Shorts, Reels", "9:16, fills a phone", 1080, 1920, 411.0, 14),
    WIDE("YouTube", "16:9, on its side", 1920, 1080, 760.0, 26),
    POST("Instagram post", "4:5", 1080, 1350, 411.0, 16),
    SQUARE("Square", "1:1, fits anywhere", 1080, 1080, 411.0, 17),
}

/** What a video shows and how long it is. */
data class VideoPlan(
    val shape: VideoShape = VideoShape.TALL,
    /** Seconds of the song. */
    val from: Double = 0.0,
    val to: Double = 0.0,
    val hasHands: Boolean = true,
    val hasSheet: Boolean = false,
    val hasTitle: Boolean = true,
    /** The composer or the name of the file, below the title. */
    val hasAbout: Boolean = true,
    val hasName: Boolean = true,
    /** Sixty pictures a second instead of thirty. */
    val isSmooth: Boolean = true,
)

/** Draws the pictures of a video, all but the hands, which the graphics chip adds. */
class VideoPicture(
    context: Context, private val plan: VideoPlan, private val song: LoadedSong, private val look: HandLook, private val labels: NoteLabels, private val stage: StageLook,
    pictures: Pictures?, private val picture: String?, private val strength: Float, musicFont: FontFamily,
    val width: Int = plan.shape.width, val height: Int = plan.shape.height,
) {
    private val shape = plan.shape
    private val density = Density((width / shape.across).toFloat())
    private val measurer = TextMeasurer(createFontFamilyResolver(context), density, LayoutDirection.Ltr, 256)
    private val sheet = if (plan.hasSheet) SheetStrip(if (stage.hasFingers) song.score else song.plain, song.analysis.fingering.notes, song.analysis.song.tempo, measurer, musicFont, stage) else null
    private val face = pictures?.faceIn(picture)
    private val image = picture?.let { pictures?.load(it, 1200) }?.asImageBitmap()

    private val w = width.toFloat()
    private val h = height.toFloat()

    /** An upright video has a quiet band on top. On the others the title goes away after a while. */
    private val hasBand = plan.hasTitle && shape == VideoShape.TALL
    private val titleEnd = if (hasBand) h * 0.145f else 0f
    private val sheetHeight = if (sheet == null) 0f else h * if (shape == VideoShape.WIDE) 0.26f else 0.175f
    private val fallTop = (if (hasBand) titleEnd else 0f) + sheetHeight

    private val minWidth = shape.whites * Keyboard.WHITE_WIDTH

    /** The most keys the video ever shows. They decide how big keys and hands are, so that no room stays empty. */
    private val widest = generateSequence(plan.from) { it + 0.5 }.takeWhile { it <= maxOf(plan.to, plan.from + 8) }.maxOf { song.scene.camera.viewAt(it, minWidth).second }
    private val isWide = shape == VideoShape.WIDE
    private val keyHeight = minOf(w / widest.toFloat() * KEY_LENGTH.toFloat() * 1.12f, h * if (isWide) 0.31f else 0.29f)
    private val handRoom = if (plan.hasHands) keyHeight * (if (isWide) 0.72f else 0.95f) else h * 0.02f

    /** The buttons and words of the sites cover the lowest part of an upright video. */
    private val margin = if (shape == VideoShape.TALL) h * 0.075f else 0f

    /** Where the keys begin. */
    val keyTop = Math.round(h - margin - handRoom - keyHeight)

    /** The hands are drawn from here to the bottom. One that passes over the other rises above the keys. */
    val handTop = maxOf(0, keyTop - Math.round(keyHeight * HAND_REACH))

    private fun view(time: Double) = song.scene.camera.viewAt(time, minWidth)
    private fun front(view: Pair<Double, Double>) = minOf(keyHeight, (w / view.second * KEY_LENGTH).toFloat())
    private fun poses(time: Double): List<HandPose> = if (plan.hasHands) song.scene.hands(time) else emptyList()

    /** The hands for the space below [handTop], or null without hands. */
    fun hands(time: Double): HandsFrame? {
        if (!plan.hasHands) return null
        val v = view(time)
        val front = front(v)
        return HandsFrame(look, v.first.toFloat(), (w / v.second).toFloat(), front / KEY_LENGTH.toFloat(), front + (keyTop - handTop), poses(time).map { shape(it, stage.colours, time) })
    }

    private val scope = CanvasDrawScope()

    private fun into(target: ImageBitmap, clear: Boolean, block: DrawScope.() -> Unit) = scope.draw(density, LayoutDirection.Ltr, Canvas(target), Size(target.width.toFloat(), target.height.toFloat())) {
        if (clear) drawRect(Color.Transparent, blendMode = androidx.compose.ui.graphics.BlendMode.Src)
        block()
    }

    /** What never changes. */
    private val still = ImageBitmap(width, height).also { target ->
        into(target, false) {
            drawBackdrop(image.takeIf { face == null }, strength)
            // The sheet has no ground of its own then, and lies on the picture like the notes.
            val mixes = sheet != null && stage.sheet == SheetStyle.LIGHT
            if (image != null && face != null) band(if (mixes) fallTop - sheetHeight else fallTop, keyTop.toFloat()) { drawComposer(image, face, strength, mixes) }
        }
    }

    private inline fun DrawScope.band(top: Float, bottom: Float, crossinline block: DrawScope.() -> Unit) =
        inset(0f, top, 0f, size.height - bottom) { clipRect { block() } }

    /** The picture at [time] in the song, [since] seconds after the video began. */
    fun draw(target: ImageBitmap, time: Double, since: Double) = into(target, false) { paint(time, since) }

    fun DrawScope.paint(time: Double, since: Double) {
        drawImage(still)
        val v = view(time)
        val ahead = ((keyTop - fallTop) / density / 145.0).coerceIn(1.3, 2.8)
        band(fallTop, keyTop.toFloat()) {
            drawStars(time, 0.8f)
            drawLanes(v)
            if (plan.hasName && BuildConfig.TESTER) drawBigWatermark(measurer)
            drawKeyName(song.scene.keyAt(time), measurer)
            drawMist(song.scene, emptyList(), time, v, stage)
            drawFalling(song.scene, time, ahead, v, measurer, labels, stage)
            drawStrikes(song.scene, emptyList(), time, v, stage)
            if (plan.hasName && !BuildConfig.TESTER) drawWatermark(measurer, Offset(size.width - 16.dp.toPx(), size.height - 44.dp.toPx()), size = 20f)
        }
        if (sheet != null && stage.sheet == SheetStyle.LIGHT) band(fallTop - sheetHeight * PEEK, fallTop) {
            drawIntoCanvas { it.saveLayer(Rect(Offset.Zero, size), Paint()) }
            drawPeek(keyTop - fallTop, ahead) { drawFalling(song.scene, time, it, v, measurer, labels, stage) }
            drawIntoCanvas { it.restore() }
        }
        if (sheet != null) inset(0f, fallTop - sheetHeight, 0f, size.height - fallTop) { with(sheet) { draw(time) } }
        band(keyTop.toFloat(), size.height) {
            drawKeyboard(song.scene, time, v, front(v), emptyMap(), emptyMap(), emptySet(), if (plan.hasHands) poses(time) else null, measurer, labels, emptyList(), stage)
        }
        if (plan.hasTitle) {
            val shown = if (hasBand) 1f else (1 - (since.toFloat() - 3.5f) / 0.8f).coerceIn(0f, 1f)
            if (shown > 0) title(shown)
        }
    }

    private fun DrawScope.title(shown: Float) {
        val room = Constraints(maxWidth = (size.width * 0.86f).toInt())
        val big = if (shape == VideoShape.WIDE) 30.sp else 26.sp
        val name = measurer.measure(song.title, TextStyle(fontFamily = FontFamily.Serif, fontWeight = FontWeight.Bold, fontSize = big, color = Palette.Ivory.copy(alpha = shown), textAlign = TextAlign.Center), maxLines = 2, overflow = TextOverflow.Ellipsis, constraints = room)
        val about = measurer.measure(song.about, TextStyle(fontSize = 15.sp, color = Palette.Gold.copy(alpha = shown), textAlign = TextAlign.Center), maxLines = 1, overflow = TextOverflow.Ellipsis, constraints = room)
        val hasAbout = plan.hasAbout && song.about.isNotEmpty()
        val gap = 4.dp.toPx()
        val all = name.size.height + if (hasAbout) gap + about.size.height else 0f
        // Clear of the sheet music, and of what the sites write at the very top.
        val top = if (hasBand) maxOf(h * 0.035f, (titleEnd - all) / 2 + h * 0.012f) else fallTop + 22.dp.toPx()
        if (!hasBand) drawRect(Brush.verticalGradient(listOf(Palette.Night.copy(alpha = 0.94f * shown), Palette.Night.copy(alpha = 0.85f * shown), Color.Transparent), fallTop, top + all + 40.dp.toPx()), Offset(0f, fallTop), Size(size.width, top + all + 40.dp.toPx() - fallTop))
        drawText(name, topLeft = Offset((size.width - name.size.width) / 2, top))
        if (hasAbout) drawText(about, topLeft = Offset((size.width - about.size.width) / 2, top + name.size.height + gap))
    }

    /** The finger numbers that lie on top of the hands. [target] covers the space below [keyTop]. */
    fun drawNumbers(target: ImageBitmap, time: Double) = into(target, true) { paintNumbers(time) }

    fun DrawScope.paintNumbers(time: Double) {
        if (!plan.hasHands || !labels.fingers) return
        val v = view(time)
        drawFingerNumbers(poses(time), v, front(v), measurer, stage.colours, time)
    }
}
