package com.lperezmo.voicerelay

import android.graphics.Typeface
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView

/**
 * The settings screen's bottom bar, as in Phone Relay: four equal items, the selected one
 * with its icon in a tonal pill and a bold label. Each item is a 64 dp target that TalkBack
 * reads as "Home, tab 1 of 4, Selected".
 */
class TabBar(private val ui: SettingsUi, private val onSelect: (Tab) -> Unit) {
    private class Item(val root: LinearLayout, val pill: FrameLayout, val icon: ImageView, val label: TextView)

    private val items = HashMap<Tab, Item>()

    val view: LinearLayout = ui.stack().apply {
        setBackgroundColor(ui.color(R.color.card))
        addView(ui.divider(0))
        addView(ui.line().apply {
            minimumHeight = ui.dp(80)
            Tab.entries.forEach { tab ->
                addView(item(tab), LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
            }
        })
    }

    private fun icon(tab: Tab) = when (tab) {
        Tab.HOME -> R.drawable.ic_tab_home
        Tab.DICTATION -> R.drawable.ic_tab_dictation
        Tab.VOICE -> R.drawable.ic_tab_voice
        Tab.BUTTONS -> R.drawable.ic_tab_buttons
    }

    private fun item(tab: Tab): View {
        val icon = ImageView(ui.context).apply {
            setImageResource(icon(tab))
            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
        }
        val pill = FrameLayout(ui.context).apply {
            addView(icon, FrameLayout.LayoutParams(ui.dp(24), ui.dp(24), Gravity.CENTER))
        }
        val label = ui.text(tab.label, 12f, R.color.text_secondary, medium = true).apply {
            gravity = Gravity.CENTER
            maxLines = 1
            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
        }
        val root = ui.stack().apply {
            gravity = Gravity.CENTER
            minimumHeight = ui.dp(64)
            setPadding(0, ui.dp(8), 0, ui.dp(8))
            background = ui.selectable()
            isClickable = true
            isFocusable = true
            contentDescription = "${tab.label}, tab ${tab.ordinal + 1} of ${Tab.entries.size}"
            setOnClickListener { onSelect(tab) }
            addView(pill, LinearLayout.LayoutParams(ui.dp(64), ui.dp(32)))
            addView(label, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                topMargin = ui.dp(4)
            })
        }
        items[tab] = Item(root, pill, icon, label)
        return root
    }

    fun select(selected: Tab) {
        items.forEach { (tab, it) ->
            val on = tab == selected
            val fg = ui.color(if (on) R.color.on_accent_container else R.color.text_secondary)
            it.root.isSelected = on
            it.root.stateDescription = if (on) "Selected" else null
            it.pill.background = if (on) ui.rounded(ui.color(R.color.accent_container), 16) else null
            it.icon.setColorFilter(fg)
            it.label.setTextColor(fg)
            it.label.typeface = if (on) Typeface.DEFAULT_BOLD else SettingsUi.MEDIUM
        }
    }
}
