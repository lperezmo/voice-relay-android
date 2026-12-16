#!/usr/bin/env python3
"""Voice Relay receiver: types text sent from the phone wherever the cursor is.

Runs on a Linux computer with GNOME (Wayland or X11). The phone sends dictated
text over HTTPS on the local network; this types it into the focused window
through GNOME's own remote desktop interface, so it needs no root and no extra
packages (Python 3 with PyGObject, which GNOME ships).

    voice_relay_receiver.py setup     create the key, the certificate and the pairing link
    voice_relay_receiver.py pair      show the pairing link again
    voice_relay_receiver.py serve     run the receiver (the systemd unit does this)
    voice_relay_receiver.py type TEXT type TEXT locally after a short delay, to try it

Security: only a caller with the pairing token is served, the token travels
inside TLS, and the phone pins this computer's certificate. New key presses
require a confirmed unlocked screen. Text is never written to disk or to the log.
"""
import argparse
import hashlib
import hmac
import json
import os
import secrets
import socket
import ssl
import subprocess
import sys
import threading
import time
import urllib.parse
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer
from pathlib import Path

DEFAULT_PORT = 18131
MAX_BODY = 256 * 1024
# A caller gets this long to finish the TLS handshake, and an open connection this long to send
# its next request, so a silent one is dropped instead of holding a thread for good.
HANDSHAKE_SECONDS = 10
IDLE_SECONDS = 15
# Connections served at once, in all and from one address; more are closed at once until one ends.
MAX_CONNECTIONS = 16
MAX_PER_ADDRESS = 4
CONFIG_DIR = Path(os.environ.get("XDG_CONFIG_HOME") or Path.home() / ".config") / "voice-relay-receiver"
CERT, KEY, CONFIG = CONFIG_DIR / "cert.pem", CONFIG_DIR / "key.pem", CONFIG_DIR / "config.json"

# Characters dictation cleanup likes that a plain keyboard layout does not have.
PLAIN = {
    "‘": "'", "’": "'", "‚": "'", "“": '"', "”": '"', "„": '"',
    "–": "-", "—": " - ", "…": "...", " ": " ", " ": " ", " ": " ",
    "​": "", "﻿": "", "\t": " ",
}

KEY_RETURN, KEY_SPACE = 0xFF0D, 0x20
KEY_CTRL, KEY_SHIFT = 0xFFE3, 0xFFE1


# ---------- text: pure functions, unit tested ----------

def prepare(text, newlines="space", trailing_space=True):
    """The text as it will be typed. Newlines become spaces unless newlines == "enter"."""
    text = text.replace("\r\n", "\n").replace("\r", "\n")
    text = "".join(PLAIN.get(ch, ch) for ch in text)
    text = "".join(ch for ch in text if ch == "\n" or ch >= " ")
    text = text.strip()
    if newlines != "enter":
        text = " ".join(part.strip() for part in text.split("\n") if part.strip())
    if text and trailing_space:
        text += " "
    return text


def keysym(ch):
    """The X keysym for one character."""
    if ch == "\n":
        return KEY_RETURN
    code = ord(ch)
    return code if code < 0x100 else 0x01000000 + code


def strokes(text, in_layout=lambda ch: " " <= ch <= "~"):
    """Key presses for [text]: ("key", keysym) or ("unicode", hex digits) for what the layout lacks."""
    out = []
    for ch in text:
        if ch == "\n" or in_layout(ch):
            out.append(("key", keysym(ch)))
        else:
            out.append(("unicode", format(ord(ch), "x")))
    return out


def pairing_link(name, host, ip, port, token, fingerprint):
    query = urllib.parse.urlencode({"name": name, "host": host, "ip": ip, "port": port, "token": token, "fp": fingerprint})
    return "voicerelay://computer?" + query


# ---------- typing through GNOME ----------

class Locked(Exception):
    """The screen is locked, or its unlocked state cannot be confirmed."""


class LockUnknown(Locked):
    """The lock state could not be read (no answer or an odd reply): refused like a lock."""


class Typist:
    """Types through org.gnome.Mutter.RemoteDesktop. One request at a time."""

    BUS, ROOT = "org.gnome.Mutter.RemoteDesktop", "/org/gnome/Mutter/RemoteDesktop"
    SESSION = "org.gnome.Mutter.RemoteDesktop.Session"

    def __init__(self):
        self.lock = threading.Lock()
        self._layout = None

    def _bus(self):
        from gi.repository import Gio
        return Gio.bus_get_sync(Gio.BusType.SESSION)

    def _call(self, bus, name, path, iface, method, args=None):
        from gi.repository import Gio
        return bus.call_sync(name, path, iface, method, args, None, Gio.DBusCallFlags.NONE, 5000, None)

    def lock_state(self, bus):
        """Returns unlocked only for a single, explicit False reply, locked for True, else unknown."""
        try:
            reply = self._call(bus, "org.gnome.ScreenSaver", "/org/gnome/ScreenSaver", "org.gnome.ScreenSaver", "GetActive")
            active, = reply.unpack()
        except Exception:
            return "unknown"
        if active is False:
            return "unlocked"
        return "locked" if active is True else "unknown"

    def locked(self, bus):
        """Fail closed: only a confirmed unlocked screen permits typing."""
        return self.lock_state(bus) != "unlocked"

    def check_unlocked(self, bus, retry=False):
        """Raises Locked or LockUnknown unless the screen is confirmed unlocked."""
        state = self.lock_state(bus)
        if state == "unknown" and retry:
            # One slow or dropped reply should not cut a dictation short; still fail closed.
            time.sleep(0.05)
            state = self.lock_state(bus)
        if state == "locked":
            raise Locked()
        if state != "unlocked":
            raise LockUnknown()

    def in_layout(self, ch):
        """Whether the current keyboard layout can type [ch] directly."""
        if " " <= ch <= "~":
            return True
        if self._layout is None:
            try:
                import gi
                gi.require_version("Gdk", "4.0")
                from gi.repository import Gdk
                self._layout = Gdk.Display.get_default() or False
            except Exception:
                self._layout = False
        if not self._layout:
            return False
        try:
            found, keys = self._layout.map_keyval(keysym(ch))
            return bool(found and keys)
        except Exception:
            return False

    def type(self, text, enter=False):
        from gi.repository import GLib
        with self.lock:
            bus = self._bus()
            self.check_unlocked(bus)
            session = self._call(bus, self.BUS, self.ROOT, self.BUS, "CreateSession").unpack()[0]
            pressed = []

            def key(sym, down):
                if down:
                    # Recheck every press, including Unicode entry and the optional Enter.
                    # Key releases must still work after a lock or a failed lock check.
                    self.check_unlocked(bus, retry=True)
                    # A failed D-Bus reply may still mean the press was delivered.
                    pressed.append(sym)
                self._call(bus, self.BUS, session, self.SESSION, "NotifyKeyboardKeysym", GLib.Variant("(ub)", (sym, down)))
                if not down:
                    pressed.remove(sym)

            def tap(sym):
                key(sym, True)
                key(sym, False)

            try:
                self._call(bus, self.BUS, session, self.SESSION, "Start")
                count = 0
                for kind, value in strokes(text, self.in_layout):
                    if kind == "key":
                        tap(value)
                    else:
                        # Ctrl+Shift+U, the hex code, space: GTK's and IBus's Unicode entry.
                        key(KEY_CTRL, True); key(KEY_SHIFT, True); tap(ord("u")); key(KEY_SHIFT, False); key(KEY_CTRL, False)
                        for digit in value:
                            tap(ord(digit))
                        tap(KEY_SPACE)
                        time.sleep(0.03)
                    count += 1
                    if count % 40 == 0:
                        time.sleep(0.005)  # let slow apps keep up with long text
                if enter:
                    tap(KEY_RETURN)
            finally:
                # An interrupted Unicode chord must not leave Ctrl or Shift held.
                # Never send new presses (even Escape) into a locked/unknown desktop.
                for sym in reversed(pressed[:]):
                    try:
                        key(sym, False)
                    except Exception:
                        pass
                try:
                    time.sleep(0.05)
                    self._call(bus, self.BUS, session, self.SESSION, "Stop")
                except Exception:
                    pass


# ---------- config ----------

def load_config():
    return json.loads(CONFIG.read_text())


def fingerprint():
    der = ssl.PEM_cert_to_DER_cert(CERT.read_text())
    return hashlib.sha256(der).hexdigest()


def lan_ip():
    s = socket.socket(socket.AF_INET, socket.SOCK_DGRAM)
    try:
        s.connect(("192.0.2.1", 9))  # no packet is sent; this only picks the outgoing interface
        return s.getsockname()[0]
    except OSError:
        return "127.0.0.1"
    finally:
        s.close()


def setup(port):
    CONFIG_DIR.mkdir(parents=True, exist_ok=True)
    os.chmod(CONFIG_DIR, 0o700)
    name = socket.gethostname()
    if not (CERT.exists() and KEY.exists()):
        subprocess.run(
            ["openssl", "req", "-x509", "-newkey", "ec", "-pkeyopt", "ec_paramgen_curve:prime256v1", "-nodes",
             "-keyout", str(KEY), "-out", str(CERT), "-days", "3650", "-subj", "/CN=voice-relay-" + name],
            check=True, capture_output=True)
        os.chmod(KEY, 0o600)
    if CONFIG.exists():
        config = load_config()
    else:
        config = {"token": secrets.token_urlsafe(32), "port": port, "newlines": "space", "trailing_space": True}
        CONFIG.write_text(json.dumps(config, indent=2) + "\n")
        os.chmod(CONFIG, 0o600)
    return config


def show_pairing():
    config = load_config()
    name = socket.gethostname()
    link = pairing_link(name, name.lower() + ".local", lan_ip(), config["port"], config["token"], fingerprint())
    print("Pairing link (it holds the secret token, treat it like a password):\n")
    print(link + "\n")
    try:
        subprocess.run(["qrencode", "-t", "ANSIUTF8", link], check=True)
        print("\nScan it with the phone's camera, or paste the link into Voice Relay > Dictation > Computers.")
    except (OSError, subprocess.CalledProcessError):
        print("Paste it into Voice Relay > Dictation > Computers. (Install qrencode to get a QR code here.)")


# ---------- server ----------

def make_handler(config, typist):
    token = config["token"].encode()

    class Handler(BaseHTTPRequestHandler):
        server_version = "VoiceRelayReceiver/1"
        protocol_version = "HTTP/1.1"
        # Applies to reading and writing the socket, not to the typing itself.
        timeout = IDLE_SECONDS

        def log_message(self, fmt, *args):
            pass

        def reply(self, status, body):
            data = json.dumps(body).encode()
            self.send_response(status)
            self.send_header("Content-Type", "application/json")
            self.send_header("Content-Length", str(len(data)))
            self.end_headers()
            self.wfile.write(data)

        def allowed(self):
            given = self.headers.get("Authorization", "")
            ok = given.startswith("Bearer ") and hmac.compare_digest(given[7:].encode(), token)
            if not ok:
                time.sleep(0.5)
                self.close_connection = True  # no second try on the same connection
                self.reply(401, {"ok": False, "error": "unauthorized"})
            return ok

        def do_GET(self):
            if not self.allowed():
                return
            if self.path == "/ping":
                return self.reply(200, {"ok": True, "name": socket.gethostname()})
            self.reply(404, {"ok": False, "error": "not found"})

        def do_POST(self):
            if not self.allowed():
                return
            if self.path != "/type":
                return self.reply(404, {"ok": False, "error": "not found"})
            try:
                length = int(self.headers.get("Content-Length", "0"))
                if not 0 < length <= MAX_BODY:
                    return self.reply(413, {"ok": False, "error": "too large"})
                body = json.loads(self.rfile.read(length))
                text = body["text"]
                if not isinstance(text, str):
                    raise ValueError
            except (ValueError, KeyError, TypeError):
                return self.reply(400, {"ok": False, "error": "bad request"})
            text = prepare(text, config.get("newlines", "space"), config.get("trailing_space", True))
            started = time.monotonic()
            try:
                typist.type(text, enter=body.get("enter") is True)
            except LockUnknown:
                # Refused all the same; 503 because unlocking would not help (no screen saver answers).
                print("refused: lock state unavailable", flush=True)
                return self.reply(503, {"ok": False, "error": "lock state unavailable"})
            except Locked:
                print("refused: screen locked", flush=True)
                return self.reply(423, {"ok": False, "error": "locked"})
            except Exception as e:
                print("typing failed: " + type(e).__name__, flush=True)
                return self.reply(503, {"ok": False, "error": "no desktop session to type into"})
            print("typed %d characters in %d ms" % (len(text), (time.monotonic() - started) * 1000), flush=True)
            self.reply(200, {"ok": True, "typed": len(text)})

    return Handler


class Server(ThreadingHTTPServer):
    """Serves each connection on its own thread, TLS handshake included.

    Wrapping the listening socket instead would run every handshake on the one thread that
    accepts connections, so a single caller that connects and sends nothing would stop all others.
    """

    def __init__(self, address, handler, context, max_connections=MAX_CONNECTIONS,
                 handshake_seconds=HANDSHAKE_SECONDS, max_per_address=MAX_PER_ADDRESS):
        self.context = context
        self.handshake_seconds = handshake_seconds
        self.max_per_address = max_per_address
        self.slots = threading.BoundedSemaphore(max_connections)
        self.per_address = {}
        self.per_address_lock = threading.Lock()
        super().__init__(address, handler)

    def take_slot(self, host):
        """A slot for a connection from [host], or False when it has too many or all are taken."""
        with self.per_address_lock:
            if self.per_address.get(host, 0) >= self.max_per_address:
                return False
            if not self.slots.acquire(blocking=False):
                return False
            self.per_address[host] = self.per_address.get(host, 0) + 1
            return True

    def give_slot(self, host):
        with self.per_address_lock:
            left = self.per_address[host] - 1
            if left:
                self.per_address[host] = left
            else:
                del self.per_address[host]
            self.slots.release()

    def process_request(self, request, client_address):
        host = client_address[0]
        if not self.take_slot(host):
            self.shutdown_request(request)
            return
        try:
            super().process_request(request, client_address)
        except BaseException:
            self.give_slot(host)
            raise

    def process_request_thread(self, request, client_address):
        try:
            super().process_request_thread(request, client_address)
        finally:
            self.give_slot(client_address[0])

    def finish_request(self, request, client_address):
        request.settimeout(self.handshake_seconds)
        try:
            conn = self.context.wrap_socket(request, server_side=True)
        except (OSError, ValueError):
            return  # no handshake in time, or not TLS: nothing to answer
        try:
            self.RequestHandlerClass(conn, client_address, self)
        finally:
            conn.close()

    def handle_error(self, request, client_address):
        error = sys.exc_info()[1]
        if isinstance(error, (ConnectionError, TimeoutError, socket.timeout, ssl.SSLError)):
            # One line, no traceback: a dropped or timed out connection is routine on a phone.
            print("connection ended: " + type(error).__name__, flush=True)
        else:
            super().handle_error(request, client_address)


def tls_context():
    context = ssl.SSLContext(ssl.PROTOCOL_TLS_SERVER)
    context.minimum_version = ssl.TLSVersion.TLSv1_2
    context.load_cert_chain(str(CERT), str(KEY))
    return context


def serve():
    config = load_config()
    server = Server(("0.0.0.0", config["port"]), make_handler(config, Typist()), tls_context())
    print("listening on port %d" % config["port"], flush=True)
    server.serve_forever()


def main():
    parser = argparse.ArgumentParser(description=__doc__.split("\n")[0])
    sub = parser.add_subparsers(dest="command", required=True)
    sub.add_parser("setup").add_argument("--port", type=int, default=DEFAULT_PORT)
    sub.add_parser("pair")
    sub.add_parser("serve")
    typing = sub.add_parser("type")
    typing.add_argument("text")
    typing.add_argument("--delay", type=float, default=3.0)
    args = parser.parse_args()
    if args.command == "setup":
        setup(args.port)
        show_pairing()
    elif args.command == "pair":
        show_pairing()
    elif args.command == "serve":
        serve()
    elif args.command == "type":
        time.sleep(args.delay)
        try:
            Typist().type(prepare(args.text))
        except Locked:
            sys.exit("The screen is locked or its lock state could not be checked.")


if __name__ == "__main__":
    main()
