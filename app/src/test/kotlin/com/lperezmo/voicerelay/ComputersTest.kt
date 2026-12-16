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

    @Test fun `the track offers the phone and only the computers that answer`() {
        val list = listOf(laptop, desktop)
        assertEquals(listOf(null), Computers.options(list, emptySet(), ""))
        assertEquals(listOf(null, laptop), Computers.options(list, setOf(laptop.fingerprint), ""))
        assertEquals(listOf(null, laptop, desktop), Computers.options(list, setOf(laptop.fingerprint, desktop.fingerprint), ""))
        assertFalse(Computers.pillShown(list, emptySet(), ""))
        assertTrue(Computers.pillShown(list, setOf(desktop.fingerprint), ""))
    }

    @Test fun `the computer in use stays on the track when it stops answering, so there is a way back`() {
        val list = listOf(laptop, desktop)
        assertEquals(listOf(null, laptop), Computers.options(list, emptySet(), laptop.fingerprint))
        assertTrue(Computers.pillShown(list, emptySet(), laptop.fingerprint))
    }

    @Test fun `the pill says Laptop or Desktop when the name does, else the name cut to fit`() {
        assertEquals("Phone", Computers.pillLabel(null))
        assertEquals("Laptop", Computers.pillLabel(laptop))
        assertEquals("Desktop", Computers.pillLabel(desktop))
        assertEquals("box", Computers.pillLabel(laptop.copy(name = "box")))
        assertEquals("a-very-l..", Computers.pillLabel(laptop.copy(name = "a-very-long-hostname")))
        assertEquals("Dictation types on this phone", Computers.nowTyping(null))
        assertEquals("Dictation types on DEV-LAPTOP", Computers.nowTyping(laptop))
    }

    @Test fun `the track's stops sit evenly about its middle`() {
        val two = TrackStops.target(2)
        assertEquals(71f, two.xDp(0), 0.01f)
        assertEquals(191f, two.xDp(1), 0.01f)
        val three = TrackStops.target(3)
        assertEquals(listOf(31f, 131f, 231f), (0..2).map { three.xDp(it) })
        val four = TrackStops.target(4)
        assertEquals(131f, (four.xDp(0) + four.xDp(3)) / 2f, 0.01f)
        assertTrue(four.xDp(0) >= 20f)
        assertEquals(0, two.at(100f))
        assertEquals(1, two.at(140f))
    }

    @Test fun `the track opens under the pill, or over it near the bottom of the screen`() {
        val layout = PillLayout(1f, 56, 44, 8)
        // Button on the right of a 400 x 800 screen; the pill's window spans 600..636.
        val under = layout.targetTrack(336, 600, 636, 262, 76, 400, 800)
        assertEquals(632, under.y)
        assertEquals(336 + 50 - 262, under.x)
        val over = layout.targetTrack(336, 740, 776, 262, 76, 400, 800)
        assertEquals(740 + 4 - 76, over.y)
        // Button on the left: the track starts at the button's edge.
        assertEquals(8 + 6, layout.targetTrack(8, 600, 636, 262, 76, 400, 800).x)
    }

    @Test fun `the paired address is tried before the name`() {
        assertEquals(listOf("https://192.168.1.242:18131/type", "https://dev-laptop.local:18131/type"), laptop.urls("/type"))
        assertEquals(listOf("https://[fe80::1]:18131/ping"), laptop.copy(host = "", ip = "fe80::1").urls("/ping"))
    }

    @Test fun `the body carries the text as JSON`() {
        assertEquals("{\"text\":\"say \\\"hi\\\"\"}", Computers.typeBody("say \"hi\""))
    }

    @Test fun `a long send gets longer to be typed, up to a cap`() {
        assertEquals(30_000L, Computers.typeTimeoutMs(0))
        assertEquals(230_000L, Computers.typeTimeoutMs(1000))
        assertTrue(Computers.typeTimeoutMs(1000) > Computers.typeTimeoutMs(10))
        assertEquals(Computers.TYPE_WAIT_MAX_MS, Computers.typeTimeoutMs(256 * 1024))
        assertEquals(30_000L, Computers.typeTimeoutMs(-5))
    }

    @Test fun `a send with no answer does not claim the computer was not reached`() {
        val text = Computers.unconfirmed("box")
        assertTrue(text.startsWith("box did not confirm"))
        assertFalse(text.contains("Could not reach"))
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
