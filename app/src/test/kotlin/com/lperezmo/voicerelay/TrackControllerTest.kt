package com.lperezmo.voicerelay

import android.accessibilityservice.AccessibilityService
import android.app.AlarmManager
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
import android.view.accessibility.AccessibilityNodeInfo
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
import org.robolectric.shadows.ShadowSystemClock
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

    // The controller holds the application context (and its AlarmManager) across service instances.
    @Before @After fun forgetTimerController() {
        ReflectionHelpers.setStaticField(TimerController::class.java, "instance", null)
    }

    @Before fun setUp() {
        serviceController = Robolectric.buildService(TrackTestService::class.java).create()
        service = serviceController.get()
        shadowOf(service.getSystemService(NotificationManager::class.java)).setNotificationPolicyAccessGranted(true)
        // Start gestures at a positive uptime, as on a running phone.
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

    @Test fun `a press held past the old guard cannot reopen the popup it dismissed`() = forEachPopup { pill, popup, open ->
        touch(pill, MotionEvent.ACTION_DOWN)
        advance(3)
        touch(popup, MotionEvent.ACTION_OUTSIDE)
        assertFalse(open())
        advance(1200)
        touch(pill, MotionEvent.ACTION_UP)
        main.idle() // Android can post the volume and brightness clicks.
        assertFalse(open())
    }

    @Test fun `a distinct second tap opens the popup immediately after a dismissal`() = forEachPopup { pill, popup, open ->
        // The outside event can also reach the other window first, in the same millisecond.
        touch(popup, MotionEvent.ACTION_OUTSIDE)
        touch(pill, MotionEvent.ACTION_DOWN)
        advance(40)
        touch(pill, MotionEvent.ACTION_UP)
        main.idle()
        assertFalse(open())
        advance(50)
        tap(pill)
        assertTrue(open())
        // Late events from the old window must not dismiss the new popup.
        touch(popup, MotionEvent.ACTION_OUTSIDE)
        assertTrue(open())
    }

    @Test fun `a late outside event cancels an already queued volume or brightness click`() = withFloating { pills ->
        for (pill in listOf(window<VolumePillView>(), window<BrightnessPillView>())) {
            tap(pill)
            val track = window<VTrackView>()
            touch(pill, MotionEvent.ACTION_DOWN)
            touch(pill, MotionEvent.ACTION_UP)
            touch(track, MotionEvent.ACTION_OUTSIDE)
            ShadowSystemClock.advanceBy(Duration.ofMillis(20))
            main.idle()
            assertFalse(pill.javaClass.simpleName, pills.popupsOpen())
            tap(pill)
            assertTrue(pills.popupsOpen())
            pills.hidePopups()
            main.idle()
        }
    }

    @Test fun `a cancelled press cannot suppress a screen reader click`() = forEachPopup { pill, popup, open ->
        touch(pill, MotionEvent.ACTION_DOWN)
        touch(popup, MotionEvent.ACTION_OUTSIDE)
        touch(pill, MotionEvent.ACTION_CANCEL)
        advance(20)
        assertTrue(pill.performAccessibilityAction(AccessibilityNodeInfo.ACTION_CLICK, null))
        main.idle()
        assertTrue(open())
        pill.performClick()
        assertFalse(open())
    }

    @Test fun `an outside touch leaves the replacement its full idle interval`() = forEachTrack { track ->
        touch(track.view, MotionEvent.ACTION_OUTSIDE)
        track.assertClosed()
        track.pill.performClick()
        track.assertClosed()
        advance(50)
        track.pill.performClick()
        // Adding the replacement window can advance Robolectric's clock before the timeout is posted.
        val reopenedAt = SystemClock.uptimeMillis()
        main.idle()
        track.assertOpen()
        // Neither the old six-second timeout nor the outside event removes the replacement early.
        advanceTo(reopenedAt + 5999)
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

    @Test fun `a tap or cancel lifting on a replaced track does not reach the open one`() = forEachTrack { track ->
        // Without a dip the lift is a tap; after one it is a cancelled V.
        for (dipped in listOf(false, true)) {
            val y = if (dipped) 40f else 10f
            touch(track.view, MotionEvent.ACTION_DOWN)
            if (dipped) touch(track.view, MotionEvent.ACTION_MOVE, y = y)
            track.hide()
            track.pill.performClick()
            main.idle()
            val replacement = window<VTrackView>()
            assertNotSame(track.name, track.view, replacement)
            touch(replacement, MotionEvent.ACTION_DOWN)
            touch(track.view, MotionEvent.ACTION_UP, y = y)
            advance(6001)
            track.assertOpen()
            assertTrue(track.name, track.feedback.isEmpty())
            touch(replacement, MotionEvent.ACTION_CANCEL)
            track.hide()
            main.idle()
        }
    }

    @Test fun `raising the target keeps its track above the pill without detaching a V in progress`() = withTarget { target ->
        val pill = window<TargetPillView>()
        val track = window<TargetTrackView>()
        target.controller.raise()
        main.idle()
        assertTrue(windows.views.indexOf(track) > windows.views.indexOf(pill))
        var detached = false
        track.addOnAttachStateChangeListener(object : View.OnAttachStateChangeListener {
            override fun onViewAttachedToWindow(v: View) = Unit
            override fun onViewDetachedFromWindow(v: View) { detached = true }
        })
        touch(track, MotionEvent.ACTION_DOWN)
        target.controller.raise()
        main.idle()
        assertFalse(detached)
        touch(track, MotionEvent.ACTION_CANCEL)
    }

    @Test fun `new target stops wait for the finger and a V still picks from the drawn track`() = withTarget { target ->
        val first = window<TargetTrackView>()
        touch(first, MotionEvent.ACTION_DOWN)
        touch(first, MotionEvent.ACTION_MOVE, y = 40f)
        target.options = target.three
        target.controller.optionsChanged()
        main.idle()
        assertSame(first, window<TargetTrackView>())
        val x = TrackStops.target(2).xDp(1)
        touch(first, MotionEvent.ACTION_MOVE, x = x, y = 40f)
        touch(first, MotionEvent.ACTION_MOVE, x = x, y = 10f)
        val pickedAt = SystemClock.uptimeMillis()
        assertSame(target.laptop, target.picked.single())
        // The pick rebuilt the track with the new stops and keeps the short close.
        main.idle()
        assertNotSame(first, window<TargetTrackView>())
        touch(first, MotionEvent.ACTION_UP, x = x)
        // Attaching and drawing the new window can advance Robolectric's frame clock.
        advanceTo(pickedAt + 699)
        assertTrue(target.controller.trackOpen)
        advance(1)
        assertFalse(target.controller.trackOpen)
    }

    @Test fun `new target stops held back during a gesture apply when it ends without a pick`() = withTarget { target ->
        val first = window<TargetTrackView>()
        touch(first, MotionEvent.ACTION_DOWN)
        touch(first, MotionEvent.ACTION_MOVE, y = 40f)
        target.options = target.three
        target.controller.optionsChanged()
        main.idle()
        assertSame(first, window<TargetTrackView>())
        touch(first, MotionEvent.ACTION_UP, y = 40f)
        val liftedAt = SystemClock.uptimeMillis()
        main.idle()
        val replacement = window<TargetTrackView>()
        assertNotSame(first, replacement)
        assertTrue(target.picked.isEmpty())
        assertEquals(listOf("Cancelled, nothing changed"), target.feedback)
        advanceTo(liftedAt + 5999)
        assertTrue(target.controller.trackOpen)
        advance(1)
        assertFalse(target.controller.trackOpen)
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

    @Test fun `timer holds and drags are still ignored and dismissal cancels a pending Own card`() = withFloating { pills ->
        val pill = window<TimerPillView>()
        touch(pill, MotionEvent.ACTION_DOWN)
        advance(1200)
        touch(pill, MotionEvent.ACTION_UP)
        assertFalse(pills.popupsOpen())
        touch(pill, MotionEvent.ACTION_DOWN)
        touch(pill, MotionEvent.ACTION_MOVE, y = 36f)
        touch(pill, MotionEvent.ACTION_UP)
        assertFalse(pills.popupsOpen())

        tap(pill)
        val panel = window<TimerPanel>()
        panel.track.onOwn!!.invoke()
        touch(pill, MotionEvent.ACTION_DOWN)
        touch(panel, MotionEvent.ACTION_OUTSIDE)
        advance(20)
        touch(pill, MotionEvent.ACTION_UP)
        advance(400)
        assertFalse(pills.popupsOpen())
        assertTrue(TimerController.get(service).timers().isEmpty())
    }

    @Test fun `dismissing either timer editor allows a new tap and leaves the live alarm alone`() = withFloating { pills ->
        val timers = TimerController.get(service)
        val timer = timers.start(300, "Tea")
        val alarms = shadowOf(service.applicationContext.getSystemService(AlarmManager::class.java))
        val pill = window<TimerPillView>()
        fun dismiss(card: View) {
            touch(pill, MotionEvent.ACTION_DOWN)
            touch(card, MotionEvent.ACTION_OUTSIDE)
            assertFalse(card.javaClass.simpleName, pills.popupsOpen())
            advance(30)
            touch(pill, MotionEvent.ACTION_UP)
            assertFalse(pills.popupsOpen())
            advance(30)
            tap(pill)
            assertTrue(pill.active)
            window<TimerPanel>()
        }
        try {
            val alarm = alarms.scheduledAlarms.single()
            tap(pill)
            window<TimerPanel>().track.onOwn!!.invoke()
            advance(400)
            dismiss(window<TimerOwnCard>())
            window<TimerPanel>().list.onRename!!.invoke(timer.id)
            main.idle()
            dismiss(window<TimerRenameCard>())
            assertEquals(listOf(timer), timers.timers())
            assertSame(alarm, alarms.scheduledAlarms.single())
        } finally {
            timers.stop(timer.id)
        }
    }

    private fun tap(view: View) {
        touch(view, MotionEvent.ACTION_DOWN)
        advance(20)
        touch(view, MotionEvent.ACTION_UP)
        main.idle()
    }

    private fun forEachPopup(check: (pill: View, popup: View, open: () -> Boolean) -> Unit) {
        val failures = mutableListOf<Throwable>()
        fun exercise(pill: View, popup: View, open: () -> Boolean) {
            try {
                check(pill, popup, open)
            } catch (failure: AssertionError) {
                failures += AssertionError(pill.javaClass.simpleName, failure)
            }
        }
        withTarget { target ->
            exercise(window<TargetPillView>(), window<TargetTrackView>()) { target.controller.trackOpen }
            assertTrue(target.picked.isEmpty())
        }
        withFloating { pills ->
            for (pill in listOf(window<VolumePillView>(), window<BrightnessPillView>(), window<TimerPillView>())) {
                tap(pill)
                val popup = when (pill) {
                    is VolumePillView -> window<VolumeTrackView>()
                    is BrightnessPillView -> window<BrightnessTrackView>()
                    else -> window<TimerPanel>()
                }
                exercise(pill, popup, pills::popupsOpen)
                pills.hidePopups()
                main.idle()
            }
        }
        MultipleFailureException.assertEmpty(failures)
    }

    private fun withFloating(check: (FloatingPills) -> Unit) {
        val settings = AppSettings(service).apply {
            volumePillEnabled = true
            brightnessPillEnabled = true
            timerPillEnabled = true
        }
        val pills = FloatingPills(
            service, settings, VolumeController(service), TimerController.get(service), Handler(Looper.getMainLooper()),
            64, 48, 8, { bubble }, { false }, {},
            showFeedback = { _, _ -> }, onTimers = { _, _ -> }, onActivity = {},
        )
        try {
            pills.refreshVolume()
            pills.refreshTimer()
            main.idle()
            check(pills)
        } finally {
            pills.hide()
            pills.stop()
            main.idle()
        }
    }

    private fun advance(ms: Long) = main.idleFor(Duration.ofMillis(ms))

    private fun advanceTo(uptime: Long) {
        val left = uptime - SystemClock.uptimeMillis()
        assertTrue("already ${-left} ms past the moment to check", left >= 0)
        advance(left)
    }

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

    @Test fun `new target stops held back apply quietly when Android takes the touch away`() = withTarget { target ->
        val first = window<TargetTrackView>()
        touch(first, MotionEvent.ACTION_DOWN)
        touch(first, MotionEvent.ACTION_MOVE, y = 40f)
        target.options = target.three
        target.controller.optionsChanged()
        touch(first, MotionEvent.ACTION_CANCEL, y = 40f)
        val lostAt = SystemClock.uptimeMillis()
        main.idle()
        assertNotSame(first, window<TargetTrackView>())
        assertTrue(target.feedback.isEmpty())
        advanceTo(lostAt + 5999)
        assertTrue(target.controller.trackOpen)
        advance(1)
        assertFalse(target.controller.trackOpen)
    }

    @Test fun `a rebuild after a pick keeps the short close`() = withTarget { target ->
        val first = window<TargetTrackView>()
        val x = TrackStops.target(2).xDp(1)
        touch(first, MotionEvent.ACTION_DOWN)
        touch(first, MotionEvent.ACTION_MOVE, x = x, y = 40f)
        touch(first, MotionEvent.ACTION_MOVE, x = x, y = 10f)
        val pickedAt = SystemClock.uptimeMillis()
        assertSame(target.laptop, target.picked.single())
        touch(first, MotionEvent.ACTION_UP, x = x)
        advance(100)
        // A reachability answer arrives after the pick, as a probe started by the touch can.
        target.options = target.three
        target.controller.optionsChanged()
        main.idle()
        advanceTo(pickedAt + 699)
        assertTrue(target.controller.trackOpen)
        advance(1)
        assertFalse(target.controller.trackOpen)
    }

    private class TargetHarness(val controller: TargetPill, val laptop: TargetOption, val three: List<TargetOption>) {
        var options: List<TargetOption> = emptyList()
        val picked = mutableListOf<TargetOption>()
        val feedback = mutableListOf<String>()
    }

    private fun withSilentPicked(check: (Track, android.media.AudioManager) -> Unit) {
        val track = volume()
        try {
            VolumeController(service).apply(VolumePreset.DND)
            drawV(track.copy(pickX = TrackStops.VOLUME.xDp(VolumePreset.SILENT.ordinal)))
            check(track, service.getSystemService(android.media.AudioManager::class.java))
        } finally {
            track.dispose()
        }
    }

    @Test fun `silent picked over DND puts the ringer right again and does not dim`() = withSilentPicked { track, audio ->
        // Dimming, or trying to, would add a note to this text.
        assertTrue(track.feedback.toString(), "Silent applied" in track.feedback)
        assertFalse(VolumeController(service).dndOn)
        // Android puts the old ringer back late, as it finishes ending DND.
        audio.ringerMode = android.media.AudioManager.RINGER_MODE_VIBRATE
        advance(600)
        assertEquals(PillState.SILENT, VolumeController(service).current())
    }

    @Test fun `a second silent pick still gets the ringer put right`() = withSilentPicked { track, audio ->
        advance(200)
        drawV(track.copy(pickX = TrackStops.VOLUME.xDp(VolumePreset.SILENT.ordinal)))
        audio.ringerMode = android.media.AudioManager.RINGER_MODE_VIBRATE
        advance(600)
        assertEquals(PillState.SILENT, VolumeController(service).current())
    }

    @Test fun `a media change or DND right after silent is kept`() = withSilentPicked { track, audio ->
        audio.setStreamVolume(android.media.AudioManager.STREAM_MUSIC, 4, 0)
        service.getSystemService(NotificationManager::class.java)
            .setInterruptionFilter(NotificationManager.INTERRUPTION_FILTER_PRIORITY)
        advance(600)
        assertEquals(4, audio.getStreamVolume(android.media.AudioManager.STREAM_MUSIC))
        assertTrue(VolumeController(service).dndOn)
        assertTrue(track.feedback.toString(), track.feedback.last().contains("Do Not Disturb is on too"))
    }

    @Test @Config(shadows = [VolumeControllerTest.StockAudioManager::class])
    fun `a media change right after silent is kept when silent then has to become mute`() {
        VolumeControllerTest.StockAudioManager.silentTurnsDndOn = false
        VolumeControllerTest.StockAudioManager.othersDnd = false
        VolumeControllerTest.StockAudioManager.refusesMedia = false
        try {
            withSilentPicked { track, audio ->
                audio.setStreamVolume(android.media.AudioManager.STREAM_MUSIC, 4, 0)
                VolumeControllerTest.StockAudioManager.silentTurnsDndOn = true
                advance(600)
                assertEquals(4, audio.getStreamVolume(android.media.AudioManager.STREAM_MUSIC))
                assertEquals(android.media.AudioManager.RINGER_MODE_VIBRATE, audio.ringerMode)
                assertFalse(VolumeController(service).dndOn)
                assertTrue(track.feedback.toString(), track.feedback.last().contains("media stays"))
            }
        } finally {
            VolumeControllerTest.StockAudioManager.silentTurnsDndOn = false
        }
    }

    @Test fun `a pick right after silent is not undone by it`() = withSilentPicked { track, _ ->
        advance(200)
        drawV(track)
        advance(1000)
        assertEquals(PillState.LOUD, VolumeController(service).current())
    }

    @Test fun `stopping the pills drops the check after silent`() = withSilentPicked { track, audio ->
        track.stop()
        audio.ringerMode = android.media.AudioManager.RINGER_MODE_VIBRATE
        advance(1000)
        assertEquals(android.media.AudioManager.RINGER_MODE_VIBRATE, audio.ringerMode)
    }

    @Test fun `a pick that fails lights the stop the phone is really on`() {
        val track = volume()
        try {
            VolumeController(service).apply(VolumePreset.MUTE)
            shadowOf(service.getSystemService(NotificationManager::class.java)).setNotificationPolicyAccessGranted(false)
            drawV(track)
            assertEquals(VolumePreset.MUTE.ordinal, track.view.current)
        } finally {
            track.dispose()
        }
    }

    /** A target controller whose pick rebuilds the track, as the service's does. */
    private fun withTarget(check: (TargetHarness) -> Unit) {
        val phone = TargetOption(null)
        val laptop = TargetOption(Computer("Laptop", "laptop", "", 7443, "test-token", "test-fingerprint"))
        val desk = TargetOption(Computer("Desk", "desk", "", 7443, "desk-token", "desk-fingerprint"))
        lateinit var harness: TargetHarness
        val controller = TargetPill(
            service, 64, 48, 8, { bubble }, { 0 }, { harness.options }, { "" }, {},
            onPick = {
                harness.picked += it
                harness.controller.optionsChanged()
            },
            onActivity = {}, showFeedback = { text, _ -> harness.feedback += text },
        )
        harness = TargetHarness(controller, laptop, listOf(phone, laptop, desk))
        harness.options = listOf(phone, laptop)
        try {
            controller.show()
            window<TargetPillView>().performClick()
            main.idle()
            check(harness)
        } finally {
            controller.hide()
            main.idle()
        }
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
            { feedback.count { it == "Loud applied" } }, TrackStops.VOLUME.xDp(VolumePreset.LOUD.ordinal), controller::stop)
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
        val stop: () -> Unit = {},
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
