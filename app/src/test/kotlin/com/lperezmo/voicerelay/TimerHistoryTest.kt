package com.lperezmo.voicerelay

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.ZoneId
import java.time.ZonedDateTime

class TimerHistoryTest {
    private val zone = ZoneId.of("America/Los_Angeles")
    private val clock = TimerHistory.Clock(zone, hours24 = false)
    private fun at(day: Int, hour: Int, minute: Int) =
        ZonedDateTime.of(2026, 12, day, hour, minute, 0, 0, zone).toInstant().toEpochMilli()

    private val min = 60_000L
    private val set = at(19, 14, 5)
    private val pasta = TimerEntry(id = 7, label = "Pasta", endsAt = set + 10 * min, totalMs = 10 * min)
    private fun started() = TimerHistory.started(emptyList(), pasta, set)

    @Test fun `a started timer is kept with when it was set and when it ends`() {
        assertEquals(listOf(PastTimer(7, "Pasta", set, set + 10 * min, 10 * min)), started())
    }

    @Test fun `the newest timer comes first`() {
        val list = TimerHistory.started(started(), pasta.copy(id = 8, label = "Tea"), set + min)
        assertEquals(listOf("Tea", "Pasta"), list.map { it.label })
    }

    @Test fun `a timer expires exactly seven days after it was set`() {
        val list = started()
        assertEquals(1, TimerHistory.prune(list, set + TimerHistory.KEEP_MS - 1).size)
        assertTrue(TimerHistory.prune(list, set + TimerHistory.KEEP_MS).isEmpty())
    }

    @Test fun `a clock rollback discards future starts even on restore`() {
        val current = started().single()
        val entries = listOf(current.copy(setAt = set + 1), current.copy(setAt = Long.MAX_VALUE), current)
        assertEquals(listOf(current), TimerHistory.prune(entries, set))
        assertEquals(listOf(current), TimerHistory.fromJson(TimerHistory.toJson(entries), set))
    }

    @Test fun `restore drops expired starts before capping and schedules the earliest surviving start`() {
        val first = started().single()
        val recent = (1..TimerHistory.MAX + 1).map { first.copy(id = it, setAt = set + it) }
        val saved = listOf(first.copy(closedAt = set + TimerHistory.KEEP_MS - 1)) + recent
        val kept = TimerHistory.fromJson(TimerHistory.toJson(saved), set + TimerHistory.KEEP_MS)
        assertEquals(recent.take(TimerHistory.MAX), kept)
        assertEquals(set + TimerHistory.KEEP_MS + 1, TimerHistory.nextExpiry(kept))
        assertEquals(null, TimerHistory.nextExpiry(emptyList()))
    }

    @Test fun `renaming extending and stopping do not extend retention`() {
        val changed = TimerHistory.closed(listOf(again().copy(label = "Tea")), pasta.id, set + 40 * min)
        val expiry = set + TimerHistory.KEEP_MS
        assertEquals(expiry, TimerHistory.nextExpiry(changed))
        assertEquals(changed, TimerHistory.fromJson(TimerHistory.toJson(changed), expiry - 1))
        assertTrue(TimerHistory.fromJson(TimerHistory.toJson(changed), expiry).isEmpty())
    }

    @Test fun `no more than the cap is kept`() {
        var list = emptyList<PastTimer>()
        for (i in 1..TimerHistory.MAX + 5) list = TimerHistory.started(list, pasta.copy(id = i), set + i)
        assertEquals(TimerHistory.MAX, list.size)
        assertEquals(TimerHistory.MAX + 5, list.first().id)
    }

    @Test fun `a minute more and a new name show in the history`() {
        val list = TimerHistory.changed(started(), pasta.copy(label = "Rice", endsAt = set + 11 * min, totalMs = 11 * min), set + 2 * min)
        assertEquals(PastTimer(7, "Rice", set, set + 11 * min, 11 * min), list.single())
    }

    /** The missed Pasta, given a minute more 25 minutes after it ended ([Timers.extend] starts it again). */
    private fun again(): PastTimer {
        val now = set + 35 * min
        val entry = Timers(listOf(pasta.copy(rung = true))).extend(7, now).find(7)!!
        return TimerHistory.changed(started(), entry, now).single()
    }

    @Test fun `a minute more after it ended keeps when it first ended and how long it was`() {
        val t = again()
        assertEquals(PastTimer(7, "Pasta", set, set + 36 * min, 10 * min, rangAt = set + 10 * min), t)
        assertEquals("Pasta · 10 min", TimerHistory.title(t))
        assertEquals("Ended 25 min ago, running again until 2:41 PM", TimerHistory.outcome(t, set + 35 * min, clock))
    }

    @Test fun `a timer started again and stopped still says it was missed`() {
        val t = TimerHistory.closed(listOf(again()), 7, set + 35 * min + 30_000).single()
        assertFalse(t.stoppedEarly)
        val now = set + 40 * min
        assertEquals("Ended 30 min ago, dismissed after 26 min", TimerHistory.outcome(t, now, clock))
        assertEquals(
            "Set: 2:05 PM (40 min ago)\nLength: 10 min\nEnded: 2:15 PM (30 min ago)\n" +
                "More time added after that, until 2:41 PM\nDismissed: 2:40 PM, 26 min after it ended",
            TimerHistory.details(t, now, clock),
        )
    }

    @Test fun `a second minute more keeps the first end, and a rename keeps everything else`() {
        val more = TimerHistory.changed(listOf(again()), pasta.copy(endsAt = set + 37 * min, totalMs = 2 * min), set + 35 * min + 1)
        assertEquals(again().copy(endsAt = set + 37 * min), more.single())
        // Renamed after it ended, with no more time: it did not start again.
        val renamed = TimerHistory.changed(started(), pasta.copy(label = "Rice"), set + 20 * min).single()
        assertEquals(started().single().copy(label = "Rice"), renamed)
    }

    @Test fun `stopping a timer records when`() {
        val list = TimerHistory.closed(started(), 7, set + 6 * min)
        assertEquals(set + 6 * min, list.single().closedAt)
        assertTrue(list.single().stoppedEarly)
        assertFalse(TimerHistory.closed(started(), 7, set + 12 * min).single().stoppedEarly)
    }

    @Test fun `a timer that is not in the history stays out when it changes or stops`() {
        assertTrue(TimerHistory.changed(emptyList(), pasta, set).isEmpty())
        assertTrue(TimerHistory.closed(emptyList(), 7, set).isEmpty())
        val other = TimerHistory.closed(started(), 99, set)
        assertEquals(null, other.single().closedAt)
    }

    @Test fun `one timer can be deleted`() {
        val list = TimerHistory.started(started(), pasta.copy(id = 8), set)
        assertEquals(listOf(8), TimerHistory.remove(list, 7).map { it.id })
    }

    @Test fun `the list survives being saved and read back`() {
        val list = TimerHistory.closed(TimerHistory.started(started(), pasta.copy(id = 8, label = "Tea"), set), 7, set + min) + again()
        assertEquals(list, TimerHistory.fromJson(TimerHistory.toJson(list), set + min))
    }

    @Test fun `an unreadable list is an empty one`() {
        assertTrue(TimerHistory.fromJson(null, set).isEmpty())
        assertTrue(TimerHistory.fromJson("not json", set).isEmpty())
        assertTrue(TimerHistory.fromJson("[{\"id\":1}]", set).isEmpty())
    }

    @Test fun `lengths of time read in words`() {
        assertEquals("0 sec", TimerHistory.span(-5))
        assertEquals("40 sec", TimerHistory.span(40_000))
        assertEquals("59 sec", TimerHistory.span(59_999))
        assertEquals("1 min", TimerHistory.span(89_000))
        assertEquals("25 min", TimerHistory.span(25 * min + 29_000))
        assertEquals("26 min", TimerHistory.span(25 * min + 30_000))
        assertEquals("1 hr", TimerHistory.span(59 * min + 40_000))
        assertEquals("1 hr", TimerHistory.span(60 * min))
        assertEquals("1 hr 10 min", TimerHistory.span(70 * min))
        assertEquals("1 day", TimerHistory.span(24 * 60 * min))
        assertEquals("1 day 3 hr", TimerHistory.span(27 * 60 * min))
        assertEquals("3 days", TimerHistory.span(80 * 60 * min))
    }

    @Test fun `a time today is just the clock and another day names the day`() {
        assertEquals("2:05 PM", clock.at(set, at(19, 23, 0)))
        assertEquals("Sat 19 Dec, 2:05 PM", clock.at(set, at(20, 0, 30)))
        assertEquals("14:05", TimerHistory.Clock(zone, hours24 = true).at(set, set))
    }

    @Test fun `the title has the length, as a clock when it is not whole minutes`() {
        assertEquals("Pasta · 10 min", TimerHistory.title(started().single()))
        assertEquals("Pasta · 1:30", TimerHistory.title(started().single().copy(totalMs = 90_000)))
        assertEquals("Pasta", TimerHistory.title(started().single().copy(totalMs = 0)))
    }

    @Test fun `a running timer says when it ends`() {
        assertEquals(
            "Pasta · 10 min\nSet 2:05 PM · Running, ends 2:15 PM",
            TimerHistory.line(started().single(), set + 3 * min, clock),
        )
    }

    @Test fun `a timer stopped early says how long ago and how much was left`() {
        val stopped = TimerHistory.closed(started(), 7, set + 6 * min).single()
        val now = set + 46 * min
        assertEquals("Stopped 40 min ago, with 4 min left", TimerHistory.outcome(stopped, now, clock))
        assertEquals(
            "Set: 2:05 PM (46 min ago)\nLength: 10 min\nStopped: 2:11 PM (40 min ago), with 4 min left\nWould have ended: 2:15 PM",
            TimerHistory.details(stopped, now, clock),
        )
    }

    @Test fun `a missed timer says by how much`() {
        val missed = started().single()
        val now = set + 35 * min
        assertEquals("Ended 25 min ago, not dismissed yet", TimerHistory.outcome(missed, now, clock))
        assertEquals(
            "Set: 2:05 PM (35 min ago)\nLength: 10 min\nEnded: 2:15 PM (25 min ago)\nNot dismissed yet",
            TimerHistory.details(missed, now, clock),
        )
    }

    @Test fun `a dismissed timer says how long it rang before that`() {
        val dismissed = TimerHistory.closed(started(), 7, set + 30 * min).single()
        val now = set + 70 * min
        assertEquals("Ended 1 hr ago, dismissed after 20 min", TimerHistory.outcome(dismissed, now, clock))
        assertEquals(
            "Set: 2:05 PM (1 hr 10 min ago)\nLength: 10 min\nEnded: 2:15 PM (1 hr ago)\nDismissed: 2:35 PM, 20 min after it ended",
            TimerHistory.details(dismissed, now, clock),
        )
    }

    @Test fun `the notes under the rows`() {
        assertTrue(TimerHistory.switchNote(true).startsWith("On."))
        assertTrue(TimerHistory.switchNote(false).startsWith("Off."))
        assertEquals("None yet", TimerHistory.listNote(0))
        assertTrue(TimerHistory.listNote(1).startsWith("1 timer."))
        assertTrue(TimerHistory.listNote(3).startsWith("3 timers."))
    }
}
