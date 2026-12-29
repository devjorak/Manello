# Songs of the app

1. Get the scores: `git clone https://github.com/MutopiaProject/MutopiaProject`. `catalog.tsv` names the folder of each piece.
2. Run `convert-ly -e` and then LilyPond 2.24 on each score, with `-dno-print-pages -dbackend=null -dinclude-settings=notation.ily`.
   Put the MIDI file at `WORK/<id>/out.midi` and the notation at `WORK/<id>/notation.tsv`.
   Then run it once more with `-dinclude-settings=printed.ily` and put `printed.tsv` beside them. It has the words and the loudness that a
   score prints but leaves out of its MIDI part. `printed.py` finds the bars they belong to, also where the MIDI part plays repeats out.
   Some scores don't play their repeats. Include `repeats.ily` too for fantasia-d-minor, fur-elise, gymnopedie-1, minuet-g,
   minuet-g-minor, musette, rondo-alla-turca and sonata-k545, and with `only-last` for pathetique-1 and moonlight-3.
   Some scores call `\articulate`, which changes note lengths and drops signs. Take that call out first.
   A score that exists as MusicXML goes to `WORK/<id>/score.mxl` instead.
3. `python tools/songs/pack.py WORK app/src/main/assets/songs` writes one track per hand, with the right tempo, and what the
   score prints around the notes (see `notation.py`).
   `pace.tsv` beside the songs says where a performer takes time, such as in a cadenza, and which wide chords begin with the bass.
   `MakePace.kt` finds the places.
4. `./gradlew :core:plans` works out the fingering of every piece. It stops if a piece can't be played.

The Nutcracker comes from arrangements for three hands. `two_hands.py` turns them into pieces for two, and the app's own checker says where to thin them out.

To add a piece, add a line to `catalog.tsv` and check its licence first. Editions marked NC (no commercial use) don't belong in an app on a store.
