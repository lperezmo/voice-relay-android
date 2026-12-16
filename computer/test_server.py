import shutil
import socket
import ssl
import subprocess
import tempfile
import threading
import time
import unittest
from pathlib import Path

import voice_relay_receiver as r


class ServerTest(unittest.TestCase):
    """A real TLS server on localhost, with a throwaway certificate and no desktop."""

    @classmethod
    def setUpClass(cls):
        if shutil.which("openssl") is None:
            raise unittest.SkipTest("openssl is needed to make a test certificate")
        cls.dir = tempfile.TemporaryDirectory()
        cert, key = Path(cls.dir.name) / "cert.pem", Path(cls.dir.name) / "key.pem"
        subprocess.run(
            ["openssl", "req", "-x509", "-newkey", "ec", "-pkeyopt", "ec_paramgen_curve:prime256v1", "-nodes",
             "-keyout", str(key), "-out", str(cert), "-days", "1", "-subj", "/CN=voice-relay-test"],
            check=True, capture_output=True)
        cls.context = ssl.SSLContext(ssl.PROTOCOL_TLS_SERVER)
        cls.context.load_cert_chain(str(cert), str(key))

    @classmethod
    def tearDownClass(cls):
        cls.dir.cleanup()

    def start(self, max_connections=8, handshake_seconds=0.5, idle_seconds=0.5, typist=None, max_per_address=8):
        handler = r.make_handler({"token": "test-token"}, typist=typist)
        handler.timeout = idle_seconds
        server = r.Server(("127.0.0.1", 0), handler, self.context, max_connections, handshake_seconds,
                          max_per_address)
        thread = threading.Thread(target=server.serve_forever, kwargs={"poll_interval": 0.05}, daemon=True)
        thread.start()
        self.addCleanup(thread.join, 5)
        self.addCleanup(server.server_close)
        self.addCleanup(server.shutdown)
        self.port = server.server_address[1]
        return server

    def raw(self):
        sock = socket.create_connection(("127.0.0.1", self.port), timeout=5)
        self.addCleanup(sock.close)
        return sock

    def tls(self):
        client = ssl.SSLContext(ssl.PROTOCOL_TLS_CLIENT)
        client.check_hostname = False
        client.verify_mode = ssl.CERT_NONE
        sock = client.wrap_socket(self.raw())
        self.addCleanup(sock.close)
        return sock

    def ping(self, sock):
        sock.sendall(b"GET /ping HTTP/1.1\r\nHost: x\r\nAuthorization: Bearer test-token\r\n\r\n")
        return self.answer(sock)

    def answer(self, sock):
        data = b""
        while b"}" not in data:
            chunk = sock.recv(4096)
            if not chunk:
                break
            data += chunk
        return data

    def test_ping_answers(self):
        self.start()
        self.assertIn(b'"ok": true', self.ping(self.tls()))

    def test_silent_connection_does_not_block_others(self):
        self.start(handshake_seconds=30)
        self.raw()  # connects and never starts the handshake
        started = time.monotonic()
        self.assertIn(b'"ok": true', self.ping(self.tls()))
        self.assertLess(time.monotonic() - started, 3)

    def test_silent_connection_is_dropped_after_the_handshake_deadline(self):
        self.start(handshake_seconds=0.3)
        sock = self.raw()
        self.assertEqual(sock.recv(1), b"")  # closed by the receiver, not by this test's 5 s timeout

    def test_idle_keep_alive_connection_is_closed(self):
        self.start(idle_seconds=0.5)
        sock = self.tls()
        self.assertIn(b'"ok": true', self.ping(sock))
        time.sleep(0.2)
        self.assertIn(b'"ok": true', self.ping(sock))  # still open within the idle time
        sock.settimeout(5)
        started = time.monotonic()
        self.assertEqual(sock.recv(1), b"")
        self.assertGreater(time.monotonic() - started, 0.3)

    def test_typing_longer_than_the_idle_time_is_answered(self):
        class SlowTypist:
            def type(self, text, enter=False):
                time.sleep(1.2)

        self.start(idle_seconds=0.3, typist=SlowTypist())
        sock = self.tls()
        body = b'{"text": "hello"}'
        sock.sendall(b"POST /type HTTP/1.1\r\nHost: x\r\nAuthorization: Bearer test-token\r\n"
                     b"Content-Type: application/json\r\nContent-Length: %d\r\n\r\n%s" % (len(body), body))
        self.assertIn(b'"typed"', self.answer(sock))

    def test_too_many_connections_are_turned_away_and_slots_come_back(self):
        server = self.start(max_connections=2, handshake_seconds=0.5)
        held = [self.raw(), self.raw()]
        time.sleep(0.2)  # both are being served
        extra = self.raw()
        self.assertEqual(extra.recv(1), b"")
        for sock in held:
            self.assertEqual(sock.recv(1), b"")  # dropped at the handshake deadline
        time.sleep(0.2)
        self.assertIn(b'"ok": true', self.ping(self.tls()))
        time.sleep(0.8)  # that connection is closed after its idle time
        # Every slot came back: the count is full again, and no address is left holding one.
        self.assertEqual(server.per_address, {})
        self.assertTrue(server.slots.acquire(blocking=False))
        self.assertTrue(server.slots.acquire(blocking=False))
        self.assertFalse(server.slots.acquire(blocking=False))

    def test_one_address_cannot_take_every_slot(self):
        server = self.start(max_connections=8, max_per_address=2, handshake_seconds=2)
        held = [self.raw(), self.raw()]
        time.sleep(0.2)
        self.assertEqual(self.raw().recv(1), b"")  # a third from the same address is turned away
        self.assertEqual(server.per_address, {"127.0.0.1": 2})
        for sock in held:
            sock.close()

    def test_a_wrong_token_closes_the_connection(self):
        self.start()
        sock = self.tls()
        sock.sendall(b"GET /ping HTTP/1.1\r\nHost: x\r\nAuthorization: Bearer wrong\r\n\r\n")
        self.assertIn(b"401", self.answer(sock))
        sock.settimeout(5)
        self.assertEqual(sock.recv(1), b"")


if __name__ == "__main__":
    unittest.main()
