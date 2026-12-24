# Privacy Policy for Voice Relay

Voice Relay is a personal Android dictation app that records speech, transcribes it,
and inserts the result into text fields across apps. It is based on
[kafkasl/phone-whisper](https://github.com/kafkasl/phone-whisper).

## Data handling

Recorded audio is sent directly from the device to OpenAI's transcription API to generate text.
Dictation has no on-device speech recognition; the optional wake word (below) is the only speech
processing that happens on the phone.

While a recording is being sent, a copy of it is kept in the app's private storage so a failed
upload can be retried, even after the app restarts. The copy is deleted as soon as the recording
is transcribed, or when you discard it (long-press the amber button, then confirm). Only the one
most recent untranscribed recording is ever kept.

If optional cleanup is enabled, the transcribed text is also sent directly from the device to
OpenAI to improve punctuation, capitalization, and clarity. If you choose **Claude, by Anthropic**
as the cleanup service, it is sent to Anthropic instead, with your own Anthropic API key; the audio
still goes only to OpenAI.

When you use the grammar fix (long-press on the floating button, or **Fix grammar** in the
text-selection menu), the selected text, or the focused field's text when nothing is selected,
is sent directly from the device to OpenAI, or to Anthropic when Claude is the cleanup service,
and the corrected text is returned.

## Recent dictations (optional, off by default)

Unless you turn on **Keep recent dictations**, the text of a dictation is not kept anywhere once it
has been inserted or copied. With it on, the final text of each of your last 20 dictations and the
time it was made are stored on the phone, encrypted like the API keys, so you can copy one again or
type it on a paired computer. The list never leaves the phone by itself, and it is not in the logs.
Grammar fixes, timer requests, Ask the Page questions and anything dictated while a password field
is the target are never kept. A dictation made on the lock screen is kept with a mark, and the list
does not offer to type it on a computer. Very long dictations push older ones out sooner (about
60,000 characters are kept in all). The list is kept out of screenshots, screen sharing and the
recent-apps picture. **Delete all** in the list deletes it, and so does turning the switch off.

## Type on a computer (optional, off by default)

Nothing is sent to a computer until you pair one and choose it under **Dictation types on**. While a
computer is chosen, the final text of each dictation (after transcription and cleanup) is sent from
the phone straight to that computer over your local network, instead of being typed on the phone.
The connection is encrypted, and the phone accepts only the certificate of the computer you paired.
The pairing details (the computer's name, address, secret token and certificate fingerprint) are
stored encrypted on the phone, like the API keys. The receiver on the computer types the text and
keeps no copy; its log holds counts and timings only. No server in between is involved.

## Ask the Page (optional, off by default)

Ask the Page works on the built-in Glyph canvas and is off until you turn it on. When it is on and
you draw ? on the canvas, you write a question by hand (or type it in the page's text field), and
can draw loops around parts of the screen to show them to Claude. When you pause (or tap Send on a
typed question), the app sends Anthropic, with your own Anthropic API key:

- your handwriting, drawn as light strokes on a black image, and/or the question you typed, as
  text (typed text is kept only in memory until it is sent, never stored or logged), and
- for each loop you left lit, the part of the screen inside that loop, with everything outside the
  loop line blacked out, or, only when you tap the whole-screen button for that question, one
  picture of the whole screen instead of the loops (the button turns itself off once the question
  is sent, so the next question goes back to the loops), and
- one line of text naming the app under the canvas (its name and package name) and the title of
  its screen, when Android reports them, so Claude knows where you are. The page's hint names the
  app ("Asking about ..."). The app reads only that name, package and window title, never anything
  written in the app, keeps them in memory with the screenshot, and clears them with it. Opened
  from the Quick Settings tile, the canvas names no app.

Nothing else of the screen is sent. A retry after a failed request sends the same images again. To have something to show inside a loop, the accessibility
service takes one screenshot when the canvas opens, before the canvas draws over the screen. That
screenshot is kept only in the app's memory: it is never written to storage, never logged, and it
is cleared when the canvas closes. Follow-up questions on the same page send the text of the
earlier questions and answers with the new images; that conversation is also kept only in memory
and ends when the canvas closes. **Copy** puts the question and the answer on the clipboard
only when you tap it. With Ask the Page off, the canvas takes no
screenshot and sends nothing.

OpenAI cleanup and grammar-fix requests are sent with `store: false`. Requests to Anthropic are
handled under your agreement with Anthropic. The app's logs contain sizes and timings only, never
your text.

## Wake word (optional, off by default)

When you turn on the wake word, the app keeps the microphone open in a foreground service (with a
notification you can stop it from) and runs a small keyword-spotting model on the phone to hear
"hey claude", or the wake phrase you chose. This audio is processed in memory on the device and
discarded as it goes: it is never recorded to storage, never sent to OpenAI or anywhere else, and
never logged. (The separate timer phrase, if you turn it on, records and sends what you say
after it; see the next section.) A phrase you type is stored in the app's settings and turned into phones on the
phone with a bundled pronunciation dictionary; it is not sent anywhere, unless you tap **Generate
with AI** in the wake phrase dialog: then the phrase's text (no audio) is sent to OpenAI with your
key and cleanup model (with `store: false`, like cleanup), which suggests pronunciations; the logs
note only whether that worked and how many suggestions were kept. Beyond that, the logs record only the
wake phrase, which keyword fired, and the detection settings. When the keyword is heard, the app
opens the Claude app in voice mode (the Claude app then handles your speech under Anthropic's terms).

## Whistles (optional, off by default)

With **Whistles** on, the same audio the wake word listener already hears is also checked for a
whistle, in memory on the phone, and discarded as it goes. It opens no second recording, and it
never opens the microphone by itself. When a whistle is heard, Voice Relay sends the Signs & Whistle
app on the phone one word for its kind (rising, falling, long or short), never any audio. Voice Relay
sends nothing about it off the phone. If you set a whistle in Signs & Whistle to start watching, that
app answers so, and Voice Relay opens its screen, which turns on the camera for Signs & Whistle; Voice
Relay itself gets no pictures. The logs note only the whistle's kind and whether that screen was
opened. The setting shows only when Signs & Whistle is installed.

## Timers by voice (optional, off by default)

The timer phrase ("hey timer", or the one you chose) is heard the same way as the wake word: on
the phone, with nothing recorded or sent while it only listens. What happens after it is heard is
different, and it is the only time the wake word listener sends audio anywhere:

- The app records what you say next, for 15 seconds at most, and sends that recording to OpenAI
  with your key to be transcribed, exactly like a dictation. The recording is kept in memory,
  apart from a temporary file used to compress it, which is deleted straight away, and is
  discarded after the request.
- The transcript goes to Anthropic with your key, together with the phone's current date, time
  and time zone, so Claude can work out how long the timer runs, and the name, number, time left, end
  time and whether it has finished for each timer you have, so it can cancel the one you name. If Claude asks you a question
  ("That's tomorrow. Set it?"), your spoken answer is recorded, transcribed and sent the same way.
- The answer is read out by the phone's own text-to-speech engine and shown in a notification.

Nothing is recorded or sent for the timer phrase unless it was heard. The timers themselves (label and
end time) are kept on the phone; they are only sent, as above, with a request after the phrase.
The logs record timings, sizes and how many timers were set or cancelled, never what you said or
what was answered. With either key missing, the phrase records and
sends nothing; it shows one notification saying which keys it needs.

With **Say stop** on (also off by default), picking the Say stop on the timer track starts the
same request by hand: the same recording, sent to the same two services in the same way, with the
same daily limit. It works with the timer phrase on or off, and nothing is recorded unless you
pick the stop.

While it listens, the app reads Android's audio state (whether another app is recording, the
audio mode, whether Android has silenced its own recording, and whether music is playing) to pause
while the microphone is in use, to say in its notification when it cannot hear, and, if you allow
it, to press play again after Claude is done. It does not read other apps' audio.

Other apps on the phone (Tasker, adb, or anything installed) can send the app's control intents to
turn the wake word on (only once you have turned it on in the app) or off, open Claude in voice
mode, and hide or show the floating buttons. They carry no data in or out. **Allow other apps to
control Voice Relay** in the settings (on by default) turns all of them off; the app then ignores
them and logs only that it did.

## Timer history (optional, off by default)

With **Keep timer history** on, Voice Relay saves up to 200 timers in private storage on this phone.
It keeps each timer's name, duration and the times it was set, ended and stopped or dismissed.
The history is never sent anywhere. You can delete one entry or the whole list in Settings.
Turning history off deletes the list. Deleting history leaves running and undismissed timers alone.

Each entry expires 7 days after you set the timer, even if you rename it or add time. If you turn
the phone clock back, the app drops entries whose start times are now in the future. Voice Relay
excludes expired entries when you open the list and schedules background cleanup with Android.
Android can delay cleanup while the phone sleeps or limits background work. After a reboot or
force-stop, expired entries can stay on disk until Voice Relay runs again. The app also checks for
expired entries when it starts, when you return to Settings and when it updates history.

## Renaming timers (optional, off by default)

With **Rename timers** on, each timer in the timer pill's list has a pencil and a microphone next
to its name. Tapping the microphone records a short clip, 15 seconds at most, that stops by itself
when you stop talking. It is sent to OpenAI with your key to be turned into text, exactly like a
dictation (the audio, the transcription model's name, your vocabulary and your languages), and the
text becomes the timer's name. Like a "hey timer" request, the clip is kept in memory, apart from a temporary file used to
compress it, which is deleted straight away, and is discarded after the request. Nothing
goes to Anthropic. Typing a name with the pencil sends nothing anywhere. The new name is kept on
the phone with the timer. Nothing is recorded unless you tap the microphone.

## Print pill: Snap and Many (need the camera and your Anthropic key)

The Print pill, on the lock screen and with the phone unlocked, prints fridge labels through the Fridge Labels app on the phone.
Its **Date** stop sends Fridge Labels only a request for a date label. Its **Snap** and **Many**
stops, offered only after you allow the camera in the app and set an Anthropic key, open a
viewfinder (over the lock screen when the phone is locked). Voice Relay uses the camera only while a viewfinder is open, and
takes a photo only when you press its shutter (or a volume key):

- Photos are kept in the app's memory only: never written to storage or the gallery, and never
  logged.
- **Snap** shrinks each photo to at most 1024 pixels on its long edge and sends it to Anthropic,
  with your own Anthropic key, to Claude Haiku, which answers with a short name for the food in
  it, and whether it is cooked food or a packaged product just opened (whose label says "Opened"
  before the day and time).
- **Many** takes one photo, and you drag a box, or draw an outline, around what to label. Only the
  part inside the box or the outline is sent (with an outline, the picture is cut to the outline's
  bounds and everything outside the line is black; sized to at most about 2,600 pixels on its long
  edge), with your Anthropic key, to Claude Sonnet, which answers with a list of the things in it: a
  name, a count, the kind of label and roughly where each one is. Nothing outside the box or the
  outline leaves the phone. While you check the
  list, Fridge Labels draws a preview of each label on the phone; nothing prints until you tap
  Print, with the phone unlocked.
- **Notes for naming food** (optional, empty by default): what you type there in Settings (at most
  500 characters) is kept in the app's settings on the phone and sent to Anthropic with every Snap
  and Many photo, as hints for the name. Leave it empty to send none; clearing it deletes it.
- The names (as you left them, for Many), the copies and the time the photo was taken are handed
  to Fridge Labels on the phone, which prints them (or keeps the labels until the printer is turned
  on). Nothing else leaves the phone.
- Snap's photo is dropped once its request ends, whether it worked or not; Many's cropped photo
  once you close its review. The logs record only how many items were found and how the prints
  went, never a name or a photo.

Anyone holding the locked phone can use the Print pill, Snap and Many included, a few times (5
labels, and 10 photos sent to Claude, Many's included, until the next unlock), and nothing else:
Snap's viewfinder keeps shooting only until those run out (every shot counts) and closes by
itself after a minute without a shot; Many can be looked at and edited but prints nothing without
the unlock, and closes after a few minutes left alone while locked. Neither has a way into the
phone, the gallery or the app's settings.

## API keys

Your OpenAI API key, and your Anthropic API key if you set one, are stored on your device,
encrypted with a key held in the Android Keystore, and used only to authenticate requests sent
directly to OpenAI or Anthropic. There is no relay server.

## Accessibility Service

The app uses Android's Accessibility Service to show its floating button and to put text where you
are typing. To know where that is, it is told whenever a text field gains focus or its cursor
moves, in any app, and keeps a reference to the last focused field in memory. It reads a field's
text only when you dictate into it, fix its grammar (that text is then sent to OpenAI, or to Anthropic when Claude is the cleanup
service), or undo a
change there. With Ask the Page on, it also takes one screenshot each time the built-in Glyph
canvas opens, except over the lock screen (Android's accessibility screenshot, which is why the service declares
`canTakeScreenshot`), and notes the name, package name and screen title of the app under the
canvas; only the circled parts (or the whole screen, when you tap the whole-screen button for that
question) and that app line are sent, as described in
[Ask the Page](#ask-the-page-optional-off-by-default), and both are gone when the canvas
closes. When you draw a V on the Screenshot pill's track, it takes one screenshot and saves it as
a picture in the phone's screenshots folder (through Android's MediaStore, which needs no storage
permission), where your gallery and any app you let see your pictures can open it. The Save stop
does nothing more. The PC stop also hands that picture to the Tidy Files app on the phone (its
Send to Desktop, which sends it to your computer), and the Claude stop to the Phone Relay app
(its Send to Claude, which keeps it for Claude to read through Phone MCP). Each of those stops
shows only when its app is installed, and the app is given leave to read that one picture. Voice
Relay itself sends the picture over no network and keeps no other copy. Apart from that picture, nothing it sees is written to storage, and
nothing is written to the logs. It does not monitor browsing,
collect screen content for analytics, or perform background automation.

## Installed apps

The built-in Glyph canvas lets a shape open any app, so the app can see the list of installed apps
that have a launcher icon (a package-visibility query for launcher activities), and checks whether
a few specific apps its actions and the screenshot track hand off to are installed (Glyph, Phone
Relay, Tidy Files, Fridge Labels and the Claude app, and Signs & Whistle for its setting). The list is read on the phone, when you pick an app for a shape or a shape opens
one, and is never sent anywhere or logged.

## Input Method (the arrows keyboard)

The optional arrow pad ships with an input method, `KeysInputMethodService`, because sending arrow
keys to another app is something only a keyboard can do. Android asks you to enable it by hand, and
shows the standard warning that a keyboard may be able to collect what you type. For this one that
warning does not apply in practice:

- It has no input view: it draws nothing and there is nothing on it to type on.
- It never reads your text. The only operation it performs is sending arrow keys and Enter
  (`InputConnection.sendKeyEvent`). It does not read the text around the cursor, the selection, or
  the field's contents, does not track the selection, and writes nothing to the logs.
- It has no network code of any kind, so nothing it handles can leave the device.

While the pad is in use the app switches your keyboard to this one and switches back to yours
about 4 seconds after the last arrow, or immediately when you tap into a text field. Your previous
keyboard's id is stored on the device so it can be restored. A long-press on the pad's ring keeps
the arrows keyboard selected until you switch back yourself.

The whole file is about 55 lines and the repository is the authoritative copy:
[`KeysInputMethodService.kt`](app/src/main/kotlin/com/lperezmo/voicerelay/KeysInputMethodService.kt).

## Data collection

The app has no backend and collects no accounts, analytics, or recordings. OpenAI and Anthropic
process the data you send them according to their own terms and privacy policies.

## Contact

Questions about this policy: open an issue at
[github.com/lperezmo/voice-relay-android/issues](https://github.com/lperezmo/voice-relay-android/issues).
To report a security problem, use
[private vulnerability reporting](https://github.com/lperezmo/voice-relay-android/security/advisories/new)
instead of a public issue (see [SECURITY.md](SECURITY.md)).
