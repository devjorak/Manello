package com.manello.piano

import android.content.res.AssetManager
import android.graphics.Bitmap
import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaFormat
import android.media.MediaMuxer
import android.opengl.GLES20
import android.opengl.GLUtils
import android.util.Log
import androidx.compose.ui.graphics.asImageBitmap
import com.manello.core.Player
import com.manello.piano.ui.GlProgram
import com.manello.piano.ui.GlScreen
import com.manello.piano.ui.HandsPainter
import com.manello.piano.ui.LoadedSong
import com.manello.piano.ui.VideoPicture
import com.manello.piano.ui.VideoPlan
import java.io.File
import java.io.IOException
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.FloatBuffer

/**
 * Films a song without showing it: draws every picture, plays every note, and writes an MP4.
 * Works on one thread from start to end, and faster or slower than the music.
 */
class VideoMaker(
    private val assets: AssetManager, private val plan: VideoPlan, private val song: LoadedSong, private val piano: Player, private val speed: Double,
    private val volume: Float, private val paint: (Int, Int) -> VideoPicture,
) {
    private val end = song.analysis.song.duration
    private val isWhole = plan.to >= end - 0.05
    private val first = plan.from - LEAD * speed
    private val length = (plan.to - first) / speed + if (isWhole) TAIL else CUT_TAIL

    private class Packet(val data: ByteBuffer, val info: MediaCodec.BufferInfo)

    /** Writes to [file]. [progress] hears a part from 0 to 1, and gives false to stop. Returns false when it was stopped. */
    fun make(file: File, progress: (Float) -> Boolean): Boolean {
        val (soundFormat, sound) = sound()
        val rate = if (plan.isSmooth) 60 else 30
        val encoder = MediaCodec.createEncoderByType(MediaFormat.MIMETYPE_VIDEO_AVC)
        var muxer: MediaMuxer? = null
        var isMuxing = false
        try {
            val (w, h) = configure(encoder, rate)
            val surface = encoder.createInputSurface()
            encoder.start()
            val film = try {
                Film(assets, paint(w, h), GlScreen(surface, 0, isForVideo = true))
            } catch (e: RuntimeException) {
                surface.release()
                throw e
            }
            try {
                val out = MediaMuxer(file.path, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)
                muxer = out
                var pictureTrack = -1
                var soundTrack = -1
                var nextSound = 0
                val info = MediaCodec.BufferInfo()

                fun soundUntil(time: Long) {
                    while (nextSound < sound.size && sound[nextSound].info.presentationTimeUs <= time) sound[nextSound++].let { out.writeSampleData(soundTrack, it.data, it.info) }
                }

                /** Moves finished pictures into the file. At the [last] one it waits for all of them. */
                fun drain(last: Boolean) {
                    val giveUp = System.nanoTime() + PATIENCE
                    while (true) {
                        val i = encoder.dequeueOutputBuffer(info, if (last) 10_000 else 0)
                        if (i == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
                            pictureTrack = out.addTrack(encoder.outputFormat)
                            soundTrack = out.addTrack(soundFormat)
                            out.start()
                            isMuxing = true
                        } else if (i >= 0) {
                            val data = encoder.getOutputBuffer(i)!!
                            if (info.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG == 0 && info.size > 0) {
                                soundUntil(info.presentationTimeUs)
                                out.writeSampleData(pictureTrack, data, info)
                            }
                            encoder.releaseOutputBuffer(i, false)
                            if (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) return
                        } else if (!last) return
                        if (last && System.nanoTime() > giveUp) throw IOException("The video encoder stopped answering")
                    }
                }

                val count = Math.ceil(length * rate).toInt()
                for (i in 0 until count) {
                    if (!progress(i / count.toFloat())) return false
                    val since = i / rate.toDouble()
                    film.show(first + since * speed, since, i * 1_000_000_000L / rate)
                    drain(false)
                }
                encoder.signalEndOfInputStream()
                drain(true)
                soundUntil(Long.MAX_VALUE)
                progress(1f)
                return true
            } finally {
                film.close()
                surface.release()
            }
        } finally {
            try {
                encoder.stop()
            } catch (never: IllegalStateException) {
                // It did not start.
            }
            encoder.release()
            try {
                if (isMuxing) muxer?.stop()
            } catch (empty: IllegalStateException) {
                Log.w("Manello", "The video was cut short", empty)
            }
            muxer?.release()
        }
    }

    /** Full size where the phone can do it, or else a step smaller. */
    private fun configure(encoder: MediaCodec, rate: Int): Pair<Int, Int> {
        val can = encoder.codecInfo.getCapabilitiesForType(MediaFormat.MIMETYPE_VIDEO_AVC).videoCapabilities
        for (part in listOf(1.0, 2 / 3.0, 0.5)) {
            val w = Math.round(plan.shape.width * part / 2).toInt() * 2
            val h = Math.round(plan.shape.height * part / 2).toInt() * 2
            if (part > 0.5 && !can.isSizeSupported(w, h)) continue
            val format = MediaFormat.createVideoFormat(MediaFormat.MIMETYPE_VIDEO_AVC, w, h)
            format.setInteger(MediaFormat.KEY_COLOR_FORMAT, MediaCodecInfo.CodecCapabilities.COLOR_FormatSurface)
            format.setInteger(MediaFormat.KEY_BIT_RATE, can.bitrateRange.clamp((w * h * 5.5 * if (rate > 30) 1.5 else 1.0).toInt()))
            format.setInteger(MediaFormat.KEY_FRAME_RATE, rate)
            format.setInteger(MediaFormat.KEY_I_FRAME_INTERVAL, 1)
            try {
                encoder.configure(format, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
                return w to h
            } catch (e: Exception) {
                if (part == 0.5) throw e
                Log.w("Manello", "No video of $w by $h", e)
                encoder.reset()
            }
        }
        error("unreachable")
    }

    /** Plays the part into memory and packs it as AAC, which stays small. */
    private fun sound(): Pair<MediaFormat, List<Packet>> {
        val written = song.analysis.song
        piano.load(song.analysis.fingering.notes, written.pedals)
        piano.speed = speed
        piano.volume = volume
        piano.seek(maxOf(0.0, first))
        piano.play()
        val rate = AudioEngine.RATE
        val total = (length * rate).toLong()
        val silent = (maxOf(0.0, -first) / speed * rate).toLong()
        val fadeIn = if (first > 0) rate / 2 else 0
        val fadeOut = (rate * if (isWhole) 0.8 else CUT_TAIL + 0.3).toLong()

        val format = MediaFormat.createAudioFormat(MediaFormat.MIMETYPE_AUDIO_AAC, rate, 2)
        format.setInteger(MediaFormat.KEY_AAC_PROFILE, MediaCodecInfo.CodecProfileLevel.AACObjectLC)
        format.setInteger(MediaFormat.KEY_BIT_RATE, 192_000)
        val encoder = MediaCodec.createEncoderByType(MediaFormat.MIMETYPE_AUDIO_AAC)
        try {
            encoder.configure(format, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
            encoder.start()
            val packets = ArrayList<Packet>()
            var made: MediaFormat? = null
            val info = MediaCodec.BufferInfo()
            var at = 0L
            var isFed = false
            var giveUp = System.nanoTime() + PATIENCE
            while (true) {
                if (System.nanoTime() > giveUp) throw IOException("The sound encoder stopped answering")
                if (!isFed) {
                    val i = encoder.dequeueInputBuffer(5_000)
                    if (i >= 0) {
                        val buffer = encoder.getInputBuffer(i)!!.order(ByteOrder.nativeOrder())
                        buffer.clear()
                        val n = minOf(total - at, minOf(buffer.remaining() / 4, 1024).toLong()).toInt()
                        // The silence before the song is as long as its first notes take to fall.
                        val quiet = (silent - at).coerceIn(0, n.toLong()).toInt()
                        val block = FloatArray((n - quiet) * 2)
                        if (block.isNotEmpty()) piano.render(block)
                        for (k in 0 until n) {
                            val fade = minOf(1f, if (fadeIn == 0) 1f else (at + k) / fadeIn.toFloat(), (total - at - k) / fadeOut.toFloat())
                            for (side in 0..1) {
                                val v = (if (k < quiet) 0f else block[(k - quiet) * 2 + side]) * fade
                                buffer.putShort((v.coerceIn(-1f, 1f) * 32_767).toInt().toShort())
                            }
                        }
                        val time = at * 1_000_000 / rate
                        at += n
                        isFed = at >= total
                        encoder.queueInputBuffer(i, 0, n * 4, time, if (isFed) MediaCodec.BUFFER_FLAG_END_OF_STREAM else 0)
                        giveUp = System.nanoTime() + PATIENCE
                    }
                }
                val o = encoder.dequeueOutputBuffer(info, if (isFed) 5_000 else 0)
                if (o == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) made = encoder.outputFormat
                if (o < 0) continue
                if (info.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG == 0 && info.size > 0) {
                    val data = ByteBuffer.allocateDirect(info.size)
                    data.put(encoder.getOutputBuffer(o)!!.apply { position(info.offset).limit(info.offset + info.size) })
                    data.flip()
                    packets += Packet(data, MediaCodec.BufferInfo().apply { set(0, info.size, maxOf(0, info.presentationTimeUs), info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM.inv()) })
                }
                encoder.releaseOutputBuffer(o, false)
                if (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) break
            }
            return made!! to packets
        } finally {
            encoder.release()
        }
    }

    /** Puts the layers of a picture together: the stage, the hands, and the numbers on them. */
    private class Film(assets: AssetManager, private val picture: VideoPicture, private val screen: GlScreen) {
        private val w = picture.width
        private val h = picture.height
        private val low = h - picture.keyTop
        private val reach = h - picture.handTop
        private val stage = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        private val numbers = Bitmap.createBitmap(w, low, Bitmap.Config.ARGB_8888)
        private val hands = HandsPainter(assets)
        private val quad = GlProgram(
            "attribute vec2 place; uniform vec4 box; uniform float flip; varying vec2 at;\n" +
                "void main() { at = vec2(place.x, mix(place.y, 1.0 - place.y, flip)); gl_Position = vec4(mix(box.xy, box.zw, place), 0.0, 1.0); }",
            "precision mediump float; uniform sampler2D layer; varying vec2 at; void main() { gl_FragColor = texture2D(layer, at); }",
        )
        private val corners: FloatBuffer = ByteBuffer.allocateDirect(32).order(ByteOrder.nativeOrder()).asFloatBuffer().apply { put(floatArrayOf(0f, 0f, 1f, 0f, 0f, 1f, 1f, 1f)).flip() }
        private val textures = IntArray(3)
        private val frameBuffer = IntArray(1)
        private val depth = IntArray(1)

        init {
            GLES20.glGenTextures(3, textures, 0)
            for (t in textures) {
                GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, t)
                GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_MIN_FILTER, GLES20.GL_LINEAR)
                GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_MAG_FILTER, GLES20.GL_LINEAR)
                GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_WRAP_S, GLES20.GL_CLAMP_TO_EDGE)
                GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_WRAP_T, GLES20.GL_CLAMP_TO_EDGE)
            }
            // The hands are drawn twice as big, because a video has no other way to smooth their edges.
            GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, textures[1])
            GLES20.glTexImage2D(GLES20.GL_TEXTURE_2D, 0, GLES20.GL_RGBA, w * 2, reach * 2, 0, GLES20.GL_RGBA, GLES20.GL_UNSIGNED_BYTE, null)
            GLES20.glGenRenderbuffers(1, depth, 0)
            GLES20.glBindRenderbuffer(GLES20.GL_RENDERBUFFER, depth[0])
            GLES20.glRenderbufferStorage(GLES20.GL_RENDERBUFFER, GLES20.GL_DEPTH_COMPONENT16, w * 2, reach * 2)
            GLES20.glGenFramebuffers(1, frameBuffer, 0)
            GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, frameBuffer[0])
            GLES20.glFramebufferTexture2D(GLES20.GL_FRAMEBUFFER, GLES20.GL_COLOR_ATTACHMENT0, GLES20.GL_TEXTURE_2D, textures[1], 0)
            GLES20.glFramebufferRenderbuffer(GLES20.GL_FRAMEBUFFER, GLES20.GL_DEPTH_ATTACHMENT, GLES20.GL_RENDERBUFFER, depth[0])
            check(GLES20.glCheckFramebufferStatus(GLES20.GL_FRAMEBUFFER) == GLES20.GL_FRAMEBUFFER_COMPLETE) { "No room to draw the hands" }
        }

        fun show(time: Double, since: Double, nano: Long) {
            picture.draw(stage.asImageBitmap(), time, since)
            upload(0, stage)
            val frame = picture.hands(time)
            if (frame != null) {
                picture.drawNumbers(numbers.asImageBitmap(), time)
                upload(2, numbers)
                GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, frameBuffer[0])
                GLES20.glViewport(0, 0, w * 2, reach * 2)
                GLES20.glClearColor(0f, 0f, 0f, 0f)
                GLES20.glClear(GLES20.GL_COLOR_BUFFER_BIT)
                val twice = com.manello.piano.ui.HandsFrame(frame.look, frame.left, frame.scaleX * 2, frame.scaleY * 2, frame.front * 2, frame.hands)
                hands.draw(twice, w * 2, reach * 2, since.toFloat())
            }
            GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, 0)
            GLES20.glViewport(0, 0, w, h)
            GLES20.glClearColor(0f, 0f, 0f, 1f)
            GLES20.glClear(GLES20.GL_COLOR_BUFFER_BIT)
            layer(0, 1f, 1f)
            if (frame != null) {
                layer(1, -1 + 2f * reach / h, 0f)
                layer(2, -1 + 2f * low / h, 1f)
            }
            screen.show(nano)
        }

        private fun upload(i: Int, bitmap: Bitmap) {
            GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, textures[i])
            GLUtils.texImage2D(GLES20.GL_TEXTURE_2D, 0, bitmap, 0)
        }

        /** Lays a texture over the full width, from the bottom up to [top]. Bitmaps begin with their top line, so they need a [flip]. */
        private fun layer(i: Int, top: Float, flip: Float) {
            GLES20.glUseProgram(quad.id)
            GLES20.glDisable(GLES20.GL_DEPTH_TEST)
            GLES20.glDisable(GLES20.GL_CULL_FACE)
            GLES20.glEnable(GLES20.GL_BLEND)
            GLES20.glBlendFunc(GLES20.GL_ONE, GLES20.GL_ONE_MINUS_SRC_ALPHA)
            GLES20.glBindBuffer(GLES20.GL_ARRAY_BUFFER, 0)
            GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, textures[i])
            val at = GLES20.glGetAttribLocation(quad.id, "place")
            GLES20.glEnableVertexAttribArray(at)
            GLES20.glVertexAttribPointer(at, 2, GLES20.GL_FLOAT, false, 0, corners)
            GLES20.glUniform4f(quad.uniform("box"), -1f, -1f, 1f, top)
            GLES20.glUniform1f(quad.uniform("flip"), flip)
            GLES20.glDrawArrays(GLES20.GL_TRIANGLE_STRIP, 0, 4)
        }

        fun close() {
            screen.close()
            stage.recycle()
            numbers.recycle()
        }
    }

    companion object {
        /** Seconds before the first note, for it to fall. */
        const val LEAD = 1.5

        /** Seconds for the last note to ring, at the end of the song and in the middle. */
        const val TAIL = 2.5
        const val CUT_TAIL = 0.7
        private const val PATIENCE = 20_000_000_000L
    }
}
