package com.lperezmo.voicerelay

import android.app.AlarmManager
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.media.AudioManager
import android.os.SystemClock
import android.util.Log

/**
 * Applies a [VolumePreset] to the phone and reads the result back as a
 * [PillState]. Needs Do Not Disturb access: without it Android refuses to
 * start DND, and refuses to move the ringer in or out of silent.
 *
 * The DND hour is an alarm, not a timer in this process, so it still ends if
 * the app is killed. When it ends only DND turns off; the volumes stay at 0.
 */
class VolumeController(private val context: Context) {

    private val audio = context.getSystemService(AudioManager::class.java)
    private val notifications = context.getSystemService(NotificationManager::class.java)
    private val alarms = context.getSystemService(AlarmManager::class.java)
    private val settings = AppSettings(context)
    /** When this controller last turned DND off, in uptime ms. */
    private var leftDndAt = -LATE_RESTORE_MS

    val hasDndAccess: Boolean get() = notifications.isNotificationPolicyAccessGranted

    val dndOn: Boolean
        get() = notifications.currentInterruptionFilter.let {
            it != NotificationManager.INTERRUPTION_FILTER_ALL && it != NotificationManager.INTERRUPTION_FILTER_UNKNOWN
        }

    /** Each stream's top step, or -1 for a stream this phone does not have. */
    fun maxes(): IntArray = IntArray(STREAMS.size) { i ->
        try { audio.getStreamMaxVolume(STREAMS[i]) } catch (_: RuntimeException) { -1 }
    }

    fun levels(): IntArray = IntArray(STREAMS.size) { i ->
        try { audio.getStreamVolume(STREAMS[i]) } catch (_: RuntimeException) { -1 }
    }

    fun ringer(): VolumePreset.Ringer = when (audio.ringerMode) {
        AudioManager.RINGER_MODE_SILENT -> VolumePreset.Ringer.SILENT
        AudioManager.RINGER_MODE_VIBRATE -> VolumePreset.Ringer.VIBRATE
        else -> VolumePreset.Ringer.NORMAL
    }

    fun current(): PillState = VolumeMath.classify(levels(), maxes(), dndOn, ringer())

    /** Returns null on success, or a message saying what stopped it. */
    fun apply(preset: VolumePreset): String? = apply(preset, keepMedia = false)

    /** With [keepMedia] the media volume is left where it is. */
    private fun apply(preset: VolumePreset, keepMedia: Boolean): String? {
        if (!hasDndAccess) return "Grant Do Not Disturb access in Voice Relay"
        val maxes = maxes()
        val levels = VolumeMath.levelsFor(preset, maxes)
        return try {
            if (!preset.dnd) endDnd()
            if (VolumeMath.startsFromNormal(preset)) audio.ringerMode = AudioManager.RINGER_MODE_NORMAL
            for (i in STREAMS.indices) {
                if (levels[i] < 0 || !VolumeMath.setsStream(preset, i)) continue
                if (keepMedia && STREAMS[i] == AudioManager.STREAM_MUSIC) continue
                try {
                    audio.setStreamVolume(STREAMS[i], levels[i], 0)
                } catch (e: RuntimeException) {
                    Log.w(TAG, "${VolumeMath.STREAM_NAMES[i]} refused: ${e.javaClass.simpleName}")
                }
            }
            val dndBefore = dndOn
            // A ringtone at 0 already means vibrate; DND's silent is set on top of that.
            when (preset.ringer) {
                VolumePreset.Ringer.SILENT -> audio.ringerMode = AudioManager.RINGER_MODE_SILENT
                VolumePreset.Ringer.VIBRATE -> audio.ringerMode = AudioManager.RINGER_MODE_VIBRATE
                VolumePreset.Ringer.NORMAL -> {}
            }
            if (preset.dnd) startDnd()
            if (preset == VolumePreset.SILENT && !dndBefore && dndOn) return silentFallback()
            if (preset == VolumePreset.SILENT && dndOn) return "Silent is on, but Do Not Disturb was turned on elsewhere and is still on"
            Log.i(TAG, "Applied ${preset.label}: ${levels().joinToString("/")} of ${maxes.joinToString("/")}, ringer ${ringer()}, dnd $dndOn")
            null
        } catch (e: SecurityException) {
            Log.w(TAG, "Preset refused", e)
            "Android refused the change. Check Do Not Disturb access."
        }
    }

    /**
     * Run a moment after Silent was picked. Android can finish ending DND late and put the old ringer
     * back, so after DND the ringer alone is set again; the media volume and a DND turned on since are
     * left as they are, and nothing is touched while a call rings. That holds for the fallback too: Silent
     * already put media at 0, so any other level was picked since. Returns null, or what went wrong.
     */
    fun settleSilent(): String? {
        if (dndOn) return "Silent is on, but Do Not Disturb is on too"
        if (SystemClock.uptimeMillis() - leftDndAt > LATE_RESTORE_MS || audio.mode == AudioManager.MODE_RINGTONE) return null
        // Read before the ringer moves: a DND that comes on with it can make media read as 0.
        val media = levels()[STREAMS.indexOf(AudioManager.STREAM_MUSIC)]
        return try {
            audio.ringerMode = AudioManager.RINGER_MODE_NORMAL
            audio.ringerMode = AudioManager.RINGER_MODE_SILENT
            if (dndOn) silentFallback(keptMedia = media) else null
        } catch (e: SecurityException) {
            Log.w(TAG, "Silent refused", e)
            "Android refused the change. Check Do Not Disturb access."
        }
    }

    /**
     * Stock Android turns DND on with a silent ringer. Silent promises no DND, so use Mute there.
     * [keptMedia] is the media level to leave alone, or null to put media at 0 like any Mute.
     */
    private fun silentFallback(keptMedia: Int? = null): String {
        Log.w(TAG, "Silent turned DND on; using Mute")
        endDnd()
        apply(VolumePreset.MUTE, keepMedia = keptMedia != null)?.let { return it }
        return "This phone can't be silent without Do Not Disturb. " +
            if (keptMedia != null && keptMedia > 0) "It vibrates instead, and media stays as you set it." else "Mute applied."
    }

    /** DND that lets alarms through, for [DND_MS]. */
    private fun startDnd() {
        notifications.setInterruptionFilter(NotificationManager.INTERRUPTION_FILTER_ALARMS)
        val until = System.currentTimeMillis() + DND_MS
        settings.dndUntil = until
        scheduleExpiry(until)
    }

    /** Turns off DND and forgets the hour. Volumes are left as they are. */
    fun endDnd() {
        alarms.cancel(expiryIntent())
        settings.dndUntil = 0L
        if (hasDndAccess && dndOn) {
            notifications.setInterruptionFilter(NotificationManager.INTERRUPTION_FILTER_ALL)
            leftDndAt = SystemClock.uptimeMillis()
        }
    }

    /**
     * After a reboot the alarm is gone: end an hour that already ran out, or
     * set the alarm again for one still running.
     */
    fun resumeDndTimer() {
        val until = settings.dndUntil
        if (until <= 0L) return
        if (System.currentTimeMillis() >= until) endDnd() else scheduleExpiry(until)
    }

    /** True when the hour ends on the minute; otherwise Android may run it up to 10 minutes late. */
    val exactTimer: Boolean get() = alarms.canScheduleExactAlarms()

    private fun scheduleExpiry(until: Long) {
        val pending = expiryIntent()
        if (alarms.canScheduleExactAlarms()) {
            alarms.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, until, pending)
        } else {
            alarms.setWindow(AlarmManager.RTC_WAKEUP, until, INEXACT_WINDOW_MS, pending)
        }
    }

    private fun expiryIntent(): PendingIntent = PendingIntent.getBroadcast(
        context, 0, Intent(context, DndExpiryReceiver::class.java),
        PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
    )

    companion object {
        private const val TAG = "VoiceRelay"
        const val DND_MS = 60 * 60 * 1000L
        /** How long after DND ends Android may still put the old ringer back. */
        private const val LATE_RESTORE_MS = 2000L
        private const val INEXACT_WINDOW_MS = 10 * 60 * 1000L
        /** Same order as [VolumeMath.STREAM_NAMES] and [VolumePreset.percents]. */
        val STREAMS = intArrayOf(
            AudioManager.STREAM_SYSTEM,
            AudioManager.STREAM_NOTIFICATION,
            AudioManager.STREAM_RING,
            AudioManager.STREAM_MUSIC,
        )
    }
}

/** The DND hour is up: DND off, volumes untouched. */
class DndExpiryReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (AppSettings(context).dndUntil > 0L) VolumeController(context).endDnd()
    }
}
