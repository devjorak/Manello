package com.manello.piano

import android.graphics.Bitmap
import android.graphics.Canvas
import androidx.activity.ComponentActivity
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableDoubleStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.click
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performTouchInput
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
import com.manello.core.KeyPress
import com.manello.core.LiveHands
import com.manello.core.Meter
import com.manello.core.Transcriber
import com.manello.piano.ui.FreePlay
import com.manello.piano.ui.FreePlayScreen
import com.manello.piano.ui.Held
import com.manello.piano.ui.HomeScreen
import com.manello.piano.ui.LoadedSong
import com.manello.piano.ui.LocalPictures
import com.manello.piano.ui.LookChoices
import com.manello.piano.ui.LookPanel
import com.manello.piano.ui.ManelloTheme
import com.manello.piano.ui.SongRow
import com.manello.piano.ui.SongScreen
import com.manello.piano.ui.StageScene
import com.manello.piano.ui.Trail
import com.manello.piano.ui.Transport
import com.manello.piano.ui.Writing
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
private const val SMALL = "w640dp-h320dp-land-320dpi"
private const val SMALL_PORTRAIT = "w320dp-h640dp-320dpi"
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

    /** Read before drawing, so that no picture is still on its way. */
    private val pictures = Pictures(ApplicationProvider.getApplicationContext()).apply {
        for (e in all) load(e.id, 220)
        // The memory for pictures does not hold every portrait at full size.
        for (e in all) if (!e.isComposer) load(e.id, 1200)
    }

    @Composable
    private fun App(content: @Composable () -> Unit) = CompositionLocalProvider(LocalPictures provides pictures) { ManelloTheme(content) }

    private val musicFont get() = FontFamily(Font("fonts/Bravura.otf", ApplicationProvider.getApplicationContext<android.content.Context>().assets))

    private fun load(id: String): LoadedSong {
        val song = Demos.all.first { it.id == id }.song()
        val a = Analyzer.analyze(song, HandSize.MEDIUM)
        return LoadedSong(song.title, a, Engraver.engrave(a.song, a.fingering.notes), StageScene(a.fingering.notes, a.song.duration), about = Demos.all.first { it.id == id }.composer)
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
        val picture = pictures.matching(song.about).also { pictures.load(it, 1200) }
        App { SongScreen(song, transport, musicFont, {}, {}, details, onWide = {}, picture = picture) }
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
            App {
                HomeScreen(
                    listOf(SongRow("1", "Moonlight Sonata", "moonlight.mid", true, "moon")), Songs(ApplicationProvider.getApplicationContext<android.content.Context>().assets, pictures).sections,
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
        compose.setContent { App { FreePlayScreen(FakePlay(null), FakeWriting(false), musicFont, {}, picture = "hall") } }
        save("free-play")
    }

    @Test fun `free play held upright`() {
        compose.setContent { App { FreePlayScreen(FakePlay(null), FakeWriting(false), musicFont, {}, picture = "candles") } }
        save("free-play-portrait")
    }

    @Test @Config(qualifiers = LANDSCAPE) fun `writing sheet music`() {
        val writing = FakeWriting(true)
        compose.setContent { App { FreePlayScreen(FakePlay(null, 40.0), writing, musicFont, {}, picture = "hall") } }
        save("writing")
        compose.onNodeWithText("Done").performClick()
        compose.onNodeWithText("Your sheet music").assertExists()
        save("writing-done")
        compose.onNodeWithText("Save").performClick()
        assertEquals("", writing.saved)
    }

    @Test @Config(qualifiers = SMALL) fun `writing on a small phone`() {
        compose.setContent { App { FreePlayScreen(FakePlay("Digital Piano", 40.0), FakeWriting(true), musicFont, {}, picture = "hall") } }
        compose.onNodeWithText("Done").assertExists()
        save("writing-small")
    }

    @Test @Config(qualifiers = SMALL_PORTRAIT) fun `song on a small phone`() { show("prelude-small", "prelude", 7.3) }

    @Test @Config(qualifiers = LANDSCAPE) fun `leaving with unsaved notes asks first`() {
        var left = false
        compose.setContent { App { FreePlayScreen(FakePlay(null), FakeWriting(true), musicFont, { left = true }) } }
        compose.onNodeWithContentDescription("Back to songs").performClick()
        compose.onNodeWithText("Your sheet music").assertExists()
        assertTrue(!left)
    }

    @Test fun `background picture and music`() {
        val look = FakeLook()
        var closed = false
        compose.setContent { App { LookPanel(look) { closed = true } } }
        save("look")
        compose.onNodeWithText("Background picture").performTouchInput { click() }
        assertTrue("closed by a touch inside", !closed)
        compose.onNodeWithTag("pictures").performScrollToNode(hasText("Candlelight"))
        compose.onNodeWithText("Candlelight").performClick()
        assertEquals("candles", look.picture)
        compose.onNodeWithText("Calm mix").performClick()
        assertEquals(BackgroundMusic.MIX, look.music)
    }

    private class FakeLook : LookChoices {
        override var picture by mutableStateOf(Pictures.AUTO)
        override var pictureStrength by mutableStateOf(0.5f)
        override fun choosePicture(id: String) { picture = id }
        override fun changePictureStrength(value: Float) { pictureStrength = value }
        override fun pickPicture() = Unit
        override var music by mutableStateOf(BackgroundMusic.OFF)
        override var musicVolume by mutableStateOf(0.5f)
        override val musicName: String? = null
        override val pieces = Songs(ApplicationProvider.getApplicationContext<android.content.Context>().assets).sections.flatMap { it.second }
        override fun chooseMusic(id: String) { music = id }
        override fun changeMusicVolume(value: Float) { musicVolume = value }
        override fun pickMusic() = Unit
    }

    /** Somebody played the beginning of a piece. */
    private class FakeWriting(override val isOn: Boolean) : Writing {
        var saved: String? = null
        override val meter = Meter.THREE
        override val sheet: Recorder.Sheet = run {
            val keys = if (!isOn) emptyList() else Demos.all.first { it.id == "carousel" }.song().notes.filter { it.start < 9 }
                .map { KeyPress(it.pitch, it.start + 1, it.end + 0.95, 80, it.writtenFor ?: if (it.pitch < 62) Hand.LEFT else Hand.RIGHT, 1) }
            val w = Transcriber.write("", keys, meter)
            Recorder.Sheet(w, Engraver.engrave(w.song, w.notes), 1.0)
        }
        override val hasNotes = isOn
        override val bpm = 80
        override val isClicking = false
        override fun start() = Unit
        override fun stop() = Unit
        override fun clear() = Unit
        override fun undo() = Unit
        override fun changeMeter(value: Meter) = Unit
        override fun stretch(factor: Double) = Unit
        override fun changeBpm(value: Int) = Unit
        override fun click(on: Boolean) = Unit
        override fun save(title: String) { saved = title }
        override fun share(title: String) = Unit
    }

    @Test fun `free play on a connected piano`() {
        compose.setContent { App { FreePlayScreen(FakePlay("Digital Piano"), FakeWriting(false), musicFont, {}, picture = "moon") } }
        compose.onNodeWithText("Digital Piano").assertExists()
        save("free-play-connected")
    }

    private class FakePlay(override val piano: String?, private val later: Double = 0.0) : FreePlay {
        private val live = LiveHands(HandSize.MEDIUM).apply { for (p in listOf(48, 60, 64, 67)) press(p, 80, 1.0) }
        override val time = 1.3 + later
        override val held = live.held().associate { it.note.pitch to Held(it.hand, it.finger) }
        override val trails = live.held().map { Trail(it.note.pitch, it.hand, it.finger, 1.0, null) }
        override fun hands() = live.poses(1.3)
        override fun window(smallest: Double) = 400.0 to smallest
        override fun press(pitch: Int) = Unit
        override fun lift(pitch: Int) = Unit
    }
}
