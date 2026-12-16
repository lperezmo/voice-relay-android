package com.lperezmo.voicerelay

import org.junit.Assert.assertEquals
import org.junit.Test

class HomeLogicTest {

    private val allGranted = SetupState(
        microphone = true, accessibility = true, overlay = true, dndAccess = true,
        canNotify = true, exactAlarms = true,
        wakeWordOn = false, timerPillOn = false, timerVoiceOn = false, volumePillOn = false,
    )

    // --- Hero ---

    @Test fun `ready with everything set`() {
        val h = HomeLogic.hero(mic = true, accessibility = true, openAiKey = true, claudeCleanupOn = true, anthropicKey = true)
        assertEquals(HomeLogic.Hero("Ready", "Double-tap the floating button to dictate.", true), h)
    }

    @Test fun `ready but Claude cleanup has no key`() {
        val h = HomeLogic.hero(mic = true, accessibility = true, openAiKey = true, claudeCleanupOn = true, anthropicKey = false)
        assertEquals("Ready", h.word)
        assertEquals(
            "Set your Anthropic API key below for Claude cleanup; until then the raw transcript is inserted.",
            h.line,
        )
        assertEquals(true, h.ok)
    }

    @Test fun `no Anthropic key is fine while cleanup does not use Claude`() {
        val h = HomeLogic.hero(mic = true, accessibility = true, openAiKey = true, claudeCleanupOn = false, anthropicKey = false)
        assertEquals("Double-tap the floating button to dictate.", h.line)
    }

    @Test fun `no OpenAI key comes before the permissions`() {
        val h = HomeLogic.hero(mic = false, accessibility = false, openAiKey = false, claudeCleanupOn = false, anthropicKey = false)
        assertEquals(HomeLogic.Hero("Setup required", "Set your OpenAI API key to start.", false), h)
    }

    @Test fun `a missing permission sends the user to Setup`() {
        for ((mic, acc) in listOf(false to true, true to false, false to false)) {
            val h = HomeLogic.hero(mic, acc, openAiKey = true, claudeCleanupOn = true, anthropicKey = false)
            assertEquals(HomeLogic.Hero("Setup required", "Fix what Setup lists below.", false), h)
        }
    }

    @Test fun `hero note`() {
        assertEquals(
            "Buttons shown · listening for hey claude",
            HomeLogic.heroNote(serviceOn = true, hidden = false, wakeOn = true, wakeRunning = true, phrase = "hey claude"),
        )
        assertEquals(
            "Buttons hidden · wake word not listening",
            HomeLogic.heroNote(serviceOn = true, hidden = true, wakeOn = true, wakeRunning = false, phrase = "hey claude"),
        )
        assertEquals(
            "Buttons off · wake word off",
            HomeLogic.heroNote(serviceOn = false, hidden = false, wakeOn = false, wakeRunning = true, phrase = "hey claude"),
        )
    }

    @Test fun `buttons action`() {
        assertEquals("Hide buttons", HomeLogic.buttonsAction(serviceOn = true, hidden = false))
        assertEquals("Show buttons", HomeLogic.buttonsAction(serviceOn = true, hidden = true))
        assertEquals("Show buttons", HomeLogic.buttonsAction(serviceOn = false, hidden = false))
    }

    // --- Setup ---

    @Test fun `split puts the lines to fix first and keeps the order`() {
        val s = allGranted.copy(accessibility = false, dndAccess = false, volumePillOn = true, overlay = false)
        val order = HomeLogic.split(SetupChecks.home(s)).map { it.check }
        assertEquals(
            listOf(Check.ACCESSIBILITY, Check.DND, Check.MICROPHONE, Check.OVERLAY, Check.NOTIFICATIONS, Check.ALARMS, Check.WRITE_SETTINGS),
            order,
        )
    }

    @Test fun `setup summary`() {
        assertEquals("All set", HomeLogic.setupSummary(0))
        assertEquals("1 to fix", HomeLogic.setupSummary(1))
        assertEquals("3 to fix", HomeLogic.setupSummary(3))
    }

    @Test fun `others title`() {
        assertEquals("All 6 are fine", HomeLogic.othersTitle(6, 0))
        assertEquals("1 other is fine", HomeLogic.othersTitle(1, 5))
        assertEquals("5 others are fine", HomeLogic.othersTitle(5, 1))
    }

    @Test fun `others subtitle names the checks with a capital first`() {
        val s = allGranted.copy(dndAccess = false, volumePillOn = true)
        val fine = HomeLogic.split(SetupChecks.home(s)).filter { it.status != CheckStatus.FIX }
        assertEquals("Microphone · accessibility · over other apps · notifications · alarms · system settings", HomeLogic.othersSubtitle(fine))
    }

    // --- Keys (made-up keys only) ---

    @Test fun `masks the OpenAI key`() {
        assertEquals("sk-...wxyz", HomeLogic.maskOpenAi("sk-test-made-up-wxyz"))
        assertEquals("Set", HomeLogic.maskOpenAi("sk-12345"))
        assertEquals("Not set", HomeLogic.maskOpenAi(""))
        assertEquals("Not set", HomeLogic.maskOpenAi("  "))
    }

    @Test fun `masks the Anthropic key`() {
        assertEquals("sk-ant-...wxyz", HomeLogic.maskAnthropic("sk-ant-made-up-key-wxyz"))
        assertEquals("Set", HomeLogic.maskAnthropic("sk-ant-12345"))
        assertEquals("Not set", HomeLogic.maskAnthropic(""))
    }

    @Test fun `keys summary`() {
        assertEquals("Both set" to Tone.OK, HomeLogic.keysSummary(openAi = true, anthropic = true, anthropicNeeded = true))
        assertEquals("OpenAI key missing" to Tone.ATTENTION, HomeLogic.keysSummary(openAi = false, anthropic = true, anthropicNeeded = false))
        assertEquals("OpenAI key missing" to Tone.ATTENTION, HomeLogic.keysSummary(openAi = false, anthropic = false, anthropicNeeded = true))
        assertEquals("Anthropic not set" to Tone.ATTENTION, HomeLogic.keysSummary(openAi = true, anthropic = false, anthropicNeeded = true))
        assertEquals("Anthropic not set" to Tone.NEUTRAL, HomeLogic.keysSummary(openAi = true, anthropic = false, anthropicNeeded = false))
    }
}
