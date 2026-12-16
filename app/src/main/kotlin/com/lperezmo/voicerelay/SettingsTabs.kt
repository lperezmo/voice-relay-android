package com.lperezmo.voicerelay

/** The settings screen's four tabs, in bottom bar order. */
enum class Tab(val label: String) {
    HOME("Home"),
    DICTATION("Dictation"),
    VOICE("Voice"),
    BUTTONS("Buttons");

    companion object {
        /** The tab saved as [saved] (its name); Home when nothing or an old name was saved. */
        fun restore(saved: String?): Tab = entries.firstOrNull { it.name == saved } ?: HOME
    }
}

/** The detail pages a tab swaps in, by key (see TabPage.addDetail). */
object Details {
    const val TIMER = "timer"
    const val GLYPH = "glyph"
    const val VOLUME = "volume"
    const val BRIGHTNESS = "brightness"
    const val ARROWS = "arrows"
    const val OTHER_APPS = "other"
}

/** Places a tab can scroll to on request (see TabPage.focus). */
object Anchors {
    const val API_KEYS = "keys"
}

/** The two API keys, which are set in one place: Home, under API keys. */
enum class ApiKey(val title: String, val short: String) {
    OPENAI("OpenAI API key", "OpenAI"),
    ANTHROPIC("Anthropic API key", "Anthropic"),
}

/**
 * A scroll offset read from the saved state, waiting for its view to be laid out: a tab
 * that is not shown has no layout yet, so the offset cannot be applied to it. While it
 * waits, it is also what gets saved again (the view itself still says 0), so a tab keeps
 * its place through several rotations or theme changes without being opened in between.
 */
class RestoredScroll {
    private var waiting: Int? = null

    val isWaiting: Boolean get() = waiting != null

    /** [y] comes from the saved state; 0 (the top) needs no scrolling. */
    fun restore(y: Int) {
        waiting = y.takeIf { it > 0 }
    }

    /** The offset to save, given where the view is scrolled to now. */
    fun toSave(current: Int): Int = waiting ?: current

    /** At the view's first layout: the offset to scroll to, once; null when none is waiting. */
    fun take(): Int? = waiting.also { waiting = null }

    /** The view is being sent somewhere else on purpose (another page, a jump): forget the saved place. */
    fun drop() {
        waiting = null
    }
}
