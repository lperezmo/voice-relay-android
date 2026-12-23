package com.lperezmo.voicerelay

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.util.Log

/**
 * Tells Signs & Whistle, a sibling app on the phone, which whistle was heard; that app decides what
 * it does. Its receiver is guarded by [PERMISSION], which it gives to Voice Relay's release key
 * (signature|knownSigner). As with Fridge Labels, Android may only give it when Voice Relay is
 * installed or updated after Signs & Whistle.
 */
object SignsWhistle {
    const val PKG = "com.lperezmo.signs"
    const val PERMISSION = "com.lperezmo.signs.permission.SIGNAL"
    const val ACTION = "com.lperezmo.signs.SIGNAL"
    const val EXTRA_SIGNAL = "signal"
    private const val TAG = "VoiceRelay"

    fun installed(context: Context): Boolean = try {
        context.packageManager.getPackageInfo(PKG, 0)
        true
    } catch (_: Exception) {
        // Not there, or Android could not say: asked as the wake word's mic starts, so it never throws.
        false
    }

    /** Whether Android gave Voice Relay the permission to send whistles. Without it they are dropped silently. */
    fun allowed(context: Context): Boolean = context.checkSelfPermission(PERMISSION) == PackageManager.PERMISSION_GRANTED

    /** Only Signs & Whistle gets it, and at once: a whistle is something the person is waiting on. */
    fun intent(signal: WhistleSignal): Intent = Intent(ACTION)
        .setPackage(PKG)
        .addFlags(Intent.FLAG_RECEIVER_FOREGROUND)
        .putExtra(EXTRA_SIGNAL, signal.id)

    /** Its answer when the whistle is set to start watching: Android lets only an app like this one open that screen. */
    const val OPEN_START_WATCHING = 10
    const val START_WATCHING = "com.lperezmo.signs.ui.StartWatchActivity"

    fun startWatchingIntent(): Intent = Intent().setClassName(PKG, START_WATCHING).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)

    private val answer = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            if (resultCode != OPEN_START_WATCHING) return
            try {
                (WhisperAccessibilityService.instance ?: context).startActivity(startWatchingIntent())
                Log.i(TAG, "Whistle: opened Signs & Whistle to start watching")
            } catch (e: Exception) {
                Log.w(TAG, "Whistle: could not open Signs & Whistle: ${e.javaClass.simpleName}")
            }
        }
    }

    /** Never throws: a whistle that cannot be sent is only a line in the log. */
    fun send(context: Context, signal: WhistleSignal) {
        try {
            if (!allowed(context)) {
                Log.w(TAG, "Whistle: Signs & Whistle does not accept whistles from this install")
                return
            }
            context.sendOrderedBroadcast(intent(signal), null, answer, null, 0, null, null)
            Log.i(TAG, "Whistle: sent ${signal.id}")
        } catch (e: RuntimeException) {
            Log.w(TAG, "Whistle: could not send ${signal.id}: ${e.javaClass.simpleName}")
        }
    }
}
