package com.lperezmo.voicerelay

/** The texts on Home, worked out without Android so they can be tested. */
object HomeLogic {

    /** The hero card: a big [word], the [line] under it, and whether it shows green ([ok]) or amber. */
    data class Hero(val word: String, val line: String, val ok: Boolean)

    /** Same priority as the old Status card. [claudeCleanupOn]: cleanup is on and uses Claude. */
    fun hero(mic: Boolean, accessibility: Boolean, openAiKey: Boolean, claudeCleanupOn: Boolean, anthropicKey: Boolean): Hero {
        val ready = mic && accessibility && openAiKey
        return when {
            ready && claudeCleanupOn && !anthropicKey -> Hero(
                "Ready",
                "Set your Anthropic API key below for Claude cleanup; until then the raw transcript is inserted.",
                true,
            )
            ready -> Hero("Ready", "Double-tap the floating button to dictate.", true)
            !openAiKey -> Hero("Setup required", "Set your OpenAI API key to start.", false)
            else -> Hero("Setup required", "Fix what Setup lists below.", false)
        }
    }

    /** "Buttons shown · listening for hey claude". */
    fun heroNote(serviceOn: Boolean, hidden: Boolean, wakeOn: Boolean, wakeRunning: Boolean, phrase: String): String {
        val buttons = when {
            !serviceOn -> "Buttons off"
            hidden -> "Buttons hidden"
            else -> "Buttons shown"
        }
        val wake = when {
            !wakeOn -> "wake word off"
            wakeRunning -> "listening for $phrase"
            else -> "wake word not listening"
        }
        return "$buttons · $wake"
    }

    /** The hero's button: the same toggle as the Quick Settings tile. */
    fun buttonsAction(serviceOn: Boolean, hidden: Boolean): String =
        if (serviceOn && !hidden) "Hide buttons" else "Show buttons"

    /** The lines to fix first, then the rest, each part in its own order. */
    fun split(lines: List<CheckLine>): List<CheckLine> =
        lines.filter { it.status == CheckStatus.FIX } + lines.filter { it.status != CheckStatus.FIX }

    /** Next to the Setup title. */
    fun setupSummary(problems: Int): String = when (problems) {
        0 -> "All set"
        1 -> "1 to fix"
        else -> "$problems to fix"
    }

    /** The folded row's title; [fine] counts every line that is not to fix. */
    fun othersTitle(fine: Int, problems: Int): String = when {
        problems == 0 -> "All $fine are fine"
        fine == 1 -> "1 other is fine"
        else -> "$fine others are fine"
    }

    /** "Microphone · accessibility · alarms". */
    fun othersSubtitle(lines: List<CheckLine>): String =
        lines.joinToString(" · ") { it.check.short }.replaceFirstChar { it.uppercaseChar() }

    /** "sk-...abcd"; short keys only say "Set". */
    fun maskOpenAi(key: String): String = mask(key, 8, 3)

    /** "sk-ant-...abcd". */
    fun maskAnthropic(key: String): String = mask(key, 12, 7)

    private fun mask(key: String, over: Int, head: Int): String = when {
        key.isBlank() -> "Not set"
        key.length > over -> "${key.take(head)}...${key.takeLast(4)}"
        else -> "Set"
    }

    /** Next to the API keys title. The Anthropic key is amber only when something that is on needs it. */
    fun keysSummary(openAi: Boolean, anthropic: Boolean, anthropicNeeded: Boolean): Pair<String, Tone> = when {
        !openAi -> "OpenAI key missing" to Tone.ATTENTION
        !anthropic -> "Anthropic not set" to (if (anthropicNeeded) Tone.ATTENTION else Tone.NEUTRAL)
        else -> "Both set" to Tone.OK
    }
}
