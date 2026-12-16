import io
import json
import sys
import types
import unittest
from unittest.mock import Mock, patch

import voice_relay_receiver as r


class PrepareTest(unittest.TestCase):
    def test_plain_punctuation(self):
        self.assertEqual(r.prepare("“Hi” — it’s…", trailing_space=False), '"Hi"  -  it\'s...')

    def test_newlines_become_spaces(self):
        self.assertEqual(r.prepare("one\n\n two \r\nthree"), "one two three ")

    def test_newlines_kept_for_enter(self):
        self.assertEqual(r.prepare("one\ntwo", newlines="enter", trailing_space=False), "one\ntwo")

    def test_control_characters_dropped(self):
        self.assertEqual(r.prepare("a\x1b[2Jb\x03", trailing_space=False), "a[2Jb")

    def test_blank_stays_blank(self):
        self.assertEqual(r.prepare("  \n "), "")


class StrokesTest(unittest.TestCase):
    def test_ascii_and_enter(self):
        self.assertEqual(r.strokes("a\n"), [("key", 0x61), ("key", r.KEY_RETURN)])

    def test_outside_layout_uses_unicode_entry(self):
        self.assertEqual(r.strokes("ñ"), [("unicode", "f1")])

    def test_keysym_above_latin1(self):
        self.assertEqual(r.keysym("€"), 0x010020AC)


class PairingTest(unittest.TestCase):
    def test_link(self):
        link = r.pairing_link("Box", "box.local", "10.0.0.2", 18131, "t+k/n", "ab")
        self.assertEqual(link, "voicerelay://computer?name=Box&host=box.local&ip=10.0.0.2&port=18131&token=t%2Bk%2Fn&fp=ab")


class LockStateTest(unittest.TestCase):
    def setUp(self):
        self.typist = r.Typist()
        self.bus = object()

    def test_explicit_boolean_state(self):
        for active in (False, True):
            with self.subTest(active=active):
                reply = Mock(unpack=Mock(return_value=(active,)))
                with patch.object(self.typist, "_call", return_value=reply) as call:
                    self.assertIs(self.typist.locked(self.bus), active)
                call.assert_called_once_with(
                    self.bus, "org.gnome.ScreenSaver", "/org/gnome/ScreenSaver",
                    "org.gnome.ScreenSaver", "GetActive")

    def test_failed_lock_query_is_locked(self):
        for error in (OSError("service unavailable"), TimeoutError("no reply")):
            with self.subTest(error=type(error).__name__):
                with patch.object(self.typist, "_call", side_effect=error):
                    self.assertIs(self.typist.locked(self.bus), True)

    def test_malformed_state_is_locked(self):
        # Falsey values and the wrong reply arity must not authorize typing.
        for state in ((), (False, True), (None,), (0,), ("",), ([],), ("false",)):
            with self.subTest(state=state):
                reply = Mock(unpack=Mock(return_value=state))
                with patch.object(self.typist, "_call", return_value=reply):
                    self.assertIs(self.typist.locked(self.bus), True)

    def test_lock_state_tells_locked_from_unknown(self):
        cases = [((False,), "unlocked"), ((True,), "locked"), ((None,), "unknown"),
                 ((0,), "unknown"), ((), "unknown"), ((False, True), "unknown")]
        for state, expected in cases:
            with self.subTest(state=state):
                reply = Mock(unpack=Mock(return_value=state))
                with patch.object(self.typist, "_call", return_value=reply):
                    self.assertEqual(self.typist.lock_state(self.bus), expected)
        with patch.object(self.typist, "_call", side_effect=OSError("no service")):
            self.assertEqual(self.typist.lock_state(self.bus), "unknown")

    def test_missing_or_unreadable_reply_is_locked(self):
        for reply in (None, Mock(unpack=Mock(side_effect=ValueError("bad reply")))):
            with self.subTest(reply=reply):
                with patch.object(self.typist, "_call", return_value=reply):
                    self.assertIs(self.typist.locked(self.bus), True)


class MockDesktopTest(unittest.TestCase):
    """Exercise the real lock checks and typing loop without gi or a desktop."""

    def setUp(self):
        repository = types.ModuleType("gi.repository")
        repository.GLib = types.SimpleNamespace(
            Variant=lambda signature, value: Mock(unpack=Mock(return_value=value)))
        gi = types.ModuleType("gi")
        gi.repository = repository
        patches = [
            patch.dict(sys.modules, {"gi": gi, "gi.repository": repository}),
            patch.object(r.time, "sleep"),
        ]
        self.typist = r.Typist()
        self.typist._layout = False
        self.bus = object()
        patches += [
            patch.object(self.typist, "_bus", return_value=self.bus),
            patch.object(self.typist, "_call", side_effect=self.call),
        ]
        for patcher in patches:
            patcher.start()
            self.addCleanup(patcher.stop)
        self.reset_desktop()

    def reset_desktop(self):
        self.active = False
        self.methods = []
        self.keys = []
        self.on_call = lambda method, args: None

    def call(self, bus, name, path, iface, method, args=None):
        self.assertIs(bus, self.bus)
        self.methods.append(method)
        if method == "NotifyKeyboardKeysym":
            self.keys.append(args.unpack())
        self.on_call(method, args)
        if method == "GetActive":
            if isinstance(self.active, Exception):
                raise self.active
            return Mock(unpack=Mock(return_value=(self.active,)))
        if method == "CreateSession":
            return Mock(unpack=Mock(return_value=("/session",)))

    def block_after_key(self, event, state=True):
        def on_call(method, args):
            if method == "NotifyKeyboardKeysym" and args.unpack() == event:
                self.active = state
        self.on_call = on_call

    UNICODE_KEYS = [
        (r.KEY_CTRL, True), (r.KEY_SHIFT, True), (ord("u"), True),
        (ord("u"), False), (r.KEY_SHIFT, False), (r.KEY_CTRL, False),
        (ord("f"), True), (ord("f"), False), (ord("1"), True),
        (ord("1"), False), (r.KEY_SPACE, True), (r.KEY_SPACE, False),
    ]


class TypistTest(MockDesktopTest):
    def test_initial_lock_or_unknown_state_creates_no_session(self):
        for state in (True, TimeoutError("no reply"), OSError("no service"), None):
            with self.subTest(state=state):
                self.reset_desktop()
                self.active = state
                with self.assertRaises(r.Locked) as raised:
                    self.typist.type("private text", enter=True)
                self.assertIs(type(raised.exception), r.Locked if state is True else r.LockUnknown)
                self.assertEqual(self.methods, ["GetActive"])
                self.assertEqual(self.keys, [])

    def test_unlocked_ascii_keeps_key_sequence(self):
        self.typist.type("ab")
        self.assertEqual(self.keys, [(ord("a"), True), (ord("a"), False),
                                     (ord("b"), True), (ord("b"), False)])
        self.assertEqual(self.methods[-1], "Stop")

    def test_unlocked_unicode_and_enter_keep_key_sequence(self):
        self.typist.type("ñ\n", enter=True)
        self.assertEqual(self.keys, self.UNICODE_KEYS +
                         [(r.KEY_RETURN, True), (r.KEY_RETURN, False)] * 2)
        self.assertEqual(self.methods[-1], "Stop")

    def test_one_unreadable_check_mid_typing_is_retried(self):
        failures = []
        def on_call(method, args):
            if method == "NotifyKeyboardKeysym" and args.unpack() == (ord("a"), False):
                failures.append(TimeoutError("slow reply"))
            if method == "GetActive" and failures:
                self.active = failures.pop()
            elif method == "GetActive":
                self.active = False
        self.on_call = on_call
        self.typist.type("ab")
        self.assertEqual(self.keys, [(ord("a"), True), (ord("a"), False),
                                     (ord("b"), True), (ord("b"), False)])

    def test_a_lock_mid_typing_is_not_retried(self):
        self.block_after_key((ord("a"), False))
        with self.assertRaises(r.Locked) as raised:
            self.typist.type("ab")
        self.assertIs(type(raised.exception), r.Locked)
        self.assertEqual(self.keys, [(ord("a"), True), (ord("a"), False)])
        self.assertEqual(self.methods.count("GetActive"), 3)

    def test_lock_or_query_failure_after_start_blocks_first_key(self):
        for state in (True, TimeoutError("no reply")):
            with self.subTest(state=state):
                self.reset_desktop()
                def on_call(method, args):
                    if method == "Start":
                        self.active = state
                self.on_call = on_call
                with self.assertRaises(r.Locked):
                    self.typist.type("a")
                self.assertEqual(self.keys, [])
                self.assertEqual(self.methods[-1], "Stop")

    def test_mid_typing_lock_or_failure_releases_key_and_blocks_next(self):
        for state in (True, TimeoutError("no reply")):
            with self.subTest(state=state):
                self.reset_desktop()
                self.block_after_key((ord("a"), True), state)
                with self.assertRaises(r.Locked):
                    self.typist.type("ab")
                self.assertEqual(self.keys, [(ord("a"), True), (ord("a"), False)])
                self.assertEqual(self.methods[-1], "Stop")

    def test_lock_during_unicode_chord_releases_held_modifiers(self):
        for last_press, expected in (
                (r.KEY_CTRL, [(r.KEY_CTRL, True), (r.KEY_CTRL, False)]),
                (r.KEY_SHIFT, [(r.KEY_CTRL, True), (r.KEY_SHIFT, True),
                               (r.KEY_SHIFT, False), (r.KEY_CTRL, False)])):
            for state in (True, TimeoutError("no reply")):
                with self.subTest(last_press=last_press, state=state):
                    self.reset_desktop()
                    self.block_after_key((last_press, True), state)
                    with self.assertRaises(r.Locked):
                        self.typist.type("ñ")
                    self.assertEqual(self.keys, expected)
                    self.assertEqual(self.methods[-1], "Stop")

    def test_lock_during_unicode_entry_blocks_digits_or_commit(self):
        for event, count in (((ord("u"), False), 6),
                             ((ord("f"), False), 8),
                             ((ord("1"), False), 10)):
            with self.subTest(event=event):
                self.reset_desktop()
                self.block_after_key(event)
                with self.assertRaises(r.Locked):
                    self.typist.type("ñ")
                self.assertEqual(self.keys, self.UNICODE_KEYS[:count])
                self.assertEqual(self.methods[-1], "Stop")

    def test_lock_blocks_newline_and_requested_enter(self):
        for text, enter in (("a\n", False), ("a", True)):
            with self.subTest(text=text, enter=enter):
                self.reset_desktop()
                self.block_after_key((ord("a"), False))
                with self.assertRaises(r.Locked):
                    self.typist.type(text, enter=enter)
                self.assertEqual(self.keys, [(ord("a"), True), (ord("a"), False)])
                self.assertEqual(self.methods[-1], "Stop")

    def test_cleanup_failure_does_not_hide_lock_or_skip_other_releases(self):
        def on_call(method, args):
            if method == "NotifyKeyboardKeysym":
                if args.unpack() == (r.KEY_SHIFT, True):
                    self.active = True
                elif args.unpack() == (r.KEY_SHIFT, False):
                    raise OSError("release failed")
            elif method == "Stop":
                raise OSError("stop failed")
        self.on_call = on_call
        with self.assertRaises(r.Locked):
            self.typist.type("ñ")
        self.assertEqual(self.keys, [(r.KEY_CTRL, True), (r.KEY_SHIFT, True),
                                     (r.KEY_SHIFT, False), (r.KEY_CTRL, False)])
        self.assertEqual(self.methods[-1], "Stop")

    def test_failed_press_still_attempts_release_and_stop(self):
        error = TimeoutError("press may have been delivered")
        def on_call(method, args):
            if method == "NotifyKeyboardKeysym" and args.unpack() == (r.KEY_CTRL, True):
                raise error
        self.on_call = on_call
        with self.assertRaises(TimeoutError) as caught:
            self.typist.type("ñ")
        self.assertIs(caught.exception, error)
        self.assertEqual(self.keys, [(r.KEY_CTRL, True), (r.KEY_CTRL, False)])
        self.assertEqual(self.methods[-1], "Stop")

    def test_start_failure_still_stops_session(self):
        error = OSError("start failed")
        def on_call(method, args):
            if method == "Start":
                raise error
        self.on_call = on_call
        with self.assertRaises(OSError) as caught:
            self.typist.type("a")
        self.assertIs(caught.exception, error)
        self.assertEqual(self.keys, [])
        self.assertEqual(self.methods, ["GetActive", "CreateSession", "Start", "Stop"])

    def test_subsequent_unlocked_request_can_type_after_abort(self):
        self.block_after_key((ord("a"), True), TimeoutError("no reply"))
        with self.assertRaises(r.Locked):
            self.typist.type("ab")
        self.active = False
        self.on_call = lambda method, args: None
        self.typist.type("c")
        self.assertEqual(self.keys, [(ord("a"), True), (ord("a"), False),
                                     (ord("c"), True), (ord("c"), False)])
        self.assertEqual(self.methods.count("Stop"), 2)


class HandlerTest(MockDesktopTest):
    def post(self, text="ab", enter=False):
        handler_class = r.make_handler({"token": "test-token", "trailing_space": False}, self.typist)
        handler = object.__new__(handler_class)
        body = json.dumps({"text": text, "enter": enter}).encode()
        handler.path = "/type"
        handler.headers = {"Authorization": "Bearer test-token", "Content-Length": str(len(body))}
        handler.rfile = io.BytesIO(body)
        handler.reply = Mock()
        with patch("builtins.print"):
            handler.do_POST()
        return handler.reply

    LOCKED = (423, {"ok": False, "error": "locked"})
    UNKNOWN = (503, {"ok": False, "error": "lock state unavailable"})

    def test_initial_lock_returns_423_and_unknown_state_503(self):
        # Unknown is still refused, but unlocking would not help, so it is not reported as locked.
        for state, expected in ((True, self.LOCKED), (TimeoutError("no reply"), self.UNKNOWN),
                                (None, self.UNKNOWN), (0, self.UNKNOWN)):
            with self.subTest(state=state):
                self.reset_desktop()
                self.active = state
                self.post().assert_called_once_with(*expected)
                self.assertEqual(self.keys, [])
                self.assertNotIn("CreateSession", self.methods)

    def test_partial_typing_is_failure_so_phone_can_use_clipboard(self):
        for state, expected in ((True, self.LOCKED), (TimeoutError("no reply"), self.UNKNOWN)):
            with self.subTest(state=state):
                self.reset_desktop()
                self.block_after_key((ord("a"), True), state)
                self.post().assert_called_once_with(*expected)
                self.assertEqual(self.keys, [(ord("a"), True), (ord("a"), False)])
                self.assertEqual(self.methods[-1], "Stop")

    def test_unlocked_request_still_succeeds(self):
        self.post().assert_called_once_with(200, {"ok": True, "typed": 2})
        self.assertEqual(self.keys, [(ord("a"), True), (ord("a"), False),
                                     (ord("b"), True), (ord("b"), False)])

    def test_other_typing_failure_keeps_503_response(self):
        def on_call(method, args):
            if method == "Start":
                raise OSError("no desktop session")
        self.on_call = on_call
        self.post().assert_called_once_with(
            503, {"ok": False, "error": "no desktop session to type into"})
        self.assertEqual(self.keys, [])
        self.assertEqual(self.methods[-1], "Stop")


if __name__ == "__main__":
    unittest.main()
