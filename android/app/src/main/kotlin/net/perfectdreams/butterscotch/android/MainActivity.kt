package net.perfectdreams.butterscotch.android

import android.content.Context
import android.content.Intent
import android.graphics.BitmapFactory
import android.os.Bundle
import android.util.Log
import android.view.KeyEvent
import android.view.MotionEvent
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.core.splashscreen.SplashScreen.Companion.installSplashScreen
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import net.perfectdreams.butterscotch.android.theme.ButterscotchAndroidTheme

/** Start screen of the imported Deltarune ([GameManager]). Returning from [GameActivity] lands back here. */
class MainActivity : ComponentActivity() {
    // Physical keyboard / controller input is handed to whichever tool screen is listening (each only
    // consumes events while its screen is open), otherwise it keeps its normal behaviour
    private val gamepadTesterState = GamepadTesterState()
    private val keyboardTesterState = KeyboardTesterState()
    private val inputCapture = InputCaptureState()

    override fun dispatchKeyEvent(event: KeyEvent): Boolean =
        inputCapture.onKeyEvent(event) || gamepadTesterState.onKeyEvent(event) || keyboardTesterState.onKeyEvent(event) || super.dispatchKeyEvent(event)

    override fun dispatchGenericMotionEvent(event: MotionEvent): Boolean =
        inputCapture.onMotionEvent(event) || gamepadTesterState.onMotionEvent(event) || super.dispatchGenericMotionEvent(event)

    override fun onCreate(savedInstanceState: Bundle?) {
        installSplashScreen()
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()

        val gameLibrary = Libraries.loadGameLibrary(this.applicationContext)
        val launcher = LauncherInfo.load(this)

        setContent {
            ButterscotchAndroidTheme {
                LaunchedEffect(Unit) { UpdateChecker.autoCheck() }
                UpdateDialog()
                BorderDownloadDialog()
                var savesOpen by rememberSaveable { mutableStateOf(false) }
                var settingsOpen by rememberSaveable { mutableStateOf(false) }
                // Tool screens opened from settings; going back returns to the settings screen
                var settingsPage by rememberSaveable { mutableStateOf<String?>(null) }
                when (settingsPage) {
                    "gamepad" -> {
                        GamepadTesterScreen(gamepadTesterState, onBack = { settingsPage = null })
                        return@ButterscotchAndroidTheme
                    }
                    "keyboard" -> {
                        KeyboardTesterScreen(keyboardTesterState, onBack = { settingsPage = null })
                        return@ButterscotchAndroidTheme
                    }
                    "theme" -> {
                        ThemeScreen(onBack = { settingsPage = null })
                        return@ButterscotchAndroidTheme
                    }
                    "remap" -> {
                        InputRemapScreen(inputCapture, onBack = { settingsPage = null })
                        return@ButterscotchAndroidTheme
                    }
                }
                if (settingsOpen) {
                    AppSettingsScreen(onBack = { settingsOpen = false }, onOpenPage = { settingsPage = it })
                    return@ButterscotchAndroidTheme
                }
                val entry = gameLibrary.entries.firstOrNull { it.id == GameManager.GAME_ID }
                if (savesOpen && entry != null) {
                    SavesScreen(
                        title = entry.title,
                        saveDir = gameLibrary.savesDir(entry),
                        accentColor = launcher.accentColor,
                        saveEditor = remember { SaveEditor.forDeltarune(this@MainActivity) },
                        onBack = { savesOpen = false },
                    )
                    return@ButterscotchAndroidTheme
                }

                StartScreen(
                    launcher = launcher,
                    // Saves outlive the game's files, so they stay reachable without them
                    hasSaves = entry != null,
                    onStart = ::startGame,
                    onOpenSaves = { savesOpen = true },
                    onOpenSettings = { settingsOpen = true },
                )
            }
        }
    }

    override fun onStart() {
        super.onStart()
        GameManager.init(this)
    }

    private fun startGame() {
        if (!GameManager.canStart) return
        startActivity(Intent(this, GameActivity::class.java).apply {
            putExtra(GameActivity.EXTRA_GAME_ID, GameManager.GAME_ID.toString())
        })
    }

    companion object {
        private const val TAG = "MainActivity"
        const val ACTION_LAUNCH_GAME = "net.perfectdreams.butterscotch.android.action.LAUNCH_GAME"
    }
}

/** Start screen extras from `assets/launcher/game/`: `logo.png` replaces the title text, `info.json` sets the button color. */
class LauncherInfo(val logo: ImageBitmap?, val accentColor: Color?) {
    @Serializable
    private class InfoFile(val accentColor: String? = null)

    companion object {
        private const val TAG = "LauncherInfo"
        private const val DIR = "launcher/game"
        private val json = Json { ignoreUnknownKeys = true }

        fun load(context: Context): LauncherInfo {
            val logo = runCatching {
                context.assets.open("$DIR/logo.png").use { BitmapFactory.decodeStream(it)?.asImageBitmap() }
            }.getOrNull()
            val info = runCatching {
                context.assets.open("$DIR/info.json").use { json.decodeFromString<InfoFile>(it.readBytes().toString(Charsets.UTF_8)) }
            }.onFailure { if (it !is java.io.FileNotFoundException) Log.w(TAG, "Invalid $DIR/info.json", it) }.getOrNull()
            val accentColor = info?.accentColor?.let { runCatching { Color(android.graphics.Color.parseColor(it)) }.getOrNull() }
            return LauncherInfo(logo, accentColor)
        }
    }
}
