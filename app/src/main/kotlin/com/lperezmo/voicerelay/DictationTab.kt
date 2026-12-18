package com.lperezmo.voicerelay

import android.os.Bundle
import android.text.SpannableString
import android.text.Spanned
import android.text.TextUtils
import android.text.style.ForegroundColorSpan
import android.view.View
import android.widget.LinearLayout
import android.widget.TextView

/** Dictation: transcription (OpenAI), cleanup with its service and model, and the grammar fix prompt. */
class DictationTab(host: SettingsHost) : TabPage(host, Tab.DICTATION, "Dictation") {
    private val dialogs = host.dialogs

    // D1 Transcription
    private val openAiKey = KeyStatusRow(host, ApiKey.OPENAI, "Not set. Dictation needs it.")
    private val liveRow: SettingsUi.SwitchRow
    private val modelRow: SettingsUi.Row
    private val languagesRow: SettingsUi.Row
    private val vocabularyRow: SettingsUi.Row

    // D2 Cleanup
    private val cleanupRow: SettingsUi.SwitchRow
    private val promptGroup: LinearLayout
    private val presets: SettingsUi.Segmented
    private val presetNote: TextView
    private val customPromptRow: SettingsUi.Row
    private val serviceFold: SettingsUi.ActionRow
    private val foldBody: LinearLayout
    private val serviceRow: SettingsUi.Row
    private val anthropicKey = KeyStatusRow(host, ApiKey.ANTHROPIC, "Not set. Until then, dictation inserts the raw transcript.")
    private val cleanupModelRow: SettingsUi.Row

    // D3 Grammar fix
    private val fixRow: SettingsUi.Row

    // D4 Type on a computer
    private val typeOnRow: SettingsUi.Row
    private val removeComputerRow: SettingsUi.Row

    // D5 Recent dictations
    private val recentRow: SettingsUi.SwitchRow
    private val recentListRow: SettingsUi.Row

    /** Whether the Service and model fold is open; null until the first refresh (or a restore) decides. */
    private var serviceOpen: Boolean? = null

    init {
        val transcription = ui.card(column, "Transcription")
        transcription.add(openAiKey.view)
        liveRow = ui.switchRow("Live transcription") {
            settings.liveTranscription = !settings.liveTranscription
            host.refresh()
        }
        transcription.add(liveRow.view)
        modelRow = ui.row("Transcription model") { dialogs.pickTranscriptionModel() }
        transcription.add(modelRow.view)
        languagesRow = ui.row("Languages") { dialogs.promptLanguages() }
        transcription.add(languagesRow.view)
        vocabularyRow = ui.row("Vocabulary") { dialogs.promptVocabulary() }
        twoLines(vocabularyRow)
        transcription.add(vocabularyRow.view)

        val cleanup = ui.card(column, "Cleanup")
        cleanupRow = ui.switchRow("Clean up transcript") {
            settings.cleanupEnabled = !settings.cleanupEnabled
            host.refresh()
        }
        cleanup.add(cleanupRow.view)

        presets = ui.segmented(DictationText.PRESETS) { i ->
            settings.promptPreset = DictationText.presetKey(i)
            host.refresh()
        }
        presetNote = ui.note("")
        customPromptRow = ui.row("Edit custom prompt") { dialogs.promptCustomPrompt() }
        twoLines(customPromptRow)
        promptGroup = ui.group(
            ui.note("Prompt").apply { setPadding(0, ui.dp(10), 0, ui.dp(6)) },
            presets.view,
            presetNote,
            customPromptRow.view,
        )
        cleanup.add(promptGroup)

        serviceFold = ui.actionRow("Service and model", "", "Edit", Look.TEXT) {
            serviceOpen = serviceOpen != true
            refresh()
        }
        serviceRow = ui.row("Cleanup service") { dialogs.pickCleanupService() }
        cleanupModelRow = ui.row("Cleanup model") { dialogs.pickCleanupModel() }
        foldBody = ui.group(serviceRow.view, anthropicKey.view, cleanupModelRow.view)
        cleanup.add(ui.group(serviceFold.view, foldBody))

        val grammar = ui.card(column, "Grammar fix")
        fixRow = ui.row("Fix prompt") { dialogs.promptFixPrompt() }
        twoLines(fixRow)
        grammar.add(ui.group(fixRow.view, ui.note(DictationText.FIX_NOTE)))

        val computer = ui.card(column, "Type on a computer")
        typeOnRow = ui.row("Dictation types on") { dialogs.pickTypeOn() }
        twoLines(typeOnRow)
        computer.add(typeOnRow.view)
        val addRow = ui.row("Add a computer", Computers.ADD_ROW) { dialogs.promptAddComputer() }
        addRow.subtitle.maxLines = 3
        computer.add(addRow.view)
        removeComputerRow = ui.row("Remove a computer") { dialogs.pickRemoveComputer() }
        twoLines(removeComputerRow)
        computer.add(ui.group(removeComputerRow.view, ui.note(Computers.CARD_NOTE)))

        val recent = ui.card(column, "Recent dictations")
        recentRow = ui.switchRow("Keep recent dictations") { dialogs.toggleKeepRecent() }
        recent.add(recentRow.view)
        recentListRow = ui.row("Show recent dictations") { dialogs.showRecent() }
        recent.add(ui.group(recentListRow.view, ui.note(RecentDictations.CARD_NOTE)))
    }

    override fun refresh() {
        val live = settings.liveTranscription
        openAiKey.refresh()
        liveRow.switch.isChecked = live
        liveRow.sub(DictationText.live(live, settings.liveModel))
        modelRow.sub(DictationText.model(live, settings.transcriptionModel))
        languagesRow.sub(DictationText.languages(settings.languages))
        val terms = settings.vocabulary
        vocabularyRow.sub(DictationText.vocabulary(terms, Vocabulary.forTranscription(terms).size))

        val claude = settings.claudeCleanup
        cleanupRow.switch.isChecked = settings.cleanupEnabled
        cleanupRow.sub(DictationText.cleanup(claude))
        promptGroup.visibility = if (settings.cleanupEnabled) View.VISIBLE else View.GONE
        val preset = settings.promptPreset
        presets.selected = DictationText.presetIndex(preset)
        presetNote.text = DictationText.presetNote(preset)
        // Shown with every preset, as before: the prompt can be read and edited without switching to it.
        customPromptRow.sub(settings.customPrompt)

        val modelLabel = if (claude) AnthropicClient.displayName(settings.claudeModel) else settings.cleanupModel
        val (summary, needsKey) = DictationText.serviceSummary(claude, modelLabel, host.secrets.getAnthropicKey())
        serviceFold.sub(summary)
        if (needsKey) {
            serviceFold.subtitle.text = SpannableString(summary).apply {
                val start = summary.length - DictationText.NEEDS_KEY.length
                setSpan(ForegroundColorSpan(ui.color(R.color.attention)), start, summary.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
            }
        }
        // Starts open when Claude has no key, so the missing key is in sight.
        val open = serviceOpen ?: needsKey.also { serviceOpen = it }
        val action = if (open) "Done" else "Edit"
        serviceFold.button.text = action
        serviceFold.button.contentDescription = "$action: Service and model"
        foldBody.visibility = if (open) View.VISIBLE else View.GONE
        serviceRow.sub(DictationText.service(claude))
        anthropicKey.view.visibility = if (claude) View.VISIBLE else View.GONE
        anthropicKey.refresh()
        cleanupModelRow.sub(modelLabel)

        fixRow.sub(settings.fixPrompt)

        val computers = Computers.fromJson(host.secrets.getComputers())
        typeOnRow.sub(Computers.typeOnRow(computers, settings.typeOn))
        removeComputerRow.view.visibility = if (computers.isEmpty()) View.GONE else View.VISIBLE
        removeComputerRow.sub(Computers.removeRow(computers))

        val keep = settings.keepRecent
        recentRow.switch.isChecked = keep
        recentRow.sub(RecentDictations.switchNote(keep))
        recentListRow.view.visibility = if (keep) View.VISIBLE else View.GONE
        if (keep) recentListRow.sub(RecentDictations.listNote(RecentStore(host.secrets, settings).list().size))
    }

    override fun onSave(out: Bundle) {
        serviceOpen?.let { out.putBoolean(stateKey("serviceOpen"), it) }
    }

    override fun onRestore(saved: Bundle) {
        if (saved.containsKey(stateKey("serviceOpen"))) serviceOpen = saved.getBoolean(stateKey("serviceOpen"))
    }

    private fun twoLines(row: SettingsUi.Row) {
        row.subtitle.maxLines = 2
        row.subtitle.ellipsize = TextUtils.TruncateAt.END
    }
}
