package com.lperezmo.voicerelay

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class VoiceTextTest {

    @Test
    fun wakeTitleNamesThePhrase() {
        assertEquals("Wake word: hey claude", VoiceText.wakeTitle("hey claude"))
    }

    @Test
    fun wakeSubtitleHasThreeStates() {
        assertEquals(
            "Off. Say hey claude anywhere to open Claude's voice assistant. Listens on the phone only; no audio leaves it.",
            VoiceText.wakeSubtitle(on = false, running = true, phrase = "hey claude", accentVariants = true),
        )
        assertEquals(
            "On: listening everywhere. Cloud and clod for claude work too. A notification shows while it listens.",
            VoiceText.wakeSubtitle(on = true, running = true, phrase = "hey claude", accentVariants = true),
        )
        assertEquals(
            "On: listening everywhere. A notification shows while it listens.",
            VoiceText.wakeSubtitle(on = true, running = true, phrase = "ok computer", accentVariants = false),
        )
        assertEquals(
            "On, but not listening right now. Turn it off and on again to restart.",
            VoiceText.wakeSubtitle(on = true, running = false, phrase = "hey claude", accentVariants = true),
        )
    }

    @Test
    fun phraseSubtitleCountsTheWaysToSayIt() {
        val phones = listOf("HH", "EY1", "K", "L", "AO1", "D")
        assertEquals(
            "\"hey claude\": HH EY1 K L AO1 D. Tap to change.",
            VoiceText.phraseSubtitle(false, "hey claude", "hey claude", phones, 1, handTyped = false),
        )
        assertEquals(
            "\"hey claude\": HH EY1 K L AO1 D and 1 more way to say it. Tap to change.",
            VoiceText.phraseSubtitle(false, "hey claude", "hey claude", phones, 2, handTyped = false),
        )
        assertEquals(
            "\"hey claude\": HH EY1 K L AO1 D and 3 more ways to say it, phones typed by hand. Tap to change.",
            VoiceText.phraseSubtitle(false, "hey claude", "hey claude", phones, 4, handTyped = true),
        )
    }

    @Test
    fun phraseSubtitleExplainsAFallBackAndDropsTheHandTypedNote() {
        assertEquals(
            "\"hey zork\" no longer fits the wake word model, so it listens for hey claude. " +
                "\"hey claude\": HH EY1. Tap to change.",
            VoiceText.phraseSubtitle(true, "hey zork", "hey claude", listOf("HH", "EY1"), 1, handTyped = true),
        )
    }

    @Test
    fun timerSubtitleFollowsTheOldPriority() {
        fun sub(on: Boolean, shadowed: Boolean = false, openAi: Boolean = true, anthropic: Boolean = true, running: Boolean = true) =
            VoiceText.timerSubtitle(on, shadowed, openAi, anthropic, running, "hey timer")

        assertEquals(
            "On, but hey timer sounds the same as the wake phrase, so it opens Claude. Pick a different timer phrase below.",
            sub(on = true, shadowed = true, openAi = false),
        )
        assertTrue(sub(on = false, shadowed = true).startsWith("Off. Say hey timer, wait for the tone"))
        assertTrue(sub(on = false, openAi = false).endsWith("The phone answers out loud."))
        assertEquals("On, but it needs both API keys.", sub(on = true, openAi = false))
        assertEquals("On, but it needs both API keys.", sub(on = true, anthropic = false, running = false))
        assertTrue(sub(on = true).startsWith("On. After the tone"))
        assertEquals("On, but not listening right now. Turn it off and on again to restart.", sub(on = true, running = false))
    }

    @Test
    fun timerTitleNamesThePhrase() {
        assertEquals("Timers by voice: hey timer", VoiceText.timerTitle("hey timer"))
    }

    @Test
    fun timerKeysAsksForOpenAiFirst() {
        assertEquals(
            Triple(Tone.ATTENTION, "Needs your OpenAI key, to write down what you say.", "Set"),
            VoiceText.timerKeys(openAiKey = false, anthropicKey = false, cap = 100),
        )
        assertEquals(
            Triple(Tone.ATTENTION, "Needs your Anthropic key, for Claude.", "Set"),
            VoiceText.timerKeys(openAiKey = true, anthropicKey = false, cap = 100),
        )
        val ok = VoiceText.timerKeys(openAiKey = true, anthropicKey = true, cap = 100)
        assertEquals(Tone.OK, ok.first)
        assertEquals("Both keys are set. At most 100 requests a day; the cost shows under Usage.", ok.second)
        assertNull(ok.third)
    }

    @Test
    fun missingKeyIsOpenAiFirst() {
        assertEquals(ApiKey.OPENAI, VoiceText.missingKey(openAiKey = false, anthropicKey = false))
        assertEquals(ApiKey.OPENAI, VoiceText.missingKey(openAiKey = false, anthropicKey = true))
        assertEquals(ApiKey.ANTHROPIC, VoiceText.missingKey(openAiKey = true, anthropicKey = false))
        assertNull(VoiceText.missingKey(openAiKey = true, anthropicKey = true))
    }

    @Test
    fun timerModelAndSensitivityTexts() {
        assertEquals(
            "Opus 5.6 (claude-opus-5-6). Claude works out how long the timer runs.",
            VoiceText.timerModel("Opus 5.6 (claude-opus-5-6)"),
        )
        assertEquals(
            "Level 5 of 7 (threshold ${"%.2f".format(0.2f)}). Higher catches more, and triggers by mistake more.",
            VoiceText.sensitivity(5, 7, 0.2f),
        )
    }

    @Test
    fun listeningShowsWhileEitherPhraseIsOn() {
        assertFalse(VoiceText.listeningShown(wakeOn = false, timerVoiceOn = false))
        assertTrue(VoiceText.listeningShown(wakeOn = true, timerVoiceOn = false))
        assertTrue(VoiceText.listeningShown(wakeOn = false, timerVoiceOn = true))
    }

    @Test
    fun whistlesSayWhatIsMissing() {
        fun text(on: Boolean = true, allowed: Boolean = true, listening: Boolean = true, running: Boolean = true) =
            VoiceText.whistlesSubtitle(on, allowed, listening, running)
        assertTrue(text(on = false, allowed = false).startsWith("Off."))
        assertTrue(text(allowed = false, listening = false).contains("does not accept whistles"))
        assertTrue(text(listening = false, running = false).contains("nothing is listening"))
        assertTrue(text(running = false).contains("not listening right now"))
        assertTrue(text().startsWith("On: rising"))
        assertTrue(text().contains("louder"))
    }

    @Test
    fun pointerOpensTheTimerPageOnlyWhenItHasSomethingToShow() {
        assertEquals("The timer pill and its ring options are on the Buttons tab.", VoiceText.POINTER)
        assertFalse(VoiceText.pointerOpensTimerPage(timerPillOn = false, timerVoiceOn = false))
        assertTrue(VoiceText.pointerOpensTimerPage(timerPillOn = true, timerVoiceOn = false))
        assertTrue(VoiceText.pointerOpensTimerPage(timerPillOn = false, timerVoiceOn = true))
    }
}
