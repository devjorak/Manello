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
    var sound = PianoSound.CONCERT
        set(value) {
            field = value
            player?.sound = value
            music?.sound = value
        }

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
     * so the big piano takes next to no memory and is there at once.
     */
    fun load(cancelled: () -> Boolean) {
        if (player != null) return
        val began = System.nanoTime()
        val file = File(context.cacheDir, "$PIANO.pcm")
        val samples = open(file) ?: try {
            unpack(file, cancelled)
            open(file)
        } catch (e: IOException) {
            Log.w("Manello", "No room to unpack the piano", e)
            null
        } ?: if (cancelled()) return else small(cancelled)
        if (cancelled()) return
        this.samples = samples
        music = Player(samples, RATE).also { it.sound = sound }
        player = Player(samples, RATE).also { it.sound = sound }
        Log.i("Manello", "Loaded ${samples.size} sounds in ${(System.nanoTime() - began) / 1_000_000} ms")
        // Brings the file into memory as far as there is room, so that no note has to wait for it.
        thread(name = "piano pages", isDaemon = true, priority = Thread.MIN_PRIORITY) { runCatching { mapped?.load() } }
    }

    private var mapped: java.nio.MappedByteBuffer? = null

    private fun open(file: File): List<Sample>? {
        if (!file.exists()) return null
        try {
            val all = RandomAccessFile(file, "r").use { it.channel.map(FileChannel.MapMode.READ_ONLY, 0, it.length()) }
            all.order(ByteOrder.nativeOrder())
            val samples = List(all.getInt(0)) { i ->
                val at = 4 + i * 20
                val from = all.getInt(at + 12)
                val part = all.duplicate()
                part.position(from).limit(from + all.getInt(at + 16))
                Sample(all.getInt(at), all.getInt(at + 8), part.slice().order(ByteOrder.nativeOrder()).asShortBuffer(), 2, all.getInt(at + 4))
            }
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

    private fun names() = context.assets.list(FOLDER).orEmpty().filter { it.endsWith(".ogg") }

    /** Every recording one after the other in one file, with a list of them in front. */
    private fun unpack(file: File, cancelled: () -> Boolean) {
        val names = names()
        val part = File(file.path + ".part")
        file.parentFile?.listFiles { f -> f.name.endsWith(".pcm") || f.name.endsWith(".pcm.part") }?.forEach { it.delete() }
        var end = 4 + names.size * 20
        val list = ByteBuffer.allocate(end).order(ByteOrder.nativeOrder()).putInt(names.size)
        val pool = Executors.newFixedThreadPool(4)
        try {
            RandomAccessFile(part, "rw").use { out ->
                names.map { name ->
                    pool.submit(
                        Callable {
                            if (cancelled()) return@Callable
                            val s = decode(name) ?: throw IOException("Can't unpack $name")
                            val bytes = ByteBuffer.allocate(s.data.capacity() * 2).order(ByteOrder.nativeOrder())
                            bytes.asShortBuffer().put(s.data.duplicate())
                            synchronized(out) {
                                out.seek(end.toLong())
                                out.write(bytes.array())
                                list.putInt(s.pitch).putInt(s.layer).putInt(s.rate).putInt(end).putInt(bytes.capacity())
                                end += bytes.capacity()
                            }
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

    /** For a phone without room: every other key, in one strength, in memory. */
    private fun small(cancelled: () -> Boolean): List<Sample> =
        names().filter { it.endsWith("-3.ogg") }.filterIndexed { i, _ -> i % 2 == 0 }.mapNotNull { if (cancelled()) null else decode(it) }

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

    /** Unpacks a recording. "60-4.ogg" is middle C, struck hard. */
    private fun decode(name: String): Sample? {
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
            var data = ShortArray(format.getInteger(MediaFormat.KEY_SAMPLE_RATE) * 2 * 6)
            var size = 0
            val info = MediaCodec.BufferInfo()
            var fed = false
            val giveUp = System.nanoTime() + PATIENCE
            while (true) {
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
                val shorts = pcm.order(ByteOrder.nativeOrder()).asShortBuffer()
                val n = shorts.remaining()
                if (size + n > data.size) data = data.copyOf(maxOf(size + n, data.size * 2))
                shorts.get(data, size, n)
                size += n
                decoder.releaseOutputBuffer(o, false)
                if (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) break
            }
            if (size == 0) return null
            val channels = format.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
            val (pitch, layer) = name.removeSuffix(".ogg").split('-').map { it.toInt() }
            return Sample(pitch, format.getInteger(MediaFormat.KEY_SAMPLE_RATE), java.nio.ShortBuffer.wrap(data.copyOf(size)), channels, layer)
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
        private const val PATIENCE = 20_000_000_000L
        private const val FOLDER = "piano"

        /** Changes with the recordings, so that a new piano is unpacked again. */
        private const val PIANO = "steinway-b-1"
    }
}
