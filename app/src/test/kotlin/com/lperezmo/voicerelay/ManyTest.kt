package com.lperezmo.voicerelay

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDateTime
import java.util.Base64

class ManyTest {

    private val jpeg = byteArrayOf(0xFF.toByte(), 0xD8.toByte(), 1, 2, 3)

    // --- the request ---

    @Test fun `the request sends the cropped photo with its size to Sonnet, held to a schema of items`() {
        val body = ManyNamer.body(jpeg, 1200, 900, "medium")
        assertEquals("claude-sonnet-5-5", body.getString("model"))
        assertEquals(ManyNamer.SYSTEM, body.getString("system"))
        val content = body.getJSONArray("messages").getJSONObject(0).getJSONArray("content")
        val source = content.getJSONObject(0).getJSONObject("source")
        assertEquals("image/jpeg", source.getString("media_type"))
        assertEquals(Base64.getEncoder().encodeToString(jpeg), source.getString("data"))
        assertTrue(content.getJSONObject(1).getString("text").contains("1200 by 900 pixels"))
        val config = body.getJSONObject("output_config")
        assertEquals("medium", config.getString("effort"))
        val schema = config.getJSONObject("format").getJSONObject("schema")
        val item = schema.getJSONObject("properties").getJSONObject("items").getJSONObject("items")
        val props = item.getJSONObject("properties")
        assertEquals(setOf("name", "count", "kind", "box"), props.keys().asSequence().toSet())
        assertFalse(item.getBoolean("additionalProperties"))
        assertEquals("integer", props.getJSONObject("box").getJSONObject("properties").getJSONObject("x1").getString("type"))
        assertFalse(ManyNamer.body(jpeg, 10, 10, null).getJSONObject("output_config").has("effort"))
    }

    @Test fun `the prompt asks for pixel boxes, counts identical containers and tells opened from food`() {
        assertTrue(ManyNamer.SYSTEM.contains("pixel coordinates"))
        assertTrue(ManyNamer.SYSTEM.contains("count set to how many"))
        assertTrue(ManyNamer.SYSTEM.contains(DishNamer.KIND_RULE))
        assertTrue(ManyNamer.SYSTEM.contains(DishNamer.LITERAL_RULE))
    }

    @Test fun `only an outlined photo says the black around it was cut away, and the system prompt stays the same`() {
        fun question(outlined: Boolean): String {
            val body = ManyNamer.body(jpeg, 800, 600, "medium", outlined = outlined)
            assertEquals(ManyNamer.SYSTEM, body.getString("system"))
            val content = body.getJSONArray("messages").getJSONObject(0).getJSONArray("content")
            return content.getJSONObject(content.length() - 1).getString("text")
        }
        assertFalse(question(false).contains(ManyNamer.OUTLINED))
        assertTrue(question(true).contains(ManyNamer.OUTLINED))
        assertTrue(question(true).contains("800 by 600 pixels"))
        assertFalse(ManyNamer.SYSTEM.contains("blacked out"))
    }

    @Test fun `notes go between the photo and the question only when there are some, and never in the system prompt`() {
        val plain = ManyNamer.body(jpeg, 1200, 900, "medium").getJSONArray("messages").getJSONObject(0).getJSONArray("content")
        assertEquals(2, plain.length())
        val body = ManyNamer.body(jpeg, 1200, 900, "medium", notes = "  I never buy cheesecake.  ")
        assertEquals(ManyNamer.SYSTEM, body.getString("system"))
        val content = body.getJSONArray("messages").getJSONObject(0).getJSONArray("content")
        assertEquals(3, content.length())
        assertEquals("image", content.getJSONObject(0).getString("type"))
        val notes = content.getJSONObject(1).getString("text")
        assertTrue(notes, notes.startsWith(FoodNotes.LEAD))
        assertTrue(notes, notes.contains("<kitchen_notes>\nI never buy cheesecake.\n</kitchen_notes>"))
        assertTrue(content.getJSONObject(2).getString("text").contains("1200 by 900 pixels"))
        assertEquals(2, ManyNamer.body(jpeg, 10, 10, null, notes = " \n ").getJSONArray("messages").getJSONObject(0).getJSONArray("content").length())
    }

    // --- the answer ---

    @Test fun `items are read with their counts, kinds and boxes as fractions of the image`() {
        val text = """{"items":[
            {"name":"salsa verde","count":3,"kind":"opened","box":{"x1":100,"y1":50,"x2":400,"y2":450}},
            {"name":"Chicken Curry","count":1,"kind":"food","box":{"x1":600,"y1":300,"x2":1000,"y2":900}}
        ]}"""
        val items = ManyNamer.parse(text, 1000, 900)!!
        assertEquals(2, items.size)
        assertEquals(ManyNamer.Item("Salsa Verde", 3, opened = true, box = ManyNamer.Box(0.1f, 50f / 900, 0.4f, 0.5f)), items[0])
        assertEquals("Chicken Curry", items[1].name)
        assertFalse(items[1].opened)
        val b = items[1].box!!
        assertEquals(0.6f, b.left, 1e-6f)
        assertEquals(1f / 3, b.top, 1e-6f)
        assertEquals(1f, b.right, 1e-6f)
        assertEquals(1f, b.bottom, 1e-6f)
    }

    @Test fun `a box is kept inside the image, its corners may come either way, and a flat or missing one is none`() {
        assertEquals(ManyNamer.Box(0f, 0f, 1f, 1f), ManyNamer.box(JSONObject("""{"x1":-20,"y1":-5,"x2":1500,"y2":999}"""), 1000, 500))
        assertEquals(ManyNamer.Box(0.2f, 0.2f, 0.4f, 0.6f), ManyNamer.box(JSONObject("""{"x1":400,"y1":300,"x2":200,"y2":100}"""), 1000, 500))
        assertNull(ManyNamer.box(JSONObject("""{"x1":10,"y1":10,"x2":10,"y2":200}"""), 1000, 500))
        assertNull(ManyNamer.box(JSONObject("""{"x1":10,"y1":10}"""), 1000, 500))
        assertNull(ManyNamer.box(JSONObject("""{"x1":1,"y1":1,"x2":5,"y2":5}"""), 0, 500))
        val noBox = ManyNamer.parse("""{"items":[{"name":"Rice","count":1,"kind":"food","box":{"x1":5,"y1":5,"x2":5,"y2":5}}]}""", 100, 100)!!
        assertNull(noBox[0].box)
    }

    @Test fun `the same thing twice folds into one item, counts added and boxes joined`() {
        val text = """{"items":[
            {"name":"Greek Yogurt","count":2,"kind":"opened","box":{"x1":0,"y1":0,"x2":100,"y2":100}},
            {"name":"greek yogurt.","count":1,"kind":"opened","box":{"x1":300,"y1":200,"x2":400,"y2":400}},
            {"name":"Greek Yogurt","count":1,"kind":"food","box":{"x1":0,"y1":0,"x2":50,"y2":50}}
        ]}"""
        val items = ManyNamer.parse(text, 400, 400)!!
        assertEquals(2, items.size)
        assertEquals(3, items[0].count)
        assertEquals(ManyNamer.Box(0f, 0f, 1f, 1f), items[0].box)
        assertTrue(items[0].opened)
        assertFalse(items[1].opened)
    }

    @Test fun `counts stay 1 to 99, names are tidied, unnamed items go, and at most 20 items`() {
        val many = (1..30).joinToString(",") { """{"name":"Item $it","count":0,"kind":"food","box":{"x1":0,"y1":0,"x2":10,"y2":10}}""" }
        val items = ManyNamer.parse("""{"items":[$many,{"name":"  ","count":5,"kind":"food","box":{"x1":0,"y1":0,"x2":1,"y2":1}}]}""", 100, 100)!!
        assertEquals(ManyNamer.MAX_ITEMS, items.size)
        assertTrue(items.all { it.count == 1 })
        val big = ManyNamer.parse("""{"items":[{"name":"eggs","count":500,"kind":"jar","box":{"x1":0,"y1":0,"x2":10,"y2":10}}]}""", 100, 100)!!
        assertEquals(ManyNamer.Item("Eggs", 99, false, ManyNamer.Box(0f, 0f, 0.1f, 0.1f)), big[0])
    }

    @Test fun `no items is an empty list, and an answer that is not the JSON is none`() {
        assertEquals(emptyList<ManyNamer.Item>(), ManyNamer.parse("""{"items":[]}""", 100, 100))
        assertNull(ManyNamer.parse("""{"things":[]}""", 100, 100))
        assertNull(ManyNamer.parse("salsa", 100, 100))
        assertNull(ManyNamer.parse(null, 100, 100))
    }

    // --- the size Claude sees ---

    @Test fun `the image is sized as the docs' reference does, on the high-resolution tier`() {
        assertEquals(1075 to 1520, ClaudeImage.fit(1075, 1520))
        assertEquals(924 to 1307, ClaudeImage.fit(1075, 1520, maxEdge = 1568, maxTokens = 1568))
        assertEquals(1456 to 819, ClaudeImage.fit(1920, 1080, maxEdge = 1568, maxTokens = 1568))
        assertEquals(1920 to 1080, ClaudeImage.fit(1920, 1080))
        assertEquals(2576 to 1449, ClaudeImage.fit(3840, 2160))
        val (w, h) = ClaudeImage.fit(2560, 1920)
        assertTrue(ClaudeImage.tokens(w, h) <= ClaudeImage.HIGH_RES_TOKENS)
        assertTrue(w < 2560)
        assertEquals(1449 to 2576, ClaudeImage.fit(2160, 3840))
        assertEquals(200 to 200, ClaudeImage.fit(200, 200))
    }

    // --- the crop ---

    @Test fun `the crop starts a little in from the edges, moves whole and stays inside the photo`() {
        val start = CropRect.START
        assertEquals(CropRect(0.06f, 0.06f, 0.94f, 0.94f), start)
        val moved = start.moved(0.5f, -0.5f)
        assertEquals(0.12f, moved.left, 1e-6f)
        assertEquals(1f, moved.right, 1e-6f)
        assertEquals(0f, moved.top, 1e-6f)
        assertEquals(start.width, moved.width, 1e-6f)
        assertEquals(start.height, moved.height, 1e-6f)
    }

    @Test fun `a corner drags alone, never past the photo, and never smaller than the minimum`() {
        val r = CropRect(0.2f, 0.2f, 0.8f, 0.8f)
        assertEquals(CropRect(0.1f, 0.3f, 0.8f, 0.8f), r.dragged(CropRect.Part.TOP_LEFT, -0.1f, 0.1f, 0.1f, 0.1f).round())
        assertEquals(CropRect(0.2f, 0.2f, 1f, 1f), r.dragged(CropRect.Part.BOTTOM_RIGHT, 0.9f, 0.9f, 0.1f, 0.1f))
        assertEquals(CropRect(0.2f, 0.2f, 0.3f, 0.8f), r.dragged(CropRect.Part.TOP_RIGHT, -0.9f, 0f, 0.1f, 0.1f).round())
        assertEquals(CropRect(0f, 0.2f, 0.8f, 0.3f), r.dragged(CropRect.Part.BOTTOM_LEFT, -0.5f, -0.9f, 0.1f, 0.1f).round())
        assertEquals(r, r.dragged(CropRect.Part.NONE, 0.3f, 0.3f, 0.1f, 0.1f))
    }

    @Test fun `a minimum bigger than the photo on screen does not throw, it just stops at what fits`() {
        val r = CropRect(0.2f, 0.2f, 0.8f, 0.8f)
        val left = r.dragged(CropRect.Part.TOP_LEFT, 0.5f, 0.5f, 2f, 2f)
        assertEquals(0f, left.left, 0f)
        assertEquals(0f, left.top, 0f)
        val right = r.dragged(CropRect.Part.BOTTOM_RIGHT, -0.5f, -0.5f, 2f, 2f)
        assertEquals(1f, right.right, 0f)
        assertEquals(1f, right.bottom, 0f)
        r.dragged(CropRect.Part.TOP_RIGHT, 0f, 0f, 5f, 5f)
        r.dragged(CropRect.Part.BOTTOM_LEFT, 0f, 0f, 5f, 5f)
    }

    private fun CropRect.round() = CropRect(r(left), r(top), r(right), r(bottom))
    private fun r(v: Float) = Math.round(v * 1000f) / 1000f

    @Test fun `a finger takes the nearest corner, else the inside, else nothing`() {
        val r = CropRect(0.2f, 0.2f, 0.8f, 0.8f)
        assertEquals(CropRect.Part.TOP_LEFT, r.hit(0.22f, 0.19f, 0.05f, 0.05f))
        assertEquals(CropRect.Part.BOTTOM_RIGHT, r.hit(0.83f, 0.78f, 0.05f, 0.05f))
        assertEquals(CropRect.Part.INSIDE, r.hit(0.5f, 0.5f, 0.05f, 0.05f))
        assertEquals(CropRect.Part.NONE, r.hit(0.1f, 0.5f, 0.05f, 0.05f))
        // A tiny crop: the corner nearer the finger wins.
        val tiny = CropRect(0.5f, 0.5f, 0.52f, 0.52f)
        assertEquals(CropRect.Part.TOP_RIGHT, tiny.hit(0.519f, 0.501f, 0.05f, 0.05f))
    }

    @Test fun `the crop in pixels stays inside the photo and is never empty`() {
        assertEquals(listOf(240, 180, 3360, 2520), CropRect(0.06f, 0.06f, 0.9f, 0.9f).pixels(4000, 3000).toList())
        assertEquals(listOf(0, 0, 100, 50), CropRect(0f, 0f, 1f, 1f).pixels(100, 50).toList())
        assertEquals(listOf(99, 49, 1, 1), CropRect(1f, 1f, 1f, 1f).pixels(100, 50).toList())
    }

    @Test fun `the photo fits the view centred, and view points map to fractions of it and back`() {
        val f = FitFrame.of(2000, 1000, 1000f, 1000f)
        assertEquals(0.5f, f.scale, 0f)
        assertEquals(0f, f.left, 0f)
        assertEquals(250f, f.top, 0f)
        assertEquals(0.5f, f.toImageX(500f), 1e-6f)
        assertEquals(0f, f.toImageY(250f), 1e-6f)
        assertEquals(1f, f.toImageY(750f), 1e-6f)
        assertEquals(750f, f.toViewY(1f), 1e-6f)
        assertEquals(0f, FitFrame.of(0, 0, 100f, 100f).scale, 0f)
    }

    // --- the review and the run ---

    private val items = listOf(
        ManyNamer.Item("Salsa Verde", 3, opened = true, box = null),
        ManyNamer.Item("Chicken Curry", 1, opened = false, box = null),
        ManyNamer.Item("Eggs", 12, opened = false, box = null),
    )

    @Test fun `rows start on, numbered, with their count as copies within Fridge Labels' five`() {
        val rows = ManyPlan.rows(items)
        assertEquals(listOf(1, 2, 3), rows.map { it.number })
        assertEquals(listOf(3, 1, 5), rows.map { it.copies })
        assertTrue(rows.all { it.on && !it.edited })
        assertEquals(9, ManyPlan.labels(rows))
        assertEquals("Print 9 labels", ManyPlan.printButton(9))
        assertEquals("Print 1 label", ManyPlan.printButton(1))
        assertEquals("Nothing to print", ManyPlan.printButton(0))
    }

    @Test fun `a row that found more than five says so`() {
        val rows = ManyPlan.rows(items)
        assertEquals(12, rows[2].found)
        assertEquals("12 found; 5 copies is the most per print", ManyPlan.foundNote(rows[2]))
        assertNull(ManyPlan.foundNote(rows[0]))
    }

    @Test fun `a row switched off or left without a name prints nothing, and an edit is remembered`() {
        val rows = ManyPlan.rows(items)
        rows[0].on = false
        rows[1].name = "   "
        assertTrue(rows[1].edited)
        assertEquals(listOf(rows[2]), ManyPlan.printing(rows))
        assertEquals(5, ManyPlan.labels(rows))
        assertNull(ManyPlan.spec(rows[1], LocalDateTime.of(2026, 12, 20, 18, 0)))
    }

    @Test fun `a label spec is the dish with the photo's time, or the product with its Opened line and time, and the copies`() {
        val at = LocalDateTime.of(2026, 12, 20, 18, 5)
        val rows = ManyPlan.rows(items)
        val salsa = ManyPlan.spec(rows[0], at)!!
        assertEquals("Salsa Verde", salsa.getString("title"))
        assertEquals(listOf("Opened", "Sun - Dec 20", "6:05 PM"), (0 until 3).map { salsa.getJSONArray("lines").getString(it) })
        assertEquals(3, salsa.getInt("copies"))
        assertFalse(salsa.has("date"))
        val curry = ManyPlan.spec(rows[1], at)!!
        assertEquals("2026-12-20T18:05", curry.getString("date"))
        assertTrue(curry.getBoolean("show_time"))
        assertFalse(curry.has("lines"))
        assertEquals(1, ManyPlan.spec(rows[2], at, copies = 1)!!.getInt("copies"))
        // The kind switch in the review: an opened label keeps the time too, preview included.
        rows[1].opened = true
        val opened = ManyPlan.spec(rows[1], at, copies = 1)!!
        assertEquals(listOf("Opened", "Sun - Dec 20", "6:05 PM"), (0 until 3).map { opened.getJSONArray("lines").getString(it) })
        assertEquals("Opened + time", ManyPlan.kindText(true))
        assertEquals("Date + time", ManyPlan.kindText(false))
        assertTrue(ManyPlan.KIND_SPOKEN.contains("Opened with the time"))
        rows[1].opened = false
        rows[1].name = "  leftover \t  chili  "
        assertEquals("leftover chili", ManyPlan.spec(rows[1], at)!!.getString("title"))
        rows[1].name = "x".repeat(60)
        assertEquals(40, ManyPlan.spec(rows[1], at)!!.getString("title").length)
    }

    @Test fun `with the printer on the run always goes, with it off only what fits in the kept queue`() {
        assertNull(ManyPlan.fit(12, held = 0, printerOff = false))
        assertNull(ManyPlan.fit(4, held = 6, printerOff = true))
        assertEquals("Turn the printer on first: Fridge Labels keeps 7 labels and has room for 3 more", ManyPlan.fit(4, held = 7, printerOff = true))
        assertEquals("Turn the printer on first: Fridge Labels already keeps 10 labels, its most", ManyPlan.fit(1, held = 10, printerOff = true))
        assertEquals("Turn the printer on first: Fridge Labels keeps 1 label and has room for 9 more", ManyPlan.fit(10, held = 1, printerOff = true))
        assertNull(ManyPlan.fit(0, held = 10, printerOff = true))
    }

    @Test fun `a label kept part way stops the run when the rest would not fit, or the printer needs fixing`() {
        val off = LabelOutcome.Held(auto = true, reason = "Printer not found")
        assertNull(ManyPlan.afterHeld(off, rest = 3, heldNow = 1))
        assertEquals("Turn the printer on first: Fridge Labels keeps 8 labels and has room for 2 more", ManyPlan.afterHeld(off, rest = 3, heldNow = 8))
        assertNull(ManyPlan.afterHeld(off, rest = 0, heldNow = 10))
        val lid = LabelOutcome.Held(auto = false, reason = "The printer's lid is open")
        assertEquals("The printer's lid is open: fix that, then print the rest", ManyPlan.afterHeld(lid, rest = 2, heldNow = 1))
        assertNull(ManyPlan.afterHeld(lid, rest = 0, heldNow = 1))
    }

    @Test fun `each row says how its print went, and the run is summed up`() {
        assertEquals("Printed", ManyPlan.result(LabelOutcome.Printed))
        assertEquals("Kept: prints once the printer is on", ManyPlan.result(LabelOutcome.Held(true, "Printer not found")))
        assertEquals("Kept: Roll ran out, tap Retry in Fridge Labels", ManyPlan.result(LabelOutcome.Held(false, "Roll ran out")))
        assertEquals("Not printed: Busy", ManyPlan.result(LabelOutcome.Failed("Busy")))
        assertEquals(
            "1 printed, 1 still printing, 1 kept, 1 failed, 2 not sent",
            ManyPlan.summary(listOf(LabelOutcome.Printed, LabelOutcome.Pending, LabelOutcome.Held(true, "x"), LabelOutcome.Failed("y")), 2),
        )
        assertEquals("Nothing printed", ManyPlan.summary(emptyList(), 0))
    }

    @Test fun `after a label still printing, the run asks again how many labels Fridge Labels keeps`() {
        val kept = LabelOutcome.Held(true, "Printer not found")
        assertTrue(ManyPlan.recheck(kept, stillPrinting = 0, rest = 2))
        assertTrue(ManyPlan.recheck(LabelOutcome.Pending, stillPrinting = 1, rest = 2))
        assertTrue(ManyPlan.recheck(LabelOutcome.Failed("x"), stillPrinting = 1, rest = 2))
        // A printed label shows the printer is on.
        assertFalse(ManyPlan.recheck(LabelOutcome.Printed, stillPrinting = 1, rest = 2))
        assertFalse(ManyPlan.recheck(LabelOutcome.Failed("x"), stillPrinting = 0, rest = 2))
        assertFalse(ManyPlan.recheck(kept, stillPrinting = 1, rest = 0))
    }

    @Test fun `labels still printing count until a printed or kept answer shows they ended`() {
        assertEquals(1, ManyPlan.inFlight(LabelOutcome.Pending, 0))
        assertEquals(2, ManyPlan.inFlight(LabelOutcome.Pending, 1))
        assertEquals(2, ManyPlan.inFlight(LabelOutcome.Failed("Busy: 3 labels are already waiting"), 2))
        assertEquals(0, ManyPlan.inFlight(LabelOutcome.Printed, 2))
        assertEquals(0, ManyPlan.inFlight(LabelOutcome.Held(true, "x"), 2))
        // Fridge Labels' count and what it is still printing; without an answer, every label that came back still printing, as kept.
        assertEquals(ManyPlan.Queue(9, 1), ManyPlan.queueNow(asked = 9, counted = 1, stillPrinting = 1, inFlight = 1))
        assertEquals(ManyPlan.Queue(0, 0), ManyPlan.queueNow(asked = 0, counted = 1, stillPrinting = 1, inFlight = 0))
        assertEquals(ManyPlan.Queue(3, 0), ManyPlan.queueNow(asked = null, counted = 1, stillPrinting = 2, inFlight = 1))
    }

    @Test fun `a label still printing that is kept later counts toward the queue, so the run does not overfill it`() {
        // Given: the run counted 8 kept labels and has 2 left, and a label that came back still
        // printing earlier was kept as well, so Fridge Labels' status says 9. Only 1 more fits.
        val kept = LabelOutcome.Held(true, "Printer not found")
        val queue = ManyPlan.queueNow(asked = 9, counted = 8, stillPrinting = 1, inFlight = 0)
        assertEquals("Turn the printer on first: Fridge Labels keeps 9 labels and has room for 1 more", ManyPlan.afterOutcome(kept, rest = 2, queue = queue))
        // With the run's own count, both would have been sent: 11 for a queue of 10.
        assertNull(ManyPlan.afterOutcome(kept, rest = 2, queue = ManyPlan.Queue(8, 0)))
        assertEquals("The printer's lid is open: fix that, then print the rest", ManyPlan.afterOutcome(LabelOutcome.Held(false, "The printer's lid is open"), rest = 2, queue = ManyPlan.Queue(1, 0)))
    }

    @Test fun `while a label is still printing, only the next one has to fit, and a printed label lets the run go on`() {
        // A slow label with the printer on and nothing kept: the long rest of the run goes on.
        assertNull(ManyPlan.afterOutcome(LabelOutcome.Pending, rest = 12, queue = ManyPlan.Queue(0, 1)))
        assertNull(ManyPlan.afterOutcome(LabelOutcome.Pending, rest = 3, queue = ManyPlan.Queue(8, 1)))
        assertEquals(
            "Fridge Labels keeps 9 labels and is still printing 1, as many as it holds: print the rest once those are out",
            ManyPlan.afterOutcome(LabelOutcome.Pending, rest = 1, queue = ManyPlan.Queue(9, 1)),
        )
        assertEquals("Fridge Labels is still printing 10, as many as it holds: print the rest once those are out", ManyPlan.full(ManyPlan.Queue(0, 10)))
        assertEquals("Fridge Labels keeps 1 label and is still printing 9, as many as it holds: print the rest once those are out", ManyPlan.full(ManyPlan.Queue(1, 9)))
        assertNull(ManyPlan.afterOutcome(LabelOutcome.Printed, rest = 5, queue = ManyPlan.Queue(9, 1)))
        // Earlier labels still waiting: every later one would be refused as Busy too.
        assertEquals(ManyPlan.BUSY, ManyPlan.afterOutcome(LabelOutcome.Failed("Busy: 3 labels are already waiting"), rest = 4, queue = ManyPlan.Queue(0, 3)))
        assertNull(ManyPlan.afterOutcome(LabelOutcome.Failed("Not printed"), rest = 4, queue = ManyPlan.Queue(0, 1)))
    }

    @Test fun `a print still going is not counted as printed`() {
        assertEquals("Sent, still printing", ManyPlan.result(LabelOutcome.Pending))
        assertEquals("2 still printing", ManyPlan.summary(listOf(LabelOutcome.Pending, LabelOutcome.Pending), 0))
        assertEquals("1 printed, 1 still printing", ManyPlan.summary(listOf(LabelOutcome.Pending, LabelOutcome.Printed), 0))
    }

    @Test fun `previews ask Fridge Labels not to keep them, and leave the print spec alone`() {
        val spec = ManyPlan.spec(ManyRow(1, "Salsa", opened = true, copies = 2, on = true, box = null), LocalDateTime.of(2026, 12, 20, 9, 30), copies = 1)!!
        val asked = FridgeLabels.previewSpec(spec)
        assertFalse(asked.getBoolean("keep"))
        assertEquals("Salsa", asked.getString("title"))
        assertEquals(1, asked.getInt("copies"))
        assertFalse(spec.has("keep"))
    }

    @Test fun `Fridge Labels' status gives its paired printer and kept labels`() {
        assertEquals(FridgeLabels.Status(paired = true, held = 3), FridgeLabels.parseStatus("""{"paired":true,"printer":"B1","busy":false,"held":"Printer not found","held_count":3}"""))
        assertEquals(FridgeLabels.Status(paired = false, held = 0), FridgeLabels.parseStatus("""{"paired":false,"held":null}"""))
        assertNull(FridgeLabels.parseStatus("""{"ok":true}"""))
        assertNull(FridgeLabels.parseStatus("nope"))
        assertNull(FridgeLabels.parseStatus(null))
    }

    @Test fun `a finding failure gives the reason, short, and says nothing printed`() {
        assertEquals("Could not find the items (timeout). Nothing printed", PrintStops.findingFailed("timeout"))
        assertEquals("Could not find the items. Nothing printed", PrintStops.findingFailed(null))
        assertNotNull(PrintStops.NOTHING_FOUND)
    }
}
