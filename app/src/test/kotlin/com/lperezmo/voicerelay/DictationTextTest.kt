package com.lperezmo.voicerelay

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class DictationTextTest {

    @Test fun `live transcription names the live model when on`() {
        assertTrue(DictationText.live(true, "live-model-x").startsWith("On: streams while you talk with live-model-x"))
        assertTrue(DictationText.live(false, "live-model-x").startsWith("Off: uploads the recording"))
    }

    @Test fun `the model is the fallback while live is on`() {
        assertEquals("whisper-x (fallback and retries)", DictationText.model(true, "whisper-x"))
        assertEquals("whisper-x", DictationText.model(false, "whisper-x"))
    }

    @Test fun `no languages means auto-detect`() {
        assertEquals("Auto-detect", DictationText.languages(emptyList()))
        assertEquals("en, es", DictationText.languages(listOf("en", "es")))
    }

    @Test fun `vocabulary says how many terms steer transcription only when some are left out`() {
        assertEquals("Names and terms to spell exactly. Tap to add, or paste a list.", DictationText.vocabulary(emptyList(), 0))
        assertEquals("Ada, Linus", DictationText.vocabulary(listOf("Ada", "Linus"), 2))
        assertEquals("3 terms, the first 2 steer transcription: A, B, C", DictationText.vocabulary(listOf("A", "B", "C"), 2))
    }

    @Test fun `cleanup and service name who gets the text`() {
        assertTrue(DictationText.cleanup(true).endsWith("to Anthropic."))
        assertTrue(DictationText.cleanup(false).endsWith("to OpenAI."))
        assertTrue(DictationText.service(true).startsWith("Claude, by Anthropic"))
        assertTrue(DictationText.service(false).startsWith("OpenAI. Tap to use Claude"))
    }

    @Test fun `service summary flags Claude without a key`() {
        assertEquals("OpenAI · gpt-x" to false, DictationText.serviceSummary(false, "gpt-x", ""))
        assertEquals("Claude · Sonnet (s-1)" to false, DictationText.serviceSummary(true, "Sonnet (s-1)", "sk-ant-made-up"))
        val (text, attention) = DictationText.serviceSummary(true, "Sonnet (s-1)", " ")
        assertEquals("Claude · Sonnet (s-1) · needs your Anthropic key", text)
        assertTrue(attention)
        assertTrue(text.endsWith(DictationText.NEEDS_KEY))
    }

    @Test fun `presets round-trip through the segments`() {
        assertEquals(listOf("Simple", "Dev", "Custom"), DictationText.PRESETS)
        for (i in DictationText.PRESETS.indices) assertEquals(i, DictationText.presetIndex(DictationText.presetKey(i)))
        assertEquals(Prompts.SIMPLE_KEY, DictationText.presetKey(0))
        assertEquals(Prompts.DEV_KEY, DictationText.presetKey(1))
        assertEquals(Prompts.CUSTOM_KEY, DictationText.presetKey(2))
    }

    @Test fun `an unknown preset shows as Simple, the prompt it sends`() {
        assertEquals(0, DictationText.presetIndex("old"))
        assertEquals(Prompts.SIMPLE_KEY, DictationText.presetKey(7))
        assertEquals(DictationText.presetNote(Prompts.SIMPLE_KEY), DictationText.presetNote("old"))
    }

    @Test fun `each preset has its note`() {
        assertEquals("Simple cleanup: Grammar, punctuation, filler words", DictationText.presetNote(Prompts.SIMPLE_KEY))
        assertEquals("Dev cleanup: Also turns spoken commands into shell commands", DictationText.presetNote(Prompts.DEV_KEY))
        assertEquals("Your own prompt. Tap Edit custom prompt.", DictationText.presetNote(Prompts.CUSTOM_KEY))
        assertFalse(DictationText.presetNote(Prompts.CUSTOM_KEY).isBlank())
    }
}
