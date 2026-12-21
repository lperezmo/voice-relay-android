package com.lperezmo.voicerelay

import android.app.Application
import android.app.UiModeManager
import android.content.Context
import android.os.Build
import androidx.appcompat.app.AppCompatDelegate

/** Applies the saved theme (light, system or night) before any settings screen opens. */
class VoiceRelayApp : Application() {
    override fun onCreate() {
        super.onCreate()
        applyTheme(this, AppSettings(this).themeMode)
        TimerController.restoreHistory(this)
    }

    companion object {
        /**
         * Switches the app to [mode]; open settings screens are recreated in the new colours.
         * On Android 12 and later the system does it and remembers it, so the starting window
         * has the right colours too. On Android 11 AppCompat does it, once its screens open.
         * Only one of the two is used: with both, a change would recreate the screen twice.
         */
        fun applyTheme(context: Context, mode: ThemeMode) {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                // Nothing happens when it is already the app's mode, as on every start after the first.
                context.getSystemService(UiModeManager::class.java)?.setApplicationNightMode(mode.systemNightMode)
            } else {
                AppCompatDelegate.setDefaultNightMode(mode.nightMode)
            }
        }
    }
}
