package com.lperezmo.voicerelay

import android.app.Activity
import android.app.Application
import android.content.ContentProvider
import android.content.ContentValues
import android.content.pm.PackageInfo
import android.database.Cursor
import android.net.Uri
import android.os.Bundle
import android.os.Looper
import com.lperezmo.voicerelay.glyph.Action
import com.lperezmo.voicerelay.glyph.Actions
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowToast
import java.time.LocalDateTime
import java.util.concurrent.Executor

/** Glyph's date label and Snap many's thumbnails and prints through the Android provider. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class)
class FridgeLabelsProviderTest {

    class FakeLabels : ContentProvider() {
        override fun onCreate() = true
        override fun call(method: String, arg: String?, extras: Bundle?): Bundle {
            calls += method to extras?.getString("json")
            if (method == "preview") return preview
            return Bundle().apply { putString("json", answer) }
        }
        override fun query(uri: Uri, p: Array<out String>?, s: String?, a: Array<out String>?, o: String?): Cursor? = null
        override fun getType(uri: Uri): String? = null
        override fun insert(uri: Uri, values: ContentValues?): Uri? = null
        override fun delete(uri: Uri, s: String?, a: Array<out String>?) = 0
        override fun update(uri: Uri, v: ContentValues?, s: String?, a: Array<out String>?) = 0

        companion object {
            val calls = mutableListOf<Pair<String, String?>>()
            lateinit var preview: Bundle
            var answer = """{"ok":true,"message":"Printed"}"""
        }
    }

    private lateinit var saved: Executor

    @Before fun setUp() {
        FakeLabels.calls.clear()
        FakeLabels.preview = Bundle()
        FakeLabels.answer = """{"ok":true,"message":"Printed"}"""
        saved = FridgeLabels.worker
        FridgeLabels.worker = Executor { it.run() }
    }

    @After fun tearDown() {
        FridgeLabels.worker = saved
    }

    private fun withActivity(installed: Boolean, allowed: Boolean, body: (Activity) -> Unit) {
        Robolectric.buildActivity(Activity::class.java).setup().use { controller ->
            val activity = controller.get()
            if (installed) {
                shadowOf(activity.packageManager).installPackage(PackageInfo().apply { packageName = FridgeLabels.PKG })
                Robolectric.setupContentProvider(FakeLabels::class.java, FridgeLabels.AUTHORITY)
            }
            if (allowed) shadowOf(activity.application).grantPermissions(FridgeLabels.PERMISSION)
            body(activity)
        }
    }

    private fun idle() = shadowOf(Looper.getMainLooper()).idle()

    @Test fun `Many asks for just a PNG and prints the full label with either provider version`() =
        withActivity(installed = true, allowed = true) { activity ->
            val at = LocalDateTime.of(2026, 12, 20, 9, 30)
            val row = ManyRow(1, "Salsa", opened = true, copies = 3, on = true, box = null)
            val png = byteArrayOf(1, 2, 3)
            // Before Fridge Labels 0.6.1, the provider ignored keep and returned an ID too.
            for (reply in listOf("""{"kind":"template"}""", """{"kind":"template","preview_id":"abcdef01"}""")) {
                FakeLabels.calls.clear()
                FakeLabels.preview.putString("json", reply)
                FakeLabels.preview.putByteArray("png", png)
                val spec = ManyPlan.spec(row, at, copies = 1)!!
                assertArrayEquals(png, FridgeLabels.preview(activity, spec).getOrThrow())
                val (method, json) = FakeLabels.calls.single()
                assertEquals("preview", method)
                val sent = JSONObject(json!!)
                assertEquals(false, sent.get("keep"))
                assertFalse(sent.optBoolean("show_on_phone"))
                assertFalse(sent.optBoolean("save"))
                assertEquals(1, sent.getInt("copies"))
                assertEquals("Salsa", sent.getString("title"))
                assertEquals(spec.getJSONArray("lines").toString(), sent.getJSONArray("lines").toString())
                assertFalse(spec.has("keep"))

                val print = ManyPlan.spec(row, at)!!
                val expected = print.toString()
                assertEquals(LabelOutcome.Printed, FridgeLabels.print(activity, print))
                assertEquals(listOf("preview", "print"), FakeLabels.calls.map { it.first })
                assertEquals(expected, FakeLabels.calls.last().second)
                assertEquals(3, print.getInt("copies"))
                assertFalse(print.has("keep"))
                assertFalse(print.has("preview_id"))
            }
        }

    @Test fun `a missing PNG never triggers a retry or print`() =
        withActivity(installed = true, allowed = true) { activity ->
            FakeLabels.preview.putString("json", """{"preview_id":"abcdef01"}""")
            val result = FridgeLabels.preview(activity, FridgeLabels.dateLabel())
            assertEquals(FridgeLabels.NO_ANSWER, result.exceptionOrNull()?.message)
            assertEquals("preview", FakeLabels.calls.single().first)
        }

    @Test fun `missing Fridge Labels explains the failure and asks nothing`() = withActivity(installed = false, allowed = true) { activity ->
        assertFalse(Actions.run(activity, Action.PrintDateLabel))
        assertTrue(FakeLabels.calls.isEmpty())
        assertEquals("Fridge Labels is not installed.", ShadowToast.getTextOfLatestToast())
    }

    @Test fun `without Fridge Labels' permission it says how to get it and asks nothing`() = withActivity(installed = true, allowed = false) { activity ->
        assertFalse(Actions.run(activity, Action.PrintDateLabel))
        assertTrue(FakeLabels.calls.isEmpty())
        assertEquals(FridgeLabels.NOT_ALLOWED + ".", ShadowToast.getTextOfLatestToast())
    }

    @Test fun `a date label goes to the provider's print as one copy with the app's settings`() = withActivity(installed = true, allowed = true) { activity ->
        var failed = 0
        assertTrue(Actions.run(activity, Action.PrintDateLabel) { failed++ })
        idle()
        assertEquals(1, FakeLabels.calls.size)
        assertEquals("print", FakeLabels.calls[0].first)
        val spec = JSONObject(FakeLabels.calls[0].second!!)
        assertEquals(1, spec.getInt("copies"))
        assertFalse(spec.has("title"))
        assertFalse(spec.has("date"))
        assertEquals(0, failed)
    }

    @Test fun `a label that did not print says why and gives the locked print back`() = withActivity(installed = true, allowed = true) { activity ->
        FakeLabels.answer = """{"ok":false,"message":"The printer's lid is open. Close it"}"""
        var failed = 0
        assertTrue(Actions.run(activity, Action.PrintDateLabel) { failed++ })
        idle()
        assertEquals(1, failed)
        assertEquals("Not printed: The printer's lid is open.", ShadowToast.getTextOfLatestToast())
    }

    @Test fun `a label kept for when the printer is on is not a failure`() = withActivity(installed = true, allowed = true) { activity ->
        FakeLabels.answer = """{"ok":false,"message":"Printer not found. The label is kept and prints by itself when the printer is turned on (or tap Retry on the phone)."}"""
        var failed = 0
        assertTrue(Actions.run(activity, Action.PrintDateLabel) { failed++ })
        idle()
        assertEquals(0, failed)
        assertEquals("Printer off: the label prints once it is on.", ShadowToast.getTextOfLatestToast())
    }

    @Test fun `a label kept for Retry says why and to tap Retry, and is not a failure`() = withActivity(installed = true, allowed = true) { activity ->
        FakeLabels.answer = """{"ok":false,"message":"The printer's lid is open. Close it. The label is kept: tap Retry on the phone (notification or Fridge Labels) once the printer is ready."}"""
        var failed = 0
        assertTrue(Actions.run(activity, Action.PrintDateLabel) { failed++ })
        idle()
        assertEquals(0, failed)
        assertEquals("The printer's lid is open: the label is kept, tap Retry in Fridge Labels.", ShadowToast.getTextOfLatestToast())
    }
}
