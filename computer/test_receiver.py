import unittest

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


if __name__ == "__main__":
    unittest.main()
