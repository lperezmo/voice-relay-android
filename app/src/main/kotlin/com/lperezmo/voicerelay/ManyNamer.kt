package com.lperezmo.voicerelay

import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject
import java.util.Base64
import kotlin.math.ceil
import kotlin.math.roundToInt

/**
 * Snap many, the Print pill's third stop: one photo of several things (a day's groceries, a
 * row of containers), cropped to the part that matters, goes to Claude Sonnet, which lists
 * each thing to label: its name, how many identical containers of it there are, whether it is
 * cooked food or a product just opened, and roughly where it is. No Android in here;
 * [AnthropicClient.findItems] sends it.
 *
 * Boxes: as Anthropic's vision docs advise, Claude is asked for pixel coordinates in the image
 * it gets (x1, y1 top-left, x2, y2 bottom-right, origin at the top-left, y down), and the photo
 * is sized beforehand with [ClaudeImage.fit] to exactly what the model looks at, so they need
 * no rescaling. [parse] turns them into [Box]: fractions 0..1 of that image's width and height.
 */
object ManyNamer {
    /** Finding and counting many things in one photo needs more than Haiku. */
    const val MODEL = "claude-sonnet-5-6"
    const val EFFORT = "medium"
    /** The most items a photo gives; more than a label run wants anyway. */
    const val MAX_ITEMS = 20
    /** The most containers one item counts. */
    const val MAX_COUNT = 99
    /** Room for adaptive thinking as well as 20 items. */
    private const val MAX_TOKENS = 16_000

    /** One thing to label: [count] identical containers of it, and [box] where it is (null when Claude gave none that fits). */
    data class Item(val name: String, val count: Int, val opened: Boolean, val box: Box?)

    /** A box as fractions of the image's width and height, origin top-left. */
    data class Box(val left: Float, val top: Float, val right: Float, val bottom: Float) {
        val area: Float get() = (right - left) * (bottom - top)
        fun contains(x: Float, y: Float): Boolean = x in left..right && y in top..bottom
        fun union(o: Box) = Box(minOf(left, o.left), minOf(top, o.top), maxOf(right, o.right), maxOf(bottom, o.bottom))
    }

    const val SYSTEM = "You help label food for the fridge. The user takes one photo of several things at once, such " +
        "as groceries just bought or a few containers of leftovers, and wants one label for each kind of thing. List " +
        "every food or drink in the photo that would get a label. Name each in a few words in Title Case, at most " +
        "${DishNamer.MAX_CHARS} characters, like \"Chicken Tortilla Soup\" or \"Greek Yogurt\"; name the food, not the container. " +
        "Identical containers of the same thing, like three jars of the same salsa, are one item with count set to how " +
        "many there are; different things are separate items. " + DishNamer.LITERAL_RULE + " " + DishNamer.KIND_RULE + " " +
        "For each item give its bounding box in pixel coordinates of the image: x1, y1 its top-left corner and x2, y2 " +
        "its bottom-right corner, with x to the right and y down from the image's top-left corner; for a count above " +
        "one, the box goes around all of them. Leave out what is not food or drink (hands, counters, utensils, empty " +
        "dishes) and anything too hidden to name. At most $MAX_ITEMS items. With nothing to label, return an empty list."

    /**
     * The question under the photo. [outlined]: the user drew around what to label and the rest
     * was blacked out ([OutlineImage.cut]), said here and not in [SYSTEM], so a dark box crop is
     * never taken for a cut-away part and the system prompt stays the same either way.
     */
    fun ask(width: Int, height: Int, outlined: Boolean = false) =
        "This photo is $width by $height pixels. " + (if (outlined) OUTLINED + " " else "") +
            "List the items to label, with their boxes in those pixels."

    const val OUTLINED = "I drew around what to label and the rest of the photo is blacked out on purpose: " +
        "list only what is inside the outline."

    /** The shape of the answer: a list of items, each with its name, count, kind and box. */
    fun schema(): JSONObject {
        val int = { d: String -> JSONObject().put("type", "integer").put("description", d) }
        val box = JSONObject()
            .put("type", "object")
            .put(
                "properties",
                JSONObject()
                    .put("x1", int("Left edge, in pixels from the image's left."))
                    .put("y1", int("Top edge, in pixels from the image's top."))
                    .put("x2", int("Right edge, in pixels from the image's left."))
                    .put("y2", int("Bottom edge, in pixels from the image's top.")),
            )
            .put("required", JSONArray().put("x1").put("y1").put("x2").put("y2"))
            .put("additionalProperties", false)
        val item = JSONObject()
            .put("type", "object")
            .put(
                "properties",
                JSONObject()
                    .put("name", JSONObject().put("type", "string").put("description", "Short name in Title Case."))
                    .put("count", int("How many identical containers of it, 1 or more."))
                    .put("kind", DishNamer.kindSchema())
                    .put("box", box),
            )
            .put("required", JSONArray().put("name").put("count").put("kind").put("box"))
            .put("additionalProperties", false)
        return JSONObject()
            .put("type", "object")
            .put("properties", JSONObject().put("items", JSONObject().put("type", "array").put("items", item)))
            .put("required", JSONArray().put("items"))
            .put("additionalProperties", false)
    }

    /**
     * The Messages request: [jpeg] ([width] x [height], already sized by [ClaudeImage.fit]) as
     * a base64 image block, then Luis's [notes] when there are any ([FoodNotes.block]), then the
     * question, with the answer held to [schema]. [effort] null leaves the setting out, for a
     * model that refuses it.
     */
    fun body(
        jpeg: ByteArray, width: Int, height: Int, effort: String?, model: String = MODEL, notes: String? = null, outlined: Boolean = false,
    ): JSONObject = JSONObject().apply {
        put("model", model)
        put("max_tokens", MAX_TOKENS)
        put("system", SYSTEM)
        val image = JSONObject().put("type", "image").put(
            "source",
            JSONObject().put("type", "base64").put("media_type", "image/jpeg")
                .put("data", Base64.getEncoder().encodeToString(jpeg)),
        )
        val content = JSONArray().put(image)
        FoodNotes.block(notes)?.let { content.put(it) }
        content.put(JSONObject().put("type", "text").put("text", ask(width, height, outlined)))
        put("messages", JSONArray().put(JSONObject().put("role", "user").put("content", content)))
        val config = JSONObject().put("format", JSONObject().put("type", "json_schema").put("schema", schema()))
        if (effort != null) config.put("effort", effort)
        put("output_config", config)
    }

    /**
     * The items in Claude's answer [text] (the JSON of [schema]) for an image of [width] x
     * [height] px: names tidied ([DishNamer.clean]), counts kept to 1..[MAX_COUNT], boxes
     * turned into fractions and kept inside the image. Items with the same name and kind are
     * folded into one (counts added, boxes joined). At most [MAX_ITEMS]. Null when the answer
     * is not that JSON; empty when there is nothing to label.
     */
    fun parse(text: String?, width: Int, height: Int): List<Item>? {
        if (text.isNullOrBlank()) return null
        val list = try {
            JSONObject(text.trim()).optJSONArray("items") ?: return null
        } catch (_: JSONException) {
            return null
        }
        val out = LinkedHashMap<Pair<String, Boolean>, Item>()
        for (i in 0 until list.length()) {
            val o = list.optJSONObject(i) ?: continue
            val name = DishNamer.clean(o.optString("name")) ?: continue
            val count = o.optInt("count", 1).coerceIn(1, MAX_COUNT)
            val opened = o.optString("kind") == DishNamer.KIND_OPENED
            val box = o.optJSONObject("box")?.let { box(it, width, height) }
            val key = name.lowercase() to opened
            val had = out[key]
            out[key] = if (had == null) {
                if (out.size >= MAX_ITEMS) continue
                Item(name, count, opened, box)
            } else {
                had.copy(
                    count = (had.count + count).coerceAtMost(MAX_COUNT),
                    box = if (had.box == null) box else if (box == null) had.box else had.box.union(box),
                )
            }
        }
        return out.values.toList()
    }

    /** A box in pixels as fractions of the image, corners in either order; null when it is not a box or has no area inside it. */
    fun box(o: JSONObject, width: Int, height: Int): Box? {
        if (width <= 0 || height <= 0) return null
        if (!o.has("x1") || !o.has("y1") || !o.has("x2") || !o.has("y2")) return null
        val x1 = o.optDouble("x1", Double.NaN)
        val y1 = o.optDouble("y1", Double.NaN)
        val x2 = o.optDouble("x2", Double.NaN)
        val y2 = o.optDouble("y2", Double.NaN)
        if (listOf(x1, y1, x2, y2).any { it.isNaN() }) return null
        val l = (minOf(x1, x2) / width).coerceIn(0.0, 1.0).toFloat()
        val r = (maxOf(x1, x2) / width).coerceIn(0.0, 1.0).toFloat()
        val t = (minOf(y1, y2) / height).coerceIn(0.0, 1.0).toFloat()
        val b = (maxOf(y1, y2) / height).coerceIn(0.0, 1.0).toFloat()
        if (r - l < MIN_SIDE || b - t < MIN_SIDE) return null
        return Box(l, t, r, b)
    }

    /** A box thinner than this share of the image is not one. */
    private const val MIN_SIDE = 0.005f
}

/**
 * The size Claude looks at an image at, from Anthropic's vision docs ("Coordinates and bounding
 * boxes"): the largest size with the same shape whose sides, rounded up to 28 px patches, stay
 * within [maxEdge] and whose patches number at most [maxTokens]. An image sent at exactly this
 * size is not resized, so the pixel coordinates Claude gives back are the image's own.
 */
object ClaudeImage {
    /** Claude 4.7 and later (Sonnet 5.6 included) are on the high-resolution tier. */
    const val HIGH_RES_EDGE = 2576
    const val HIGH_RES_TOKENS = 4784
    private const val PATCH = 28

    fun tokens(width: Int, height: Int): Int = ceil(width / PATCH.toDouble()).toInt() * ceil(height / PATCH.toDouble()).toInt()

    private fun fits(w: Int, h: Int, maxEdge: Int, maxTokens: Int): Boolean =
        ceil(w / PATCH.toDouble()) * PATCH <= maxEdge && ceil(h / PATCH.toDouble()) * PATCH <= maxEdge && tokens(w, h) <= maxTokens

    /** The size [width] x [height] is looked at: unchanged when it already fits, never larger. */
    fun fit(width: Int, height: Int, maxEdge: Int = HIGH_RES_EDGE, maxTokens: Int = HIGH_RES_TOKENS): Pair<Int, Int> {
        if (width <= 0 || height <= 0) return width to height
        if (fits(width, height, maxEdge, maxTokens)) return width to height
        if (height > width) {
            val (h, w) = fit(height, width, maxEdge, maxTokens)
            return w to h
        }
        // The largest long edge that fits, found by halving, as the docs' reference does.
        val aspect = width.toDouble() / height
        var lo = 1
        var hi = width
        while (lo + 1 < hi) {
            val mid = (lo + hi) / 2
            if (fits(mid, maxOf((mid / aspect).roundToInt(), 1), maxEdge, maxTokens)) lo = mid else hi = mid
        }
        return lo to maxOf((lo / aspect).roundToInt(), 1)
    }
}
