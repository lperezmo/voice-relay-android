package com.lperezmo.voicerelay

import okhttp3.tls.HandshakeCertificates
import okhttp3.tls.HeldCertificate
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.io.BufferedReader
import java.net.InetAddress
import java.net.Socket
import java.security.MessageDigest
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicInteger
import javax.net.ssl.SSLServerSocket
import kotlin.concurrent.thread

/** [ComputerClient] against a small stand-in for the receiver, with its real limit on connections from one phone. */
class ComputerClientTest {
    private val receiver = Receiver()

    @After fun tearDown() = receiver.close()

    @Test fun `many quick sends in a row all reach the computer`() {
        for (i in 1..12) assertNull("send $i", ComputerClient(receiver.computer).type("text $i"))
        assertEquals((1..12).map { """{"text":"text $it"}""" }, receiver.typed)
    }

    @Test fun `many quick checks in a row all reach the computer`() {
        for (i in 1..12) assertNull("check $i", ComputerClient(receiver.computer).ping())
    }

    @Test fun `a refused send lets go of its connection too`() {
        receiver.typeStatus = 423
        for (i in 1..12) assertEquals("send $i", "Box is locked. Unlock it to type there", ComputerClient(receiver.computer).type("hi"))
    }

    @Test fun `the same client can be used again after it let go of its connection`() {
        val client = ComputerClient(receiver.computer)
        for (i in 1..6) assertNull("send $i", client.type("text $i"))
        assertEquals(6, receiver.typed.size)
    }

    @Test fun `text that went out without an answer is unconfirmed, and never sent again`() {
        receiver.dropAfterText = true
        assertEquals(Computers.unconfirmed("Box"), ComputerClient(receiver.computer).type("hi"))
        assertEquals(listOf("""{"text":"hi"}"""), receiver.typed)
    }

    @Test fun `a computer with another certificate gets nothing`() {
        val other = receiver.computer.copy(fingerprint = "00".repeat(32))
        assertEquals(Computers.unreachable("Box"), ComputerClient(other).type("hi"))
        assertEquals(emptyList<String>(), receiver.typed)
    }

    /**
     * Like computer/voice_relay_receiver.py: keeps a connection open until the phone closes it or
     * it is quiet for 15 seconds, and drops a caller's fifth connection.
     */
    private class Receiver {
        private val cert = HeldCertificate.Builder().commonName("box").build()
        private val server = HandshakeCertificates.Builder().heldCertificate(cert).build()
            .sslContext().serverSocketFactory.createServerSocket(0, 50, InetAddress.getByName("127.0.0.1")) as SSLServerSocket
        private val open = AtomicInteger()
        private val sockets = CopyOnWriteArrayList<Socket>()
        val typed = CopyOnWriteArrayList<String>()
        @Volatile var typeStatus = 200
        @Volatile var dropAfterText = false

        val computer = Computer(
            "Box", "", "127.0.0.1", server.localPort, "test-token-test-token",
            MessageDigest.getInstance("SHA-256").digest(cert.certificate.encoded).joinToString("") { "%02x".format(it) },
        )

        init {
            thread(isDaemon = true) {
                while (true) {
                    val socket = try { server.accept() } catch (_: Exception) { break }
                    if (open.get() >= MAX_PER_ADDRESS) {
                        socket.close()
                        continue
                    }
                    open.incrementAndGet()
                    sockets += socket
                    thread(isDaemon = true) {
                        try { socket.use(::serve) } catch (_: Exception) {} finally { open.decrementAndGet() }
                    }
                }
            }
        }

        private fun serve(socket: Socket) {
            socket.soTimeout = IDLE_MS
            val reader = socket.getInputStream().bufferedReader()
            while (true) {
                val request = reader.readLine() ?: return
                val length = bodyLength(reader)
                val body = CharArray(length)
                var at = 0
                while (at < length) {
                    val n = reader.read(body, at, length - at)
                    if (n < 0) return
                    at += n
                }
                val typing = request.startsWith("POST")
                if (typing && typeStatus == 200) typed += String(body)
                if (typing && dropAfterText) return
                val status = if (typing) typeStatus else 200
                socket.getOutputStream().apply { write("HTTP/1.1 $status X\r\nContent-Length: 2\r\n\r\n{}".toByteArray()); flush() }
            }
        }

        private fun bodyLength(reader: BufferedReader): Int {
            var length = 0
            while (true) {
                val line = reader.readLine() ?: return length
                if (line.isEmpty()) return length
                if (line.startsWith("Content-Length:", ignoreCase = true)) length = line.substringAfter(':').trim().toInt()
            }
        }

        fun close() {
            server.close()
            sockets.forEach { it.close() }
        }

        private companion object {
            const val MAX_PER_ADDRESS = 4
            const val IDLE_MS = 15_000
        }
    }
}
