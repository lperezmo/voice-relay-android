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

    @Test fun `a timer set more than seven days ago is dropped`() {
        val list = started()
        assertEquals(1, TimerHistory.prune(list, set + TimerHistory.KEEP_MS - 1).size)
        assertTrue(TimerHistory.prune(list, set + TimerHistory.KEEP_MS).isEmpty())
    }

    @Test fun `no more than the cap is kept`() {
        var list = emptyList<PastTimer>()
        for (i in 1..TimerHistory.MAX + 5) list = TimerHistory.started(list, pasta.copy(id = i), set + i)
        assertEquals(TimerHistory.MAX, list.size)
        assertEquals(TimerHistory.MAX + 5, list.first().id)
    }

    @Test fun `a minute more and a new name show in the history`() {
        val list = TimerHistory.changed(started(), pasta.copy(label = "Rice", endsAt = set + 11 * min, totalMs = 11 * min))
        assertEquals(PastTimer(7, "Rice", set, set + 11 * min, 11 * min), list.single())
    }

    @Test fun `stopping a timer records when`() {
        val list = TimerHistory.closed(started(), 7, set + 6 * min)
        assertEquals(set + 6 * min, list.single().closedAt)
        assertTrue(list.single().stoppedEarly)
        assertFalse(TimerHistory.closed(started(), 7, set + 12 * min).single().stoppedEarly)
    }

    @Test fun `a timer that is not in the history stays out when it changes or stops`() {
        assertTrue(TimerHistory.changed(emptyList(), pasta).isEmpty())
        assertTrue(TimerHistory.closed(emptyList(), 7, set).isEmpty())
        val other = TimerHistory.closed(started(), 99, set)
        assertEquals(null, other.single().closedAt)
    }

    @Test fun `one timer can be deleted`() {
        val list = TimerHistory.started(started(), pasta.copy(id = 8), set)
        assertEquals(listOf(8), TimerHistory.remove(list, 7).map { it.id })
    }

    @Test fun `the list survives being saved and read back`() {
        val list = TimerHistory.closed(TimerHistory.started(started(), pasta.copy(id = 8, label = "Tea"), set), 7, set + min)
        assertEquals(list, TimerHistory.fromJson(TimerHistory.toJson(list)))
    }

    @Test fun `an unreadable list is an empty one`() {
        assertTrue(TimerHistory.fromJson(null).isEmpty())
        assertTrue(TimerHistory.fromJson("not json").isEmpty())
        assertTrue(TimerHistory.fromJson("[{\"id\":1}]").isEmpty())
    }

    @Test fun `lengths of time read in words`() {
        assertEquals("0 sec", TimerHistory.span(-5))
        assertEquals("40 sec", TimerHistory.span(40_000))
        assertEquals("25 min", TimerHistory.span(25 * min + 59_000))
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
