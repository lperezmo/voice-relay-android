package com.lperezmo.voicerelay

import android.app.AlertDialog
import android.content.Intent
import android.net.Uri
import android.provider.Settings
import android.text.InputFilter
import android.text.InputType
import android.view.Gravity
import androidx.appcompat.app.AppCompatActivity
import kotlin.concurrent.thread

/** The settings screen's dialogs: keys, models, languages, vocabulary, prompts and disclosures. */
class SettingsDialogs(
    private val activity: AppCompatActivity,
    private val settings: AppSettings,
    private val secrets: SecretStore,
    private val usage: UsageStore,
    private val ui: SettingsUi,
    private val refresh: () -> Unit,
) {
    private fun editText(hint: String, value: String, type: Int) = ui.editText(hint, value, type)
    private fun padded(view: android.view.View) = ui.padded(view)
    private fun toast(msg: String) = ui.toast(msg)

    fun promptWakePhrase() = WakePhraseDialog(activity, settings, secrets, usage, ui, refresh).show()

    /** The same editor and checks, for the phrase that sets a timer by voice. */
    fun promptTimerPhrase() =
        WakePhraseDialog(activity, settings, secrets, usage, ui, refresh, WakePhraseDialog.Slot.TIMER).show()

    /** The Claude model that works out a spoken timer request. */
    fun pickTimerModel() = pickClaudeModel("Timer model", settings.timerModel, AppSettings.DEFAULT_TIMER_MODEL) {
        settings.timerModel = it
    }

    /** Explains the overlay permission before sending the user to system settings. */
    fun showOverlayDisclosure() {
        if (Settings.canDrawOverlays(activity)) {
            toast("Already allowed")
            return
        }
        AlertDialog.Builder(activity)
            .setTitle("Display over other apps")
            .setMessage(
                "Android does not let an app open another app while you are using something else " +
                    "or the screen is off. Allowing Voice Relay to display over other apps is the " +
                    "exemption that lets the wake word open Claude from anywhere.\n\n" +
                    "Voice Relay does not draw anything with this permission."
            )
            .setPositiveButton("Open settings") { _, _ ->
                activity.startActivity(
                    Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:${activity.packageName}"))
                )
            }
            .setNegativeButton("Not now", null)
            .show()
    }

    /** Explains the accessibility use before sending the user to system settings. */
    fun showAccessibilityDisclosure() {
        AlertDialog.Builder(activity)
            .setTitle("Accessibility access")
            .setMessage(
                "Voice Relay uses the accessibility service to show the floating dictation button " +
                    "and to type your dictated text into the text field you are using.\n\n" +
                    "To know where to type, it watches which text field is focused, in every app. " +
                    "It reads a field's text only when you dictate into it, fix its grammar, or undo " +
                    "a change there. It does not record the screen, and stores screen content only " +
                    "when you ask for a screenshot.\n\n" +
                    "A V drawn on the Screenshot pill's track saves one picture of the screen to your " +
                    "screenshots folder. Its PC and Claude stops also hand that picture to Tidy Files or " +
                    "Phone Relay on this phone; the Save stop sends it nowhere.\n\n" +
                    "If you turn on Ask the Page, it takes one picture of the screen when the Glyph canvas " +
                    "opens. The picture stays in memory, only the parts you circle (or the whole screen, when you " +
                    "tap the whole-screen button for that question) go to Anthropic with your " +
                    "handwriting, and it is gone when the canvas closes. The name of the app under the canvas " +
                    "and its screen title go with the question, as text.\n\n" +
                    "Your audio goes only to OpenAI. The text it cleans up or fixes goes to OpenAI too, or to " +
                    "Anthropic if you choose Claude for cleanup. Both use your own API keys."
            )
            .setPositiveButton("Open settings") { _, _ -> activity.startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)) }
            .setNegativeButton("Not now", null)
            .show()
    }

    fun confirmUsageReset() {
        AlertDialog.Builder(activity)
            .setTitle("Reset usage?")
            .setMessage("Clears this month and the running total on this phone. Your OpenAI account is not affected.")
            .setPositiveButton("Reset") { _, _ -> usage.reset(); refresh() }
            .setNegativeButton("Cancel", null)
            .show()
    }

    fun promptApiKey() {
        val input = editText("sk-...", "", InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD)
        AlertDialog.Builder(activity)
            .setTitle("OpenAI API key")
            .setMessage("Leave empty and save to remove the stored key.")
            .setView(padded(input))
            .setPositiveButton("Save") { _, _ ->
                secrets.setApiKey(input.text.toString().filterNot { it.isWhitespace() })
                refresh()
                refreshModelCache(silent = true)
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    fun promptAnthropicKey() {
        val input = editText("sk-ant-...", "", InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD)
        AlertDialog.Builder(activity)
            .setTitle("Anthropic API key")
            .setMessage("Used only for Claude cleanup, the grammar fix and Ask the Page on the Glyph canvas; " +
                "speech to text still uses your OpenAI key. " +
                "Stored encrypted on this device. Leave empty and save to remove the stored key.")
            .setView(padded(input))
            .setPositiveButton("Save") { _, _ ->
                secrets.setAnthropicKey(input.text.toString().filterNot { it.isWhitespace() })
                refresh()
                refreshModelCache(silent = true, claude = true)
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    /** OpenAI or Claude for cleanup and the grammar fix. Choosing Claude with no key asks for one. */
    // --- Type on a computer ---

    private fun computers() = Computers.fromJson(secrets.getComputers())

    private fun typeOn(fingerprint: String) {
        settings.typeOn = fingerprint
        ComputerTileService.requestUpdate(activity)
        WhisperAccessibilityService.instance?.refreshTarget()
        refresh()
    }

    fun pickTypeOn() {
        val list = computers()
        if (list.isEmpty()) return promptAddComputer()
        val names = listOf(Computers.THIS_PHONE) + list.map { it.name }
        val current = list.indexOfFirst { it.fingerprint == settings.typeOn } + 1
        AlertDialog.Builder(activity)
            .setTitle("Dictation types on")
            .setSingleChoiceItems(names.toTypedArray(), current) { dialog, which ->
                dialog.dismiss()
                typeOn(if (which == 0) "" else list[which - 1].fingerprint)
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    fun promptAddComputer() {
        val input = editText("voicerelay://computer?...", "", InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_URI)
        AlertDialog.Builder(activity)
            .setTitle("Add a computer")
            .setMessage(
                "On the computer, run the Voice Relay receiver's setup. It shows a pairing link and a QR code. " +
                    "Scan the code with the camera, or paste the link here."
            )
            .setView(padded(input))
            .setPositiveButton("Add") { _, _ ->
                val computer = Computers.parseLink(input.text.toString())
                if (computer == null) toast("That is not a pairing link") else confirmAddComputer(computer)
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    /** Asks before a computer is added: a link can come from anywhere, and dictation would go to it. */
    fun confirmAddComputer(computer: Computer) {
        AlertDialog.Builder(activity)
            .setTitle("Add this computer?")
            .setMessage(Computers.confirmAdd(computer))
            .setPositiveButton("Add and type there") { _, _ ->
                secrets.setComputers(Computers.toJson(Computers.add(computers(), computer)))
                typeOn(computer.fingerprint)
                thread {
                    val error = ComputerClient(computer).ping()
                    activity.runOnUiThread { toast(error ?: "${computer.name} is ready") }
                }
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    fun pickRemoveComputer() {
        val list = computers()
        if (list.isEmpty()) return
        AlertDialog.Builder(activity)
            .setTitle("Remove a computer")
            .setItems(list.map { it.name }.toTypedArray()) { _, which ->
                val gone = list[which]
                secrets.setComputers(Computers.toJson(Computers.remove(list, gone.fingerprint)))
                typeOn(if (settings.typeOn == gone.fingerprint) "" else settings.typeOn)
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    // --- Timer history ---

    private val timers get() = TimerController.get(activity)
    private var historyDialog: AlertDialog? = null

    /** A list or detail snapshot could expire while Settings is in the background. */
    fun dismissTimerHistory() {
        historyDialog?.dismiss()
    }

    private fun AlertDialog.Builder.showHistoryDialog() {
        historyDialog = setOnDismissListener { if (historyDialog === it) historyDialog = null }.show()
    }

    /** Times the way the phone shows them: its time zone, and 24 hours if that is how its clock is set. */
    private fun clock() = TimerHistory.Clock(
        java.time.ZoneId.systemDefault(), android.text.format.DateFormat.is24HourFormat(activity),
    )

    /** Turning it off deletes the list, so that asks first when there is something to lose. */
    fun toggleKeepTimerHistory() {
        if (!settings.keepTimerHistory) {
            timers.turnOnHistory()
            return refresh()
        }
        val count = timers.history().size
        fun off() {
            timers.turnOffHistory()
            refresh()
        }
        if (count == 0) return off()
        AlertDialog.Builder(activity)
            .setTitle("Stop keeping timer history?")
            .setMessage(if (count == 1) "The 1 kept timer is deleted from the history." else "The $count kept timers are deleted from the history.")
            .setPositiveButton("Turn off and delete") { _, _ -> off() }
            .setNegativeButton("Cancel", null)
            .show()
    }

    fun showTimerHistory() {
        val list = timers.history()
        if (list.isEmpty()) return toast("No timers kept yet")
        val now = System.currentTimeMillis()
        val clock = clock()
        AlertDialog.Builder(activity)
            .setTitle("Timer history")
            .setItems(list.map { TimerHistory.line(it, now, clock) }.toTypedArray()) { _, which ->
                showPastTimer(list[which].id)
            }
            .setNeutralButton("Delete all") { _, _ -> confirmClearTimerHistory(list.size) }
            .setNegativeButton("Close", null)
            .showHistoryDialog()
    }

    private fun confirmClearTimerHistory(count: Int) {
        AlertDialog.Builder(activity)
            .setTitle("Delete the timer history?")
            .setMessage(if (count == 1) "The 1 kept timer is deleted from the history." else "The $count kept timers are deleted from the history.")
            .setPositiveButton("Delete all") { _, _ ->
                timers.clearHistory()
                refresh()
            }
            .setNegativeButton("Cancel") { _, _ -> showTimerHistory() }
            .show()
    }

    private fun showPastTimer(id: Int) {
        val entry = timers.history().firstOrNull { it.id == id } ?: return showTimerHistory()
        AlertDialog.Builder(activity)
            .setTitle(TimerHistory.title(entry))
            .setMessage(TimerHistory.details(entry, System.currentTimeMillis(), clock()))
            .setPositiveButton("Delete") { _, _ ->
                timers.deleteFromHistory(entry.id)
                refresh()
                if (timers.history().isNotEmpty()) showTimerHistory()
            }
            .setNegativeButton("Back") { _, _ -> showTimerHistory() }
            .showHistoryDialog()
    }

    // --- Recent dictations ---

    private val recent get() = RecentStore(secrets, settings)

    /** Shows a dialog that holds dictated text: kept out of screenshots, screen sharing and the recent-apps picture. */
    private fun showSecure(builder: AlertDialog.Builder) {
        val dialog = builder.create()
        dialog.window?.addFlags(android.view.WindowManager.LayoutParams.FLAG_SECURE)
        dialog.show()
    }

    /** Turning it off deletes the list, so that asks first when there is something to lose. */
    fun toggleKeepRecent() {
        if (!settings.keepRecent) {
            settings.keepRecent = true
            return refresh()
        }
        val count = recent.list().size
        fun off() {
            recent.turnOff()
            refresh()
        }
        if (count == 0) return off()
        AlertDialog.Builder(activity)
            .setTitle("Stop keeping dictations?")
            .setMessage(if (count == 1) "The 1 kept dictation is deleted." else "The $count kept dictations are deleted.")
            .setPositiveButton("Turn off and delete") { _, _ -> off() }
            .setNegativeButton("Cancel", null)
            .show()
    }

    fun showRecent() {
        val list = recent.list()
        if (list.isEmpty()) return toast("No dictations kept yet")
        val now = System.currentTimeMillis()
        val clock = clock()
        val lines = list.map {
            val ago = android.text.format.DateUtils.getRelativeTimeSpanString(
                it.at, now, android.text.format.DateUtils.MINUTE_IN_MILLIS,
            )
            "${clock.at(it.at, now)} · $ago\n${RecentDictations.preview(it.text)}"
        }
        showSecure(
            AlertDialog.Builder(activity)
                .setTitle("Recent dictations")
                .setItems(lines.toTypedArray()) { _, which -> showDictation(list[which]) }
                .setNeutralButton("Delete all") { _, _ ->
                    recent.clear()
                    refresh()
                }
                .setNegativeButton("Close", null)
        )
    }

    private fun showDictation(entry: Dictation) {
        val paired = computers()
        val builder = AlertDialog.Builder(activity)
            .setMessage(if (entry.locked) "${RecentDictations.LOCKED_NOTE}\n\n${entry.text}" else entry.text)
            .setPositiveButton("Copy") { _, _ ->
                TextInjector.copySensitive(activity, entry.text)
                toast("Copied")
            }
            .setNegativeButton("Back") { _, _ -> showRecent() }
        // Like a dictation stopped on the lock screen, one made there never goes to a computer.
        if (paired.isNotEmpty() && !entry.locked) {
            builder.setNeutralButton("Type on a computer") { _, _ -> typeAgain(entry.text, paired) }
        }
        showSecure(builder)
    }

    /** Sends a kept dictation to a paired computer: the only one, or the one picked. */
    private fun typeAgain(text: String, paired: List<Computer>) {
        fun send(computer: Computer) = thread {
            val error = ComputerClient(computer).type(text)
            activity.runOnUiThread { toast(error ?: Computers.typed(computer.name)) }
        }
        if (paired.size == 1) {
            send(paired[0])
            return
        }
        AlertDialog.Builder(activity)
            .setTitle("Type on")
            .setItems(paired.map { it.name }.toTypedArray()) { _, which -> send(paired[which]) }
            .setNegativeButton("Cancel", null)
            .show()
    }

    fun pickCleanupService() {
        val services = listOf(AppSettings.SERVICE_OPENAI, AppSettings.SERVICE_CLAUDE)
        AlertDialog.Builder(activity)
            .setTitle("Cleanup service")
            .setSingleChoiceItems(arrayOf("OpenAI", "Claude, by Anthropic"), services.indexOf(settings.cleanupService)) { dialog, which ->
                dialog.dismiss()
                settings.cleanupService = services[which]
                refresh()
                if (settings.claudeCleanup && secrets.getAnthropicKey().isBlank()) promptAnthropicKey()
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    fun pickTranscriptionModel() {
        pickModel("Transcription model", AppSettings.DEFAULT_TRANSCRIPTION_MODEL, OpenAiClient::transcriptionModels) {
            settings.transcriptionModel = it
        }
    }

    fun pickCleanupModel() {
        if (settings.claudeCleanup) {
            pickClaudeModel("Claude model", settings.claudeModel, AppSettings.DEFAULT_CLAUDE_MODEL) {
                settings.claudeModel = it
            }
        } else {
            pickModel("Cleanup model", AppSettings.DEFAULT_CLEANUP_MODEL, OpenAiClient::cleanupModels) {
                settings.cleanupModel = it
            }
        }
    }

    /** Haiku, Sonnet or Opus in one tap; the last row lists every Claude model the key can use. */
    private fun pickClaudeModel(title: String, current: String, default: String, onPick: (String) -> Unit) {
        val tiers = AnthropicClient.TIERS
        val labels = tiers.map { it.label } + "Another Claude model..."
        AlertDialog.Builder(activity)
            .setTitle(title)
            .setSingleChoiceItems(labels.toTypedArray(), tiers.indexOfFirst { it.id == current }) { dialog, which ->
                dialog.dismiss()
                if (which < tiers.size) {
                    onPick(tiers[which].id)
                    refresh()
                } else {
                    pickModel(title, default, AnthropicClient::cleanupModels, claude = true, onPick = onPick)
                }
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    fun promptLanguages() {
        val input = editText("en, es", settings.languages.joinToString(", "), InputType.TYPE_CLASS_TEXT)
        AlertDialog.Builder(activity)
            .setTitle("Languages")
            .setMessage("Two-letter codes of the languages you dictate in, comma-separated. Leave empty to auto-detect.")
            .setView(padded(input))
            .setPositiveButton("Save") { _, _ ->
                settings.languages = AppSettings.splitList(input.text.toString())
                refresh()
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    /**
     * The vocabulary editor. A whole list can be pasted in: one term per line or
     * comma-separated, list markers dropped. The hint shows a few examples.
     */
    fun promptVocabulary() {
        val input = editText(Vocabulary.EXAMPLES, settings.vocabulary.joinToString("\n"),
            InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE).apply {
            minLines = 5
            maxLines = 12
            isVerticalScrollBarEnabled = true
            gravity = Gravity.TOP or Gravity.START
        }
        AlertDialog.Builder(activity)
            .setTitle("Vocabulary")
            .setMessage(
                "Names, products, and jargon to spell exactly, one per line or comma-separated. You can paste a whole list. " +
                    "Put the terms you say most at the top: transcription reads the first ones that fit " +
                    "(about ${Vocabulary.TRANSCRIPTION_CHARS} characters), and cleanup gets all of them, with an instruction " +
                    "never to swap one for a word that sounds like it."
            )
            .setView(padded(input))
            .setPositiveButton("Save") { _, _ ->
                settings.vocabulary = Vocabulary.fromPaste(input.text.toString())
                refresh()
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    /**
     * Notes for naming food: hints that go to Claude with every Snap and Snap many photo
     * ([FoodNotes]), like "I never buy cheesecake". At most [FoodNotes.MAX_CHARS] characters.
     */
    fun promptFoodNotes() {
        val input = editText(FoodNotes.HINT, settings.foodNotes,
            InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE or InputType.TYPE_TEXT_FLAG_CAP_SENTENCES).apply {
            minLines = 3
            maxLines = 8
            isVerticalScrollBarEnabled = true
            gravity = Gravity.TOP or Gravity.START
            filters = arrayOf(InputFilter.LengthFilter(FoodNotes.MAX_CHARS))
        }
        AlertDialog.Builder(activity)
            .setTitle(ButtonsText.FOOD_NOTES)
            .setMessage(
                "Hints for Snap and Many when Claude names food: what you never buy, what a container usually holds. " +
                    "They go to Anthropic with each photo; what the photo clearly shows still wins. " +
                    "At most ${FoodNotes.MAX_CHARS} characters."
            )
            .setView(padded(input))
            .setPositiveButton("Save") { _, _ ->
                settings.foodNotes = input.text.toString()
                refresh()
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    /** Edits your own cleanup prompt. Saving selects Custom; the presets are left alone. */
    fun promptCustomPrompt() {
        val input = editText("Prompt", settings.customPrompt,
            InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE).apply {
            minLines = 3
            gravity = Gravity.TOP or Gravity.START
        }
        AlertDialog.Builder(activity)
            .setTitle("Edit custom prompt")
            .setView(padded(input))
            .setPositiveButton("Save and use") { _, _ ->
                val text = input.text.toString().trim().ifBlank { Prompts.DEFAULT }
                settings.customPrompt = text
                settings.promptPreset = Prompts.CUSTOM_KEY
                refresh()
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    /**
     * Edits the grammar-fix prompt, used by the long-press fix and the Fix grammar
     * selection menu. Separate from the cleanup prompt: that text was dictated,
     * this text was typed.
     */
    fun promptFixPrompt() {
        val input = editText("Prompt", settings.fixPrompt,
            InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE).apply {
            minLines = 3
            gravity = Gravity.TOP or Gravity.START
        }
        AlertDialog.Builder(activity)
            .setTitle("Grammar fix prompt")
            .setMessage("Sent when you long-press the button or use Fix grammar in the selection menu.")
            .setView(padded(input))
            .setPositiveButton("Save") { _, _ ->
                settings.fixPrompt = input.text.toString().trim().ifBlank { Prompts.TYPED }
                refresh()
            }
            .setNeutralButton("Use default") { _, _ ->
                settings.resetFixPrompt()
                refresh()
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    /**
     * Model picker filled from the key's own /v1/models list (cached), so only
     * models that exist for this key are offered. "Other" accepts any slug.
     */
    private fun pickModel(
        title: String,
        default: String,
        filter: (List<String>) -> List<String>,
        claude: Boolean = false,
        onPick: (String) -> Unit,
    ) {
        fun show(ids: List<String>) {
            val options = (listOf(default) + filter(ids)).distinct() + OTHER
            AlertDialog.Builder(activity)
                .setTitle(title)
                .setItems(options.toTypedArray()) { _, which ->
                    if (options[which] == OTHER) promptModelSlug(title) { onPick(it); refresh() }
                    else { onPick(options[which]); refresh() }
                }
                .show()
        }
        val cached = if (claude) settings.cachedClaudeModelIds else settings.cachedModelIds
        if (cached.isNotEmpty()) {
            show(cached)
            refreshModelCache(silent = true, claude = claude)
        } else {
            refreshModelCache(silent = false, claude = claude) { show(it) }
        }
    }

    private fun promptModelSlug(title: String, onSave: (String) -> Unit) {
        val input = editText("model id", "", InputType.TYPE_CLASS_TEXT)
        AlertDialog.Builder(activity)
            .setTitle(title)
            .setView(padded(input))
            .setPositiveButton("Use") { _, _ -> input.text.toString().trim().takeIf { it.isNotEmpty() }?.let(onSave) }
            .setNegativeButton("Cancel", null)
            .show()
    }

    /** Fetches the model list for OpenAI, or for Anthropic when [claude], into its cache. */
    private fun refreshModelCache(silent: Boolean, claude: Boolean = false, then: ((List<String>) -> Unit)? = null) {
        val key = if (claude) secrets.getAnthropicKey() else secrets.getApiKey()
        if (key.isBlank()) {
            if (!silent) toast(if (claude) "Set your Anthropic API key first" else "Set your API key first")
            then?.invoke(emptyList())
            return
        }
        if (!silent) toast("Loading models...")
        thread {
            val ids = if (claude) AnthropicClient(key).listModels() else OpenAiClient(key).listModels()
            activity.runOnUiThread {
                when {
                    ids != null && claude -> settings.cachedClaudeModelIds = ids
                    ids != null -> settings.cachedModelIds = ids
                    !silent -> toast("Could not load models; showing defaults")
                }
                then?.invoke(ids ?: emptyList())
            }
        }
    }

    companion object {
        private const val OTHER = "Other (type a model id)"
    }
}
