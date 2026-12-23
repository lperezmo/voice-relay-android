package com.lperezmo.voicerelay

import android.app.Application
import android.content.Intent
import android.content.pm.PackageInfo
import android.content.pm.PackageManager
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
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
