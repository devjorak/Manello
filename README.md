# Himanade

An Android piano app. Open a MIDI file or sheet music, and Himanade shows falling notes, the score, and two hands on the keys with the finger to use for every note. If two hands can't play the piece, it says so and shows where.

## Run it

Open this folder in Android Studio, let it sync, and press Run. It needs a phone or emulator with Android 8.0 or newer.

## What it opens

- MIDI: `.mid`, `.midi`
- Sheet music: MusicXML (`.musicxml`, `.xml`, `.mxl`), which MuseScore, Sibelius, Finale and Dorico can export

It can't read notes from a PDF or a photo.

MIDI files that were played by hand get a clean score: the app finds the bars, the key and simple note lengths. What you hear stays exactly what is in the file, with its timing, loudness and pedal.

322 classical pieces come with the app, listed in `tools/songs/catalog.tsv`: the ballades, nocturnes and most études and preludes of Chopin, 13 numbers of The Nutcracker, sonatas, waltzes and ragtime, and the hardest of Liszt in their original versions. Another 26 are written out in `Demos.kt` and `Tunes.kt`: tunes in the public domain, and pop pieces made for this app.

Every piece also comes as "Easier" and "Easy", worked out by `Simplifier.kt`. Touch a falling note to give it another finger. The app checks that a hand can really do it and fits the other fingers around it.

The score is engraved like a printed one: ties and slurs, beams, voices, cue-sized grace notes, tuplets, trills, dynamics, hairpins, octave lines and pedal signs. `Engraver.kt` lays it out. The pieces of the app carry all of this from their scores, and `Ornaments.kt` plays their trills, turns and staccato dots. Your own MIDI files are never changed that way.

## Two kinds of sheet

"White paper" looks like print. "Animated" lies over the picture: lights jump from note to note in arcs (`Dance.kt`), played notes keep the colour of their tiles, and the names of the chords (`Chords.kt`) fly off as they sound. Both work beside the falling notes, on a page of their own that zooms with two fingers, and in videos.

The piano is the Steinway Model D that MuseScore plays, clean, in a small room.

## Pieces as they are written

Every piece opens at its original tempo: the composer's metronome mark where pianists follow it, or the usual concert speed. `core/.../Performance.kt` plays what the score prints: loudness and hairpins, accents, staccato, slurs, fermatas, "rit." and "a tempo". It also lets the melody sing above the other notes, and phrases breathe a little. How much is in `style.tsv` beside the songs. A MIDI file that you open keeps its own sound exactly.

"Build up the speed" repeats the music from 60%, a little faster each time, up to the original tempo.

The playing is that of a person: phrases grow and breathe, the tune comes a hair before what goes with it, chords don't land like a stamp, and repeats are softer. What a phrase takes in time it gives back, so the music keeps its meter. `Phrasing.kt` finds the phrases.

A connected piano can play the piece itself, with the same touch and with its own right pedal.

## Play along on a real piano

Connect a digital piano or MIDI keyboard to the phone with a USB cable, or by Bluetooth with the plug button. The right, middle and left pedals work, half pedalling too, and the pedal can be turned around for keyboards that send it the wrong way. The app can also play a piece on the connected piano. The app sounds the keys, and:

- in a piece, "Wait for me" stops at each note until you play it. Notes, score and hands move with you. Choose "Practise left" or "Practise right" and the app plays the other hand.
- in "Play the piano", the hands copy what you play and show a finger for every key. The app picks that finger from the keys you played, because a MIDI cable does not carry which finger you used.

## Write sheet music by playing

In "Play the piano", tap "Write sheet music" and play on the screen or on a connected piano. The notes appear as you play, as long as you held them. The app hears the beat by itself, or you can switch on the metronome. "Longer notes" and "Shorter notes" write the same rhythm at double or half the note lengths. Saved music opens like any other piece, and "Send" shares it as MusicXML for MuseScore and other notation apps.

`Transcriber.kt` finds the beat, bars, key and note lengths. `MusicXmlWriter.kt` writes the file.

## Hands, picture and music

The button with the brush opens four pages:

- Hands: nine kinds, from slim pianist hands to anime, cartoon, cat, robot, skeleton and ghoul hands, in many colours and with finishes such as glass, neon and galaxy. All of them share one skeleton, so they all play with the same fingers.
- Notes: six kinds of falling notes, from ornate baroque glass to neon, in 22 pairs of colours or any two that the user mixes, and with effects such as star dust, sparks and petals.
- Picture: "Match the piece" shows the composer. Users can also pick their own photo. Picked inside a piece, or with the button on its card in "Your music", a picture is for that piece only, and also its card. Picked on the first screen, it is for all pieces without one of their own.
- Music: a piece from the app or the user's own song, cut to the part they like. It plays on the first screen and in free play, and in pieces too if they want.

## Make a video

"Make a video" in the options of a piece films it for TikTok, Shorts and Reels (9:16), YouTube (16:9), Instagram posts (4:5) or a square, up to 1080p and 60 pictures a second. `VideoPicture.kt` draws the pictures, and `VideoMaker.kt` turns them and the piano into an MP4 on the phone itself.

## The watermark

The app writes its name on the picture of a piece and into videos until the user buys "Remove the watermark", a one-time purchase through Google Play Billing (`PlayShop.kt`). For this to work, create a one-time product with the id `remove_watermark` in the Play Console, set its price and activate it. Purchases can only be tried in a build that came from Play, such as one on the internal testing track, with your account as a licence tester. A debug or trial build without the product can switch the watermark on and off for free.

## The name

Himanade joins himig (Filipino, melody), mano (Italian, hand) and kanade (from the Japanese word for playing music). The icon shows all three on a piano. `appName` in `app/build.gradle.kts` holds the name. The code still carries the first working name, Manello, in its package names, which no user sees.

## How it decides

- `core/.../Fingering.kt` searches for the easiest fingering. Every step must obey the physical limits in `Hands.kt`: how far each pair of fingers stretches, how fast a finger can repeat and how fast a hand can move.
- `Referee` in `Analysis.kt` replays the finished fingering and checks every limit again with separate code. The app only says "Possible" when that finds nothing wrong.
- When a chord is too wide, it tries rolling it. When that fails too, it tries bigger hands, then slower speeds, and tells you which one would work.

The limits were tuned on 48 scores and 30 recordings of concert pianists. They describe what trained hands can do, so "Possible" on a hard piece still means a lot of practice. Slides (glissandos) are not modelled and come out as too fast.

The comfort weights in `Hands.kt` were learned from about 6,800 finger numbers that editors printed in Mutopia scores, together with the scales and arpeggios of piano method books.

## Code

- `core`: plain Kotlin with no Android in it. File readers, fingering, score layout, hand movement and the sound mixer.
- `app`: the Android app, written with Jetpack Compose.

- `tools/sounds`: turns the piano recordings into the files the app plays.
- `tools/hands`: models the hands in Blender without opening its window. `python model_hand.py OUT_DIR STYLE` writes `hand-STYLE.bin` for the app and `hand-STYLE.blend` to look at. It needs the `bpy`, `numpy` and `scikit-image` packages.
- `tools/icon`: renders the app icon in Blender.
- `tools/pictures`: draws the concert hall, candlelight and moonlight pictures in Blender, and prepares the portraits of the composers.
- `tools/songs`: turns LilyPond's MIDI output into the songs of the app.

`./gradlew :app:assembleTrial` makes an APK to try on a phone. It is much faster than a debug build, which Android runs without its usual speed-ups.

`./gradlew :core:test :app:testDebugUnitTest` runs the tests. The app tests also save pictures of every screen in `app/build/screens`.

## Put it on Google Play

1. In Android Studio choose Build, then Generate Signed App Bundle, and create an upload key. In the last step pick `beta` for the test tracks (a large watermark, nothing to buy) or `release` for the real app. Keep the key file and its passwords somewhere safe and never commit them.
2. Upload the `.aab` file in the Play Console.
3. For each update, raise `versionCode` in `app/build.gradle.kts`.

To sign from the command line instead, put a `keystore.properties` file in this folder with `storeFile`, `storePassword`, `keyAlias` and `keyPassword`, then run `./gradlew :app:bundleRelease`. Git ignores that file.

The app id is `com.himanade.piano`. It can't be changed after the first upload.

Play asks for a privacy policy link. [PRIVACY.md](PRIVACY.md) is written for that.

## Credits

- Piano sound: the grand piano of the [MuseScore General](https://packages.debian.org/sid/musescore-general-soundfont) sound set, MIT, with public domain recordings. `tools/sounds/pack.py` and `first.py` prepare the recordings
- Music: typeset by volunteers of the [Mutopia Project](https://www.mutopiaproject.org) and by [Noctave](https://noctavepiano.com), and from the public domain scores of [PDMX](https://zenodo.org/records/15571083), CC0, public domain, CC BY and CC BY-SA. `tools/songs/catalog.tsv` names the typesetter and licence of every piece. The song files marked CC BY-SA stay under that licence.
- Music symbols: [Bravura](https://github.com/steinbergmedia/bravura) by Steinberg, [SIL Open Font License](app/src/main/assets/fonts/Bravura-OFL.txt)
- Portraits of composers: paintings, drawings and photographs in the public domain, from Wikimedia Commons. `tools/pictures/portraits.tsv` lists each one with its artist and page.
- Fingering costs: based on Parncutt, Sloboda, Clarke, Raekallio and Desain, "An Ergonomic Model of Keyboard Fingering for Melodic Fragments" (1997)
