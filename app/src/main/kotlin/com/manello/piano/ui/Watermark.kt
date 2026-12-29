package com.manello.piano.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.TextMeasurer
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.manello.piano.BuildConfig

/** Whether pieces show the name of the app, so that it is seen in recordings of the screen. */
val LocalWatermark = staticCompositionLocalOf { false }

/** The watermark can be paid away. */
interface Shop {
    /** Nothing covers the picture any more. */
    val isClean: Boolean

    /** What it costs, in the money of the user, or null while Google Play has not said so. */
    val price: String?

    /** This build only pretends to sell. */
    val isTrial: Boolean
    fun restore()
}

/** A few keys and the name of the app. The [corner] is its lower right one. */
internal fun DrawScope.drawWatermark(text: TextMeasurer, corner: Offset, color: Color = Palette.Ivory, size: Float = 17f) {
    val laid = text.measure(BuildConfig.APP_NAME, TextStyle(fontFamily = FontFamily.Serif, fontWeight = FontWeight.Bold, fontSize = size.sp, color = color.copy(alpha = 0.62f)))
    val tall = (size * 0.95f).dp.toPx()
    val key = tall * 0.3f
    val left = corner.x - laid.size.width - key * 3 - 9.dp.toPx()
    val top = corner.y - laid.size.height / 2f - tall / 2
    for (i in 0..2) drawRoundRect(color.copy(alpha = 0.62f), Offset(left + i * key, top), Size(key - 1.dp.toPx(), tall), CornerRadius(1.5.dp.toPx()))
    for (i in 1..2) drawRect(Palette.Night.copy(alpha = 0.85f), Offset(left + i * key - key * 0.34f, top), Size(key * 0.58f, tall * 0.58f))
    drawText(laid, topLeft = Offset(corner.x - laid.size.width, corner.y - laid.size.height))
}

/** The name of the app across all of the space, behind the notes. The version for testers always has it. */
internal fun DrawScope.drawBigWatermark(text: TextMeasurer, color: Color = Palette.Ivory) {
    fun look(size: Float) = TextStyle(fontFamily = FontFamily.Serif, fontWeight = FontWeight.Bold, fontSize = size.toSp(), color = color.copy(alpha = 0.26f))
    val probe = text.measure(BuildConfig.APP_NAME, look(100f), softWrap = false).size
    val laid = text.measure(BuildConfig.APP_NAME, look(100f * minOf(size.width * 0.9f / probe.width, size.height * 0.9f / probe.height)), softWrap = false)
    drawText(laid, topLeft = Offset((size.width - laid.size.width) / 2f, (size.height - laid.size.height) / 2f))
}

/** The same over a page of sheet music. */
@Composable
internal fun BigWatermark(modifier: Modifier, color: Color) {
    val text = rememberTextMeasurer()
    Canvas(modifier.testTag("watermark")) { drawBigWatermark(text, color) }
}

/** The watermark by itself, for the lower right corner of a page of sheet music. */
@Composable
internal fun Watermark(modifier: Modifier, color: Color) {
    val text = rememberTextMeasurer()
    Canvas(modifier.testTag("watermark")) { drawWatermark(text, Offset(size.width, size.height), color) }
}

@Composable
fun ShopDialog(shop: Shop, onBuy: () -> Unit, onClose: () -> Unit) = AlertDialog(
    onDismissRequest = onClose,
    containerColor = Palette.Panel,
    title = { Text(if (shop.isClean) "The watermark is gone" else "Remove the watermark") },
    text = {
        Column {
            Text(
                if (shop.isClean) "Thank you for supporting ${BuildConfig.APP_NAME}." else "The name ${BuildConfig.APP_NAME} goes from your videos and from the screen, so it is not in screen recordings either. You pay once, and it stays yours.",
                style = MaterialTheme.typography.bodyLarge, color = Palette.Ivory,
            )
            if (shop.isTrial) Text("This is a test build. Nothing is paid, and you can switch it on and off.", Modifier.padding(top = 10.dp), style = MaterialTheme.typography.bodyMedium, color = Palette.Muted)
            if (!shop.isClean || shop.isTrial) Button({ onBuy(); onClose() }, Modifier.padding(top = 18.dp).fillMaxWidth().heightIn(min = 52.dp)) {
                Text(if (shop.isClean) "Bring it back" else shop.price?.let { "Remove it for $it" } ?: "Remove it", style = MaterialTheme.typography.titleMedium)
            }
            if (!shop.isClean && !shop.isTrial) TextButton({ shop.restore(); onClose() }, Modifier.fillMaxWidth()) { Text("I already bought it") }
        }
    },
    confirmButton = { TextButton(onClose) { Text("Close") } },
)
