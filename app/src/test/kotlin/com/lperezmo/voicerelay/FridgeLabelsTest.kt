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

    @Test fun `both automatic and manual holds stay counted without promising automatic printing`() {
        val kept = """{"ok":false,"message":"Printer not found. The label is kept and prints by itself when the printer is turned on (or tap Retry on the phone)."}"""
        assertEquals(LabelOutcome.Held, FridgeLabels.outcome(kept, null))
        val retry = """{"ok":false,"message":"Printer off? The label is kept: tap Retry on the phone (notification or Fridge Labels) once the printer is ready."}"""
        assertEquals(LabelOutcome.Held, FridgeLabels.outcome(retry, null))
        assertEquals(LabelOutcome.Held, FridgeLabels.outcome("""{"ok":false,"held":true,"message":"Waiting"}""", null))
        for (answer in listOf(kept, retry)) {
            val outcome = FridgeLabels.outcome(answer, null)
            assertTrue(outcome.went)
            assertEquals(
                "Kept in Fridge Labels. Check if it needs Retry. 2 more before you must unlock",
                PrintStops.result(outcome, null, 2),
            )
        }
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
}
