package com.lperezmo.voicerelay

import android.Manifest
import android.content.ActivityNotFoundException
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.view.View
import android.view.ViewGroup
import android.view.WindowInsets
import android.widget.FrameLayout
import android.widget.LinearLayout
import androidx.activity.OnBackPressedCallback
import androidx.activity.enableEdgeToEdge
import androidx.appcompat.app.AppCompatActivity
import androidx.core.app.ActivityCompat
import androidx.core.content.ContextCompat
import com.lperezmo.voicerelay.glyph.GlyphTileService

/**
 * The settings screen: four tabs (Home, Dictation, Voice, Buttons) over a bottom bar. Each
 * tab builds its own rows and redraws them in refresh (see [TabPage]); this activity is
 * their [SettingsHost]: it owns the permission requests and the wake word switches, and
 * redraws every tab when it comes back to the front.
 */
class MainActivity : AppCompatActivity(), SettingsHost {

    override val activity: AppCompatActivity get() = this
    override lateinit var settings: AppSettings
    override lateinit var secrets: SecretStore
    override lateinit var usage: UsageStore
    override lateinit var ui: SettingsUi
    override lateinit var dialogs: SettingsDialogs

    private lateinit var pages: Map<Tab, TabPage>
    private lateinit var tabBar: TabBar
    private var selected = Tab.HOME
    private val handler = Handler(Looper.getMainLooper())

    // Back closes an open detail page; with none open it is off, and Back leaves the app.
    private val backCallback = object : OnBackPressedCallback(false) {
        override fun handleOnBackPressed() {
            pages[selected]?.back()
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        // Edge to edge on every version, as Android 15+ enforces it: the insets listener below pads for the bars.
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        settings = AppSettings(this)
        // The Glyph launcher icon and tile ship disabled while the built-in canvas defaults to on:
        // line them up with the setting once, without the switch being touched.
        GlyphTileService.sync(this)
        secrets = SecretStore(this)
        usage = UsageStore(this)
        ui = SettingsUi(this)
        dialogs = SettingsDialogs(this, settings, secrets, usage, ui) { refresh() }

        pages = linkedMapOf(
            Tab.HOME to HomeTab(this),
            Tab.DICTATION to DictationTab(this),
            Tab.VOICE to VoiceTab(this),
            Tab.BUTTONS to ButtonsTab(this),
        )
        val content = FrameLayout(this)
        // All four stay attached, so each keeps its scroll position and open detail page.
        for (page in pages.values) content.addView(page.view, FrameLayout.LayoutParams(MATCH, MATCH))
        tabBar = TabBar(ui) { onTabTapped(it) }

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(ui.color(R.color.page))
            addView(content, LinearLayout.LayoutParams(MATCH, 0, 1f))
            addView(tabBar.view, LinearLayout.LayoutParams(MATCH, ViewGroup.LayoutParams.WRAP_CONTENT))
            // Clear of the status bar and any cutout; the tab bar sits above the navigation bar.
            setOnApplyWindowInsetsListener { v, insets ->
                val bars = insets.getInsets(WindowInsets.Type.systemBars() or WindowInsets.Type.displayCutout())
                v.setPadding(bars.left, bars.top, bars.right, 0)
                tabBar.view.setPadding(0, 0, 0, bars.bottom)
                insets
            }
        }
        setContentView(root)
        onBackPressedDispatcher.addCallback(this, backCallback)

        select(Tab.restore(savedInstanceState?.getString(KEY_TAB)))
        // Only on a fresh start: a rotation or theme change recreates the activity and must not ask again.
        if (savedInstanceState == null) askAtLaunch()
        refresh()
        for (page in pages.values) page.restore(savedInstanceState)
        updateBack()
        if (savedInstanceState == null) pairFrom(intent)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        pairFrom(intent)
    }

    /** A pairing link opened from the camera or a browser: show the Dictation tab and ask before adding. */
    private fun pairFrom(intent: Intent?) {
        // Reopened from Recents, the task's first intent comes back with the old link: not a new scan.
        if (intent == null || (intent.flags and Intent.FLAG_ACTIVITY_LAUNCHED_FROM_HISTORY) != 0) return
        val computer = Computers.parseLink(intent.dataString) ?: return
        // Handled once: a rotation must not ask again.
        intent.data = null
        select(Tab.DICTATION)
        dialogs.confirmAddComputer(computer)
    }

    private fun askAtLaunch() {
        val ask = mutableListOf<String>()
        if (!hasPerm(Manifest.permission.RECORD_AUDIO)) ask += Manifest.permission.RECORD_AUDIO
        // The timer pill is on from the start, and a finished timer rings through a notification
        // with a Stop button: ask once, as nobody may ever flip its switch.
        if (android.os.Build.VERSION.SDK_INT >= 33 && settings.timerPillEnabled && !settings.askedTimerNotifications &&
            !hasPerm(Manifest.permission.POST_NOTIFICATIONS)
        ) {
            settings.askedTimerNotifications = true
            ask += Manifest.permission.POST_NOTIFICATIONS
        }
        if (ask.isNotEmpty()) ActivityCompat.requestPermissions(this, ask.toTypedArray(), REQ_PERMISSION)
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putString(KEY_TAB, selected.name)
        for (page in pages.values) page.save(outState)
    }

    override fun onResume() {
        super.onResume()
        TimerController.get(this).pruneHistory()
        refresh()
        // Back from Modify system settings: the brightness pill drops its dim look once allowed.
        WhisperAccessibilityService.instance?.refreshVolumePill()
    }

    override fun onStop() {
        dialogs.dismissTimerHistory()
        super.onStop()
    }

    override fun onDestroy() {
        handler.removeCallbacksAndMessages(null)
        super.onDestroy()
    }

    override fun onRequestPermissionsResult(c: Int, p: Array<String>, r: IntArray) {
        super.onRequestPermissionsResult(c, p, r)
        if (c == REQ_WAKE) {
            if (hasPerm(Manifest.permission.RECORD_AUDIO)) enableWakeWord()
            else ui.toast("The wake word needs the microphone")
        }
        if (c == REQ_TIMER_WAKE) {
            if (hasPerm(Manifest.permission.RECORD_AUDIO)) enableTimerWake()
            else ui.toast("The timer phrase needs the microphone")
        }
        refresh()
    }

    // --- Tabs ---

    private fun select(tab: Tab) {
        selected = tab
        for ((t, page) in pages) page.view.visibility = if (t == tab) View.VISIBLE else View.GONE
        tabBar.select(tab)
        updateBack()
    }

    /** Tapping the selected tab again closes its detail page. */
    private fun onTabTapped(tab: Tab) {
        if (tab == selected) pages[tab]?.closeDetail() else select(tab)
    }

    private fun updateBack() {
        if (!::pages.isInitialized) return
        backCallback.isEnabled = pages[selected]?.detailKey != null
    }

    // --- SettingsHost ---

    override fun refresh() {
        if (!::pages.isInitialized) return
        for (page in pages.values) page.refreshAll()
    }

    override fun refreshSoon(delayMs: Long) {
        handler.postDelayed({ refresh() }, delayMs)
    }

    override fun hasPerm(permission: String) =
        ContextCompat.checkSelfPermission(this, permission) == PackageManager.PERMISSION_GRANTED

    override fun open(intent: Intent): Boolean = try {
        startActivity(intent)
        true
    } catch (_: ActivityNotFoundException) {
        false
    }

    override fun requestPermission(permission: String) {
        ActivityCompat.requestPermissions(this, arrayOf(permission), REQ_PERMISSION)
    }

    override fun show(tab: Tab) = select(tab)

    override fun openDetail(tab: Tab, key: String) {
        select(tab)
        pages[tab]?.showDetail(key)
    }

    override fun openApiKeys() {
        select(Tab.HOME)
        val home = pages[Tab.HOME] ?: return
        home.closeDetail()
        home.focus(Anchors.API_KEYS)
    }

    override fun promptKey(which: ApiKey) = when (which) {
        ApiKey.OPENAI -> dialogs.promptApiKey()
        ApiKey.ANTHROPIC -> dialogs.promptAnthropicKey()
    }

    override fun setup(): SetupState {
        val timers = TimerController.get(this)
        return SetupState(
            microphone = hasPerm(Manifest.permission.RECORD_AUDIO),
            accessibility = WhisperAccessibilityService.instance != null,
            overlay = Settings.canDrawOverlays(this),
            dndAccess = VolumeController(this).hasDndAccess,
            canNotify = timers.canNotify,
            exactAlarms = timers.exactAlarms,
            wakeWordOn = settings.wakeWordEnabled,
            timerPillOn = settings.timerPillEnabled,
            timerVoiceOn = settings.timerWakeEnabled,
            volumePillOn = settings.volumePillEnabled,
            writeSettings = Settings.System.canWrite(this),
            brightnessPillOn = settings.brightnessPillEnabled,
        )
    }

    override fun fix(check: Check) {
        when (check) {
            Check.MICROPHONE ->
                if (!hasPerm(Manifest.permission.RECORD_AUDIO)) requestPermission(Manifest.permission.RECORD_AUDIO)
            Check.ACCESSIBILITY -> dialogs.showAccessibilityDisclosure()
            Check.OVERLAY -> dialogs.showOverlayDisclosure()
            Check.DND -> open(Intent(Settings.ACTION_NOTIFICATION_POLICY_ACCESS_SETTINGS))
            Check.NOTIFICATIONS -> open(
                Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(Settings.EXTRA_APP_PACKAGE, packageName)
            )
            Check.WRITE_SETTINGS ->
                open(Intent(Settings.ACTION_MANAGE_WRITE_SETTINGS, Uri.parse("package:$packageName")))
            // Only Android 12 has anything to allow; later it is already on.
            Check.ALARMS, Check.RING_ON_TIME, Check.DND_ON_TIME ->
                if (!TimerController.get(this).exactAlarms) {
                    open(Intent(Settings.ACTION_REQUEST_SCHEDULE_EXACT_ALARM, Uri.parse("package:$packageName")))
                }
        }
    }

    override fun toggleButtons() {
        val service = WhisperAccessibilityService.instance
        if (service == null) dialogs.showAccessibilityDisclosure()
        else service.setButtonsHidden(!service.buttonsHidden)
        refresh()
    }

    override fun setThemeMode(mode: ThemeMode) {
        settings.themeMode = mode
        // This activity is recreated when the colours change; the saved state keeps the tab.
        VoiceRelayApp.applyTheme(this, mode)
        refresh()
    }

    override fun onDetailChanged() = updateBack()

    // --- Wake word ---

    override fun toggleWakeWord() {
        if (settings.wakeWordEnabled) {
            settings.wakeWordEnabled = false
            // The timer phrase has its own switch: the listener keeps going for it.
            WakeWordService.sync(this, "settings switch")
            refresh()
            refreshSoon()
            return
        }
        val missing = buildList {
            if (!hasPerm(Manifest.permission.RECORD_AUDIO)) add(Manifest.permission.RECORD_AUDIO)
            if (android.os.Build.VERSION.SDK_INT >= 33 && !hasPerm(Manifest.permission.POST_NOTIFICATIONS)) {
                add(Manifest.permission.POST_NOTIFICATIONS)
            }
        }
        if (missing.isNotEmpty()) {
            ActivityCompat.requestPermissions(this, missing.toTypedArray(), REQ_WAKE)
            return
        }
        enableWakeWord()
    }

    private fun enableWakeWord() {
        settings.wakeWordEnabled = true
        settings.wakeWordSetUp = true
        WakeWordService.sync(this, "settings switch")
        if (!Settings.canDrawOverlays(this)) dialogs.showOverlayDisclosure()
        refresh()
        refreshSoon()
    }

    // --- Timer phrase ---

    override fun toggleTimerWake() {
        if (settings.timerWakeEnabled) {
            settings.timerWakeEnabled = false
            WakeWordService.sync(this, "timer phrase switch")
            refresh()
            refreshSoon()
            return
        }
        val missing = buildList {
            if (!hasPerm(Manifest.permission.RECORD_AUDIO)) add(Manifest.permission.RECORD_AUDIO)
            if (android.os.Build.VERSION.SDK_INT >= 33 && !hasPerm(Manifest.permission.POST_NOTIFICATIONS)) {
                add(Manifest.permission.POST_NOTIFICATIONS)
            }
        }
        if (missing.isNotEmpty()) {
            ActivityCompat.requestPermissions(this, missing.toTypedArray(), REQ_TIMER_WAKE)
            return
        }
        enableTimerWake()
    }

    private fun enableTimerWake() {
        settings.timerWakeEnabled = true
        settings.timerWakeSetUp = true
        WakeWordService.sync(this, "timer phrase switch")
        refresh()
        refreshSoon()
    }

    companion object {
        private const val MATCH = ViewGroup.LayoutParams.MATCH_PARENT
        private const val KEY_TAB = "tab"
        /** Requests whose result only redraws the screen. */
        private const val REQ_PERMISSION = 1
        private const val REQ_WAKE = 2
        private const val REQ_TIMER_WAKE = 3
    }
}
