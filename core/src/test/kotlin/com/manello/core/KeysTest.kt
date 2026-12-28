package com.manello.core

import org.junit.Assert.assertEquals
import org.junit.Test
import java.io.File

class KeysTest {
    private fun keys(id: String) = MidiReader.read(File("../app/src/main/assets/songs/$id.mid").readBytes(), id).keySpans().map { it.name }

    @Test fun `the key is named as its composer named it`() {
        val named = mapOf(
            "fur-elise" to "A minor", "moonlight-1" to "C♯ minor", "sonata-k545" to "C major", "nocturne-9-1" to "B♭ minor", "nocturne-9-2" to "E♭ major",
            "arabesque-1" to "E major", "pathetique-1" to "C minor", "raindrop" to "D♭ major", "invention-4" to "D minor", "prelude-e-minor" to "E minor",
        )
        for ((id, name) in named) assertEquals(id, name, keys(id).first())
    }

    @Test fun `a key that is not clear has no name`() {
        // The middle of this waltz is in D flat major, but ends on the way back.
        assertEquals(listOf("E♭ major", null, "E♭ major"), keys("grande-valse"))
        // A file without a key signature says C major, whatever its notes are.
        val notes = listOf(57, 61, 64, 68, 66, 61, 57).mapIndexed { i, p -> Note(p, i * 1.0, i + 1.0) }
        assertEquals(listOf(null), Song("", notes, emptyList(), listOf(Measure(0.0, 4.0, 4, 4, 0)), TempoMap(emptyList())).keySpans().map { it.name })
    }
}
