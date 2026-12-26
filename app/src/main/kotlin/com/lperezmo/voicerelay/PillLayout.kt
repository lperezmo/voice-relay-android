package com.lperezmo.voicerelay

/**
 * Where the pills ([VolumePillView] above the dictate button, [VolumeTrackView]
 * above that, [GlyphPillView] below, [TimerPillView] upright beside the button,
 * toward the middle of the screen) sit for a button whose ring window is at
 * (bubbleX, bubbleY), and how far they reach past it. The button is a
 * [buttonDp] circle centered in a [ringDp] square window; [dp] is the screen
 * density. Kept free of Android so it can be unit tested.
 */
class PillLayout(private val dp: Float, ringDp: Int, buttonDp: Int, marginDp: Int) {

    private val ring = (ringDp * dp).toInt()
    private val button = (buttonDp * dp).toInt()
    private val margin = (marginDp * dp).toInt()

    data class Spot(val x: Int, val y: Int)

    /** True when the button sits on the right half of the screen, so things open to its left. */
    fun onRight(bubbleX: Int, screenW: Int): Boolean = bubbleX + ring / 2 > screenW / 2

    /** Centered over the button, [PILL_GAP_DP] above it; the touch area reaches down to just short of it. */
    fun volumePill(bubbleX: Int, bubbleY: Int, width: Int, height: Int): Spot {
        val buttonTop = bubbleY + (ring - button) / 2
        val pillBottom = buttonTop - (PILL_GAP_DP * dp).toInt()
        return Spot(
            bubbleX + (ring - width) / 2,
            (pillBottom + (VolumePillView.BOTTOM_PAD_DP * dp).toInt() - height).coerceAtLeast(0),
        )
    }

    /**
     * The brightness pill: in the volume pill's place when that is off, else one row above it,
     * its drawn pill [PILL_GAP_DP] over the volume pill's. Its window grows upward from there, as
     * the volume pill's does; under it the volume pill's window is only [VolumePillView.STACKED_H_DP].
     */
    fun brightnessPill(bubbleX: Int, bubbleY: Int, width: Int, height: Int, volumeShown: Boolean): Spot {
        val buttonTop = bubbleY + (ring - button) / 2
        val pillBottom = buttonTop - (PILL_GAP_DP * dp).toInt() - rowDp(if (volumeShown) 1 else 0)
        return Spot(
            bubbleX + (ring - width) / 2,
            (pillBottom + (VolumePillView.BOTTOM_PAD_DP * dp).toInt() - height).coerceAtLeast(0),
        )
    }

    /** How far up row [row] of the pills over the button starts from row 0 (the one right over the button), in px. */
    private fun rowDp(row: Int): Int = ((VolumePillView.PILL_H_DP + PILL_GAP_DP) * row * dp).toInt()

    /**
     * Above the pill in row [row] (0 right over the button, 1 above that), flush with the
     * button's outer edge so it opens toward the middle of the screen.
     */
    fun track(bubbleX: Int, bubbleY: Int, width: Int, height: Int, screenW: Int, row: Int = 0): Spot {
        val x = if (onRight(bubbleX, screenW)) bubbleX + (ring + button) / 2 - width else bubbleX + (ring - button) / 2
        val buttonTop = bubbleY + (ring - button) / 2
        val pillTop = buttonTop - ((PILL_GAP_DP + VolumePillView.PILL_H_DP) * dp).toInt() - rowDp(row)
        return Spot(
            x.coerceIn(margin, maxOf(margin, screenW - width - margin)),
            (pillTop - (TRACK_GAP_DP * dp).toInt() - height).coerceAtLeast(margin),
        )
    }

    /** Centered under the button, [PILL_GAP_DP] below it; the touch area reaches up to just short of it. */
    fun glyphPill(bubbleX: Int, bubbleY: Int, width: Int, height: Int, screenH: Int): Spot {
        val buttonBottom = bubbleY + (ring + button) / 2
        val pillTop = buttonBottom + (PILL_GAP_DP * dp).toInt()
        return Spot(
            bubbleX + (ring - width) / 2,
            (pillTop - (GlyphPillView.TOP_PAD_DP * dp).toInt()).coerceAtMost(maxOf(0, screenH - height)),
        )
    }

    /**
     * The timer pill's touch window: beside the button on the side facing the middle of the
     * screen, level with it, its inner edge on the button's edge (the button's window lies over
     * that strip and keeps its own touches). The tab is drawn [timerStubInset] in from that
     * inner edge, so it sits [TIMER_STUB_GAP_DP] from the button.
     */
    fun timerPill(bubbleX: Int, bubbleY: Int, width: Int, height: Int, screenW: Int, screenH: Int): Spot {
        val buttonLeft = bubbleX + (ring - button) / 2
        val x = if (onRight(bubbleX, screenW)) buttonLeft - width else buttonLeft + button
        return Spot(
            x.coerceIn(0, maxOf(0, screenW - width)),
            (bubbleY + (ring - height) / 2).coerceIn(0, maxOf(0, screenH - height)),
        )
    }

    /** How far the tab's middle is from the touch window's inner edge (the edge on the button's side), in px. */
    fun timerStubInset(): Float = (TIMER_STUB_GAP_DP + TIMER_STUB_W_DP / 2) * dp

    /** The middle of the drawn tab, on the screen, for a button whose ring window is at (bubbleX, bubbleY). */
    fun timerStubCentre(bubbleX: Int, bubbleY: Int, screenW: Int, screenH: Int): Spot {
        val w = (TIMER_W_DP * dp).toInt()
        val h = (TIMER_H_DP * dp).toInt()
        val pill = timerPill(bubbleX, bubbleY, w, h, screenW, screenH)
        val inset = timerStubInset().toInt()
        val x = if (onRight(bubbleX, screenW)) pill.x + w - inset else pill.x + inset
        return Spot(x, pill.y + h / 2)
    }

    /**
     * The timer panel (the running timers over the timer track) or the minutes card, [width] x
     * [height]. It opens toward the middle of the screen with its bottom at the top of the
     * button, or under the button when there is no room above, never reaches the button's
     * column, and leaves the timer pill uncovered even where a narrow screen pushes it over
     * the pill's column.
     */
    fun timerPanel(bubbleX: Int, bubbleY: Int, width: Int, height: Int, screenW: Int, screenH: Int): Spot {
        val gap = (TIMER_CARD_GAP_DP * dp).toInt()
        val edge = (TIMER_CARD_MARGIN_DP * dp).toInt()
        val x = if (onRight(bubbleX, screenW)) bubbleX - gap - width else bubbleX + ring + gap
        // Clear of the timer pill's touch window too, which is a little taller than the ring window.
        val over = bubbleY - timerOverhang() - height
        val y = if (over >= edge) over else bubbleY + ring + timerOverhang()
        return Spot(
            x.coerceIn(edge, maxOf(edge, screenW - width - edge)),
            y.coerceIn(edge, maxOf(edge, screenH - height - edge)),
        )
    }

    /**
     * How far the pills over the button reach past the top of the ring window (0 when none is
     * shown), for [BubbleBounds]: the volume pill, and the timer pill's touch window, which is a
     * little taller than the ring.
     */
    fun above(volumeShown: Boolean, timerShown: Boolean = false, brightnessShown: Boolean = false): Int {
        val inset = (ring - button) / 2
        val rows = (if (volumeShown) 1 else 0) + (if (brightnessShown) 1 else 0)
        val volume = if (rows > 0) ((VolumePillView.H_DP - VolumePillView.BOTTOM_PAD_DP + PILL_GAP_DP) * dp).toInt() + rowDp(rows - 1) - inset else 0
        return maxOf(0, volume, if (timerShown) timerOverhang() else 0)
    }

    /**
     * How far the timer pill reaches past the side of the ring window, toward the middle of the
     * screen (0 when it is not shown): messages shown beside the button start past it.
     */
    fun beside(timerShown: Boolean): Int {
        if (!timerShown) return 0
        val inset = (ring - button) / 2
        return maxOf(0, (TIMER_W_DP * dp).toInt() - inset)
    }

    /** How far the pills under the button reach past the bottom of the ring window (0 when none is shown), for [BubbleBounds]. */
    fun below(glyphShown: Boolean, timerShown: Boolean = false): Int {
        val inset = (ring - button) / 2
        val glyph = if (glyphShown) ((GlyphPillView.H_DP - GlyphPillView.TOP_PAD_DP + PILL_GAP_DP) * dp).toInt() - inset else 0
        return maxOf(0, glyph, if (timerShown) timerOverhang() else 0)
    }

    /**
     * The edge tab's window ([EdgeTabView]), [width] x [height]: flush with the screen edge the
     * button is docked to (the button sits a margin in from it), level with the button.
     */
    fun edgeTab(bubbleX: Int, bubbleY: Int, width: Int, height: Int, screenW: Int): Spot {
        val x = if (onRight(bubbleX, screenW)) bubbleX + ring + margin - width else bubbleX - margin
        return Spot(x, bubbleY + (ring - height) / 2)
    }

    /**
     * The grip's touch window ([GripView]), [width] x [height]: level with the button, on the
     * side facing the middle of the screen, past the timer pill's drawn tab when [timerShown]
     * and in that tab's place when not. Its drawn bar sits [GRIP_BAR_INSET_DP] in from the
     * window's side nearer the button, so the window reaches further toward the middle.
     */
    fun grip(bubbleX: Int, bubbleY: Int, width: Int, height: Int, screenW: Int, timerShown: Boolean): Spot {
        val bar = gripBarX(bubbleX, screenW, timerShown)
        val inset = (GRIP_BAR_INSET_DP * dp).toInt()
        val x = if (onRight(bubbleX, screenW)) bar + inset - width else bar - inset
        return Spot(x, bubbleY + (ring - height) / 2)
    }

    /** The middle of the grip's drawn bar across the screen, for a button whose ring window is at [bubbleX]. */
    fun gripBarX(bubbleX: Int, screenW: Int, timerShown: Boolean): Int {
        val buttonLeft = bubbleX + (ring - button) / 2
        val gap = (gripGapDp(timerShown) * dp).toInt() + (GRIP_BAR_W_DP * dp / 2f).toInt()
        return if (onRight(bubbleX, screenW)) buttonLeft - gap else buttonLeft + button + gap
    }

    /** How far the grip's bar sits in from the screen edge the button is docked to: how far the rail slides to tuck away. */
    fun gripFromEdge(bubbleX: Int, screenW: Int, timerShown: Boolean): Int {
        val bar = gripBarX(bubbleX, screenW, timerShown)
        return if (onRight(bubbleX, screenW)) screenW - bar else bar
    }

    /** Space between the button and the grip's bar: past the timer pill's tab, or where that tab would start. */
    private fun gripGapDp(timerShown: Boolean): Float =
        if (timerShown) TIMER_STUB_GAP_DP + TIMER_STUB_W_DP + GRIP_GAP_DP else TIMER_STUB_GAP_DP + GRIP_ALONE_GAP_DP

    /**
     * How far what is drawn over the button reaches past the top of the ring window: the volume
     * pill when it is shown, else the button itself, which sits a little inside (so below 0).
     */
    fun drawnAbove(volumeShown: Boolean, brightnessShown: Boolean = false): Int {
        val inset = (ring - button) / 2
        val rows = (if (volumeShown) 1 else 0) + (if (brightnessShown) 1 else 0)
        return if (rows > 0) ((PILL_GAP_DP + VolumePillView.PILL_H_DP) * dp).toInt() + rowDp(rows - 1) - inset else -inset
    }

    /**
     * The Hide pill's touch window ([EdgeTabView]), [width] x [height]: centred over the button,
     * its drawn pill [GROUP_GAP_DP] above whatever reaches [drawnAbove] px past the ring window's top.
     */
    fun hidePill(bubbleX: Int, bubbleY: Int, width: Int, height: Int, drawnAbove: Int): Spot =
        Spot(bubbleX + (ring - width) / 2, (bubbleY - hideAbove(drawnAbove, height)).coerceAtLeast(0))

    /** How far the Hide pill's window, [height] tall, reaches past the top of the ring window, for [BubbleBounds]. */
    fun hideAbove(drawnAbove: Int, height: Int): Int =
        drawnAbove + (GROUP_GAP_DP * dp).toInt() + (height + (HIDE_PILL_H_DP * dp).toInt()) / 2

    /**
     * How far what is drawn under the button reaches past the bottom of the ring window: the
     * Glyph pill when it is shown, else the button itself, which sits a little inside (so below 0).
     */
    fun drawnBelow(glyphShown: Boolean): Int {
        val inset = (ring - button) / 2
        return if (glyphShown) ((PILL_GAP_DP + GlyphPillView.PILL_H_DP) * dp).toInt() - inset else -inset
    }

    /**
     * Where the drawn top of the link pill in place [index] (Settings, Screenshot, Print, Stuff, target, in that
     * order, counting only the ones shown) is, past the bottom of the ring window, when what is
     * drawn under the button reaches [drawnBelow] px past it: the first [GROUP_GAP_DP] under that,
     * the rest [LINK_GAP_DP] apart.
     */
    fun linkTop(drawnBelow: Int, index: Int): Int =
        drawnBelow + (GROUP_GAP_DP * dp).toInt() + index * ((LINK_PILL_H_DP + LINK_GAP_DP) * dp).toInt()

    /**
     * A link pill's touch window ([SettingsPillView], [ScreenshotPillView], [TargetPillView],
     * and [PrintPillView] and [StuffPillView] with the phone unlocked),
     * [width] x [height], for a drawn pill whose top is [linkTop] px past the ring window's
     * bottom. The drawn pill, [LINK_PILL_W_DP] wide in the middle of the window, ends where the
     * ring window ends on the screen edge side, so every pill of the cluster shares that edge.
     * Kept on the screen.
     */
    fun linkPill(bubbleX: Int, bubbleY: Int, width: Int, height: Int, linkTop: Int, screenW: Int, screenH: Int): Spot {
        // The drawn pill sits this far in from each side of the window.
        val side = (width - (LINK_PILL_W_DP * dp).toInt()) / 2
        val x = if (onRight(bubbleX, screenW)) bubbleX + ring + side - width else bubbleX - side
        return Spot(
            x.coerceIn(0, maxOf(0, screenW - width)),
            (bubbleY + ring + linkBelow(linkTop, height) - height).coerceIn(0, maxOf(0, screenH - height)),
        )
    }

    /**
     * The target track ([TargetTrackView]), [width] x [height], for a target pill whose window
     * spans [pillTop] to [pillBottom]: under the pill when the screen has the room, else over it,
     * and flush with the button's outer edge like the volume track, so it opens toward the middle.
     */
    fun targetTrack(bubbleX: Int, pillTop: Int, pillBottom: Int, width: Int, height: Int, screenW: Int, screenH: Int): Spot {
        val x = if (onRight(bubbleX, screenW)) bubbleX + (ring + button) / 2 - width else bubbleX + (ring - button) / 2
        val under = pillBottom - (TARGET_TRACK_OVERLAP_DP * dp).toInt()
        val y = if (under + height <= screenH - margin) under else pillTop + (TARGET_TRACK_OVERLAP_DP * dp).toInt() - height
        return Spot(x.coerceIn(margin, maxOf(margin, screenW - width - margin)), y.coerceAtLeast(margin))
    }

    /** How far a link pill's window, [height] tall, reaches past the bottom of the ring window, for [BubbleBounds]. */
    fun linkBelow(linkTop: Int, height: Int): Int = linkTop + ((LINK_PILL_H_DP * dp).toInt() + height) / 2

    /**
     * The Print pill's touch window on the lock screen ([PrintPillView]), [width] x [height]: centred under the
     * button like the Glyph pill, its drawn pill [PILL_GAP_DP] below whatever reaches
     * [drawnBelow] px past the ring window's bottom. Kept on the screen. The Stuff pill's
     * ([StuffPillView]) is placed the same way, under [stuffUnder].
     */
    fun printPill(bubbleX: Int, bubbleY: Int, width: Int, height: Int, drawnBelow: Int, screenW: Int, screenH: Int): Spot =
        Spot(
            (bubbleX + (ring - width) / 2).coerceIn(0, maxOf(0, screenW - width)),
            (bubbleY + ring + printBelow(drawnBelow, height) - height).coerceIn(0, maxOf(0, screenH - height)),
        )

    /**
     * How far the Print pill's window, [height] tall, reaches past the bottom of the ring
     * window, for [BubbleBounds]. At least [height]: the window never starts inside the ring
     * window, where it would take taps meant for the button.
     */
    fun printBelow(drawnBelow: Int, height: Int): Int =
        maxOf(height, drawnBelow + (PILL_GAP_DP * dp).toInt() + ((PRINT_PILL_H_DP * dp).toInt() + height) / 2)

    /**
     * How far the Print pill's drawn pill reaches past the bottom of the ring window on the lock
     * screen, its window [height] tall: what the Stuff pill ([StuffPillView]) sits under there.
     */
    fun printDrawnBelow(drawnBelow: Int, height: Int): Int =
        printBelow(drawnBelow, height) - (height - (PRINT_PILL_H_DP * dp).toInt()) / 2

    /**
     * What the Stuff pill sits under on the lock screen, as px past the bottom of the ring
     * window, to hand to [printPill] and [printBelow] in [drawnBelow]'s place: the Print pill when
     * [printShown] (so it is one row lower), else what the Print pill would sit under, so it
     * takes that pill's place. [height] is the Print pill's window's.
     */
    fun stuffUnder(drawnBelow: Int, height: Int, printShown: Boolean): Int =
        if (printShown) printDrawnBelow(drawnBelow, height) else drawnBelow

    /** The timer pill's touch window is centred on the ring window and this much taller on each side. */
    private fun timerOverhang(): Int = maxOf(0, ((TIMER_H_DP * dp).toInt() - ring + 1) / 2)

    companion object {
        /** Space between each pill (volume above, Glyph, Print and Stuff below) and the dictate button, and between the pills of one group. */
        const val PILL_GAP_DP = 8
        /** Space between groups: the Hide pill and what is over the button, the Glyph pill and the link pills. */
        const val GROUP_GAP_DP = 20
        /** The pills over and under the button (Hide, volume, Glyph, Print), centred on it: as wide as the ring window. */
        const val PILL_W_DP = 56f
        /** The drawn Hide pill, in the middle of its touch window. */
        const val HIDE_PILL_W_DP = PILL_W_DP
        const val HIDE_PILL_H_DP = PillSkin.PILL_H_DP
        /** The drawn Print pill under the Glyph pill, on the lock screen. Unlocked it is a link pill. */
        const val PRINT_PILL_W_DP = PILL_W_DP
        const val PRINT_PILL_H_DP = PillSkin.PILL_H_DP
        /** The link pills under the button (Settings, Screenshot, Print, Stuff, the target): wider, for their words. */
        const val LINK_PILL_W_DP = 88f
        const val LINK_PILL_H_DP = PillSkin.PILL_H_DP
        /** Space between one link pill and the next. */
        const val LINK_GAP_DP = PILL_GAP_DP
        /** The target pill's window has room around the drawn pill; the track sits this far into it. */
        const val TARGET_TRACK_OVERLAP_DP = 4
        /** Space between the track and the volume pill. */
        const val TRACK_GAP_DP = 12

        /**
         * The timer pill's touch window, beside the button, at least 44 dp each way. The drawn
         * pill is an upright tab [TIMER_STUB_W_DP] wide and [TIMER_TAB_H_DP] tall.
         */
        const val TIMER_W_DP = 44
        const val TIMER_H_DP = 60
        const val TIMER_STUB_W_DP = 20f
        const val TIMER_TAB_H_DP = 52f
        /** The tallest the tab gets for a long countdown: the button's ring window's height, so it never reaches the volume or Glyph pill. */
        const val TIMER_STUB_MAX_H_DP = 56f
        /** Room kept at each end of the tab, past its content. */
        const val TIMER_END_PAD_DP = 7f

        /**
         * The tab's height in dp for content [contentDp] long (dot or countdown, and badge):
         * [TIMER_TAB_H_DP], or taller when that does not fit, at most [TIMER_STUB_MAX_H_DP].
         */
        fun timerTabHeightDp(contentDp: Float): Float =
            maxOf(TIMER_TAB_H_DP, contentDp + 2 * TIMER_END_PAD_DP).coerceAtMost(TIMER_STUB_MAX_H_DP)
        /** Space between the tab and the button: it then meets the column of the pills over and under the button. */
        const val TIMER_STUB_GAP_DP = 6f

        /**
         * The grip beside the timer pill: a [GRIP_BAR_W_DP] x [GRIP_BAR_H_DP] bar in a touch window
         * [GRIP_W_DP] x [GRIP_H_DP], [GRIP_GAP_DP] past the timer pill's tab, or [GRIP_ALONE_GAP_DP]
         * further than the tab's own gap when there is no timer pill.
         */
        const val GRIP_BAR_W_DP = 8f
        const val GRIP_BAR_H_DP = 34f
        const val GRIP_W_DP = 24
        const val GRIP_H_DP = 56
        /** Wide enough that the grip's touch window stops short of the timer tab: a tap meant for timers never tucks. */
        const val GRIP_GAP_DP = 8f
        const val GRIP_ALONE_GAP_DP = 4f
        /** The bar's middle, in from the touch window's side nearer the button. */
        const val GRIP_BAR_INSET_DP = 8f

        /** Space between the timer panel and the button's window, and between the panel and the screen edge. */
        const val TIMER_CARD_GAP_DP = 38
        const val TIMER_CARD_MARGIN_DP = 16
    }
}
