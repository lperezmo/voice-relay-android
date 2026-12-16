package com.lperezmo.voicerelay

/**
 * The permissions and system settings Voice Relay depends on. [short] is the name in
 * Home's "N others are fine" line. RING_ON_TIME and DND_ON_TIME are the same permission
 * as ALARMS (exact alarms), worded for the Timer and Volume pages.
 */
enum class Check(val short: String) {
    MICROPHONE("microphone"),
    ACCESSIBILITY("accessibility"),
    OVERLAY("over other apps"),
    DND("Do Not Disturb"),
    NOTIFICATIONS("notifications"),
    ALARMS("alarms"),
    RING_ON_TIME("alarms"),
    DND_ON_TIME("alarms"),
    WRITE_SETTINGS("system settings"),
}

/** OK: granted. FIX: missing and something that is on needs it. IDLE: missing, but nothing that is on needs it. */
enum class CheckStatus { OK, FIX, IDLE }

/** What the checks are worked out from: each permission, and the features that need them. */
data class SetupState(
    val microphone: Boolean,
    val accessibility: Boolean,
    val overlay: Boolean,
    val dndAccess: Boolean,
    val canNotify: Boolean,
    val exactAlarms: Boolean,
    val wakeWordOn: Boolean,
    val timerPillOn: Boolean,
    val timerVoiceOn: Boolean,
    val volumePillOn: Boolean,
    /** "Modify system settings": the brightness pill, and DND dimming the screen. */
    val writeSettings: Boolean = true,
    val brightnessPillOn: Boolean = false,
)

/** One check as a row shows it. [action] is the button's label, null when the check is OK. */
data class CheckLine(val check: Check, val title: String, val detail: String, val status: CheckStatus, val action: String?)

/** The texts and states of every check, for Home's Setup card and the rows on the other tabs. */
object SetupChecks {
    private const val IDLE_WAKE = "Not needed while the wake word is off."
    private const val IDLE_VOLUME = "Not needed while the volume pill is off."
    private const val IDLE_TIMERS = "Not needed while timers are off."
    private const val IDLE_ALARMS = "Not needed while timers and the volume pill are off."
    private const val IDLE_SCREEN = "Not needed while the brightness and volume pills are off."

    /** The row title for [check]; it does not change with the state. */
    fun title(check: Check): String = when (check) {
        Check.MICROPHONE -> "Microphone permission"
        Check.ACCESSIBILITY -> "Accessibility service"
        Check.OVERLAY -> "Display over other apps"
        Check.DND -> "Do Not Disturb access"
        Check.NOTIFICATIONS -> "Ring with a Stop button"
        Check.ALARMS -> "Alarms on time"
        Check.RING_ON_TIME -> "Ring on time"
        Check.DND_ON_TIME -> "End the DND hour on time"
        Check.WRITE_SETTINGS -> "Modify system settings"
    }

    fun line(check: Check, s: SetupState): CheckLine {
        val timers = s.timerPillOn || s.timerVoiceOn
        val (ok, needed) = when (check) {
            Check.MICROPHONE -> s.microphone to true
            Check.ACCESSIBILITY -> s.accessibility to true
            Check.OVERLAY -> s.overlay to s.wakeWordOn
            Check.DND -> s.dndAccess to s.volumePillOn
            Check.NOTIFICATIONS -> s.canNotify to timers
            Check.ALARMS -> s.exactAlarms to (timers || s.volumePillOn)
            Check.RING_ON_TIME -> s.exactAlarms to timers
            Check.DND_ON_TIME -> s.exactAlarms to s.volumePillOn
            Check.WRITE_SETTINGS -> s.writeSettings to (s.brightnessPillOn || s.volumePillOn)
        }
        val status = when {
            ok -> CheckStatus.OK
            needed -> CheckStatus.FIX
            else -> CheckStatus.IDLE
        }
        val detail = when (status) {
            CheckStatus.OK -> okText(check)
            CheckStatus.FIX -> missingText(check)
            CheckStatus.IDLE -> idleText(check)
        }
        val action = when {
            status == CheckStatus.OK -> null
            check == Check.ACCESSIBILITY -> "Turn on"
            else -> "Allow"
        }
        return CheckLine(check, title(check), detail, status, action)
    }

    /** MICROPHONE, ACCESSIBILITY, OVERLAY, DND, NOTIFICATIONS, ALARMS, in that order. */
    fun home(s: SetupState): List<CheckLine> =
        listOf(Check.MICROPHONE, Check.ACCESSIBILITY, Check.OVERLAY, Check.DND, Check.NOTIFICATIONS, Check.ALARMS, Check.WRITE_SETTINGS)
            .map { line(it, s) }

    private fun okText(check: Check) = when (check) {
        Check.MICROPHONE -> "Granted"
        Check.ACCESSIBILITY -> "Enabled"
        Check.OVERLAY -> "Allowed: the wake word can open Claude from anywhere"
        Check.DND -> "Granted"
        Check.NOTIFICATIONS -> "On: a finished timer rings until you tap Stop"
        Check.ALARMS -> "On: timers ring and the DND hour ends right on time"
        Check.RING_ON_TIME -> "On: timers ring right when they end"
        Check.DND_ON_TIME -> "On: DND ends right at the hour"
        Check.WRITE_SETTINGS -> "Allowed: the brightness pill and DND can set the screen"
    }

    private fun missingText(check: Check) = when (check) {
        Check.MICROPHONE -> "Needed to dictate."
        Check.ACCESSIBILITY -> "Off. It shows the button and types for you."
        Check.OVERLAY -> "Needed to open Claude from other apps and the lock screen."
        Check.DND -> "Needed for the volume presets."
        Check.NOTIFICATIONS ->
            "Notifications are off or silenced for timers, so a finished one only rings for a minute."
        Check.ALARMS -> "Off: a timer may ring late and the DND hour may end up to 10 minutes late."
        Check.RING_ON_TIME -> "Off: with the screen off a timer may ring late, by many minutes for a long one."
        Check.DND_ON_TIME -> "Off: DND may end up to 10 minutes late."
        Check.WRITE_SETTINGS -> "Needed to set the screen's brightness, and for DND to dim it."
    }

    // MICROPHONE and ACCESSIBILITY are always needed, so they are never idle.
    private fun idleText(check: Check) = when (check) {
        Check.MICROPHONE, Check.ACCESSIBILITY -> missingText(check)
        Check.OVERLAY -> IDLE_WAKE
        Check.DND, Check.DND_ON_TIME -> IDLE_VOLUME
        Check.NOTIFICATIONS, Check.RING_ON_TIME -> IDLE_TIMERS
        Check.ALARMS -> IDLE_ALARMS
        Check.WRITE_SETTINGS -> IDLE_SCREEN
    }
}
