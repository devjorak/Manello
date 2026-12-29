"""Finds the words and loudness that printed.ily wrote down, and puts them where the MIDI part of the score plays them.

Many scores print more than they play. The MIDI part also plays repeats out, so every bar of it is matched with the printed bar that has the same notes.
"""
import collections
import re

LOUD = {"ffz", "sfp", "ppp", "pp", "p", "mp", "mf", "f", "ff", "fff", "fp", "sf", "sfz", "rfz", "fz", "rf"}
SAME = {"ffz": "sfz", "sfp": "fp", "r f": "rfz", "rf": "rfz", "fz p": "fp", "sffff": "sfz", "sfff": "sfz", "fz": "sfz", "pppp": "ppp", "ppppp": "ppp"}
# The composers' own tempo words, for editions that leave them out.
OPENING = {
    "moonlight-1": "Adagio sostenuto", "moonlight-2": "Allegretto", "moonlight-3": "Presto agitato", "rondo-alla-turca": "Allegretto", "gymnopedie-1": "Lent et douloureux",
    "gymnopedie-3": "Lent et grave", "nocturne-9-2": "Andante", "nocturne-9-1": "Larghetto", "nocturne-72": "Andante", "fantaisie-impromptu": "Allegro agitato",
    "blue-danube": "Tempo di Valse", "burgmuller-arabesque": "Allegro scherzando", "burgmuller-ballade": "Allegro con brio", "prelude-e-minor": "Largo", "prelude-c-minor": "Largo",
    "raindrop": "Sostenuto", "consolation-1": "Andante con moto", "pathetique-1": "Grave", "pathetique-2": "Adagio cantabile", "impromptu-2": "Allegro", "impromptu-3": "Andante",
    "impromptu-4": "Allegretto", "brahms-intermezzo": "Andante teneramente", "mendelssohn-gondola": "Allegretto tranquillo", "moment-musical-3": "Allegro moderato",
    "maple-leaf": "Tempo di marcia", "sonata-k545": "Allegro", "sonata-k331-theme": "Andante grazioso", "fantasia-d-minor": "Andante", "rach-c-sharp-minor": "Lento",
    "scriabin-etude": "Andante", "happy-farmer": "Frisch und munter", "nocturne-27-2": "Lento sostenuto",
}
OTHER_WORDS = {"Très luisant (Shinning)": "Très luisant", "Questionnez (Questioning)": "Questionnez"}


def bars(rows, main):
    """The bars of a score: where they start, and the notes in them."""
    starts = sorted({round(float(r[-1]) * 4, 4) for r in rows if r[0] == "BAR"} | {0.0})
    out = [(s, set()) for s in starts]
    for r in rows:
        if r[0] == "N" and float(r[main + 1]) == 0:
            beat = float(r[main]) * 4
            i = max(k for k, s in enumerate(starts) if s <= beat + 1e-3)
            out[i][1].add((round((beat - starts[i]) * 24), int(float(r[-1].split()[0]))))
    while out and not out[-1][1]:
        out.pop()
    return out


def match(played, printed):
    """For every bar that is played, the printed one. Mostly it is the next one, and after a repeat an earlier one."""
    def differ(a, b):
        return 1 - len(a & b) / len(a | b) if a or b else 0
    back = []
    costs = [differ(played[0][1], p[1]) + 0.02 * j for j, p in enumerate(printed)]
    for _, notes in played[1:]:
        best = min(range(len(costs)), key=costs.__getitem__)
        now, came = [], []
        for j, (_, there) in enumerate(printed):
            on = costs[j - 1] if j else 1e9
            jump = costs[best] + 0.7
            now.append(min(on, jump) + differ(notes, there))
            came.append(j - 1 if on <= jump else best)
        costs = now
        back.append(came)
    j = min(range(len(costs)), key=costs.__getitem__)
    total = costs[j]
    out = [j]
    for came in reversed(back):
        out.append(came[out[-1]])
    return out[::-1], total / len(played)


def split(text):
    """"p dolce" is a loudness and a word."""
    # Notes and accents drawn inside words, metronome numbers without their note, and an editor's translations.
    text = re.sub(r"[\d .,-]*(scripts|noteheads|flags|rests|accidentals)\.\S*|\(\s*=\s*\d+\)|\([^)]*of the[^)]*\)|\((Step|Wonder|From|On) [^)]*\)", " ", text)
    text = " ".join(text.replace("–", " ").replace("’", "'").split()).strip()
    text = OTHER_WORDS.get(text, text)
    text = SAME.get(text.strip("( )"), text)
    if text.startswith(("pedal.", "scripts.")) or re.fullmatch(r"(sempre )?pp", text) and text != "pp":
        return ("pp", text) if text == "sempre pp" else (None, None)
    if text.strip("() ") in LOUD:
        return SAME.get(text.strip("() "), text.strip("() ")), None
    if sum(c.isalpha() for c in text) < 3 and text not in ("m.s.", "m.d.", "m.s") or len(text) > 60 or text in ("più", "TEMA", "Coda", "con", "tempo"):
        return None, None
    first, _, rest = text.partition(" ")
    if first in LOUD and rest:
        return SAME.get(first, first), rest.strip()
    return None, {"descresc.": "decresc.", "m.s": "m.s.", "TRIO": "Trio", "( più p )": "più p", "a tempo.": "a tempo", "(a tempo)": "a tempo"}.get(text, text)


def read(key, folder, found):
    """Extra events for notation.py, in its own form, and whether the loudness it has is less than what is printed."""
    path = folder / "printed.tsv"
    if not path.exists():
        return [], False
    rows = [line.split("\t") for line in path.read_text().splitlines()]
    played = bars([(e.kind, e.staff, e.voice, e.beat / 4, e.grace, e.rest) for e in found], 3)
    choices = {}
    for score in {r[1] for r in rows}:
        mine = [r for r in rows if r[1] == score]
        printed = bars(mine, 4)
        if printed:
            choices[score] = (*match(played, printed), printed, mine)
    order, cost, printed, mine = min(choices.values(), key=lambda c: c[1])
    print(f"{key:24}printed bars differ by {cost:.3f}, {len(printed)} for {len(played)}")
    if cost > 0.35:
        return [], False
    place = lambda beat: max(k for k, b in enumerate(printed) if b[0] <= beat + 1e-3)
    here = collections.defaultdict(list)
    for i, j in enumerate(order):
        here[j].append(i)
    spots = lambda beat: [played[i][0] + beat - printed[place(beat)][0] for i in here[place(beat)]] if beat <= printed[-1][0] + 16 else []

    words, loud, open_ = set(), set(), {}
    # Which staff is the lower one is known from its notes.
    pitch = collections.defaultdict(list)
    for r in mine:
        if r[0] == "N":
            pitch[r[2]].append(float(r[6]))
    average = {s: sum(p) / len(p) for s, p in pitch.items()}
    lower = {s for s, a in average.items() if len(average) > 1 and a < sum(average.values()) / len(average)}
    for r in mine:
        kind, staff, voice, beat, text = r[0], int(r[2] in lower), r[3], float(r[4]) * 4, r[6]
        if kind in ("TEXT", "DYN"):
            level, word = split(text)
            if level:
                loud |= {("LOUDNESS", staff, at, at, level) for at in spots(beat)}
            if word:
                words |= {(at, at, word) for at in spots(beat)}
        elif kind == "TEMPO" and text.split("|")[2]:
            words |= {(at, at, re.sub(r"\s*\(\s*=\s*\d+\)|[ *]+$", "", text.split("|")[2])) for at in spots(beat)}
        elif kind in ("SPAN", "LOUDER", "SOFTER"):
            way, _, word = text.partition(" ")
            if way == "-1":
                if kind != "SPAN" and voice in open_ and beat > open_[voice][1]:
                    old, start, _ = open_.pop(voice)
                    loud |= {(old, staff, at, at + beat - start, "") for at in spots(start)}
                open_[voice if kind != "SPAN" else ("SPAN", voice)] = kind, beat, word
            else:
                hit = open_.pop(voice if kind != "SPAN" else ("SPAN", voice), None)
                if hit and beat > hit[1]:
                    if kind != "SPAN":
                        loud |= {(hit[0], staff, at, at + beat - hit[1], "") for at in spots(hit[1])}
                    elif sum(c.isalpha() for c in hit[2]) > 2:
                        words |= {(at, at + beat - hit[1], hit[2]) for at in spots(hit[1])}
        if kind == "DYN" and voice in open_:
            old, start, _ = open_.pop(voice)
            if beat > start:
                loud |= {(old, staff, at, at + beat - start, "") for at in spots(start)}
    if not any(at < 1 and word[0].isupper() for at, _, word in words) and key in OPENING and not any(e.kind == "WORDS" and e.beat < 1 for e in found):
        words.add((0.0, 0.0, OPENING[key]))
    had = sum(e.kind in ("DYN", "LOUDER", "SOFTER") for e in found)
    better = sum(1 for m in loud if m[0] == "LOUDNESS") > sum(e.kind == "DYN" for e in found) or not had and loud
    return [("WORDS", 0, a, b, w) for a, b, w in words] + (sorted(loud) if better else []), bool(better)
