package com.lperezmo.voicerelay

import org.json.JSONArray
import org.json.JSONObject

/** One dictation that was delivered: its final [text] and when ([at], epoch milliseconds). */
data class Dictation(val text: String, val at: Long)

/**
 * The recent-dictations list: the last [MAX] dictations, newest first, so a text that
 * landed in the wrong place (or nowhere) can be copied again or sent to a computer.
 * Off by default. Android-free; [RecentStore] keeps the list encrypted.
 */
object RecentDictations {
    const val MAX = 20

    /** Characters of a dictation shown on its line in the list. */
    const val PREVIEW_CHARS = 80

    /** [list] with [entry] first, cut to [MAX]. A blank text is not kept. */
    fun add(list: List<Dictation>, entry: Dictation): List<Dictation> =
        if (entry.text.isBlank()) list else (listOf(entry) + list).take(MAX)

    fun toJson(list: List<Dictation>): String = JSONArray().apply {
        for (d in list) put(JSONObject().put("text", d.text).put("at", d.at))
    }.toString()

    /** An unreadable list is an empty one. */
    fun fromJson(json: String): List<Dictation> = try {
        val array = JSONArray(json)
        (0 until array.length()).mapNotNull { i ->
            val o = array.getJSONObject(i)
            val text = o.optString("text")
            if (text.isBlank()) null else Dictation(text, o.optLong("at"))
        }.take(MAX)
    } catch (_: Exception) {
        emptyList()
    }

    /** One line for the list: line breaks become spaces, and a long text is cut with an ellipsis. */
    fun preview(text: String): String {
        val flat = text.replace(Regex("\\s+"), " ").trim()
        if (flat.length <= PREVIEW_CHARS) return flat
        var cut = flat.take(PREVIEW_CHARS)
        if (cut.last().isHighSurrogate()) cut = cut.dropLast(1)
        return cut.trimEnd() + "…"
    }

    /** Under the switch. */
    fun switchNote(on: Boolean): String =
        if (on) "On. The last $MAX dictations are kept on this phone, encrypted."
        else "Off. Nothing you dictate is kept after it is inserted."

    /** Under the row that opens the list. */
    fun listNote(count: Int): String = when (count) {
        0 -> "None yet"
        1 -> "1 dictation. Tap to copy it again."
        else -> "$count dictations. Tap to copy one again."
    }

    const val CARD_NOTE = "Only finished dictations are kept, never grammar fixes or timer requests. " +
        "Turning this off deletes the list."
}

/** The stored list. Every change is one read and one write under a lock shared by the service and the app. */
class RecentStore(private val secrets: SecretStore) {
    fun list(): List<Dictation> = synchronized(LOCK) { RecentDictations.fromJson(secrets.getRecent()) }

    fun add(text: String, at: Long) = synchronized(LOCK) {
        val now = RecentDictations.fromJson(secrets.getRecent())
        secrets.setRecent(RecentDictations.toJson(RecentDictations.add(now, Dictation(text, at))))
    }

    fun clear() = synchronized(LOCK) { secrets.setRecent("") }

    private companion object {
        val LOCK = Any()
    }
}
