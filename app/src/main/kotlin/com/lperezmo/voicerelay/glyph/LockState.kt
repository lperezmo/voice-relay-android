package com.lperezmo.voicerelay.glyph

import android.app.KeyguardManager
import android.content.Context

/** The phone's lock state, as [LockedCanvas] wants it. */
object LockState {
    /**
     * True while the lock screen is up, also while something shows over it; false once it has
     * been dismissed; null when Android will not say, which [LockedCanvas] counts as locked.
     * The same check lock-screen dictation uses.
     */
    fun keyguardLocked(context: Context): Boolean? = try {
        context.getSystemService(KeyguardManager::class.java)?.isKeyguardLocked
    } catch (_: Exception) {
        null
    }
}
