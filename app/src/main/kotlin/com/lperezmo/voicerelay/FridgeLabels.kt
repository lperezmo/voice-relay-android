package com.lperezmo.voicerelay

import android.content.Context
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.util.Log
import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter
import java.time.temporal.ChronoUnit
import java.util.Locale
import java.util.concurrent.Executor
import java.util.concurrent.Executors

/**
 * What became of one label sent to Fridge Labels ([FridgeLabels.print]). [went] is true when
 * the label is on paper or on its way there: printed, kept by Fridge Labels (to print by itself or on Retry), or
 * still printing when Fridge Labels stopped waiting. Only a [Failed] label gives its print back
 * to the lock screen's count.
 */
sealed class LabelOutcome {
    open val went: Boolean get() = true

    data object Printed : LabelOutcome()

    /**
     * Fridge Labels kept the label. [auto]: the printer was off or not found, and it prints by
     * itself once the printer is turned on. Otherwise (lid open, roll out, stopped part way) it
     * waits for Retry in Fridge Labels, and [reason] (short, like [Failed]'s) says why.
     */
    data class Held(val auto: Boolean, val reason: String) : LabelOutcome() {
        /** The line for this kept label, [what] being "the label" or the dish in quotes. */
        fun line(what: String): String =
            if (auto) "Printer off: $what prints once it is on" else "$reason: $what is kept, tap Retry in Fridge Labels"
    }

    /** Fridge Labels was still printing when it stopped waiting; its notification tells how it ended. */
    data object Pending : LabelOutcome()

    /** Nothing will print. [reason] is short and fit for the line beside the button. */
    data class Failed(val reason: String) : LabelOutcome() {
        override val went: Boolean get() = false
    }
}

/**
 * Prints through Fridge Labels' ContentProvider, the way Phone Relay does:
 * `call("print", null, {"json": ...})` on content://[AUTHORITY]. The provider is guarded by
 * [PERMISSION], which Fridge Labels defines as signature|knownSigner and grants to apps signed
 * with a key it trusts, Voice Relay's release key among them. Android grants it at install
 * time only, so Voice Relay installed before a Fridge Labels that trusts it has to be
 * updated or installed over (not uninstalled, which deletes its keys) to get it.
 *
 * [print] waits for the printer's answer (up to about a minute), so it never runs on the main
 * thread; [printAsync] runs it on [worker] and answers on the main thread.
 */
object FridgeLabels {
    const val PKG = "com.lperezmo.fridgelabels"
    const val AUTHORITY = "com.lperezmo.fridgelabels.api"
    const val PERMISSION = "com.lperezmo.fridgelabels.permission.API"
    private const val TAG = "FridgeLabels"
    /** Lazy, so the plain JVM tests of the rest never touch Android's Uri. */
    private val API_URI: Uri by lazy { Uri.parse("content://$AUTHORITY") }

    const val NOT_INSTALLED = "Fridge Labels is not installed"
    const val NOT_ALLOWED = "Fridge Labels does not let Voice Relay print yet. Update Fridge Labels, then update Voice Relay or install it over itself (don't uninstall: that deletes its API keys)"
    const val NO_ANSWER = "Fridge Labels did not answer"

    /** Words of Fridge Labels' answer when it kept a label it could not print yet (its PrintService.finish). */
    private const val KEPT_WORDS = "label is kept"
    /** Words of that answer when the kept label also prints by itself once the printer is turned on. */
    private const val AUTO_WORDS = "prints by itself"
    /** The "The" of "The label is kept", left over at the end of the reason before it. */
    private val THE_AT_END = Regex("""(?i)\s*\bthe\s*$""")
    /** How much of Fridge Labels' own reason is shown beside the button. */
    private const val REASON_CHARS = 90
    private val STAMP: DateTimeFormatter = DateTimeFormatter.ofPattern("yyyy-MM-dd'T'HH:mm")
    /** Fridge Labels' date line, as its LabelLayout.dateLines writes it. */
    private val DAY: DateTimeFormatter = DateTimeFormatter.ofPattern("EEE - MMM d", Locale.US)
    /** Fridge Labels' time line, as its LabelLayout.dateLines writes it. */
    private val TIME: DateTimeFormatter = DateTimeFormatter.ofPattern("h:mm a", Locale.US)
    /** Spaces some locale data puts before AM/PM (a narrow no-break space), made plain as Fridge Labels does. */
    private val ODD_SPACES = Regex("[\\s\\u202F\\u00A0]")

    /** One print at a time, in the order asked; tests swap in a direct one. */
    @Volatile var worker: Executor = Executors.newSingleThreadExecutor()

    fun installed(context: Context): Boolean = try {
        context.packageManager.getPackageInfo(PKG, 0)
        true
    } catch (_: PackageManager.NameNotFoundException) {
        false
    }

    /** Whether Android gave Voice Relay Fridge Labels' print permission. */
    fun allowed(context: Context): Boolean = context.checkSelfPermission(PERMISSION) == PackageManager.PERMISSION_GRANTED

    /** Why a print cannot even be asked for right now, or null when it can. */
    fun notReady(context: Context): String? = when {
        !installed(context) -> NOT_INSTALLED
        !allowed(context) -> NOT_ALLOWED
        else -> null
    }

    /** A date label for now, with Fridge Labels' own settings (title style, time line), like the old broadcast. */
    fun dateLabel(): JSONObject = JSONObject().put("copies", 1)

    /**
     * A label titled [dish], dated [takenAt] (when the photo was taken) with its time line on.
     * The whole name goes: Fridge Labels shortens or wraps it to fit its label.
     */
    fun dishLabel(dish: String, takenAt: LocalDateTime): JSONObject = JSONObject()
        .put("title", dish)
        .put("date", takenAt.truncatedTo(ChronoUnit.MINUTES).format(STAMP))
        .put("show_time", true)
        .put("copies", 1)

    /**
     * A label titled [name] for a packaged product opened at [openedAt]: its lines, "Opened",
     * "Sun - Dec 20" and "1:48 PM" (Fridge Labels' own date and time wording), take the place of
     * its date and time lines. Three lines, not "Opened Sun - Dec 20" on one: Fridge Labels
     * wraps that one as "Opened Sun" / "- Dec 20", and on its own row "Opened" leaves the day
     * and time as large as on a dish label.
     */
    fun openedLabel(name: String, openedAt: LocalDateTime): JSONObject = JSONObject()
        .put("title", name)
        .put("lines", JSONArray().put(OPENED).put(dayLine(openedAt)).put(timeLine(openedAt)))
        .put("copies", 1)

    const val OPENED = "Opened"

    /** "Sun - Dec 20": Fridge Labels' date line ("EEE - MMM d", in English). */
    fun dayLine(at: LocalDateTime): String = at.format(DAY)

    /** "1:48 PM": Fridge Labels' time line ("h:mm a", in English, plain spaces). */
    fun timeLine(at: LocalDateTime): String = at.format(TIME).replace(ODD_SPACES, " ")

    /** The label for what Claude [named] in a photo taken at [takenAt]: a dish with its date and time, or a product with the day and time it was opened. */
    fun namedLabel(named: DishNamer.Named, takenAt: LocalDateTime): JSONObject =
        if (named.opened) openedLabel(named.name, takenAt) else dishLabel(named.name, takenAt)

    /** Asks Fridge Labels to print [spec] and waits for its answer. Blocking: never on the main thread. */
    fun print(context: Context, spec: JSONObject): LabelOutcome {
        notReady(context)?.let { return LabelOutcome.Failed(it) }
        val out = try {
            context.contentResolver.call(API_URI, "print", null, Bundle().apply { putString("json", spec.toString()) })
        } catch (_: SecurityException) {
            return LabelOutcome.Failed(NOT_ALLOWED)
        } catch (_: IllegalArgumentException) {
            // An authority nobody answers: uninstalled since the check above.
            return LabelOutcome.Failed(NOT_INSTALLED)
        } catch (e: Exception) {
            Log.w(TAG, "print failed: ${e.javaClass.simpleName}")
            return LabelOutcome.Failed(NO_ANSWER)
        }
        return outcome(out?.getString("json"), out?.getString("error"))
    }

    /** What Fridge Labels' `status` says that matters to a run of labels: a paired printer, and how many labels it keeps already. */
    data class Status(val paired: Boolean, val held: Int)

    /** Fridge Labels' `status` answer [json] read; null when it is not one. */
    fun parseStatus(json: String?): Status? {
        if (json == null) return null
        val o = try {
            JSONObject(json)
        } catch (_: JSONException) {
            return null
        }
        if (!o.has("paired")) return null
        return Status(o.optBoolean("paired"), o.optInt("held_count", 0).coerceAtLeast(0))
    }

    /** Asks Fridge Labels how it stands: its [Status], or why not ([Result.failure]'s message). Blocking. */
    fun status(context: Context): Result<Status> {
        notReady(context)?.let { return Result.failure(IllegalStateException(it)) }
        val out = call(context, "status", JSONObject()) ?: return Result.failure(IllegalStateException(NO_ANSWER))
        out.getString("error")?.let { return Result.failure(IllegalStateException(reason(it))) }
        return parseStatus(out.getString("json"))?.let { Result.success(it) } ?: Result.failure(IllegalStateException(NO_ANSWER))
    }

    /**
     * Has Fridge Labels draw [spec] as it would print, without printing anything: the PNG, or
     * why not ([Result.failure]'s message). Blocking: never on the main thread.
     */
    fun preview(context: Context, spec: JSONObject): Result<ByteArray> {
        notReady(context)?.let { return Result.failure(IllegalStateException(it)) }
        val out = call(context, "preview", previewSpec(spec)) ?: return Result.failure(IllegalStateException(NO_ANSWER))
        out.getString("error")?.let { return Result.failure(IllegalStateException(reason(it))) }
        val png = out.getByteArray("png") ?: return Result.failure(IllegalStateException(NO_ANSWER))
        return Result.success(png)
    }

    /**
     * [spec] as a `preview` that Fridge Labels only draws ("keep": false): Voice Relay prints
     * by full spec, so a stored preview would only push out the ones Phone Relay prints by
     * preview_id (Fridge Labels keeps 30). An older Fridge Labels ignores the field. [spec] is
     * left as it is.
     */
    fun previewSpec(spec: JSONObject): JSONObject = JSONObject(spec.toString()).put("keep", false)

    /** One call to Fridge Labels' provider; null when it could not be made. */
    private fun call(context: Context, method: String, json: JSONObject): Bundle? = try {
        context.contentResolver.call(API_URI, method, null, Bundle().apply { putString("json", json.toString()) })
    } catch (e: Exception) {
        Log.w(TAG, "$method failed: ${e.javaClass.simpleName}")
        null
    }

    /** [print] on [on] ([worker] unless told otherwise); [done] gets the outcome on the main thread. */
    fun printAsync(context: Context, spec: JSONObject, on: Executor = worker, done: (LabelOutcome) -> Unit) {
        val app = context.applicationContext
        val main = Handler(Looper.getMainLooper())
        on.execute {
            val outcome = print(app, spec)
            main.post { done(outcome) }
        }
    }

    /**
     * Fridge Labels' answer to `print` as an outcome: its "json" ({"ok": true}, {"ok": false,
     * "message": ...}, or {"ok": null} while still printing) or its "error". A label it kept
     * comes back as not ok, with a message saying it is kept, and whether it prints by itself
     * when the printer is turned on or waits for Retry: the reply has no field for either.
     */
    fun outcome(json: String?, error: String?): LabelOutcome {
        if (error != null) return LabelOutcome.Failed(reason(error))
        if (json == null) return LabelOutcome.Failed(NO_ANSWER)
        val o = try {
            JSONObject(json)
        } catch (_: JSONException) {
            return LabelOutcome.Failed(NO_ANSWER)
        }
        if (!o.has("ok")) return LabelOutcome.Failed(NO_ANSWER)
        val message = o.optString("message")
        return when {
            o.isNull("ok") -> LabelOutcome.Pending
            o.optBoolean("ok") -> LabelOutcome.Printed
            o.optBoolean("held") || message.contains(KEPT_WORDS, ignoreCase = true) -> held(message)
            else -> LabelOutcome.Failed(reason(message))
        }
    }

    /** A kept label: by itself when the message says so, and the reason from before "The label is kept". */
    private fun held(message: String): LabelOutcome.Held {
        val auto = message.contains(AUTO_WORDS, ignoreCase = true)
        val before = message.indexOf(KEPT_WORDS, ignoreCase = true).let { if (it < 0) message else message.take(it) }
        val why = THE_AT_END.replace(before, "").trimEnd('.', '?', '!', ':', ' ')
        return LabelOutcome.Held(auto, if (why.isEmpty()) "Not printed" else reason(why).trimEnd('?', '!', ':'))
    }

    /** Fridge Labels' reason, its first sentence only, short enough for the line beside the button. */
    fun reason(message: String): String {
        val first = message.trim().split(". ").first().trim().trimEnd('.')
        if (first.isEmpty()) return "Fridge Labels could not print it"
        return if (first.length <= REASON_CHARS) first else first.take(REASON_CHARS - 1).trimEnd() + "…"
    }
}
