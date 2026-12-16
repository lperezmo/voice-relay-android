package com.lperezmo.voicerelay.glyph

import android.app.Activity
import android.app.Application
import android.content.ComponentName
import android.content.Intent
import android.content.pm.PackageInfo
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowToast

/** Exercise Glyph's action, not just the lower-level sender used by the Print pill. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class)
class DateLabelActionTest {
    class PrintActivity : Activity() {
        val attempts = mutableListOf<Intent>()
        var refuse = false

        override fun sendBroadcast(intent: Intent) {
            attempts += intent
            if (refuse) throw SecurityException("Broadcast refused")
        }
    }

    @Test fun `a refused broadcast reports failure to the locked canvas and a retry can succeed`() {
        Robolectric.buildActivity(PrintActivity::class.java).setup().use { controller ->
            val activity = controller.get()
            shadowOf(activity.packageManager).installPackage(PackageInfo().apply { packageName = Actions.LABELS_PKG })

            activity.refuse = true
            assertFalse(Actions.run(activity, Action.PrintDateLabel))
            assertEquals(1, activity.attempts.size)

            activity.refuse = false
            assertTrue(Actions.run(activity, Action.PrintDateLabel))
            assertEquals(2, activity.attempts.size)
            for (intent in activity.attempts) {
                assertEquals(Actions.LABELS_PRINT, intent.action)
                assertEquals(ComponentName(Actions.LABELS_PKG, Actions.LABELS_RECEIVER), intent.component)
                assertEquals("1", intent.getStringExtra("copies"))
                assertTrue(intent.flags and Intent.FLAG_INCLUDE_STOPPED_PACKAGES != 0)
            }
        }
    }

    @Test fun `missing Fridge Labels still explains the failure without sending a broadcast`() {
        Robolectric.buildActivity(PrintActivity::class.java).setup().use { controller ->
            val activity = controller.get()
            assertFalse(Actions.run(activity, Action.PrintDateLabel))
            assertTrue(activity.attempts.isEmpty())
            assertEquals("Fridge Labels is not installed.", ShadowToast.getTextOfLatestToast())
        }
    }
}
