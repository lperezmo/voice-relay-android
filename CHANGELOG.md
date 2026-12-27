# Changelog

Written by scripts/release.js from the commits on `main`. Do not edit by hand.

## [0.54.2](https://github.com/lperezmo/voice-relay-android/compare/v0.54.1...v0.54.2) (2026-12-27)


### Bug Fixes

* Hide works after a failed dictation, and an expired OpenAI key is named ([#103](https://github.com/lperezmo/voice-relay-android/issues/103)) ([a5ae6f1](https://github.com/lperezmo/voice-relay-android/commit/a5ae6f1c292a83b622bdfebadbe6163d5f0a174b))

## [0.54.1](https://github.com/lperezmo/voice-relay-android/compare/v0.54.0...v0.54.1) (2026-12-26)


### Bug Fixes

* holding the Screenshot, Print or Stuff pill no longer closes its track and opens it again ([#99](https://github.com/lperezmo/voice-relay-android/issues/99)) ([0c438a2](https://github.com/lperezmo/voice-relay-android/commit/0c438a245e6c5eb40ea8375e45aefcc17921d171))

# [0.54.0](https://github.com/lperezmo/voice-relay-android/compare/v0.53.0...v0.54.0) (2026-12-26)


### Features

* the Stuff pill opens a V track, so a stray tap no longer opens the camera ([#98](https://github.com/lperezmo/voice-relay-android/issues/98)) ([946724d](https://github.com/lperezmo/voice-relay-android/commit/946724db99cccd279364541981aee3c7ba3ac1f8))

# [0.53.0](https://github.com/lperezmo/voice-relay-android/compare/v0.52.0...v0.53.0) (2026-12-26)


### Features

* a Stuff pill under the Print pill opens Where Is My Stuff's camera with one tap ([#94](https://github.com/lperezmo/voice-relay-android/issues/94)) ([430a9ed](https://github.com/lperezmo/voice-relay-android/commit/430a9ed729f2990579ace9bc212eb2263d0b3b4f))

# [0.52.0](https://github.com/lperezmo/voice-relay-android/compare/v0.51.2...v0.52.0) (2026-12-23)


### Features

* the Print pill and its track are there with the phone unlocked too ([#88](https://github.com/lperezmo/voice-relay-android/issues/88)) ([9873651](https://github.com/lperezmo/voice-relay-android/commit/98736517392f13256577a5aed890b7be7099a2cf))

## [0.51.2](https://github.com/lperezmo/voice-relay-android/compare/v0.51.1...v0.51.2) (2026-12-23)


### Bug Fixes

* Snap many still asks again for a badly formatted answer after the effort setting is refused ([#87](https://github.com/lperezmo/voice-relay-android/issues/87)) ([3f626fa](https://github.com/lperezmo/voice-relay-android/commit/3f626fa917d51207683a83ac12de931db088a3de))

## [0.51.1](https://github.com/lperezmo/voice-relay-android/compare/v0.51.0...v0.51.1) (2026-12-23)


### Bug Fixes

* when Silent has to become Mute a moment later, the media volume you set is kept ([#86](https://github.com/lperezmo/voice-relay-android/issues/86)) ([7581a7c](https://github.com/lperezmo/voice-relay-android/commit/7581a7c1161e77b4560788b6d7cbd15349ab7957))

# [0.51.0](https://github.com/lperezmo/voice-relay-android/compare/v0.50.1...v0.51.0) (2026-12-23)


### Features

* use Claude Sonnet 5.6 and Opus 5.6 ([#85](https://github.com/lperezmo/voice-relay-android/issues/85)) ([4a3094a](https://github.com/lperezmo/voice-relay-android/commit/4a3094a96b293420e597005f580665bd4e6bc7a7))

## [0.50.1](https://github.com/lperezmo/voice-relay-android/compare/v0.50.0...v0.50.1) (2026-12-22)


### Bug Fixes

* quick sends to a computer keep working, and a recording cut short on the lock screen never goes to a computer ([#84](https://github.com/lperezmo/voice-relay-android/issues/84)) ([05d2ef7](https://github.com/lperezmo/voice-relay-android/commit/05d2ef755209c598ccacb39bbe71c4094bbab506))

# [0.50.0](https://github.com/lperezmo/voice-relay-android/compare/v0.49.0...v0.50.0) (2026-12-22)


### Features

* a Silent step between DND and Mute, with no sound and no vibration ([#83](https://github.com/lperezmo/voice-relay-android/issues/83)) ([1f1f722](https://github.com/lperezmo/voice-relay-android/commit/1f1f722b6cee7cff9395764b3e24c528daf370ff))

# [0.49.0](https://github.com/lperezmo/voice-relay-android/compare/v0.48.1...v0.49.0) (2026-12-21)


### Features

* Snap many can draw an outline around what to label, as well as drag the box ([#81](https://github.com/lperezmo/voice-relay-android/issues/81)) ([2646606](https://github.com/lperezmo/voice-relay-android/commit/26466064bc646113a970b87a0ea702f8f06f5a1e))

## [0.48.1](https://github.com/lperezmo/voice-relay-android/compare/v0.48.0...v0.48.1) (2026-12-21)


### Bug Fixes

* expire saved timer history without opening Settings ([#74](https://github.com/lperezmo/voice-relay-android/issues/74)) ([4d9e914](https://github.com/lperezmo/voice-relay-android/commit/4d9e914e53f4a7132432581b178de1ea660955d2))
* Snap many rechecks Fridge Labels' kept count after a label still printing, so a run no longer overfills its queue ([#80](https://github.com/lperezmo/voice-relay-android/issues/80)) ([cfa3885](https://github.com/lperezmo/voice-relay-android/commit/cfa3885910155f01ab99a7412ca8a9db40772e05))

# [0.48.0](https://github.com/lperezmo/voice-relay-android/compare/v0.47.0...v0.48.0) (2026-12-21)


### Bug Fixes

* Snap many counts a print still going as still printing, not printed, and its previews are not stored in Fridge Labels ([#78](https://github.com/lperezmo/voice-relay-android/issues/78)) ([cd11d6f](https://github.com/lperezmo/voice-relay-android/commit/cd11d6fe1d0ee7b7c4f55792b8f88726f1bd8c7c))


### Features

* Opened labels show the time, Snap prefers the plainer name, and notes for naming food ([#79](https://github.com/lperezmo/voice-relay-android/issues/79)) ([40e05a7](https://github.com/lperezmo/voice-relay-android/commit/40e05a7988c2bd55441ef3738e2a663ba2b76a9e))

# [0.47.0](https://github.com/lperezmo/voice-relay-android/compare/v0.46.0...v0.47.0) (2026-12-20)


### Features

* Snap keeps shooting, Opened labels, and Snap many with crop, review and print ([#77](https://github.com/lperezmo/voice-relay-android/issues/77)) ([66cc06c](https://github.com/lperezmo/voice-relay-android/commit/66cc06cfeabe2c1e89aedceacc0912a269eda222))

# [0.46.0](https://github.com/lperezmo/voice-relay-android/compare/v0.45.0...v0.46.0) (2026-12-20)


### Features

* the Print pill opens a track with Date and Snap, and Snap prints a label naming the dish in a photo ([#75](https://github.com/lperezmo/voice-relay-android/issues/75)) ([81e6486](https://github.com/lperezmo/voice-relay-android/commit/81e64863f3eff90262392bf2c723786320f8632b))

# [0.45.0](https://github.com/lperezmo/voice-relay-android/compare/v0.44.0...v0.45.0) (2026-12-20)


### Features

* timer history (off by default) shows the timers set in the last 7 days, and recent dictations show their time ([#73](https://github.com/lperezmo/voice-relay-android/issues/73)) ([981e90c](https://github.com/lperezmo/voice-relay-android/commit/981e90c9ee1454bde5e876e2ac71d03bb1570a1b))

# [0.44.0](https://github.com/lperezmo/voice-relay-android/compare/v0.43.1...v0.44.0) (2026-12-18)


### Features

* keep recent dictations (off by default), and Sonnet as the default timer model ([#72](https://github.com/lperezmo/voice-relay-android/issues/72)) ([a358774](https://github.com/lperezmo/voice-relay-android/commit/a3587748c2ca5faf3148a8a98407c0896be0be86))

## [0.43.1](https://github.com/lperezmo/voice-relay-android/compare/v0.43.0...v0.43.1) (2026-12-16)


### Bug Fixes

* check Android brightness writes before reporting success ([#71](https://github.com/lperezmo/voice-relay-android/issues/71)) ([5b8a888](https://github.com/lperezmo/voice-relay-android/commit/5b8a88804f835b171ea181cf95b56687bb778316))
* refund failed lock-screen Glyph print dispatches ([#70](https://github.com/lperezmo/voice-relay-android/issues/70)) ([99462a8](https://github.com/lperezmo/voice-relay-android/commit/99462a82406acf816f959b78d21c79480168743d))

# [0.43.0](https://github.com/lperezmo/voice-relay-android/compare/v0.42.0...v0.43.0) (2026-12-16)


### Features

* grip to shove the rail into its edge, and a brightness pill with DND at lowest ([#69](https://github.com/lperezmo/voice-relay-android/issues/69)) ([3a26eed](https://github.com/lperezmo/voice-relay-android/commit/3a26eed74653b22b30c44d371335f10a5b3b3a30))

# [0.42.0](https://github.com/lperezmo/voice-relay-android/compare/v0.41.6...v0.42.0) (2026-12-16)


### Features

* one-tap date label on the lock screen and a tidier pill rail ([#68](https://github.com/lperezmo/voice-relay-android/issues/68)) ([56f2f62](https://github.com/lperezmo/voice-relay-android/commit/56f2f6201cd3b5dd898a2c0a7f65d1f829c4b3e8))

## [0.41.6](https://github.com/lperezmo/voice-relay-android/compare/v0.41.5...v0.41.6) (2026-12-16)


### Bug Fixes

* a never-dragged button keeps its starting spot on rotation ([#67](https://github.com/lperezmo/voice-relay-android/issues/67)) ([bf0a916](https://github.com/lperezmo/voice-relay-android/commit/bf0a9168ff699c67ce9c9f9ab263e3894d0936a3))

## [0.41.5](https://github.com/lperezmo/voice-relay-android/compare/v0.41.4...v0.41.5) (2026-12-16)


### Bug Fixes

* dictation stopped on the lock screen goes to the clipboard, not to the paired computer ([#66](https://github.com/lperezmo/voice-relay-android/issues/66)) ([c12d6be](https://github.com/lperezmo/voice-relay-android/commit/c12d6beda80c394f906e919ce634629e224c099b))

## [0.41.4](https://github.com/lperezmo/voice-relay-android/compare/v0.41.3...v0.41.4) (2026-12-16)


### Bug Fixes

* a ringing timer can be stopped by voice or the power button for as long as it rings, and the fallback ringtone stops with its timer ([#64](https://github.com/lperezmo/voice-relay-android/issues/64)) ([ac89016](https://github.com/lperezmo/voice-relay-android/commit/ac89016aed11906c5e5d6e6515d8ff0872cd3387))

## [0.41.3](https://github.com/lperezmo/voice-relay-android/compare/v0.41.2...v0.41.3) (2026-12-16)


### Bug Fixes

* a silent connection no longer freezes the computer receiver, and a long send is not reported as failed ([#63](https://github.com/lperezmo/voice-relay-android/issues/63)) ([59c6c82](https://github.com/lperezmo/voice-relay-android/commit/59c6c82ed34a217f33a5b43b708c0a0274ae3d2e))

## [0.41.2](https://github.com/lperezmo/voice-relay-android/compare/v0.41.1...v0.41.2) (2026-12-16)


### Bug Fixes

* fail closed on computer receiver lock checks ([#61](https://github.com/lperezmo/voice-relay-android/issues/61)) ([f75c987](https://github.com/lperezmo/voice-relay-android/commit/f75c98776283083828452d0ee84509ced0ee8f1f))
* keep target and volume tracks open during gestures ([#60](https://github.com/lperezmo/voice-relay-android/issues/60)) ([76714ef](https://github.com/lperezmo/voice-relay-android/commit/76714ef8c5a702e09ff2ebd9a04edb79297d811b))

## [0.41.1](https://github.com/lperezmo/voice-relay-android/compare/v0.41.0...v0.41.1) (2026-12-16)


### Bug Fixes

* a screenshot that MediaStore did not publish is not reported as saved ([#62](https://github.com/lperezmo/voice-relay-android/issues/62)) ([e38222b](https://github.com/lperezmo/voice-relay-android/commit/e38222be9a37755d7e3a2edead03620e2bba0a0f))

# [0.41.0](https://github.com/lperezmo/voice-relay-android/compare/v0.40.0...v0.41.0) (2026-12-15)


### Features

* the Screenshot pill opens a V track with Save, PC and Claude stops ([#59](https://github.com/lperezmo/voice-relay-android/issues/59)) ([6f4e68a](https://github.com/lperezmo/voice-relay-android/commit/6f4e68ae4126cfd8219ea100d71dc97ab01eb354))

# [0.40.0](https://github.com/lperezmo/voice-relay-android/compare/v0.39.0...v0.40.0) (2026-12-15)


### Features

* a Screenshot pill that saves a screenshot with one tap, with no sound and no side buttons ([#58](https://github.com/lperezmo/voice-relay-android/issues/58)) ([245fb09](https://github.com/lperezmo/voice-relay-android/commit/245fb09d72796af465319cbf88b7a7cfaa0e55ac))

# [0.39.0](https://github.com/lperezmo/voice-relay-android/compare/v0.38.0...v0.39.0) (2026-12-14)


### Features

* type on a computer: dictation can be sent to a paired Linux computer and typed where its cursor is ([#57](https://github.com/lperezmo/voice-relay-android/issues/57)) ([2b7a7c8](https://github.com/lperezmo/voice-relay-android/commit/2b7a7c8ee7fd4e1dfc9ce2e6ce12d635e67178bb))

# [0.38.0](https://github.com/lperezmo/voice-relay-android/compare/v0.37.0...v0.38.0) (2026-12-13)


### Features

* tuck the button and its pills away as soon as the phone unlocks ([#56](https://github.com/lperezmo/voice-relay-android/issues/56)) ([e834f49](https://github.com/lperezmo/voice-relay-android/commit/e834f490b9405ca6580f4c2f2bd90e8ce70562b4))

# [0.37.0](https://github.com/lperezmo/voice-relay-android/compare/v0.36.0...v0.37.0) (2026-12-13)


### Features

* keep the button and its pills out, full size, on the lock screen ([#55](https://github.com/lperezmo/voice-relay-android/issues/55)) ([23b462f](https://github.com/lperezmo/voice-relay-android/commit/23b462fb9a73950e287ba67a8a95e83b086b4999))

# [0.36.0](https://github.com/lperezmo/voice-relay-android/compare/v0.35.0...v0.36.0) (2026-12-03)


### Features

* settings in four tabs, lock screen date labels, a Settings pill and a tucked tab that slides ([#54](https://github.com/lperezmo/voice-relay-android/issues/54)) ([0a3fd9d](https://github.com/lperezmo/voice-relay-android/commit/0a3fd9dcb276717f341ec842bfb1df32919afd6b))

# [0.35.0](https://github.com/lperezmo/voice-relay-android/compare/v0.34.0...v0.35.0) (2026-12-02)


### Features

* tuck away is on by default and a Hide pill over the button tucks it away, with the edge strip still there as a choice in Settings ([#53](https://github.com/lperezmo/voice-relay-android/issues/53)) ([2e0ebc3](https://github.com/lperezmo/voice-relay-android/commit/2e0ebc3d6c72c19aa961020f168743f45ed00501))

# [0.34.0](https://github.com/lperezmo/voice-relay-android/compare/v0.33.0...v0.34.0) (2026-12-02)


### Features

* the button and its pills can tuck away into a small tab on the screen edge, and a Say stop on the timer track sets a timer by voice without the phrase ([#52](https://github.com/lperezmo/voice-relay-android/issues/52)) ([41375f9](https://github.com/lperezmo/voice-relay-android/commit/41375f9f184d0ae23bb77a66abd5496e6389d061))

# [0.33.0](https://github.com/lperezmo/voice-relay-android/compare/v0.32.0...v0.33.0) (2026-12-01)


### Features

* a rotate dot next to the floating button holds the screen upright or sideways, or back to auto, after a short hold and a drag around the pills ([#51](https://github.com/lperezmo/voice-relay-android/issues/51)) ([dbee8bc](https://github.com/lperezmo/voice-relay-android/commit/dbee8bc25e4658d1de931cb32f1737bb270a91f9))

# [0.32.0](https://github.com/lperezmo/voice-relay-android/compare/v0.31.0...v0.32.0) (2026-11-27)


### Features

* a Glyph shape can flip the screen sideways or upright and hold it there, and another can set rotation back to auto ([#50](https://github.com/lperezmo/voice-relay-android/issues/50)) ([ecf1f6a](https://github.com/lperezmo/voice-relay-android/commit/ecf1f6afe8d7520350dc5b80a25f747005aa6f7e))

# [0.31.0](https://github.com/lperezmo/voice-relay-android/compare/v0.30.0...v0.31.0) (2026-11-27)


### Features

* a running timer can be renamed by typing (pencil) or by saying the name (microphone), next to its name in the timer list ([#49](https://github.com/lperezmo/voice-relay-android/issues/49)) ([abbaa27](https://github.com/lperezmo/voice-relay-android/commit/abbaa273757ea74cbdc65f1d823cf6b7060f5706))

# [0.30.0](https://github.com/lperezmo/voice-relay-android/compare/v0.29.0...v0.30.0) (2026-11-22)


### Features

* the timer pill is an upright tab, and a timer starts only with a V on its track, so it no longer starts by accident ([#48](https://github.com/lperezmo/voice-relay-android/issues/48)) ([8f1f6ad](https://github.com/lperezmo/voice-relay-android/commit/8f1f6adacbc44a7da0e8ea796c2a4f74b2b1ac91))

# [0.29.0](https://github.com/lperezmo/voice-relay-android/compare/v0.28.0...v0.29.0) (2026-11-22)


### Features

* saying "hey timer" while a timer rings stops it right away, with no recording and no Claude call ([#47](https://github.com/lperezmo/voice-relay-android/issues/47)) ([01d9c1a](https://github.com/lperezmo/voice-relay-android/commit/01d9c1a2cbadaac0a1764c674622c97eda5c30f2))

# [0.28.0](https://github.com/lperezmo/voice-relay-android/compare/v0.27.0...v0.28.0) (2026-11-22)


### Features

* "hey timer" can cancel a timer by voice ([#46](https://github.com/lperezmo/voice-relay-android/issues/46)) ([9ef0cda](https://github.com/lperezmo/voice-relay-android/commit/9ef0cda8119a818552283e0f29fdf7f8159449ed))

# [0.27.0](https://github.com/lperezmo/voice-relay-android/compare/v0.26.0...v0.27.0) (2026-11-22)


### Features

* the timer pill stands upright beside the mic and is on by default, and the ring around the button shows what Voice Relay heard and is doing ([#45](https://github.com/lperezmo/voice-relay-android/issues/45)) ([129acbc](https://github.com/lperezmo/voice-relay-android/commit/129acbc6073ef98a8dd329266a3f364a4e800838))

# [0.26.0](https://github.com/lperezmo/voice-relay-android/compare/v0.25.0...v0.26.0) (2026-11-22)


### Features

* a second wake phrase, "hey timer", that sets a timer by voice with Claude and answers out loud ([#44](https://github.com/lperezmo/voice-relay-android/issues/44)) ([1af6a74](https://github.com/lperezmo/voice-relay-android/commit/1af6a74a4526d94a633b850231ba39d4fea95d1f))

# [0.25.0](https://github.com/lperezmo/voice-relay-android/compare/v0.24.0...v0.25.0) (2026-11-22)


### Features

* a timer pill to start, see and stop kitchen timers from the floating button ([#43](https://github.com/lperezmo/voice-relay-android/issues/43)) ([8b01a22](https://github.com/lperezmo/voice-relay-android/commit/8b01a226db4cbcdc26c8a5fecef6386eea00c6e6))

# [0.24.0](https://github.com/lperezmo/voice-relay-android/compare/v0.23.1...v0.24.0) (2026-11-16)


### Features

* the Glyph canvas built in, and Ask the Page ([#42](https://github.com/lperezmo/voice-relay-android/issues/42)) ([dd5d6df](https://github.com/lperezmo/voice-relay-android/commit/dd5d6dfcdd406b9a2877cedca90f55844798f124))

## [0.23.1](https://github.com/lperezmo/voice-relay-android/compare/v0.23.0...v0.23.1) (2026-11-11)


### Bug Fixes

* release the build made with AGP 9.5.1, Gradle 9.6.1 and Kotlin 2.4.21 ([1e5d35d](https://github.com/lperezmo/voice-relay-android/commit/1e5d35dfc6f42e49354fb75fd818570b9b0ebe65)), closes [#39](https://github.com/lperezmo/voice-relay-android/issues/39) [#40](https://github.com/lperezmo/voice-relay-android/issues/40) [#41](https://github.com/lperezmo/voice-relay-android/issues/41)

# [0.23.0](https://github.com/lperezmo/voice-relay-android/compare/v0.22.0...v0.23.0) (2026-11-10)


### Bug Fixes

* dictation keeps your recording through cancels, crashes and a missing key ([#37](https://github.com/lperezmo/voice-relay-android/issues/37)) ([e749eca](https://github.com/lperezmo/voice-relay-android/commit/e749eca1123242338257dfb47b2cb5f8d8b6fd31))


### Features

* a settings screen in cards, matching Phone Relay ([#38](https://github.com/lperezmo/voice-relay-android/issues/38)) ([19a4ecf](https://github.com/lperezmo/voice-relay-android/commit/19a4ecfc3f96cbf96534af2bd96750f414da725a))

# [0.22.0](https://github.com/lperezmo/voice-relay-android/compare/v0.21.2...v0.22.0) (2026-11-10)


### Features

* remember the button's position, say when the wake word cannot hear, and test releases before tagging ([#34](https://github.com/lperezmo/voice-relay-android/issues/34)) ([23b98b5](https://github.com/lperezmo/voice-relay-android/commit/23b98b595bf70b2bb6e1a141bdaffbaecc3230d4))

## [0.21.2](https://github.com/lperezmo/voice-relay-android/compare/v0.21.1...v0.21.2) (2026-11-10)


### Bug Fixes

* the wake word starts Claude's voice mode again, and the floating buttons keep clear of it ([#32](https://github.com/lperezmo/voice-relay-android/issues/32)) ([759ac63](https://github.com/lperezmo/voice-relay-android/commit/759ac63520340a4a9f556e56cf141bbe08ae4e21))

## [0.21.1](https://github.com/lperezmo/voice-relay-android/compare/v0.21.0...v0.21.1) (2026-11-10)


### Bug Fixes

* a bad API key, a refused microphone or a full disk no longer crash or stall dictation ([#31](https://github.com/lperezmo/voice-relay-android/issues/31)) ([38aac82](https://github.com/lperezmo/voice-relay-android/commit/38aac8299dbba724b03c75070098604fad684f59))

# [0.21.0](https://github.com/lperezmo/voice-relay-android/compare/v0.20.0...v0.21.0) (2026-11-10)


### Features

* new launcher icon, teal theme and themed-icon support ([#30](https://github.com/lperezmo/voice-relay-android/issues/30)) ([05c9d15](https://github.com/lperezmo/voice-relay-android/commit/05c9d15df77efb22c2558bcbb26cbf336fa36dce))

# [0.20.0](https://github.com/lperezmo/voice-relay-android/compare/v0.19.0...v0.20.0) (2026-11-04)


### Features

* show or hide the floating buttons from a switch under Status ([#29](https://github.com/lperezmo/voice-relay-android/issues/29)) ([d308bc0](https://github.com/lperezmo/voice-relay-android/commit/d308bc0169e74b411c5ce8d63e9a660898fff994))

# [0.19.0](https://github.com/lperezmo/voice-relay-android/compare/v0.18.0...v0.19.0) (2026-11-03)


### Features

* hide the floating buttons from a Quick Settings tile, open Claude in voice mode, title-case pill labels ([#28](https://github.com/lperezmo/voice-relay-android/issues/28)) ([70b5295](https://github.com/lperezmo/voice-relay-android/commit/70b5295a251253a981eaec2fcfeac9548a41d51c))

# [0.18.0](https://github.com/lperezmo/voice-relay-android/compare/v0.17.0...v0.18.0) (2026-10-24)


### Features

* optional Claude cleanup and a paste-friendly vocabulary list ([#27](https://github.com/lperezmo/voice-relay-android/issues/27)) ([594d211](https://github.com/lperezmo/voice-relay-android/commit/594d2113df3d4ad07e42808345bb06981b9ab904))

# [0.17.0](https://github.com/lperezmo/voice-relay-android/compare/v0.16.1...v0.17.0) (2026-10-19)


### Features

* double-tap the idle button to start recording, so stray touches no longer start one ([#25](https://github.com/lperezmo/voice-relay-android/issues/25)) ([e0f01c2](https://github.com/lperezmo/voice-relay-android/commit/e0f01c2f462566118bec8259cbdd42e4806cf91b))

## [0.16.1](https://github.com/lperezmo/voice-relay-android/compare/v0.16.0...v0.16.1) (2026-10-06)


### Bug Fixes

* keep the dictate button reachable at the screen edges ([#23](https://github.com/lperezmo/voice-relay-android/issues/23)) ([127606f](https://github.com/lperezmo/voice-relay-android/commit/127606f9dbd527bc0387d1f8b7291fb30338748d))

# [0.16.0](https://github.com/lperezmo/voice-relay-android/compare/v0.15.0...v0.16.0) (2026-10-05)


### Features

* Glyph pill below the mic opens the shape canvas ([#22](https://github.com/lperezmo/voice-relay-android/issues/22)) ([4d0a8c8](https://github.com/lperezmo/voice-relay-android/commit/4d0a8c8408543383d3e2fb1ce01c322d859909e9))

# [0.15.0](https://github.com/lperezmo/voice-relay-android/compare/v0.14.0...v0.15.0) (2026-09-29)


### Features

* keep failed recordings on disk and confirm before discarding ([#21](https://github.com/lperezmo/voice-relay-android/issues/21)) ([32792ed](https://github.com/lperezmo/voice-relay-android/commit/32792ed9d74c475308753fa7df659f56880b499d))

# [0.14.0](https://github.com/lperezmo/voice-relay-android/compare/v0.13.0...v0.14.0) (2026-09-28)


### Features

* generate wake phrase pronunciations with AI ([#20](https://github.com/lperezmo/voice-relay-android/issues/20)) ([64d5e2c](https://github.com/lperezmo/voice-relay-android/commit/64d5e2c328d36795bb8e3bf7d89923af7535a6ff))

# [0.13.0](https://github.com/lperezmo/voice-relay-android/compare/v0.12.1...v0.13.0) (2026-09-28)


### Features

* choose your own wake phrase ([#19](https://github.com/lperezmo/voice-relay-android/issues/19)) ([f9c9529](https://github.com/lperezmo/voice-relay-android/commit/f9c95293d36f25c6bfe0c6ff224a98ab80ae9aa3))

## [0.12.1](https://github.com/lperezmo/voice-relay-android/compare/v0.12.0...v0.12.1) (2026-09-28)


### Bug Fixes

* ship a self-built sherpa-onnx library without espeak-ng ([#18](https://github.com/lperezmo/voice-relay-android/issues/18)) ([46bc11a](https://github.com/lperezmo/voice-relay-android/commit/46bc11a1bb9eba82f3580f884b44ffa69f1bfe99))

# [0.12.0](https://github.com/lperezmo/phone-whisper-android/compare/v0.11.1...v0.12.0) (2026-09-27)


### Features

* rename the app to Voice Relay ([7cb17c9](https://github.com/lperezmo/phone-whisper-android/commit/7cb17c91531d6f4ae6d3135e614897c743accf9b))

## [0.11.1](https://github.com/lperezmo/phone-whisper-android/compare/v0.11.0...v0.11.1) (2026-09-27)


### Bug Fixes

* auto-detect the dictation language by default ([a900811](https://github.com/lperezmo/phone-whisper-android/commit/a9008115b62a8d6f54755aab4487f49ebcc83c84))
* cap selection-menu grammar fixes at 10 a minute ([cedafc7](https://github.com/lperezmo/phone-whisper-android/commit/cedafc79a3ecc89d2d09577c3367cad9c292e97f))
* describe what the accessibility service actually reads ([892423f](https://github.com/lperezmo/phone-whisper-android/commit/892423f1bef34274728263933764f7c6cb713a53))
* show open-source licenses in the app and ship third-party notices ([41407c0](https://github.com/lperezmo/phone-whisper-android/commit/41407c0dcfe2c539d74859fa85dde4de83ec7d9f))

# [0.11.0](https://github.com/lperezmo/phone-whisper-android/compare/v0.10.1...v0.11.0) (2026-09-27)


### Features

* hands-free "hey claude" wake word that opens Claude's voice assistant ([92986a4](https://github.com/lperezmo/phone-whisper-android/commit/92986a4d859bffb32aadd0ab56bd173c21437553))

## [0.10.1](https://github.com/lperezmo/phone-whisper-android/compare/v0.10.0...v0.10.1) (2026-09-24)


### Bug Fixes

* keep the Medium and Loud pill when media volume changes ([2f7a178](https://github.com/lperezmo/phone-whisper-android/commit/2f7a178e95f9d55ce757fd65f578a01370d56fe3))

# [0.10.0](https://github.com/lperezmo/phone-whisper-android/compare/v0.9.0...v0.10.0) (2026-09-22)


### Features

* volume presets on a pill above the dictate button ([3f93c06](https://github.com/lperezmo/phone-whisper-android/commit/3f93c0610e063f508bffe9a31b7ca7f200303c3b))

# [0.9.0](https://github.com/lperezmo/phone-whisper-android/compare/v0.8.0...v0.9.0) (2026-09-20)


### Bug Fixes

* always bring the keyboard back after an arrow push ([bdcc333](https://github.com/lperezmo/phone-whisper-android/commit/bdcc33373ddf501705286b109057459e250bf2c9))
* long-press the pad switches keyboards directly ([8a4c4ff](https://github.com/lperezmo/phone-whisper-android/commit/8a4c4ff80ae9cf64e270488ed593c553151378a3))
* start the dictate button above the middle of the screen ([145924d](https://github.com/lperezmo/phone-whisper-android/commit/145924de5fd4274086f22900657f2f9073d25461))


### Features

* double-tap the knob to send Enter ([875159c](https://github.com/lperezmo/phone-whisper-android/commit/875159cac8ff2c6079530f3c1d4e3ca92b7dda9b))
* floating arrow joystick with its own arrows keyboard ([06e51eb](https://github.com/lperezmo/phone-whisper-android/commit/06e51eb8f911e25a231e4227d474a799aedaabb1))
* one key per push, and automatic keyboard switching ([e0e14dd](https://github.com/lperezmo/phone-whisper-android/commit/e0e14dd6d22766e174982c324c2948c95bfed3b7))

# [0.8.0](https://github.com/lperezmo/phone-whisper-android/compare/v0.7.0...v0.8.0) (2026-09-20)


### Features

* separate grammar-fix prompt, and keep the custom prompt safe ([20ff97a](https://github.com/lperezmo/phone-whisper-android/commit/20ff97a1579b920f7ef521890a85a12cb058249f))
* undo chip instead of a notice box ([c167461](https://github.com/lperezmo/phone-whisper-android/commit/c167461dc791045c536ad8c8f91721d4e0aada6e))

# [0.7.0](https://github.com/lperezmo/phone-whisper-android/compare/v0.6.0...v0.7.0) (2026-09-19)


### Features

* live transcription toggle (stream while talking) ([840cdbc](https://github.com/lperezmo/phone-whisper-android/commit/840cdbc9679aee7629e49ed53fe00ff0344014ca))
* type live words into the field while talking ([012eb38](https://github.com/lperezmo/phone-whisper-android/commit/012eb381a5ce4d3ff00568a70d5c0221b87ca8bf))

# [0.6.0](https://github.com/lperezmo/phone-whisper-android/compare/v0.5.0...v0.6.0) (2026-09-19)


### Features

* lock-screen limits, undo, usage counter, and more reliable insertion ([56c719b](https://github.com/lperezmo/phone-whisper-android/commit/56c719b8b9924dcb7a73c41f40493c71925dbbd4))

# [0.5.0](https://github.com/lperezmo/phone-whisper-android/compare/v0.4.0...v0.5.0) (2026-09-19)


### Features

* fix grammar of typed text, smaller uploads, and a shrunk APK ([7e8c6b9](https://github.com/lperezmo/phone-whisper-android/commit/7e8c6b90d3aab311dcf29090ec25c9f969ddd0d2))

# [0.4.0](https://github.com/lperezmo/phone-whisper-android/compare/v0.3.0...v0.4.0) (2026-09-19)


### Features

* OpenAI model settings, retry on failure, and hardened text insertion ([e1aa745](https://github.com/lperezmo/phone-whisper-android/commit/e1aa745ff62ff811bcfad313df1ad7df4b2ed0aa))
