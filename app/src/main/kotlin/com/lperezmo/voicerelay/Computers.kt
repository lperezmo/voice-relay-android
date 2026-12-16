package com.lperezmo.voicerelay

import org.json.JSONArray
import org.json.JSONObject
import java.net.URI
import java.net.URLDecoder
import java.security.MessageDigest

/**
 * A computer paired for "type on a computer": it runs the Voice Relay receiver
 * (the `computer/` folder of the repository), which types what the phone sends
 * wherever the cursor is. [token] is the receiver's secret and [fingerprint] the
 * SHA-256 of its certificate, which is the only one the phone accepts.
 */
data class Computer(
    val name: String,
    val host: String,
    val ip: String,
    val port: Int,
    val token: String,
    val fingerprint: String,
) {
    /** Where to try it, in order: the address it had when paired, then its name on the network. */
    fun urls(path: String): List<String> =
        listOf(ip, host).filter { it.isNotBlank() }.distinct().map { "https://${if (':' in it) "[$it]" else it}:$port$path" }
}

/** The paired computers and the texts about them. Free of Android, so it is unit tested. */
object Computers {
    const val SCHEME = "voicerelay"
    const val LINK_HOST = "computer"

    /** A pairing link, as the receiver's `setup` prints it, or null when [link] is not a valid one. */
    fun parseLink(link: String?): Computer? {
        val uri = try { URI(link?.trim() ?: return null) } catch (_: Exception) { return null }
        if (!SCHEME.equals(uri.scheme, ignoreCase = true) || !LINK_HOST.equals(uri.host, ignoreCase = true)) return null
        val query = (uri.rawQuery ?: return null).split('&').mapNotNull { pair ->
            val at = pair.indexOf('=')
            if (at <= 0) null else try {
                URLDecoder.decode(pair.substring(0, at), "UTF-8") to URLDecoder.decode(pair.substring(at + 1), "UTF-8")
            } catch (_: Exception) { null }
        }.toMap()
        val computer = Computer(
            name = query["name"]?.trim()?.take(40) ?: "",
            host = query["host"]?.trim() ?: "",
            ip = query["ip"]?.trim() ?: "",
            port = query["port"]?.toIntOrNull() ?: 0,
            token = query["token"] ?: "",
            fingerprint = query["fp"]?.lowercase() ?: "",
        )
        return computer.takeIf(::valid)
    }

    private val ADDRESS = Regex("[A-Za-z0-9.:-]{1,253}")
    private val FINGERPRINT = Regex("[0-9a-f]{64}")
    private val TOKEN = Regex("[A-Za-z0-9_-]{20,200}")

    private fun valid(c: Computer): Boolean =
        c.name.isNotBlank() && c.port in 1..65535 && TOKEN.matches(c.token) && FINGERPRINT.matches(c.fingerprint) &&
            (c.host.isNotBlank() || c.ip.isNotBlank()) &&
            (c.host.isBlank() || ADDRESS.matches(c.host)) && (c.ip.isBlank() || ADDRESS.matches(c.ip))

    fun toJson(list: List<Computer>): String = JSONArray().apply {
        for (c in list) put(
            JSONObject().put("name", c.name).put("host", c.host).put("ip", c.ip).put("port", c.port)
                .put("token", c.token).put("fp", c.fingerprint)
        )
    }.toString()

    /** Anything unreadable is dropped rather than thrown: the computer is paired again. */
    fun fromJson(json: String): List<Computer> = try {
        val array = JSONArray(json)
        (0 until array.length()).mapNotNull { i ->
            val o = array.getJSONObject(i)
            Computer(o.getString("name"), o.getString("host"), o.getString("ip"), o.getInt("port"), o.getString("token"), o.getString("fp"))
                .takeIf(::valid)
        }
    } catch (_: Exception) {
        emptyList()
    }

    /** [list] with [computer] added; pairing the same computer again replaces it. */
    fun add(list: List<Computer>, computer: Computer): List<Computer> =
        list.filter { it.fingerprint != computer.fingerprint } + computer

    fun remove(list: List<Computer>, fingerprint: String): List<Computer> = list.filter { it.fingerprint != fingerprint }

    /** The computer dictation goes to, or null for this phone. [typeOn] is a fingerprint, or blank. */
    fun target(list: List<Computer>, typeOn: String): Computer? = list.firstOrNull { it.fingerprint == typeOn }

    /** The next choice for the Quick Settings tile: this phone (blank), then each computer, then the phone again. */
    fun next(list: List<Computer>, typeOn: String): String {
        val at = list.indexOfFirst { it.fingerprint == typeOn }
        return list.getOrNull(at + 1)?.fingerprint ?: ""
    }

    /**
     * The stops of the target track, in order: this phone (null) first, then each paired computer
     * that answers right now ([reachable], by fingerprint). The computer dictation goes to now
     * stays even when it has stopped answering, so the way back to the phone is always there.
     */
    fun options(list: List<Computer>, reachable: Set<String>, typeOn: String): List<Computer?> =
        listOf<Computer?>(null) + list.filter { it.fingerprint in reachable || it.fingerprint == typeOn }

    /** Whether the target pill shows: only when there is somewhere other than the phone to pick. */
    fun pillShown(list: List<Computer>, reachable: Set<String>, typeOn: String): Boolean =
        options(list, reachable, typeOn).size > 1

    /**
     * The short name on the target pill and its track: "Laptop" or "Desktop" when the computer's
     * name says so, else the name itself cut to fit, and "Phone" for this phone.
     */
    fun pillLabel(target: Computer?): String {
        val name = target?.name ?: return "Phone"
        return when {
            name.contains("laptop", ignoreCase = true) -> "Laptop"
            name.contains("desktop", ignoreCase = true) -> "Desktop"
            name.length <= PILL_LABEL_MAX -> name
            else -> name.take(PILL_LABEL_MAX - 2) + ".."
        }
    }

    const val PILL_LABEL_MAX = 10

    /** The bubble after the target changes. */
    fun nowTyping(target: Computer?): String = if (target == null) "Dictation types on this phone" else "Dictation types on ${target.name}"

    const val NOTHING_ANSWERS = "No computer is answering right now"

    fun typeBody(text: String): String = JSONObject().put("text", text).toString()

    /**
     * How long to wait for the receiver to answer a send of [chars] characters. It answers only
     * once it has typed them all, and a letter the computer's layout lacks takes it tens of
     * desktop calls (each key press also checks the lock), so a fixed wait would call a long
     * dictation that did get typed a failure.
     */
    fun typeTimeoutMs(chars: Int): Long =
        (TYPE_WAIT_BASE_MS + chars.coerceAtLeast(0).toLong() * TYPE_WAIT_PER_CHAR_MS).coerceAtMost(TYPE_WAIT_MAX_MS)

    const val TYPE_WAIT_BASE_MS = 30_000L
    const val TYPE_WAIT_PER_CHAR_MS = 200L
    const val TYPE_WAIT_MAX_MS = 20 * 60_000L

    /** Whether [der], the certificate a server showed, is the paired computer's. */
    fun matches(fingerprint: String, der: ByteArray): Boolean {
        val shown = MessageDigest.getInstance("SHA-256").digest(der).joinToString("") { "%02x".format(it) }
        return MessageDigest.isEqual(shown.toByteArray(), fingerprint.lowercase().toByteArray())
    }

    // --- Texts ---

    const val THIS_PHONE = "This phone"

    fun typed(name: String): String = "Typed on $name"

    fun unreachable(name: String): String = "Could not reach $name. Is it on, and on the same Wi-Fi?"

    /** The text went out but no answer came back: it may be typed there, in full or in part. */
    fun unconfirmed(name: String): String = "$name did not confirm the typing. Check what landed there before pasting"

    /** What to say when the receiver answered with an error. */
    fun failure(code: Int, name: String): String = when (code) {
        401 -> "$name no longer accepts this phone. Pair it again"
        423 -> "$name is locked. Unlock it to type there"
        503 -> "$name has no desktop open to type into"
        else -> "$name answered with an error ($code)"
    }

    const val COPIED_INSTEAD = "Copied to the clipboard instead"

    /** A target picked from a track left open as the phone locked. */
    const val UNLOCK_TO_SWITCH = "Unlock to change where dictation goes"

    /** Dictation for computer [name] was sent while the phone was locked. */
    fun lockedCopied(name: String): String = "Phone locked, so copied to clipboard, not typed on $name"

    /** The "Dictation types on" row. */
    fun typeOnRow(list: List<Computer>, typeOn: String): String = when {
        list.isEmpty() -> "This phone. Add a computer below to type there instead."
        else -> target(list, typeOn)?.let { "${it.name}: what you dictate is typed where its cursor is" } ?: THIS_PHONE
    }

    const val ADD_ROW = "Run the Voice Relay receiver on a computer, then scan its code or paste its pairing link here."

    const val CARD_NOTE = "Your words go straight from this phone to the computer over your own network, encrypted. " +
        "Both must be on the same Wi-Fi. While a paired computer is on and answering, a pill " +
        "under the mic shows where dictation goes: tap it, then draw a V on its track to Phone or the computer. " +
        "The ring turns violet while a computer is chosen."

    fun removeRow(list: List<Computer>): String = list.joinToString(", ") { it.name }

    fun confirmAdd(c: Computer): String =
        "Add ${c.name} (${c.ip.ifBlank { c.host }})?\n\nWhat you dictate can then be sent to it and typed there. " +
            "Only add a computer you set up yourself."
}
