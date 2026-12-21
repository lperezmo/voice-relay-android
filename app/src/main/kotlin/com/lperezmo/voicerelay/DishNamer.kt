package com.lperezmo.voicerelay

import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject
import java.util.Base64

/**
 * The Snap stop of the Print pill's track: a photo of the food goes to Claude Haiku, which names
 * the dish for a fridge label. This builds the request, reads the answer and tidies the name.
 * No Android in here; [AnthropicClient.nameDish] sends it.
 *
 * The answer is forced into JSON by a structured output (`output_config.format`):
 * {"food": true, "dish": "Chicken Tortilla Soup", "kind": "food"}, or food false when there is
 * none to name. Kind "opened" is a packaged product just opened (a jar, a sauce, a carton): its
 * label says "Opened" before the day and time ([FridgeLabels.openedLabel]).
 */
object DishNamer {
    /** Fast and cheap, and a dish name needs no more. */
    const val MODEL = "claude-haiku-5-5"
    /** The longest name sent to Fridge Labels, which wraps it on the label. */
    const val MAX_CHARS = 40
    /** Kept low, so the label prints a moment after the shot. */
    const val EFFORT = "low"
    /** A name is a few words; this leaves room for a little thinking too. */
    private const val MAX_TOKENS = 2_000

    /** How to tell a dish from a product just opened; shared with [ManyNamer]. */
    const val KIND_RULE = "Also pick the kind of label. Use \"opened\" for a store-bought packaged product that looks " +
        "newly opened or about to be opened, such as a condiment, sauce, dressing, jar, bottle, carton or tub: then the " +
        "name is the product itself, like \"Sriracha\", \"Dijon Mustard\" or \"Oat Milk\", with the brand only when it " +
        "is how people call it. Use \"food\" for anything cooked or prepared (a dish, leftovers, cut fruit, cooked rice), " +
        "and when unsure."

    /** Plain ingredient or prepared dish: the cheese that came back as "Cheesecake". Shared with [ManyNamer]. */
    const val LITERAL_RULE = "Some things could be either a plain ingredient or product or a prepared dish, like a " +
        "wedge of cheese or a slice of cheesecake, or a block of tofu or a tofu dish. Tell them apart by what you can " +
        "see: packaging, a wrapper, a rind, a crust, plating, cutlery. When still unsure, give the plainer, more " +
        "literal name."

    const val SYSTEM = "You name food for a label that goes on a container in the fridge. The user takes a photo " +
        "of the food, often in a pot, a pan, a bowl or a storage container. Give your best guess of what the dish " +
        "or food most likely is, as a short name of a few words in Title Case, at most $MAX_CHARS characters, " +
        "like \"Chicken Tortilla Soup\", \"Pad Thai\" or \"Cooked Rice\". Name the food, not the container, and " +
        "leave out words like \"leftover\" or \"homemade\". If the photo shows no food, drink or ingredient at all, " +
        "set food to false and dish to an empty string. " +
        LITERAL_RULE + " " + KIND_RULE

    /** The two kinds of label: a dish with the time it was made, or a product with the day it was opened. */
    const val KIND_FOOD = "food"
    const val KIND_OPENED = "opened"

    /** What Claude named: [name] for the label, and whether it is a product just [opened] rather than cooked or prepared food. */
    data class Named(val name: String, val opened: Boolean)

    const val ASK = "What food is this? Name it for the label."

    /** The shape of the answer: whether there is food, and its name. */
    fun schema(): JSONObject = JSONObject()
        .put("type", "object")
        .put(
            "properties",
            JSONObject()
                .put("food", JSONObject().put("type", "boolean").put("description", "False when the photo shows no food or drink."))
                .put("dish", JSONObject().put("type", "string").put("description", "The dish's short name in Title Case, or empty."))
                .put("kind", kindSchema()),
        )
        .put("required", JSONArray().put("food").put("dish").put("kind"))
        .put("additionalProperties", false)

    /** The kind of label, for this schema and [ManyNamer]'s. */
    fun kindSchema(): JSONObject = JSONObject().put("type", "string")
        .put("enum", JSONArray().put(KIND_FOOD).put(KIND_OPENED))
        .put("description", "food: cooked or prepared food. opened: a packaged product just opened.")

    /**
     * The Messages request: [jpeg] as a base64 image block, then Luis's [notes] when there are
     * any ([FoodNotes.block]), then the question, with the answer held to [schema]. [effort]
     * null leaves the setting out, for a model that refuses it.
     */
    fun body(jpeg: ByteArray, effort: String?, model: String = MODEL, notes: String? = null): JSONObject = JSONObject().apply {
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
        content.put(JSONObject().put("type", "text").put("text", ASK))
        put("messages", JSONArray().put(JSONObject().put("role", "user").put("content", content)))
        val config = JSONObject().put("format", JSONObject().put("type", "json_schema").put("schema", schema()))
        if (effort != null) config.put("effort", effort)
        put("output_config", config)
    }

    /**
     * The dish named in Claude's answer [text] (the JSON of [schema]), tidied by [clean], and
     * its kind (a missing or unknown kind is food); null when there is no food or no name.
     */
    fun parse(text: String?): Named? {
        if (text.isNullOrBlank()) return null
        val o = try {
            JSONObject(text.trim())
        } catch (_: JSONException) {
            return null
        }
        if (!o.optBoolean("food", false)) return null
        val name = clean(o.optString("dish")) ?: return null
        return Named(name, opened = o.optString("kind") == KIND_OPENED)
    }

    private val SMALL_WORDS = setOf("a", "an", "and", "as", "at", "for", "in", "of", "on", "or", "the", "to", "with", "de", "con", "y")
    private val INVISIBLE = Regex("[\\p{Cc}\\p{Cf}]")
    private val SPACES = Regex("\\s+")
    private const val TRIM = "\"'“”‘’`.,;:!?*-_ "

    /**
     * A name fit for a label: one line, no quotes or end punctuation, Title Case (small words
     * like "with" stay low after the first word; letters already capital, like "BBQ", stay),
     * at most [MAX_CHARS], cut at a word when it can be, and not on a small word. Null when
     * nothing is left.
     */
    fun clean(raw: String): String? {
        val one = raw.replace(INVISIBLE, " ").replace(SPACES, " ").trim().trim { it in TRIM }
        if (one.isEmpty()) return null
        val titled = one.split(' ').mapIndexed { i, word ->
            when {
                i > 0 && word.lowercase() in SMALL_WORDS -> word.lowercase()
                else -> word.replaceFirstChar { it.uppercaseChar() }
            }
        }.joinToString(" ")
        if (titled.length <= MAX_CHARS) return titled
        val cut = titled.take(MAX_CHARS + 1)
        val space = cut.lastIndexOf(' ')
        if (space < MAX_CHARS / 2) return titled.take(MAX_CHARS).trim { it in TRIM }.ifEmpty { null }
        // Cut at a word, and not left hanging on "with" or "and".
        val words = cut.take(space).split(' ').toMutableList()
        while (words.size > 1 && words.last().lowercase() in SMALL_WORDS) words.removeAt(words.lastIndex)
        return words.joinToString(" ").trim { it in TRIM }.ifEmpty { null }
    }
}
