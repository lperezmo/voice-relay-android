# Voice Relay receiver

Types what you dictate on the phone wherever the cursor is on a computer: a terminal, a
browser, an editor, anything that takes typing.

It is one Python file for Linux with GNOME (Wayland or X11). It needs Python 3 with PyGObject,
which GNOME already ships, and `openssl` once, for setup. No root.

## Set up

```sh
mkdir -p ~/.local/share/voice-relay-receiver ~/.config/systemd/user
cp voice_relay_receiver.py ~/.local/share/voice-relay-receiver/
cp voice-relay-receiver.service ~/.config/systemd/user/
python3 ~/.local/share/voice-relay-receiver/voice_relay_receiver.py setup
systemctl --user daemon-reload
systemctl --user enable --now voice-relay-receiver
```

`setup` prints a pairing link, and a QR code when `qrencode` is installed. Scan the code with
the phone's camera, or paste the link into **Voice Relay > Dictation > Type on a computer > Add a
computer**. The link holds the receiver's secret token: treat it like a password. Run
`voice_relay_receiver.py pair` to see it again.

On the phone, a pill appears under the mic while the computer is on and answering. Tap it and
draw a V on its track (dip, slide, rise) to pick the phone or the computer. **Dictation types on**
in the app does the same, and so does the Quick Settings tile **Type on computer**.

If the computer has a firewall, allow TCP port 18131 from your local network.

## How it works

- The phone sends the final text over HTTPS to port 18131 on your local network. Both must be
  on the same network.
- Only a caller with the token is served. The phone accepts only this computer's certificate
  (its fingerprint is in the pairing link), so nothing else on the network can read the text or
  pose as the computer.
- A connection gets 10 seconds to finish its TLS handshake and 15 seconds between requests,
  a wrong token closes it, and at most 16 are served at once (4 from one address), so one
  device that connects and stays silent or sends slowly cannot hold up the phone.
- The text is typed through GNOME's remote desktop interface, the same one GNOME's own screen
  sharing uses. GNOME shows its "screen is being shared" mark in the top bar for the moment the
  typing takes.
- Typing is refused if the screen is locked or its lock state cannot be checked. The receiver
  checks before every new key press, including Unicode entry and an optional final Enter, and
  stops on a locked or unknown result (a check that gets no usable answer mid-text is tried once
  more first). A locked screen answers 423 ("is locked" on the phone);
  an unknown state, such as no screen saver answering, answers 503 ("no desktop open"). The
  phone keeps the full text on its clipboard on failure.
- The text is never written to disk or to the log; the log has counts and timings only.
- Line breaks are typed as spaces, so a dictation never presses Enter for you. Set
  `"newlines": "enter"` in `~/.config/voice-relay-receiver/config.json` to type them as Enter.
- Letters the keyboard layout does not have (accents on a US layout) are entered with
  Ctrl+Shift+U, which works in GTK apps and terminals but not everywhere.

The lock check and key press are separate desktop calls, so they cannot eliminate the race
where the screen locks just after a check. If typing stops midway, an already typed prefix
remains; pasting the full clipboard text may duplicate it. Interrupted Unicode entry may also
need to be cancelled in the original app after unlocking. The receiver attempts to release held
keys and close its typing session, without sending extra key presses to cancel or erase text.

## Try it without the phone

```sh
python3 voice_relay_receiver.py type "hello from the receiver"   # click where it should land; it types after 3 s
python3 -m unittest            # runs test_receiver.py and test_server.py
```

## Remove

```sh
systemctl --user disable --now voice-relay-receiver
rm -r ~/.local/share/voice-relay-receiver ~/.config/voice-relay-receiver ~/.config/systemd/user/voice-relay-receiver.service
```
