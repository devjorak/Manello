# Songs of the app

1. Get the scores: `git clone https://github.com/MutopiaProject/MutopiaProject`. `catalog.tsv` names the folder of each piece.
2. Run `convert-ly -e` and then LilyPond 2.24 on each score, and put the MIDI file at `WORK/<id>/out.midi`.
3. `python tools/songs/pack.py WORK app/src/main/assets/songs` writes one track per hand, with the right tempo.
4. `./gradlew :core:plans` works out the fingering of every piece. It stops if a piece can't be played.

To add a piece, add a line to `catalog.tsv` and check its licence first. Editions marked NC (no commercial use) don't belong in an app on a store.
