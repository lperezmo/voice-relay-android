package com.lperezmo.voicerelay

import android.annotation.SuppressLint
import android.app.PendingIntent
import android.content.ComponentName
import android.content.Context
import android.os.Build
import android.service.quicksettings.Tile
import android.service.quicksettings.TileService

/**
 * Quick Settings tile that switches where dictation is typed: this phone, then
 * each paired computer in turn. On means a computer. With no computer paired,
 * a tap opens Voice Relay, where one is added.
 */
class ComputerTileService : TileService() {

    companion object {
        fun requestUpdate(context: Context) {
            try {
                requestListeningState(context, ComponentName(context, ComputerTileService::class.java))
            } catch (_: Exception) {
                // No tile added, or the system is not ready: nothing to redraw.
            }
        }
    }

    override fun onStartListening() = render()

    override fun onClick() {
        // The target is not changed from the lock screen: unlock first, then switch.
        if (isLocked) unlockAndRun { switchTarget() } else switchTarget()
    }

    private fun switchTarget() {
        val settings = AppSettings(this)
        val list = Computers.fromJson(SecretStore(this).getComputers())
        if (list.isEmpty()) return openApp()
        settings.typeOn = Computers.next(list, settings.typeOn)
        WhisperAccessibilityService.instance?.refreshTarget()
        render()
    }

    private fun render() {
        val tile = qsTile ?: return
        val target = Computers.target(Computers.fromJson(SecretStore(this).getComputers()), AppSettings(this).typeOn)
        tile.label = getString(R.string.computer_tile_label)
        tile.state = if (target != null) Tile.STATE_ACTIVE else Tile.STATE_INACTIVE
        tile.subtitle = target?.name ?: Computers.THIS_PHONE
        tile.updateTile()
    }

    @SuppressLint("StartActivityAndCollapseDeprecated")
    private fun openApp() {
        val intent = SettingsPill.openAppIntent(this)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            startActivityAndCollapse(PendingIntent.getActivity(this, 0, intent, PendingIntent.FLAG_IMMUTABLE))
        } else {
            @Suppress("DEPRECATION")
            startActivityAndCollapse(intent)
        }
    }
}
