package com.lperezmo.voicerelay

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

    /** Never throws: a whistle that cannot be sent is only a line in the log. */
    fun send(context: Context, signal: WhistleSignal) {
        try {
            if (!allowed(context)) {
                Log.w(TAG, "Whistle: Signs & Whistle does not accept whistles from this install")
                return
            }
            context.sendBroadcast(intent(signal))
            Log.i(TAG, "Whistle: sent ${signal.id}")
        } catch (e: RuntimeException) {
            Log.w(TAG, "Whistle: could not send ${signal.id}: ${e.javaClass.simpleName}")
        }
    }
}
