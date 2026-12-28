package com.manello.piano

import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.BackHandler
import androidx.activity.compose.LocalActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import com.manello.piano.ui.FreePlayScreen
import com.manello.piano.ui.HomeScreen
import com.manello.piano.ui.ManelloTheme
import com.manello.piano.ui.MessageDialog
import com.manello.piano.ui.SongScreen
import com.manello.piano.ui.TrackPicker
import com.manello.piano.ui.WorkingScreen

class MainActivity : ComponentActivity() {
    private val model by viewModels<AppModel>()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val dark = SystemBarStyle.dark(android.graphics.Color.TRANSPARENT)
        enableEdgeToEdge(dark, dark)
        setContent { ManelloTheme { App(model) } }
        if (savedInstanceState == null) openFrom(intent)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        openFrom(intent)
    }

    /** A song tapped in a file manager or shared to the app. */
    private fun openFrom(intent: Intent) {
        if (intent.action == Intent.ACTION_VIEW) intent.data?.let(model::open)
    }

    override fun onStart() {
        super.onStart()
        model.onVisible()
    }

    override fun onStop() {
        super.onStop()
        model.onHidden()
    }
}

@Composable
private fun App(model: AppModel) {
    val context = LocalContext.current
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri: Uri? -> uri?.let(model::open) }
    val musicFont = remember { FontFamily(Font("fonts/Bravura.otf", context.assets)) }

    when (val screen = model.screen) {
        AppModel.Screen.Home -> HomeScreen(
            model.yours, model.songs.sections,
            // Phones disagree on the type of .mid and .mxl files, so every file can be picked.
            onOpenFile = { picker.launch(arrayOf("*/*")) },
            onFreePlay = model::freePlay,
            onOpen = model::open,
            onDelete = model::remove,
            onAbout = { model.say("About Manello", context.assets.open("credits.txt").bufferedReader().use { it.readText() } + "\n" + model.songs.credits()) },
        )
        AppModel.Screen.FreePlay -> {
            BackHandler(onBack = model::home)
            KeepScreenOn()
            Animate(model)
            FreePlayScreen(model.freePlay, model::home)
        }
        is AppModel.Screen.Working -> {
            BackHandler(onBack = model::home)
            WorkingScreen(screen.title, model::home)
        }
        is AppModel.Screen.Playing -> {
            BackHandler(onBack = model::home)
            KeepScreenOn()
            Animate(model)
            SongScreen(screen.song, model, musicFont, model::changeHandSize, model::home)
        }
    }

    model.choice?.let { TrackPicker(it.song, model::choose, model::cancelChoice) }
    model.message?.let { (title, text) -> MessageDialog(title, text, model::dismissMessage) }
}

/** Nothing moves while a song is paused, so then the screen may rest. */
@Composable
private fun Animate(model: AppModel) = LaunchedEffect(model.isMoving) { while (model.isMoving) withFrameNanos { model.onFrame() } }

/** Both hands are on the piano, so nobody touches the screen for minutes. */
@Composable
private fun KeepScreenOn() {
    val window = LocalActivity.current?.window ?: return
    androidx.compose.runtime.DisposableEffect(window) {
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        onDispose { window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON) }
    }
}
