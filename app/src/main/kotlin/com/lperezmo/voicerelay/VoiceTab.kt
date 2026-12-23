package com.lperezmo.voicerelay

import android.view.View
import android.view.ViewGroup
import android.widget.LinearLayout
import com.google.android.material.slider.Slider

/**
 * The Voice tab: the wake word and what goes with it, timers by voice, and the listening
 * sensitivity both share, and whistles for Signs & Whistle when that app is installed. The two switches ask for permissions first, so the host owns them.
 */
class VoiceTab(host: SettingsHost) : TabPage(host, Tab.VOICE, "Voice") {
    private val activity = host.activity

    // V1: wake word
    private val wakeRow: SettingsUi.SwitchRow = ui.switchRow("Wake word") { host.toggleWakeWord() }
    private val wakeDetail: LinearLayout
    private val phraseRow: SettingsUi.Row
    private val resumeRow: SettingsUi.SwitchRow
    private val overlayRow: SettingsUi.StatusRow

    // V2: timers by voice
    private val timerRow: SettingsUi.SwitchRow = ui.switchRow("Timers by voice") { host.toggleTimerWake() }
    private val timerDetail: LinearLayout
    private val timerPhraseRow: SettingsUi.Row
    private val timerModelRow: SettingsUi.Row
    private val timerKeysRow: SettingsUi.StatusRow
    private val pointer: SettingsUi.SummaryLine

    // V3: listening
    private val listeningCard: SettingsUi.Card
    private val sensitivityRow: SettingsUi.Row
    private val slider: Slider

    // V4: whistles
    private val whistlesCard: SettingsUi.Card
    private val whistlesRow: SettingsUi.SwitchRow

    init {
        val wakeCard = ui.card(column, kind = CardKind.ROWS)
        wakeCard.add(wakeRow.view)
        phraseRow = ui.row("Wake phrase") { host.dialogs.promptWakePhrase() }
        resumeRow = ui.switchRow("Resume music after Claude", VoiceText.RESUME_MUSIC) {
            settings.wakeResumeMedia = !settings.wakeResumeMedia
            host.refresh()
        }
        overlayRow = host.checkRow(Check.OVERLAY)
        wakeDetail = dividedStack(wakeCard, phraseRow.view, resumeRow.view, overlayRow.view)
        wakeCard.add(wakeDetail)

        val timerCard = ui.card(column, kind = CardKind.ROWS)
        timerCard.add(timerRow.view)
        timerPhraseRow = ui.row("Timer phrase") { host.dialogs.promptTimerPhrase() }
        timerModelRow = ui.row("Timer model") { host.dialogs.pickTimerModel() }
        timerKeysRow = ui.statusRow(
            "API keys",
            onAction = { promptMissingKey() },
            onClick = { if (!promptMissingKey()) host.openApiKeys() },
        )
        timerDetail = dividedStack(timerCard, timerPhraseRow.view, timerModelRow.view, timerKeysRow.view)
        timerCard.add(timerDetail)
        pointer = ui.summaryLine(indentDp = 0) {
            if (VoiceText.pointerOpensTimerPage(settings.timerPillEnabled, settings.timerWakeEnabled)) {
                host.openDetail(Tab.BUTTONS, Details.TIMER)
            } else {
                host.show(Tab.BUTTONS)
            }
        }
        timerCard.add(pointer.view)

        // One listener hears both phrases, so one sensitivity serves both.
        listeningCard = ui.card(column, "Listening")
        sensitivityRow = ui.row("Sensitivity")
        slider = Slider(activity).apply {
            valueFrom = WakeWord.MIN_SENSITIVITY.toFloat()
            valueTo = WakeWord.MAX_SENSITIVITY.toFloat()
            stepSize = 1f
            value = settings.wakeSensitivity.toFloat()
            contentDescription = "Sensitivity"
            addOnChangeListener { _, v, fromUser ->
                if (fromUser) {
                    settings.wakeSensitivity = v.toInt()
                    refresh()
                }
            }
            addOnSliderTouchListener(object : Slider.OnSliderTouchListener {
                override fun onStartTrackingTouch(slider: Slider) {}
                override fun onStopTrackingTouch(slider: Slider) = WakeWordService.reload(activity)
            })
        }
        val group = ui.group(sensitivityRow.view)
        group.addView(slider, matchWrap())
        listeningCard.add(group)

        whistlesCard = ui.card(column, kind = CardKind.ROWS)
        whistlesRow = ui.switchRow("Whistles") {
            settings.whistlesEnabled = !settings.whistlesEnabled
            // The mic reads the setting when it starts.
            WakeWordService.reload(activity)
            host.refresh()
        }
        whistlesCard.add(whistlesRow.view)
    }

    /**
     * Rows shown or hidden together under a switch. The card body draws the divider above
     * the stack; the stack draws its own between its rows, so it reads like the rest of the card.
     */
    private fun dividedStack(card: SettingsUi.Card, vararg rows: View): LinearLayout = ui.stack().apply {
        dividerDrawable = card.body.dividerDrawable
        showDividers = LinearLayout.SHOW_DIVIDER_MIDDLE
        for (v in rows) addView(v, matchWrap())
    }

    /** Opens the first missing key's dialog (OpenAI first); false when both are set. */
    private fun promptMissingKey(): Boolean {
        val which = VoiceText.missingKey(
            host.secrets.getApiKey().isNotBlank(),
            host.secrets.getAnthropicKey().isNotBlank(),
        ) ?: return false
        host.promptKey(which)
        return true
    }

    override fun refresh() {
        val on = settings.wakeWordEnabled
        // What the listener really uses: the default if the saved phrase no longer fits the model.
        val wake = WakeWordService.effectiveWake(activity)
        val keywords = wake.keywords
        wakeRow.switch.isChecked = on
        wakeRow.title.text = VoiceText.wakeTitle(wake.phrase)
        wakeRow.sub(VoiceText.wakeSubtitle(on, WakeWordService.running, wake.phrase, WakeWord.hasAccentVariants(keywords)))
        wakeDetail.visibility = if (on) View.VISIBLE else View.GONE
        phraseRow.sub(
            VoiceText.phraseSubtitle(
                wake.fellBack, settings.wakePhrase, wake.phrase, keywords.first().phones, keywords.size,
                handTyped = settings.wakePhones.isNotEmpty(),
            ),
        )
        resumeRow.switch.isChecked = settings.wakeResumeMedia
        overlayRow.show(SetupChecks.line(Check.OVERLAY, host.setup()))

        val timerOn = settings.timerWakeEnabled
        val timer = WakeWordService.effectiveTimer(activity)
        val openAiKey = host.secrets.getApiKey().isNotBlank()
        val anthropicKey = host.secrets.getAnthropicKey().isNotBlank()
        timerRow.switch.isChecked = timerOn
        timerRow.title.text = VoiceText.timerTitle(timer.phrase)
        timerRow.sub(
            VoiceText.timerSubtitle(
                on = timerOn,
                shadowed = WakeWord.shadowed(if (on) keywords else null, timer.keywords),
                openAiKey = openAiKey,
                anthropicKey = anthropicKey,
                running = WakeWordService.running,
                phrase = timer.phrase,
            ),
        )
        timerDetail.visibility = if (timerOn) View.VISIBLE else View.GONE
        timerPhraseRow.sub(
            VoiceText.phraseSubtitle(
                timer.fellBack, settings.timerPhrase, timer.phrase, timer.keywords.first().phones, timer.keywords.size,
                handTyped = false,
            ),
        )
        timerModelRow.sub(VoiceText.timerModel(AnthropicClient.displayName(settings.timerModel)))
        val (tone, detail, action) = VoiceText.timerKeys(openAiKey, anthropicKey, DailyCap.TIMER_REQUESTS_PER_DAY)
        timerKeysRow.show(tone, detail, action)
        pointer.show(VoiceText.POINTER)

        listeningCard.visible = VoiceText.listeningShown(on, timerOn)
        val level = settings.wakeSensitivity
        sensitivityRow.sub(VoiceText.sensitivity(level, WakeWord.MAX_SENSITIVITY, WakeWord.threshold(level)))
        if (slider.value.toInt() != level) slider.value = level.toFloat()

        whistlesCard.visible = SignsWhistle.installed(activity)
        whistlesRow.switch.isChecked = settings.whistlesEnabled
        whistlesRow.sub(
            VoiceText.whistlesSubtitle(
                on = settings.whistlesEnabled,
                allowed = SignsWhistle.allowed(activity),
                listening = on || timerOn,
                running = WakeWordService.running,
            ),
        )
    }

    private fun matchWrap() =
        LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
}
