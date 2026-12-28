"""Turns MIDI files made by LilyPond from Mutopia scores into the songs of the app.

pack.py FOLDER ASSETS_FOLDER      with FOLDER/<id>/out.midi and FOLDER/<id>/notation.tsv

Every piece becomes one track per hand, with the tempo from catalog.tsv.
"""
import pathlib
import sys

import mido

import notation

LEFT = ("down", "lower", "left", "bass", "lh", "mg", "izquierda", "two", "staffl")
RIGHT = ("up", "upper", "right", "treble", "rh", "md", "derecha", "one", "staffu")


def hand(track, others):
    name = track.name.lower().strip(": ")
    for part in reversed(name.split(":")):
        if part.startswith(LEFT):
            return 1
        if part.startswith(RIGHT):
            return 0
    pitch = average(track)
    return 0 if all(pitch >= average(o) for o in others) else 1


def average(track):
    pitches = [m.note for m in track if m.type == "note_on" and m.velocity]
    return sum(pitches) / len(pitches)


def absolute(track):
    now = 0
    for message in track:
        now += message.time
        yield now, message


def order(event):
    """At one moment, words come first, then keys go up, then keys go down."""
    now, message = event
    return now, 0 if message.is_meta else 2 if message.type == "note_on" and message.velocity > 0 else 1


def write(events, name):
    track = mido.MidiTrack([mido.MetaMessage("track_name", name=name)])
    last = 0
    for now, message in sorted(events, key=order):
        track.append(message.copy(time=now - last))
        last = now
    return track


def bass_first(events, ticks, spelling):
    """Nobody has a hand big enough for these chords. Pianists strike the low octave just before the beat."""
    starts = {}
    for now, m in events:
        if m.type == "note_on" and m.velocity:
            starts.setdefault(now, set()).add(m.note)
    low = {(now, note) for now, notes in starts.items() if len(notes) > 10 for note in sorted(notes)[:2]}
    for now, m in events:
        if m.type == "note_on" and m.velocity and (now, m.note) in low:
            spelling[id(m)] = spelling[id(m)][0], now
    return [(now - ticks if m.type == "note_on" and m.velocity and (now, m.note) in low else now, m) for now, m in events]


def repair_moonlight(hands, beat):
    """In this score the left hand joins the cadenza of bar 187 too early, and the right hand is a little early after it."""
    bar = 4 * beat
    right = [(now + 14 if now > 188 * bar else now, m) for now, m in hands[0]]
    run = 186 * bar + 1.2 * beat, 186 * bar + 3.2 * beat
    left = [(now + int(0.715 * beat) if run[0] < now < run[1] else now, m) for now, m in hands[1]]
    return [right, left]


def pack(source, target, title, tempo):
    song = mido.MidiFile(source)
    out = mido.MidiFile(type=1, ticks_per_beat=song.ticks_per_beat)
    played = [t for t in song.tracks if any(m.type == "note_on" for m in t)]
    meta = [
        (now, m) for t in song.tracks for now, m in absolute(t)
        if m.type in ("time_signature", "key_signature") or (m.type == "set_tempo" and tempo is None)
    ]
    if tempo is not None:
        meta.append((0, mido.MetaMessage("set_tempo", tempo=mido.bpm2tempo(tempo))))
    unique = {(now, str(m.copy(time=0))): (now, m) for now, m in meta}
    end = max(now for t in played for now, m in absolute(t) if m.type in ("note_on", "note_off"))
    lines = 0, notation.bars(source.parent / "notation.tsv", end, song.ticks_per_beat)
    out.tracks.append(write([lines, *unique.values()], title.encode("latin-1", "replace").decode("latin-1")))
    hands = [[], []]
    for t in played:
        h = hand(t, [o for o in played if o is not t])
        hands[h] += [(now, m.copy(channel=h)) for now, m in absolute(t) if m.type in ("note_on", "note_off")]
    hands = [[(now, m) for now, m in sorted(events, key=order)] for events in hands]
    marks, spelling, missed = notation.describe(source.parent / "notation.tsv", hands, song.ticks_per_beat)
    if source.parent.name == "rach-c-sharp-minor":
        early = bass_first(hands[0] + hands[1], song.ticks_per_beat // 4, spelling)
        hands = [[e for e in early if e[1].channel == h] for h in (0, 1)]
    if source.parent.name == "moonlight-3":
        hands = repair_moonlight(hands, song.ticks_per_beat)
    assert all(hands), f"{title}: one hand is empty"
    for h, name in enumerate(("Right hand", "Left hand")):
        events = sorted(hands[h], key=order)
        out.tracks.append(write(notation.names(events, spelling) + marks[h] + events, name))
    out.save(target)
    return out.length, missed


source, assets = map(pathlib.Path, sys.argv[1:])
rows = []
for line in (pathlib.Path(__file__).parent / "catalog.tsv").read_text().splitlines():
    if line.startswith("#"):
        continue
    key, section, title, composer, tempo, typesetter, licence, folder = line.split("\t")
    length, missed = pack(source / key / "out.midi", assets / f"{key}.mid", title, None if tempo == "-" else float(tempo))
    rows.append("\t".join((key, section, title, composer, typesetter, licence, folder)))
    print(f"{key:24}{length / 60:5.1f} min, {missed} notes without notation")
(assets / "index.tsv").write_text("\n".join(rows) + "\n")
