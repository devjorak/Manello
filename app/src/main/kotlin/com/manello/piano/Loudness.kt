package com.manello.piano

import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import java.nio.ByteOrder

/** Measures how loud a sound file is from start to end, to draw it. */
object Loudness {
    /** Cuts the file into [bars] and tells [onProgress] about them now and then. Null when it was [cancelled]. */
    fun read(path: String, bars: Int, cancelled: () -> Boolean, onProgress: (FloatArray) -> Unit): FloatArray? {
        val extractor = MediaExtractor()
        var codec: MediaCodec? = null
        try {
            extractor.setDataSource(path)
            val track = (0 until extractor.trackCount).first { extractor.getTrackFormat(it).getString(MediaFormat.KEY_MIME).orEmpty().startsWith("audio/") }
            extractor.selectTrack(track)
            val format = extractor.getTrackFormat(track)
            val length = format.getLong(MediaFormat.KEY_DURATION).coerceAtLeast(1)
            val decoder = MediaCodec.createDecoderByType(format.getString(MediaFormat.KEY_MIME)!!)
            codec = decoder
            decoder.configure(format, null, null, 0)
            decoder.start()
            val sums = DoubleArray(bars)
            val counts = IntArray(bars)
            val info = MediaCodec.BufferInfo()
            var fed = false
            var told = 0L
            fun shape() = level(FloatArray(bars) { if (counts[it] == 0) 0f else Math.sqrt(sums[it] / counts[it]).toFloat() })
            while (!cancelled()) {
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
                if (o < 0) continue
                val pcm = decoder.getOutputBuffer(o)!!.order(ByteOrder.nativeOrder()).asShortBuffer()
                val bar = (info.presentationTimeUs * bars / length).toInt().coerceIn(0, bars - 1)
                // Every eighth sample is plenty for a picture.
                for (k in 0 until info.size / 2 step 8) {
                    val x = pcm.get(k) / 32768.0
                    sums[bar] += x * x
                    counts[bar]++
                }
                decoder.releaseOutputBuffer(o, false)
                if (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) return shape()
                val now = System.nanoTime()
                if (now - told > 300_000_000L) {
                    told = now
                    onProgress(shape())
                }
            }
            return null
        } finally {
            codec?.release()
            extractor.release()
        }
    }

    /** Stretches [values] so that the loudest is 1. */
    fun level(values: FloatArray): FloatArray {
        val most = values.max()
        return if (most <= 0) values else FloatArray(values.size) { values[it] / most }
    }

    /** Where the loudest stretch of [seconds] begins, as a share of the song. That is usually the chorus. */
    fun best(shape: FloatArray, length: Double, seconds: Double): Double {
        val wide = Math.round(seconds / length * shape.size).toInt().coerceIn(1, shape.size)
        val first = (0..shape.size - wide).maxByOrNull { i -> (i until i + wide).sumOf { shape[it].toDouble() } } ?: 0
        return first.toDouble() / shape.size
    }
}
