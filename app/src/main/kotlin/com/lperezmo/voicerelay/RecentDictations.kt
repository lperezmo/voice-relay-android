package com.lperezmo.voicerelay

import org.json.JSONArray
import org.json.JSONObject

/**
 * One dictation that was delivered: its final [text] and when ([at], epoch milliseconds).
 * [locked]: it was sent from the lock screen, so it may not be the owner's and is never offered to a computer.
 */
data class Dictation(val text: String, val at: Long, val locked: Boolean = false)

/**
 * The recent-dictations list: the last [MAX] dictations, newest first, so a text that
 * landed in the wrong place (or nowhere) can be copied again or sent to a computer.
 * Off by default. Android-free; [RecentStore] keeps the list encrypted.
 */
object RecentDictations {
    const val MAX = 20

    /** Characters of a dictation shown on its line in the list. */
    const val PREVIEW_CHARS = 80

    /**
     * Characters kept in all: older dictations go first, so a few very long ones cannot
     * make the list slow to decrypt. The newest is always kept whole.
     */
    const val MAX_TOTAL_CHARS = 60_000

    /** [list] with [entry] first, cut to [MAX] and [MAX_TOTAL_CHARS]. A blank text is not kept. */
    fun add(list: List<Dictation>, entry: Dictation): List<Dictation> {
        if (entry.text.isBlank()) return list
        var chars = 0
        return (listOf(entry) + list).take(MAX).takeWhile { d ->
            chars += d.text.length
            d === entry || chars <= MAX_TOTAL_CHARS
        }
    }

    fun toJson(list: List<Dictation>): String = JSONArray().apply {
        for (d in list) put(JSONObject().put("text", d.text).put("at", d.at).put("locked", d.locked))
    }.toString()

    /** An unreadable list is an empty one. */
    fun fromJson(json: String): List<Dictation> = try {
        val array = JSONArray(json)
        (0 until array.length()).mapNotNull { i ->
            val o = array.getJSONObject(i)
            val text = o.optString("text")
            if (text.isBlank()) null else Dictation(text, o.optLong("at"), o.optBoolean("locked"))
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

    /** Over the text of a dictation sent from the lock screen. */
    const val LOCKED_NOTE = "Dictated while the phone was locked, so it cannot be typed on a computer from here."

    const val CARD_NOTE = "Only finished dictations are kept, never grammar fixes, timer requests or anything said into a password field. " +
        "Turning this off deletes the list."
}

/**
 * The stored list. Every change is one read and one write under a lock shared by the
 * service and the app, and the switch is read under the same lock, so a dictation that
 * finishes while the list is being turned off or emptied cannot be written back after it.
 */
class RecentStore(private val secrets: SecretStore, private val settings: AppSettings) {
    fun list(): List<Dictation> = synchronized(LOCK) { RecentDictations.fromJson(secrets.getRecent() ?: "") }

    /** Keeps [entry] if the list is on. False when it was not kept. */
    fun add(entry: Dictation): Boolean = synchronized(LOCK) {
        if (!settings.keepRecent) return false
        // Null: the list is there but could not be read just now. Tried once more before it is
        // written over, so one bad read does not cost the whole list.
        val stored = secrets.getRecent() ?: secrets.getRecent() ?: ""
        secrets.setRecent(RecentDictations.toJson(RecentDictations.add(RecentDictations.fromJson(stored), entry)))
        true
    }

    fun clear() = synchronized(LOCK) { secrets.setRecent("") }

    /** Turns the list off and deletes it, as one step. */
    fun turnOff() = synchronized(LOCK) {
        settings.keepRecent = false
        secrets.setRecent("")
    }

    private companion object {
        val LOCK = Any()
    }
}
