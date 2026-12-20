package com.lperezmo.voicerelay

import android.app.AlarmManager
import android.app.Application
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.os.Looper
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.Implementation
import org.robolectric.annotation.Implements
import org.robolectric.annotation.LooperMode
import org.robolectric.shadows.ShadowAlarmManager
import org.robolectric.util.ReflectionHelpers

/** Inspect the stored value directly. Calling history() first would mask a missing cleanup. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class)
@LooperMode(LooperMode.Mode.PAUSED)
class TimerHistoryPersistenceTest {
    private val app get() = RuntimeEnvironment.getApplication()
    private val prefs get() = app.getSharedPreferences("timers", Context.MODE_PRIVATE)
    private val alarms get() = app.getSystemService(AlarmManager::class.java)
    private val scheduled get() = shadowOf(alarms).scheduledAlarms
    private val controller get() = TimerController.get(app)
    private val now = System.currentTimeMillis()
    private val old = PastTimer(1, "Old", now - TimerHistory.KEEP_MS, now + 60_000, 60_000)
    private val recent = PastTimer(2, "Tea", now - 60_000, now, 60_000)

    @Before @After fun forgetController() {
        ReflectionHelpers.setStaticField(TimerController::class.java, "instance", null)
    }

    private fun seed(vararg entries: PastTimer) {
        AppSettings(app).keepTimerHistory = true
        prefs.edit().putString("history", TimerHistory.toJson(entries.toList())).apply()
    }

    @Suppress("DEPRECATION") // Robolectric exposes an alarm's PendingIntent as a field only.
    private fun ShadowAlarmManager.ScheduledAlarm.pending() = checkNotNull(operation)

    private fun ShadowAlarmManager.ScheduledAlarm.intent(): Intent = shadowOf(pending()).savedIntent

    private fun cleanup() = scheduled.single { it.intent().action == TimerController.ACTION_PRUNE_HISTORY }

    private fun fireCleanup() {
        shadowOf(alarms).fireAlarm(cleanup())
        shadowOf(Looper.getMainLooper()).idle()
    }

    @Test fun `startup rewrites mixed history without touching a still running timer`() {
        seed(recent, old)
        val book = Timers(listOf(TimerEntry(old.id, old.label, old.endsAt)), nextId = 3).toJson()
        prefs.edit().putString("book", book).apply()

        TimerController.restoreHistory(app)

        assertEquals(TimerHistory.toJson(listOf(recent)), prefs.getString("history", null))
        assertEquals(book, prefs.getString("book", null))
        assertEquals(1, scheduled.size)
        assertEquals(AlarmManager.RTC, cleanup().getType())
        assertFalse(cleanup().isAllowWhileIdle)
        assertTrue(cleanup().windowLengthMs != 0L)
        assertEquals(recent.setAt + TimerHistory.KEEP_MS, cleanup().triggerAtMs)
    }

    @Test fun `entirely expired and unreadable histories are removed even with an empty cache`() {
        seed(old)
        TimerController.restoreHistory(app)
        assertFalse(prefs.contains("history"))
        forgetController()
        prefs.edit().putString("history", "bad json").apply()
        TimerController.restoreHistory(app)
        assertFalse(prefs.contains("history"))
        assertTrue(scheduled.isEmpty())
    }

    @Test fun `default off discards leftovers and enabling later does not import live timers`() {
        prefs.edit().putString("history", TimerHistory.toJson(listOf(recent))).apply()
        TimerController.restoreHistory(app)
        assertFalse(prefs.contains("history"))
        val live = controller.start(300)
        controller.turnOnHistory()
        controller.rename(live.id, "Tea")
        controller.stop(live.id)
        assertFalse(prefs.contains("history"))
        assertTrue(scheduled.isEmpty())
    }

    @Test fun `wrong preference types cannot grant consent or prevent cleanup on startup`() {
        seed(recent)
        app.getSharedPreferences("voicerelay", Context.MODE_PRIVATE).edit().putString("keep_timer_history", "true").apply()
        prefs.edit().putInt("book", 42).apply()
        TimerController.restoreHistory(app)
        assertFalse(AppSettings(app).keepTimerHistory)
        assertFalse(prefs.contains("history"))
        assertEquals(42, prefs.getInt("book", 0))
        assertTrue(scheduled.isEmpty())
    }

    @Test fun `late cleanup prunes in storage and schedules only the next expiry`() {
        val second = recent.copy(id = 3, setAt = now - 30_000)
        val third = recent.copy(id = 4, setAt = now)
        seed(third, second, recent)
        TimerController.restoreHistory(app)
        // Robolectric advances uptime only. Age the saved and cached starts together,
        // then deliver the actual PendingIntent to the manifest receiver.
        fun deliverWithExpired(vararg expired: PastTimer) {
            val aged = controller.history().map { if (it in expired) it.copy(setAt = it.setAt - TimerHistory.KEEP_MS) else it }
            ReflectionHelpers.setField(controller, "past", aged)
            prefs.edit().putString("history", TimerHistory.toJson(aged)).apply()
            fireCleanup()
        }
        deliverWithExpired(recent, second)
        assertEquals(TimerHistory.toJson(listOf(third)), prefs.getString("history", null))
        assertEquals(third.setAt + TimerHistory.KEEP_MS, cleanup().triggerAtMs)
        deliverWithExpired(third)
        assertFalse(prefs.contains("history"))
        assertTrue(scheduled.isEmpty())
    }

    @Test fun `resume and an early cleanup broadcast each replace a lost alarm`() {
        seed(recent)
        TimerController.restoreHistory(app)
        alarms.cancel(cleanup().pending())
        controller.resume()
        fireCleanup()
        assertEquals(recent.setAt + TimerHistory.KEEP_MS, cleanup().triggerAtMs)
        assertEquals(TimerHistory.toJson(listOf(recent)), prefs.getString("history", null))
    }

    @Test fun `delivery only cleans history even when a timer is due to ring`() {
        seed(recent)
        val book = Timers(listOf(TimerEntry(recent.id, recent.label, now - 1)), nextId = 3).toJson()
        prefs.edit().putString("book", book).apply()
        TimerController.restoreHistory(app)
        fireCleanup()
        assertEquals(book, prefs.getString("book", null))
        assertFalse(controller.timers().single().rung)
    }

    /** Simulate an Android alarm quota of one slot shared by cleanup and live timers. */
    @Implements(AlarmManager::class)
    class OneSlotAlarms : ShadowAlarmManager() {
        @Implementation
        override fun set(type: Int, triggerAtMs: Long, operation: PendingIntent) {
            check(scheduledAlarms.isEmpty())
            super.set(type, triggerAtMs, operation)
        }

        @Implementation
        override fun setAndAllowWhileIdle(type: Int, triggerAtMs: Long, operation: PendingIntent) {
            check(scheduledAlarms.isEmpty())
            super.setAndAllowWhileIdle(type, triggerAtMs, operation)
        }
    }

    @Test @Config(shadows = [OneSlotAlarms::class])
    fun `live timer takes the last slot and stopping it retries cleanup at the same deadline`() {
        seed(recent)
        TimerController.restoreHistory(app)
        val expiry = cleanup().triggerAtMs
        controller.pruneHistory() // A refused replacement leaves the previous alarm in place.
        val live = controller.start(300)
        assertEquals(TimerController.ACTION_FIRE, scheduled.single().intent().action)
        controller.stop(live.id)
        assertEquals(expiry, cleanup().triggerAtMs)
    }

    @Test fun `deletion clear and opt out affect only history even with a stale broadcast`() {
        seed(recent)
        val live = controller.start(300)
        val book = prefs.getString("book", null)
        val fire = scheduled.single { it.intent().action == TimerController.ACTION_FIRE }
        val stale = cleanup().intent()
        controller.deleteFromHistory(recent.id)
        assertEquals(live.endsAt - live.totalMs + TimerHistory.KEEP_MS, cleanup().triggerAtMs)
        controller.clearHistory()
        assertFalse(prefs.contains("history"))
        assertTrue(AppSettings(app).keepTimerHistory)
        assertEquals(listOf(fire), scheduled)
        assertEquals(book, prefs.getString("book", null))
        controller.rename(live.id, "Renamed")
        assertFalse(prefs.contains("history"))

        val another = controller.start(120)
        controller.turnOffHistory()
        TimerReceiver().onReceive(app, stale)
        controller.addMinute(another.id)
        controller.stop(another.id)
        assertFalse(AppSettings(app).keepTimerHistory)
        assertFalse(prefs.contains("history"))
        assertEquals(listOf(fire), scheduled)
        assertEquals(listOf(live.copy(label = "Renamed")), controller.timers())
    }
}
