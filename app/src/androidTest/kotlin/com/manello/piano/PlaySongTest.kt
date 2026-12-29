package com.manello.piano

import android.content.pm.PackageManager
import android.net.Uri
import android.util.Log
import android.graphics.Bitmap
import android.media.MediaMetadataRetriever
import com.manello.core.Finish
import com.manello.core.HandLook
import com.manello.core.HandStyle
import com.manello.piano.ui.VideoPlan
import com.manello.piano.ui.VideoShape
import com.manello.piano.ui.VideoState
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performTextReplacement
import androidx.lifecycle.ViewModelProvider
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Rule
import org.junit.Test
import java.io.File

/** Runs the real app on a device: real piano samples, real audio output, real files. */
@OptIn(ExperimentalTestApi::class)
class PlaySongTest {
    @get:Rule val compose = createAndroidComposeRule<MainActivity>()

    private val model get() = ViewModelProvider(compose.activity)[AppModel::class.java]

    /**
     * The test piano is always connected, so the song screen follows it and never stands still.
     * From there on these tests move the clock of the screen themselves.
     */
    private fun waitForVerdict(text: String) {
        compose.mainClock.autoAdvance = false
        val opened = runUntil(30) { model.screen is AppModel.Screen.Playing || model.message != null }
        runUntil(1) { false }
        assertTrue("screen ${model.screen}, message ${model.message}, choice ${model.choice}", opened && model.message == null)
        compose.onNodeWithText(text).assertIsDisplayed()
    }

    private fun open(title: String) {
        compose.onNode(hasSetTextAction()).performTextReplacement(title)
        compose.waitForIdle()
        compose.mainClock.autoAdvance = false
        compose.onNode(hasText(title) and hasClickAction() and !hasSetTextAction()).performClick()
    }

    private fun goHome() {
        compose.runOnUiThread { model.home() }
        runUntil(1) { false }
        compose.mainClock.autoAdvance = true
    }

    @After fun leave() = goHome()

    @Test fun demoPlaysAndTimeMoves() {
        open("Ode to Joy")
        waitForVerdict("Possible")
        compose.runOnUiThread { if (model.isFollowing) model.follow(false) }
        runUntil(1) { false }
        compose.onNodeWithContentDescription("Play").performClick()
        // Includes the wait for the piano sounds, which are slow to unpack on an emulator.
        val end = System.currentTimeMillis() + 60_000
        while (model.time < 2.0 && System.currentTimeMillis() < end) {
            compose.mainClock.advanceTimeByFrame()
            Thread.sleep(16)
        }
        val reached = model.time
        compose.runOnUiThread { model.togglePlay() }
        assertTrue("stuck at $reached", reached >= 2.0)
    }

    @Test fun impossibleSongSaysSo() {
        open("Three Hands Needed")
        waitForVerdict("Not possible")
    }

    @Test fun midiFileOpensAndIsKept() {
        // One bar of a C major chord at 120 beats a minute.
        val track = byteArrayOf(0, 0x90.toByte(), 60, 90, 0, 64, 90, 0, 67, 90, 0x83.toByte(), 0, 60, 0, 0, 64, 0, 0, 67, 0, 0, 0xFF.toByte(), 0x2F, 0)
        val file = File(compose.activity.cacheDir, "My test chord.mid")
        file.writeBytes("MThd".toByteArray() + byteArrayOf(0, 0, 0, 6, 0, 0, 0, 1, 0, 96) + "MTrk".toByteArray() + byteArrayOf(0, 0, 0, track.size.toByte()) + track)
        compose.runOnUiThread { model.open(Uri.fromFile(file)) }
        waitForVerdict("Possible")
        goHome()
        // Further down on a small screen, so look for it.
        compose.onNode(hasSetTextAction()).performTextReplacement("test chord")
        compose.waitUntilAtLeastOneExists(hasText("My test chord"), 5_000)
        assertEquals("My test chord", model.yours.first().title)
        compose.runOnUiThread { model.remove(model.yours.first().id) }
    }

    /** Android has its own XML parser, so this can fail here while it passes on a computer. */
    @Test fun sheetMusicOpens() {
        val file = File(compose.activity.cacheDir, "sheet.musicxml")
        file.writeText(
            """<?xml version="1.0" encoding="UTF-8" standalone="no"?>
            <!DOCTYPE score-partwise PUBLIC "-//Recordare//DTD MusicXML 4.0 Partwise//EN" "http://www.musicxml.org/dtds/partwise.dtd">
            <score-partwise version="4.0"><work><work-title>Sheet &amp; song</work-title></work>
            <part-list><score-part id="P1"><part-name>Piano</part-name></score-part></part-list>
            <part id="P1"><measure number="1"><attributes><divisions>1</divisions><time><beats>4</beats><beat-type>4</beat-type></time><staves>2</staves></attributes>
            <note><pitch><step>F</step><alter>1</alter><octave>4</octave></pitch><duration>4</duration><staff>1</staff></note>
            <backup><duration>4</duration></backup>
            <note><pitch><step>D</step><octave>3</octave></pitch><duration>4</duration><staff>2</staff></note></measure></part></score-partwise>""",
        )
        compose.runOnUiThread { model.open(Uri.fromFile(file)) }
        waitForVerdict("Possible")
        compose.onNodeWithText("Sheet & song").assertIsDisplayed()
        val notes = (model.screen as AppModel.Screen.Playing).song.analysis.song.notes
        assertEquals(listOf(50, 66), notes.map { it.pitch }.sorted())
        compose.runOnUiThread { model.remove(model.yours.first().id) }
    }

    @Test fun brokenFileShowsAMessage() {
        val file = File(compose.activity.cacheDir, "broken.mid").apply { writeText("not music") }
        compose.runOnUiThread { model.open(Uri.fromFile(file)) }
        compose.waitUntilAtLeastOneExists(hasText("Can't open this file"), 10_000)
        compose.onNodeWithText("OK").performClick()
        compose.onNodeWithText("Open a file").assertIsDisplayed()
    }

    /** Screens that never stand still would keep the test waiting, so it moves their clock itself. */
    private fun runUntil(seconds: Int, done: () -> Boolean): Boolean {
        val end = System.currentTimeMillis() + seconds * 1000
        while (System.currentTimeMillis() < end) {
            compose.mainClock.advanceTimeByFrame()
            Thread.sleep(16)
            if (done()) return true
        }
        return false
    }

    /** Goes to a place that the computer that runs the tests can read. */
    /** Writes a small copy into the log: a newer Android lets nobody read the files of an app from outside. */
    private fun keep(name: String, frame: Bitmap) {
        val part = 720.0 / maxOf(frame.width, frame.height)
        val small = Bitmap.createScaledBitmap(frame, (frame.width * part).toInt(), (frame.height * part).toInt(), true)
        val bytes = java.io.ByteArrayOutputStream().also { small.compress(Bitmap.CompressFormat.JPEG, 80, it) }.toByteArray()
        android.util.Base64.encodeToString(bytes, android.util.Base64.NO_WRAP).chunked(3000).forEach { Log.i("Manello", "PIC $name $it") }
    }

    private fun picture(name: String) {
        runUntil(1) { false }
        InstrumentationRegistry.getInstrumentation().uiAutomation.executeShellCommand("screencap -p /sdcard/$name.png")
            .let { android.os.ParcelFileDescriptor.AutoCloseInputStream(it).use { out -> out.readBytes() } }
    }

    @Test fun aConnectedPianoMovesTheHands() {
        val phone = compose.activity.packageManager
        assumeTrue("This device has no MIDI", phone.hasSystemFeature(PackageManager.FEATURE_MIDI))
        compose.mainClock.autoAdvance = false
        compose.runOnUiThread { model.freePlay() }
        assertTrue("no piano found", runUntil(20) { model.piano != null })
        assertTrue("keys ${model.held.keys}", runUntil(20) { model.held.size == 4 })
        val fingers = model.held.toSortedMap().values.map { "${it.hand}${it.finger}" }
        assertEquals(listOf("RIGHT1", "RIGHT2", "RIGHT5"), fingers.drop(1))
        assertTrue(fingers[0].startsWith("LEFT"))
        picture("free-play")
    }

    @Test fun theSongFollowsThePlayer() {
        open("Ode to Joy")
        waitForVerdict("Possible")
        // Let the chord of the test piano pass first. It would count as playing along.
        runUntil(6) { model.held.size == 4 }
        compose.runOnUiThread {
            if (!model.isFollowing) model.follow(true)
            model.seek(0.0)
        }
        assertTrue(runUntil(5) { 64 in model.wanted })
        // It waits for as long as the player does.
        runUntil(2) { false }
        assertTrue("went on alone to ${model.time}", model.time < 0.1)
        for (step in 0 until 6) {
            val keys = model.wanted
            compose.runOnUiThread { keys.forEach(model::press) }
            runUntil(1) { model.wanted != keys && model.wanted.isNotEmpty() }
            compose.runOnUiThread { keys.forEach(model::lift) }
        }
        assertTrue("only at ${model.time}", runUntil(5) { model.time > 2 })
        picture("follow")
    }

    @Test fun handsPlayAFamousPiece() {
        val began = System.currentTimeMillis()
        open("Fantaisie-Impromptu")
        waitForVerdict("Possible")
        Log.i("Manello", "Fantaisie-Impromptu opened in ${System.currentTimeMillis() - began} ms")
        compose.runOnUiThread { if (model.isFollowing) model.follow(false) }
        for ((i, second) in listOf(12.0, 14.03, 30.0).withIndex()) {
            compose.runOnUiThread { model.seek(second) }
            picture("fantaisie-$i")
        }
    }

    @Test fun theHardestPieceOpensAndPlays() {
        val began = System.currentTimeMillis()
        open("La Campanella")
        waitForVerdict("Possible")
        Log.i("Manello", "La Campanella opened in ${System.currentTimeMillis() - began} ms")
        compose.runOnUiThread { if (model.isFollowing) model.follow(false) }
        for ((i, second) in listOf(6.0, 131.0, 240.0).withIndex()) {
            compose.runOnUiThread { model.seek(second) }
            Log.i("Manello", "At $second")
            picture("campanella-$i")
        }
    }

    @Test fun aPhoneOnItsSideShowsBothHands() {
        open("Für Elise")
        waitForVerdict("Possible")
        compose.runOnUiThread { if (model.isFollowing) model.follow(false) }
        compose.onNodeWithContentDescription("Turn the screen").performClick()
        runUntil(4) { false }
        for ((i, second) in listOf(2.0, 39.0, 121.7).withIndex()) {
            compose.runOnUiThread { model.seek(second) }
            picture("wide-$i")
        }
        compose.onNodeWithContentDescription("Options").performClick()
        picture("wide-options")
        compose.onNodeWithContentDescription("Close").performClick()
        runUntil(1) { false }
        compose.onNodeWithContentDescription("Turn the screen").performClick()
        runUntil(3) { false }
    }

    /** Films a few seconds and looks at the film. */
    private fun film(title: String, name: String, plan: VideoPlan, look: HandLook) {
        open(title)
        waitForVerdict("Possible")
        assertTrue("no piano sounds", runUntil(60) { model.isReady })
        compose.runOnUiThread {
            if (model.isFollowing) model.follow(false)
            model.look.changeHands(look)
            model.makeVideo(plan)
        }
        assertTrue("still ${model.studio.state}", runUntil(240) { model.studio.state !is VideoState.Making })
        val state = model.studio.state
        assertTrue("failed: ${(state as? VideoState.Failed)?.reason}", state is VideoState.Ready && state.isInGallery)
        picture("video-$name-done")
        val file = File(File(compose.activity.cacheDir, "videos"), (state as VideoState.Ready).name)
        val reader = MediaMetadataRetriever()
        reader.setDataSource(file.path)
        val length = reader.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)!!.toInt() / 1000.0
        assertEquals(plan.to - plan.from + VideoMaker.LEAD + VideoMaker.CUT_TAIL, length, 0.3)
        assertEquals("yes", reader.extractMetadata(MediaMetadataRetriever.METADATA_KEY_HAS_AUDIO))
        for ((i, at) in listOf(0.8, 2.0, 2.6, 3.2, 3.8).withIndex()) {
            val frame = reader.getFrameAtTime((at * 1e6).toLong(), MediaMetadataRetriever.OPTION_CLOSEST)!!
            Log.i("Manello", "Film $name is ${frame.width} by ${frame.height}, $length s, ${file.length() / 1000} kB")
            assertEquals(plan.shape.width / plan.shape.height.toDouble(), frame.width / frame.height.toDouble(), 0.01)
            keep("film-$name-$i.png", frame)
            // The keys, and the skin of the hands on and below them.
            val low = (0 until 100).flatMap { x -> (50 until 95).map { y -> frame.getPixel(frame.width * x / 100, frame.height * y / 100) } }
            assertTrue("no picture", low.toSet().size > 100)
            val skin = low.count { android.graphics.Color.red(it) > 150 && android.graphics.Color.red(it) - android.graphics.Color.blue(it) in 35..120 }
            assertTrue("no hands: $skin", skin > 20)
        }
        reader.release()
        compose.runOnUiThread {
            model.studio.close()
            model.look.changeHands(HandLook())
        }
    }

    @Test fun aVideoForAPhone() = film("Midnight Carousel", "tall", VideoPlan(VideoShape.TALL, 0.0, 2.0, isSmooth = false), HandLook())

    @Test fun aWideVideoWithSheetMusic() = film("Canon in D", "wide", VideoPlan(VideoShape.WIDE, 12.0, 14.0, hasSheet = true, isSmooth = false), HandLook(HandStyle.ANIME, 1))

    /** One hand passes over the other here and rises above the keys. */
    @Test fun aVideoOfCrossedHands() = film("Rhapsody in B minor, Op. 79 No. 1", "crossed", VideoPlan(VideoShape.TALL, 235.6, 237.6, isSmooth = false), HandLook())

    @Test fun playingBecomesSheetMusic() {
        compose.mainClock.autoAdvance = false
        compose.runOnUiThread { model.freePlay() }
        runUntil(3) { false }
        compose.onNodeWithText("Write sheet music").performClick()
        val tune = listOf(60, 62, 64, 65, 67, 67, 64, 60)
        for ((i, key) in tune.withIndex()) {
            compose.runOnUiThread { model.press(key) }
            runUntil(1) { false }
            compose.runOnUiThread { model.lift(key) }
            if (i % 2 == 1) compose.runOnUiThread { model.press(48) }
            Thread.sleep(80)
            if (i % 2 == 1) compose.runOnUiThread { model.lift(48) }
        }
        assertTrue(runUntil(5) { model.recorder.sheet.written.notes.count { it.note.pitch in tune } >= tune.size })
        picture("writing")
        compose.onNodeWithText("Done").performClick()
        runUntil(1) { false }
        compose.onNodeWithText("Save").performClick()
        waitForVerdict("Possible")
        assertEquals("My music", (model.screen as AppModel.Screen.Playing).song.title)
        picture("written")
        compose.runOnUiThread { model.remove(model.yours.first().id) }
    }

    @Test fun backgroundMusicPlaysOnTheHomeScreenOnly() {
        assertTrue(runUntil(60) { model.look.pieces.isNotEmpty() && model.isReady })
        compose.runOnUiThread { model.look.chooseMusic("gymnopedie-1") }
        assertTrue("no music", runUntil(20) { model.music.isSounding })
        open("Ode to Joy")
        waitForVerdict("Possible")
        assertTrue("music goes on in a piece", runUntil(5) { !model.music.isSounding })
        compose.runOnUiThread { model.look.chooseMusic(BackgroundMusic.OFF) }
    }

    @Test fun homeAndBackgrounds() {
        picture("home")
        compose.mainClock.autoAdvance = true
        compose.onNodeWithContentDescription("Hands, picture and music").performClick()
        // The hands in the preview never rest.
        compose.mainClock.autoAdvance = false
        // Loading the sounds keeps a slow computer busy.
        assertTrue("no piano sounds", runUntil(60) { model.isReady })
        for (style in HandStyle.entries) {
            compose.runOnUiThread { model.look.changeHands(HandLook(style, 0)) }
            runUntil(2) { false }
            picture("hands-${style.name.lowercase()}")
        }
        compose.runOnUiThread { model.look.changeHands(HandLook(HandStyle.GLAM, 3, 2, Finish.GALAXY)) }
        picture("hands-galaxy")
        compose.runOnUiThread { model.look.changeHands(HandLook()) }
        compose.onNodeWithText("Picture").performClick()
        runUntil(1) { false }
        compose.mainClock.autoAdvance = true
        compose.onNodeWithTag("pictures").performScrollToNode(hasText("Candlelight"))
        compose.onNodeWithText("Candlelight").performClick()
        assertEquals("candles", model.picture)
        picture("look")
        compose.runOnUiThread { model.choosePicture(Pictures.AUTO) }
    }

    @Test fun freePlayOpens() {
        compose.mainClock.autoAdvance = false
        compose.runOnUiThread { model.freePlay() }
        runUntil(1) { false }
        compose.onAllNodesWithText("Play the piano").onFirst().assertIsDisplayed()
    }
}
