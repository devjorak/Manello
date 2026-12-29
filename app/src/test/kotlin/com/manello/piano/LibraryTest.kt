package com.manello.piano

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.manello.core.HandSize
import com.manello.core.Plan
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class LibraryTest {
    private val context = ApplicationProvider.getApplicationContext<Context>()
    private val library = Library(context)

    @Test fun `opening a file again finds the song that is already there`() {
        val first = library.add("Waltz", "waltz.mid", setOf(0, 1), byteArrayOf(1, 2, 3))
        val other = library.add("Polka", "polka.mid", setOf(0), byteArrayOf(4))
        assertEquals(first.id, library.add("Waltz", "waltz.mid", setOf(0, 1), byteArrayOf(1, 2, 3)).id)
        assertEquals("the last opened comes first", listOf(first.id, other.id), library.entries().map { it.id })
        // Another version of the file, or other parts of it, is something else.
        assertNotEquals(first.id, library.add("Waltz", "waltz.mid", setOf(0, 1), byteArrayOf(1, 2, 4)).id)
        assertNotEquals(first.id, library.add("Waltz", "waltz.mid", setOf(1), byteArrayOf(1, 2, 3)).id)
        assertEquals(4, library.entries().size)
    }

    @Test fun `fingers are kept until the song goes`() {
        val songs = Songs(context.assets)
        val plan: Plan = songs.plan("canon")!!
        val id = library.add("Waltz", "waltz.mid", setOf(0), byteArrayOf(1)).id
        library.keepOwnFingers(id, HandSize.MEDIUM, plan, setOf(3, 5))
        library.favourites = listOf(id)
        val (kept, own) = Library(context).ownFingers(id, HandSize.MEDIUM)!!
        assertEquals(plan.encode(), kept.encode())
        assertEquals(setOf(3, 5), own)
        library.remove(id)
        assertNull(library.ownFingers(id, HandSize.MEDIUM))
        assertEquals(emptyList<String>(), library.favourites)
        assertEquals(emptyList<Library.Entry>(), library.entries())
    }

    @Test fun `a picture belongs to one piece only`() {
        val one = library.add("Waltz", "waltz.mid", setOf(0), byteArrayOf(1)).id
        val two = library.add("Polka", "polka.mid", setOf(0), byteArrayOf(2)).id
        library.givePicture(one, "own 1")
        assertEquals("own 1", Library(context).pictureOf(one))
        assertNull(library.pictureOf(two))
        library.givePicture(two, "bach")
        assertEquals(mapOf(one to "own 1", two to "bach"), library.ownPictures)
        library.giveIcon(one, "chopin")
        assertEquals("the card can show another one", mapOf(one to "chopin"), library.ownIcons)
        assertEquals("own 1", library.pictureOf(one))
        library.remove(one)
        assertEquals(mapOf(two to "bach"), library.ownPictures)
        assertEquals(emptyMap<String, String>(), library.ownIcons)
        assertEquals("the picture of all others stays", Pictures.AUTO, library.picture)
    }
}
