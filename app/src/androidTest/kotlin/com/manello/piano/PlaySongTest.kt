package com.manello.piano

import android.content.pm.PackageManager
import android.net.Uri
import android.util.Log
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasScrollToNodeAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import androidx.lifecycle.ViewModelProvider
import androidx.test.platform.app.InstrumentationRegistry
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

    private fun waitForVerdict(text: String) = try {
        compose.waitUntilAtLeastOneExists(hasText(text), 30_000)
    } catch (e: Throwable) {
        throw AssertionError("No \"$text\" on screen ${model.screen}, message ${model.message}, choice ${model.choice}", e)
    }

    private fun open(title: String) {
        compose.onNode(hasScrollToNodeAction()).performScrollToNode(hasText(title))
        compose.onNodeWithText(title).performClick()
    }

    @Test fun demoPlaysAndTimeMoves() {
        open("Ode to Joy")
        waitForVerdict("Possible")
        compose.runOnUiThread { if (model.isFollowing) model.follow(false) }
        // The screen redraws for as long as the song plays, so drive the clock by hand.
        compose.mainClock.autoAdvance = false
        compose.onNodeWithContentDescription("Play").performClick()
        // Includes the wait for the piano sounds, which are slow to unpack on an emulator.
        val end = System.currentTimeMillis() + 60_000
        while (model.time < 2.0 && System.currentTimeMillis() < end) {
            compose.mainClock.advanceTimeByFrame()
            Thread.sleep(16)
        }
        val reached = model.time
        compose.runOnUiThread { model.togglePlay() }
        compose.mainClock.autoAdvance = true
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
        compose.runOnUiThread { model.home() }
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
        compose.waitUntilAtLeastOneExists(hasText("Sheet & song"), 30_000)
        waitForVerdict("Possible")
        val notes = (model.screen as AppModel.Screen.Playing).song.analysis.song.notes
        assertEquals(listOf(50, 66), notes.map { it.pitch }.sorted())
        compose.runOnUiThread { model.remove(model.yours.first().id) }
    }

    @Test fun brokenFileShowsAMessage() {
        val file = File(compose.activity.cacheDir, "broken.mid").apply { writeText("not music") }
        compose.runOnUiThread { model.open(Uri.fromFile(file)) }
        compose.waitUntilAtLeastOneExists(hasText("Can't open this file"), 10_000)
        compose.onNodeWithText("OK").performClick()
        compose.onNodeWithText("Open MIDI or sheet music").assertIsDisplayed()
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
        compose.mainClock.autoAdvance = false
        compose.runOnUiThread { if (!model.isFollowing) model.follow(true) }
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
        compose.runOnUiThread { model.follow(false) }
    }

    @Test fun handsPlayAFamousPiece() {
        val began = System.currentTimeMillis()
        open("Fantaisie-Impromptu")
        waitForVerdict("Possible")
        Log.i("Manello", "Fantaisie-Impromptu opened in ${System.currentTimeMillis() - began} ms")
        compose.mainClock.autoAdvance = false
        compose.runOnUiThread { if (model.isFollowing) model.follow(false) }
        for ((i, second) in listOf(12.0, 14.03, 30.0).withIndex()) {
            compose.runOnUiThread { model.seek(second) }
            picture("fantaisie-$i")
        }
        compose.runOnUiThread { model.home() }
        compose.mainClock.autoAdvance = true
    }

    @Test fun freePlayOpens() {
        compose.mainClock.autoAdvance = false
        compose.runOnUiThread { model.freePlay() }
        runUntil(1) { false }
        compose.onAllNodesWithText("Play the piano").onFirst().assertIsDisplayed()
    }
}
