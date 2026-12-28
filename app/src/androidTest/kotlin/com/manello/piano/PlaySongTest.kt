package com.manello.piano

import android.net.Uri
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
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

    @Test fun demoPlaysAndTimeMoves() {
        compose.onNodeWithText("Ode to Joy").performClick()
        compose.waitUntilAtLeastOneExists(hasText("Possible"), 30_000)
        // The screen redraws for as long as the song is open, so drive the clock by hand.
        compose.mainClock.autoAdvance = false
        compose.onNodeWithContentDescription("Play").performClick()
        val end = System.currentTimeMillis() + 15_000
        while (model.time < 2.0 && System.currentTimeMillis() < end) {
            compose.mainClock.advanceTimeByFrame()
            Thread.sleep(16)
        }
        assertTrue("stuck at ${model.time}", model.time >= 2.0)
    }

    @Test fun impossibleSongSaysSo() {
        compose.onNodeWithText("Three Hands Needed").performClick()
        compose.waitUntilAtLeastOneExists(hasText("Not possible"), 30_000)
    }

    @Test fun midiFileOpensAndIsKept() {
        // One bar of a C major chord at 120 beats a minute.
        val track = byteArrayOf(0, 0x90.toByte(), 60, 90, 0, 64, 90, 0, 67, 90, 0x83.toByte(), 0, 60, 0, 0, 64, 0, 0, 67, 0, 0, 0xFF.toByte(), 0x2F, 0)
        val file = File(compose.activity.cacheDir, "My test chord.mid")
        file.writeBytes("MThd".toByteArray() + byteArrayOf(0, 0, 0, 6, 0, 0, 0, 1, 0, 96) + "MTrk".toByteArray() + byteArrayOf(0, 0, 0, track.size.toByte()) + track)
        compose.runOnUiThread { model.open(Uri.fromFile(file)) }
        compose.waitUntilAtLeastOneExists(hasText("Possible"), 30_000)
        compose.runOnUiThread { model.home() }
        compose.waitUntilAtLeastOneExists(hasText("My test chord"), 5_000)
        assertEquals("My test chord", model.yours.first().title)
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
