package com.manello.piano

import android.bluetooth.BluetoothAdapter
import android.content.ClipData
import android.content.Intent
import android.content.pm.ActivityInfo
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.util.Log
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.BackHandler
import androidx.activity.compose.LocalActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import com.manello.piano.ui.FreePlayScreen
import com.manello.piano.ui.HomeScreen
import com.manello.piano.ui.LocalHandLook
import com.manello.piano.ui.LocalStageLook
import com.manello.piano.ui.ConnectPanel
import com.manello.piano.ui.LocalPictures
import com.manello.piano.ui.LocalWatermark
import com.manello.piano.ui.LocalIcon
import com.manello.piano.ui.LookPanel
import com.manello.piano.ui.LookTab
import com.manello.piano.ui.ManelloTheme
import com.manello.piano.ui.MessageDialog
import com.manello.piano.ui.ShopDialog
import com.manello.piano.ui.SongScreen
import com.manello.piano.ui.TrackPicker
import com.manello.piano.ui.VideoPlan
import com.manello.piano.ui.VideoStudio
import com.manello.piano.ui.WorkingScreen

class MainActivity : ComponentActivity() {
    private val model by viewModels<AppModel>()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val dark = SystemBarStyle.dark(android.graphics.Color.TRANSPARENT)
        enableEdgeToEdge(dark, dark)
        moveSmoothly()
        setContent { ManelloTheme { App(model) } }
        if (savedInstanceState == null) openFrom(intent)
    }

    /** Asks for as many pictures a second as the screen can show. Many phones hold an app at 60 that doesn't ask. */
    private fun moveSmoothly() {
        @Suppress("DEPRECATION") // The replacement needs Android 11.
        val screen = if (Build.VERSION.SDK_INT >= 30) display else windowManager.defaultDisplay
        val now = screen?.mode ?: return
        val best = screen.supportedModes.filter { it.physicalWidth == now.physicalWidth && it.physicalHeight == now.physicalHeight }.maxByOrNull { it.refreshRate } ?: return
        window.attributes = window.attributes.apply { preferredDisplayModeId = best.modeId }
        if (Build.VERSION.SDK_INT >= 35) {
            window.isFrameRatePowerSavingsBalanced = false
            window.decorView.requestedFrameRate = best.refreshRate
        }
        Log.i("Manello", "The screen shows ${best.refreshRate.toInt()} pictures a second")
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        openFrom(intent)
    }

    /** A song tapped in a file manager or shared to the app. */
    private fun openFrom(intent: Intent) {
        // The list of recent apps sends the old song again.
        if (intent.flags and Intent.FLAG_ACTIVITY_LAUNCHED_FROM_HISTORY != 0) return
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
private fun App(model: AppModel) = CompositionLocalProvider(LocalPictures provides model.pictures, LocalHandLook provides model.look.hands, LocalStageLook provides model.look.stage, LocalWatermark provides !model.shop.isClean, LocalIcon provides model::iconOf) {
    val context = LocalContext.current
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri: Uri? -> uri?.let(model::open) }
    val picturePicker = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri: Uri? -> uri?.let { model.ownPicture(it, isIcon = false) } }
    val iconPicker = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri: Uri? -> uri?.let { model.ownPicture(it, isIcon = true) } }
    val musicPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri: Uri? -> uri?.let(model::ownMusic) }
    val videoSaver = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("video/mp4")) { uri: Uri? -> model.studio.saveTo(uri) }
    val bluetoothSwitch = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { model.searchPianos() }
    fun switchBluetoothOn() = if (model.isBluetoothOn) model.searchPianos() else bluetoothSwitch.launch(Intent(BluetoothAdapter.ACTION_REQUEST_ENABLE))
    val bluetoothAsker = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
        if (model.isBluetoothAllowed) switchBluetoothOn()
        else model.say("Bluetooth is not allowed", "To find your piano, allow ${BuildConfig.APP_NAME} to use nearby devices in the settings of the phone. A cable works without it.")
    }
    val studio = remember(model) {
        object : VideoStudio {
            override val state get() = model.studio.state
            override fun make(plan: VideoPlan) = model.makeVideo(plan)
            override fun close() = model.studio.close()
            override fun share() = model.studio.share()
            override fun save() = model.studio.save()
        }
    }
    val musicFont = remember { FontFamily(Font("fonts/Bravura.otf", context.assets)) }
    var isLooking by rememberSaveable { mutableStateOf(false) }
    var isConnecting by rememberSaveable { mutableStateOf(false) }
    var isShopping by rememberSaveable { mutableStateOf(false) }
    val onShop = { isShopping = true }
    val shopOffer = if (BuildConfig.TESTER || model.shop.isClean && !model.shop.isTrial) null else onShop
    var isWide by rememberSaveable { mutableStateOf(false) }
    val isPhone = LocalConfiguration.current.smallestScreenWidthDp < 600
    val screen = model.screen
    val kept = rememberSaveableStateHolder()

    // Free playing needs a wide piano, so a phone turns by itself. Pieces turn when asked.
    Sideways(isPhone && (screen == AppModel.Screen.FreePlay || isWide && screen is AppModel.Screen.Playing))

    when (screen) {
        // Coming back from a piece, the list is where it was.
        AppModel.Screen.Home -> kept.SaveableStateProvider("home") { HomeScreen(
            model.yours, model.songs.sections,
            // Phones disagree on the type of .mid and .mxl files, so every file can be picked.
            onOpenFile = { picker.launch(arrayOf("*/*")) },
            onFreePlay = model::freePlay,
            onOpen = model::open,
            onDelete = model::remove,
            onAbout = { model.say("About ${BuildConfig.APP_NAME}", NAME + "\n\n" + context.assets.open("credits.txt").bufferedReader().use { it.readText() } + "\n" + model.pictures.credits() + "\n\n" + model.songs.credits()) },
            onLook = { isLooking = true },
            onConnect = { isConnecting = true }, piano = model.piano, onShop = shopOffer,
            hero = model.pictures.behind(model.picture, "Manello").takeIf { model.picture != Pictures.AUTO } ?: "candles",
            recent = model.recentRows, favourites = model.favouriteRows,
            onPicture = {
                model.pictureFor = it
                isLooking = true
            },
            onFind = { name ->
                val web = Uri.parse("https://www.google.com/search?q=" + Uri.encode("$name piano MIDI file"))
                try {
                    context.startActivity(Intent(Intent.ACTION_VIEW, web))
                } catch (none: android.content.ActivityNotFoundException) {
                    model.say("No browser", "This device has no app that opens web pages.")
                }
            },
        ) }
        AppModel.Screen.FreePlay -> {
            KeepScreenOn()
            Animate(model)
            FreePlayScreen(
                model.freePlay, model.recorder, musicFont, model::home, { isLooking = true },
                model.pictures.behind(model.picture, "Free play").let { if (model.picture == Pictures.AUTO) "hall" else it }, model.pictureStrength, { isConnecting = true },
            )
        }
        is AppModel.Screen.Working -> {
            BackHandler(onBack = model::home)
            WorkingScreen(screen.title, model::home)
        }
        is AppModel.Screen.Playing -> {
            BackHandler(onBack = model::home)
            KeepScreenOn()
            Animate(model)
            SongScreen(
                screen.song, model, musicFont, model::changeHandSize, model::home,
                onLook = { isLooking = true },
                onConnect = { isConnecting = true },
                onWide = if (isPhone) ({ isWide = !isWide }) else null,
                picture = model.behind(screen.song), pictureStrength = model.pictureStrength,
                studio = studio, onShop = if (BuildConfig.TESTER || model.shop.isClean) null else onShop, onStage = model.look::changeStage,
            )
        }
    }

    if (isLooking) {
        val close = {
            isLooking = false
            model.pictureFor = null
        }
        BackHandler(onBack = close)
        LookPanel(model.look, if (model.pictureFor != null) LookTab.PICTURE else LookTab.HANDS, close)
    }
    val activity = LocalActivity.current
    if (isShopping) ShopDialog(model.shop, { activity?.let(model.shop::buy) }) { isShopping = false }
    if (isConnecting) ConnectPanel(model.connection) { isConnecting = false }
    model.choice?.let { TrackPicker(it.song, model::choose, model::cancelChoice) }
    model.message?.let { (title, text) -> MessageDialog(title, text, model::dismissMessage) }

    LaunchedEffect(model.picking) {
        when (model.picking) {
            AppModel.Picking.PICTURE -> picturePicker.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly))
            AppModel.Picking.ICON -> iconPicker.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly))
            AppModel.Picking.MUSIC -> musicPicker.launch(arrayOf("audio/*", "application/ogg"))
            null -> Unit
        }
        model.picking = null
    }
    LaunchedEffect(model.isAskingForBluetooth) {
        if (!model.isAskingForBluetooth) return@LaunchedEffect
        model.isAskingForBluetooth = false
        if (model.isBluetoothAllowed) switchBluetoothOn() else bluetoothAsker.launch(model.bluetoothPermissions)
    }
    LaunchedEffect(model.studio.saving) {
        val name = model.studio.saving ?: return@LaunchedEffect
        // Turning the phone must not ask twice.
        model.studio.saving = null
        videoSaver.launch(name)
    }
    LaunchedEffect(model.sending) {
        val (uri, type) = model.sending ?: return@LaunchedEffect
        model.sent()
        val send = Intent(Intent.ACTION_SEND).setType(type).putExtra(Intent.EXTRA_STREAM, uri).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        send.clipData = ClipData.newRawUri(null, uri)
        context.startActivity(Intent.createChooser(send, if (type.startsWith("video")) "Share video" else "Send sheet music"))
    }
}

/** Holds a phone on its side while [on]. */
@Composable
private fun Sideways(on: Boolean) {
    val activity = LocalActivity.current ?: return
    LaunchedEffect(on) {
        activity.requestedOrientation = if (on) ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE else ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
        // A phone on its side is not high. The keys and hands get the room of the system bars, which a swipe brings back.
        WindowCompat.getInsetsController(activity.window, activity.window.decorView).run {
            systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
            if (on) hide(WindowInsetsCompat.Type.systemBars()) else show(WindowInsetsCompat.Type.systemBars())
        }
    }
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

private const val NAME = "Himanade is made of three words: himig, Filipino for melody. Mano, Italian for hand. Kanade, from the Japanese word for playing music. " +
    "Together: hands that play a melody. Its icon joins them too: the sun of the Philippines rises over a piano, and two black keys that end like the letters of old Rome become an H with a wave as from a Japanese brush."
