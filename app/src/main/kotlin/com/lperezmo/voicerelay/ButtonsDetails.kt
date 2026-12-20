package com.lperezmo.voicerelay

import android.content.Intent
import android.provider.Settings
import android.widget.LinearLayout
import android.widget.TextView
import com.lperezmo.voicerelay.glyph.GlyphTileService
import com.lperezmo.voicerelay.glyph.Prefs as GlyphPrefs
import com.lperezmo.voicerelay.glyph.SettingsActivity as GlyphSettingsActivity

/** The pages a pill's summary line opens on the Buttons tab. Rows are built once; refresh updates them. */
private fun SettingsHost.pageNote(column: LinearLayout): TextView =
    ui.note("").also {
        it.setPadding(ui.dp(4), 0, ui.dp(4), 0)
        column.addView(it)
    }

/** The timer pill's options and how a finished timer rings (for timers by voice too). */
class TimerDetail(private val host: SettingsHost) : DetailPage(Details.TIMER, "Timer pill") {
    private val settings = host.settings
    private lateinit var note: TextView
    private lateinit var notifyRow: SettingsUi.StatusRow
    private lateinit var exactRow: SettingsUi.StatusRow
    private lateinit var powerRow: SettingsUi.SwitchRow
    private lateinit var pillCard: SettingsUi.Card
    private lateinit var renameRow: SettingsUi.SwitchRow
    private lateinit var sayRow: SettingsUi.SwitchRow
    private lateinit var historyRow: SettingsUi.SwitchRow
    private lateinit var historyListRow: SettingsUi.Row

    override fun build(column: LinearLayout) {
        val ui = host.ui
        note = host.pageNote(column)
        notifyRow = host.checkRow(Check.NOTIFICATIONS)
        exactRow = host.checkRow(Check.RING_ON_TIME)
        powerRow = ui.switchRow("Power button stops the ring") {
            settings.powerButtonStopsRing = !settings.powerButtonStopsRing
            TimerController.get(host.activity).refreshPowerButton()
            host.refresh()
        }
        ui.card(column, "Ringing").add(notifyRow.view).add(exactRow.view).add(powerRow.view)

        renameRow = ui.switchRow("Rename timers") {
            settings.timerRename = !settings.timerRename
            WhisperAccessibilityService.instance?.refreshTimerPill()
            host.refresh()
        }
        sayRow = ui.switchRow("Mic on the timer track") {
            settings.timerSayStop = !settings.timerSayStop
            host.refresh()
        }
        pillCard = ui.card(column, "On the pill").add(renameRow.view).add(sayRow.view)

        historyRow = ui.switchRow("Keep timer history") { host.dialogs.toggleKeepTimerHistory() }
        historyListRow = ui.row("Show timer history") { host.dialogs.showTimerHistory() }
        ui.card(column, "History").add(historyRow.view).add(ui.group(historyListRow.view, ui.note(TimerHistory.CARD_NOTE)))

        val pointer = ui.summaryLine(indentDp = 0) { host.show(Tab.VOICE) }
        pointer.show(ButtonsText.TIMER_POINTER)
        ui.card(column, kind = CardKind.ROWS).add(pointer.view)
    }

    override fun refresh() {
        val setup = host.setup()
        val pillOn = settings.timerPillEnabled
        note.text = ButtonsText.timerPill(pillOn, full = true)
        notifyRow.show(SetupChecks.line(Check.NOTIFICATIONS, setup))
        exactRow.show(SetupChecks.line(Check.RING_ON_TIME, setup))
        // It stops "hey timer" timers too, so it shows while either can set one.
        powerRow.visible = pillOn || settings.timerWakeEnabled
        powerRow.switch.isChecked = settings.powerButtonStopsRing
        powerRow.sub(ButtonsText.powerButton(settings.powerButtonStopsRing))
        pillCard.visible = pillOn
        renameRow.switch.isChecked = settings.timerRename
        renameRow.sub(ButtonsText.rename(settings.timerRename))
        sayRow.switch.isChecked = settings.timerSayStop
        sayRow.sub(ButtonsText.sayStop(settings.timerSayStop))
        val keep = settings.keepTimerHistory
        historyRow.switch.isChecked = keep
        historyRow.sub(TimerHistory.switchNote(keep))
        historyListRow.view.visibility = if (keep) android.view.View.VISIBLE else android.view.View.GONE
        if (keep) historyListRow.sub(TimerHistory.listNote(TimerController.get(host.activity).history().size))
    }
}

/** The canvas the Glyph pill opens, its shapes, and Ask the Page. */
class GlyphDetail(private val host: SettingsHost) : DetailPage(Details.GLYPH, "Glyph pill") {
    private val settings = host.settings
    private lateinit var note: TextView
    private lateinit var builtInRow: SettingsUi.SwitchRow
    private lateinit var shapesRow: SettingsUi.Row
    private lateinit var askRow: SettingsUi.SwitchRow
    private lateinit var keyRow: KeyStatusRow

    override fun build(column: LinearLayout) {
        val ui = host.ui
        val activity = host.activity
        note = host.pageNote(column)
        builtInRow = ui.switchRow("Use the built-in canvas") {
            settings.glyphBuiltIn = !settings.glyphBuiltIn
            GlyphTileService.setEnabled(activity, settings.glyphBuiltIn)
            WhisperAccessibilityService.instance?.refreshGlyphPill()
            host.refresh()
        }
        shapesRow = ui.navRow("Shapes and settings") {
            host.open(Intent(activity, GlyphSettingsActivity::class.java))
        }
        askRow = ui.switchRow("Ask the Page") {
            settings.askPageEnabled = !settings.askPageEnabled
            host.refresh()
            if (settings.askPageEnabled && host.secrets.getAnthropicKey().isBlank()) host.promptKey(ApiKey.ANTHROPIC)
        }
        keyRow = KeyStatusRow(host, ApiKey.ANTHROPIC, ButtonsText.ASK_PAGE_KEY_MISSING)
        ui.card(column, kind = CardKind.ROWS).add(builtInRow.view).add(shapesRow.view).add(askRow.view).add(keyRow.view)
    }

    override fun refresh() {
        val activity = host.activity
        val builtIn = settings.glyphBuiltIn
        val askPage = settings.askPageEnabled
        note.text = ButtonsText.glyphPill(settings.glyphPillEnabled, builtIn, GlyphPillView.glyphInstalled(activity), full = true)
        builtInRow.switch.isChecked = builtIn
        builtInRow.sub(ButtonsText.builtInCanvas(builtIn))
        shapesRow.visible = builtIn
        shapesRow.sub(ButtonsText.shapes(GlyphPrefs(activity).drawWhenLocked))
        askRow.visible = builtIn
        askRow.switch.isChecked = askPage
        askRow.sub(ButtonsText.askPage(askPage, host.secrets.getAnthropicKey().isNotBlank()))
        keyRow.view.visibility = if (builtIn && askPage) android.view.View.VISIBLE else android.view.View.GONE
        keyRow.refresh()
    }
}

/** What the volume presets need: Do Not Disturb access, and exact alarms to end the DND hour on time. */
class VolumeDetail(private val host: SettingsHost) : DetailPage(Details.VOLUME, "Volume pill") {
    private lateinit var note: TextView
    private lateinit var dndRow: SettingsUi.StatusRow
    private lateinit var exactRow: SettingsUi.StatusRow
    private lateinit var screenRow: SettingsUi.StatusRow

    override fun build(column: LinearLayout) {
        note = host.pageNote(column)
        dndRow = host.checkRow(Check.DND)
        exactRow = host.checkRow(Check.DND_ON_TIME)
        screenRow = host.checkRow(Check.WRITE_SETTINGS)
        host.ui.card(column, kind = CardKind.ROWS).add(dndRow.view).add(exactRow.view).add(screenRow.view)
    }

    override fun refresh() {
        val setup = host.setup()
        note.text = ButtonsText.volumePill(host.settings.volumePillEnabled, full = true)
        dndRow.show(SetupChecks.line(Check.DND, setup))
        exactRow.show(SetupChecks.line(Check.DND_ON_TIME, setup))
        screenRow.show(SetupChecks.line(Check.WRITE_SETTINGS, setup))
    }
}

/** What the brightness pill needs: Modify system settings. */
class BrightnessDetail(private val host: SettingsHost) : DetailPage(Details.BRIGHTNESS, "Brightness pill") {
    private lateinit var note: TextView
    private lateinit var screenRow: SettingsUi.StatusRow

    override fun build(column: LinearLayout) {
        note = host.pageNote(column)
        screenRow = host.checkRow(Check.WRITE_SETTINGS)
        host.ui.card(column, kind = CardKind.ROWS).add(screenRow.view)
    }

    override fun refresh() {
        note.text = ButtonsText.brightnessPill(host.settings.brightnessPillEnabled, full = true)
        screenRow.show(SetupChecks.line(Check.WRITE_SETTINGS, host.setup()))
    }
}

/** How the arrow pad reaches other apps: through the Voice Relay arrows keyboard. */
class ArrowsDetail(private val host: SettingsHost) : DetailPage(Details.ARROWS, "Arrow pad") {
    private val settings = host.settings
    private lateinit var note: TextView
    private lateinit var autoRow: SettingsUi.SwitchRow

    override fun build(column: LinearLayout) {
        val ui = host.ui
        note = host.pageNote(column)
        autoRow = ui.switchRow("Switch keyboard automatically") {
            settings.joystickAutoSwitch = !settings.joystickAutoSwitch
            host.refresh()
        }
        val keyboardRow = ui.navRow("Arrows keyboard", ButtonsText.ARROWS_KEYBOARD) {
            host.open(Intent(Settings.ACTION_INPUT_METHOD_SETTINGS))
        }
        ui.card(column, kind = CardKind.ROWS).add(autoRow.view).add(keyboardRow.view)
    }

    override fun refresh() {
        note.text = ButtonsText.arrowPad(settings.joystickEnabled, full = true)
        autoRow.switch.isChecked = settings.joystickAutoSwitch
        autoRow.sub(ButtonsText.autoSwitch(settings.joystickAutoSwitch))
    }
}
