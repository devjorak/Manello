"""Puts what notation.ily found in a score into the song of the app, as text events that MidiReader understands.

"@notes" has two letters for every note of the track: its voice, and how it is spelled (flats "b" and "B", sharps "#" and "x").
"@grace" names small notes, with the ticks to the beat they lean on. "@lengths" has the written ticks of notes that MIDI cuts short. "@mark" is a slur, a clef and so on:
kind, length in ticks, voice (0 for the whole staff), and a word. A trill with the word "above" starts on the upper note.
"""
import collections

import mido

import printed

ALTER = {-2: "B", -1: "b", 0: "-", 1: "#", 2: "x"}
SIGNS = {
    "staccato": "STACCATO", "accent": "ACCENT", "tenuto": "TENUTO", "staccatissimo": "STACCATISSIMO", "fermata": "FERMATA",
    "marcato": "MARCATO", "prall": "PRALL", "trill": "TRILL", "mordent": "MORDENT", "turn": "TURN",
}
LOUDNESS = {"fz": "sfz", "rf": "rfz", "sfp": "sfz", "pppp": "ppp", "ppppp": "ppp"}
KNOWN = {"ppp", "pp", "p", "mp", "mf", "f", "ff", "fff", "fp", "sf", "sfz", "rfz"}
# A grace note takes this part of its written length, says LilyPond.
GRACE = 9 / 40

Event = collections.namedtuple("Event", "kind staff voice beat grace rest")


def events(path):
    for line in path.read_text().splitlines():
        kind, _, _, staff, voice, main, grace, rest = (line.split("\t") + [""])[:8]
        yield Event(kind, int(staff), int(voice), float(main) * 4, float(grace) * 4, rest)


def describe(path, hands, per_beat, trill=""):
    """Marks for both hands, and voice, spelling and beat of every note. The hands are lists of (tick, message)."""
    found = list(events(path))
    tick = lambda beat: round(beat * per_beat)
    written = collections.defaultdict(list)
    for e in found:
        if e.kind == "N":
            pitch, alter, *_ = e.rest.split()
            written[tick(e.beat + e.grace * GRACE), int(pitch)].append((e, int(alter)))

    notes = [[(now, m.note) for now, m in hand if m.type == "note_on" and m.velocity] for hand in hands]
    matched = [[], []]
    hand_of = collections.defaultdict(collections.Counter)
    missed = 0
    for h in (0, 1):
        for now, pitch in notes[h]:
            hit = next((written[now + d, pitch] for d in (0, 1, -1, 2, -2) if written.get((now + d, pitch))), None)
            # The same key in both hands is written twice.
            if hit and len(hit) > 1:
                hit.sort(key=lambda w: -hand_of[w[0].staff][h])
            matched[h].append(hit.pop(0) if hit else None)
            missed += not hit and matched[h][-1] is None
            if matched[h][-1]:
                hand_of[matched[h][-1][0].staff][h] += 1
    # Many small notes in a row can be too long for their place, and LilyPond moves them and what follows.
    left = sorted((w for found_ in written.values() for w in found_), key=lambda w: (w[0].beat, w[0].grace))
    for h in (0, 1):
        for i, (now, pitch) in enumerate(notes[h]):
            if matched[h][i] is None:
                near = next((w for w in left if int(w[0].rest.split()[0]) == pitch and abs(tick(w[0].beat) - now) < (6 * per_beat if w[0].grace < 0 else per_beat / 3)), None)
                if near:
                    left.remove(near)
                    matched[h][i] = near
                    missed -= 1
    staff_hand = {s: c.most_common(1)[0][0] for s, c in hand_of.items()}
# With more than one staff for a hand, the app has to choose its own clefs.
    own = [[s for s in staff_hand if staff_hand[s] == h] for h in (0, 1)]

    # Voices that never come near each other can share a number.
    number = {}
    for h in (0, 1):
        places = collections.defaultdict(set)
        for w in matched[h]:
            if w:
                last = w[0].beat + float(w[0].rest.split()[2]) * 4
                places[w[0].voice].update(range(int(w[0].beat // 4), int(last // 4) + 2))
        taken = collections.defaultdict(set)
        for v, where in sorted(places.items(), key=lambda p: min(p[1])):
            n = min(range(1, 10), key=lambda n: len(taken[n] & where) * 100 + n)
            taken[n] |= where
            number[h, v] = n

    # MIDI cuts notes short before the same key is struck again, or for small notes. The sheet shows the full length.
    tied = {(tick(w[0].beat), int(w[0].rest.split()[0])): float(w[0].rest.split()[2]) * 4 for found_ in written.values() for w in found_ if w[0].grace == 0}
    lengths = {}
    for h in (0, 1):
        open_, now_ends = {}, {}
        for now, m in hands[h]:
            if m.type == "note_on" and m.velocity:
                open_.setdefault(m.note, []).append(id(m))
            elif open_.get(m.note):
                now_ends[open_[m.note].pop(0)] = now
        for m, w in zip((m for _, m in hands[h] if m.type == "note_on" and m.velocity), matched[h]):
            if w and w[0].grace == 0 and id(m) in now_ends:
                end = w[0].beat + float(w[0].rest.split()[2]) * 4
                # The rest of a tied note.
                while tick(end) < now_ends[id(m)] - per_beat / 20 and (tick(end), m.note) in tied:
                    end += tied[tick(end), m.note]
                if end > w[0].beat:
                    lengths[id(m)] = tick(end) - tick(w[0].beat)

    out = [[], []]
    spelling = {}
    for h in (0, 1):
        played = [m for _, m in hands[h] if m.type == "note_on" and m.velocity]
        for m, w in zip(played, matched[h]):
            if w:
                spelling[id(m)] = str(number[h, w[0].voice]) + ALTER[w[1]], tick(w[0].beat) if w[0].grace < 0 else None, lengths.get(id(m))

    marks = set()

    def mark(h, kind, start, end=None, voice=0, word=""):
        marks.add((h, tick(start), f"@mark {kind} {tick((end if end is not None else start) - start)} {voice} {word}".strip()))

    tuplets = collections.defaultdict(list)
    open_curves, open_wedges, high, pedal = {}, {}, {}, {}
    clefs = [None, None]
    slurs = set()
    for e in found:
        h = staff_hand.get(e.staff, 0)
        v = number.get((h, e.voice), 0)
        if e.kind in ("SLUR", "PHRASE"):
            key = e.kind, e.voice
            if e.rest == "-1":
                open_curves[key] = e.beat, h, v
            elif key in open_curves:
                start, h, v = open_curves.pop(key)
                if e.beat > start and (h, start, e.beat, v) not in slurs:
                    slurs.add((h, start, e.beat, v))
                    mark(h, "SLUR", start, e.beat, v)
        elif e.kind == "A" and e.rest in SIGNS and e.grace == 0:
            mark(h, SIGNS[e.rest], e.beat, voice=v, word=trill if e.rest == "trill" else "")
        elif e.kind == "TUPLET" and e.grace == 0:
            way, count, normal = e.rest.split()
            if way == "-1":
                tuplets[e.voice].append((e.beat, h, v, f"{count}:{normal}"))
            elif tuplets[e.voice]:
                start, h, v, ratio = tuplets[e.voice].pop()
                # A tuplet inside another one is left to the app.
                if e.beat > start and not tuplets[e.voice] and len(set(ratio.split(":"))) == 2:
                    mark(h, "TUPLET", start, e.beat, v, ratio)
        elif e.kind == "ROLL":
            mark(h, "ROLL", e.beat, voice=v)
        elif e.kind == "TRILL" and e.rest == "-1":
            mark(h, "TRILL", e.beat, voice=v, word=trill)
        elif e.kind in ("DYN", "LOUDER", "SOFTER"):
            open_ = open_wedges.pop(e.voice, None)
            if open_ and e.beat > open_[1]:
                mark(open_[2], open_[0], open_[1], e.beat)
            if e.kind != "DYN":
                if e.rest == "-1":
                    open_wedges[e.voice] = e.kind, e.beat, h
            else:
                word = LOUDNESS.get(e.rest, e.rest)
                if word in KNOWN:
                    mark(h, "LOUDNESS", e.beat, word=word)
        elif e.kind == "OTTAVA":
            if e.staff in high:
                start, shift = high.pop(e.staff)
                if e.beat > start:
                    mark(h, "OCTAVE", start, e.beat, word=shift)
                elif shift != "0" and e.rest != "0":
                    high[e.staff] = start, shift
            word = {"1": "8va", "-1": "8vb", "2": "15ma", "-2": "15mb"}.get(e.rest)
            if word:
                high.setdefault(e.staff, (e.beat, word))
        elif e.kind == "PED":
            if e.rest == "-1":
                pedal.setdefault(0, e.beat)
            elif 0 in pedal and e.beat > pedal[0]:
                mark(1, "PEDAL", pedal.pop(0), e.beat)
        elif e.kind == "WORDS" and e.rest:
            mark(0, "WORDS", e.beat, word=e.rest)
        elif e.kind == "CLEF" and len(own[h]) == 1 and e.staff in own[h] and e.rest[0] == "c":
            clef = "bass" if ".F" in e.rest else "treble"
            if clef != clefs[h]:
                clefs[h] = clef
                mark(h, "CLEF", e.beat, word=clef)

    extra, is_better = printed.read(path.parent.name, path.parent, found)
    if is_better:
        marks = {m for m in marks if m[2].split()[1] not in ("LOUDNESS", "LOUDER", "SOFTER")}
    for kind, h, start, end, word in extra:
        # Bars that are matched twice at a repeat say the same thing twice.
        if not (kind == "WORDS" and any(t.startswith("@mark WORDS") and abs(now - tick(start)) < 3 and t.split(" ", 4)[4:] == [word] for _, now, t in marks)):
            mark(h, kind, start, end, word=word)

    # The same loudness for both hands is written once, between the staves.
    for h, now, text in sorted(marks):
        shared = text.split()[1] in ("LOUDNESS", "LOUDER", "SOFTER")
        if h == 1 and shared and (0, now, text) in marks:
            continue
        out[h].append((now, text))
    return [[(now, mido.MetaMessage("text", text=text)) for now, text in hand] for hand in out], spelling, missed


def bars(path, end, per_beat):
    """Where the bars begin. MIDI files know no upbeat, and no bar that takes its time."""
    starts = {0} | {round(float(e.rest) * 4 * per_beat) for e in events(path) if e.kind == "BAR"}
    starts = sorted(s for s in starts if 0 <= s < end)
    runs = []
    for length in (b - a for a, b in zip(starts, starts[1:])):
        if runs and runs[-1][0] == length:
            runs[-1][1] += 1
        else:
            runs.append([length, 1])
    return mido.MetaMessage("text", text="@bars " + " ".join(f"{length}x{count}" for length, count in runs))


def names(hand, spelling):
    """The events that describe the notes of a hand, in the order in which they are struck."""
    text, small, long = "", [], []
    ends, open_ = {}, collections.defaultdict(list)
    for now, m in hand:
        if m.type == "note_on" and m.velocity:
            open_[m.note].append((now, id(m)))
        elif m.type in ("note_on", "note_off") and open_[m.note]:
            start, key = open_[m.note].pop(0)
            ends[key] = now - start
    for i, (now, m) in enumerate(e for e in hand if e[1].type == "note_on" and e[1].velocity):
        letters, beat, length = spelling.get(id(m), ("0?", None, None))
        text += letters
        if beat is not None and beat != now:
            small.append(f"{i}:{beat - now}")
        elif length and length != ends.get(id(m)):
            long.append(f"{i}:{length}")
    out = [(0, mido.MetaMessage("text", text="@notes " + text))]
    if small:
        out.append((0, mido.MetaMessage("text", text="@grace " + " ".join(small))))
    if long:
        out.append((0, mido.MetaMessage("text", text="@lengths " + " ".join(long))))
    return out
