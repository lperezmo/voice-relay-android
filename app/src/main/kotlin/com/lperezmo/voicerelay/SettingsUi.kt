package com.lperezmo.voicerelay

import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.Drawable
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.LayerDrawable
import android.graphics.drawable.RippleDrawable
import android.text.TextUtils
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.accessibility.AccessibilityNodeInfo
import android.widget.Button
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.RadioButton
import android.widget.Switch
import android.widget.TextView
import android.widget.Toast
import com.google.android.material.materialswitch.MaterialSwitch

/** How a button looks: filled blue, tonal, outlined, red outline, or plain blue text. */
enum class Look { PRIMARY, TONAL, OUTLINE, DANGER, TEXT }

/** A status colour: green, amber (needs a tap), or grey. */
enum class Tone { OK, ATTENTION, NEUTRAL }

/** PLAIN: a card with a title and rows. ROWS: rows only, tighter. HERO: the big card at the top of Home. */
enum class CardKind { PLAIN, ROWS, HERO }

/**
 * View builders for the settings screens and their dialogs, in the look of Phone Relay
 * (the Relay design system): cards, rows, buttons, segments, tags and dots. Framework
 * views built in code; the colours are the tokens in res/values(-night)/colors.xml, so the
 * night palette applies by itself. Rows are built once and updated in place by the tabs.
 */
class SettingsUi(val context: Context) {

    /** A title and a subtitle, then an optional widget at the end. */
    open class Row(val view: LinearLayout, val title: TextView, val subtitle: TextView) {
        var visible: Boolean
            get() = view.visibility == View.VISIBLE
            set(v) { view.visibility = if (v) View.VISIBLE else View.GONE }

        /** Sets the subtitle; an empty one is hidden. */
        fun sub(text: String) {
            subtitle.text = text
            subtitle.visibility = if (text.isEmpty()) View.GONE else View.VISIBLE
        }
    }

    class SwitchRow(view: LinearLayout, title: TextView, subtitle: TextView, val switch: MaterialSwitch) :
        Row(view, title, subtitle)

    class ActionRow(view: LinearLayout, title: TextView, subtitle: TextView, val button: Button) :
        Row(view, title, subtitle)

    /** A row with a status dot before the text, and a button at the end that shows only when there is something to do. */
    inner class StatusRow(
        view: LinearLayout,
        title: TextView,
        subtitle: TextView,
        private val dot: View,
        val button: Button,
    ) : Row(view, title, subtitle) {
        /** [action] null hides the button. ATTENTION gets a tonal button, the other tones a text one. */
        fun show(tone: Tone, detail: String, action: String? = null) {
            sub(detail)
            subtitle.setTextColor(color(if (tone == Tone.ATTENTION) R.color.attention else R.color.text_secondary))
            (dot.background as GradientDrawable).setColor(color(toneColor(tone)))
            if (action == null) {
                button.visibility = View.GONE
            } else {
                button.text = action
                styleButton(button, if (tone == Tone.ATTENTION) Look.TONAL else Look.TEXT)
                button.contentDescription = "$action: ${title.text}"
                button.visibility = View.VISIBLE
            }
        }

        /** OK: green, no button. FIX: amber with a tonal button. IDLE: grey dot with a text button. */
        fun show(line: CheckLine) {
            title.text = line.title
            val tone = when (line.status) {
                CheckStatus.OK -> Tone.OK
                CheckStatus.FIX -> Tone.ATTENTION
                CheckStatus.IDLE -> Tone.NEUTRAL
            }
            show(tone, line.detail, line.action)
        }
    }

    /** The one line under a pill's row that opens its page. */
    inner class SummaryLine(val view: LinearLayout, val text: TextView) {
        /** [text] null hides the line; [attention] colours it amber. */
        fun show(text: String?, attention: Boolean = false) {
            if (text == null) {
                view.visibility = View.GONE
                return
            }
            this.text.text = text
            this.text.setTextColor(color(if (attention) R.color.attention else R.color.text_secondary))
            view.contentDescription = text
            view.visibility = View.VISIBLE
        }
    }

    /** A row of pills with one picked. Setting [selected] restyles them; it does not call onPick. */
    class Segmented(val view: LinearLayout, private val restyle: (Int) -> Unit) {
        var selected: Int = -1
            set(v) {
                field = v
                restyle(v)
            }
    }

    /** A card: [view] is the card, [header] its title row (null without a title), [body] where rows go. */
    class Card(val view: LinearLayout, val header: LinearLayout?, val body: LinearLayout) {
        var visible: Boolean
            get() = view.visibility == View.VISIBLE
            set(v) { view.visibility = if (v) View.VISIBLE else View.GONE }

        fun add(child: View): Card {
            body.addView(child, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
            return this
        }
    }

    // --- Layout ---

    /** A tab's column: padded, and capped in width so landscape and tablets stay readable. */
    fun pageColumn(): LinearLayout = object : LinearLayout(context) {
        override fun onMeasure(widthSpec: Int, heightSpec: Int) {
            val max = dp(MAX_WIDTH_DP)
            val w = if (MeasureSpec.getSize(widthSpec) > max) MeasureSpec.makeMeasureSpec(max, MeasureSpec.EXACTLY) else widthSpec
            super.onMeasure(w, heightSpec)
        }
    }.apply {
        orientation = LinearLayout.VERTICAL
        setPadding(dp(16), dp(24), dp(16), dp(32))
    }

    /** The big heading at the top of a tab. */
    fun pageTitle(t: String): TextView = text(t, 28f, R.color.text_primary, medium = true).apply {
        setPadding(dp(4), 0, dp(4), dp(4))
        isFocusable = true
        isAccessibilityHeading = true
    }

    /**
     * Home's title row: the title on one line, shrinking from 28 to 16 sp so the [trailing]
     * views (the version tag, the theme toggle) fit on a narrow phone.
     */
    fun titleRow(title: String, vararg trailing: View): LinearLayout = line().apply {
        setPadding(dp(4), 0, dp(4), dp(4))
        addView(text(title, 28f, R.color.text_primary, medium = true).apply {
            maxLines = 1
            isFocusable = true
            isAccessibilityHeading = true
            setAutoSizeTextTypeUniformWithConfiguration(16, 28, 1, TypedValue.COMPLEX_UNIT_SP)
        }, LinearLayout.LayoutParams(0, WRAP, 1f))
        for (v in trailing) addView(v, LinearLayout.LayoutParams(WRAP, WRAP).apply { marginStart = dp(8) })
    }

    /** The top of a detail page: a back arrow read as [backLabel], then the page's [title]. */
    fun detailHeader(title: String, backLabel: String, onBack: () -> Unit): LinearLayout = line().apply {
        setPadding(0, 0, dp(4), dp(4))
        addView(ImageView(context).apply {
            setImageResource(R.drawable.ic_back)
            setColorFilter(color(R.color.text_primary))
            scaleType = ImageView.ScaleType.CENTER
            contentDescription = backLabel
            background = selectable(borderless = true)
            isClickable = true
            isFocusable = true
            setOnClickListener { onBack() }
        }, LinearLayout.LayoutParams(dp(48), dp(48)).apply { marginStart = dp(-8) })
        addView(text(title, 22f, R.color.text_primary, medium = true).apply {
            isFocusable = true
            isAccessibilityHeading = true
        }, LinearLayout.LayoutParams(0, WRAP, 1f).apply { marginStart = dp(4) })
    }

    /** A small caps label above a group of cards, added to [parent]. The card after it uses topMarginDp = 8. */
    fun sectionLabel(parent: LinearLayout, t: String): TextView {
        val label = text(t.uppercase(), 12f, R.color.text_secondary, medium = true).apply {
            letterSpacing = 0.08f
            setPadding(dp(8), dp(20), dp(8), 0)
            isAccessibilityHeading = true
            contentDescription = t
        }
        parent.addView(label)
        return label
    }

    /**
     * A rounded card added to [parent], with an optional title. Rows go in [Card.body], which
     * draws a divider between every two visible children (none in a HERO card).
     */
    fun card(parent: LinearLayout, title: String? = null, kind: CardKind = CardKind.PLAIN, topMarginDp: Int = 16): Card {
        val view = stack().apply {
            when (kind) {
                CardKind.PLAIN -> setPadding(dp(20), dp(14), dp(20), dp(10))
                CardKind.ROWS -> setPadding(dp(20), dp(8), dp(20), dp(8))
                CardKind.HERO -> setPadding(dp(24), dp(24), dp(24), dp(24))
            }
            background = rounded(color(R.color.card), if (kind == CardKind.HERO) HERO_RADIUS_DP else CARD_RADIUS_DP)
        }
        var header: LinearLayout? = null
        if (title != null) {
            header = line().apply {
                minimumHeight = dp(40)
                addView(text(title, 17f, R.color.text_primary, medium = true).apply { isAccessibilityHeading = true },
                    LinearLayout.LayoutParams(0, WRAP, 1f))
            }
            view.addView(header, LinearLayout.LayoutParams(MATCH, WRAP))
        }
        val body = stack().apply {
            if (kind != CardKind.HERO) {
                dividerDrawable = GradientDrawable().apply {
                    setColor(color(R.color.divider))
                    setSize(dp(1), dp(1))
                }
                showDividers = LinearLayout.SHOW_DIVIDER_MIDDLE
            }
        }
        view.addView(body, LinearLayout.LayoutParams(MATCH, WRAP))
        parent.addView(view, LinearLayout.LayoutParams(MATCH, WRAP).apply { topMargin = dp(topMarginDp) })
        return Card(view, header, body)
    }

    /**
     * Rows that belong together, with no dividers between them; a card body draws one above
     * and below the group. Hide the group itself when all of its children are hidden.
     */
    fun group(vararg children: View): LinearLayout = stack().apply {
        for (c in children) addView(c, LinearLayout.LayoutParams(MATCH, WRAP))
    }

    fun divider(insetStartDp: Int = 0): View = View(context).apply {
        setBackgroundColor(color(R.color.divider))
        layoutParams = LinearLayout.LayoutParams(MATCH, dp(1)).apply { marginStart = dp(insetStartDp) }
        importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
    }

    fun stack(): LinearLayout = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }

    fun line(): LinearLayout = LinearLayout(context).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
    }

    // --- Rows ---

    /** A title and subtitle; tapping it runs [onClick] (usually a dialog). No chevron. */
    fun row(title: String, subtitle: String = "", onClick: (() -> Unit)? = null): Row {
        val (view, titleView, subtitleView) = rowParts(title, subtitle, 16f, 52, onClick)
        return Row(view, titleView, subtitleView)
    }

    /** A row with a switch at the end; the whole row is the touch target and reads as a switch. The caller sets isChecked. */
    fun switchRow(title: String, subtitle: String = "", onClick: () -> Unit): SwitchRow {
        val switch = MaterialSwitch(context).apply {
            isClickable = false
            isFocusable = false
            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
        }
        val (view, titleView, subtitleView) = rowParts(title, subtitle, 16f, 60, onClick)
        view.addView(switch, LinearLayout.LayoutParams(WRAP, WRAP).apply { marginStart = dp(12) })
        view.accessibilityDelegate = checkableDelegate(Switch::class.java.name) { switch.isChecked }
        return SwitchRow(view, titleView, subtitleView, switch)
    }

    /**
     * A row with a coloured dot before the text and a button at the end, hidden until
     * [StatusRow.show] gives it a label. The button runs [onAction], or [onClick] when that is null.
     */
    fun statusRow(title: String, onAction: (() -> Unit)? = null, onClick: (() -> Unit)? = null): StatusRow {
        val (view, titleView, subtitleView) = rowParts(title, "", 15f, 52, onClick)
        val dot = dot(Tone.NEUTRAL)
        view.addView(dot, 0, LinearLayout.LayoutParams(dp(10), dp(10)).apply {
            marginStart = dp(4)
            marginEnd = dp(14)
        })
        val button = button("", Look.TONAL) { (onAction ?: onClick)?.invoke() }.apply { visibility = View.GONE }
        view.addView(button, LinearLayout.LayoutParams(WRAP, WRAP).apply { marginStart = dp(10) })
        return StatusRow(view, titleView, subtitleView, dot, button)
    }

    /** A title and a detail, with a button at the end. */
    fun actionRow(title: String, detail: String, action: String, look: Look, onAction: () -> Unit): ActionRow {
        val (view, titleView, subtitleView) = rowParts(title, detail, 15f, 52, null)
        val button = button(action, look) { onAction() }.apply { contentDescription = "$action: $title" }
        view.addView(button, LinearLayout.LayoutParams(WRAP, WRAP).apply { marginStart = dp(12) })
        return ActionRow(view, titleView, subtitleView, button)
    }

    /** A row that opens a page or another screen, with a chevron at the end. */
    fun navRow(title: String, subtitle: String = "", onClick: () -> Unit): Row {
        val (view, titleView, subtitleView) = rowParts(title, subtitle, 16f, 60, onClick)
        view.addView(icon(R.drawable.ic_chevron, R.color.text_secondary, 20), LinearLayout.LayoutParams(dp(20), dp(20)).apply {
            marginStart = dp(12)
        })
        return Row(view, titleView, subtitleView)
    }

    /** The one line under a pill's row that opens its page: 13 sp text and a chevron, indented [indentDp]. */
    fun summaryLine(indentDp: Int = 24, onClick: () -> Unit): SummaryLine {
        val text = text("", 13f, R.color.text_secondary).apply {
            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
        }
        val view = line().apply {
            minimumHeight = dp(48)
            setPaddingRelative(dp(indentDp), 0, 0, dp(4))
            background = selectable()
            isClickable = true
            isFocusable = true
            setOnClickListener { onClick() }
            addView(text, LinearLayout.LayoutParams(0, WRAP, 1f))
            addView(icon(R.drawable.ic_chevron, R.color.text_secondary, 20), LinearLayout.LayoutParams(dp(20), dp(20)).apply {
                marginStart = dp(12)
            })
        }
        return SummaryLine(view, text)
    }

    /** A key on the left (92 dp, 13 sp) and its value (15 sp, in [Row.subtitle]), like Usage's lines. */
    fun detailRow(key: String, value: String = ""): Row {
        val keyView = text(key, 13f, R.color.text_secondary)
        val valueView = text(value, 15f, R.color.text_primary)
        val view = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.TOP
            setPadding(0, dp(6), 0, dp(6))
            addView(keyView, LinearLayout.LayoutParams(dp(92), WRAP))
            addView(valueView, LinearLayout.LayoutParams(0, WRAP, 1f))
        }
        return Row(view, keyView, valueView)
    }

    /** Pills to pick one of [labels], for use on a card. [onPick] gets the index the user tapped. */
    fun segmented(labels: List<String>, onPick: (Int) -> Unit): Segmented {
        val view = line()
        val pills = labels.mapIndexed { i, label ->
            text(label, 14f, R.color.text_secondary, medium = true).apply {
                gravity = Gravity.CENTER
                minHeight = dp(40)
                maxLines = 1
                setPadding(dp(16), dp(8), dp(16), dp(8))
                isClickable = true
                isFocusable = true
            }.also { pill ->
                view.addView(pill, LinearLayout.LayoutParams(WRAP, WRAP).apply { if (i > 0) marginStart = dp(8) })
            }
        }
        val seg = Segmented(view) { picked ->
            pills.forEachIndexed { i, pill ->
                val on = i == picked
                pill.setTextColor(color(if (on) R.color.card else R.color.text_secondary))
                pill.background = RippleDrawable(
                    ColorStateList.valueOf(color(R.color.ripple)),
                    rounded(color(if (on) R.color.text_primary else R.color.inset), PILL_RADIUS_DP),
                    rounded(Color.WHITE, PILL_RADIUS_DP),
                )
            }
        }
        pills.forEachIndexed { i, pill ->
            pill.accessibilityDelegate = checkableDelegate(RadioButton::class.java.name) { seg.selected == i }
            pill.setOnClickListener {
                if (seg.selected != i) {
                    seg.selected = i
                    onPick(i)
                }
            }
        }
        seg.selected = -1
        return seg
    }

    /** A segmented choice under a row, indented 24: [label] on the left, the pills on the right. */
    fun segmentedRow(label: String, seg: Segmented): LinearLayout = line().apply {
        minimumHeight = dp(48)
        setPaddingRelative(dp(24), 0, 0, dp(8))
        addView(text(label, 13f, R.color.text_secondary), LinearLayout.LayoutParams(0, WRAP, 1f))
        addView(seg.view, LinearLayout.LayoutParams(WRAP, WRAP).apply { marginStart = dp(8) })
    }

    /**
     * The sun / system / moon toggle for Home's title row: three icon segments in a
     * card-coloured pill. Each segment is 44x48 dp to touch; the pill is drawn 44 dp tall
     * and the picked segment 40, so it still looks small next to the title.
     * [Segmented.selected] is the [ThemeMode] ordinal; the caller sets it in refresh
     * (settings.themeMode.ordinal).
     */
    fun themeToggle(onPick: (ThemeMode) -> Unit): Segmented {
        val view = line().apply {
            setPadding(dp(2), 0, dp(2), 0)
            background = LayerDrawable(arrayOf(rounded(color(R.color.card), 22))).apply { setLayerInset(0, 0, dp(2), 0, dp(2)) }
        }
        val icons = listOf(R.drawable.ic_theme_light, R.drawable.ic_theme_system, R.drawable.ic_theme_night)
        val segments = ThemeMode.entries.map { mode ->
            ImageView(context).apply {
                setImageResource(icons[mode.ordinal])
                scaleType = ImageView.ScaleType.FIT_CENTER
                // A 20 dp icon in the middle.
                setPadding(dp(12), dp(14), dp(12), dp(14))
                contentDescription = mode.label
                isClickable = true
                isFocusable = true
            }.also { view.addView(it, LinearLayout.LayoutParams(dp(THEME_SEGMENT_W_DP), dp(MIN_TOUCH_DP))) }
        }
        val seg = Segmented(view) { picked ->
            segments.forEachIndexed { i, s ->
                val on = i == picked
                s.setColorFilter(color(if (on) R.color.on_accent_container else R.color.text_secondary))
                s.background = RippleDrawable(
                    ColorStateList.valueOf(color(R.color.ripple)),
                    if (on) rounded(color(R.color.accent_container), 20) else null,
                    rounded(Color.WHITE, 20),
                ).apply {
                    // The fill and the ripple are 40 dp tall inside the 48 dp segment.
                    for (layer in 0 until numberOfLayers) setLayerInset(layer, 0, dp(4), 0, dp(4))
                }
            }
        }
        segments.forEachIndexed { i, s ->
            s.accessibilityDelegate = checkableDelegate(RadioButton::class.java.name) { seg.selected == i }
            s.setOnClickListener {
                if (seg.selected != i) {
                    seg.selected = i
                    onPick(ThemeMode.entries[i])
                }
            }
        }
        seg.selected = -1
        return seg
    }

    /** A 13 sp note indented 24, under the row it belongs to. */
    fun subNote(t: String): TextView = text(t, 13f, R.color.text_secondary).apply {
        setPaddingRelative(dp(24), 0, 0, dp(8))
    }

    // --- Small pieces ---

    fun text(t: String, sizeSp: Float, colorId: Int, medium: Boolean = false): TextView = TextView(context).apply {
        text = t
        textSize = sizeSp
        if (medium) typeface = MEDIUM
        setTextColor(color(colorId))
    }

    /** 13 sp text for a line of explanation in a card. */
    fun note(t: String, colorId: Int = R.color.text_secondary): TextView = text(t, 13f, colorId).apply {
        setPadding(0, dp(4), 0, dp(6))
    }

    /** A small rounded label, like the version on Home. */
    fun tag(t: String, bg: Int = R.color.accent_container, fg: Int = R.color.on_accent_container): TextView =
        text(t, 12f, fg, medium = true).apply {
            background = rounded(color(bg), 12)
            setPadding(dp(10), dp(4), dp(10), dp(4))
            maxLines = 1
        }

    fun dot(tone: Tone, sizeDp: Int = 10): View = View(context).apply {
        background = GradientDrawable().apply {
            shape = GradientDrawable.OVAL
            setColor(color(toneColor(tone)))
            setSize(dp(sizeDp), dp(sizeDp))
        }
        importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
    }

    /** A vector icon tinted [colorId], with LinearLayout params of [sizeDp]; decorative unless the caller adds a description. */
    fun icon(drawableId: Int, colorId: Int, sizeDp: Int = 24): ImageView = ImageView(context).apply {
        setImageResource(drawableId)
        setColorFilter(color(colorId))
        layoutParams = LinearLayout.LayoutParams(dp(sizeDp), dp(sizeDp))
        importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
    }

    fun button(label: String, look: Look, onClick: () -> Unit): Button = Button(context).apply {
        text = label
        isAllCaps = false
        textSize = 14f
        typeface = MEDIUM
        stateListAnimator = null
        minWidth = 0
        minimumWidth = 0
        minHeight = 0
        minimumHeight = dp(48)
        maxLines = 1
        ellipsize = TextUtils.TruncateAt.END
        setPadding(dp(18), dp(8), dp(18), dp(8))
        styleButton(this, look)
        setOnClickListener { onClick() }
    }

    /** Gives [button] the colours of [look]. */
    fun styleButton(button: Button, look: Look) {
        val (fill, fg, stroke) = when (look) {
            Look.PRIMARY -> Triple(color(R.color.accent), color(R.color.on_accent), null)
            Look.TONAL -> Triple(color(R.color.accent_container), color(R.color.on_accent_container), null)
            Look.OUTLINE -> Triple(Color.TRANSPARENT, color(R.color.text_primary), color(R.color.outline))
            Look.DANGER -> Triple(Color.TRANSPARENT, color(R.color.warn), color(R.color.warn))
            Look.TEXT -> Triple(Color.TRANSPARENT, color(R.color.accent), null)
        }
        button.setTextColor(fg)
        button.background = RippleDrawable(
            ColorStateList.valueOf(color(R.color.ripple)),
            rounded(fill, PILL_RADIUS_DP, stroke),
            rounded(Color.WHITE, PILL_RADIUS_DP),
        )
    }

    /** The theme's touch feedback, bounded to the view or, with [borderless], a circle around it. */
    fun selectable(borderless: Boolean = false): Drawable? {
        val tv = TypedValue()
        val attr = if (borderless) android.R.attr.selectableItemBackgroundBorderless else android.R.attr.selectableItemBackground
        context.theme.resolveAttribute(attr, tv, true)
        return context.getDrawable(tv.resourceId)
    }

    private fun toneColor(tone: Tone) = when (tone) {
        Tone.OK -> R.color.ok
        Tone.ATTENTION -> R.color.attention
        Tone.NEUTRAL -> R.color.neutral_dot
    }

    private data class RowParts(val view: LinearLayout, val title: TextView, val subtitle: TextView)

    // No horizontal padding: the card has it.
    private fun rowParts(title: String, subtitle: String, titleSp: Float, minHeightDp: Int, onClick: (() -> Unit)?): RowParts {
        val row = line().apply {
            minimumHeight = dp(minHeightDp)
            setPadding(0, dp(10), 0, dp(10))
            isClickable = onClick != null
            isFocusable = onClick != null
            if (onClick != null) {
                background = selectable()
                setOnClickListener { onClick() }
            }
        }
        val texts = stack()
        val titleView = text(title, titleSp, R.color.text_primary)
        val subtitleView = text(subtitle, 13f, R.color.text_secondary).apply {
            setPadding(0, dp(2), 0, 0)
            setLineSpacing(0f, 1.1f)
            if (subtitle.isEmpty()) visibility = View.GONE
        }
        texts.addView(titleView)
        texts.addView(subtitleView)
        row.addView(texts, LinearLayout.LayoutParams(0, WRAP, 1f))
        return RowParts(row, titleView, subtitleView)
    }

    private fun checkableDelegate(className: String, checked: () -> Boolean) = object : View.AccessibilityDelegate() {
        override fun onInitializeAccessibilityNodeInfo(host: View, info: AccessibilityNodeInfo) {
            super.onInitializeAccessibilityNodeInfo(host, info)
            info.className = className
            info.isCheckable = true
            info.isChecked = checked()
        }
    }

    // --- Dialog content ---

    fun editText(hint: String, value: String, type: Int) = EditText(context).apply {
        this.hint = hint
        inputType = type
        setText(value)
    }

    fun padded(view: View) = FrameLayout(context).apply {
        setPadding(dp(20), dp(8), dp(20), 0)
        addView(view)
    }

    fun vertical(padH: Int, padV: Int = padH) = LinearLayout(context).apply {
        orientation = LinearLayout.VERTICAL
        setPadding(padH, padV, padH, padV)
    }

    // --- Basics ---

    fun rounded(fill: Int, radiusDp: Int, stroke: Int? = null) = GradientDrawable().apply {
        cornerRadius = dp(radiusDp).toFloat()
        setColor(fill)
        if (stroke != null) setStroke(dp(1), stroke)
    }

    fun dp(n: Int) = (n * context.resources.displayMetrics.density).toInt()
    fun color(id: Int) = context.getColor(id)
    fun toast(msg: String) = Toast.makeText(context, msg, Toast.LENGTH_SHORT).show()
    fun attrColor(attr: Int): Int {
        val ta = context.obtainStyledAttributes(intArrayOf(attr))
        val color = ta.getColor(0, 0)
        ta.recycle()
        return color
    }

    companion object {
        private const val WRAP = ViewGroup.LayoutParams.WRAP_CONTENT
        private const val MATCH = ViewGroup.LayoutParams.MATCH_PARENT
        private const val MAX_WIDTH_DP = 640
        private const val CARD_RADIUS_DP = 20
        private const val HERO_RADIUS_DP = 24
        private const val PILL_RADIUS_DP = 24
        /** The smallest side of anything tapped. */
        private const val MIN_TOUCH_DP = 48
        private const val THEME_SEGMENT_W_DP = 44
        val MEDIUM: Typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
    }
}
