package com.lperezmo.voicerelay

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDateTime

class FridgeLabelsTest {

    @Test fun `a printed label is printed`() {
        assertEquals(LabelOutcome.Printed, FridgeLabels.outcome("""{"ok":true,"message":"Printed 1 label"}""", null))
        assertTrue(LabelOutcome.Printed.went)
    }

    @Test fun `a label kept until the printer is on prints by itself and counts as gone out`() {
        val kept = """{"ok":false,"message":"Printer not found. The label is kept and prints by itself when the printer is turned on (or tap Retry on the phone)."}"""
        val held = FridgeLabels.outcome(kept, null)
        assertEquals(LabelOutcome.Held(auto = true, reason = "Printer not found"), held)
        assertTrue(held.went)
    }

    @Test fun `a label kept for Retry says why and counts as gone out`() {
        // Fridge Labels' PrintService.finish for a kept label that does not print by itself.
        val lid = """{"ok":false,"message":"The printer's lid is open. Close it. The label is kept: tap Retry on the phone (notification or Fridge Labels) once the printer is ready."}"""
        val held = FridgeLabels.outcome(lid, null)
        assertEquals(LabelOutcome.Held(auto = false, reason = "The printer's lid is open"), held)
        assertTrue(held.went)
        val off = """{"ok":false,"message":"Printer off? The label is kept: tap Retry on the phone (notification or Fridge Labels) once the printer is ready."}"""
        assertEquals(LabelOutcome.Held(auto = false, reason = "Printer off"), FridgeLabels.outcome(off, null))
        assertEquals(LabelOutcome.Held(auto = false, reason = "Waiting"), FridgeLabels.outcome("""{"ok":false,"held":true,"message":"Waiting"}""", null))
        assertEquals(LabelOutcome.Held(auto = false, reason = "Not printed"), FridgeLabels.outcome("""{"ok":false,"held":true,"message":""}""", null))
    }

    @Test fun `still printing when Fridge Labels stopped waiting counts as gone out`() {
        assertEquals(LabelOutcome.Pending, FridgeLabels.outcome("""{"ok":null,"message":"Still printing after 55s"}""", null))
        assertTrue(LabelOutcome.Pending.went)
    }

    @Test fun `a refusal, an error or no answer is a failure with a short reason`() {
        val busy = FridgeLabels.outcome("""{"ok":false,"message":"Busy: 20 labels are already waiting"}""", null)
        assertEquals(LabelOutcome.Failed("Busy: 20 labels are already waiting"), busy)
        assertFalse(busy.went)
        assertEquals(
            LabelOutcome.Failed("No printer is paired: open Fridge Labels and tap Pair"),
            FridgeLabels.outcome(null, "No printer is paired: open Fridge Labels and tap Pair."),
        )
        assertEquals(LabelOutcome.Failed(FridgeLabels.NO_ANSWER), FridgeLabels.outcome(null, null))
        assertEquals(LabelOutcome.Failed(FridgeLabels.NO_ANSWER), FridgeLabels.outcome("not json", null))
        assertEquals(LabelOutcome.Failed(FridgeLabels.NO_ANSWER), FridgeLabels.outcome("{}", null))
    }

    @Test fun `a long reason is cut, and an empty one still says something`() {
        val r = FridgeLabels.reason("x".repeat(200))
        assertTrue(r.length <= 90)
        assertTrue(r.endsWith("…"))
        assertEquals("Fridge Labels could not print it", FridgeLabels.reason("  "))
    }

    @Test fun `a date label is one copy with Fridge Labels' own settings`() {
        val spec = FridgeLabels.dateLabel()
        assertEquals(1, spec.getInt("copies"))
        assertEquals(1, spec.length())
    }

    @Test fun `a dish label has the whole name, the photo's local date and time, and the time line`() {
        val spec = FridgeLabels.dishLabel("Slow Cooked Beef and Vegetable Stew", LocalDateTime.of(2026, 12, 20, 18, 7, 42))
        assertEquals("Slow Cooked Beef and Vegetable Stew", spec.getString("title"))
        assertEquals("2026-12-20T18:07", spec.getString("date"))
        assertTrue(spec.getBoolean("show_time"))
        assertEquals(1, spec.getInt("copies"))
        assertFalse(spec.has("lines"))
    }

    @Test fun `an opened label is the product's name, then Opened, the day and the time, in Fridge Labels' wording`() {
        val at = LocalDateTime.of(2026, 12, 20, 19, 41)
        val spec = FridgeLabels.openedLabel("Sriracha", at)
        assertEquals("Sriracha", spec.getString("title"))
        val lines = spec.getJSONArray("lines")
        assertEquals(listOf("Opened", "Sun - Dec 20", "7:41 PM"), (0 until lines.length()).map { lines.getString(it) })
        assertFalse(spec.has("date"))
        assertFalse(spec.has("show_time"))
        assertEquals(1, spec.getInt("copies"))
        assertEquals("Fri - Jan 1", FridgeLabels.dayLine(LocalDateTime.of(2027, 1, 1, 0, 5)))
    }

    @Test fun `the time line is Fridge Labels' h-mm AM-PM with plain spaces, and fits its lines`() {
        assertEquals("12:05 AM", FridgeLabels.timeLine(LocalDateTime.of(2027, 1, 1, 0, 5)))
        assertEquals("1:48 PM", FridgeLabels.timeLine(LocalDateTime.of(2026, 12, 20, 13, 48, 59)))
        assertEquals("12:00 PM", FridgeLabels.timeLine(LocalDateTime.of(2026, 12, 20, 12, 0)))
        // Fridge Labels takes at most 4 lines of 40 characters; the longest day is still short.
        val spec = FridgeLabels.openedLabel("Sriracha", LocalDateTime.of(2026, 9, 30, 23, 59))
        val lines = spec.getJSONArray("lines")
        assertTrue(lines.length() <= 4)
        for (i in 0 until lines.length()) {
            val line = lines.getString(i)
            assertTrue(line, line.length <= 40)
            assertTrue(line, line.all { it.code < 0x80 })
        }
        assertEquals(listOf("Opened", "Wed - Sep 30", "11:59 PM"), (0 until lines.length()).map { lines.getString(it) })
    }

    @Test fun `a named label is a dish with its date and time, or a product with the day and time it was opened`() {
        val at = LocalDateTime.of(2026, 12, 20, 19, 41, 30)
        val dish = FridgeLabels.namedLabel(DishNamer.Named("Pad Thai", opened = false), at)
        assertEquals("Pad Thai", dish.getString("title"))
        assertEquals("2026-12-20T19:41", dish.getString("date"))
        assertTrue(dish.getBoolean("show_time"))
        assertFalse(dish.has("lines"))
        val jar = FridgeLabels.namedLabel(DishNamer.Named("Dijon Mustard", opened = true), at)
        assertEquals("Opened", jar.getJSONArray("lines").getString(0))
        assertEquals("Sun - Dec 20", jar.getJSONArray("lines").getString(1))
        assertEquals("7:41 PM", jar.getJSONArray("lines").getString(2))
        assertFalse(jar.has("date"))
    }
}
