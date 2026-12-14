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
     * The target pill's tap: from a computer back to this phone (blank), and from the phone to
     * the computer used last ([last]), or the first one when that is gone. Blank with none paired.
     */
    fun flip(list: List<Computer>, typeOn: String, last: String): String = when {
        target(list, typeOn) != null -> ""
        else -> (target(list, last) ?: list.firstOrNull())?.fingerprint ?: ""
    }

    /** The target pill's long press: the next computer, skipping the phone. Blank with none paired. */
    fun nextComputer(list: List<Computer>, typeOn: String): String {
        if (list.isEmpty()) return ""
        val at = list.indexOfFirst { it.fingerprint == typeOn }
        return list[(at + 1) % list.size].fingerprint
    }

    /** The word on the target pill: the computer's name, cut to fit, or "Phone". */
    fun pillLabel(target: Computer?): String {
        val name = target?.name ?: return "Phone"
        return if (name.length <= PILL_LABEL_MAX) name else name.take(PILL_LABEL_MAX - 1) + "\u2026"
    }

    const val PILL_LABEL_MAX = 12

    /** The bubble after the target pill changes where dictation goes. */
    fun nowTyping(target: Computer?): String = if (target == null) "Dictation types on this phone" else "Dictation types on ${target.name}"

    fun typeBody(text: String): String = JSONObject().put("text", text).toString()

    /** Whether [der], the certificate a server showed, is the paired computer's. */
    fun matches(fingerprint: String, der: ByteArray): Boolean {
        val shown = MessageDigest.getInstance("SHA-256").digest(der).joinToString("") { "%02x".format(it) }
        return MessageDigest.isEqual(shown.toByteArray(), fingerprint.lowercase().toByteArray())
    }

    // --- Texts ---

    const val THIS_PHONE = "This phone"

    fun typed(name: String): String = "Typed on $name"

    fun unreachable(name: String): String = "Could not reach $name. Is it on, and on the same Wi-Fi?"

    /** What to say when the receiver answered with an error. */
    fun failure(code: Int, name: String): String = when (code) {
        401 -> "$name no longer accepts this phone. Pair it again"
        423 -> "$name is locked. Unlock it to type there"
        503 -> "$name has no desktop open to type into"
        else -> "$name answered with an error ($code)"
    }

    const val COPIED_INSTEAD = "Copied to the clipboard instead"

    /** The "Dictation types on" row. */
    fun typeOnRow(list: List<Computer>, typeOn: String): String = when {
        list.isEmpty() -> "This phone. Add a computer below to type there instead."
        else -> target(list, typeOn)?.let { "${it.name}: what you dictate is typed where its cursor is" } ?: THIS_PHONE
    }

    const val ADD_ROW = "Run the Voice Relay receiver on a computer, then scan its code or paste its pairing link here."

    const val CARD_NOTE = "Your words go straight from this phone to the computer over your own network, encrypted. " +
        "Both must be on the same Wi-Fi. Once a computer is paired, a pill under the mic " +
        "shows where dictation goes: tap it to switch between the phone and the computer, hold it for the next computer. " +
        "The ring turns violet while a computer is chosen."

    fun removeRow(list: List<Computer>): String = list.joinToString(", ") { it.name }

    fun confirmAdd(c: Computer): String =
        "Add ${c.name} (${c.ip.ifBlank { c.host }})?\n\nWhat you dictate can then be sent to it and typed there. " +
            "Only add a computer you set up yourself."
}
