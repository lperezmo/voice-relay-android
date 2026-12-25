package com.lperezmo.voicerelay

import android.Manifest
import android.content.pm.PackageManager
import android.os.Build
import android.view.View
import android.widget.TextView
import com.lperezmo.voicerelay.glyph.GlyphTileService
import com.lperezmo.voicerelay.glyph.Prefs as GlyphPrefs

/**
 * The Buttons tab: showing, dimming and tucking away the floating buttons, then one switch
 * per pill around the mic. A pill that is on gets one summary line that opens its page
 * ([TimerDetail], [GlyphDetail], [VolumeDetail], [ArrowsDetail]).
 */
class ButtonsTab(host: SettingsHost) : TabPage(host, Tab.BUTTONS, "Buttons") {
    private val activity = host.activity

    private val showRow: SettingsUi.SwitchRow
    private val dimRow: SettingsUi.SwitchRow
    private val tuckRow: SettingsUi.SwitchRow
    private val tuckMore: View
    private val tuckSeg: SettingsUi.Segmented
    private val tuckNote: TextView

    private val timerRow: SettingsUi.SwitchRow
    private val timerLine: SettingsUi.SummaryLine
    private val glyphRow: SettingsUi.SwitchRow
    private val glyphLine: SettingsUi.SummaryLine
    private val settingsPillRow: SettingsUi.SwitchRow
    private val screenshotPillRow: SettingsUi.SwitchRow
    private val printPillRow: SettingsUi.SwitchRow
    private val printLine: SettingsUi.SummaryLine
    private var printFix = ButtonsText.PrintFix.NONE
    private val foodNotesRow: SettingsUi.Row
    private val stuffPillRow: SettingsUi.SwitchRow
    private val volumeRow: SettingsUi.SwitchRow
    private val volumeLine: SettingsUi.SummaryLine
    private val brightnessRow: SettingsUi.SwitchRow
    private val brightnessLine: SettingsUi.SummaryLine
    private val arrowRow: SettingsUi.SwitchRow
    private val arrowLine: SettingsUi.SummaryLine
    private val rotateRow: SettingsUi.SwitchRow

    init {
        // Same toggle as the Quick Settings tile: hides every floating button until turned on again.
        showRow = ui.switchRow("Show the floating buttons") { host.toggleButtons() }
        dimRow = ui.switchRow("Dim when idle") {
            settings.dimWhenIdle = !settings.dimWhenIdle
            WhisperAccessibilityService.instance?.refreshDim()
            host.refresh()
        }
        tuckRow = ui.switchRow("Tuck away") {
            settings.tuckAway = !settings.tuckAway
            WhisperAccessibilityService.instance?.refreshTuckAway()
            host.refresh()
        }
        tuckSeg = ui.segmented(ButtonsText.TUCK_CHOICES) { i ->
            settings.tuckHide = ButtonsText.tuckHide(i)
            WhisperAccessibilityService.instance?.refreshTuckAway()
            host.refresh()
        }
        tuckNote = ui.subNote("")
        tuckMore = ui.group(ui.segmentedRow(ButtonsText.TUCK_SOONER, tuckSeg), tuckNote)
        ui.card(column, kind = CardKind.ROWS)
            .add(showRow.view)
            .add(dimRow.view)
            .add(ui.group(tuckRow.view, tuckMore))

        ui.sectionLabel(column, ButtonsText.PILLS_LABEL)

        timerRow = ui.switchRow("Timer pill") {
            settings.timerPillEnabled = !settings.timerPillEnabled
            WhisperAccessibilityService.instance?.refreshTimerPill()
            host.refresh()
            // A finished timer rings through a notification with a Stop button.
            if (settings.timerPillEnabled && Build.VERSION.SDK_INT >= 33 && !host.hasPerm(Manifest.permission.POST_NOTIFICATIONS)) {
                host.requestPermission(Manifest.permission.POST_NOTIFICATIONS)
            }
        }
        timerLine = ui.summaryLine { showDetail(Details.TIMER) }
        glyphRow = ui.switchRow("Glyph pill") {
            settings.glyphPillEnabled = !settings.glyphPillEnabled
            WhisperAccessibilityService.instance?.refreshGlyphPill()
            host.refresh()
        }
        glyphLine = ui.summaryLine { showDetail(Details.GLYPH) }
        settingsPillRow = ui.switchRow("Settings pill") {
            settings.settingsPillEnabled = !settings.settingsPillEnabled
            WhisperAccessibilityService.instance?.refreshSettingsPill()
            host.refresh()
        }
        screenshotPillRow = ui.switchRow("Screenshot pill") {
            settings.screenshotPillEnabled = !settings.screenshotPillEnabled
            WhisperAccessibilityService.instance?.refreshScreenshotPill()
            host.refresh()
        }
        printPillRow = ui.switchRow("Print pill") {
            settings.printPillEnabled = !settings.printPillEnabled
            WhisperAccessibilityService.instance?.refreshPrintPill()
            host.refresh()
        }
        // Snap's camera can only be allowed here: the lock screen, where the pill also is, cannot ask.
        printLine = ui.summaryLine {
            when (printFix) {
                ButtonsText.PrintFix.CAMERA -> host.requestPermission(Manifest.permission.CAMERA)
                ButtonsText.PrintFix.API_KEYS -> host.openApiKeys()
                ButtonsText.PrintFix.NONE -> Unit
            }
        }
        // Hints for Snap and Many's naming; only here, so only with the phone unlocked.
        foodNotesRow = ui.row(ButtonsText.FOOD_NOTES) { host.dialogs.promptFoodNotes() }
        foodNotesRow.view.setPaddingRelative(ui.dp(24), foodNotesRow.view.paddingTop, 0, foodNotesRow.view.paddingBottom)
        stuffPillRow = ui.switchRow("Stuff pill") {
            settings.stuffPillEnabled = !settings.stuffPillEnabled
            WhisperAccessibilityService.instance?.refreshStuffPill()
            host.refresh()
        }
        volumeRow = ui.switchRow("Volume pill") {
            settings.volumePillEnabled = !settings.volumePillEnabled
            WhisperAccessibilityService.instance?.refreshVolumePill()
            host.refresh()
        }
        volumeLine = ui.summaryLine { showDetail(Details.VOLUME) }
        brightnessRow = ui.switchRow("Brightness pill") {
            settings.brightnessPillEnabled = !settings.brightnessPillEnabled
            WhisperAccessibilityService.instance?.refreshBrightnessPill()
            host.refresh()
        }
        brightnessLine = ui.summaryLine { showDetail(Details.BRIGHTNESS) }
        arrowRow = ui.switchRow("Arrow pad") {
            settings.joystickEnabled = !settings.joystickEnabled
            WhisperAccessibilityService.instance?.refreshJoystick()
            host.refresh()
        }
        arrowLine = ui.summaryLine { showDetail(Details.ARROWS) }
        rotateRow = ui.switchRow("Rotate dot") {
            settings.rotateDotEnabled = !settings.rotateDotEnabled
            val service = WhisperAccessibilityService.instance
            // Turned off: let the screen turn again, since nothing on screen would show or undo the hold.
            if (!settings.rotateDotEnabled && service?.rotation?.held != null) service.rotation.set(null)
            service?.refreshRotateDot()
            host.refresh()
        }
        ui.card(column, kind = CardKind.ROWS, topMarginDp = 8)
            .add(ui.group(timerRow.view, timerLine.view))
            .add(ui.group(glyphRow.view, glyphLine.view))
            .add(settingsPillRow.view)
            .add(screenshotPillRow.view)
            .add(ui.group(printPillRow.view, printLine.view, foodNotesRow.view))
            .add(stuffPillRow.view)
            .add(ui.group(brightnessRow.view, brightnessLine.view))
            .add(ui.group(volumeRow.view, volumeLine.view))
            .add(ui.group(arrowRow.view, arrowLine.view))
            .add(rotateRow.view)

        addDetail(TimerDetail(host))
        addDetail(GlyphDetail(host))
        addDetail(VolumeDetail(host))
        addDetail(BrightnessDetail(host))
        addDetail(ArrowsDetail(host))
    }

    override fun refresh() {
        val service = WhisperAccessibilityService.instance
        showRow.switch.isChecked = service != null && !service.buttonsHidden
        showRow.sub(ButtonsText.showButtons(service != null, service?.buttonsHidden == true))

        dimRow.switch.isChecked = settings.dimWhenIdle
        dimRow.sub(ButtonsText.dim(settings.dimWhenIdle))
        tuckRow.switch.isChecked = settings.tuckAway
        tuckRow.sub(ButtonsText.tuck(settings.tuckAway))
        tuckMore.visibility = if (settings.tuckAway) View.VISIBLE else View.GONE
        tuckSeg.selected = ButtonsText.tuckIndex(settings.tuckHide)
        tuckNote.text = ButtonsText.tuckNote(settings.tuckHide)

        val setup = host.setup()

        val timerOn = settings.timerPillEnabled
        timerRow.switch.isChecked = timerOn
        timerRow.sub(ButtonsText.timerPill(timerOn))
        ButtonsText.timerSummary(
            pillOn = timerOn, voiceOn = settings.timerWakeEnabled,
            rename = settings.timerRename, sayStop = settings.timerSayStop, powerButton = settings.powerButtonStopsRing,
            canNotify = setup.canNotify, exactAlarms = setup.exactAlarms,
        ).showIn(timerLine)

        val builtIn = settings.glyphBuiltIn
        val installed = GlyphPillView.glyphInstalled(activity)
        glyphRow.switch.isChecked = settings.glyphPillEnabled
        glyphRow.sub(ButtonsText.glyphPill(settings.glyphPillEnabled, builtIn, installed))
        ButtonsText.glyphSummary(
            builtIn = builtIn, installed = installed, askPage = settings.askPageEnabled,
            anthropicKey = host.secrets.getAnthropicKey().isNotBlank(),
            lockScreen = GlyphPrefs(activity).drawWhenLocked,
        ).showIn(glyphLine)
        // The launcher icon and the tile follow the switch; this also catches installs
        // where the switch was turned on before they existed.
        GlyphTileService.setEnabled(activity, builtIn)

        settingsPillRow.switch.isChecked = settings.settingsPillEnabled
        settingsPillRow.sub(ButtonsText.settingsPill(settings.settingsPillEnabled))

        screenshotPillRow.switch.isChecked = settings.screenshotPillEnabled
        screenshotPillRow.sub(ButtonsText.screenshotPill(settings.screenshotPillEnabled))

        printPillRow.switch.isChecked = settings.printPillEnabled
        val labels = FridgeLabels.installed(activity)
        printPillRow.sub(ButtonsText.printPill(settings.printPillEnabled, labels))
        val print = ButtonsText.printSummary(
            on = settings.printPillEnabled, installed = labels, allowed = FridgeLabels.allowed(activity),
            anthropicKey = host.secrets.getAnthropicKey().isNotBlank(),
            camera = host.hasPerm(Manifest.permission.CAMERA),
            hasCamera = activity.packageManager.hasSystemFeature(PackageManager.FEATURE_CAMERA_ANY),
        )
        printFix = print?.second ?: ButtonsText.PrintFix.NONE
        print?.first.showIn(printLine)
        foodNotesRow.view.visibility = if (settings.printPillEnabled && labels) View.VISIBLE else View.GONE
        foodNotesRow.sub(ButtonsText.foodNotes(settings.foodNotes))

        stuffPillRow.switch.isChecked = settings.stuffPillEnabled
        stuffPillRow.sub(ButtonsText.stuffPill(settings.stuffPillEnabled, StuffPill.installed(activity), StuffPill.cameraAnswers(activity)))

        volumeRow.switch.isChecked = settings.volumePillEnabled
        volumeRow.sub(ButtonsText.volumePill(settings.volumePillEnabled))
        ButtonsText.volumeSummary(settings.volumePillEnabled, setup.dndAccess, setup.exactAlarms).showIn(volumeLine)

        brightnessRow.switch.isChecked = settings.brightnessPillEnabled
        brightnessRow.sub(ButtonsText.brightnessPill(settings.brightnessPillEnabled))
        ButtonsText.brightnessSummary(settings.brightnessPillEnabled, setup.writeSettings).showIn(brightnessLine)

        arrowRow.switch.isChecked = settings.joystickEnabled
        arrowRow.sub(ButtonsText.arrowPad(settings.joystickEnabled))
        ButtonsText.arrowSummary(settings.joystickEnabled, settings.joystickAutoSwitch).showIn(arrowLine)

        rotateRow.switch.isChecked = settings.rotateDotEnabled
        rotateRow.sub(ButtonsText.rotateDot(settings.rotateDotEnabled))
    }

    private fun ButtonsText.Summary?.showIn(line: SettingsUi.SummaryLine) = line.show(this?.text, this?.attention == true)
}
