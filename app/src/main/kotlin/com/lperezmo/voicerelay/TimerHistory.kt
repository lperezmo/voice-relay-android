package com.lperezmo.voicerelay

import org.json.JSONArray
import org.json.JSONObject
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

/**
 * One timer that was set, as the history keeps it. [id] is the timer's own ([TimerEntry.id],
 * never reused). [setAt] is when it was started, [endsAt] when it ends or ended (extensions
 * included), [totalMs] how long it runs in all. [closedAt] is when it was stopped or dismissed;
 * null while it is still in the timer list. [rangAt] is when it first ended, kept once it is given
 * more time after that (which starts it again), so the history still says it rang and when; its
 * [totalMs] then stays the length it had. All times are wall-clock milliseconds.
 */
data class PastTimer(
    val id: Int,
    val label: String,
    val setAt: Long,
    val endsAt: Long,
    val totalMs: Long,
    val closedAt: Long? = null,
    val rangAt: Long? = null,
) {
    /** Stopped while it still counted down, never having rung. */
    val stoppedEarly: Boolean get() = closedAt != null && closedAt < endsAt && rangAt == null

    /** When it ended, or will: the first time, for one that was started again after that. */
    val endedAt: Long get() = rangAt ?: endsAt
}

/**
 * The timer history: every timer set in the last [KEEP_MS], newest first, so a timer that was
 * stopped or missed can be looked up later (when it was set, when it ended, when it was
 * stopped). Off by default. Android-free; [TimerController] keeps the list.
 */
object TimerHistory {
    const val KEEP_DAYS = 7
    const val KEEP_MS = KEEP_DAYS * 24 * 60 * 60_000L
    const val MAX = 200

    /** Measure from the original start. A clock rollback can put a start in the future. */
    fun prune(list: List<PastTimer>, now: Long): List<PastTimer> =
        list.filter { it.setAt > now - KEEP_MS && it.setAt <= now && it.setAt <= Long.MAX_VALUE - KEEP_MS }.take(MAX)

    /** The phone clock may have changed between starts, so the oldest need not come last. */
    fun nextExpiry(kept: List<PastTimer>): Long? = kept.minOfOrNull { it.setAt }?.plus(KEEP_MS)

    /** A timer was started at [now]. */
    fun started(list: List<PastTimer>, entry: TimerEntry, now: Long): List<PastTimer> =
        prune(listOf(PastTimer(entry.id, entry.label, now, entry.endsAt, entry.totalMs)) + list.filter { it.id != entry.id }, now)

    /**
     * A timer got a new name or more time, at [now]. More time for one that had already ended
     * starts it again: when it first ended and how long it was are kept ([PastTimer.rangAt]).
     * One that is not in the list (deleted from it, or set while the history was off) stays out.
     */
    fun changed(list: List<PastTimer>, entry: TimerEntry, now: Long): List<PastTimer> = list.map {
        when {
            it.id != entry.id -> it
            entry.endsAt == it.endsAt -> it.copy(label = entry.label)
            it.rangAt != null || it.endsAt <= now ->
                it.copy(label = entry.label, endsAt = entry.endsAt, rangAt = it.rangAt ?: it.endsAt)
            else -> it.copy(label = entry.label, endsAt = entry.endsAt, totalMs = entry.totalMs)
        }
    }

    /** A timer was stopped or dismissed at [now]. One that is not in the list stays out. */
    fun closed(list: List<PastTimer>, id: Int, now: Long): List<PastTimer> =
        list.map { if (it.id == id) it.copy(closedAt = now) else it }

    fun remove(list: List<PastTimer>, id: Int): List<PastTimer> = list.filter { it.id != id }

    fun toJson(list: List<PastTimer>): String = JSONArray().apply {
        for (t in list) put(
            JSONObject().put("id", t.id).put("label", t.label).put("setAt", t.setAt).put("endsAt", t.endsAt)
                .put("total", t.totalMs).apply {
                    if (t.closedAt != null) put("closedAt", t.closedAt)
                    if (t.rangAt != null) put("rangAt", t.rangAt)
                }
        )
    }.toString()

    /** Restore only unexpired entries. An unreadable list is an empty one. */
    fun fromJson(json: String?, now: Long): List<PastTimer> {
        if (json.isNullOrBlank()) return emptyList()
        return try {
            val array = JSONArray(json)
            val entries = (0 until array.length()).map { i ->
                val o = array.getJSONObject(i)
                PastTimer(
                    o.getInt("id"), o.getString("label"), o.getLong("setAt"), o.getLong("endsAt"), o.optLong("total", 0),
                    if (o.has("closedAt")) o.getLong("closedAt") else null,
                    if (o.has("rangAt")) o.getLong("rangAt") else null,
                )
            }
            prune(entries, now)
        } catch (_: Exception) {
            emptyList()
        }
    }

    // --- What the settings screen shows ---

    /** How times are written: the phone's time zone and whether its clock is a 24 hour one. */
    class Clock(private val zone: ZoneId, hours24: Boolean) {
        private val time = DateTimeFormatter.ofPattern(if (hours24) "H:mm" else "h:mm a", Locale.US)
        private val day = DateTimeFormatter.ofPattern("EEE d MMM", Locale.US)

        /** "2:05 PM" for a time on the same day as [now], "Sat 19 Dec, 2:05 PM" for any other. */
        fun at(ms: Long, now: Long): String {
            val t = Instant.ofEpochMilli(ms).atZone(zone)
            val clock = time.format(t)
            return if (t.toLocalDate() == Instant.ofEpochMilli(now).atZone(zone).toLocalDate()) clock
            else "${day.format(t)}, $clock"
        }
    }

    /**
     * A length of time in words: "40 sec", "25 min", "1 hr 10 min", "3 days". Seconds only under
     * a minute; from there to the nearest minute.
     */
    fun span(ms: Long): String {
        val seconds = ms.coerceAtLeast(0) / 1000
        val minutes = if (seconds < 60) 0 else (seconds + 30) / 60
        val hours = minutes / 60
        return when {
            minutes == 0L -> "$seconds sec"
            hours == 0L -> "$minutes min"
            hours < 24 -> if (minutes % 60 == 0L) "$hours hr" else "$hours hr ${minutes % 60} min"
            hours < 48 -> if (hours == 24L) "1 day" else "1 day ${hours - 24} hr"
            else -> "${hours / 24} days"
        }
    }

    /** A timer's length: whole minutes as [span], anything else as a clock ("1:30"). Blank when it was not kept. */
    fun length(totalMs: Long): String = when {
        totalMs <= 0 -> ""
        totalMs % 60_000 == 0L -> span(totalMs)
        else -> TimerText.clock((totalMs / 1000).toInt())
    }

    /** "Pasta · 10 min", or just the name when the length is not known. */
    fun title(t: PastTimer): String = length(t.totalMs).let { if (it.isEmpty()) t.label else "${t.label} · $it" }

    /** What became of it, in one line for the list. */
    fun outcome(t: PastTimer, now: Long, clock: Clock): String {
        val closed = t.closedAt
        val ended = "Ended ${span(now - t.endedAt)} ago"
        return when {
            t.stoppedEarly -> "Stopped ${span(now - closed!!)} ago, with ${span(t.endsAt - closed)} left"
            closed != null -> "$ended, dismissed after ${span(closed - t.endedAt)}"
            now >= t.endsAt -> "$ended, not dismissed yet"
            t.rangAt != null -> "$ended, running again until ${clock.at(t.endsAt, now)}"
            else -> "Running, ends ${clock.at(t.endsAt, now)}"
        }
    }

    /** Two lines for the list: its name and length, then when it was set and what became of it. */
    fun line(t: PastTimer, now: Long, clock: Clock): String =
        "${title(t)}\nSet ${clock.at(t.setAt, now)} · ${outcome(t, now, clock)}"

    /** Everything about one timer, a line per fact, for the dialog a tap on it opens. */
    fun details(t: PastTimer, now: Long, clock: Clock): String {
        val closed = t.closedAt
        val lines = mutableListOf("Set: ${clock.at(t.setAt, now)} (${span(now - t.setAt)} ago)")
        length(t.totalMs).let { if (it.isNotEmpty()) lines += "Length: $it" }
        if (t.stoppedEarly) {
            lines += "Stopped: ${clock.at(closed!!, now)} (${span(now - closed)} ago), with ${span(t.endsAt - closed)} left"
            lines += "Would have ended: ${clock.at(t.endsAt, now)}"
        } else if (closed == null && t.rangAt == null && now < t.endsAt) {
            lines += "Ends: ${clock.at(t.endsAt, now)} (in ${span(t.endsAt - now)})"
        } else {
            lines += "Ended: ${clock.at(t.endedAt, now)} (${span(now - t.endedAt)} ago)"
            if (t.rangAt != null) lines += "More time added after that, until ${clock.at(t.endsAt, now)}"
            lines += when {
                closed != null -> "Dismissed: ${clock.at(closed, now)}, ${span(closed - t.endedAt)} after it ended"
                now < t.endsAt -> "Running again"
                else -> "Not dismissed yet"
            }
        }
        return lines.joinToString("\n")
    }

    /** Under the switch. */
    fun switchNote(on: Boolean): String =
        if (on) "On. Shows up to $MAX timers set in the last $KEEP_DAYS days on this phone."
        else "Off. A timer is forgotten once it is stopped."

    /** Under the row that opens the list. */
    fun listNote(count: Int): String = when (count) {
        0 -> "None yet"
        1 -> "1 timer. Tap to see when it was set and stopped."
        else -> "$count timers. Tap to see when each was set and stopped."
    }

    const val CARD_NOTE = "Each timer's name, when it was set, when it ended and when you stopped it. " +
        "Android may delay cleanup. Turning this off deletes the list."
}
