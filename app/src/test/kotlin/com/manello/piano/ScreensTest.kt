package com.manello.piano

import android.graphics.Bitmap
import android.graphics.Canvas
import androidx.activity.ComponentActivity
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableDoubleStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.test.core.app.ApplicationProvider
import com.manello.core.Analyzer
import com.manello.core.Demos
import com.manello.core.Engraver
import com.manello.core.Hand
import com.manello.core.HandSize
import com.manello.core.LiveHands
import com.manello.piano.ui.FreePlay
import com.manello.piano.ui.FreePlayScreen
import com.manello.piano.ui.Held
import com.manello.piano.ui.HomeScreen
import com.manello.piano.ui.LoadedSong
import com.manello.piano.ui.ManelloTheme
import com.manello.piano.ui.SongRow
import com.manello.piano.ui.SongScreen
import com.manello.piano.ui.StageScene
import com.manello.piano.ui.Trail
import com.manello.piano.ui.Transport
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File

private const val PORTRAIT = "w411dp-h891dp-440dpi"
private const val LANDSCAPE = "w891dp-h411dp-land-440dpi"
private const val TABLET = "w1280dp-h800dp-land-240dpi"

/** Draws every screen for real and saves pictures in app/build/screens. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = PORTRAIT)
class ScreensTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()

    private class FakeTransport(start: Double) : Transport {
        override var time by mutableDoubleStateOf(start)
        override var isPlaying by mutableStateOf(false)
        override var speed by mutableDoubleStateOf(1.0)
        override var loop by mutableStateOf<ClosedFloatingPointRange<Double>?>(null)
        override var muted by mutableStateOf<Set<Hand>>(emptySet())
        override fun togglePlay() { isPlaying = !isPlaying }
        override fun seek(second: Double) { time = second }
        override fun changeSpeed(value: Double) { speed = value }
        override fun changeLoop(range: ClosedFloatingPointRange<Double>?) { loop = range }
        override fun mute(hands: Set<Hand>) { muted = hands }
        override fun press(pitch: Int) = Unit
        override fun lift(pitch: Int) = Unit
    }

    private fun load(id: String): LoadedSong {
        val song = Demos.all.first { it.id == id }.song()
        val a = Analyzer.analyze(song, HandSize.MEDIUM)
        return LoadedSong(song.title, a, Engraver.engrave(a.song, a.fingering.notes), StageScene(a.fingering.notes, a.song.duration))
    }

    private fun save(name: String) {
        compose.waitForIdle()
        val view = compose.activity.window.decorView
        val picture = Bitmap.createBitmap(view.width, view.height, Bitmap.Config.ARGB_8888)
        compose.runOnUiThread { view.draw(Canvas(picture)) }
        val file = File("build/screens/$name.png").apply { parentFile!!.mkdirs() }
        file.outputStream().use { picture.compress(Bitmap.CompressFormat.PNG, 100, it) }
        // An empty screen would be one flat colour.
        val colours = (0 until 400).map { picture.getPixel(it % 20 * (picture.width - 1) / 19, it / 20 * (picture.height - 1) / 19) }.toSet()
        assertTrue("$name looks empty", colours.size > 3)
    }

    @Composable
    private fun Song(song: LoadedSong, transport: Transport, details: Boolean = false) {
        val assets = ApplicationProvider.getApplicationContext<android.content.Context>().assets
        ManelloTheme { SongScreen(song, transport, FontFamily(Font("fonts/Bravura.otf", assets)), {}, {}, details) }
    }

    private fun show(name: String, id: String, time: Double, details: Boolean = false): FakeTransport {
        val transport = FakeTransport(time)
        val song = load(id)
        compose.setContent { Song(song, transport, details) }
        save(name)
        return transport
    }

    @Test fun home() {
        compose.setContent {
            ManelloTheme {
                HomeScreen(
                    listOf(SongRow("1", "Moonlight Sonata", "moonlight.mid", true)), Songs(ApplicationProvider.getApplicationContext<android.content.Context>().assets).sections,
                    {}, {}, {}, {}, {},
                )
            }
        }
        save("home")
        compose.onNodeWithText("Search songs or composers").performTextInput("fur eli")
        compose.onNodeWithText("Für Elise").performScrollTo().assertExists()
        compose.onNodeWithText("Clair de lune").assertDoesNotExist()
        save("home-search")
    }

    @Test fun `song in portrait`() {
        val t = show("elise-portrait", "elise", 3.0)
        compose.onNodeWithContentDescription("Play").performClick()
        assertTrue(t.isPlaying)
        compose.onNodeWithText("Repeat 4 bars").performScrollTo().performClick()
        assertTrue(t.loop != null)
        compose.onNodeWithText("Practise left").performScrollTo().performClick()
        assertEquals(setOf(Hand.LEFT), t.muted)
    }

    @Test @Config(qualifiers = LANDSCAPE) fun `song in landscape`() { show("prelude-landscape", "prelude", 7.3) }

    @Test @Config(qualifiers = TABLET) fun `song on a tablet`() { show("ode-tablet", "ode", 8.9) }

    @Test fun `impossible song`() { show("impossible", "threehands", 1.0) }

    @Test fun `impossible song explained`() { show("impossible-details", "threehands", 1.0, details = true) }

    @Test fun `sheet music only`() {
        show("ode-start", "ode", 0.0)
        compose.onNodeWithText("Sheet music").performScrollTo().performClick()
        save("ode-sheet")
    }

    @Test @Config(qualifiers = LANDSCAPE) fun `free play`() {
        compose.setContent { ManelloTheme { FreePlayScreen(FakePlay(null), {}) } }
        save("free-play")
    }

    @Test fun `free play on a connected piano`() {
        compose.setContent { ManelloTheme { FreePlayScreen(FakePlay("Digital Piano"), {}) } }
        compose.onNodeWithText("Digital Piano").assertExists()
        save("free-play-connected")
    }

    private class FakePlay(override val piano: String?) : FreePlay {
        private val live = LiveHands(HandSize.MEDIUM).apply { for (p in listOf(48, 60, 64, 67)) press(p, 80, 1.0) }
        override val time = 1.3
        override val held = live.held().associate { it.note.pitch to Held(it.hand, it.finger) }
        override val trails = live.held().map { Trail(it.note.pitch, it.hand, it.finger, 1.0, null) }
        override fun hands() = live.poses(time)
        override fun window(smallest: Double) = 400.0 to smallest
        override fun press(pitch: Int) = Unit
        override fun lift(pitch: Int) = Unit
    }
}
