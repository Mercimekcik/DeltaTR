package net.perfectdreams.butterscotch.android.settings

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import net.perfectdreams.butterscotch.android.InputRemap
import net.perfectdreams.butterscotch.android.theme.AppThemes
import net.perfectdreams.butterscotch.android.theme.ThemeColors

@Serializable
data class ButterscotchSettings(
    // Bump this when we need to migrate an old settings.json to a newer shape
    val version: Int = 1,
    // Vibrate when an on-screen button is pressed. The name in the file is new: older files say "on" under the old name, from a
    // time when there was no switch for it
    @SerialName("buttonVibration")
    val enableHapticFeedback: Boolean = false,
    // Vibration strength as a 10..100 percentage (the UI clamps the minimum to 10)
    val hapticStrength: Int = 100,
    val hideVirtualGamepadWhenUsingPhysicalController: Boolean = true,
    val hideVirtualGamepadWhenUsingPhysicalKeyboard: Boolean = true,
    // Flipped by the DirectionalSwap gamepad button: joysticks render as d-pads and d-pads as joysticks
    val swapDirectionalControls: Boolean = false,
    // Shows the in-game cheats, game speed, logs and GML profiler entries. Off for players, toggled from the start screen settings
    val developerMode: Boolean = false,
    // How the on-screen gamepad is drawn, picked in the start screen settings
    val gamepadStyle: GamepadStyle = GamepadStyle.PIXEL_ART,
    // Global opacity of the on-screen gamepad (0.1..1), multiplied with each element's own opacity from the layout
    val gamepadOpacity: Float = 0.75f,
    // Universal remap rules for physical keyboards and controllers
    val remaps: List<InputRemap> = emptyList(),
    // App theme: one of AppThemes.presets ids, or AppThemes.CUSTOM_ID to use customTheme
    val themeId: String = AppThemes.DEFAULT_ID,
    val customTheme: ThemeColors = AppThemes.presets.first().colors,
    // Download and install new versions of the Turkish patch on their own (on unmetered networks). Turned off by removing the patch
    val autoInstallPatch: Boolean = true,
    // Draw the scene dependent borders of Deltarune's console versions around the picture (see ConsoleBorders)
    val consoleBorders: Boolean = false,
    // Leave out the parts of the border above and below the picture, so it can be as high as the screen
    val consoleBordersSidesOnly: Boolean = true,
)

@Serializable
enum class GamepadStyle {
    NORMAL,
    PIXEL_ART,
}
