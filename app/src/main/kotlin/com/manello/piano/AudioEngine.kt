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
import com.manello.core.Player
import com.manello.core.Sample
import java.lang.ref.SoftReference
import java.util.concurrent.Callable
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
    fun silent(): Player? = if (player == null) null else Player(samples, RATE)

    @Volatile private var running = false
    private var worker: Thread? = null

    /** What was rendered lately, to look up what is audible right now. */
    private class Mark(val frame: Long, val position: Double, val advancing: Double)

    private val marks = java.util.concurrent.ConcurrentLinkedDeque<Mark>()
    @Volatile private var track: AudioTrack? = null
    private val stamp = AudioTimestamp()

    /** Loads the piano. Slow, so call it off the main thread. Leaves no piano if [cancelled]. */
    fun load(cancelled: () -> Boolean) {
        if (player != null) return
        unpacked.get()?.let { return use(it) }
        val began = System.nanoTime()
        val names = context.assets.list(FOLDER).orEmpty().filter { it.endsWith(".mp3") }
        val pool = Executors.newFixedThreadPool(4)
        try {
            val samples = names.map { name -> pool.submit(Callable { if (cancelled()) null else decode(name) }) }.mapNotNull { it.get() }
            if (cancelled()) return
            if (samples.size == names.size) unpacked = SoftReference(samples)
            use(samples)
            Log.i("Manello", "Loaded ${samples.size} of ${names.size} sounds in ${(System.nanoTime() - began) / 1_000_000} ms")
        } finally {
            pool.shutdown()
        }
    }

    private fun use(samples: List<Sample>) {
        this.samples = samples
        music = Player(samples, RATE)
        player = Player(samples, RATE)
    }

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
            .setChannelMask(AudioFormat.CHANNEL_OUT_MONO).build()
        val smallest = AudioTrack.getMinBufferSize(RATE, AudioFormat.CHANNEL_OUT_MONO, AudioFormat.ENCODING_PCM_FLOAT)
        val out = AudioTrack.Builder()
            .setAudioAttributes(
                AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA).setContentType(AudioAttributes.CONTENT_TYPE_MUSIC).build(),
            )
            .setAudioFormat(format)
            .setBufferSizeInBytes(maxOf(smallest, BLOCK * 4 * 4))
            .setPerformanceMode(AudioTrack.PERFORMANCE_MODE_LOW_LATENCY)
            .build()
        val block = FloatArray(BLOCK)
        val quiet = FloatArray(BLOCK)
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
                if (out.write(block, 0, BLOCK, AudioTrack.WRITE_BLOCKING) < 0) break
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

    /** Unpacks a sample to mono and keeps the first seconds, where the sound is. */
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
            var data = ShortArray(0)
            var size = 0
            var limit = Int.MAX_VALUE
            val info = MediaCodec.BufferInfo()
            var fed = false
            val giveUp = System.nanoTime() + PATIENCE
            while (size < limit) {
                if (System.nanoTime() > giveUp) throw java.io.IOException("The decoder stopped answering")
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
                val channels = format.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
                val rate = format.getInteger(MediaFormat.KEY_SAMPLE_RATE)
                limit = rate * SECONDS
                if (data.isEmpty()) data = ShortArray(limit)
                val pcm = decoder.getOutputBuffer(o)!!.order(java.nio.ByteOrder.nativeOrder()).asShortBuffer()
                for (k in 0 until info.size / 2 / channels) {
                    if (size >= limit) break
                    var sum = 0
                    for (c in 0 until channels) sum += pcm.get()
                    data[size++] = (sum / channels).toShort()
                }
                decoder.releaseOutputBuffer(o, false)
                if (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) break
            }
            if (size == 0) return null
            val rate = format.getInteger(MediaFormat.KEY_SAMPLE_RATE)
            // Encoders pad the start with silence, which would sound like lag.
            val first = (0 until size).firstOrNull { Math.abs(data[it].toInt()) > 60 }?.let { maxOf(0, it - rate / 500) } ?: 0
            val kept = data.copyOfRange(first, size)
            val fade = minOf(kept.size, rate)
            for (k in 0 until fade) kept[kept.size - 1 - k] = (kept[kept.size - 1 - k] * (k / fade.toFloat())).toInt().toShort()
            return Sample(pitchOf(name), rate, kept)
        } catch (e: Exception) {
            Log.w("Manello", "Could not load $name", e)
            return null
        } finally {
            codec?.release()
            extractor.release()
        }
    }

    /** "Ds4.mp3" is D sharp 4. */
    private fun pitchOf(name: String): Int {
        val key = name.removeSuffix(".mp3")
        val step = intArrayOf(9, 11, 0, 2, 4, 5, 7)[key[0] - 'A']
        return (key.last().digitToInt() + 1) * 12 + step + if (key[1] == 's') 1 else 0
    }

    companion object {
        /** The piano of last time, so that coming back to the app is quick. Goes when the phone needs the memory. */
        @Volatile private var unpacked = SoftReference<List<Sample>>(null)

        const val RATE = 44_100
        private const val BLOCK = 256
        private const val SECONDS = 9
        private const val PATIENCE = 20_000_000_000L
        private const val FOLDER = "piano"
    }
}
