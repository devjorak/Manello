package com.manello.piano

import android.content.ContentValues
import android.content.Context
import android.net.Uri
import android.os.Build
import android.provider.MediaStore
import android.util.Log
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.core.content.FileProvider
import com.manello.piano.ui.LoadedSong
import com.manello.piano.ui.VideoPicture
import com.manello.piano.ui.VideoPlan
import com.manello.piano.ui.VideoState
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException
import java.util.concurrent.Executors

/** A title as a file name that every system takes. */
fun plainName(title: String) = title.map { if (it.isLetterOrDigit() || it in " -_") it else '_' }.joinToString("").trim().take(60).ifEmpty { "Song" }

/** Runs one [VideoMaker] at a time and puts its film where the user finds it. */
class Studio(private val context: Context, private val scope: CoroutineScope, private val audio: AudioEngine, private val onShare: (Uri) -> Unit) {
    var state by mutableStateOf<VideoState?>(null)
        private set

    /** The user wants to pick a place for the video with this name. */
    var saving by mutableStateOf<String?>(null)

    private var work: Job? = null
    private val folder = File(context.cacheDir, "videos")
    private var film: File? = null

    fun make(plan: VideoPlan, song: LoadedSong, speed: Double, paint: (Int, Int) -> VideoPicture) {
        close()
        val piano = audio.silent()
        if (piano == null) {
            state = VideoState.Failed("The piano sounds are still loading. Try again in a moment.")
            return
        }
        state = VideoState.Making(0f)
        work = scope.launch {
            // The graphics chip wants every call from the same thread.
            val thread = Executors.newSingleThreadExecutor { Thread(it, "video") }
            val dispatcher = thread.asCoroutineDispatcher()
            try {
                val file = withContext(dispatcher) {
                    folder.mkdirs()
                    folder.listFiles()?.forEach { it.delete() }
                    val file = File(folder, plainName(song.title) + ".mp4")
                    val began = System.nanoTime()
                    var shown = 0
                    val isDone = VideoMaker(context.assets, plan, song, piano, speed, 1f, paint).make(file) { part ->
                        val percent = (part * 100).toInt()
                        if (percent != shown) {
                            shown = percent
                            scope.launch { if (state is VideoState.Making) state = VideoState.Making(part) }
                        }
                        isActive
                    }
                    if (!isDone) throw CancellationException()
                    Log.i("Manello", "Made a video of ${file.length() / 1000} kB in ${(System.nanoTime() - began) / 1_000_000} ms")
                    file
                }
                film = file
                val isInGallery = Build.VERSION.SDK_INT >= 29 && withContext(Dispatchers.IO) { keep(file) }
                state = VideoState.Ready(file.name, isInGallery)
            } catch (stopped: CancellationException) {
                throw stopped
            } catch (e: Exception) {
                Log.w("Manello", "Could not make the video", e)
                val isFull = folder.usableSpace < 50_000_000
                state = VideoState.Failed(if (isFull) "There is not enough free space on this phone." else "This phone could not make the video. Try a shorter part or another size.")
            } finally {
                thread.shutdown()
            }
        }
    }

    /** Copies [file] into Movies/Manello. */
    @androidx.annotation.RequiresApi(29)
    private fun keep(file: File): Boolean {
        val resolver = context.contentResolver
        val entry = ContentValues().apply {
            put(MediaStore.Video.Media.DISPLAY_NAME, file.name)
            put(MediaStore.Video.Media.MIME_TYPE, "video/mp4")
            put(MediaStore.Video.Media.RELATIVE_PATH, "Movies/Manello")
            put(MediaStore.Video.Media.IS_PENDING, 1)
        }
        val uri = resolver.insert(MediaStore.Video.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY), entry) ?: return false
        return try {
            copy(file, uri)
            resolver.update(uri, ContentValues().apply { put(MediaStore.Video.Media.IS_PENDING, 0) }, null, null)
            true
        } catch (e: IOException) {
            Log.w("Manello", "Could not put the video in the gallery", e)
            resolver.delete(uri, null, null)
            false
        }
    }

    private fun copy(file: File, to: Uri) {
        (context.contentResolver.openOutputStream(to) ?: throw IOException("No place to write")).use { out -> file.inputStream().use { it.copyTo(out) } }
    }

    fun share() {
        film?.let { onShare(FileProvider.getUriForFile(context, context.packageName + ".files", it)) }
    }

    fun save() {
        saving = film?.name
    }

    /** The user picked a place, or changed their mind. */
    fun saveTo(place: Uri?) {
        saving = null
        val file = film ?: return
        if (place != null) scope.launch {
            try {
                withContext(Dispatchers.IO) { copy(file, place) }
                state = null
            } catch (e: IOException) {
                state = VideoState.Failed("The video could not be saved there.")
            }
        }
    }

    /** Stops the work, or puts away what was made. */
    fun close() {
        work?.cancel()
        work = null
        state = null
    }
}
