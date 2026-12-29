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
import androidx.compose.ui.test.filterToOne
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onChildren
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.swipe
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.test.core.app.ApplicationProvider
import com.manello.core.Analyzer
import com.manello.core.Demos
import com.manello.core.Engraver
import com.manello.core.Finish
import com.manello.core.Hand
import com.manello.core.HandLook
import com.manello.core.keySpans
import com.manello.core.HandSize
import com.manello.core.HandStyle
import com.manello.core.KeyPress
import com.manello.core.Level
import com.manello.core.LiveHands
import com.manello.core.Meter
import com.manello.core.NameStyle
import com.manello.core.NoteLabels
import com.manello.core.Reading
import com.manello.core.Transcriber
import com.manello.piano.ui.FreePlay
import com.manello.piano.ui.FreePlayScreen
import com.manello.piano.ui.Held
import com.manello.piano.ui.HomeScreen
import com.manello.piano.ui.LoadedSong
import com.manello.piano.ui.LocalPictures
import com.manello.piano.ui.LookChoices
import com.manello.piano.ui.LookTab
import com.manello.piano.ui.LookPanel
import com.manello.piano.ui.ManelloTheme
import com.manello.piano.ui.Result
import com.manello.piano.ui.SongRow
import com.manello.piano.ui.SongScreen
import com.manello.piano.ui.Effect
import com.manello.piano.ui.NoteColours
import com.manello.piano.ui.Connection
import com.manello.piano.ui.ConnectPanel
import com.manello.piano.ui.PianoLink
import com.manello.piano.ui.NearPiano
import com.manello.piano.ui.LocalWatermark
import com.manello.piano.ui.Shop
import com.manello.piano.ui.ShopDialog
import com.manello.core.Pedal
import com.manello.piano.ui.TileStyle
import com.manello.piano.ui.LocalStageLook
import com.manello.piano.ui.SheetStyle
import com.manello.piano.ui.StageLook
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.test.performTextReplacement
import com.manello.piano.ui.StageScene
import com.manello.piano.ui.Trail
import com.manello.piano.ui.Transport
import com.manello.piano.ui.Trimmer
import com.manello.piano.ui.Writing
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import com.manello.piano.ui.VideoPicture
import com.manello.piano.ui.VideoPlan
import com.manello.piano.ui.VideoShape
import com.manello.piano.ui.VideoState
import com.manello.piano.ui.VideoStudio
import androidx.compose.ui.graphics.asImageBitmap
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
        override var isBuildingUp by mutableStateOf(false)
        override fun buildUp(on: Boolean) { isBuildingUp = on }
        override fun mute(hands: Set<Hand>) { muted = hands }
        override fun press(pitch: Int) = Unit
        override fun lift(pitch: Int) = Unit
        override var level by mutableStateOf(Level.ORIGINAL)
        override fun changeLevel(value: Level) { level = value }
        override var reading by mutableStateOf(Reading())
        override fun changeReading(value: Reading) { reading = value }
        override var labels by mutableStateOf(NoteLabels())
        override fun changeLabels(value: NoteLabels) { labels = value }
        var changed: Triple<Int, Hand?, Int>? = null
        override fun changeFinger(index: Int, hand: Hand?, finger: Int) { changed = Triple(index, hand, finger) }
        override var result by mutableStateOf<Result?>(null)
        override fun closeResult() { result = null }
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
        return LoadedSong(song.title, a, Engraver.engrave(a.song, a.fingering.notes), StageScene(a.fingering.notes, a.song.duration, keys = a.song.keySpans()), about = Demos.all.first { it.id == id }.composer)
    }

    /** A song that comes with the app, with its stored fingering. */
    private fun open(id: String): LoadedSong {
        val songs = Songs(ApplicationProvider.getApplicationContext<android.content.Context>().assets, pictures)
        val a = Analyzer.analyze(songs.open(id), HandSize.MEDIUM, songs.plan(id))
        return LoadedSong(a.song.title, a, Engraver.engrave(a.song, a.fingering.notes), StageScene(a.fingering.notes, a.song.duration, keys = a.song.keySpans()), about = "Franz Liszt")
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
        compose.onNodeWithText("Search pieces, songs or composers").performTextInput("fur eli")
        compose.onNodeWithText("Für Elise").performScrollTo().assertExists()
        compose.onNodeWithText("Clair de lune").assertDoesNotExist()
        save("home-search")
        compose.onNodeWithContentDescription("Clear search").performClick()
        // Pieces and songs each have a place of their own.
        compose.onNodeWithText("Songs").performScrollTo().performClick()
        compose.onNodeWithText("Original pop songs").performScrollTo().assertExists()
        compose.onNodeWithText("Most loved").assertDoesNotExist()
        save("home-songs")
        compose.onNodeWithText("Pieces").performScrollTo().performClick()
        compose.onNodeWithText("Start here").performScrollTo().assertExists()
        compose.onNodeWithText("Original pop songs").assertDoesNotExist()
        save("home-pieces")
    }

    @Test fun `the speed builds up, and one touch brings the original tempo back`() {
        val t = show("speed", "elise", 3.0)
        compose.onNodeWithContentDescription("Slower").performClick()
        compose.onNodeWithText("90%").performClick()
        assertEquals(1.0, t.speed, 0.0)
        compose.onNodeWithText("Options").performClick()
        compose.onNodeWithTag("options").performScrollToNode(hasText("Build up the speed"))
        compose.onNodeWithText("Build up the speed").performClick()
        assertTrue(t.isBuildingUp)
        save("options-speed")
    }

    @Test fun `every word of the score is printed`() {
        compose.setContent { Song(open("nocturne-9-1"), FakeTransport(62.0)) }
        save("nocturne")
    }

    @Test fun `song in portrait`() {
        val t = show("elise-portrait", "elise", 3.0)
        compose.onNodeWithContentDescription("Play").performClick()
        assertTrue(t.isPlaying)
        compose.onNodeWithText("Options").performClick()
        save("options")
        compose.onNodeWithTag("options").performScrollToNode(hasText("Left hand"))
        compose.onNodeWithText("Left hand").performClick()
        assertEquals(setOf(Hand.LEFT), t.muted)
        compose.onNodeWithTag("options").performScrollToNode(hasText("Repeat 4 bars"))
        compose.onNodeWithText("Repeat 4 bars").performClick()
        assertTrue(t.loop != null)
        compose.onNodeWithTag("options").performScrollToNode(hasText("Beats in a bar"))
        compose.onNodeWithText("3/4").performScrollTo().performClick()
        assertEquals(Meter.THREE, t.reading.meter)
        compose.onNodeWithText("Beats in a bar").assertDoesNotExist()
    }

    @Test @Config(qualifiers = LANDSCAPE) fun `song in landscape`() {
        val t = show("prelude-landscape", "prelude", 7.3)
        t.labels = NoteLabels(names = NameStyle.LETTERS)
        compose.onNodeWithContentDescription("Options").performClick()
        compose.onNodeWithText("Both").performClick()
        save("options-landscape")
        compose.onNodeWithContentDescription("Close").performClick()
        save("prelude-landscape-both")
    }

    @Test fun `names on the notes`() {
        val t = show("names-none", "elise", 3.0)
        compose.onNodeWithText("Options").performClick()
        compose.onNodeWithTag("options").performScrollToNode(hasText("Your own fingers"))
        compose.onNodeWithText("ドレミ").performScrollTo().performClick()
        assertEquals(NameStyle.KANA, t.labels.names)
        compose.onNodeWithText("Flats ♭").performScrollTo().performClick()
        save("options-names")
        compose.onNodeWithContentDescription("Close").performClick()
        save("names-kana")
        t.labels = NoteLabels(fingers = false, names = NameStyle.SOLFEGE)
        save("names-solfege")
        t.labels = NoteLabels(names = NameStyle.LETTERS)
        save("names-letters")
    }

    @Test fun `another finger for a note`() {
        val t = show("fingers", "ode", 8.9)
        // The next note of the tune, on its way down.
        compose.onNodeWithTag("falling").performTouchInput {
            for (x in 10..18) click(androidx.compose.ui.geometry.Offset(width * x / 20f, height * 0.6f))
        }
        compose.onNodeWithContentDescription("Right finger 4").performClick()
        assertEquals(Hand.RIGHT to 4, t.changed!!.let { it.second to it.third })
    }

    @Test @Config(qualifiers = SMALL) fun `song on a small phone on its side`() { show("elise-small-landscape", "elise", 3.0) }

    @Test fun `playing along ends with a score`() {
        val t = show("ode-end", "ode", 30.0)
        t.result = Result(94, 120, 7, 88)
        save("result")
        compose.onNodeWithText("Play again").performClick()
        assertEquals(0.0, t.time, 0.0)
        assertEquals(null, t.result)
    }

    @Test fun `the hardest song`() {
        compose.setContent { Song(open("la-campanella"), FakeTransport(131.0)) }
        save("campanella")
    }

    @Test @Config(qualifiers = LANDSCAPE) fun `the hardest song in landscape`() {
        compose.setContent { Song(open("mazeppa"), FakeTransport(24.0)) }
        save("mazeppa-landscape")
    }

    @Test @Config(qualifiers = TABLET) fun `song on a tablet`() { show("ode-tablet", "ode", 8.9) }

    @Test fun `impossible song`() { show("impossible", "threehands", 1.0) }

    @Test fun `impossible song explained`() { show("impossible-details", "threehands", 1.0, details = true) }

    @Test fun `sheet music only`() {
        show("ode-start", "ode", 0.0)
        compose.onNodeWithText("Options").performClick()
        compose.onNodeWithText("Sheet music").performClick()
        compose.onNodeWithContentDescription("Close").performClick()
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
        compose.onNodeWithContentDescription("Back to the library").performClick()
        compose.onNodeWithText("Your sheet music").assertExists()
        assertTrue(!left)
    }

    @Test fun `background picture and music`() {
        val look = FakeLook()
        var closed = false
        compose.setContent { App { LookPanel(look) { closed = true } } }
        compose.onNodeWithText("Notes").performClick()
        compose.waitUntil(10_000) { compose.onAllNodesWithTag("falling").fetchSemanticsNodes().isNotEmpty() }
        save("notes")
        compose.onNodeWithText("Violet and rose").performScrollTo().performClick()
        compose.onNodeWithText("Petals").performScrollTo().performClick()
        assertEquals(StageLook(NoteColours.ROSE, Effect.PETALS), look.stage)
        assertEquals(look.stage, StageLook.of(look.stage.code()))
        compose.onNodeWithText("Picture").performClick()
        save("look")
        compose.onNodeWithText("Background picture").performTouchInput { click() }
        assertTrue("closed by a touch inside", !closed)
        compose.onNodeWithTag("pictures").performScrollToNode(hasText("Candlelight"))
        compose.onNodeWithText("Candlelight").performClick()
        assertEquals("candles", look.picture)
        compose.onNodeWithText("Music").performClick()
        compose.onNodeWithText("Calm mix").performClick()
        assertEquals(BackgroundMusic.MIX, look.music)
    }

    @Test fun `every tile can be chosen, kept and read back`() {
        val look = FakeLook()
        compose.setContent { App { LookPanel(look, LookTab.NOTES) {} } }
        compose.waitUntil(10_000) { compose.onAllNodesWithTag("falling").fetchSemanticsNodes().isNotEmpty() }
        for (t in TileStyle.entries) {
            compose.onNodeWithText(t.title).performScrollTo().performClick()
            assertEquals(t, look.stage.tile)
            assertEquals(look.stage, StageLook.of(look.stage.code()))
        }
        // Kept by version 1.4, which had no tiles to choose from.
        assertEquals(StageLook(NoteColours.ROSE, Effect.PETALS), StageLook.of("ROSE,PETALS"))
        assertEquals(StageLook(), StageLook.of(""))
    }

    @Test fun `any colour can be mixed for each hand`() {
        val look = FakeLook()
        compose.setContent { App { LookPanel(look, LookTab.NOTES) {} } }
        compose.waitUntil(10_000) { compose.onAllNodesWithTag("falling").fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithText("Your own colours").performClick()
        assertTrue(look.stage.colours.isOwn)
        val left = look.stage.colours.left
        // The right hand goes first.
        compose.onNodeWithText("Colour code").performScrollTo().performTextReplacement("#20C040")
        assertEquals(androidx.compose.ui.graphics.Color(0xFF20C040), look.stage.colours.right)
        assertEquals(left, look.stage.colours.left)
        save("colours-own")
        compose.onNodeWithText("Left hand").performScrollTo().performClick()
        compose.onNodeWithContentDescription("Colour").performTouchInput { click(centerRight.copy(x = width * 0.66f)) }
        val blue = look.stage.colours.left
        assertTrue("$blue", blue.blue > blue.red && blue.blue > blue.green)
        assertEquals(look.stage, StageLook.of(look.stage.code()))
        // A ready pair does not throw the own one away.
        compose.onNodeWithText("Rainbow").performScrollTo().performClick()
        assertEquals(blue, look.stage.own!!.left)
        assertEquals(look.stage, StageLook.of(look.stage.code()))
    }

    @Test fun `every colour can be read on paper and on a picture`() {
        for (c in NoteColours.entries + NoteColours.own(androidx.compose.ui.graphics.Color(0xFF101040), androidx.compose.ui.graphics.Color.White)) for (hand in Hand.entries) for (t in 0..60 step 4) {
            assertTrue("$c", c.ink(hand, t.toDouble()).luminance() < 0.19f)
            assertTrue("$c", c.light(hand, t.toDouble()).luminance() > 0.33f)
        }
        val rainbow = NoteColours.RAINBOW
        assertTrue(rainbow.of(Hand.LEFT, 0.0) != rainbow.of(Hand.LEFT, 20.0))
        assertEquals(rainbow.of(Hand.LEFT, 3.0), rainbow.of(Hand.LEFT, 63.0))
    }

    @Test fun `both kinds of sheet, on a page and as a line`() {
        val song = open("clair-de-lune")
        val transport = FakeTransport(33.0)
        var stage by mutableStateOf(StageLook(NoteColours.RAINBOW))
        compose.setContent {
            CompositionLocalProvider(LocalStageLook provides stage) {
                val picture = pictures.matching("Claude Debussy").also { pictures.load(it, 1200) }
                App { SongScreen(song, transport, musicFont, {}, {}, picture = picture, onStage = { stage = it }) }
            }
        }
        for (style in SheetStyle.entries.reversed()) {
            stage = stage.copy(sheet = style)
            save("sheet-line-$style")
            compose.onNodeWithText("Options").performClick()
            compose.onNodeWithText("Sheet music").performScrollTo().performClick()
            compose.onNodeWithText("Large").performScrollTo().performClick()
            assertEquals(1.3f, stage.zoom)
            compose.onNodeWithText("Medium").performScrollTo().performClick()
            compose.onNodeWithContentDescription("Close").performClick()
            save("sheet-page-$style")
            compose.onNodeWithText("Options").performClick()
            compose.onNodeWithText("Both").performScrollTo().performClick()
            compose.onNodeWithContentDescription("Close").performClick()
        }
    }

    @Test fun `choosing the ghoul's hands`() {
        val look = FakeLook()
        compose.setContent { App { LookPanel(look) {} } }
        compose.onNodeWithTag("hand styles").performScrollToNode(hasText("Ghoul"))
        compose.onNodeWithText("Ghoul").performClick()
        assertEquals(HandStyle.GHOUL, look.hands.style)
        save("hands-ghoul")
    }

    @Test fun `choosing hands`() {
        val look = FakeLook()
        compose.setContent { App { LookPanel(look) {} } }
        compose.waitUntil(10_000) { compose.onAllNodesWithTag("falling").fetchSemanticsNodes().isNotEmpty() }
        save("hands")
        compose.onNodeWithContentDescription("Caramel").performClick()
        compose.onNodeWithContentDescription("Red").performClick()
        assertEquals(HandLook(HandStyle.SLIM, 4, 1), look.hands)
        compose.onNodeWithTag("hand styles").performScrollToNode(hasText("Anime"))
        compose.onNodeWithText("Anime").performClick()
        assertEquals(HandLook(HandStyle.ANIME, 4, 0, Finish.DRAWN), look.hands)
        compose.onNodeWithTag("finishes").performScrollToNode(hasText("Galaxy"))
        compose.onNodeWithText("Galaxy").performClick()
        assertEquals(Finish.GALAXY, look.hands.finish)
        save("hands-anime")
    }

    @Test @Config(qualifiers = SMALL) fun `choosing hands on a small phone on its side`() {
        compose.setContent { App { LookPanel(FakeLook()) {} } }
        compose.waitUntil(10_000) { compose.onAllNodesWithTag("falling").fetchSemanticsNodes().isNotEmpty() }
        save("hands-small")
    }

    @Test fun `pictures of a video`() {
        val song = load("carousel")
        for (shape in VideoShape.entries) {
            val plan = VideoPlan(shape, 0.0, 30.0, hasSheet = shape != VideoShape.POST)
            val film = VideoPicture(ApplicationProvider.getApplicationContext(), plan, song, HandLook(), NoteLabels(), StageLook(), pictures, if (shape == VideoShape.WIDE) "chopin" else "candles", 0.6f, musicFont, shape.width / 2, shape.height / 2)
            val picture = Bitmap.createBitmap(film.width, film.height, Bitmap.Config.ARGB_8888)
            film.draw(picture.asImageBitmap(), 9.0, 2.0)
            File("build/screens/video-${shape.name}.png").outputStream().use { picture.compress(Bitmap.CompressFormat.PNG, 100, it) }
            assertTrue(film.keyTop in film.height * 4 / 10..film.height * 8 / 10)
            assertEquals(2, film.hands(9.0)!!.hands.size)
        }
    }

    /** Bright pixels right above the keys show that something happens there. */
    @Test fun `every effect lights up where a note strikes`() {
        val song = load("carousel")
        val struck = song.scene.notes.first { it.note.start > 9 }.note.start
        val plan = VideoPlan(VideoShape.WIDE, 0.0, 30.0, hasSheet = false, hasTitle = false)
        for ((i, effect) in Effect.entries.withIndex()) {
            val film = VideoPicture(ApplicationProvider.getApplicationContext(), plan, song, HandLook(), NoteLabels(), StageLook(NoteColours.entries[i], effect), pictures, null, 0.6f, musicFont, 1280, 720)
            val picture = Bitmap.createBitmap(film.width, film.height, Bitmap.Config.ARGB_8888)
            for ((name, age) in listOf("a" to 0.03, "b" to 0.12, "c" to 0.45)) {
                film.draw(picture.asImageBitmap(), struck + age, 9.0)
                File("build/screens/effect-${effect.name}-$name.png").outputStream().use { picture.compress(Bitmap.CompressFormat.PNG, 100, it) }
                val row = IntArray(film.width).also { picture.getPixels(it, 0, film.width, 0, film.keyTop - 6, film.width, 1) }
                assertTrue("$effect is dark", row.any { android.graphics.Color.luminance(it) > 0.6f })
            }
        }
    }

    private class FakeConnection(name: String?) : Connection {
        override var piano by mutableStateOf(name)
        override val canPlay get() = piano != null
        override var link by mutableStateOf(PianoLink())
        override fun changeLink(value: PianoLink) { link = value }
        override val pedals get() = mapOf(Pedal.SUSTAIN to 1f, Pedal.SOFT to 0.4f)
        override val lastKey get() = 61.takeIf { piano != null }
        override val hasBluetooth get() = true
        override var isSearching by mutableStateOf(false)
        override var near by mutableStateOf(emptyList<NearPiano>())
        override fun search() {
            isSearching = true
            near = listOf(NearPiano("1", "FP-30X MIDI", NearPiano.State.NEAR), NearPiano("2", "P-225", NearPiano.State.FAILED))
        }
        override fun connect(piano: NearPiano) { this.piano = piano.name; near = near.map { NearPiano(it.address, it.name, if (it.address == piano.address) NearPiano.State.CONNECTED else it.state) } }
        override fun disconnect(piano: NearPiano) { this.piano = null }
    }

    @Test fun `connecting a piano`() {
        val connection = FakeConnection(null)
        compose.setContent { App { ConnectPanel(connection) {} } }
        compose.onNodeWithText("Find my piano").performClick()
        compose.mainClock.autoAdvance = false
        save("connect-search")
        connection.isSearching = false
        compose.mainClock.autoAdvance = true
        compose.onNodeWithText("FP-30X MIDI").performClick()
        assertEquals("FP-30X MIDI", connection.piano)
        save("connect")
        compose.onNodeWithTag("connect").performScrollToNode(hasText("Let my piano play the pieces"))
        compose.onNodeWithText("Let my piano play the pieces").performClick()
        assertTrue(connection.link.plays)
    }

    @Test fun `the watermark is on the screen until it is bought`() {
        val song = load("elise")
        var asked = false
        compose.setContent { App { CompositionLocalProvider(LocalWatermark provides true) { SongScreen(song, FakeTransport(3.0), musicFont, {}, {}, onShop = { asked = true }) } } }
        save("watermark")
        compose.onNodeWithText("Options").performClick()
        compose.onNodeWithText("Remove the watermark").performClick()
        assertTrue(asked)
        compose.onNodeWithText("Options").performClick()
        compose.onNodeWithTag("options").performScrollToNode(hasText("Show"))
        compose.onNodeWithText("Sheet music").performClick()
        compose.onNodeWithTag("watermark").assertExists()
    }

    @Test fun `buying`() {
        var isPaid = false
        val shop = object : Shop {
            override val isClean = false
            override val price = "₱149.00"
            override val isTrial = false
            override fun restore() = Unit
        }
        compose.setContent { App { ShopDialog(shop, { isPaid = true }) {} } }
        compose.onNodeWithText("Remove it for ₱149.00").performClick()
        assertTrue(isPaid)
    }

    private class FakeStudio : VideoStudio {
        override var state by mutableStateOf<VideoState?>(null)
        var plan: VideoPlan? = null
        override fun make(plan: VideoPlan) {
            this.plan = plan
            state = VideoState.Making(0.4f)
        }
        override fun close() { state = null }
        override fun share() = Unit
        override fun save() = Unit
    }

    private fun film(name: String): FakeStudio {
        val studio = FakeStudio()
        val song = load("carousel")
        compose.setContent { App { SongScreen(song, FakeTransport(20.0), musicFont, {}, {}, picture = "candles", studio = studio, onShop = {}) } }
        if (name.endsWith("small")) compose.onNodeWithContentDescription("Options").performClick() else compose.onNodeWithText("Options").performClick()
        save("options-$name")
        compose.onNodeWithText("Make a video").performClick()
        compose.waitUntil(20_000) { compose.onAllNodesWithTag("preview").fetchSemanticsNodes().isNotEmpty() }
        Thread.sleep(700)
        save(name)
        return studio
    }

    @Test fun `making a video`() {
        val studio = film("video")
        compose.onNodeWithText("YouTube").performClick()
        compose.onNodeWithTag("video options").performScrollToNode(hasText("Here, 0:20"))
        compose.onNodeWithText("Here, 0:20").performClick()
        compose.onNodeWithText("15 seconds").performClick()
        compose.onNodeWithText("Make video", substring = true).performClick()
        assertEquals(VideoPlan(VideoShape.WIDE, 20.0, 35.0), studio.plan)
        save("video-making")
        studio.state = VideoState.Ready("Waltz.mp4", true)
        save("video-ready")
        compose.onNodeWithText("Close").performClick()
        assertEquals(null, studio.state)
    }

    @Test @Config(qualifiers = SMALL) fun `making a video on a small phone on its side`() { film("video-small") }

    @Test fun `cutting a song`() {
        val look = FakeLook()
        look.music = BackgroundMusic.OWN
        compose.setContent { App { LookPanel(look, LookTab.MUSIC) {} } }
        compose.onNodeWithTag("trim").performScrollTo()
        save("trim")
        compose.onNodeWithText("Find the best part").performScrollTo().performClick()
        assertEquals(30.0, look.trimmer.part!!.let { it.endInclusive - it.start }, 1e-6)
        compose.onNodeWithText("Whole song").performScrollTo().performClick()
        assertEquals(null, look.trimmer.part)
        // Pull the end to the middle.
        compose.onNodeWithTag("trim").performTouchInput { swipe(centerRight.copy(x = right - 10f), center, 300) }
        assertEquals(90.0, look.trimmer.part!!.endInclusive, 8.0)
        compose.onNodeWithContentDescription("Move the start on a little").performClick()
        assertEquals(0.1, look.trimmer.part!!.start, 1e-6)
        save("trim-cut")
    }

    @Test fun `a piece can have another picture on its card`() {
        val look = FakeLook().apply { pictureOf = "Love Story" }
        compose.setContent { App { LookPanel(look, LookTab.PICTURE) {} } }
        compose.onNodeWithTag("icons").performScrollToNode(hasText("Concert hall", substring = true))
        compose.onNodeWithTag("icons").onChildren().filterToOne(hasText("Concert hall", substring = true)).performClick()
        assertEquals("hall", look.icon)
        assertEquals("the one behind the music stays", com.manello.piano.Pictures.AUTO, look.picture)
        save("picture-of-piece")
    }

    private class FakeLook : LookChoices {
        override var stage by mutableStateOf(StageLook())
        override fun changeStage(value: StageLook) { stage = value }
        override var hands by mutableStateOf(HandLook())
        override fun changeHands(value: HandLook) { hands = value }
        override var picture by mutableStateOf(Pictures.AUTO)
        override var pictureStrength by mutableStateOf(0.5f)
        override var pictureOf: String? = null
        override var icon: String? = null
        override fun chooseIcon(id: String?) { icon = id }
        override fun pickIcon() = Unit
        override fun choosePicture(id: String) { picture = id }
        override fun changePictureStrength(value: Float) { pictureStrength = value }
        override fun pickPicture() = Unit
        override var music by mutableStateOf(BackgroundMusic.OFF)
        override var musicVolume by mutableStateOf(0.5f)
        override val musicName: String? = "My favourite song"
        override val pieces = Songs(ApplicationProvider.getApplicationContext<android.content.Context>().assets).sections.flatMap { it.rows }
        override fun chooseMusic(id: String) { music = id }
        override fun changeMusicVolume(value: Float) { musicVolume = value }
        override fun pickMusic() = Unit
        override val trimmer = object : Trimmer {
            override val length = 180.0
            override var part by mutableStateOf<ClosedFloatingPointRange<Double>?>(null)
            override val shape = FloatArray(160) { (0.35 + 0.25 * Math.sin(it / 5.0) + if (it in 70..110) 0.35 else 0.0).toFloat() }
            override val position = 40.0
            override val isSounding = false
            override fun changePart(value: ClosedFloatingPointRange<Double>?) { part = value }
            override fun seek(second: Double) = Unit
        }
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
