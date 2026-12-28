package com.manello.piano

import android.net.Uri
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasScrollAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import androidx.lifecycle.ViewModelProvider
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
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
        compose.onNode(hasScrollAction()).performScrollToNode(hasText(title))
        compose.onNodeWithText(title).performClick()
    }

    @Test fun demoPlaysAndTimeMoves() {
        open("Ode to Joy")
        waitForVerdict("Possible")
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

    @Test fun freePlayOpens() {
        compose.onNodeWithText("Play the piano").performClick()
        compose.waitUntilAtLeastOneExists(hasContentDescription("Higher keys"), 5_000)
    }
}
