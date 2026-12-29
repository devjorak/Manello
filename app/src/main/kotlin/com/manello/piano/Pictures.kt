package com.manello.piano

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.ImageDecoder
import android.net.Uri
import android.util.LruCache
import java.io.File
import java.io.IOException
import java.text.Normalizer

/** Without capitals and accents, so that "fur elise" finds "Für Elise". */
fun plain(text: String) = Normalizer.normalize(text.trim().lowercase(), Normalizer.Form.NFD).filter { it.code < 0x300 || it.code > 0x36F }

/** The pictures behind the music: scenes, composers, and the user's own. */
class Pictures(private val context: Context) {
    /** The middle of a face, and its height from hair to chin, as parts of the width and height of the picture. */
    class Face(val x: Float, val y: Float, val size: Float)

    /** One of [words] is in every way to write a composer's name. Scenes have none. */
    class Entry(val id: String, val name: String, val words: List<String>, val credit: String, val face: Face?) {
        val isComposer get() = words.isNotEmpty()
    }

    val all: List<Entry> = context.assets.open("pictures/index.tsv").bufferedReader().useLines { lines ->
        lines.filter { it.isNotEmpty() }.map { it.split('\t') }.map { (id, name, words, credit, face) ->
            Entry(id, name, words.split(',').filter(String::isNotEmpty), credit, face.split(',').mapNotNull(String::toFloatOrNull).takeIf { it.size == 3 }?.let { (x, y, size) -> Face(x, y, size) })
        }.toList()
    }
    private val scenes = all.filter { !it.isComposer }

    /** Every photo of the user has a name of its own, so that no piece ever shows the photo of another. */
    private fun file(id: String) = File(context.filesDir, if (id == OWN) "background.jpg" else "photo-${id.removePrefix("$OWN ")}.jpg")

    private val cache = object : LruCache<String, Bitmap>(48_000) {
        override fun sizeOf(key: String, value: Bitmap) = value.byteCount / 1024
    }

    /** The composer named in [text], or else a scene that always is the same for the same text. */
    fun matching(text: String): String {
        val name = plain(text)
        // Whole words only: Offenbach is not Bach.
        val words = name.split(Regex("[^a-z]+")).toSet()
        return all.firstOrNull { e -> e.words.any(words::contains) }?.id ?: scenes[Math.floorMod(name.hashCode(), scenes.size)].id
    }

    /** What to show for a song when the user chose [choice]. Null is the night sky, which needs no picture. */
    fun behind(choice: String, song: String): String? = when (choice) {
        SKY -> null
        AUTO -> matching(song)
        else -> if (isOwn(choice)) choice.takeIf { file(it).exists() } else all.firstOrNull { it.id == choice }?.id
    }

    fun cached(id: String, size: Int): Bitmap? = cache.get("$id $size")

    /** Reads a picture at least [size] pixels wide, if it has that many. Slow, so not on the main thread. */
    fun load(id: String, size: Int): Bitmap? {
        cached(id, size)?.let { return it }
        fun open() = if (isOwn(id)) file(id).inputStream() else context.assets.open("pictures/$id.jpg")
        return try {
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            open().use { BitmapFactory.decodeStream(it, null, bounds) }
            val options = BitmapFactory.Options().apply {
                inSampleSize = 1
                while (minOf(bounds.outWidth, bounds.outHeight) / (inSampleSize * 2) >= size) inSampleSize *= 2
            }
            open().use { BitmapFactory.decodeStream(it, null, options) }?.also { cache.put("$id $size", it) }
        } catch (missing: IOException) {
            null
        }
    }

    /** Keeps a copy of a photo the user picked, turned the right way up and no bigger than a screen. Returns its id. */
    fun keepOwn(uri: Uri): String {
        val source = context.contentResolver.openInputStream(uri)?.use { it.readBytes() } ?: throw IOException("No picture")
        val picture = if (android.os.Build.VERSION.SDK_INT >= 28) {
            ImageDecoder.decodeBitmap(ImageDecoder.createSource(java.nio.ByteBuffer.wrap(source))) { decoder, info, _ ->
                decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
                val most = maxOf(info.size.width, info.size.height)
                if (most > LARGEST) decoder.setTargetSize(maxOf(1, info.size.width * LARGEST / most), maxOf(1, info.size.height * LARGEST / most))
            }
        } else {
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeByteArray(source, 0, source.size, bounds)
            val options = BitmapFactory.Options().apply {
                inSampleSize = 1
                while (maxOf(bounds.outWidth, bounds.outHeight) / inSampleSize > LARGEST) inSampleSize *= 2
            }
            BitmapFactory.decodeByteArray(source, 0, source.size, options) ?: throw IOException("Not a picture")
        }
        val fresh = File(context.filesDir, "background.new")
        fresh.outputStream().use { picture.compress(Bitmap.CompressFormat.JPEG, 88, it) }
        val id = "$OWN ${java.util.UUID.randomUUID()}"
        if (!fresh.renameTo(file(id))) throw IOException("No room for the picture")
        return id
    }

    /** Deletes a photo that nothing shows any more. */
    fun forget(id: String) {
        if (isOwn(id)) file(id).delete()
    }

    /** Where the pictures come from. */
    fun credits() = all.filter { it.credit.isNotEmpty() }.joinToString("\n") { "${it.name}: ${it.credit}" }

    companion object {
        /** The composer of the piece. */
        const val AUTO = "auto"
        const val SKY = "sky"
        const val OWN = "own"
        fun isOwn(id: String) = id == OWN || id.startsWith("$OWN ")
        private const val LARGEST = 2000
    }
}
