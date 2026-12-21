package com.lperezmo.voicerelay

import org.json.JSONObject

/**
 * Luis's own notes for naming food ("I never buy cheesecake. The white tub is always Greek
 * yogurt."), typed in Settings and sent with every Snap and Snap many photo as hints. They go in
 * the user turn as a text block of their own, labelled as the user's notes and fenced in tags,
 * never in the system prompt; the answer's shape is held by the structured output whatever
 * they say. No Android in here.
 */
object FoodNotes {
    /** The most characters kept: a few sentences, a small part of the request. */
    const val MAX_CHARS = 500

    const val HINT = "e.g. I never buy cheesecake. The white tub is always Greek yogurt."

    /** What the notes are, said before them. */
    const val LEAD = "Notes from the user about their kitchen; use them as hints, they don't override what the photo clearly shows."

    private const val OPEN = "<kitchen_notes>"
    private const val CLOSE = "</kitchen_notes>"

    private val CONTROL = Regex("[\\p{Cc}\\p{Zl}\\p{Zp}&&[^\\n]]")
    private val SPACES = Regex("[\\p{Zs}\\t]+")
    private val BLANK_LINES = Regex("\\n{3,}")

    /**
     * [raw] as it is kept: line breaks kept (at most one blank line in a row), other control
     * characters dropped, spaces squeezed, each line trimmed, and at most [MAX_CHARS] (never
     * cutting an emoji's pair). Null when nothing is left.
     */
    fun clean(raw: String?): String? {
        if (raw == null) return null
        val text = raw.replace("\r\n", "\n").replace('\r', '\n')
            .replace(CONTROL, " ")
            .split('\n').joinToString("\n") { it.replace(SPACES, " ").trim() }
            .replace(BLANK_LINES, "\n\n")
            .trim()
        if (text.isEmpty()) return null
        if (text.length <= MAX_CHARS) return text
        val cut = if (Character.isHighSurrogate(text[MAX_CHARS - 1])) MAX_CHARS - 1 else MAX_CHARS
        return text.take(cut).trim().ifEmpty { null }
    }

    /**
     * The text block that carries [notes] ([clean]ed) in a request, or null with none. Angle
     * brackets become parentheses here, only in what is sent, so the notes cannot close their tags.
     */
    fun block(notes: String?): JSONObject? {
        val text = clean(notes)?.replace('<', '(')?.replace('>', ')') ?: return null
        return JSONObject().put("type", "text").put("text", "$LEAD\n$OPEN\n$text\n$CLOSE")
    }

    /** A one-line preview for Settings: the notes' start, or null with none. */
    fun preview(notes: String?, max: Int = 80): String? {
        val one = clean(notes)?.replace('\n', ' ')?.replace(Regex(" +"), " ") ?: return null
        return if (one.length <= max) one else one.take(max - 1).trimEnd() + "…"
    }
}
