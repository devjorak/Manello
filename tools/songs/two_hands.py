"""Turns an arrangement for three hands into one for two.

python two_hands.py in.mxl out.mxl [--thin beat,beat,...]

The tune on the top staff and the bass on the lowest one stay as they are. What the third hand plays goes to
the hand that can take it with what it has, chord by chord, and is left out where neither can. The app's checker
says where that is still too much; [--thin] takes notes out there, inner ones first.
"""
import copy
import sys
import xml.etree.ElementTree as xml
import zipfile

STEPS = {"C": 0, "D": 2, "E": 4, "F": 5, "G": 7, "A": 9, "B": 11}
SPAN = 12


def number(element, tag, usual=0.0):
    text = element.findtext(tag)
    return float(text) if text else usual


def pitch_of(note):
    p = note.find("pitch")
    if p is None:
        return None
    return STEPS[p.findtext("step")] + round(number(p, "alter")) + 12 * int(p.findtext("octave")) + 12


class Chord:
    """Notes that one voice strikes together, or a rest."""

    def __init__(self, notes, at, bar, beat, length):
        self.notes, self.at, self.bar, self.beat, self.length = notes, at, bar, beat, length
        self.staff = int(notes[0].findtext("staff") or 1)
        self.voice = notes[0].findtext("voice") or "1"
        self.is_grace = notes[0].find("grace") is not None
        self.hand = min(self.staff, 2)

    @property
    def pitches(self):
        return [p for p in map(pitch_of, self.notes) if p is not None]

    def struck(self):
        return [pitch_of(n) for n in self.notes if pitch_of(n) is not None and all(t.get("type") != "stop" for t in n.findall("tie"))]

    def keep(self, pitches):
        """Leaves only some of its notes, and nothing at all if none is left."""
        self.notes = [n for n in self.notes if pitch_of(n) in pitches]
        for i, n in enumerate(self.notes):
            mark = n.find("chord")
            if i == 0 and mark is not None:
                n.remove(mark)


def read(part):
    """All chords with their time in quarter notes, and the other things of every bar."""
    chords, others, starts, sizes = [], [], [], []
    divisions, beat, meter = 1.0, 0.0, 4.0
    for b, measure in enumerate(part.findall("measure")):
        at = longest = 0.0
        rest = []
        current = None
        for e in list(measure):
            if e.tag == "note":
                length = 0.0 if e.find("grace") is not None else number(e, "duration") / divisions
                if e.find("chord") is not None and current:
                    current.notes.append(e)
                    continue
                current = Chord([e], at, b, beat + at, length)
                chords.append(current)
                at += length
            elif e.tag in ("backup", "forward"):
                at += number(e, "duration") / divisions * (1 if e.tag == "forward" else -1)
            else:
                if e.tag == "attributes":
                    divisions = number(e, "divisions", divisions)
                    if e.find("time") is not None:
                        meter = 4 * number(e.find("time"), "beats") / number(e.find("time"), "beat-type")
                rest.append((at, e))
            longest = max(longest, at)
        others.append(rest)
        starts.append(beat)
        sizes.append(longest or meter)
        beat += sizes[-1]
    return chords, others, starts, sizes


def unfold(part):
    """Writes repeats out."""
    bars = part.findall("measure")
    signs = [[(e.find("repeat").get("direction") if e.find("repeat") is not None else None, e.find("ending").get("number") if e.find("ending") is not None and e.find("ending").get("type") == "start" else None,
               e.find("ending") is not None and e.find("ending").get("type") != "start") for e in m.findall("barline")] for m in bars]
    order, start, turn, i, inside, done = [], 0, 1, 0, None, set()
    while i < len(bars):
        for way, first, _ in signs[i]:
            if way == "forward" and start != i:
                start, turn = i, 1
            if first:
                inside = first
        plays = inside is None or str(turn) in inside.replace(" ", "").split(",")
        if plays:
            order.append(i)
        back = any(way == "backward" for way, _, _ in signs[i])
        if any(last for _, _, last in signs[i]):
            inside = None
        if back and plays and i not in done:
            done.add(i)
            i, turn = start, turn + 1
            continue
        if back and plays:
            start, turn = i + 1, 1
        i += 1
    for m in bars:
        part.remove(m)
    for k, i in enumerate(order):
        m = copy.deepcopy(bars[i])
        m.set("number", str(k + 1))
        for e in m.findall("barline"):
            for x in e.findall("repeat") + e.findall("ending"):
                e.remove(x)
        part.append(m)


def span(pitches):
    return max(pitches) - min(pitches) if pitches else 0


def fitting(base, more, room):
    """The notes of [more] that one hand can take with [base], nearest ones first."""
    out = []
    for p in sorted(set(more) - set(base), key=lambda p: min((abs(p - q) for q in base), default=0)):
        if span(base + out + [p]) <= SPAN and len(set(base + out)) < room:
            out.append(p)
    return out


def share_out(chords, bars, seconds):
    """Gives the notes of the third staff to the two hands."""
    own = {h: sorted((c for c in chords if c.staff == h and c.struck() and not c.is_grace), key=lambda c: c.beat) for h in (1, 2)}
    third = [c for c in chords if c.staff > 2]
    tied = {}

    def takes(hand, chord):
        """What [hand] could play of a chord."""
        want = chord.struck()
        if not want:
            return []
        now = [p for c in own[hand] if abs(c.beat - chord.beat) < 0.02 for p in c.pitches]
        if now:
            return fitting(now, want, 5)
        held = [p for c in own[hand] if c.beat < chord.beat - 0.02 and c.beat + c.length > chord.beat + 0.02 for p in c.pitches]
        if hand == 1 and held:
            # The tune must not be let go.
            return fitting([max(held)], want, 4)
        # There has to be time to come from the last notes and to get to the next ones.
        before = [c for c in own[hand] if c.beat < chord.beat - 0.02][-1:]
        after = [c for c in own[hand] if c.beat > chord.beat + 0.02][:1]
        got = fitting([], want, 5)
        for c in before + after:
            far = max(0, max(abs(p - q) for p in c.pitches for q in got or want) - SPAN)
            if abs(c.beat - chord.beat) * seconds < 0.09 + 0.014 * far:
                return []
        return got

    for b in range(bars):
        here = [c for c in third if c.bar == b and c.pitches]
        if not here:
            continue
        fits = {h: [takes(h, c) for c in here if c.struck() and not c.is_grace] for h in (1, 2)}
        score = {h: sum(len(f) for f in fits[h]) for h in (1, 2)}
        # The hand that rests takes the whole line.
        for h in (1, 2):
            if not any(c.bar == b for c in own[h]):
                score[h] += 3
        best = 1 if score[1] >= score[2] else 2
        for c in here:
            goes = {}
            for hand in (best, 3 - best):
                goes[hand] = takes(hand, c) if not c.is_grace else (c.struck() if hand == best else [])
            c.hand = best if len(goes[best]) * 1.5 >= len(goes[3 - best]) else 3 - best
            keep = list(goes[c.hand])
            for p in c.pitches:
                if p not in c.struck() and p in tied and abs(tied[p][1] - c.beat) < 0.05:
                    keep.append(p)
                    c.hand = tied[p][0]
            c.keep(keep)
            for p in c.pitches:
                tied[p] = (c.hand, c.beat + c.length)


def thin(chords, beats):
    """Takes one note, or one small thing, out of the way at each of these places."""
    for t in beats:
        # A tremolo gets slower first.
        shaken = {id(e): e for c in chords if c.beat - 0.05 <= t <= c.beat + c.length + 0.55 for n in c.notes for e in n.iter("tremolo") if int(e.text or 0) > 1}
        for e in shaken.values():
            e.text = str(int(e.text) - 1)
        if shaken:
            continue
        near = [c for c in chords if t - 0.55 <= c.beat <= t + 0.05 and c.struck()]
        extra = [c for c in near if c.staff > 2]
        if extra:
            for c in sorted(extra, key=lambda c: abs(c.beat - t))[:2]:
                c.keep([p for p in c.pitches if p not in c.struck()])
            continue
        big = [c for c in near if len(c.pitches) > 1]
        if not big:
            for c in [c for c in near if c.is_grace][:2]:
                c.notes = []
            continue
        c = min(big, key=lambda c: (round(abs(c.beat - t), 1), -len(c.pitches)))
        for c in [d for d in big if abs(d.beat - c.beat) < 0.02]:
            s = sorted(c.pitches)
            if len(s) > 2:
                s.pop(len(s) // 2)
            elif len(s) == 2:
                s = s[1:] if c.staff == 1 else s[:1]
            c.keep(s)


def untie(chords):
    """A tie needs a note at both of its ends."""
    starts, ends = set(), set()
    for c in chords:
        for n in c.notes:
            kinds = {t.get("type") for t in n.findall("tie")}
            if "start" in kinds:
                starts.add((c.hand, pitch_of(n), round((c.beat + c.length) * 24)))
            if "stop" in kinds:
                ends.add((c.hand, pitch_of(n), round(c.beat * 24)))
    for c in chords:
        for n in list(c.notes):
            for kind, known, at in (("start", ends, c.beat + c.length), ("stop", starts, c.beat)):
                if (c.hand, pitch_of(n), round(at * 24)) in known:
                    continue
                for t in [t for t in n.findall("tie") if t.get("type") == kind]:
                    n.remove(t)
                for box in n.findall("notations"):
                    for t in [t for t in box.findall("tied") if t.get("type") == kind]:
                        box.remove(t)


def write(part, chords, others, starts, sizes):
    grain = 480
    for b, measure in enumerate(part.findall("measure")):
        for e in list(measure):
            measure.remove(e)
        mine = [c for c in chords if c.bar == b and c.notes]
        for h in (1, 2):
            # A line of the third hand stands alone where this hand would only rest.
            if not any(c.staff == h and c.pitches for c in mine) and any(c.hand == h and c.staff > 2 and c.pitches for c in mine):
                mine = [c for c in mine if c.staff != h]
        mine = [c for c in mine if c.staff < 3 or c.pitches]
        for at, e in others[b]:
            staff = e.find("staff")
            if e.tag == "attributes":
                if e.find("divisions") is not None:
                    e.find("divisions").text = str(grain)
                if e.find("staves") is not None:
                    e.find("staves").text = "2"
                for c in [c for c in e if int(c.get("number") or 1) > 2]:
                    e.remove(c)
            if staff is not None and int(staff.text) > 2:
                sound = e.find("sound")
                if sound is None or sound.get("tempo") is None:
                    continue
                staff.text = "1"
            if e.tag == "barline" and at > 0.01:
                continue
            move(measure, at, grain)
            measure.append(e)
            move(measure, -at, grain)
        lines = {}
        for c in mine:
            lines.setdefault((c.hand, c.staff > 2, c.voice), []).append(c)
        for k, (key, line) in enumerate(sorted(lines.items())):
            at = 0.0
            for c in sorted(line, key=lambda c: c.beat):
                move(measure, c.at - at, grain)
                at = c.at + c.length
                for n in c.notes:
                    for tag, value in (("staff", c.hand), ("voice", (c.hand - 1) * 4 + 1 + sum(1 for other in sorted(lines) if other[0] == c.hand and other < key))):
                        if n.find(tag) is not None:
                            n.find(tag).text = str(value)
                    if n.find("duration") is not None:
                        n.find("duration").text = str(round(c.length * grain))
                    measure.append(n)
            move(measure, -at, grain)
        move(measure, sizes[b], grain)
        for at, e in others[b]:
            if e.tag == "barline" and at > 0.01:
                measure.append(e)


def move(measure, beats, grain):
    if abs(beats) > 1e-6:
        xml.SubElement(xml.SubElement(measure, "forward" if beats > 0 else "backup"), "duration").text = str(round(abs(beats) * grain))


def reduce(source, target, troubles=()):
    """[troubles] are lists of beats, one for every time the checker was asked."""
    with zipfile.ZipFile(source) as archive:
        name = next(n for n in archive.namelist() if n.endswith((".musicxml", ".xml")) and not n.startswith("META-INF"))
        root = xml.fromstring(archive.read(name))
    parts = root.findall("part")
    part = max(parts, key=lambda p: sum(1 for _ in p.iter("pitch")))
    for p in parts:
        if p is not part:
            root.remove(p)
            for s in [s for s in root.iter("score-part") if s.get("id") == p.get("id")]:
                root.find("part-list").remove(s)
    if any(True for _ in part.iter("repeat")):
        unfold(part)
    chords, others, starts, sizes = read(part)
    tempos = [float(s.get("tempo")) for s in part.iter("sound") if s.get("tempo")] or [100]
    share_out(chords, len(starts), 60 / max(tempos))
    for beats in troubles:
        thin(chords, beats)
        chords = [c for c in chords if c.notes]
    chords = [c for c in chords if c.notes]
    untie(chords)
    write(part, chords, others, starts, sizes)
    with zipfile.ZipFile(target, "w", zipfile.ZIP_DEFLATED) as archive:
        archive.writestr("score.musicxml", xml.tostring(root, encoding="utf-8"))


if __name__ == "__main__":
    lists = [[float(b) for b in a.split(",") if b] for a in sys.argv[4:]] if len(sys.argv) > 3 else []
    reduce(sys.argv[1], sys.argv[2], lists)
