package com.lperezmo.voicerelay

import android.app.ActivityManager
import android.app.KeyguardManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import android.os.SystemClock
import android.provider.Settings
import android.util.Log
import androidx.core.content.ContextCompat

/**
 * "Power button stops the ring": while a timer rings, pressing the power button stops it.
 * Owned by [TimerController], which owns the ringing, so it works whether the floating button
 * or the wake word is on. While something rings (and only then) it listens for the screen
 * going on and off, and holds the screen on so the screen timeout cannot be taken for a press;
 * [PowerPress] makes the call. Main thread only.
 */
internal class TimerPowerButton(private val context: Context, private val timers: TimerController) {

    private val settings by lazy { AppSettings(context) }
    private val power = context.getSystemService(PowerManager::class.java)
    private val keyguard = context.getSystemService(KeyguardManager::class.java)
    private val main = Handler(Looper.getMainLooper())
    private val press = PowerPress()
    private var listening = false
    private var hold: PowerManager.WakeLock? = null
    private var heldSince = 0L
    private val recheck = Runnable { refresh() }

    private val receiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            val now = SystemClock.elapsedRealtime()
            when (intent.action) {
                Intent.ACTION_SCREEN_ON -> press.screenOn(now, keyguard.isKeyguardLocked)
                Intent.ACTION_USER_PRESENT -> press.unlocked(now)
                Intent.ACTION_SCREEN_OFF -> screenOff(now)
            }
        }
    }

    /** Starts or stops watching to match what rings now and the setting. Safe to call at any time. */
    fun refresh() {
        main.removeCallbacks(recheck)
        val wall = System.currentTimeMillis()
        val quietAt = if (settings.powerButtonStopsRing) timers.ringing().map { it.second + TimerText.RING_MS } else emptyList()
        if (quietAt.isEmpty()) return stop()
        start(quietAt.max() - wall)
        // A ring goes quiet by itself after RING_MS: look again when the first one does, and
        // now and then before that, as a notification can go away without telling us.
        main.postDelayed(recheck, (quietAt.min() - wall).coerceIn(1_000, RECHECK_MS))
    }

    private fun start(ringsForMs: Long) {
        if (!listening) {
            press.reset()
            ContextCompat.registerReceiver(
                context, receiver,
                IntentFilter().apply {
                    addAction(Intent.ACTION_SCREEN_ON)
                    addAction(Intent.ACTION_SCREEN_OFF)
                    addAction(Intent.ACTION_USER_PRESENT)
                },
                ContextCompat.RECEIVER_NOT_EXPORTED,
            )
            listening = true
            Log.i(TAG, "Timer: power button watch on")
        }
        // Keeps the screen on (dimmed after the usual timeout) while it rings, without turning it on.
        val lock = hold ?: @Suppress("DEPRECATION") power.newWakeLock(PowerManager.SCREEN_DIM_WAKE_LOCK, "VoiceRelay:timerRing")
            .apply { setReferenceCounted(false) }
            .also { hold = it }
        if (!lock.isHeld) heldSince = SystemClock.elapsedRealtime()
        lock.acquire(ringsForMs.coerceIn(1_000, TimerText.RING_MS))
    }

    private fun stop() {
        if (listening) {
            try { context.unregisterReceiver(receiver) } catch (_: IllegalArgumentException) {}
            listening = false
            Log.i(TAG, "Timer: power button watch off")
        }
        hold?.let { if (it.isHeld) it.release() }
        hold = null
    }

    private fun screenOff(now: Long) {
        if (!settings.powerButtonStopsRing) return
        // Android ignores a screen hold from an app it has set aside (cached), so only count it when it holds.
        val heldFor = hold?.takeIf { it.isHeld && kept() }?.let { now - heldSince }
        val stop = press.screenOff(now, System.currentTimeMillis(), timers.timers(), screenTimeout(), heldFor, timers::ringsSince)
        if (stop.isEmpty()) {
            Log.i(TAG, "Timer: screen off, not taken for a power press")
            return
        }
        // The same stop as the notification's Stop button. The timer listeners then refresh the
        // button's ring (its gold, and the tucked cluster opened for it).
        val stopped = stop.mapNotNull { timers.stop(it.id) }
        Log.i(TAG, "Timer: stopped ${stopped.size} ringing timer(s) with the power button")
    }

    private fun screenTimeout(): Long = try {
        Settings.System.getLong(context.contentResolver, Settings.System.SCREEN_OFF_TIMEOUT)
    } catch (_: Exception) {
        PowerPress.MIN_SCREEN_TIMEOUT_MS
    }

    private fun kept(): Boolean {
        val info = ActivityManager.RunningAppProcessInfo()
        ActivityManager.getMyMemoryState(info)
        return info.importance < ActivityManager.RunningAppProcessInfo.IMPORTANCE_CACHED
    }

    private companion object {
        const val TAG = "VoiceRelay"
        /** Longest wait between looks while something rings. */
        const val RECHECK_MS = 15_000L
    }
}
