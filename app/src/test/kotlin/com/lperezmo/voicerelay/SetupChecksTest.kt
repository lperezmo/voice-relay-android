package com.lperezmo.voicerelay

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test

class SetupChecksTest {

    private val allGranted = SetupState(
        microphone = true, accessibility = true, overlay = true, dndAccess = true,
        canNotify = true, exactAlarms = true,
        wakeWordOn = false, timerPillOn = false, timerVoiceOn = false, volumePillOn = false,
    )
    private val noneGranted = allGranted.copy(
        microphone = false, accessibility = false, overlay = false, dndAccess = false,
        canNotify = false, exactAlarms = false,
    )

    private fun status(check: Check, s: SetupState) = SetupChecks.line(check, s).status

    @Test fun `everything granted is OK with no button`() {
        for (check in Check.entries) {
            val line = SetupChecks.line(check, allGranted)
            assertEquals(check.name, CheckStatus.OK, line.status)
            assertNull(check.name, line.action)
        }
    }

    @Test fun `the microphone and the accessibility service are always needed`() {
        assertEquals(CheckStatus.FIX, status(Check.MICROPHONE, noneGranted))
        assertEquals(CheckStatus.FIX, status(Check.ACCESSIBILITY, noneGranted))
        assertEquals("Needed to dictate.", SetupChecks.line(Check.MICROPHONE, noneGranted).detail)
        assertEquals("Allow", SetupChecks.line(Check.MICROPHONE, noneGranted).action)
        assertEquals("Turn on", SetupChecks.line(Check.ACCESSIBILITY, noneGranted).action)
    }

    @Test fun `a missing permission nothing needs is idle, with its button`() {
        for (check in listOf(Check.OVERLAY, Check.DND, Check.NOTIFICATIONS, Check.ALARMS, Check.RING_ON_TIME, Check.DND_ON_TIME)) {
            val line = SetupChecks.line(check, noneGranted)
            assertEquals(check.name, CheckStatus.IDLE, line.status)
            assertEquals(check.name, "Allow", line.action)
        }
        assertEquals("Not needed while the wake word is off.", SetupChecks.line(Check.OVERLAY, noneGranted).detail)
        assertEquals("Not needed while the volume pill is off.", SetupChecks.line(Check.DND, noneGranted).detail)
        assertEquals("Not needed while timers are off.", SetupChecks.line(Check.NOTIFICATIONS, noneGranted).detail)
        assertEquals(
            "Not needed while timers and the volume pill are off.",
            SetupChecks.line(Check.ALARMS, noneGranted).detail,
        )
    }

    @Test fun `the overlay is needed by the wake word`() {
        val s = noneGranted.copy(wakeWordOn = true)
        val line = SetupChecks.line(Check.OVERLAY, s)
        assertEquals(CheckStatus.FIX, line.status)
        assertEquals("Needed to open Claude from other apps and the lock screen.", line.detail)
        assertEquals(CheckStatus.OK, status(Check.OVERLAY, s.copy(overlay = true)))
        assertEquals(
            "Allowed: the wake word can open Claude from anywhere",
            SetupChecks.line(Check.OVERLAY, s.copy(overlay = true)).detail,
        )
    }

    @Test fun `modify system settings is needed by the brightness pill and by the volume pill's DND`() {
        assertEquals(CheckStatus.IDLE, status(Check.WRITE_SETTINGS, noneGranted.copy(writeSettings = false)))
        for (s in listOf(noneGranted.copy(brightnessPillOn = true), noneGranted.copy(volumePillOn = true))) {
            val line = SetupChecks.line(Check.WRITE_SETTINGS, s.copy(writeSettings = false))
            assertEquals(CheckStatus.FIX, line.status)
            assertEquals("Allow", line.action)
            assertEquals(CheckStatus.OK, status(Check.WRITE_SETTINGS, s.copy(writeSettings = true)))
        }
    }

    @Test fun `do not disturb is needed by the volume pill`() {
        val s = noneGranted.copy(volumePillOn = true)
        assertEquals(CheckStatus.FIX, status(Check.DND, s))
        assertEquals("Needed for the volume presets.", SetupChecks.line(Check.DND, s).detail)
        assertEquals(CheckStatus.FIX, status(Check.DND_ON_TIME, s))
        assertEquals("Off: DND may end up to 10 minutes late.", SetupChecks.line(Check.DND_ON_TIME, s).detail)
        // the volume pill does not need notifications
        assertEquals(CheckStatus.IDLE, status(Check.NOTIFICATIONS, s))
        assertEquals(CheckStatus.IDLE, status(Check.RING_ON_TIME, s))
    }

    @Test fun `notifications and ringing on time are needed by either kind of timer`() {
        for (s in listOf(noneGranted.copy(timerPillOn = true), noneGranted.copy(timerVoiceOn = true))) {
            assertEquals(CheckStatus.FIX, status(Check.NOTIFICATIONS, s))
            assertEquals(CheckStatus.FIX, status(Check.RING_ON_TIME, s))
            assertEquals(CheckStatus.FIX, status(Check.ALARMS, s))
            assertEquals(CheckStatus.IDLE, status(Check.DND_ON_TIME, s))
            assertEquals(CheckStatus.IDLE, status(Check.DND, s))
        }
        val line = SetupChecks.line(Check.NOTIFICATIONS, noneGranted.copy(timerPillOn = true))
        assertEquals(
            "Notifications are off or silenced for timers, so a finished one only rings for a minute.",
            line.detail,
        )
    }

    @Test fun `alarms on time is needed by timers or the volume pill`() {
        assertEquals(CheckStatus.IDLE, status(Check.ALARMS, noneGranted))
        assertEquals(CheckStatus.FIX, status(Check.ALARMS, noneGranted.copy(volumePillOn = true)))
        assertEquals(CheckStatus.FIX, status(Check.ALARMS, noneGranted.copy(timerPillOn = true)))
        val line = SetupChecks.line(Check.ALARMS, noneGranted.copy(timerVoiceOn = true))
        assertEquals("Alarms on time", line.title)
        assertEquals("Off: a timer may ring late and the DND hour may end up to 10 minutes late.", line.detail)
        assertEquals(
            "On: timers ring and the DND hour ends right on time",
            SetupChecks.line(Check.ALARMS, allGranted).detail,
        )
    }

    @Test fun `the alias checks share the exact alarm permission`() {
        val everythingOn = allGranted.copy(wakeWordOn = true, timerPillOn = true, timerVoiceOn = true, volumePillOn = true)
        for (exact in listOf(true, false)) {
            val s = everythingOn.copy(exactAlarms = exact)
            val alarms = status(Check.ALARMS, s)
            assertEquals(alarms, status(Check.RING_ON_TIME, s))
            assertEquals(alarms, status(Check.DND_ON_TIME, s))
        }
        assertEquals(Check.ALARMS.short, Check.RING_ON_TIME.short)
        assertEquals(Check.ALARMS.short, Check.DND_ON_TIME.short)
    }

    @Test fun `home lists the seven checks in order`() {
        assertEquals(
            listOf(Check.MICROPHONE, Check.ACCESSIBILITY, Check.OVERLAY, Check.DND, Check.NOTIFICATIONS, Check.ALARMS, Check.WRITE_SETTINGS),
            SetupChecks.home(allGranted).map { it.check },
        )
        assertEquals(
            listOf("microphone", "accessibility", "over other apps", "Do Not Disturb", "notifications", "alarms", "system settings"),
            SetupChecks.home(allGranted).map { it.check.short },
        )
    }

    @Test fun `titles match the rows they replace`() {
        val titles = SetupChecks.home(allGranted).map { it.title }
        assertEquals(
            listOf(
                "Microphone permission", "Accessibility service", "Display over other apps",
                "Do Not Disturb access", "Ring with a Stop button", "Alarms on time", "Modify system settings",
            ),
            titles,
        )
        assertEquals("Ring on time", SetupChecks.title(Check.RING_ON_TIME))
        assertEquals("End the DND hour on time", SetupChecks.title(Check.DND_ON_TIME))
    }

    @Test fun `only a check that is not OK has a button`() {
        for (s in listOf(allGranted, noneGranted, noneGranted.copy(wakeWordOn = true, volumePillOn = true))) {
            for (line in SetupChecks.home(s)) {
                if (line.status == CheckStatus.OK) assertNull(line.action) else assertNotNull(line.action)
            }
        }
    }
}
