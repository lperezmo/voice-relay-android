package com.lperezmo.voicerelay

/** The Voice tab's texts: the wake word, timers by voice and listening sensitivity. Pure, so it is unit tested. */
object VoiceText {

    /** The pointer at the bottom of the timers by voice card. */
    const val POINTER = "The timer pill and its ring options are on the Buttons tab."

    const val RESUME_MUSIC =
        "If music was playing when you said the wake word, press play again once Claude is done."

    private const val NOT_LISTENING = "On, but not listening right now. Turn it off and on again to restart."

    fun wakeTitle(phrase: String) = "Wake word: $phrase"

    fun wakeSubtitle(on: Boolean, running: Boolean, phrase: String, accentVariants: Boolean): String = when {
        !on -> "Off. Say $phrase anywhere to open Claude's voice assistant. " +
            "Listens on the phone only; no audio leaves it."
        running -> "On: listening everywhere." +
            (if (accentVariants) " Cloud and clod for claude work too." else "") +
            " A notification shows while it listens."
        else -> NOT_LISTENING
    }

    /**
     * The subtitle of the wake phrase and timer phrase rows. [saved] is the phrase the user picked,
     * [phrase] the one really used, [phones] the first pronunciation, [ways] how many there are.
     * [handTyped] adds the hand-typed note (wake phrase only; never when it fell back).
     */
    fun phraseSubtitle(
        fellBack: Boolean,
        saved: String,
        phrase: String,
        phones: List<String>,
        ways: Int,
        handTyped: Boolean,
    ): String =
        (if (fellBack) "\"$saved\" no longer fits the wake word model, so it listens for $phrase. " else "") +
            "\"$phrase\": ${phones.joinToString(" ")}" +
            (if (ways > 1) " and ${ways - 1} more way${if (ways > 2) "s" else ""} to say it" else "") +
            (if (!fellBack && handTyped) ", phones typed by hand" else "") + ". Tap to change."

    fun timerTitle(phrase: String) = "Timers by voice: $phrase"

    /** [shadowed]: the timer phrase sounds the same as the (active) wake phrase. */
    fun timerSubtitle(
        on: Boolean,
        shadowed: Boolean,
        openAiKey: Boolean,
        anthropicKey: Boolean,
        running: Boolean,
        phrase: String,
    ): String = when {
        on && shadowed ->
            "On, but $phrase sounds the same as the wake phrase, so it opens Claude. Pick a different timer phrase below."
        !on -> "Off. Say $phrase, wait for the tone, then ask for a timer any way you like: " +
            "\"10 minutes\", \"for 10:50\", \"the pasta, 9 minutes\". The phone answers out loud."
        !openAiKey || !anthropicKey -> "On, but it needs both API keys."
        running -> "On. After the tone, what you say goes to OpenAI to be written down and to Claude to " +
            "work out the timer. Works with the screen locked."
        else -> NOT_LISTENING
    }

    /** The "API keys" row: its tone, its text, and its button ("Set" while a key is missing, else null). */
    fun timerKeys(openAiKey: Boolean, anthropicKey: Boolean, cap: Int): Triple<Tone, String, String?> = when {
        !openAiKey -> Triple(Tone.ATTENTION, "Needs your OpenAI key, to write down what you say.", "Set")
        !anthropicKey -> Triple(Tone.ATTENTION, "Needs your Anthropic key, for Claude.", "Set")
        else -> Triple(Tone.OK, "Both keys are set. At most $cap requests a day; the cost shows under Usage.", null)
    }

    /** Which key the "API keys" row's button opens: OpenAI first; null when both are set. */
    fun missingKey(openAiKey: Boolean, anthropicKey: Boolean): ApiKey? = when {
        !openAiKey -> ApiKey.OPENAI
        !anthropicKey -> ApiKey.ANTHROPIC
        else -> null
    }

    fun timerModel(displayName: String) = "$displayName. Claude works out how long the timer runs."

    fun sensitivity(level: Int, max: Int, threshold: Float) =
        "Level $level of $max (threshold %.2f). ".format(threshold) +
            "Higher catches more, and triggers by mistake more."

    /** The listening card shows while either phrase is on: one listener hears both. */
    fun listeningShown(wakeOn: Boolean, timerVoiceOn: Boolean) = wakeOn || timerVoiceOn

    /**
     * [allowed]: Android gave Voice Relay the permission to send whistles. [listening]: a wake
     * phrase is on, so the microphone is open; whistles never open it by themselves.
     */
    fun whistlesSubtitle(on: Boolean, allowed: Boolean, listening: Boolean, running: Boolean): String = when {
        !on -> "Off. Whistle and Signs & Whistle does what you picked there. " +
            "Works while Voice Relay listens for a wake phrase; no audio leaves the phone."
        !allowed -> "On, but Signs & Whistle does not accept whistles from Voice Relay yet. " +
            "Install Voice Relay over itself (don't uninstall: that deletes its API keys)."
        !listening -> "On, but nothing is listening. Turn on the wake word or timers by voice above."
        running -> "On: rising, falling, long and short whistles go to Signs & Whistle. " +
            "Over music, whistle close to the phone and clearly louder than it. " +
            "Beeps and single notes in music can count as a whistle."
        else -> NOT_LISTENING_WHISTLES
    }

    private const val NOT_LISTENING_WHISTLES =
        "On, but not listening right now. Turn the wake word or timers by voice off and on again to restart."

    /** The pointer opens the timer pill's page when it has something to show, else just the Buttons tab. */
    fun pointerOpensTimerPage(timerPillOn: Boolean, timerVoiceOn: Boolean) = timerPillOn || timerVoiceOn
}
