package com.lperezmo.voicerelay

import android.content.Intent
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.LinearLayout
import com.lperezmo.voicerelay.glyph.CanvasActivity

/**
 * Home: is dictation ready (the hero, with the buttons toggle), what to fix (Setup: every
 * permission the app uses, problems first and the rest folded), the two API keys (the only
 * place they are edited), usage, and links to Other apps and the licenses.
 */
class HomeTab(host: SettingsHost) : TabPage(host, Tab.HOME, null) {

    private val themeToggle = ui.themeToggle { host.setThemeMode(it) }

    // Hero
    private val heroMark = FrameLayout(ui.context)
    private val heroDot = ui.dot(Tone.OK, 18)
    private val heroWord = ui.text("", 24f, R.color.ok, medium = true)
    private val heroLine = ui.text("", 15f, R.color.text_primary)
    private val heroNote = ui.note("")
    private val heroText = ui.stack()
    private val buttonsButton = ui.button("", Look.TONAL) { host.toggleButtons() }
    private val canvasButton = ui.button("Open the canvas", Look.OUTLINE) {
        host.open(Intent(host.activity, CanvasActivity::class.java))
    }

    // Setup
    private val setupCard: SettingsUi.Card
    private val setupSummary = ui.text("", 13f, R.color.ok, medium = true)
    private val checkRows: Map<Check, SettingsUi.StatusRow>
    private val othersRow: SettingsUi.Row
    private val othersDot = ui.dot(Tone.OK)
    private val othersChevron: View
    private var othersOpen = false
    private var shownOrder = ""

    // API keys
    private val keysCard: SettingsUi.Card
    private val keysSummary = ui.text("", 13f, R.color.ok, medium = true)
    private val openAiRow: SettingsUi.ActionRow
    private val anthropicRow: SettingsUi.ActionRow

    // Usage
    private val monthRow: SettingsUi.Row
    private val totalRow: SettingsUi.Row

    init {
        column.addView(ui.titleRow(
            host.activity.getString(R.string.app_name),
            ui.tag("v${BuildConfig.VERSION_NAME}"),
            themeToggle.view,
        ))

        // --- Hero ---
        val hero = ui.card(column, kind = CardKind.HERO)
        heroMark.addView(heroDot, FrameLayout.LayoutParams(ui.dp(18), ui.dp(18), Gravity.CENTER))
        heroLine.setPadding(0, ui.dp(2), 0, 0)
        heroLine.setLineSpacing(0f, 1.1f)
        heroNote.setPadding(0, ui.dp(12), 0, 0)
        heroText.apply {
            // Read as one sentence by TalkBack, and announced when it changes.
            isFocusable = true
            accessibilityLiveRegion = View.ACCESSIBILITY_LIVE_REGION_POLITE
            addView(ui.line().apply {
                addView(heroMark, LinearLayout.LayoutParams(ui.dp(56), ui.dp(56)).apply { marginEnd = ui.dp(16) })
                addView(ui.stack().apply {
                    addView(heroWord)
                    addView(heroLine)
                }, LinearLayout.LayoutParams(0, WRAP, 1f))
            })
            addView(heroNote)
        }
        hero.add(heroText)
        hero.add(ui.line().apply {
            setPadding(0, ui.dp(16), 0, 0)
            addView(buttonsButton, LinearLayout.LayoutParams(0, WRAP, 1f))
            addView(canvasButton, LinearLayout.LayoutParams(0, WRAP, 1f).apply { marginStart = ui.dp(8) })
        })

        // --- Setup: rows are put in the body, in order, by refreshSetup ---
        setupCard = ui.card(column, "Setup")
        setupCard.header?.addView(setupSummary)
        checkRows = HOME_CHECKS.associateWith { host.checkRow(it) }
        othersRow = ui.navRow("", "") { toggleOthers() }
        othersRow.title.textSize = 15f
        othersChevron = othersRow.view.getChildAt(othersRow.view.childCount - 1)
        othersRow.view.addView(othersDot, 0, LinearLayout.LayoutParams(ui.dp(10), ui.dp(10)).apply {
            marginStart = ui.dp(4)
            marginEnd = ui.dp(14)
        })

        // --- API keys: the one place both keys are set ---
        keysCard = ui.card(column, "API keys")
        keysCard.header?.addView(keysSummary)
        openAiRow = ui.actionRow(ApiKey.OPENAI.short, "", "Set", Look.TONAL) { host.promptKey(ApiKey.OPENAI) }
        anthropicRow = ui.actionRow(ApiKey.ANTHROPIC.short, "", "Set", Look.TONAL) { host.promptKey(ApiKey.ANTHROPIC) }
        keysCard.add(openAiRow.view)
        keysCard.add(anthropicRow.view)
        keysCard.add(ui.note(
            "Stored encrypted on this device. Used by dictation, cleanup, timers by voice and Ask the Page."
        ))

        // --- Usage ---
        val usageCard = ui.card(column, "Usage (estimate)")
        usageCard.header?.addView(ui.button("Reset", Look.TEXT) { host.dialogs.confirmUsageReset() }.apply {
            minimumHeight = ui.dp(40)
            contentDescription = "Reset usage"
        })
        monthRow = ui.detailRow("This month")
        totalRow = ui.detailRow("Since reset")
        usageCard.add(ui.group(monthRow.view, totalRow.view))
        usageCard.add(ui.note("Counted on this phone from list prices. Your OpenAI usage page is the actual bill."))

        // --- Links ---
        column.addView(ui.line().apply {
            gravity = Gravity.CENTER
            addView(ui.button("Other apps", Look.TEXT) { showDetail(Details.OTHER_APPS) })
            addView(ui.button("Open-source licenses", Look.TEXT) {
                host.open(Intent(host.activity, LicensesActivity::class.java))
            }, LinearLayout.LayoutParams(WRAP, WRAP).apply { marginStart = ui.dp(4) })
        }, LinearLayout.LayoutParams(MATCH, WRAP).apply { topMargin = ui.dp(16) })

        addDetail(OtherAppsPage())
    }

    override fun refresh() {
        themeToggle.selected = settings.themeMode.ordinal
        val s = host.setup()
        refreshHero(s)
        refreshSetup(s)
        refreshKeys()
        refreshUsage()
    }

    override fun focus(anchor: String) {
        if (anchor == Anchors.API_KEYS) scrollTo(keysCard.view)
    }

    override fun onSave(out: Bundle) {
        out.putBoolean(stateKey("othersOpen"), othersOpen)
    }

    override fun onRestore(saved: Bundle) {
        othersOpen = saved.getBoolean(stateKey("othersOpen"))
    }

    private fun refreshHero(s: SetupState) {
        val service = WhisperAccessibilityService.instance
        val serviceOn = service != null
        val hidden = service?.buttonsHidden ?: false
        val hero = HomeLogic.hero(
            mic = s.microphone,
            accessibility = s.accessibility,
            openAiKey = host.secrets.getApiKey().isNotBlank(),
            claudeCleanupOn = settings.claudeCleanup && settings.cleanupEnabled,
            anthropicKey = host.secrets.getAnthropicKey().isNotBlank(),
        )
        val wakeOn = settings.wakeWordEnabled
        // What the listener really uses, as on the Voice tab. Only looked up while it is on.
        val phrase = if (wakeOn) WakeWordService.effectiveWake(host.activity).phrase else ""
        val note = HomeLogic.heroNote(serviceOn, hidden, wakeOn, WakeWordService.running, phrase)

        val fg = if (hero.ok) R.color.ok else R.color.attention
        val bg = if (hero.ok) R.color.ok_container else R.color.attention_container
        heroMark.background = ui.rounded(ui.color(bg), 28)
        (heroDot.background as GradientDrawable).setColor(ui.color(fg))
        heroWord.text = hero.word
        heroWord.setTextColor(ui.color(fg))
        heroLine.text = hero.line
        heroNote.text = note
        heroText.contentDescription = "${hero.word}. ${hero.line} $note"

        buttonsButton.text = HomeLogic.buttonsAction(serviceOn, hidden)
        canvasButton.visibility = if (settings.glyphBuiltIn) View.VISIBLE else View.GONE
    }

    private fun refreshSetup(s: SetupState) {
        val lines = HomeLogic.split(SetupChecks.home(s))
        val problems = lines.filter { it.status == CheckStatus.FIX }
        val fine = lines.filter { it.status != CheckStatus.FIX }

        setupSummary.text = HomeLogic.setupSummary(problems.size)
        setupSummary.setTextColor(ui.color(if (problems.isEmpty()) R.color.ok else R.color.attention))

        // The rows are built once; they are put back in order only when a check moves between the parts.
        val order = lines.joinToString("|") { "${it.check}:${it.status == CheckStatus.FIX}" }
        if (order != shownOrder) {
            shownOrder = order
            val body = setupCard.body
            body.removeAllViews()
            for (line in problems) body.addView(checkRows.getValue(line.check).view, LinearLayout.LayoutParams(MATCH, WRAP))
            body.addView(othersRow.view, LinearLayout.LayoutParams(MATCH, WRAP))
            for (line in fine) body.addView(checkRows.getValue(line.check).view, LinearLayout.LayoutParams(MATCH, WRAP))
        }
        for (line in lines) checkRows.getValue(line.check).show(line)

        othersRow.visible = fine.isNotEmpty()
        othersRow.title.text = HomeLogic.othersTitle(fine.size, problems.size)
        othersRow.sub(HomeLogic.othersSubtitle(fine))
        val idle = fine.any { it.status == CheckStatus.IDLE }
        (othersDot.background as GradientDrawable).setColor(ui.color(if (idle) R.color.neutral_dot else R.color.ok))
        // A check that was folded away and is now to fix must show again.
        for (line in problems) checkRows.getValue(line.check).visible = true
        for (line in fine) checkRows.getValue(line.check).visible = othersOpen
        othersChevron.rotation = if (othersOpen) 90f else 0f
        othersRow.view.stateDescription = if (othersOpen) "Expanded" else "Collapsed"
    }

    private fun toggleOthers() {
        othersOpen = !othersOpen
        refreshSetup(host.setup())
    }

    private fun refreshKeys() {
        val openAi = host.secrets.getApiKey()
        val anthropic = host.secrets.getAnthropicKey()
        // Claude cleanup, timers by voice, the timer pill's Say stop and Ask the Page all use the Anthropic key.
        val needed = (settings.claudeCleanup && settings.cleanupEnabled) || settings.timerWakeEnabled ||
            (settings.timerPillEnabled && settings.timerSayStop) || (settings.glyphBuiltIn && settings.askPageEnabled)
        val (summary, tone) = HomeLogic.keysSummary(openAi.isNotBlank(), anthropic.isNotBlank(), needed)
        keysSummary.text = summary
        keysSummary.setTextColor(ui.color(when (tone) {
            Tone.OK -> R.color.ok
            Tone.ATTENTION -> R.color.attention
            Tone.NEUTRAL -> R.color.text_secondary
        }))
        showKey(openAiRow, ApiKey.OPENAI, openAi, HomeLogic.maskOpenAi(openAi))
        showKey(anthropicRow, ApiKey.ANTHROPIC, anthropic, HomeLogic.maskAnthropic(anthropic))
    }

    private fun showKey(row: SettingsUi.ActionRow, which: ApiKey, key: String, masked: String) {
        val set = key.isNotBlank()
        row.sub(masked)
        row.subtitle.typeface = if (set) Typeface.MONOSPACE else Typeface.DEFAULT
        val action = if (set) "Change" else "Set"
        row.button.text = action
        row.button.contentDescription = "$action: ${which.title}"
        ui.styleButton(row.button, if (set) Look.TEXT else Look.TONAL)
    }

    private fun refreshUsage() {
        val usage = host.usage
        monthRow.sub(usage.thisMonth().summary())
        val since = usage.since.takeIf { it > 0 }?.let {
            " (since " + java.text.DateFormat.getDateInstance(java.text.DateFormat.MEDIUM).format(java.util.Date(it)) + ")"
        }.orEmpty()
        totalRow.sub(usage.allTime().summary() + since)
    }

    /** Lets Tasker, adb or another app drive Voice Relay. */
    private inner class OtherAppsPage : DetailPage(Details.OTHER_APPS, "Other apps") {
        private lateinit var row: SettingsUi.SwitchRow

        override fun build(column: LinearLayout) {
            row = ui.switchRow(
                "Allow other apps to control Voice Relay",
                "Lets Tasker, adb or any other app turn the wake word on or off, open Claude in voice mode, " +
                    "and hide or show the floating buttons.",
            ) {
                settings.externalControl = !settings.externalControl
                host.refresh()
            }
            ui.card(column, kind = CardKind.ROWS, topMarginDp = 8).add(row.view)
        }

        override fun refresh() {
            row.switch.isChecked = settings.externalControl
        }
    }

    private companion object {
        const val MATCH = ViewGroup.LayoutParams.MATCH_PARENT
        const val WRAP = ViewGroup.LayoutParams.WRAP_CONTENT
        val HOME_CHECKS = listOf(
            Check.MICROPHONE, Check.ACCESSIBILITY, Check.OVERLAY, Check.DND, Check.NOTIFICATIONS, Check.ALARMS,
            Check.WRITE_SETTINGS,
        )
    }
}
