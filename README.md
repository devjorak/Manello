# Manello

An Android piano app. Open a MIDI file or sheet music, and Manello shows falling notes, the score, and two hands on the keys with the finger to use for every note. If two hands can't play the piece, it says so and shows where.

## Run it

Open this folder in Android Studio, let it sync, and press Run. It needs a phone or emulator with Android 8.0 or newer.

## What it opens

- MIDI: `.mid`, `.midi`
- Sheet music: MusicXML (`.musicxml`, `.xml`, `.mxl`), which MuseScore, Sibelius, Finale and Dorico can export

It can't read notes from a PDF or a photo.

65 classical pieces come with the app. They are listed in `tools/songs/catalog.tsv`.

## Play along on a real piano

Connect a digital piano or MIDI keyboard to the phone with a USB cable. The app sounds the keys, and:

- in a song, "Wait for me" stops at each note until you play it. Notes, score and hands move with you. Choose "Practise left" or "Practise right" and the app plays the other hand.
- in "Play the piano", the hands copy what you play and show a finger for every key. The app picks that finger from the keys you played, because a MIDI cable does not carry which finger you used.

## Write sheet music by playing

In "Play the piano", tap "Write sheet music" and play on the screen or on a connected piano. The notes appear as you play, as long as you held them. The app hears the beat by itself, or you can switch on the metronome. "Longer notes" and "Shorter notes" write the same rhythm at double or half the note lengths. Saved music opens like any other piece, and "Send" shares it as MusicXML for MuseScore and other notation apps.

`Transcriber.kt` finds the beat, bars, key and note lengths. `MusicXmlWriter.kt` writes the file.

## Background

The button with the sliders changes the background picture and the background music. "Match the piece" shows the composer. Users can also pick their own photo and their own song. Background music plays on the first screen and in free play, and pauses in a piece.

## How it decides

- `core/.../Fingering.kt` searches for the easiest fingering. Every step must obey the physical limits in `Hands.kt`: how far each pair of fingers stretches, how fast a finger can repeat and how fast a hand can move.
- `Referee` in `Analysis.kt` replays the finished fingering and checks every limit again with separate code. The app only says "Possible" when that finds nothing wrong.
- When a chord is too wide, it tries rolling it. When that fails too, it tries bigger hands, then slower speeds, and tells you which one would work.

The limits were tuned on 48 scores and 30 recordings of concert pianists. They describe what trained hands can do, so "Possible" on a hard piece still means a lot of practice. Slides (glissandos) are not modelled and come out as too fast.

The comfort weights in `Hands.kt` were learned from about 6,800 finger numbers that editors printed in Mutopia scores, together with the scales and arpeggios of piano method books.

## Code

- `core`: plain Kotlin with no Android in it. File readers, fingering, score layout, hand movement and the sound mixer.
- `app`: the Android app, written with Jetpack Compose.

- `tools/hands`: models the hands in Blender without opening its window and writes `hand.bin`. Run `python model_hand.py OUT_DIR` with the `bpy`, `numpy` and `scikit-image` packages.
- `tools/pictures`: draws the concert hall, candlelight and moonlight pictures in Blender, and prepares the portraits of the composers.
- `tools/songs`: turns LilyPond's MIDI output into the songs of the app.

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
- Music: typeset by volunteers of the [Mutopia Project](https://www.mutopiaproject.org), mostly CC0, some CC BY and CC BY-SA. `tools/songs/catalog.tsv` names the typesetter and licence of every piece. The song files marked CC BY-SA stay under that licence.
- Music symbols: [Bravura](https://github.com/steinbergmedia/bravura) by Steinberg, [SIL Open Font License](app/src/main/assets/fonts/Bravura-OFL.txt)
- Portraits of composers: paintings, drawings and photographs in the public domain, from Wikimedia Commons. `tools/pictures/portraits.tsv` lists each one with its artist and page.
- Fingering costs: based on Parncutt, Sloboda, Clarke, Raekallio and Desain, "An Ergonomic Model of Keyboard Fingering for Melodic Fragments" (1997)
