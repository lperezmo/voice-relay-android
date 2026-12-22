package com.lperezmo.voicerelay

import android.app.AlarmManager
import android.app.Application
import android.app.NotificationManager
import android.content.Context
import android.media.AudioManager
import android.provider.Settings
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.Implementation
import org.robolectric.annotation.Implements
import org.robolectric.shadows.ShadowAudioManager

/** Moves between the presets on Robolectric's phone, which keeps DND apart from the ringer as a Galaxy does. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class)
class VolumeControllerTest {
    private val context: Context get() = RuntimeEnvironment.getApplication()
    private val audio get() = context.getSystemService(AudioManager::class.java)
    private val notifications get() = context.getSystemService(NotificationManager::class.java)
    private val alarms get() = shadowOf(context.getSystemService(AlarmManager::class.java))
    private lateinit var volume: VolumeController

    @Before fun setUp() {
        StockAudioManager.log.clear()
        shadowOf(notifications).setNotificationPolicyAccessGranted(true)
        notifications.setInterruptionFilter(NotificationManager.INTERRUPTION_FILTER_ALL)
        volume = VolumeController(context)
    }

    private fun assertOn(preset: VolumePreset, from: VolumePreset?) {
        val step = "$from to $preset"
        assertEquals(step, preset, volume.current().preset)
        assertEquals(step, preset.ringer, volume.ringer())
        assertEquals(step, preset.dnd, volume.dndOn)
        assertEquals(step, preset.dnd, AppSettings(context).dndUntil > 0L)
        assertEquals(step, preset.dnd, alarms.scheduledAlarms.isNotEmpty())
        val want = VolumeMath.levelsFor(preset, volume.maxes())
        for (i in want.indices) {
            if (VolumeMath.setsStream(preset, i)) assertEquals("$step, stream $i", want[i], volume.levels()[i])
        }
    }

    @Test fun `every step to every other step sets its own sound, vibration and DND`() {
        for (from in VolumePreset.entries) for (to in VolumePreset.entries) {
            assertNull(volume.apply(from))
            assertOn(from, null)
            assertNull(volume.apply(to))
            assertOn(to, from)
        }
    }

    @Test fun `silent leaves the brightness alone`() {
        val resolver = context.contentResolver
        Settings.System.putInt(resolver, Settings.System.SCREEN_BRIGHTNESS, 123)
        assertNull(volume.apply(VolumePreset.SILENT))
        assertEquals(123, Settings.System.getInt(resolver, Settings.System.SCREEN_BRIGHTNESS))
    }

    @Test fun `the DND hour ending reads as silent`() {
        volume.apply(VolumePreset.DND)
        volume.endDnd()
        assertEquals(PillState.SILENT, volume.current())
    }

    @Test @Config(shadows = [StockAudioManager::class])
    fun `silent passes through normal, never through vibrate`() {
        volume.apply(VolumePreset.MUTE)
        StockAudioManager.log.clear()
        StockAudioManager.silentTurnsDndOn = false
        assertNull(volume.apply(VolumePreset.SILENT))
        assertEquals(listOf(AudioManager.RINGER_MODE_NORMAL, AudioManager.RINGER_MODE_SILENT), StockAudioManager.log)
    }

    @Test @Config(shadows = [StockAudioManager::class])
    fun `where silent turns DND on, silent falls back to mute and says so`() {
        StockAudioManager.silentTurnsDndOn = true
        val message = volume.apply(VolumePreset.SILENT)
        assertTrue(message, message!!.contains("Mute applied"))
        assertEquals(PillState.MUTE, volume.current())
        assertFalse(volume.dndOn)
    }

    @Test fun `without access nothing changes`() {
        volume.apply(VolumePreset.LOUD)
        shadowOf(notifications).setNotificationPolicyAccessGranted(false)
        assertEquals("Grant Do Not Disturb access in Voice Relay", volume.apply(VolumePreset.SILENT))
        assertEquals(PillState.LOUD, volume.current())
        assertEquals(AudioManager.RINGER_MODE_NORMAL, audio.ringerMode)
    }

    /** Records ringer changes and, when asked, turns DND on with a silent ringer as stock Android does. */
    @Implements(AudioManager::class)
    class StockAudioManager : ShadowAudioManager() {
        @Implementation
        override fun setRingerMode(mode: Int) {
            log += mode
            super.setRingerMode(mode)
            if (mode == AudioManager.RINGER_MODE_SILENT && silentTurnsDndOn) {
                RuntimeEnvironment.getApplication().getSystemService(NotificationManager::class.java)
                    .setInterruptionFilter(NotificationManager.INTERRUPTION_FILTER_PRIORITY)
            }
        }

        companion object {
            val log = mutableListOf<Int>()
            var silentTurnsDndOn = false
        }
    }
}
