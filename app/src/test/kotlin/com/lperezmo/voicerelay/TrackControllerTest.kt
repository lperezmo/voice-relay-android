package com.lperezmo.voicerelay

import android.accessibilityservice.AccessibilityService
import android.app.Application
import android.app.NotificationManager
import android.content.Context
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.view.InputDevice
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityManager
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNotSame
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.junit.runners.model.MultipleFailureException
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.android.controller.ServiceController
import org.robolectric.annotation.Config
import org.robolectric.annotation.LooperMode
import org.robolectric.shadow.api.Shadow
import org.robolectric.shadows.ShadowWindowManagerImpl
import org.robolectric.util.ReflectionHelpers
import java.time.Duration
import java.util.IdentityHashMap

/** Exercises the real controllers and attached views; no device or screenshot capture is used. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class, qualifiers = "mdpi")
@LooperMode(LooperMode.Mode.PAUSED)
class TrackControllerTest {
    private lateinit var serviceController: ServiceController<TrackTestService>
    private lateinit var service: TrackTestService
    private val main get() = shadowOf(Looper.getMainLooper())
    private val windows get() = Shadow.extract<ShadowWindowManagerImpl>(service.getSystemService(Context.WINDOW_SERVICE))
    private val bubble = WindowManager.LayoutParams().apply { x = 120; y = 240; width = 64; height = 64 }
    private val downTimes = IdentityHashMap<View, Long>()

    @Before fun setUp() {
        serviceController = Robolectric.buildService(TrackTestService::class.java).create()
        service = serviceController.get()
        shadowOf(service.getSystemService(NotificationManager::class.java)).setNotificationPolicyAccessGranted(true)
        // The pill's outside-touch reopen guard uses uptime, which starts near zero in a test.
        advance(1000)
    }

    @After fun tearDown() {
        serviceController.destroy()
        main.idle()
    }

    @Test fun `untouched target and volume tracks close after six seconds`() = forEachTrack { track ->
        // Attaching and drawing the first window can advance Robolectric's frame clock.
        advance(track.openedAt + 5999 - SystemClock.uptimeMillis())
        track.assertOpen()
        advance(1)
        track.assertClosed()
        assertEquals(track.name, 0, track.commits())
    }

    @Test fun `a finger cancels the controller deadline even though the view has a different handler`() = forEachTrack { track ->
        assertTrue(track.name, track.view.isAttachedToWindow)
        assertNotNull(track.name, track.view.handler)
        assertNotSame(track.name, track.ownerHandler, track.view.handler)
        assertSame(track.name, track.ownerHandler.looper, track.view.handler.looper)
        advance(5900)
        touch(track.view, MotionEvent.ACTION_DOWN)
        advance(6001)
        track.assertOpen()
        assertEquals(track.name, 0, track.commits())
        assertTrue(track.name, track.feedback.isEmpty())
    }

    @Test fun `Android cancellation quietly restarts a full idle interval`() = forEachTrack { track ->
        touch(track.view, MotionEvent.ACTION_DOWN)
        touch(track.view, MotionEvent.ACTION_MOVE, y = 40f)
        advance(1000)
        touch(track.view, MotionEvent.ACTION_CANCEL, y = 40f)
        assertTrue(track.name, track.feedback.isEmpty())
        assertEquals(track.name, 0, track.commits())
        advance(5999)
        track.assertOpen()
        advance(1)
        track.assertClosed()
    }

    @Test fun `a tap gives guidance without selecting and restarts the idle interval`() = forEachTrack { track ->
        advance(5000)
        touch(track.view, MotionEvent.ACTION_DOWN)
        touch(track.view, MotionEvent.ACTION_UP)
        assertEquals(track.name, listOf("Taps do nothing. Draw a V: dip, slide, rise."), track.feedback)
        assertEquals(track.name, 0, track.commits())
        advance(5999)
        track.assertOpen()
        advance(1)
        track.assertClosed()
    }

    @Test fun `an unfinished V gives cancellation feedback without selecting and restarts idle`() = forEachTrack { track ->
        touch(track.view, MotionEvent.ACTION_DOWN)
        touch(track.view, MotionEvent.ACTION_MOVE, y = 40f)
        advance(5000)
        touch(track.view, MotionEvent.ACTION_UP, y = 40f)
        assertEquals(track.name, listOf("Cancelled, nothing changed"), track.feedback)
        assertEquals(track.name, 0, track.commits())
        advance(5999)
        track.assertOpen()
        advance(1)
        track.assertClosed()
    }

    @Test fun `a slow V still selects once and keeps the seven hundred millisecond close`() = forEachTrack { track ->
        touch(track.view, MotionEvent.ACTION_DOWN)
        touch(track.view, MotionEvent.ACTION_MOVE, y = 40f)
        advance(6001)
        track.assertOpen()
        touch(track.view, MotionEvent.ACTION_MOVE, x = track.pickX, y = 40f)
        touch(track.view, MotionEvent.ACTION_MOVE, x = track.pickX, y = 10f)
        touch(track.view, MotionEvent.ACTION_MOVE, x = track.pickX, y = 5f)
        touch(track.view, MotionEvent.ACTION_UP, x = track.pickX, y = 5f)
        assertEquals(track.name, 1, track.commits())
        advance(699)
        track.assertOpen()
        advance(1)
        track.assertClosed()
    }

    @Test fun `Android cancellation after a committed V does not replace the short close`() = forEachTrack { track ->
        drawV(track)
        assertEquals(track.name, 1, track.commits())
        advance(100)
        touch(track.view, MotionEvent.ACTION_CANCEL, x = track.pickX)
        advance(599)
        track.assertOpen()
        advance(1)
        track.assertClosed()
        assertEquals(track.name, 1, track.commits())
    }

    @Test fun `a new finger also cancels the pending close after a pick`() = forEachTrack { track ->
        drawV(track)
        touch(track.view, MotionEvent.ACTION_UP, x = track.pickX)
        advance(100)
        touch(track.view, MotionEvent.ACTION_DOWN)
        advance(6001)
        track.assertOpen()
        assertEquals(track.name, 1, track.commits())
    }

    @Test fun `a second pointer drops the V until the final finger lifts`() = forEachTrack { track ->
        touch(track.view, MotionEvent.ACTION_DOWN)
        touch(track.view, MotionEvent.ACTION_MOVE, y = 40f)
        touch(track.view, MotionEvent.ACTION_POINTER_DOWN, y = 40f, twoPointers = true)
        touch(track.view, MotionEvent.ACTION_MOVE, x = track.pickX, y = 10f, twoPointers = true)
        advance(6001)
        track.assertOpen()
        touch(track.view, MotionEvent.ACTION_POINTER_UP, x = track.pickX, twoPointers = true)
        touch(track.view, MotionEvent.ACTION_MOVE, x = track.pickX)
        touch(track.view, MotionEvent.ACTION_UP, x = track.pickX)
        assertEquals(track.name, 0, track.commits())
        assertEquals(track.name, listOf("Cancelled, nothing changed"), track.feedback)
        advance(6000)
        track.assertClosed()
    }

    @Test fun `an outside touch closes immediately and guards against reopening on the same tap`() = forEachTrack { track ->
        touch(track.view, MotionEvent.ACTION_OUTSIDE)
        track.assertClosed()
        track.pill.performClick()
        track.assertClosed()
        advance(801)
        track.pill.performClick()
        main.idle()
        track.assertOpen()
        // Neither the old six-second timeout nor the outside event removes the replacement early.
        advance(5999)
        track.assertOpen()
        advance(1)
        track.assertClosed()
        assertEquals(track.name, 0, track.commits())
    }

    @Test fun `a lost touch from a removed track does not reschedule its replacement`() = forEachTrack { track ->
        touch(track.view, MotionEvent.ACTION_DOWN)
        track.hide()
        track.assertClosed()
        track.pill.performClick()
        main.idle()
        track.assertOpen()
        val replacement = window<VTrackView>()
        assertNotSame(track.name, track.view, replacement)
        touch(replacement, MotionEvent.ACTION_DOWN)
        advance(1000)
        touch(track.view, MotionEvent.ACTION_CANCEL)
        advance(6001)
        track.assertOpen()
        // Only the replacement's own cancelled touch may restart its idle countdown.
        touch(replacement, MotionEvent.ACTION_CANCEL)
        advance(5999)
        track.assertOpen()
        advance(1)
        track.assertClosed()
        assertTrue(track.name, track.feedback.isEmpty())
    }

    @Test fun `the screenshot track stays open with touch exploration and keeps every stop action`() {
        val accessibility = service.getSystemService(AccessibilityManager::class.java)
        shadowOf(accessibility).setEnabled(true)
        shadowOf(accessibility).setTouchExplorationEnabled(true)
        for (stop in ScreenshotStop.entries) {
            val picked = mutableListOf<ScreenshotStop>()
            lateinit var controller: ScreenshotPill
            controller = ScreenshotPill(
                service, 64, 48, 8, { bubble }, { 0 }, { ScreenshotStop.entries }, { true },
                onPick = {
                    assertFalse(controller.trackOpen)
                    assertTrue(windows.views.none { view -> view is ScreenshotTrackView })
                    picked += it
                },
                onTrackChanged = {}, onActivity = {}, showFeedback = { _, _ -> },
            )
            try {
                controller.show()
                window<ScreenshotPillView>().performClick()
                main.idle()
                val view = window<ScreenshotTrackView>()
                advance(60_000)
                assertTrue(controller.trackOpen)
                touch(view, MotionEvent.ACTION_DOWN)
                touch(view, MotionEvent.ACTION_CANCEL)
                advance(6000)
                assertTrue(controller.trackOpen)
                val actions = view.createAccessibilityNodeInfo().actionList
                assertTrue(actions.map { it.label?.toString() }.containsAll(ScreenshotStop.entries.map { it.spoken }))
                val action = actions.single { it.label?.toString() == stop.spoken }
                assertTrue(view.performAccessibilityAction(action.id, null))
                main.idle()
                assertEquals(listOf(stop), picked)
                assertFalse(controller.trackOpen)
            } finally {
                controller.hide()
                main.idle()
            }
        }
    }

    private fun advance(ms: Long) = main.idleFor(Duration.ofMillis(ms))

    private fun drawV(track: Track) {
        touch(track.view, MotionEvent.ACTION_DOWN)
        touch(track.view, MotionEvent.ACTION_MOVE, x = track.pickX, y = 40f)
        touch(track.view, MotionEvent.ACTION_MOVE, x = track.pickX, y = 10f)
    }

    /** Pointer IDs and action indices follow an actual two-finger stream. Coordinates are dp. */
    private fun touch(view: View, action: Int, x: Float = 41f, y: Float = 10f, twoPointers: Boolean = false) {
        val now = SystemClock.uptimeMillis()
        if (action == MotionEvent.ACTION_DOWN) downTimes[view] = now
        val downAt = downTimes[view] ?: now
        val count = if (twoPointers) 2 else 1
        val dp = service.resources.displayMetrics.density
        val pointers = Array(count) { i -> MotionEvent.PointerProperties().apply { id = i; toolType = MotionEvent.TOOL_TYPE_FINGER } }
        val coords = Array(count) { i -> MotionEvent.PointerCoords().apply { this.x = (x + i * 20f) * dp; this.y = y * dp; pressure = 1f; size = 1f } }
        val indexed = if (action == MotionEvent.ACTION_POINTER_DOWN || action == MotionEvent.ACTION_POINTER_UP) {
            action or (1 shl MotionEvent.ACTION_POINTER_INDEX_SHIFT)
        } else action
        val event = MotionEvent.obtain(downAt, now, indexed, count, pointers, coords, 0, 0, 1f, 1f, 0, 0, InputDevice.SOURCE_TOUCHSCREEN, 0)
        try {
            assertTrue(view.dispatchTouchEvent(event))
        } finally {
            event.recycle()
            if (action == MotionEvent.ACTION_UP || action == MotionEvent.ACTION_CANCEL) downTimes.remove(view)
        }
    }

    private inline fun <reified T : View> window(): T = windows.views.filterIsInstance<T>().single()

    private fun forEachTrack(check: (Track) -> Unit) {
        val failures = mutableListOf<Throwable>()
        for (create in listOf(::target, ::volume)) {
            val track = create()
            try {
                check(track)
            } catch (failure: Throwable) {
                failures += AssertionError("${track.name} controller: ${failure.message}", failure)
            } finally {
                track.dispose()
                main.idle()
            }
        }
        MultipleFailureException.assertEmpty(failures)
    }

    private fun target(): Track {
        val feedback = mutableListOf<String>()
        val picked = mutableListOf<TargetOption>()
        val options = listOf(TargetOption(null), TargetOption(Computer("Laptop", "laptop", "", 7443, "test-token", "test-fingerprint")))
        val controller = TargetPill(
            service, 64, 48, 8, { bubble }, { 0 }, { options }, { "" }, {},
            onPick = { picked += it }, onActivity = {}, showFeedback = { text, _ -> feedback += text },
        )
        controller.show()
        val pill = window<TargetPillView>()
        pill.performClick()
        val openedAt = SystemClock.uptimeMillis()
        main.idle()
        return Track("target", pill, window<TargetTrackView>(), ReflectionHelpers.getField(controller, "handler"),
            openedAt, { controller.trackOpen }, controller::hideTrack, controller::hide, feedback, { picked.size }, TrackStops.target(2).xDp(1))
    }

    private fun volume(): Track {
        val feedback = mutableListOf<String>()
        val settings = AppSettings(service).apply { volumePillEnabled = true }
        val handler = Handler(Looper.getMainLooper())
        val controller = FloatingPills(
            service, settings, VolumeController(service), TimerController.get(service), handler,
            64, 48, 8, { bubble }, { false }, {},
            showFeedback = { text, _ -> feedback += text }, onTimers = { _, _ -> }, onActivity = {},
        )
        controller.refreshVolume()
        val pill = window<VolumePillView>()
        pill.performClick()
        val openedAt = SystemClock.uptimeMillis()
        main.idle()
        return Track("volume", pill, window<VolumeTrackView>(), handler,
            openedAt, controller::popupsOpen, controller::hideTrack, controller::hide, feedback,
            { feedback.count { it == "Loud applied" } }, TrackStops.VOLUME.xDp(VolumePreset.LOUD.ordinal))
    }

    private data class Track(
        val name: String,
        val pill: View,
        val view: VTrackView,
        val ownerHandler: Handler,
        val openedAt: Long,
        val isOpen: () -> Boolean,
        val hide: () -> Unit,
        val dispose: () -> Unit,
        val feedback: MutableList<String>,
        val commits: () -> Int,
        val pickX: Float,
    ) {
        fun assertOpen() = assertTrue("$name track should be open", isOpen())
        fun assertClosed() = assertFalse("$name track should be closed", isOpen())
    }
}

/** No service behavior is needed; the test uses the real Android context, windows and handlers. */
class TrackTestService : AccessibilityService() {
    override fun onAccessibilityEvent(event: AccessibilityEvent?) = Unit
    override fun onInterrupt() = Unit
}
