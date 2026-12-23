package com.lperezmo.voicerelay

import android.app.Application
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageInfo
import android.content.pm.PackageManager
import android.os.Looper
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/** What Signs & Whistle is sent, and only when it lets Voice Relay. */
@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class)
class SignsWhistleTest {
    private val app: Application = RuntimeEnvironment.getApplication()

    private fun sent(): List<Intent> = shadowOf(app).broadcastIntents.filter { it.action == SignsWhistle.ACTION }

    @Test fun `each whistle goes to Signs and Whistle alone, by the name it knows`() {
        shadowOf(app).grantPermissions(SignsWhistle.PERMISSION)
        WhistleSignal.entries.forEach { SignsWhistle.send(app, it) }
        assertEquals(
            listOf("whistle:rising", "whistle:falling", "whistle:long", "whistle:short"),
            sent().map { it.getStringExtra("signal") },
        )
        assertTrue(sent().all { it.`package` == "com.lperezmo.signs" && it.action == "com.lperezmo.signs.SIGNAL" })
    }

    @Test fun `without the permission nothing is sent`() {
        shadowOf(app).denyPermissions(SignsWhistle.PERMISSION)
        SignsWhistle.send(app, WhistleSignal.SHORT)
        assertEquals(emptyList<Intent>(), sent())
    }

    /** Signs & Whistle, answering every whistle with [code]. */
    private fun openedWhenAnswered(code: Int): Intent? {
        shadowOf(app).grantPermissions(SignsWhistle.PERMISSION)
        val signs = object : BroadcastReceiver() {
            override fun onReceive(context: Context, intent: Intent) { resultCode = code }
        }
        app.registerReceiver(signs, IntentFilter(SignsWhistle.ACTION), Context.RECEIVER_EXPORTED)
        SignsWhistle.send(app, WhistleSignal.LONG)
        shadowOf(Looper.getMainLooper()).idle()
        app.unregisterReceiver(signs)
        return shadowOf(app).nextStartedActivity
    }

    @Test fun `opens the start watching screen only when asked to`() {
        assertNull(openedWhenAnswered(0))
        assertNull(openedWhenAnswered(1))
        val opened = openedWhenAnswered(SignsWhistle.OPEN_START_WATCHING)!!
        assertEquals("com.lperezmo.signs", opened.component!!.packageName)
        assertEquals("com.lperezmo.signs.ui.StartWatchActivity", opened.component!!.className)
    }

    @Test fun `the manifest asks for the permission`() {
        val info = app.packageManager.getPackageInfo(app.packageName, PackageManager.GET_PERMISSIONS)
        assertTrue(SignsWhistle.PERMISSION in info.requestedPermissions!!)
    }

    @Test fun `knows whether the app is there`() {
        assertFalse(SignsWhistle.installed(app))
        shadowOf(app.packageManager).installPackage(PackageInfo().apply { packageName = SignsWhistle.PKG })
        assertTrue(SignsWhistle.installed(app))
    }
}
