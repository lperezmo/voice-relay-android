package com.lperezmo.voicerelay

import android.annotation.SuppressLint
import android.app.AlarmManager
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.media.AudioAttributes
import android.media.Ringtone
import android.media.RingtoneManager
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.util.Log
import java.util.concurrent.CopyOnWriteArraySet

/**
 * The timers Voice Relay runs itself, from the timer pill and from "hey timer".
 * It owns them (not the clock app) so it can list, extend and stop them. The
 * rules are [Timers]; this saves the list, sets one alarm per timer, and when
 * one ends rings on the alarm stream through a notification with a Stop action.
 * One instance for the whole app ([get]), so the pill, the alarm and the
 * notification all see the same list; it survives the pills being hidden and
 * the service restarting because everything is read back from storage.
 */
class TimerController private constructor(private val context: Context) {

    private val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
    private val alarms = context.getSystemService(AlarmManager::class.java)
    private val notifications = context.getSystemService(NotificationManager::class.java)
    private val main = Handler(Looper.getMainLooper())
    private var book = Timers.fromJson(prefs.all[KEY_BOOK] as? String)
    private val settings = AppSettings(context)
    /** The timer history ([TimerHistory]); only added to while it is turned on. */
    private var past = emptyList<PastTimer>()
    /** checkDue needs the deadline even when Android refused the alarm. */
    private var historyExpiry: Long? = null
    private var cleanupArmed = false
    private val listeners = CopyOnWriteArraySet<() -> Unit>()
    /** Only used when notifications are off, so a finished timer is still heard. */
    private var ringtone: Ringtone? = null
    private val stopRingtone = Runnable {
        ringtone?.stop()
        ringtone = null
    }
    /** The ringtone ran its minute: what it rang for is no longer heard. */
    private val ringtoneDone: Runnable = object : Runnable {
        override fun run() {
            // Only the timers it has played a full minute for: one that rang just now keeps it going.
            val left = synchronized(this@TimerController) {
                val now = now()
                val done = ringtoneFor.filter { (rangAt[it] ?: 0L) <= now - RINGTONE_MS + RINGTONE_SLACK_MS }
                silenced += done
                ringtoneFor -= done.toSet()
                ringtoneFor.maxOfOrNull { (rangAt[it] ?: now) + RINGTONE_MS - now }
            }
            if (left == null) stopRingtone.run() else main.postDelayed(this, left.coerceAtLeast(RINGTONE_SLACK_MS))
            changed()
        }
    }
    /** With notifications off, the done timers the fallback ringtone plays for. */
    private val ringtoneFor = mutableSetOf<Int>()
    /**
     * When each done timer started ringing, kept from the moment it rings (its notification may
     * take a moment to show as active). After a restart, the notification itself says.
     */
    private val rangAt = mutableMapOf<Int, Long>()
    /** Done timers that no longer sound: their notification was swiped away, or the ringtone ran out. */
    private val silenced = mutableSetOf<Int>()
    /** "Power button stops the ring" ([TimerPowerButton]). */
    private val powerButton = TimerPowerButton(context, this)

    init {
        if (prefs.contains(KEY_HISTORY)) {
            // Compare against storage so even a wholly expired, unreadable or disabled
            // history is removed when the in-memory list starts out empty.
            val saved = prefs.all[KEY_HISTORY] as? String
            if (settings.keepTimerHistory) past = TimerHistory.fromJson(saved, now())
            if (past.isEmpty() || TimerHistory.toJson(past) != saved) writeHistory()
            historyExpiry = TimerHistory.nextExpiry(past)
            scheduleHistoryCleanup(historyExpiry)
        }
        // A timer may already be ringing when the app starts again.
        main.post { powerButton.refresh() }
    }

    /** False when Android has not allowed exact alarms: a timer may then ring late while the phone sleeps. */
    val exactAlarms: Boolean get() = alarms.canScheduleExactAlarms()

    /**
     * False when notifications are off for the app, or the Timers kind is turned off or
     * silenced: a finished timer then has no ringing Stop notification.
     */
    val canNotify: Boolean
        get() {
            if (!notifications.areNotificationsEnabled()) return false
            val channel = notifications.getNotificationChannel(CHANNEL) ?: return true
            return channel.importance >= NotificationManager.IMPORTANCE_DEFAULT && channel.sound != null
        }

    private fun now() = System.currentTimeMillis()

    /** Every timer, soonest first. Done ones stay until they are stopped. */
    @Synchronized fun timers(): List<TimerEntry> = book.sorted()

    /** [listener] runs on the main thread after every change. */
    fun addListener(listener: () -> Unit) { listeners += listener }
    fun removeListener(listener: () -> Unit) { listeners -= listener }

    /** Starts a timer [seconds] long. Without a [label] it is "Timer 1", "Timer 2"... */
    @Synchronized fun start(seconds: Long, label: String? = null): TimerEntry {
        val (next, entry) = book.start(now(), seconds, label)
        save(next)
        schedule(entry)
        keep { TimerHistory.started(it, entry, entry.endsAt - entry.totalMs) }
        Log.i(TAG, "Timer: started #${entry.id}, ${(entry.endsAt - now()) / 1000} s, exact alarm ${exactAlarms}")
        return entry
    }

    /** A minute more. A timer that already rang starts again, one minute from now. */
    @Synchronized fun addMinute(id: Int): TimerEntry? {
        book.find(id) ?: return null
        save(book.extend(id, now()))
        val entry = book.find(id) ?: return null
        keep { TimerHistory.changed(it, entry, now()) }
        notifications.cancel(NOTIFICATION_TAG, id)
        quietIfNothingRings(id)
        schedule(entry)
        return entry
    }

    /** Stops a running timer or dismisses a done one. Returns it, or null if it was already gone. */
    @Synchronized fun stop(id: Int): TimerEntry? {
        val entry = book.find(id) ?: return null
        silenced -= id
        save(book.remove(id))
        alarms.cancel(alarmIntent(id))
        keep { TimerHistory.closed(it, id, now()) }
        notifications.cancel(NOTIFICATION_TAG, id)
        quietIfNothingRings(id)
        Log.i(TAG, "Timer: stopped #$id")
        return entry
    }

    /**
     * Gives a timer a new name (see [Timers.rename]). Returns it renamed, or null when the
     * name was blank, unchanged or the timer is gone. A timer whose "is done" notification is
     * still up gets it posted again so its title shows the new name.
     */
    @Synchronized fun rename(id: Int, label: String): TimerEntry? {
        val old = book.find(id) ?: return null
        val next = book.rename(id, label)
        val entry = next.find(id) ?: return null
        if (entry.label == old.label) return null
        save(next)
        keep { TimerHistory.changed(it, entry, now()) }
        // Only the title changes: a sound still playing goes on, and one already quieted
        // (the shade pulled down, say) does not start again.
        shownFor(id)?.let { shownAt -> ring(entry, shownAt, update = true) }
        Log.i(TAG, "Timer: renamed #$id")
        return entry
    }

    /** The timers set in the last week, newest first. Empty while the history is off. */
    @Synchronized fun history(): List<PastTimer> {
        keep { it }
        return past
    }

    @Synchronized fun deleteFromHistory(id: Int) = keep { TimerHistory.remove(it, id) }

    @Synchronized fun clearHistory() = keep { emptyList() }

    /** Serialize consent with start so a timer already being started stays out. */
    @Synchronized fun turnOnHistory() {
        settings.keepTimerHistory = true
    }

    /** Turns the history off and deletes it, as one step, so a timer stopped meanwhile is not written back. */
    @Synchronized fun turnOffHistory() {
        settings.keepTimerHistory = false
        clearHistory()
    }

    /** Also re-arm an unchanged list after a restart or an early/stale broadcast. */
    @Synchronized internal fun pruneHistory() = keep(rearm = true) { it }

    /** Every change, including deletion, goes through the same age and opt-in check under the lock. */
    private fun keep(rearm: Boolean = false, change: (List<PastTimer>) -> List<PastTimer>) {
        val next = if (settings.keepTimerHistory) TimerHistory.prune(change(past), now()) else emptyList()
        if (next != past) {
            past = next
            writeHistory()
        }
        val expiry = TimerHistory.nextExpiry(past)
        if (expiry != historyExpiry || (expiry != null && (rearm || !cleanupArmed))) {
            historyExpiry = expiry
            scheduleHistoryCleanup(expiry)
        }
    }

    private fun writeHistory() {
        val editor = prefs.edit()
        if (past.isEmpty()) editor.remove(KEY_HISTORY) else editor.putString(KEY_HISTORY, TimerHistory.toJson(past))
        editor.apply()
    }

    /** One inexact, non-waking alarm. Its action is separate from every live timer's alarm. */
    private fun scheduleHistoryCleanup(at: Long?) {
        cleanupArmed = false
        try {
            val pending = receiverIntent(ACTION_PRUNE_HISTORY, 0)
            if (at == null) alarms.cancel(pending) else alarms.set(AlarmManager.RTC, at, pending)
            cleanupArmed = at != null
        } catch (_: RuntimeException) {
            // The next history access or resume retries, even if the deadline is unchanged.
            Log.w(TAG, "Timer history cleanup could not be scheduled")
        }
    }

    /**
     * When timer [id]'s ring started, or null when it is not sounding: its "is done" notification
     * is up (it goes away when stopped, swiped or timed out), or the fallback ringtone plays
     * for it. Counted from the ring, not from the timer's end, so a late ring counts too.
     */
    @Synchronized fun ringsSince(id: Int): Long? {
        if (id in silenced) return null
        val at = rangAt[id]
        if (id in ringtoneFor) return at
        // Just rung: its notification may not show as active yet. Long done ringing: no need to ask.
        // Otherwise it must still be up (turning off the app's notifications removes it without
        // telling us). Opening the shade quiets the sound but leaves it up: it still counts then,
        // until it is swiped away or times out, so voice and the power button can still stop it.
        if (at != null && now() - at < JUST_RUNG_MS) return at
        if (at != null && now() - at >= RING_MS) return at
        return shownFor(id)
    }

    /** The timers whose alarm sounds now, each with when its ring started ([TimerText.ringing]). */
    @Synchronized fun ringing(): List<Pair<TimerEntry, Long>> {
        val now = now()
        return book.sorted().mapNotNull { t ->
            if (!t.done(now)) return@mapNotNull null
            ringsSince(t.id)?.takeIf { now - it < RING_MS }?.let { t to it }
        }
    }

    /** A done timer's notification was swiped away: it stays in the list but no longer sounds. */
    @Synchronized fun silence(id: Int) {
        if (book.find(id) == null || !silenced.add(id)) return
        quietIfNothingRings(id)
        changed()
    }

    /** "Power button stops the ring" was turned on or off. */
    fun refreshPowerButton() {
        main.post { powerButton.refresh() }
    }

    /** When this timer's "is done" notification went up, or null when it is not up (stopped, swiped, timed out). */
    private fun shownFor(id: Int): Long? = try {
        notifications.activeNotifications.firstOrNull { it.tag == NOTIFICATION_TAG && it.id == id }
            ?.let { it.notification.extras.getLong(EXTRA_SHOWN_AT, it.postTime) }
    } catch (_: Exception) {
        null
    }

    /** Rings every timer whose end has come. Safe to call at any time; each timer rings once. */
    @Synchronized fun checkDue() {
        val now = now()
        if (historyExpiry?.let { it <= now } == true) pruneHistory()
        val due = book.due(now)
        if (due.isEmpty()) return
        save(book.markRung(due.map { it.id }))
        for (entry in due) ring(entry)
    }

    /** Sets the alarms again after a restart or a reboot, and rings what ended meanwhile. */
    @Synchronized fun resume() {
        val now = now()
        for (entry in book.list) if (!entry.done(now)) schedule(entry)
        pruneHistory()
        checkDue()
    }

    private fun save(next: Timers) {
        book = next
        prefs.edit().putString(KEY_BOOK, next.toJson()).apply()
        changed()
    }

    /** The list or what rings changed: redraw and recheck the power button, on the main thread. */
    private fun changed() {
        main.post {
            for (listener in listeners) listener()
            powerButton.refresh()
        }
    }

    private fun schedule(entry: TimerEntry) {
        val pending = alarmIntent(entry.id)
        try {
            setLiveAlarm(entry, pending)
        } catch (e: IllegalStateException) {
            // At Android's per-app alarm limit, yield the cleanup slot and retry once.
            // Even a refused replacement can leave the previous alarm in place.
            if (historyExpiry == null) throw e
            scheduleHistoryCleanup(null)
            setLiveAlarm(entry, pending)
        }
    }

    private fun setLiveAlarm(entry: TimerEntry, pending: PendingIntent) {
        try {
            if (alarms.canScheduleExactAlarms()) {
                alarms.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, entry.endsAt, pending)
                return
            }
        } catch (_: SecurityException) {
            // The permission was taken away between the check and the call: fall through.
        }
        alarms.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, entry.endsAt, pending)
    }

    private fun alarmIntent(id: Int) = receiverIntent(ACTION_FIRE, id)

    private fun receiverIntent(action: String, id: Int): PendingIntent = PendingIntent.getBroadcast(
        context, id,
        Intent(context, TimerReceiver::class.java).setAction(action).putExtra(EXTRA_ID, id),
        PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
    )

    @SuppressLint("MissingPermission") // checked with canNotify: without it the ringtone plays instead
    /**
     * [shownAt] is when it first rang, so posting it again after a rename keeps the same timeout.
     * [update] posts it again without alerting: no new sound, vibration or heads-up.
     */
    private fun ring(entry: TimerEntry, shownAt: Long = now(), update: Boolean = false) {
        Log.i(TAG, "Timer: #${entry.id} is done, notification ${canNotify}${if (update) ", updated" else ""}")
        if (!update) {
            // Rings again after a minute more: it sounds again.
            silenced -= entry.id
            rangAt[entry.id] = shownAt
            main.post { powerButton.refresh() }
        }
        if (!canNotify) {
            if (!update) ringWithRingtone(entry.id)
            return
        }
        ensureChannel()
        // Swiping the notification away, or its ten minutes running out, only silences it:
        // the timer stays in the list as done, and the pill stays gold, until it is dismissed.
        val stop = receiverIntent(ACTION_STOP, entry.id)
        val notification = Notification.Builder(context, CHANNEL)
            .setSmallIcon(R.drawable.ic_voice_mark)
            .setContentTitle("${entry.label} is done")
            .setContentText("Tap Stop to silence it.")
            .setCategory(Notification.CATEGORY_ALARM)
            .setVisibility(Notification.VISIBILITY_PUBLIC)
            .addAction(Notification.Action.Builder(null, "Stop", stop).build())
            .setDeleteIntent(receiverIntent(ACTION_SILENCED, entry.id))
            .setTimeoutAfter((shownAt + RING_MS - now()).coerceIn(1, RING_MS))
            .addExtras(Bundle().apply { putLong(EXTRA_SHOWN_AT, shownAt) })
            .setOnlyAlertOnce(update)
            .build()
        // Keeps the sound going until it is stopped, like an alarm.
        notification.flags = notification.flags or Notification.FLAG_INSISTENT
        try {
            notifications.notify(NOTIFICATION_TAG, entry.id, notification)
        } catch (_: SecurityException) {
            if (!update) ringWithRingtone(entry.id)
        }
    }

    private fun ensureChannel() {
        if (notifications.getNotificationChannel(CHANNEL) != null) return
        notifications.createNotificationChannel(
            NotificationChannel(CHANNEL, "Timers", NotificationManager.IMPORTANCE_HIGH).apply {
                description = "Rings when a timer ends, with a button to stop it."
                setSound(alarmSound(), alarmAttributes())
                enableVibration(true)
                setBypassDnd(true)
                setShowBadge(false)
            }
        )
    }

    private fun alarmSound() = RingtoneManager.getDefaultUri(RingtoneManager.TYPE_ALARM)
        ?: RingtoneManager.getDefaultUri(RingtoneManager.TYPE_NOTIFICATION)

    private fun alarmAttributes() = AudioAttributes.Builder()
        .setUsage(AudioAttributes.USAGE_ALARM)
        .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
        .build()

    /** Caller holds the lock. */
    private fun ringWithRingtone(id: Int) {
        ringtoneFor += id
        main.post { playRingtone() }
    }

    /** Main thread. Plays the ringtone for [ringtoneFor] for [RINGTONE_MS] from the latest timer to ring. */
    private fun playRingtone() {
        if (synchronized(this) { ringtoneFor.isEmpty() }) return
        main.removeCallbacks(ringtoneDone)
        if (ringtone == null) {
            val tone = try { RingtoneManager.getRingtone(context, alarmSound()) } catch (_: Exception) { null }
            if (tone == null) {
                // Nothing can sound: these timers do not count as ringing.
                synchronized(this) {
                    silenced += ringtoneFor
                    ringtoneFor.clear()
                }
                return changed()
            }
            tone.audioAttributes = alarmAttributes()
            tone.isLooping = true
            tone.play()
            ringtone = tone
        }
        main.postDelayed(ringtoneDone, RINGTONE_MS)
    }

    /** Timer [id] no longer rings: the ringtone stops once it plays for no other. Caller holds the lock. */
    private fun quietIfNothingRings(id: Int) {
        rangAt -= id
        ringtoneFor -= id
        if (ringtoneFor.isEmpty()) {
            main.removeCallbacks(ringtoneDone)
            main.post(stopRingtone)
        }
    }

    companion object {
        private const val TAG = "VoiceRelay"
        private const val PREFS = "timers"
        private const val KEY_BOOK = "book"
        private const val KEY_HISTORY = "history"
        private const val CHANNEL = "timer_done"
        /** With the timer's id; the tag keeps it clear of the app's other notifications. */
        private const val NOTIFICATION_TAG = "timer"
        private const val EXTRA_SHOWN_AT = "com.lperezmo.voicerelay.SHOWN_AT"
        private const val RING_MS = TimerText.RING_MS
        private const val RINGTONE_MS = 60_000L
        /** How long after a ring its notification is taken as up without asking for it. */
        private const val JUST_RUNG_MS = 5_000L
        /** Leeway for a ringtone minute that ends a moment early or late on a busy main thread. */
        private const val RINGTONE_SLACK_MS = 1_000L
        internal const val ACTION_PRUNE_HISTORY = "com.lperezmo.voicerelay.PRUNE_TIMER_HISTORY"
        const val ACTION_FIRE = "com.lperezmo.voicerelay.TIMER_FIRE"
        const val ACTION_STOP = "com.lperezmo.voicerelay.TIMER_STOP"
        /** The "is done" notification was swiped away. */
        const val ACTION_SILENCED = "com.lperezmo.voicerelay.TIMER_SILENCED"
        const val EXTRA_ID = "id"

        @SuppressLint("StaticFieldLeak") // holds the application context only
        @Volatile private var instance: TimerController? = null

        /** Bring up the controller on process start only if there is saved history to maintain. */
        internal fun restoreHistory(context: Context) {
            if (context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).contains(KEY_HISTORY)) get(context)
        }

        fun get(context: Context): TimerController = instance ?: synchronized(this) {
            instance ?: TimerController(context.applicationContext).also { instance = it }
        }
    }
}

/** Timer alarms and notification actions, permission changes and the separate history cleanup. */
class TimerReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val timers = TimerController.get(context)
        when (intent.action) {
            // Exact alarms were just allowed or taken away: set every alarm again the way that is allowed now.
            AlarmManager.ACTION_SCHEDULE_EXACT_ALARM_PERMISSION_STATE_CHANGED -> timers.resume()
            TimerController.ACTION_PRUNE_HISTORY -> timers.pruneHistory()
            TimerController.ACTION_FIRE -> timers.checkDue()
            TimerController.ACTION_STOP -> timers.stop(intent.getIntExtra(TimerController.EXTRA_ID, -1))
            TimerController.ACTION_SILENCED -> timers.silence(intent.getIntExtra(TimerController.EXTRA_ID, -1))
        }
    }
}
