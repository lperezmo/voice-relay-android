package com.lperezmo.voicerelay

/** The texts of the Dictation tab, kept free of Android so they can be tested. */
object DictationText {
    /** Added to the Service and model line, in the attention colour, when Claude has no key. */
    const val NEEDS_KEY = " · needs your Anthropic key"

    /** Under the Grammar fix prompt. */
    const val FIX_NOTE = "Uses the cleanup service and model above."

    val PRESETS = listOf("Simple", "Dev", "Custom")
    private val KEYS = listOf(Prompts.SIMPLE_KEY, Prompts.DEV_KEY, Prompts.CUSTOM_KEY)

    fun live(on: Boolean, liveModel: String): String = if (on) {
        "On: streams while you talk with $liveModel (about \$0.017/min), so text is ready " +
            "right after you stop. Falls back to the upload below if the stream fails."
    } else {
        "Off: uploads the recording after you stop, using the model below. Turn on to stream while you talk."
    }

    fun model(live: Boolean, model: String): String = if (live) "$model (fallback and retries)" else model

    fun languages(list: List<String>): String = list.joinToString(", ").ifEmpty { "Auto-detect" }

    /** [heard] is how many of [terms] steer transcription (Vocabulary.forTranscription). */
    fun vocabulary(terms: List<String>, heard: Int): String {
        if (terms.isEmpty()) return "Names and terms to spell exactly. Tap to add, or paste a list."
        val count = if (heard < terms.size) "${terms.size} terms, the first $heard steer transcription: " else ""
        return count + terms.joinToString(", ")
    }

    fun cleanup(claude: Boolean): String =
        "Fixes grammar and punctuation. Sends the transcript text to ${if (claude) "Anthropic" else "OpenAI"}."

    fun service(claude: Boolean): String = if (claude) {
        "Claude, by Anthropic, for cleanup and the grammar fix. Speech to text stays on OpenAI."
    } else "OpenAI. Tap to use Claude, by Anthropic, for cleanup and the grammar fix instead."

    /** "OpenAI · gpt-x" or "Claude · Sonnet (id)", plus [NEEDS_KEY] when Claude has no key; second is true then. */
    fun serviceSummary(claude: Boolean, modelLabel: String, anthropicKey: String): Pair<String, Boolean> {
        val base = "${if (claude) "Claude" else "OpenAI"} · $modelLabel"
        val needsKey = claude && anthropicKey.isBlank()
        return (if (needsKey) base + NEEDS_KEY else base) to needsKey
    }

    /** The segment for a stored preset; anything unknown is Simple, as Prompts.resolve reads it. */
    fun presetIndex(key: String): Int = KEYS.indexOf(key).coerceAtLeast(0)

    fun presetKey(index: Int): String = KEYS.getOrElse(index) { Prompts.SIMPLE_KEY }

    fun presetNote(key: String): String = when (key) {
        Prompts.DEV_KEY -> "Dev cleanup: Also turns spoken commands into shell commands"
        Prompts.CUSTOM_KEY -> "Your own prompt. Tap Edit custom prompt."
        else -> "Simple cleanup: Grammar, punctuation, filler words"
    }
}
