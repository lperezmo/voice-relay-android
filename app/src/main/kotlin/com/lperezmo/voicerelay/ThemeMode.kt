package com.lperezmo.voicerelay

/**
 * The settings screens' theme: light, the system's, or night. [nightMode] is the
 * matching AppCompatDelegate constant (used on Android 11) and [systemNightMode] the
 * UiModeManager one (Android 12 and later, see VoiceRelayApp.applyTheme), both written
 * as numbers so this stays Android-free (ThemeModeTest checks them against Android's).
 * [label] is the toggle's content description. The Glyph screens and the floating
 * buttons do not follow it.
 */
enum class ThemeMode(val key: String, val nightMode: Int, val systemNightMode: Int, val label: String) {
    LIGHT("light", 1, 1, "Light theme"), // AppCompatDelegate.MODE_NIGHT_NO, UiModeManager.MODE_NIGHT_NO
    SYSTEM("system", -1, 0, "Follow the system theme"), // MODE_NIGHT_FOLLOW_SYSTEM, UiModeManager.MODE_NIGHT_AUTO
    NIGHT("night", 2, 2, "Night theme"); // AppCompatDelegate.MODE_NIGHT_YES, UiModeManager.MODE_NIGHT_YES

    companion object {
        /** The mode saved under [key]; anything unknown, or nothing saved, follows the system. */
        fun fromKey(key: String?): ThemeMode = entries.firstOrNull { it.key == key } ?: SYSTEM
    }
}
