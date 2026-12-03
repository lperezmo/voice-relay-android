package com.lperezmo.voicerelay

import android.app.UiModeManager
import androidx.appcompat.app.AppCompatDelegate
import org.junit.Assert.assertEquals
import org.junit.Test

class ThemeModeTest {

    @Test fun `each mode reads back from its saved key`() {
        for (mode in ThemeMode.entries) assertEquals(mode, ThemeMode.fromKey(mode.key))
    }

    @Test fun `nothing saved or an unknown key follows the system`() {
        assertEquals(ThemeMode.SYSTEM, ThemeMode.fromKey(null))
        assertEquals(ThemeMode.SYSTEM, ThemeMode.fromKey(""))
        assertEquals(ThemeMode.SYSTEM, ThemeMode.fromKey("dark"))
        assertEquals(ThemeMode.SYSTEM, ThemeMode.fromKey("LIGHT"))
    }

    @Test fun `the default is the system theme`() {
        assertEquals(ThemeMode.SYSTEM, ThemeMode.fromKey(AppSettings.DEFAULT_THEME_MODE))
    }

    @Test fun `the night modes are AppCompat's`() {
        assertEquals(AppCompatDelegate.MODE_NIGHT_NO, ThemeMode.LIGHT.nightMode)
        assertEquals(AppCompatDelegate.MODE_NIGHT_FOLLOW_SYSTEM, ThemeMode.SYSTEM.nightMode)
        assertEquals(AppCompatDelegate.MODE_NIGHT_YES, ThemeMode.NIGHT.nightMode)
    }

    @Test fun `the system's night modes are UiModeManager's`() {
        assertEquals(UiModeManager.MODE_NIGHT_NO, ThemeMode.LIGHT.systemNightMode)
        assertEquals(UiModeManager.MODE_NIGHT_AUTO, ThemeMode.SYSTEM.systemNightMode)
        assertEquals(UiModeManager.MODE_NIGHT_YES, ThemeMode.NIGHT.systemNightMode)
    }

    @Test fun `the toggle runs sun, system, moon, and each icon says what it does`() {
        assertEquals(listOf(ThemeMode.LIGHT, ThemeMode.SYSTEM, ThemeMode.NIGHT), ThemeMode.entries)
        assertEquals(
            listOf("Light theme", "Follow the system theme", "Night theme"),
            ThemeMode.entries.map { it.label },
        )
    }
}
