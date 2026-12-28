# Manello

An Android piano app. Open a MIDI file or sheet music, and Manello shows falling notes, the score, and two hands on the keys with the finger to use for every note. If two hands can't play the piece, it says so and shows where.

## Run it

Open this folder in Android Studio, let it sync, and press Run. It needs a phone or emulator with Android 8.0 or newer.

## What it opens

- MIDI: `.mid`, `.midi`
- Sheet music: MusicXML (`.musicxml`, `.xml`, `.mxl`), which MuseScore, Sibelius, Finale and Dorico can export

It can't read notes from a PDF or a photo.

## How it decides

- `core/.../Fingering.kt` searches for the easiest fingering. Every step must obey the physical limits in `Hands.kt`: how far each pair of fingers stretches, how fast a finger can repeat and how fast a hand can move.
- `Referee` in `Analysis.kt` replays the finished fingering and checks every limit again with separate code. The app only says "Possible" when that finds nothing wrong.
- When a chord is too wide, it tries rolling it. When that fails too, it tries bigger hands, then slower speeds, and tells you which one would work.

The limits were tuned on 48 scores and 30 recordings of concert pianists. They describe what trained hands can do, so "Possible" on a hard piece still means a lot of practice. Slides (glissandos) are not modelled and come out as too fast.

## Code

- `core`: plain Kotlin with no Android in it. File readers, fingering, score layout, hand movement and the sound mixer.
- `app`: the Android app, written with Jetpack Compose.

`./gradlew :core:test :app:testDebugUnitTest` runs the tests. The app tests also save pictures of every screen in `app/build/screens`.

## Put it on Google Play

1. In Android Studio choose Build, then Generate Signed App Bundle, and create an upload key. Keep the key file and its passwords somewhere safe and never commit them.
2. Upload the `.aab` file in the Play Console.
3. For each update, raise `versionCode` in `app/build.gradle.kts`.

To sign from the command line instead, put a `keystore.properties` file in this folder with `storeFile`, `storePassword`, `keyAlias` and `keyPassword`, then run `./gradlew :app:bundleRelease`. Git ignores that file.

The app id is `com.manello.piano`. It can't be changed after the first upload.

Play asks for a privacy policy link. [PRIVACY.md](PRIVACY.md) is written for that.

## Credits

- Piano sound: [Salamander Grand Piano](https://sfzinstruments.github.io/pianos/salamander) by Alexander Holm, [CC BY 3.0](https://creativecommons.org/licenses/by/3.0/), shortened and mixed to mono by the app
- Music symbols: [Bravura](https://github.com/steinbergmedia/bravura) by Steinberg, [SIL Open Font License](app/src/main/assets/fonts/Bravura-OFL.txt)
- Fingering costs: based on Parncutt, Sloboda, Clarke, Raekallio and Desain, "An Ergonomic Model of Keyboard Fingering for Melodic Fragments" (1997)
