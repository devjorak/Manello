package com.manello.piano

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTimestamp
import android.media.AudioTrack
import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import android.os.Process
import android.util.Log
import com.manello.core.PianoSound
import com.manello.core.Player
import com.manello.core.Sample
import java.io.File
import java.io.IOException
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.channels.FileChannel
import java.util.concurrent.Callable
import java.util.concurrent.ExecutionException
import java.util.concurrent.Executors
import kotlin.concurrent.thread

/** Streams [Player] to the speaker. */
class AudioEngine(private val context: Context) {
    @Volatile var player: Player? = null
        private set

    /** The same piano again, for music in the background. */
    @Volatile var music: Player? = null
        private set

    private var samples = emptyList<Sample>()

    /** One more of the same piano that nobody hears, to put into a video. */
    fun silent(): Player? = if (player == null) null else Player(samples, RATE).also { it.sound = sound }

    /** Which piano and room to hear. */
    var sound = PianoSound.NATURAL
        set(value) {
            field = value
            player?.sound = value
            music?.sound = value
        }

    /** Holds back the unpacking while a piece opens, because that needs the whole phone. */
    @Volatile var isWaiting = false

    @Volatile private var running = false
    private var worker: Thread? = null

    /** What was rendered lately, to look up what is audible right now. */
    private class Mark(val frame: Long, val position: Double, val advancing: Double)

    private val marks = java.util.concurrent.ConcurrentLinkedDeque<Mark>()
    @Volatile private var track: AudioTrack? = null
    private val stamp = AudioTimestamp()

    /**
     * Loads the piano. Slow, so call it off the main thread. Leaves no piano if [cancelled].
     *
     * The first time, all recordings are unpacked into one file. From then on the phone reads from it what it needs,
     * so the big piano takes next to no memory and is there at once. While it unpacks, a few of the recordings
     * play for all keys, so that nobody has to wait. [ready] is called as soon as there is something to hear.
     */
    fun load(cancelled: () -> Boolean, ready: () -> Unit) {
        if (player != null) return
        val began = System.nanoTime()
        val file = File(context.cacheDir, "$PIANO.pcm")
        fun play(samples: List<Sample>) {
            this.samples = samples
            music?.use(samples)
            player?.use(samples)
            if (player == null) {
                music = Player(samples, RATE).also { it.sound = sound }
                player = Player(samples, RATE).also { it.sound = sound }
                ready()
            }
        }
        var samples = open(file)
        if (samples == null) {
            val few = first() ?: some(QUICK, cancelled)
            if (cancelled()) return
            play(few)
            Log.i("Manello", "Loaded the first ${few.size} sounds in ${(System.nanoTime() - began) / 1_000_000} ms")
        }
        samples = samples ?: try {
            unpack(file, cancelled)
            open(file)
        } catch (e: IOException) {
            Log.w("Manello", "No room to unpack the piano", e)
            null
        } ?: if (cancelled()) return else some(2, cancelled)
        if (cancelled()) return
        play(samples)
        Log.i("Manello", "Loaded ${samples.size} sounds in ${(System.nanoTime() - began) / 1_000_000} ms")
        // Brings the file into memory as far as there is room, so that no note has to wait for it.
        thread(name = "piano pages", isDaemon = true, priority = Thread.MIN_PRIORITY) { runCatching { mapped?.load() } }
    }

    private var mapped: java.nio.MappedByteBuffer? = null

    private fun open(file: File): List<Sample>? {
        if (!file.exists()) return null
        try {
            val all = RandomAccessFile(file, "r").use { it.channel.map(FileChannel.MapMode.READ_ONLY, 0, it.length()) }
            val samples = cut(all)
            if (samples.isNotEmpty()) {
                mapped = all
                return samples
            }
        } catch (e: IOException) {
            Log.w("Manello", "The unpacked piano can't be read", e)
        } catch (e: RuntimeException) {
            Log.w("Manello", "The unpacked piano is damaged", e)
        }
        file.delete()
        return null
    }

    /** The recordings in [all]: how many, then key, strength, rate, start and length of each, then the sounds. */
    private fun cut(all: ByteBuffer): List<Sample> {
        all.order(ByteOrder.LITTLE_ENDIAN)
        return List(all.getInt(0)) { i ->
            val at = 4 + i * 20
            val from = all.getInt(at + 12)
            val part = all.duplicate()
            part.limit(from + all.getInt(at + 16)).position(from)
            Sample(all.getInt(at), all.getInt(at + 8), part.slice().order(ByteOrder.LITTLE_ENDIAN).asShortBuffer(), 2, all.getInt(at + 4))
        }
    }

    /** A few short recordings that need no unpacking. */
    private fun first(): List<Sample>? = try {
        val bytes = context.assets.open("$FOLDER/first.pcm").use { it.readBytes() }
        cut(ByteBuffer.allocateDirect(bytes.size).put(bytes)).ifEmpty { null }
    } catch (e: IOException) {
        Log.w("Manello", "The first sounds are missing", e)
        null
    }

    private fun names() = context.assets.list(FOLDER).orEmpty().filter { it.endsWith(".ogg") }

    /** Every recording one after the other in one file, with a list of them in front. */
    private fun unpack(file: File, cancelled: () -> Boolean) {
        val names = names()
        val part = File(file.path + ".part")
        file.parentFile?.listFiles { f -> f.name.endsWith(".pcm") || f.name.endsWith(".pcm.part") }?.forEach { it.delete() }
        var end = 4 + names.size * 20
        val list = ByteBuffer.allocate(end).order(ByteOrder.LITTLE_ENDIAN).putInt(names.size)
        // One at a time: the phone's decoder doesn't run at the low priority of this thread.
        val pool = Executors.newSingleThreadExecutor { Thread(it, "unpacking").apply { priority = Thread.MIN_PRIORITY } }
        try {
            RandomAccessFile(part, "rw").use { out ->
                names.map { name ->
                    pool.submit(
                        Callable {
                            if (cancelled()) return@Callable
                            var from = 0
                            var size = 0
                            var room = 0
                            // Straight into the file, so that the recordings never fill the memory of the app.
                            val format = decode(name, { longest ->
                                room = longest
                                synchronized(list) {
                                    from = end
                                    end += longest
                                }
                            }) { pcm ->
                                pcm.limit(minOf(pcm.limit(), pcm.position() + room - size))
                                while (pcm.hasRemaining()) size += out.channel.write(pcm, (from + size).toLong())
                            } ?: throw IOException("Can't unpack $name")
                            if (size == 0 || format.getInteger(MediaFormat.KEY_CHANNEL_COUNT) != 2) throw IOException("$name is empty")
                            val (pitch, layer) = name.removeSuffix(".ogg").split('-').map { it.toInt() }
                            synchronized(list) { list.putInt(pitch).putInt(layer).putInt(format.getInteger(MediaFormat.KEY_SAMPLE_RATE)).putInt(from).putInt(size) }
                        },
                    )
                }.forEach {
                    try {
                        it.get()
                    } catch (e: ExecutionException) {
                        throw IOException(e.cause)
                    }
                }
                if (cancelled()) return
                out.seek(0)
                out.write(list.array())
                out.fd.sync()
            }
            if (!part.renameTo(file)) throw IOException("Can't keep the piano")
        } finally {
            pool.shutdownNow()
            part.delete()
        }
    }

    /** Only every [step]th recorded key, in one strength, in memory: to begin with, or for a phone without room. */
    private fun some(step: Int, cancelled: () -> Boolean): List<Sample> =
        names().filter { it.endsWith("-3.ogg") }.sortedBy { it.substringBefore('-').toInt() }.filterIndexed { i, _ -> i % step == step / 2 }.mapNotNull { if (cancelled()) null else decode(it) }

    fun start() {
        if (running) return
        running = true
        worker = thread(name = "piano") {
            while (running) {
                try {
                    stream()
                } catch (e: RuntimeException) {
                    Log.w("Manello", "The speaker is not there", e)
                }
                // A headset that goes away can take the stream with it. Then a new one takes over.
                if (running) Thread.sleep(300)
            }
        }
    }

    fun stop() {
        running = false
        worker?.join(500)
        worker = null
    }

    private fun stream() {
        Process.setThreadPriority(Process.THREAD_PRIORITY_AUDIO)
        val format = AudioFormat.Builder().setSampleRate(RATE).setEncoding(AudioFormat.ENCODING_PCM_FLOAT)
            .setChannelMask(AudioFormat.CHANNEL_OUT_STEREO).build()
        val smallest = AudioTrack.getMinBufferSize(RATE, AudioFormat.CHANNEL_OUT_STEREO, AudioFormat.ENCODING_PCM_FLOAT)
        val out = AudioTrack.Builder()
            .setAudioAttributes(
                AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA).setContentType(AudioAttributes.CONTENT_TYPE_MUSIC).build(),
            )
            .setAudioFormat(format)
            .setBufferSizeInBytes(maxOf(smallest, BLOCK * 2 * 4 * 4))
            .setPerformanceMode(AudioTrack.PERFORMANCE_MODE_LOW_LATENCY)
            .build()
        val block = FloatArray(BLOCK * 2)
        val quiet = FloatArray(BLOCK * 2)
        var written = 0L
        marks.clear()
        track = out
        try {
            out.play()
            while (running) {
                val p = player
                if (p == null) block.fill(0f)
                else {
                    val before = p.position
                    p.render(block)
                    marks.addLast(Mark(written, before, if (p.isPlaying) p.speed / RATE else 0.0))
                    while (marks.size > 64) marks.pollFirst()
                    music?.let { m ->
                        m.render(quiet)
                        for (i in block.indices) block[i] = (block[i] + quiet[i]).coerceIn(-1f, 1f)
                    }
                }
                if (out.write(block, 0, block.size, AudioTrack.WRITE_BLOCKING) < 0) break
                written += BLOCK
            }
        } finally {
            track = null
            out.release()
        }
    }

    /** The place in the song that is coming out of the speaker now, not the one being rendered. */
    fun audiblePosition(): Double {
        val p = player ?: return 0.0
        val t = track ?: return p.position
        val frame = try {
            if (t.getTimestamp(stamp)) stamp.framePosition + (System.nanoTime() - stamp.nanoTime) * RATE / 1_000_000_000L
            else t.playbackHeadPosition.toLong() and 0xFFFFFFFFL
        } catch (released: IllegalStateException) {
            return p.position
        }
        val mark = marks.descendingIterator().asSequence().firstOrNull { it.frame <= frame } ?: return p.position
        return mark.position + (frame - mark.frame).coerceAtMost(BLOCK.toLong()) * mark.advancing
    }

    /** Unpacks a recording into memory. "60-4.ogg" is middle C, struck hard. */
    private fun decode(name: String): Sample? {
        var data = ShortArray(0)
        var size = 0
        val format = decode(name, { data = ShortArray(it / 2) }) { pcm ->
            val shorts = pcm.asShortBuffer()
            val n = minOf(shorts.remaining(), data.size - size)
            shorts.get(data, size, n)
            size += n
        } ?: return null
        val (pitch, layer) = name.removeSuffix(".ogg").split('-').map { it.toInt() }
        return if (size == 0) null else Sample(pitch, format.getInteger(MediaFormat.KEY_SAMPLE_RATE), java.nio.ShortBuffer.wrap(data, 0, size).slice(), format.getInteger(MediaFormat.KEY_CHANNEL_COUNT), layer)
    }

    /** Hands [put] a recording piece by piece. [begin] hears first how many bytes it can have at most. */
    private fun decode(name: String, begin: (Int) -> Unit, put: (ByteBuffer) -> Unit): MediaFormat? {
        val extractor = MediaExtractor()
        var codec: MediaCodec? = null
        try {
            context.assets.openFd("$FOLDER/$name").use { extractor.setDataSource(it.fileDescriptor, it.startOffset, it.length) }
            var format = extractor.getTrackFormat(0)
            extractor.selectTrack(0)
            val decoder = MediaCodec.createDecoderByType(format.getString(MediaFormat.KEY_MIME)!!)
            codec = decoder
            decoder.configure(format, null, null, 0)
            decoder.start()
            val frames = ((if (format.containsKey(MediaFormat.KEY_DURATION)) format.getLong(MediaFormat.KEY_DURATION) else 30_000_000) + 200_000) * format.getInteger(MediaFormat.KEY_SAMPLE_RATE) / 1_000_000
            begin((frames * format.getInteger(MediaFormat.KEY_CHANNEL_COUNT) * 2).toInt())
            val info = MediaCodec.BufferInfo()
            var fed = false
            var giveUp = System.nanoTime() + PATIENCE
            while (true) {
                // The phone is busy with something that somebody waits for.
                while (isWaiting) {
                    Thread.sleep(50)
                    giveUp = System.nanoTime() + PATIENCE
                }
                if (System.nanoTime() > giveUp) throw IOException("The decoder stopped answering")
                if (!fed) {
                    val i = decoder.dequeueInputBuffer(5_000)
                    if (i >= 0) {
                        val n = extractor.readSampleData(decoder.getInputBuffer(i)!!, 0)
                        if (n < 0) {
                            decoder.queueInputBuffer(i, 0, 0, 0, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                            fed = true
                        } else {
                            decoder.queueInputBuffer(i, 0, n, extractor.sampleTime, 0)
                            extractor.advance()
                        }
                    }
                }
                val o = decoder.dequeueOutputBuffer(info, 5_000)
                if (o == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) format = decoder.outputFormat
                if (o < 0) continue
                val pcm = decoder.getOutputBuffer(o)!!
                pcm.position(info.offset).limit(info.offset + info.size)
                put(pcm.order(ByteOrder.nativeOrder()))
                decoder.releaseOutputBuffer(o, false)
                if (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) break
            }
            return format
        } catch (e: Exception) {
            Log.w("Manello", "Could not load $name", e)
            return null
        } finally {
            codec?.release()
            extractor.release()
        }
    }

    companion object {
        const val RATE = 44_100
        private const val BLOCK = 256

        /** One recording in this many begins the music while the others unpack. */
        private const val QUICK = 5
        private const val PATIENCE = 20_000_000_000L
        private const val FOLDER = "piano"

        /** Changes with the recordings, so that a new piano is unpacked again. */
        private const val PIANO = "steinway-d-1"
    }
}
