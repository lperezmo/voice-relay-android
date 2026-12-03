package com.lperezmo.voicerelay

import android.content.Intent
import android.os.Bundle
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.accessibility.AccessibilityNodeInfo
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ScrollView
import androidx.appcompat.app.AppCompatActivity

/** What a tab may ask of the settings screen (MainActivity). Every call between tabs goes through here. */
interface SettingsHost {
    val activity: AppCompatActivity
    val settings: AppSettings
    val secrets: SecretStore
    val usage: UsageStore
    val ui: SettingsUi
    val dialogs: SettingsDialogs

    /** Redraws all four tabs and any open detail page. Call after every change. */
    fun refresh()

    /** The same, after the wake word service has had time to report (default 1 s). */
    fun refreshSoon(delayMs: Long = 1000)

    fun hasPerm(permission: String): Boolean

    /** startActivity; false when nothing handles it. */
    fun open(intent: Intent): Boolean

    /** Runtime permission request; the result only refreshes. */
    fun requestPermission(permission: String)

    fun show(tab: Tab)
    fun openDetail(tab: Tab, key: String)

    /** Home, own content, scrolled to the API keys card. */
    fun openApiKeys()

    /** The one dialog per key. */
    fun promptKey(which: ApiKey)

    fun setup(): SetupState

    /** The permission request, disclosure dialog or system screen for [check]. */
    fun fix(check: Check)

    /** Same as the Quick Settings tile; the accessibility disclosure when the service is off. */
    fun toggleButtons()
    fun toggleWakeWord()
    fun toggleTimerWake()
    fun setThemeMode(mode: ThemeMode)

    /** Called by TabPage when a detail page opens or closes. */
    fun onDetailChanged()
}

/**
 * One tab of the settings screen. Its own content scrolls in [column] (capped in width,
 * with the page title already in it); a detail page swaps in over it with a back arrow,
 * in a second scroll view, so the tab's own scroll position survives. Rows are built
 * once, in the constructor; [refresh] only updates them.
 */
abstract class TabPage(protected val host: SettingsHost, val tab: Tab, title: String?) {
    protected val ui: SettingsUi = host.ui
    protected val settings: AppSettings = host.settings

    /** The tab's own content; the page title is already in it. */
    protected val column: LinearLayout = ui.pageColumn()
    private val mainScroll: ScrollView = scrollFor(column)
    private val detailColumn: LinearLayout = ui.pageColumn()
    private val detailScroll: ScrollView = scrollFor(detailColumn).apply { visibility = View.GONE }

    // The saved offsets of the two scroll views, until each has a layout to apply its own to.
    private val mainRestored = RestoredScroll()
    private val detailRestored = RestoredScroll()

    /** The tab: its own scroll view and the detail pages' one, one of them shown. */
    val view: View = FrameLayout(ui.context).apply {
        addView(mainScroll, FrameLayout.LayoutParams(MATCH, MATCH))
        addView(detailScroll, FrameLayout.LayoutParams(MATCH, MATCH))
    }

    /** The open detail page's key, or null. */
    var detailKey: String? = null
        private set

    private val details = LinkedHashMap<String, DetailPage>()
    private val built = HashMap<String, LinearLayout>()
    private val headers = HashMap<String, LinearLayout>()

    init {
        if (title != null) column.addView(ui.pageTitle(title))
    }

    /** Sets text, checked state and visibility from the current state. Never called from a constructor. */
    protected abstract fun refresh()

    /** [refresh], then the open detail page's. */
    fun refreshAll() {
        refresh()
        detailKey?.let { details[it]?.refresh() }
    }

    /** Registers a detail page; it is built the first time it opens. */
    protected fun addDetail(page: DetailPage) {
        details[page.key] = page
    }

    /** Swaps in the detail page [key] in place of the tab's content. An unknown key does nothing. */
    fun showDetail(key: String) {
        val page = details[key] ?: return
        val holder = built.getOrPut(key) {
            val box = ui.stack()
            val header = ui.detailHeader(page.title, "Back to ${tab.label}") { closeDetail() }
            headers[key] = header
            box.addView(header)
            val body = ui.stack()
            box.addView(body)
            page.build(body)
            detailColumn.addView(box, LinearLayout.LayoutParams(MATCH, WRAP))
            box
        }
        val changed = detailKey != key
        for ((k, box) in built) box.visibility = if (k == key) View.VISIBLE else View.GONE
        detailKey = key
        page.refresh()
        mainScroll.visibility = View.GONE
        detailScroll.visibility = View.VISIBLE
        if (changed) {
            detailRestored.drop()
            detailScroll.scrollTo(0, 0)
            // TalkBack starts on the page title, not wherever it was on the tab. Only on the tab
            // in view: a page reopened on a hidden tab (after a rotation or theme change) must
            // not take the focus, and a view's own check does not look at its parents.
            headers[key]?.getChildAt(1)?.let { t ->
                t.post { if (t.isShown) t.performAccessibilityAction(AccessibilityNodeInfo.ACTION_ACCESSIBILITY_FOCUS, null) }
            }
        }
        host.onDetailChanged()
    }

    /** Back to the tab's own content, where it was scrolled. */
    fun closeDetail() {
        if (detailKey == null) return
        detailKey = null
        detailRestored.drop()
        detailScroll.visibility = View.GONE
        mainScroll.visibility = View.VISIBLE
        host.onDetailChanged()
    }

    /** Closes the open detail page; false when none is open. */
    fun back(): Boolean {
        if (detailKey == null) return false
        closeDetail()
        return true
    }

    /** Scrolls to a place in the tab asked for from elsewhere; Home has [Anchors.API_KEYS]. */
    open fun focus(anchor: String) {}

    /** Scrolls the tab's content so [child] (a direct child of [column]) is at the top. */
    protected fun scrollTo(child: View) {
        mainRestored.drop()
        val go = Runnable { mainScroll.smoothScrollTo(0, column.top + child.top) }
        // A tab (or its content) that has never been shown is not laid out yet: wait for that,
        // or the child's position is 0 and the scroll is clamped away.
        if (mainScroll.isLaidOut && child.isLaidOut && mainScroll.height > 0) {
            mainScroll.post(go)
            return
        }
        mainScroll.addOnLayoutChangeListener(object : View.OnLayoutChangeListener {
            override fun onLayoutChange(v: View, l: Int, t: Int, r: Int, b: Int, ol: Int, ot: Int, or: Int, ob: Int) {
                if (mainScroll.height == 0 || !child.isLaidOut) return
                mainScroll.removeOnLayoutChangeListener(this)
                mainScroll.post(go)
            }
        })
    }

    /** Writes the open detail page, both scroll offsets and [onSave]'s extras. */
    fun save(out: Bundle) {
        out.putString(stateKey("detail"), detailKey)
        // A view that has had no layout since the last restore is still at 0: save what waits for it.
        out.putInt(stateKey("scroll"), mainRestored.toSave(mainScroll.scrollY))
        out.putInt(stateKey("detailScroll"), detailRestored.toSave(detailScroll.scrollY))
        onSave(out)
    }

    /** After the first refresh: [onRestore]'s extras, the detail page that was open, and the scroll offsets. */
    fun restore(saved: Bundle?) {
        if (saved == null) return
        onRestore(saved)
        refresh()
        saved.getString(stateKey("detail"))?.let { showDetail(it) }
        mainRestored.restore(saved.getInt(stateKey("scroll")))
        detailRestored.restore(saved.getInt(stateKey("detailScroll")))
        scrollWhenLaidOut(mainScroll, mainRestored)
        scrollWhenLaidOut(detailScroll, detailRestored)
    }

    protected open fun onSave(out: Bundle) {}
    protected open fun onRestore(saved: Bundle) {}

    /** A key for this tab's entries in the saved state. */
    protected fun stateKey(name: String): String = "tab.${tab.name}.$name"

    private fun scrollFor(content: LinearLayout) = ScrollView(ui.context).apply {
        isFillViewport = true
        addView(FrameLayout(ui.context).apply {
            addView(content, FrameLayout.LayoutParams(MATCH, WRAP, Gravity.CENTER_HORIZONTAL))
        })
    }

    // A tab that is not selected is not laid out, and ScrollView clamps a scroll to its content,
    // so the offset waits for the first layout that has content to scroll.
    private fun scrollWhenLaidOut(scroll: ScrollView, restored: RestoredScroll) {
        if (!restored.isWaiting) return
        scroll.addOnLayoutChangeListener(object : View.OnLayoutChangeListener {
            override fun onLayoutChange(v: View, l: Int, t: Int, r: Int, b: Int, ol: Int, ot: Int, or: Int, ob: Int) {
                val child = scroll.getChildAt(0) ?: return
                if (scroll.height == 0 || child.height == 0) return
                scroll.removeOnLayoutChangeListener(this)
                scroll.post { restored.take()?.let { scroll.scrollTo(0, it) } }
            }
        })
    }

    private companion object {
        const val MATCH = ViewGroup.LayoutParams.MATCH_PARENT
        const val WRAP = ViewGroup.LayoutParams.WRAP_CONTENT
    }
}

/** A page a tab swaps in over its own content, with a back arrow and [title]. */
abstract class DetailPage(val key: String, val title: String) {
    /** Adds the page's cards to [column] (under the header), once, the first time it opens. */
    abstract fun build(column: LinearLayout)

    /** On open, and on every host refresh while open. */
    abstract fun refresh()
}

/**
 * The status of one API key, for the tabs that use it. The keys are set only on Home:
 * when set, a tap goes there; when missing, the row says [missing] and its Set button opens the key's dialog.
 */
class KeyStatusRow(private val host: SettingsHost, private val which: ApiKey, private val missing: String) {
    private val row: SettingsUi.StatusRow = host.ui.statusRow(
        which.title,
        onAction = { host.promptKey(which) },
        onClick = { if (isSet()) host.openApiKeys() else host.promptKey(which) },
    )
    val view: View get() = row.view

    fun refresh() {
        if (isSet()) row.show(Tone.OK, "Set. Change it on Home.")
        else row.show(Tone.ATTENTION, missing, "Set")
    }

    private fun isSet() = when (which) {
        ApiKey.OPENAI -> host.secrets.getApiKey()
        ApiKey.ANTHROPIC -> host.secrets.getAnthropicKey()
    }.isNotBlank()
}

/**
 * A row for one setup check, with the same texts as Home's Setup card. Tapping it or its
 * button runs [SettingsHost.fix]. Refresh it with `row.show(SetupChecks.line(check, host.setup()))`.
 */
fun SettingsHost.checkRow(check: Check): SettingsUi.StatusRow =
    ui.statusRow(SetupChecks.title(check), onAction = { fix(check) }, onClick = { fix(check) })
