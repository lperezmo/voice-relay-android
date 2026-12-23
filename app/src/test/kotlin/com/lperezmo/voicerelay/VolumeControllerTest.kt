package com.lperezmo.voicerelay

import android.app.AlarmManager
import android.app.Application
import android.app.NotificationManager
import android.content.Context
import android.media.AudioManager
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

/**
 * Moves between the presets on a fake phone. Robolectric keeps ringer, volumes and DND apart; [StockAudioManager]
 * ties them together the way Android does. Neither models a Galaxy's hidden ringer mode: only a phone can show that.
 */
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
        StockAudioManager.silentTurnsDndOn = false
        StockAudioManager.othersDnd = false
        StockAudioManager.refusesMedia = false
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

    @Test fun `the DND hour ending reads as silent`() {
        volume.apply(VolumePreset.DND)
        volume.endDnd()
        assertEquals(PillState.SILENT, volume.current())
    }

    @Test @Config(shadows = [StockAudioManager::class])
    fun `silent passes through normal, never through vibrate`() {
        for (from in VolumePreset.entries) {
            volume.apply(from)
            StockAudioManager.log.clear()
            assertNull(volume.apply(VolumePreset.SILENT))
            assertEquals("from $from", listOf("ringer 2", "stream 3 to 0", "ringer 0"), StockAudioManager.log)
        }
    }

    @Test @Config(shadows = [StockAudioManager::class])
    fun `where silent turns DND on, silent falls back to mute and says so`() {
        StockAudioManager.silentTurnsDndOn = true
        audio.setStreamVolume(AudioManager.STREAM_MUSIC, 7, 0)
        val message = volume.apply(VolumePreset.SILENT)
        assertTrue(message, message!!.contains("Mute applied"))
        assertEquals(PillState.MUTE, volume.current())
        assertFalse(volume.dndOn)
    }

    @Test @Config(shadows = [StockAudioManager::class])
    fun `the fallback at once never says media was kept`() {
        audio.setStreamVolume(AudioManager.STREAM_MUSIC, 7, 0)
        StockAudioManager.silentTurnsDndOn = true
        StockAudioManager.refusesMedia = true
        val message = volume.apply(VolumePreset.SILENT)
        assertEquals(7, audio.getStreamVolume(AudioManager.STREAM_MUSIC))
        assertTrue(message, message!!.contains("Mute applied"))
    }

    /** DND, then Silent without trouble; from here on a silent ringer turns DND on. */
    private fun silentThatTurnsDndOnLater() {
        assertNull(volume.apply(VolumePreset.DND))
        assertNull(volume.apply(VolumePreset.SILENT))
        StockAudioManager.silentTurnsDndOn = true
        StockAudioManager.log.clear()
    }

    @Test @Config(shadows = [StockAudioManager::class])
    fun `a late fallback to mute keeps the media volume picked since`() {
        silentThatTurnsDndOnLater()
        audio.setStreamVolume(AudioManager.STREAM_MUSIC, 7, 0)
        StockAudioManager.log.clear()
        val message = volume.settleSilent()
        assertTrue(message, message!!.contains("media stays"))
        assertEquals(7, audio.getStreamVolume(AudioManager.STREAM_MUSIC))
        // not even for a moment
        assertTrue(StockAudioManager.log.toString(), StockAudioManager.log.none { it.startsWith("stream 3 ") })
        assertEquals(VolumePreset.Ringer.VIBRATE, volume.ringer())
        assertFalse(volume.dndOn)
        assertEquals(0L, AppSettings(context).dndUntil)
    }

    @Test @Config(shadows = [StockAudioManager::class])
    fun `a late fallback with media untouched is plain mute`() {
        silentThatTurnsDndOnLater()
        val message = volume.settleSilent()
        assertTrue(message, message!!.contains("Mute applied"))
        assertEquals(PillState.MUTE, volume.current())
        assertFalse(volume.dndOn)
    }

    @Test @Config(shadows = [StockAudioManager::class])
    fun `a DND turned on since silent is left alone, and so is media`() {
        silentThatTurnsDndOnLater()
        audio.setStreamVolume(AudioManager.STREAM_MUSIC, 7, 0)
        notifications.setInterruptionFilter(NotificationManager.INTERRUPTION_FILTER_PRIORITY)
        StockAudioManager.log.clear()
        val message = volume.settleSilent()
        assertTrue(message, message!!.contains("Do Not Disturb is on too"))
        assertTrue(StockAudioManager.log.isEmpty())
        assertTrue(volume.dndOn)
        assertEquals(7, audio.getStreamVolume(AudioManager.STREAM_MUSIC))
    }

    @Test @Config(shadows = [StockAudioManager::class])
    fun `silent under someone else's DND stays silent and says DND is on`() {
        StockAudioManager.othersDnd = true
        val message = volume.apply(VolumePreset.SILENT)
        assertTrue(message, message!!.contains("still on"))
        assertEquals(VolumePreset.Ringer.SILENT, volume.ringer())
    }

    @Test fun `without access nothing changes`() {
        volume.apply(VolumePreset.LOUD)
        shadowOf(notifications).setNotificationPolicyAccessGranted(false)
        assertEquals("Grant Do Not Disturb access in Voice Relay", volume.apply(VolumePreset.SILENT))
        assertEquals(PillState.LOUD, volume.current())
        assertEquals(AudioManager.RINGER_MODE_NORMAL, audio.ringerMode)
    }

    /**
     * Records ringer and volume changes. The ringtone at 0 means vibrate, and a ringer out of silent ends DND.
     * [silentTurnsDndOn] is stock Android; [othersDnd] is DND this app cannot end; [refusesMedia] a media volume that will not move.
     */
    @Implements(AudioManager::class)
    class StockAudioManager : ShadowAudioManager() {
        @Implementation
        override fun setStreamVolume(stream: Int, index: Int, flags: Int) {
            if (refusesMedia && stream == AudioManager.STREAM_MUSIC) throw SecurityException("refused")
            log += "stream $stream to $index"
            super.setStreamVolume(stream, index, flags)
            if (stream == AudioManager.STREAM_RING && index == 0) super.setRingerMode(AudioManager.RINGER_MODE_VIBRATE)
        }

        @Implementation
        override fun setRingerMode(mode: Int) {
            log += "ringer $mode"
            super.setRingerMode(mode)
            val dnd = othersDnd || (mode == AudioManager.RINGER_MODE_SILENT && silentTurnsDndOn)
            RuntimeEnvironment.getApplication().getSystemService(NotificationManager::class.java).setInterruptionFilter(
                if (dnd) NotificationManager.INTERRUPTION_FILTER_PRIORITY else NotificationManager.INTERRUPTION_FILTER_ALL,
            )
        }

        companion object {
            val log = mutableListOf<String>()
            var silentTurnsDndOn = false
            var othersDnd = false
            var refusesMedia = false
        }
    }
}
