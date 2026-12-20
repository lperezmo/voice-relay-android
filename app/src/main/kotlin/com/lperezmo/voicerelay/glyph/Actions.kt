package com.lperezmo.voicerelay.glyph

import android.app.Activity
import android.content.ActivityNotFoundException
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.util.Log
import android.widget.Toast
import com.lperezmo.voicerelay.FridgeLabels
import com.lperezmo.voicerelay.LabelOutcome
import com.lperezmo.voicerelay.RotateForcer
import com.lperezmo.voicerelay.WakeControlActivity
import com.lperezmo.voicerelay.WhisperAccessibilityService

/** Runs an [Action]. Called from the canvas while it is in front, so it may start activities. */
object Actions {
    const val TAG = "Glyph"

    // Phone Relay's exported share target ("Send to Claude"), which queues text in its inbox.
    const val RELAY_PKG = "com.lperezmo.phonerelay"
    const val RELAY_SHARE = "com.lperezmo.phonerelay.ShareActivity"

    /**
     * Returns false (after saying why) when the action could not start. A date label is sent
     * to Fridge Labels in the background: [onPrintFailed] runs, on the main thread, when it
     * turns out not to print after this has returned true.
     */
    fun run(activity: Activity, action: Action, onPrintFailed: (() -> Unit)? = null): Boolean = try {
        when (action) {
            Action.Nothing -> {
                toast(activity, "This shape has no action yet. Set one in Glyph settings.")
                false
            }
            is Action.OpenApp -> {
                val intent = activity.packageManager.getLaunchIntentForPackage(action.pkg)
                if (intent == null) {
                    toast(activity, "${action.name} is not installed.")
                    false
                } else {
                    activity.startActivity(intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                    true
                }
            }
            is Action.Url -> {
                activity.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(action.url)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                true
            }
            Action.RelayClipboard -> sendClipboard(activity)
            Action.WakeToggle -> toggleWakeWord(activity)
            Action.PrintDateLabel -> printDateLabel(activity, onPrintFailed)
            // the canvas turns itself into a page for this one when the feature is on (see PageController)
            Action.Ask -> {
                toast(activity, "Ask the Page is off. Turn it on in Voice Relay's settings.")
                false
            }
            Action.RotateFlip -> rotate(activity) { it.flip() }
            Action.RotateAuto -> rotate(activity) { it.auto() }
        }
    } catch (e: ActivityNotFoundException) {
        toast(activity, "Nothing on this phone opens that.")
        false
    } catch (e: SecurityException) {
        Log.w(TAG, "action refused: ${e.message}")
        toast(activity, "Android refused: ${e.message}")
        false
    }

    fun relayInstalled(context: Context) = installed(context, RELAY_PKG)

    /** Only works while our window has focus: Android lets nothing else read the clipboard. */
    private fun sendClipboard(activity: Activity): Boolean {
        if (!relayInstalled(activity)) return false.also { toast(activity, "Phone Relay is not installed.") }
        val clip = activity.getSystemService(ClipboardManager::class.java).primaryClip
        val text = clip?.takeIf { it.itemCount > 0 }?.getItemAt(0)?.coerceToText(activity)?.toString()
        if (text.isNullOrBlank()) return false.also { toast(activity, "The clipboard is empty.") }
        activity.startActivity(
            Intent(Intent.ACTION_SEND).apply {
                setClassName(RELAY_PKG, RELAY_SHARE)
                type = "text/plain"
                putExtra(Intent.EXTRA_TEXT, text)
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            },
        )
        return true
    }

    /**
     * Voice Relay's own wake word, through the non-exported alias its notifications use
     * ([WakeControlActivity.INTERNAL_ALIAS]), so it works even when other apps may not
     * control Voice Relay. WakeControlActivity does the toggle and its own checks.
     */
    private fun toggleWakeWord(activity: Activity): Boolean {
        activity.startActivity(
            Intent().setClassName(activity, WakeControlActivity.INTERNAL_ALIAS)
                .setAction(WakeControlActivity.ACTION_WAKE_TOGGLE)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
        )
        return true
    }

    /** The floating button's service owns the window that holds the screen ([RotateForcer]). */
    private fun rotate(context: Context, step: (RotateForcer) -> String): Boolean {
        val service = WhisperAccessibilityService.instance
            ?: return false.also { toast(context, Rotate.NO_SERVICE) }
        toast(context, step(service.rotation))
        return true
    }

    fun fridgeLabelsInstalled(context: Context) = FridgeLabels.installed(context)

    /**
     * Sends one date label to Fridge Labels ([FridgeLabels.printAsync]). False, after a toast,
     * when it cannot even be asked: Fridge Labels missing, or not letting Voice Relay print. The
     * answer comes later: a label that did not print says why and calls [onFailed] (the locked
     * canvas gives its print back); one Fridge Labels kept says whether it prints once the printer is
     * on or waits for Retry there.
     */
    private fun printDateLabel(context: Context, onFailed: (() -> Unit)?): Boolean {
        FridgeLabels.notReady(context)?.let { return false.also { _ -> toast(context, "$it.") } }
        FridgeLabels.printAsync(context, FridgeLabels.dateLabel()) { outcome ->
            when (outcome) {
                is LabelOutcome.Failed -> {
                    toast(context, "Not printed: ${outcome.reason}.")
                    onFailed?.invoke()
                }
                is LabelOutcome.Held -> toast(context, outcome.line("the label") + ".")
                LabelOutcome.Printed, LabelOutcome.Pending -> Unit
            }
        }
        return true
    }

    private fun installed(context: Context, pkg: String) = try {
        context.packageManager.getPackageInfo(pkg, 0)
        true
    } catch (e: PackageManager.NameNotFoundException) {
        false
    }

    fun toast(context: Context, text: String) =
        Toast.makeText(context.applicationContext, text, Toast.LENGTH_SHORT).show()
}
