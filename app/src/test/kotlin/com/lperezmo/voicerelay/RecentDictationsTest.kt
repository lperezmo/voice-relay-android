package com.lperezmo.voicerelay

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class RecentDictationsTest {

    @Test fun `the newest dictation comes first`() {
        val list = RecentDictations.add(listOf(Dictation("old", 1)), Dictation("new", 2))
        assertEquals(listOf("new", "old"), list.map { it.text })
    }

    @Test fun `only the last twenty are kept`() {
        var list = emptyList<Dictation>()
        for (i in 1..25) list = RecentDictations.add(list, Dictation("d$i", i.toLong()))
        assertEquals(RecentDictations.MAX, list.size)
        assertEquals("d25", list.first().text)
        assertEquals("d6", list.last().text)
    }

    @Test fun `older dictations go when the list holds too many characters`() {
        val long = "x".repeat(RecentDictations.MAX_TOTAL_CHARS / 2)
        var list = listOf(Dictation("oldest", 1))
        list = RecentDictations.add(list, Dictation(long, 2))
        assertEquals(2, list.size)
        list = RecentDictations.add(list, Dictation(long, 3))
        assertEquals(listOf(3L, 2L), list.map { it.at })
    }

    @Test fun `the newest dictation is kept whole however long it is`() {
        val huge = "x".repeat(RecentDictations.MAX_TOTAL_CHARS + 1)
        val list = RecentDictations.add(listOf(Dictation("old", 1)), Dictation(huge, 2))
        assertEquals(listOf(huge), list.map { it.text })
    }

    @Test fun `a blank text is not kept`() {
        val list = listOf(Dictation("kept", 1))
        assertEquals(list, RecentDictations.add(list, Dictation("  \n", 2)))
    }

    @Test fun `the list survives being stored`() {
        val list = listOf(Dictation("line one\nline \"two\" ñ 🙂", 1700000000000), Dictation("b", 5, locked = true))
        assertEquals(list, RecentDictations.fromJson(RecentDictations.toJson(list)))
    }

    @Test fun `an unreadable or empty store is an empty list`() {
        assertTrue(RecentDictations.fromJson("").isEmpty())
        assertTrue(RecentDictations.fromJson("not json").isEmpty())
        assertTrue(RecentDictations.fromJson("""[{"at":3}]""").isEmpty())
    }

    @Test fun `a short text is its own preview, on one line`() {
        assertEquals("buy milk and eggs", RecentDictations.preview(" buy milk\nand   eggs "))
    }

    @Test fun `a long text is cut with an ellipsis`() {
        val preview = RecentDictations.preview("word ".repeat(40))
        assertTrue(preview.endsWith("…"))
        assertTrue(preview.length <= RecentDictations.PREVIEW_CHARS + 1)
        assertFalse(preview.dropLast(1).endsWith(" "))
    }

    @Test fun `a cut never splits an emoji`() {
        val preview = RecentDictations.preview("a".repeat(RecentDictations.PREVIEW_CHARS - 1) + "🙂 and more")
        assertFalse(preview.dropLast(1).last().isHighSurrogate())
    }

    @Test fun `the notes say what is kept`() {
        assertEquals("Off. Nothing you dictate is kept after it is inserted.", RecentDictations.switchNote(false))
        assertEquals("On. The last 20 dictations are kept on this phone, encrypted.", RecentDictations.switchNote(true))
        assertEquals("None yet", RecentDictations.listNote(0))
        assertEquals("1 dictation. Tap to copy it again.", RecentDictations.listNote(1))
        assertEquals("3 dictations. Tap to copy one again.", RecentDictations.listNote(3))
    }
}
