package com.lperezmo.voicerelay

import android.content.Context

/** Typed access to user settings. The API keys live in [SecretStore], not here. */
class AppSettings(context: Context) {
    private val prefs = context.getSharedPreferences("voicerelay", Context.MODE_PRIVATE)

    init {
        // The timer pill used to have a position setting ("beside" or "above"); it always sits
        // beside the button now, so an old saved choice is dropped.
        if (prefs.contains("timer_pill_position")) prefs.edit().remove("timer_pill_position").apply()
    }

    var transcriptionModel: String
        get() = prefs.getString("transcription_model", null) ?: DEFAULT_TRANSCRIPTION_MODEL
        set(v) = prefs.edit().putString("transcription_model", v).apply()

    /** Live mode: stream to the Realtime API while talking instead of uploading after stop. */
    var liveTranscription: Boolean
        get() = prefs.getBoolean("live_transcription", false)
        set(v) = prefs.edit().putBoolean("live_transcription", v).apply()

    /** Keep the last few dictations ([RecentDictations]) so one can be copied again. Off by default. */
    var keepRecent: Boolean
        get() = prefs.getBoolean("keep_recent", DEFAULT_KEEP_RECENT)
        set(v) = prefs.edit().putBoolean("keep_recent", v).apply()

    var liveModel: String
        get() = prefs.getString("live_model", null) ?: DEFAULT_LIVE_MODEL
        set(v) = prefs.edit().putString("live_model", v).apply()

    /**
     * Where dictation is typed: blank for this phone, or the fingerprint of a paired
     * computer ([Computers.target]). Blank by default, and again once that computer is removed.
     */
    var typeOn: String
        get() = prefs.getString("type_on", null) ?: ""
        set(v) = prefs.edit().putString("type_on", v).apply()

    var cleanupEnabled: Boolean
        get() = prefs.getBoolean("use_post_processing", true)
        set(v) = prefs.edit().putBoolean("use_post_processing", v).apply()

    /** The OpenAI model for cleanup and the grammar fix, and for the wake word's Generate with AI. */
    var cleanupModel: String
        get() = prefs.getString("cleanup_model", null) ?: DEFAULT_CLEANUP_MODEL
        set(v) = prefs.edit().putString("cleanup_model", v).apply()

    /**
     * Who rewrites text after transcription, for dictation cleanup and the grammar
     * fix: [SERVICE_OPENAI] (the default) or [SERVICE_CLAUDE]. Speech to text is
     * always OpenAI.
     */
    var cleanupService: String
        get() = if (prefs.getString("cleanup_service", null) == SERVICE_CLAUDE) SERVICE_CLAUDE else SERVICE_OPENAI
        set(v) = prefs.edit().putString("cleanup_service", v).apply()

    val claudeCleanup: Boolean get() = cleanupService == SERVICE_CLAUDE

    /** The Claude model used when [cleanupService] is Claude. */
    var claudeModel: String
        get() = prefs.getString("claude_model", null) ?: DEFAULT_CLAUDE_MODEL
        set(v) = prefs.edit().putString("claude_model", v).apply()

    /** The model the next cleanup or grammar fix goes to, for whichever service is selected. */
    val activeCleanupModel: String get() = if (claudeCleanup) claudeModel else cleanupModel

    /**
     * Which cleanup prompt is in use: [Prompts.SIMPLE_KEY], [Prompts.DEV_KEY] or
     * [Prompts.CUSTOM_KEY]. Stored by name, so editing the custom text cannot
     * change which one is selected. Installs from before this setting existed
     * keep their choice: it is read back from the prompt text they had stored.
     */
    var promptPreset: String
        get() = prefs.getString("prompt_preset", null)
            ?: Prompts.presetFor(prefs.getString("post_processing_prompt", null) ?: Prompts.DEFAULT)
        set(v) = prefs.edit().putString("prompt_preset", v).apply()

    /** The cleanup prompt actually sent: the selected preset, or your own text. */
    val cleanupPrompt: String
        get() = Prompts.resolve(promptPreset, customPrompt)

    /** Your own cleanup prompt, kept even while a preset is selected. */
    var customPrompt: String
        get() = prefs.getString("custom_post_processing_prompt", null)
            ?: prefs.getString("post_processing_prompt", null) ?: Prompts.DEFAULT
        set(v) = prefs.edit().putString("custom_post_processing_prompt", v).apply()

    /** The grammar-fix prompt, for text you typed rather than dictated. */
    var fixPrompt: String
        get() = Prompts.typedOrDefault(prefs.getString("fix_prompt", null))
        set(v) = prefs.edit().putString("fix_prompt", v).apply()

    /** Back to the built-in fix prompt, so a later change to its wording applies too. */
    fun resetFixPrompt() = prefs.edit().remove("fix_prompt").apply()

    /** The floating arrow pad, for apps that want arrow keys (remote desktop, terminals). */
    var joystickEnabled: Boolean
        get() = prefs.getBoolean("joystick", false)
        set(v) = prefs.edit().putBoolean("joystick", v).apply()

    /** Where the pad was left. -1 means "not placed yet": the service picks a spot. */
    var joystickX: Int
        get() = prefs.getInt("joystick_x", -1)
        set(v) = prefs.edit().putInt("joystick_x", v).apply()

    var joystickY: Int
        get() = prefs.getInt("joystick_y", -1)
        set(v) = prefs.edit().putInt("joystick_y", v).apply()

    /** Which side the dictate button was dragged to. Saved when a drag ends. */
    val bubbleOnRight: Boolean
        get() = prefs.getBoolean("bubble_right", true)

    /**
     * Where the middle of the dictate button was left, as a fraction of the screen
     * height (see [BubbleBounds.fraction]), so a rotation or another screen size
     * cannot put it off screen. -1 means "not moved yet": the default spot is used.
     */
    val bubbleYFraction: Float
        get() = prefs.getFloat("bubble_y_fraction", -1f)

    fun saveBubble(onRight: Boolean, yFraction: Float) =
        prefs.edit().putBoolean("bubble_right", onRight).putFloat("bubble_y_fraction", yFraction).apply()

    /** Switch to the arrows keyboard when the pad is used, and back when it goes quiet. */
    var joystickAutoSwitch: Boolean
        get() = prefs.getBoolean("joystick_auto_switch", true)
        set(v) = prefs.edit().putBoolean("joystick_auto_switch", v).apply()

    /** The volume preset pill above the dictate button. */
    var volumePillEnabled: Boolean
        get() = prefs.getBoolean("volume_pill", false)
        set(v) = prefs.edit().putBoolean("volume_pill", v).apply()

    /** The brightness pill over the volume pill, with its track of screen levels. */
    var brightnessPillEnabled: Boolean
        get() = prefs.getBoolean("brightness_pill", false)
        set(v) = prefs.edit().putBoolean("brightness_pill", v).apply()

    /**
     * The rotate dot by the dictate button: hold it, then slide it around the pills to hold the
     * screen upright or sideways, or back to auto. Off by default ([DEFAULT_ROTATE_DOT]).
     */
    var rotateDotEnabled: Boolean
        get() = prefs.getBoolean("rotate_dot", DEFAULT_ROTATE_DOT)
        set(v) = prefs.edit().putBoolean("rotate_dot", v).apply()

    /** The timer pill: tap it to see what is running and start a timer with a V on its track. */
    var timerPillEnabled: Boolean
        get() = prefs.getBoolean("timer_pill", true)
        set(v) = prefs.edit().putBoolean("timer_pill", v).apply()

    /** Keep the timers set in the last week ([TimerHistory]) so one can be looked up later. Off by default. */
    var keepTimerHistory: Boolean
        get() = try {
            prefs.getBoolean("keep_timer_history", DEFAULT_KEEP_TIMER_HISTORY)
        } catch (_: ClassCastException) {
            false // A malformed preference is not consent.
        }
        set(v) = prefs.edit().putBoolean("keep_timer_history", v).apply()

    /**
     * A pencil (type a name) and a microphone (say a name) beside each timer in the timer
     * panel. The microphone also needs an OpenAI key. Off by default ([DEFAULT_TIMER_RENAME]).
     */
    var timerRename: Boolean
        get() = prefs.getBoolean("timer_rename", DEFAULT_TIMER_RENAME)
        set(v) = prefs.edit().putBoolean("timer_rename", v).apply()

    /**
     * While a timer rings, pressing the power button stops it ([TimerPowerButton]). On by
     * default ([DEFAULT_POWER_BUTTON_STOPS_RING]): Luis asked for it.
     */
    var powerButtonStopsRing: Boolean
        get() = prefs.getBoolean("power_button_stops_ring", DEFAULT_POWER_BUTTON_STOPS_RING)
        set(v) = prefs.edit().putBoolean("power_button_stops_ring", v).apply()

    /** The notification permission was asked once for the timer pill, which is on from the start. */
    var askedTimerNotifications: Boolean
        get() = prefs.getBoolean("asked_timer_notifications", false)
        set(v) = prefs.edit().putBoolean("asked_timer_notifications", v).apply()

    /**
     * Fade the dictate button and its pills a few seconds after the last touch, while
     * nothing is going on; they come back on a touch or when anything happens. Off by
     * default ([DEFAULT_DIM_WHEN_IDLE]).
     */
    var dimWhenIdle: Boolean
        get() = prefs.getBoolean("dim_when_idle", DEFAULT_DIM_WHEN_IDLE)
        set(v) = prefs.edit().putBoolean("dim_when_idle", v).apply()

    /**
     * Tuck away: the button and its pills fold into a small tab on the screen edge after 30
     * seconds untouched ([Tuck]). On by default ([DEFAULT_TUCK_AWAY]).
     */
    var tuckAway: Boolean
        get() = prefs.getBoolean("tuck_away", DEFAULT_TUCK_AWAY)
        set(v) = prefs.edit().putBoolean("tuck_away", v).apply()

    /** What tucks the open button and pills away at once: the Hide pill over them, or the strip on the edge. */
    var tuckHide: Tuck.Hide
        get() = Tuck.Hide.from(prefs.getString("tuck_hide", null))
        set(v) = prefs.edit().putString("tuck_hide", v.key).apply()

    /**
     * A small Settings pill under the button and its pills that opens Voice Relay ([SettingsPill]).
     * On by default ([DEFAULT_SETTINGS_PILL]), like the Hide pill.
     */
    var settingsPillEnabled: Boolean
        get() = prefs.getBoolean("settings_pill", DEFAULT_SETTINGS_PILL)
        set(v) = prefs.edit().putBoolean("settings_pill", v).apply()

    /**
     * A small Screenshot pill under the Settings pill that opens the screenshot track, where a
     * drawn V takes a picture of the screen without a sound and without the side buttons
     * ([ScreenshotPill]). Not shown while the phone is locked.
     * On by default ([DEFAULT_SCREENSHOT_PILL]).
     */
    var screenshotPillEnabled: Boolean
        get() = prefs.getBoolean("screenshot_pill", DEFAULT_SCREENSHOT_PILL)
        set(v) = prefs.edit().putBoolean("screenshot_pill", v).apply()

    /**
     * A small Print pill, under the Glyph pill on the lock screen and under the Screenshot pill
     * once unlocked: a drawn V prints a fridge label through Fridge Labels ([PrintPill]). On by default
     * ([DEFAULT_PRINT_PILL]); it never shows unless Fridge Labels is installed.
     */
    var printPillEnabled: Boolean
        get() = prefs.getBoolean("print_pill", DEFAULT_PRINT_PILL)
        set(v) = prefs.edit().putBoolean("print_pill", v).apply()

    /**
     * A small Stuff pill right under the Print pill, locked or not: a V on its track opens the
     * camera of Where Is My Stuff, or the app ([StuffPill]). On by default ([DEFAULT_STUFF_PILL]); it never shows unless
     * Where Is My Stuff is installed.
     */
    var stuffPillEnabled: Boolean
        get() = prefs.getBoolean("stuff_pill", DEFAULT_STUFF_PILL)
        set(v) = prefs.edit().putBoolean("stuff_pill", v).apply()

    /** Snap many's crop screen draws an outline (true) or drags a box (false): the last one picked there. */
    var manyDraw: Boolean
        get() = prefs.getBoolean("many_draw", false)
        set(v) = prefs.edit().putBoolean("many_draw", v).apply()

    /**
     * Luis's notes for naming food ("I never buy cheesecake"), sent with Snap and Snap many's
     * photos as hints ([FoodNotes]). Empty by default; saved tidied by [FoodNotes.clean].
     */
    var foodNotes: String
        get() = prefs.getString("food_notes", null).orEmpty()
        set(v) {
            val clean = FoodNotes.clean(v)
            if (clean == null) prefs.edit().remove("food_notes").apply() else prefs.edit().putString("food_notes", clean).apply()
        }

    /**
     * A sixth stop, Say, on the timer track: say what timer you want, as after "hey timer",
     * without the phrase. Settings calls it "Mic on the timer track". On by default
     * ([DEFAULT_TIMER_SAY_STOP]); picked without both keys, it says which are missing.
     */
    var timerSayStop: Boolean
        get() = prefs.getBoolean("timer_say_stop", DEFAULT_TIMER_SAY_STOP)
        set(v) = prefs.edit().putBoolean("timer_say_stop", v).apply()

    /** The Glyph pill below the dictate button. Shown only while Glyph is installed. */
    var glyphPillEnabled: Boolean
        get() = prefs.getBoolean("glyph_pill", true)
        set(v) = prefs.edit().putBoolean("glyph_pill", v).apply()

    /**
     * The Glyph pill opens the canvas built into Voice Relay (package .glyph) instead of
     * the Glyph app, and shows without Glyph installed. On by default ([DEFAULT_GLYPH_BUILT_IN]):
     * the Glyph app is being retired. Its launcher icon and tile follow this
     * ([com.lperezmo.voicerelay.glyph.GlyphTileService.setEnabled]).
     */
    var glyphBuiltIn: Boolean
        get() = prefs.getBoolean("glyph_built_in", DEFAULT_GLYPH_BUILT_IN)
        set(v) = prefs.edit().putBoolean("glyph_built_in", v).apply()

    /**
     * Ask the Page: drawing "?" on the built-in canvas turns it into a page you write a
     * question on, and Claude answers there. Uses the Anthropic key. Off by default
     * ([DEFAULT_ASK_PAGE]).
     */
    var askPageEnabled: Boolean
        get() = prefs.getBoolean("ask_page", DEFAULT_ASK_PAGE)
        set(v) = prefs.edit().putBoolean("ask_page", v).apply()

    /** The Claude model Ask the Page sends the handwriting and circled parts to. */
    var askPageModel: String
        get() = prefs.getString("ask_page_model", null) ?: DEFAULT_ASK_PAGE_MODEL
        set(v) = prefs.edit().putString("ask_page_model", v).apply()

    /** When the Silent + DND hour ends, in epoch ms. 0 means no hour is running. */
    var dndUntil: Long
        get() = prefs.getLong("dnd_until", 0L)
        set(v) = prefs.edit().putLong("dnd_until", v).apply()

    /** Keyboard to go back to after the joystick switched to the arrows keyboard. */
    var previousIme: String
        get() = prefs.getString("previous_ime", "") ?: ""
        set(v) = prefs.edit().putString("previous_ime", v).apply()

    /**
     * The wake phrase as shown ("hey claude"), tidied by [WakeWord.tidy].
     * [wakeKeywords] holds what the spotter listens for; [setWakePhrase] keeps the three in step.
     */
    val wakePhrase: String
        get() = prefs.getString("wake_phrase", null) ?: WakeWord.DEFAULT_PHRASE

    /** Phones typed by hand for [wakePhrase], or "" when the dictionary spelled it. */
    val wakePhones: String
        get() = prefs.getString("wake_phones", null) ?: ""

    /** The phrase's keyword lines, checked when saved. "" means the built-in default. */
    val wakeKeywords: String
        get() = prefs.getString("wake_keywords", null) ?: ""

    /**
     * Saves a checked phrase. Pass null to go back to [WakeWord.DEFAULT_PHRASE];
     * a phrase that comes out exactly as the default is stored as the default.
     */
    fun setWakePhrase(ready: WakeWord.Result.Ready?, phones: String = "") {
        prefs.edit().apply {
            if (ready == null || (ready.keywords == WakeWord.DEFAULT_KEYWORDS && phones.isBlank())) {
                remove("wake_phrase")
                remove("wake_phones")
                remove("wake_keywords")
            } else {
                putString("wake_phrase", ready.phrase)
                putString("wake_phones", phones.trim())
                putString("wake_keywords", ready.keywords.joinToString("\n") { it.line })
            }
        }.apply()
    }

    /** The timer phrase as shown ("hey timer"); the same three values as the wake phrase, kept in step by [setTimerPhrase]. */
    val timerPhrase: String
        get() = prefs.getString("timer_phrase", null) ?: WakeWord.TIMER_PHRASE

    val timerPhones: String
        get() = prefs.getString("timer_phones", null) ?: ""

    val timerKeywords: String
        get() = prefs.getString("timer_keywords", null) ?: ""

    /** Saves a checked timer phrase. Pass null to go back to [WakeWord.TIMER_PHRASE]. */
    fun setTimerPhrase(ready: WakeWord.Result.Ready?, phones: String = "") {
        prefs.edit().apply {
            if (ready == null || (ready.keywords == WakeWord.TIMER_KEYWORDS && phones.isBlank())) {
                remove("timer_phrase")
                remove("timer_phones")
                remove("timer_keywords")
            } else {
                putString("timer_phrase", ready.phrase)
                putString("timer_phones", phones.trim())
                putString("timer_keywords", ready.keywords.joinToString("\n") { it.line })
            }
        }.apply()
    }

    /** Listen for the timer phrase: record what is said next, and let Claude set the timer. */
    var timerWakeEnabled: Boolean
        get() = prefs.getBoolean("timer_wake", false)
        set(v) = prefs.edit().putBoolean("timer_wake", v).apply()

    /** Set the first time the timer phrase is turned on in the app; until then other apps cannot turn it on. */
    var timerWakeSetUp: Boolean
        get() = prefs.getBoolean("timer_wake_set_up", false)
        set(v) = prefs.edit().putBoolean("timer_wake_set_up", v).apply()

    /** True when either phrase is on, so the listening service should run. */
    val anyWakeEnabled: Boolean get() = wakeWordEnabled || timerWakeEnabled

    /** The Claude model that works out the timer. */
    var timerModel: String
        get() = prefs.getString("timer_model", null) ?: DEFAULT_TIMER_MODEL
        set(v) = prefs.edit().putString("timer_model", v).apply()

    /** The day ("2026-11-21") and how many timer requests it has had, for [DailyCap]. */
    val timerCapDay: String get() = prefs.getString("timer_cap_day", null) ?: ""
    val timerCapCount: Int get() = prefs.getInt("timer_cap_count", 0)
    fun saveTimerCap(day: String, count: Int) =
        prefs.edit().putString("timer_cap_day", day).putInt("timer_cap_count", count).apply()

    /** Listen for the wake phrase and open Claude's voice assistant. */
    var wakeWordEnabled: Boolean
        get() = prefs.getBoolean("wake_word", false)
        set(v) = prefs.edit().putBoolean("wake_word", v).apply()

    /**
     * Set the first time the wake word is turned on in the app, where its
     * permissions are granted. Until then, Tasker and other apps cannot turn it on.
     */
    var wakeWordSetUp: Boolean
        get() = prefs.getBoolean("wake_word_set_up", false)
        set(v) = prefs.edit().putBoolean("wake_word_set_up", v).apply()

    /**
     * Whether other apps (Tasker, adb, anything installed) may use the control
     * intents in [WakeControlActivity]. On by default, so existing automations
     * keep working.
     */
    var externalControl: Boolean
        get() = prefs.getBoolean("external_control", true)
        set(v) = prefs.edit().putBoolean("external_control", v).apply()

    /** 1 (strict) to 7 (loose); see [WakeWord.threshold]. */
    var wakeSensitivity: Int
        get() = prefs.getInt("wake_sensitivity", WakeWord.DEFAULT_SENSITIVITY)
            .coerceIn(WakeWord.MIN_SENSITIVITY, WakeWord.MAX_SENSITIVITY)
        set(v) = prefs.edit().putInt("wake_sensitivity", v).apply()

    /** Press play again once Claude is done, if music was playing when the wake word fired. */
    var wakeResumeMedia: Boolean
        get() = prefs.getBoolean("wake_resume_media", true)
        set(v) = prefs.edit().putBoolean("wake_resume_media", v).apply()

    /**
     * Terms to spell exactly: names, products, jargon. Stored one per line, most
     * used first: transcription gets the first ones ([Vocabulary.forTranscription]),
     * cleanup gets them all.
     */
    var vocabulary: List<String>
        get() = splitList(prefs.getString("vocabulary", "") ?: "")
        set(v) = prefs.edit().putString("vocabulary", v.joinToString("\n")).apply()

    /** ISO-639-1 codes of the languages you dictate in. Empty means auto-detect. */
    var languages: List<String>
        get() = splitList(prefs.getString("languages", null) ?: DEFAULT_LANGUAGES).map { it.lowercase() }
        set(v) = prefs.edit().putString("languages", v.joinToString(", ")).apply()

    /** Model ids fetched from /v1/models, cached so the pickers open instantly. */
    var cachedModelIds: List<String>
        get() = splitList(prefs.getString("cached_model_ids", "") ?: "")
        set(v) = prefs.edit().putString("cached_model_ids", v.joinToString("\n")).apply()

    /** The same, from Anthropic's /v1/models, for the Claude model picker. */
    var cachedClaudeModelIds: List<String>
        get() = splitList(prefs.getString("cached_claude_model_ids", "") ?: "")
        set(v) = prefs.edit().putString("cached_claude_model_ids", v.joinToString("\n")).apply()

    /** Light, the system's, or night, for the settings screens. Applied in [VoiceRelayApp] and on change. */
    var themeMode: ThemeMode
        get() = ThemeMode.fromKey(prefs.getString("theme_mode", null) ?: DEFAULT_THEME_MODE)
        set(v) = prefs.edit().putString("theme_mode", v.key).apply()

    companion object {
        const val DEFAULT_TRANSCRIPTION_MODEL = "gpt-transcribe"
        const val DEFAULT_LIVE_MODEL = "gpt-live-transcribe"
        const val DEFAULT_CLEANUP_MODEL = "gpt-6-luna"
        const val DEFAULT_CLAUDE_MODEL = "claude-sonnet-5-6"
        const val DEFAULT_ASK_PAGE_MODEL = "claude-sonnet-5-6"
        const val DEFAULT_DIM_WHEN_IDLE = false
        const val DEFAULT_TUCK_AWAY = true
        const val DEFAULT_SETTINGS_PILL = true
        const val DEFAULT_SCREENSHOT_PILL = true
        const val DEFAULT_PRINT_PILL = true
        const val DEFAULT_STUFF_PILL = true
        const val DEFAULT_TIMER_SAY_STOP = true
        const val DEFAULT_TIMER_MODEL = "claude-sonnet-5-6"
        const val DEFAULT_KEEP_RECENT = false
        const val DEFAULT_LANGUAGES = ""
        const val DEFAULT_GLYPH_BUILT_IN = true
        const val DEFAULT_ASK_PAGE = false
        const val DEFAULT_TIMER_RENAME = false
        const val DEFAULT_KEEP_TIMER_HISTORY = false
        const val DEFAULT_POWER_BUTTON_STOPS_RING = true
        const val DEFAULT_ROTATE_DOT = false
        const val DEFAULT_THEME_MODE = "system"

        const val SERVICE_OPENAI = "openai"
        const val SERVICE_CLAUDE = "claude"

        fun splitList(raw: String): List<String> =
            raw.split('\n', ',').map { it.trim() }.filter { it.isNotEmpty() }.distinct()
    }
}
