package com.manello.piano

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.manello.core.Analyzer
import com.manello.core.Hand
import com.manello.core.HandSize
import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class SongsTest {
    private val songs = Songs(ApplicationProvider.getApplicationContext<Context>().assets)

    /** A stored fingering that breaks a limit is thrown away, so the same plan coming back means that it held. */
    @Test fun `every song that comes with the app can be played`() {
        val included = songs.sections.drop(1).flatMap { it.rows }
        assertTrue(included.size > 330)
        assertEquals(included.size, included.map { it.id }.toSet().size)
        for (row in included) {
            val song = songs.open(row.id)
            assertEquals(row.title, song.title)
            assertEquals(row.title, Hand.entries.toSet(), song.notes.map { it.writtenFor }.toSet())
            val plan = songs.plan(row.id)
            val analysis = Analyzer.analyze(song, HandSize.MEDIUM, plan)
            assertTrue("${row.title}: ${analysis.verdict}", analysis.canPlay)
            assertSame("${row.title}: the stored fingering is out of date", plan, analysis.plan)
        }
    }

    @Test fun `every song names its typesetter and licence`() {
        for (line in songs.credits().lines()) assertTrue(line, "Typeset by " in line && (", CC" in line || ", Public Domain" in line) && ("mutopiaproject.org" in line || "noctavepiano.com" in line || "zenodo.org" in line))
    }
}
