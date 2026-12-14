package com.lperezmo.voicerelay

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.security.MessageDigest

class ComputersTest {
    private val fp = "ab".repeat(32)
    private val token = "tok_en-0123456789abcdefghij"
    private val link = "voicerelay://computer?name=DEV-LAPTOP&host=dev-laptop.local&ip=192.168.1.242&port=18131&token=$token&fp=$fp"
    private val laptop = Computer("DEV-LAPTOP", "dev-laptop.local", "192.168.1.242", 18131, token, fp)
    private val desktop = laptop.copy(name = "desktop", fingerprint = "cd".repeat(32))

    @Test fun `a pairing link from the receiver is read`() {
        assertEquals(laptop, Computers.parseLink(link))
        assertEquals(laptop, Computers.parseLink("  $link\n"))
    }

    @Test fun `an encoded name is decoded and an upper-case fingerprint lowered`() {
        val c = Computers.parseLink(link.replace("DEV-LAPTOP", "My+big%20box").replace(fp, fp.uppercase()))!!
        assertEquals("My big box", c.name)
        assertEquals(fp, c.fingerprint)
    }

    @Test fun `anything that is not a complete pairing link is refused`() {
        assertNull(Computers.parseLink(null))
        assertNull(Computers.parseLink("hello"))
        assertNull(Computers.parseLink(link.replace("voicerelay", "https")))
        assertNull(Computers.parseLink(link.replace("//computer", "//phone")))
        assertNull(Computers.parseLink(link.replace("port=18131", "port=0")))
        assertNull(Computers.parseLink(link.replace(fp, "abcd")))
        assertNull(Computers.parseLink(link.replace(token, "short")))
        assertNull(Computers.parseLink(link.replace("192.168.1.242", "evil.example/path%3F")))
        assertNull(Computers.parseLink(link.replace("name=DEV-LAPTOP", "name=")))
    }

    @Test fun `the list survives being saved and read back`() {
        val list = listOf(laptop, desktop)
        assertEquals(list, Computers.fromJson(Computers.toJson(list)))
        assertEquals(emptyList<Computer>(), Computers.fromJson(""))
        assertEquals(emptyList<Computer>(), Computers.fromJson("{not json"))
    }

    @Test fun `pairing the same computer again replaces it`() {
        val renamed = laptop.copy(ip = "192.168.1.9")
        assertEquals(listOf(desktop, renamed), Computers.add(listOf(laptop, desktop), renamed))
        assertEquals(listOf(desktop), Computers.remove(listOf(laptop, desktop), fp))
    }

    @Test fun `the target is the chosen computer, or the phone when it is gone`() {
        assertEquals(desktop, Computers.target(listOf(laptop, desktop), desktop.fingerprint))
        assertNull(Computers.target(listOf(laptop), ""))
        assertNull(Computers.target(listOf(laptop), desktop.fingerprint))
    }

    @Test fun `the tile goes from the phone through each computer and back`() {
        val list = listOf(laptop, desktop)
        assertEquals(laptop.fingerprint, Computers.next(list, ""))
        assertEquals(desktop.fingerprint, Computers.next(list, laptop.fingerprint))
        assertEquals("", Computers.next(list, desktop.fingerprint))
        assertEquals(laptop.fingerprint, Computers.next(list, "gone"))
        assertEquals("", Computers.next(emptyList(), ""))
    }

    @Test fun `a tap on the pill goes to the last computer and back to the phone`() {
        val list = listOf(laptop, desktop)
        assertEquals(desktop.fingerprint, Computers.flip(list, "", desktop.fingerprint))
        assertEquals("", Computers.flip(list, desktop.fingerprint, desktop.fingerprint))
        assertEquals(laptop.fingerprint, Computers.flip(list, "", ""))
        assertEquals(laptop.fingerprint, Computers.flip(list, "", "gone"))
        assertEquals("", Computers.flip(emptyList(), "", fp))
    }

    @Test fun `holding the pill goes through the computers and skips the phone`() {
        val list = listOf(laptop, desktop)
        assertEquals(laptop.fingerprint, Computers.nextComputer(list, ""))
        assertEquals(desktop.fingerprint, Computers.nextComputer(list, laptop.fingerprint))
        assertEquals(laptop.fingerprint, Computers.nextComputer(list, desktop.fingerprint))
        assertEquals(laptop.fingerprint, Computers.nextComputer(listOf(laptop), laptop.fingerprint))
        assertEquals("", Computers.nextComputer(emptyList(), ""))
    }

    @Test fun `the pill names the target, cut to fit`() {
        assertEquals("Phone", Computers.pillLabel(null))
        assertEquals("DEV-LAPTOP", Computers.pillLabel(laptop))
        assertEquals("a-very-long\u2026", Computers.pillLabel(laptop.copy(name = "a-very-long-hostname")))
        assertEquals("Dictation types on this phone", Computers.nowTyping(null))
        assertEquals("Dictation types on DEV-LAPTOP", Computers.nowTyping(laptop))
    }

    @Test fun `the paired address is tried before the name`() {
        assertEquals(listOf("https://192.168.1.242:18131/type", "https://dev-laptop.local:18131/type"), laptop.urls("/type"))
        assertEquals(listOf("https://[fe80::1]:18131/ping"), laptop.copy(host = "", ip = "fe80::1").urls("/ping"))
    }

    @Test fun `the body carries the text as JSON`() {
        assertEquals("{\"text\":\"say \\\"hi\\\"\"}", Computers.typeBody("say \"hi\""))
    }

    @Test fun `only the paired certificate matches`() {
        val der = byteArrayOf(1, 2, 3)
        val print = MessageDigest.getInstance("SHA-256").digest(der).joinToString("") { "%02x".format(it) }
        assertTrue(Computers.matches(print, der))
        assertTrue(Computers.matches(print.uppercase(), der))
        assertFalse(Computers.matches(print, byteArrayOf(1, 2, 4)))
    }

    @Test fun `failures say what to do`() {
        assertEquals("box is locked. Unlock it to type there", Computers.failure(423, "box"))
        assertEquals("box no longer accepts this phone. Pair it again", Computers.failure(401, "box"))
        assertEquals("box answered with an error (500)", Computers.failure(500, "box"))
    }

    @Test fun `the row names where dictation goes`() {
        assertTrue(Computers.typeOnRow(emptyList(), "").startsWith("This phone. Add a computer"))
        assertEquals("This phone", Computers.typeOnRow(listOf(laptop), ""))
        assertTrue(Computers.typeOnRow(listOf(laptop), fp).startsWith("DEV-LAPTOP:"))
    }
}
