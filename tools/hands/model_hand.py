"""Models, rigs and exports the piano hand in headless Blender.

    pip install bpy scikit-image scipy && python model_hand.py OUT_DIR STYLE

The shape is described by the bones inside it: tapered limbs that melt into each other.
That gives a clean surface, exact normals and exact joint weights. Millimetres, right hand seen
from above: x to the little finger, y away from the player, z up.
"""
import math, struct, sys, os
import numpy as np
import bpy
from scipy.spatial import cKDTree
from skimage.measure import marching_cubes

OUT = sys.argv[1]
os.makedirs(OUT, exist_ok=True)

# name, knuckle, heading in degrees from straight ahead, bone lengths, radii at each joint
FINGERS = [
    ("index", (-22.5, 87, 3.0), -6, (47, 29, 24), (8.6, 7.5, 6.5, 4.9)),
    ("middle", (-2.0, 92, 5.0), -1, (53, 34, 25), (8.8, 7.7, 6.6, 5.0)),
    ("ring", (17.0, 87, 3.0), 5, (49, 32, 25), (8.4, 7.3, 6.3, 4.8)),
    ("little", (33.0, 76, -1.0), 13, (38, 24, 22), (7.5, 6.3, 5.5, 4.2)),
]
THUMB = ("thumb", (-17.0, 17, -7.0), (-47, -33, -22), (47, 34, 28), (12.0, 9.8, 8.6, 6.6))


def step(p, heading, length, drop=0.0):
    a = math.radians(heading)
    return (p[0] + math.sin(a) * length, p[1] + math.cos(a) * length, p[2] - drop)


# Bones: 0 is the hand. Then three per finger, thumb first.
bones = [("hand", (0.0, 0.0, 0.0), (-2.0, 60.0, 0.0), -1)]
chains = []
name, p, headings, lengths, radii = THUMB
pts = [p]
for h, l, d in zip(headings, lengths, (4.0, 2.0, 1.0)):
    pts.append(step(pts[-1], h, l, d))
chains.append((name, pts, radii))
for name, p, heading, lengths, radii in FINGERS:
    pts = [p]
    for l, d in zip(lengths, (1.5, 2.0, 2.5)):
        pts.append(step(pts[-1], heading, l, d))
    chains.append((name, pts, radii))
for name, pts, _ in chains:
    for i in range(3):
        bones.append((f"{name}_{i + 1}", pts[i], pts[i + 1], 0 if i == 0 else len(bones) - 1))


def norm(q):
    return np.sqrt((q * q).sum(-1))


def ball(P, at, r):
    return norm(P - np.array(at, float)) - r


def limb(P, a, b, ra, rb, flat=1.0):
    """Distance to a tapered limb. [flat] below 1 makes it wider than it is thick."""
    a, b = np.array(a, float), np.array(b, float)
    d = b - a
    t = np.clip(((P - a) @ d) / (d @ d), 0, 1)
    q = P - (a + t[..., None] * d)
    q = q * np.array([1, 1, 1 / flat])
    return norm(q) - (ra + (rb - ra) * t)


def axes_of(a, b):
    """Along, side and up of a bone."""
    along = np.array(b, float) - np.array(a, float)
    along /= np.linalg.norm(along)
    side = np.cross(along, [0, 0, 1.0])
    side /= np.linalg.norm(side)
    return along, side, np.cross(side, along)


def block(P, a, b, wa, wb, thick, edge):
    """A bar with rounded edges from a to b, [wa] to [wb] wide to each side."""
    a, b = np.array(a, float), np.array(b, float)
    along, side, up = axes_of(a, b)
    half = np.linalg.norm(b - a) / 2
    q = P - (a + b) / 2
    x, y, z = q @ side, q @ along, q @ up
    w = wa + (wb - wa) * np.clip((y + half) / (2 * half), 0, 1)
    d = np.stack([np.abs(x) - (w - edge), np.abs(y) - (half - edge), np.abs(z) - (thick - edge)], -1)
    return norm(np.maximum(d, 0)) + np.minimum(d.max(-1), 0) - edge


def disc(P, at, axis, r, half, edge=0.8):
    axis = np.array(axis, float) / np.linalg.norm(axis)
    q = P - np.array(at, float)
    y = q @ axis
    x = np.sqrt(np.maximum((q * q).sum(-1) - y * y, 0))
    d = np.stack([x - (r - edge), np.abs(y) - (half - edge)], -1)
    return norm(np.maximum(d, 0)) + np.minimum(d.max(-1), 0) - edge


def ring(P, at, axis, r, thick):
    axis = np.array(axis, float) / np.linalg.norm(axis)
    q = P - np.array(at, float)
    y = q @ axis
    x = np.sqrt(np.maximum((q * q).sum(-1) - y * y, 0))
    return np.sqrt((x - r) ** 2 + y * y) - thick


def melt(a, b, k):
    h = np.clip(0.5 + 0.5 * (b - a) / k, 0, 1)
    return b + (a - b) * h - k * h * (1 - h)


# ---- Hands of flesh -----------------------------------------------------------------------------
class Flesh:
    """A hand with skin. The styles below only change what makes them different."""

    triangles = 11000
    rigid = False
    # Thickness of fingers at root, both joints and tip, against the slim hand.
    thick = (1.0, 1.0, 1.0, 1.0)
    broad = 1.0
    tendons = 1.0
    knuckles = 1.0
    nail_width, nail_length, nail_ahead = 0.80, 1.50, -0.85
    arm = (19.0, 36.0)
    fork = 6

    def __init__(self):
        # The thumb is full already, so puffy hands add less to it.
        self.chains = [(n, p, tuple(a * (1 + (b - 1) * (0.7 if n == "thumb" and b > 1 else 1)) for a, b in zip(r, self.thick))) for n, p, r in chains]

    def finger(self, P, c):
        # The last bone ends inside the pad, so that the fingertip surface is at its end.
        _, pts, r = self.chains[c]
        if c == 0:
            return self.thumb(P, pts, r)
        d = np.array(pts[3], float) - np.array(pts[2], float)
        end = np.array(pts[3], float) - d / np.linalg.norm(d) * r[3]
        f = limb(P, pts[0], pts[1], r[0], r[1] * 0.93, 0.96)
        f = melt(f, limb(P, pts[1], pts[2], r[1] * 0.94, r[2] * 0.93, 0.94), 2.6)
        f = melt(f, limb(P, pts[2], end, r[2] * 0.94, r[3], 0.88), 2.2)
        # The soft pad under the tip.
        return melt(f, ball(P, end - d / np.linalg.norm(d) * r[3] * 0.9 - [0, 0, r[3] * 0.35], r[3] * 0.93), 3.0)

    def thumb(self, P, pts, r):
        """Fuller than a finger, with a waist behind the last joint and a broad tip."""
        d = np.array(pts[3], float) - np.array(pts[2], float)
        d /= np.linalg.norm(d)
        end = np.array(pts[3], float) - d * r[3]
        f = limb(P, pts[0], pts[1], r[0], r[1], 0.94)
        f = melt(f, limb(P, pts[1], pts[2], r[1] * 0.98, r[2] * 0.96, 0.95), 5.0)
        f = melt(f, limb(P, pts[2], end, r[2] * 0.95, r[3] * 1.02, 0.84), 4.0)
        return melt(f, ball(P, end - d * r[3] * 1.0 - [0, 0, r[3] * 0.22], r[3] * 1.06), 4.0)

    def nail(self, P, c):
        _, pts, r = self.chains[c]
        along, side, up = axes_of(pts[-2], pts[-1])
        r = r[3]
        q = P - (np.array(pts[-1], float) + along * r * self.nail_ahead + up * r * 0.80)
        y = q @ along / (r * self.nail_length)
        x = q @ side / (r * self.nail_width * self.almond(y))
        z = (q @ up) / (r * 0.42)
        return (np.sqrt((np.abs(x) ** 2.6 + np.abs(y) ** 2.6) ** (2 / 2.6) + z * z) - 1) * r * 0.42

    def almond(self, y):
        return 1.0

    def palm(self, P):
        b = self.broad
        roots = [(-10, 12, 0), (-3, 12, 1), (5, 11, 1), (12, 9, -1)]
        f = None
        for (_, k, *_), root, r in zip(FINGERS, roots, (10.0, 10.2, 9.8, 9.0)):
            one = limb(P, root, (k[0], k[1] - 3, k[2] - 3.5), 12.0 * b, (r - 0.9) * b, 0.86)
            f = one if f is None else melt(f, one, 9)
        # Ball of the thumb, heel of the hand, and the web between thumb and index finger.
        t = chains[0][1]
        f = melt(f, limb(P, (-8, 12, -9), (t[1][0] + 6, t[1][1] - 6, t[1][2] - 1), 14 * b, 10.0 * b), 13)
        f = melt(f, limb(P, (13, 16, -8), (30, 60, -6), 12 * b, 8 * b), 11)
        f = melt(f, limb(P, (-27, 40, -7), (-25, 68, -3), 9.5, 6.0, 0.7), 14)
        # A slim wrist that widens a little into the forearm.
        w, a = self.arm
        f = melt(f, limb(P, (0, 14, -3), (1, -14, -3), w + 1.5, w, 0.72), 14)
        f = melt(f, limb(P, (1, -14, -3), (7, -270, -3), w, a, 0.76), 16)
        # Knuckles and the tendons behind them.
        for _, k, *_ in FINGERS:
            k = np.array(k, float)
            f = melt(f, ball(P, k + [0, -3, 0.2], 8.2 * b * self.knuckles), 9)
            if self.tendons:
                f = melt(f, limb(P, k + [0, -6, 5.3 * b], (k[0] * 0.38, 26, 7.2 * b), 1.9 * self.tendons, 1.3 * self.tendons), 5.5)
        return f

    def skin(self, P):
        f = self.palm(P)
        parts = [self.finger(P, c) for c in range(5)]
        # Neighbouring fingers must not melt into each other, only into the palm.
        f = melt(f, parts[0], 8)
        base = f
        for part in parts[1:]:
            f = np.minimum(f, melt(base, part, self.fork))
        return f

    def first(self, P):
        """What gets the first extra colour."""
        return np.minimum.reduce([self.nail(P, c) for c in range(5)])

    def second(self, P):
        """What gets the second extra colour."""
        return None

    def surface(self, P):
        parts = [self.skin(P), self.first(P), self.second(P)]
        return np.minimum.reduce([p for p in parts if p is not None])

    def layers(self):
        """The surfaces with the colour of each: 0 the hand, 1 and -1 the extra colours."""
        probe = np.zeros((1, 3))
        return [(self.skin, 0)] + [(f, c) for f, c in ((self.first, 1), (self.second, -1)) if f(probe) is not None]


class Slim(Flesh):
    pass


class Strong(Flesh):
    thick = (1.17, 1.19, 1.20, 1.20)
    broad = 1.13
    tendons = 1.35
    knuckles = 1.06
    nail_length = 1.15
    arm = (23.0, 42.0)


class Glam(Flesh):
    """Long almond nails, two rings and a bracelet."""

    triangles = 13000
    thick = (0.97, 0.95, 0.94, 0.92)
    tendons = 0.7
    nail_width, nail_length, nail_ahead = 0.86, 2.9, 0.75

    def almond(self, y):
        return np.where(y > -0.1, 1 - 0.62 * np.clip(y + 0.1, 0, 1.1) ** 1.6, 1.0)

    def second(self, P):
        out = []
        for c, r in ((3, 1.0), (1, 0.9)):
            _, pts, radii = self.chains[c]
            a, b = np.array(pts[0], float), np.array(pts[1], float)
            along, side, up = axes_of(a, b)
            at = a + (b - a) * 0.62
            out.append(ring(P, at, b - a, radii[0] * 0.98 * (1 if c == 3 else 0.97), 1.25 * r))
            if c == 3:
                out.append(ball(P, at + up * (radii[0] + 1.2), 3.0))
        q = (P - np.array([1.0, -20, -3])) * np.array([1, 1, 1 / 0.76])
        out.append(np.sqrt((np.sqrt(q[..., 0] ** 2 + q[..., 2] ** 2) - 22.6) ** 2 + q[..., 1] ** 2) - 1.9)
        out.append(np.sqrt((np.sqrt(q[..., 0] ** 2 + q[..., 2] ** 2) - 23.0) ** 2 + (q[..., 1] + 6) ** 2) - 1.4)
        return np.minimum.reduce(out)


class Ghoul(Flesh):
    """Bony and pale, with black claws. An iron shackle sits on the wrist, and its chain is broken."""

    triangles = 15000
    thick = (0.97, 0.95, 0.94, 0.88)
    broad = 0.97
    tendons = 1.35
    knuckles = 1.05
    nail_width, nail_length, nail_ahead = 0.88, 2.05, -0.2
    arm = (18.0, 33.0)
    links = [(17, -25, 13), (27, -33, 11), (35, -44, 7), (39, -57, 3), (40, -71, 0)]

    def almond(self, y):
        return np.where(y > -0.1, 1 - 0.78 * np.clip(y + 0.1, 0, 1.1) ** 1.35, 1.0)

    def cuff(self, P, a, b, r, thick):
        """A flat iron band around the wrist, from a to b."""
        q = (P - np.array([1.0, 0, -3])) * np.array([1, 1, 1 / 0.8])
        d = np.stack([np.abs(np.sqrt(q[..., 0] ** 2 + q[..., 2] ** 2) - r) - (thick - 0.7), np.abs(P[..., 1] - (a + b) / 2) - (abs(a - b) / 2 - 0.7)], -1)
        return norm(np.maximum(d, 0)) + np.minimum(d.max(-1), 0) - 0.7

    def link(self, P, a, b, flat, gap):
        """One link of the chain from a to b, lying or standing. A broken one has a gap."""
        a, b = np.array(a, float), np.array(b, float)
        along, side, up = axes_of(a, b)
        half = np.linalg.norm(b - a) / 2
        q = P - (a + b) / 2
        if not flat:
            side, up = up, side
        x, y, z = q @ side, q @ along, q @ up
        y2 = np.maximum(np.abs(y) - half * 0.62, 0)
        d = np.sqrt((np.sqrt(x * x + y2 * y2) - 4.1) ** 2 + z * z) - 1.55
        return np.maximum(d, 2.6 - norm(np.stack([x - 4.1, y - 1.0], -1))) if gap else d

    def second(self, P):
        out = [self.cuff(P, -3, -23, 21.6, 1.9), self.cuff(P, -2.5, -6.5, 22.6, 2.2), self.cuff(P, -19.5, -23.5, 22.6, 2.2)]
        # Rivets, the hinge, and the eye that holds the chain.
        for a in (-0.9, -0.3, 0.3, 0.9):
            out.append(ball(P, (1 + math.sin(a) * 23.2, -13, -3 + math.cos(a) * 23.2 * 0.8), 2.1))
        out.append(limb(P, (-21.5, -5, 3), (-21.5, -21, 3), 3.0, 3.0))
        out.append(ring(P, (12, -24.5, 14), (1, 0.2, 0.3), 4.0, 1.6))
        for i in range(len(self.links) - 1):
            a, b = np.array(self.links[i], float), np.array(self.links[i + 1], float)
            d = (b - a) / np.linalg.norm(b - a) * 1.5
            out.append(self.link(P, a - d, b + d, i % 2 == 0, i == len(self.links) - 2))
        return np.minimum.reduce(out)


class Anime(Flesh):
    """Smooth, pointed fingers without a wrinkle, out of a wide sleeve with a trim."""

    triangles = 9000
    thick = (0.98, 0.93, 0.87, 0.72)
    arm = (17.5, 22.0)
    broad = 0.94
    tendons = 0
    knuckles = 0.9
    fork = 4

    def sleeve(self, P, a, b, ra, rb):
        """An open tube, flatter than round."""
        f = limb(P, (1, a, -2), (4, b, -2), ra, rb, 0.78)
        return np.maximum(f, P[..., 1] - a)

    def first(self, P):
        rim = self.sleeve(P, -5, -270, 28.9, 49.9)
        return np.maximum(rim, np.minimum(np.abs(P[..., 1] + 9) - 2.6, np.abs(P[..., 1] + 17.5) - 1.7))

    def second(self, P):
        return self.sleeve(P, -4, -270, 28.0, 49.0)


class Cartoon(Flesh):
    """A slim white glove from the days of ink and paint: round tips, three darts, a soft rolled cuff, and a thin arm."""

    triangles = 13000
    thick = (0.98, 1.05, 1.14, 1.50)
    broad = 0.98
    tendons = 0
    knuckles = 0.35
    arm = (12.0, 16.0)
    fork = 4

    def palm(self, P):
        f = super().palm(P)
        f = melt(f, limb(P, (0, 28, 1), (4, 62, 2), 18, 22, 0.62), 10)
        # Slim at the wrist, so that the cuff stands out.
        f = -melt(-f, 15.5 + 0.95 * np.maximum(P[..., 1] - 7, 0) - np.abs(P[..., 0] - 1), 5)
        # The cuff is a roll of cloth with soft folds.
        q = (P - np.array([1.0, -1.5, -3])) * np.array([1, 1, 1 / 0.84])
        angle = np.arctan2(q[..., 2], q[..., 0])
        around = np.sqrt(q[..., 0] ** 2 + q[..., 2] ** 2)
        cuff = np.sqrt((around - 17.5) ** 2 + (q[..., 1] * 0.86) ** 2) - (7.4 + 0.45 * np.cos(angle * 9))
        return np.maximum(np.minimum(f, cuff), -11.0 - P[..., 1])

    def first(self, P):
        out = []
        for a, b in (((-14, 38), (-18.5, 77)), ((-0.5, 36), (-1.5, 82)), ((12.5, 37), (15.5, 77))):
            # Each dart lies just on the back of the glove, and gets thin towards the wrist.
            out.append(np.maximum(limb(P, (*a, 14), (*b, 14), 0.75, 1.75, 8.0), self.palm(P) - 0.8))
        return np.minimum.reduce(out)

    def second(self, P):
        return np.maximum(limb(P, (1, 0, -3), (6, -270, -3), 9.0, 13.5, 0.85), P[..., 1] + 4)


def ragged(angle, teeth, seed):
    """An edge torn into points of different length, from 0 to 1 around a wrist."""
    x = (angle / (2 * np.pi) + 0.5) * teeth
    i = np.floor(x)
    size = lambda k: 0.45 + 0.55 * np.abs(np.sin((k % teeth) * 12.9898 + seed))
    return (1 - np.abs(2 * (x - i) - 1)) * size(i)


class Cat(Flesh):
    """The slender paw of a cat from an animated film: sharp little claws, tabby stripes that fade out, and a ruff at the wrist."""

    triangles = 24000
    thick = (1.02, 1.05, 1.12, 1.42)
    broad = 1.0
    tendons = 0
    knuckles = 0.5
    arm = (17.0, 31.0)
    fork = 4

    def palm(self, P):
        return melt(super().palm(P), limb(P, (0, 28, 1), (4, 62, 2), 18, 21, 0.62), 10)

    def first(self, P):
        out = []
        for c in range(5):
            _, pts, r = self.chains[c]
            along, side, up = axes_of(pts[-2], pts[-1])
            tip = np.array(pts[-1], float)
            # A claw comes out of the fur and curves down.
            bow = [tip + along * (r[3] * 0.1) + up * r[3] * 0.66, tip + along * (r[3] + 1.4) + up * r[3] * 0.62, tip + along * (r[3] + 5.0) + up * r[3] * 0.30]
            if c == 0:
                bow[1:] = [bow[1] + (0, 0, 1.6), bow[2] + (0, 0, 4.2)]
            out.append(np.minimum(limb(P, bow[0], bow[1], 2.5, 1.9), limb(P, bow[1], bow[2], 1.9, 0.35)))
        # The ruff: two layers of pointed locks that lie towards the hand.
        q = (P - np.array([1.0, 0, -3])) * np.array([1, 1, 1 / 0.80])
        angle = np.arctan2(q[..., 2], q[..., 0])
        around = np.sqrt(q[..., 0] ** 2 + q[..., 2] ** 2)
        for root, size, teeth, seed, r in ((-20, 32, 13, 1.0, 21.0), (-34, 32, 11, 4.0, 23.5), (-50, 32, 12, 2.2, 25.0)):
            lock = ragged(angle, teeth, seed)
            y = P[..., 1]
            t = np.clip((y - root) / size, 0, 1)
            shell = np.abs(around - (15.0 + (r - 15.0) * np.sqrt(t) + 2.2 * np.sin(t * np.pi) + 0.7 * np.sin(angle * teeth) * t)) - 1.7
            out.append(np.maximum(np.maximum(shell, (y - root - size * (0.52 + 0.48 * lock)) * 0.5), root - 10 - y))
        return np.minimum.reduce(out)

    def second(self, P):
        out = []
        x, y = P[..., 0] - 2, P[..., 1]
        # Stripes come from both sides and end in a point before the middle.
        for at, w, inner in ((58, 3.8, 6), (41, 4.0, 4), (24, 3.8, 7), (-72, 5.5, 3), (-94, 6, 5), (-116, 6.5, 3), (-144, 7, 5), (-174, 7, 3), (-204, 7, 5)):
            across = np.abs(x)
            bend = at + across * 0.42
            out.append(np.abs(y - bend) - w * np.clip((across - inner) / 13, 0, 1))
        out.append(np.abs(x) - np.where(y < -60, 2.4 * np.clip((-60 - y) / 40, 0, 1), -1))
        for c in range(1, 5):
            _, pts, _ = self.chains[c]
            a, b = np.array(pts[0], float), np.array(pts[1], float)
            along, side, up = axes_of(a, b)
            for t in (0.42, 0.78):
                q = P - (a + (b - a) * t)
                across = np.abs(q @ side)
                out.append(np.maximum(np.abs(q @ along + across * 0.3) - 2.3 * np.clip((across - 0.4) / 5, 0, 1), norm(q) - 14))
        return np.maximum(np.minimum.reduce(out), self.skin(P) - 0.28)


# ---- Hands of separate parts --------------------------------------------------------------------
class Parts:
    """A hand of hard pieces. Every piece moves with one bone."""

    rigid = True
    triangles = 15000

    def __init__(self):
        self.pieces = self.build()

    def all(self, P):
        return np.stack([f(P) for f, _, _ in self.pieces], -1)

    def surface(self, P, colour=None):
        out = None
        for f, _, c in self.pieces:
            if colour is None or c == colour:
                d = f(P)
                out = d if out is None else np.minimum(out, d)
        return out

    def layers(self):
        return [(lambda P, c=c: self.surface(P, c), c) for c in sorted({c for _, _, c in self.pieces}, key=lambda c: (abs(c), -c))]

    def bones(self, P, colour):
        """The bone of the nearest piece of that colour."""
        far = np.array([0.0 if c == colour else 1e6 for _, _, c in self.pieces])
        return np.array([b for _, b, _ in self.pieces])[(self.all(P) + far).argmin(-1)]


def between(a, b, u, v):
    """The stretch of a bone from [u] millimetres after its start to [v] before its end."""
    a, b = np.array(a, float), np.array(b, float)
    d = (b - a) / np.linalg.norm(b - a)
    return a + d * u, b - d * v


def lathe(P, a, b, profile, edge=0.7):
    """A turned piece from a to b. [profile] gives its radius for places from 0 to 1."""
    a, b = np.array(a, float), np.array(b, float)
    d = b - a
    size = np.linalg.norm(d)
    q = P - a
    y = q @ d / size
    around = norm(q - (y / size)[..., None] * d)
    d = np.stack([(around - profile(np.clip(y / size, 0, 1)) + edge) * 0.94, np.abs(y - size / 2) - size / 2 + edge], -1)
    return norm(np.maximum(d, 0)) + np.minimum(d.max(-1), 0) - edge


def cuff(P, root, front, r, flare, teeth, seed, depth, thick=1.0):
    """Torn cloth around the wrist. It opens towards the hand and falls in folds."""
    q = (P - np.array([1.5, 0, -3])) * np.array([1, 1, 1 / 0.76])
    y = P[..., 1]
    angle = np.arctan2(q[..., 2], q[..., 0])
    t = np.clip((y - root) / (front - root), 0, 1.2)
    wide = r + flare * t ** 1.6 + (0.5 + 1.9 * t) * np.sin(angle * 5 + seed) + 0.8 * t * np.sin(angle * 11 + seed * 2)
    shell = (np.abs(np.sqrt(q[..., 0] ** 2 + q[..., 2] ** 2) - wide) - thick) * 0.8
    return np.maximum(np.maximum(shell, (y - front + depth * ragged(angle, teeth, seed)) * 0.55), root - y)


class Robot(Parts):
    """An android from science fiction: slim shells over a dark frame, with light in the seams."""

    triangles = 19000

    def build(self):
        out = []

        def add(bone, colour, f, *args):
            out.append((lambda P: f(P, *args), bone, colour))

        def shell(P, a, b, wa, wb, thick, lift, edge):
            """A plate over the back of a finger, chamfered at both sides."""
            _, side, up = axes_of(a, b)
            f = block(P, a, b, wa, wb, thick, edge)
            q = P - np.array(a, float)
            return np.maximum(np.maximum(f, lift - q @ up), (np.abs(q @ side) + q @ up - (wa + thick) * 0.80) * 0.707)

        for c, (_, pts, r) in enumerate(chains):
            for j in range(3):
                bone = 1 + c * 3 + j
                w0, w1 = r[j] * 0.86, r[j + 1] * 0.84
                _, side, up = axes_of(pts[j], pts[j + 1])
                # The frame.
                a, b = between(pts[j], pts[j + 1], 1.0, 1.0 if j < 2 else 2.5)
                add(bone, -1, limb, a - up * 0.8, b - up * 0.8, w0 * 0.62, w1 * 0.62)
                # The shell on it. The last one closes around the fingertip.
                a, b = between(pts[j], pts[j + 1], 5.6 if j or c else 9, 4.6 if j < 2 else -0.6)
                if j < 2:
                    add(bone, 0, shell, a, b, w0, w1, r[j + 1] * 0.86, -r[j + 1] * 0.34, 1.5)
                else:
                    add(bone, 0, lathe, a, b, lambda t, w0=w0, w1=w1: w0 * (1 - 0.18 * t) * np.sqrt(np.clip(1 - np.clip((t - 0.55) / 0.52, 0, 1) ** 2.4, 0.02, 1)), 1.2)
                # A thin seam of light, and a hinge with a cap on either side.
                if j < 2:
                    s, e = between(a, b, 3.5, 4.5)
                    add(bone, 1, block, s + up * r[j + 1] * 0.86, e + up * r[j + 1] * 0.86, 0.85, 0.7, 0.8, 0.25)
                add(bone if j else 0, -1, disc, pts[j], side, r[j] * 0.56, r[j] * 0.80, 0.8)
                add(bone if j else 0, 0, disc, np.array(pts[j]) + side * r[j] * 0.80, side, r[j] * 0.40, 1.0, 0.5)
                add(bone if j else 0, 0, disc, np.array(pts[j]) - side * r[j] * 0.80, side, r[j] * 0.40, 1.0, 0.5)
        for i, (_, k, *_) in enumerate(FINGERS):
            # Four slim plates on the back of the hand. Light runs between them to the knuckles.
            root = [(-9.5, 24, 5), (-3, 22, 6.2), (4, 22, 6), (10.5, 23.5, 4.4)][i]
            a, b = between(root, (k[0], k[1], k[2] + 1.2), 0, 7.6)
            add(0, 0, block, a, b, 2.9, 7.6 - i * 0.35, 4.6, 1.6)
            a, b = between((root[0], root[1], root[2] - 6), (k[0], k[1], k[2] - 3.5), 0, 4)
            add(0, -1, limb, a, b, 4, 5.6 - i * 0.2)
            if i:
                k0 = FINGERS[i - 1][1]
                r0 = [(-9.5, 24, 5), (-3, 22, 6.2), (4, 22, 6)][i - 1]
                m0, m1 = [(np.array(u, float) + np.array(v, float)) / 2 for u, v in ((r0, root), (k0, k))]
                a, b = between(m0, m1, 14, 13)
                add(0, 1, limb, a - np.array([0, 0, 1.8]), b - np.array([0, 0, 1.8]), 0.9, 1.3)
        add(0, -1, limb, (-3, 24, -4), (4, 66, -4), 13, 21, 0.22)
        # The ball of the thumb, a core that glows on the back of the hand, and the wrist.
        add(0, 0, limb, (-12, 20, -7), (-23, 31, -8), 7.4, 6.2)
        add(0, 0, disc, (0.5, 17.5, 6), (0, 0.10, 1), 9.6, 4.2, 1.3)
        add(0, -1, disc, (0.5, 17.5, 7.0), (0, 0.10, 1), 6.6, 4.0, 0.6)
        add(0, 1, disc, (0.5, 17.5, 8.4), (0, 0.10, 1), 3.9, 3.4, 0.8)
        add(0, -1, limb, (0.5, 14, -2.5), (1, -20, -3), 10.0, 11.0, 0.86)
        for y in (3.5, -1.5, -6.5):
            add(0, 0 if y != -1.5 else 1, ring, (1, y, -2.8), (0, 1, 0), 11.6, 1.7 if y != -1.5 else 1.1)
        # The arm: a dark core, an armour of plates, and seams of light.
        core = lambda P: limb(P, (1, -14, -3), (6, -270, -3), 13.0, 25.0, 0.80)
        add(0, -1, core)

        def plate(P, y0, y1, grow, gap):
            f = limb(P, (1, -14, -3), (6, -270, -3), 13.0 + grow, 25.0 + grow, 0.80)
            y = P[..., 1]
            slope = y - np.abs(P[..., 0] - 2) * 0.35
            f = np.maximum(f, np.maximum(slope - y0, y1 - slope) * 0.9)
            return np.maximum(f, gap - np.abs(P[..., 0] - 1.5 - (-y - 14) * 0.02))

        for y0, y1, grow, gap in ((-15, -52, 3.6, 0), (-56, -120, 4.6, 1.9), (-124, -200, 5.0, 1.9), (-204, -262, 5.4, 1.9)):
            add(0, 0, plate, y0, y1, grow, gap)
        add(0, 1, lambda P: np.maximum(np.maximum(core(P) - 2.2, np.abs(P[..., 0] - 1.5 - (-P[..., 1] - 14) * 0.02) - 1.0), P[..., 1] + 56))
        return out


class Skeleton(Parts):
    """Drawn like the bones of a musician who plays on after death: long, thin and pointed, in a torn cuff."""

    triangles = 19000

    def build(self):
        out = []

        def add(bone, colour, f, *args):
            out.append((lambda P: f(P, *args), bone, colour))

        def shaft(ra, rm, rb):
            """Slim in the middle, with a head at both ends that flares out late."""
            return lambda t: rm + np.where(t < 0.5, ra - rm, rb - rm) * np.abs(2 * t - 1) ** 3.2

        for c, (_, pts, r) in enumerate(chains):
            for j in range(3):
                k = 0.60 if c else 0.54
                ra, rb = r[j] * k, r[j + 1] * k
                if j < 2:
                    a, b = between(pts[j], pts[j + 1], 0.9 if j or c else 3, 0.9)
                    add(1 + c * 3 + j, 0, lathe, a, b, shaft(ra, min(ra, rb) * 0.60, rb * 1.04), 1.1)
                else:
                    # The last bone runs out in a point.
                    a, b = between(pts[j], pts[j + 1], 0.9, -1.6)
                    b = b + np.array([0, 0, 1.6 if c else 3.6])
                    add(1 + c * 3 + j, 0, lathe, a, b, lambda t, ra=ra: ra * (0.66 + 0.34 * np.clip(1 - t / 0.22, 0, 1) ** 2) * (1 - np.clip((t - 0.25) / 0.75, 0, 1) ** 1.5 * 0.86), 0.5)
        for i, (_, k, *_) in enumerate(FINGERS):
            root = [(-10.5, 15, 1), (-3.2, 16, 3), (4.4, 15.5, 2.6), (11.6, 13.5, 0.6)][i]
            a, b = between(root, k, 0, 0.9)
            add(0, 0, lathe, a, b, shaft(5.3, 3.0, [5.5, 5.6, 5.3, 4.7][i]), 1.4)
        # Smooth stones make the wrist.
        for x, y, z, rx, ry, rz in ((-12.5, 7, -1, 7.2, 8.6, 6.4), (-3, 8.5, 1.6, 6.6, 8.8, 7), (5.8, 8, 1.2, 6.4, 8.4, 6.6), (13.2, 5.5, -1, 6.2, 8.0, 6)):
            add(0, 0, lambda P, x=x, y=y, z=z, k=np.array([rx, ry, rz]): (norm((P - np.array([x, y, z], float)) / k) - 1) * k.min())
        add(0, 0, lathe, (-5, -4, -2), (-8, -36, -3), shaft(7, 4.4, 6), 1.2)
        add(0, 0, lathe, (9, -4, -2), (11, -36, -3), shaft(5.6, 3.6, 6), 1.2)
        # The cuff in two torn layers, and a dark sleeve that goes up the arm.
        add(0, 1, cuff, -34, 9, 15.5, 10.5, 9, 1.3, 13.0)
        add(0, 1, cuff, -40, -6, 17.0, 14.0, 8, 4.1, 15.0)
        add(0, -1, lambda P: np.maximum(limb(P, (1.5, -30, -3), (6, -270, -3), 14.6, 26.0, 0.76), P[..., 1] + 32))
        return out


STYLES = {"slim": Slim, "strong": Strong, "glam": Glam, "ghoul": Ghoul, "anime": Anime, "cartoon": Cartoon, "cat": Cat, "robot": Robot, "skeleton": Skeleton}
STYLE = sys.argv[2]
SKIN, NAIL = (0.86, 0.60, 0.46), (0.92, 0.66, 0.58)
PAINT = {
    "slim": (SKIN, NAIL, NAIL), "strong": (SKIN, NAIL, NAIL), "glam": (SKIN, (0.80, 0.02, 0.05), (0.9, 0.6, 0.2)), "anime": ((1, 0.80, 0.70), (1, 1, 1), (0.05, 0.09, 0.27)),
    "ghoul": ((0.86, 0.82, 0.85), (0.01, 0.01, 0.015), (0.12, 0.12, 0.14)),
    "cartoon": ((0.9, 0.9, 0.92), (0.1, 0.1, 0.14), (0.04, 0.04, 0.06)), "cat": ((1.0, 0.53, 0.2), (1, 0.95, 0.85), (0.7, 0.2, 0.05)),
    "robot": ((0.75, 0.8, 0.88), (0.1, 0.9, 1.0), (0.06, 0.07, 0.1)), "skeleton": ((0.95, 0.94, 0.90), (0.35, 0.06, 0.12), (0.02, 0.02, 0.03)),
}
shape = STYLES[STYLE]()
surface = shape.surface

CUT = -230.0
res = float(sys.argv[3]) if len(sys.argv) > 3 else 1.15
lo, hi = np.array([-104.0, CUT - 4, -40]), np.array([76.0, 226.0, 32])
axes = [np.arange(l, h, res) for l, h in zip(lo, hi)]
bpy.ops.wm.read_factory_settings(use_empty=True)
scene = bpy.context.scene
scene.unit_settings.scale_length = 0.001


def gradient(f, P, e=0.35):
    g = np.stack([f(P + d) - f(P - d) for d in np.eye(3) * e], -1)
    return g / np.maximum(np.linalg.norm(g, axis=-1, keepdims=True), 1e-9)


def sculpt(f):
    """The surface of [f] as even triangles."""
    grid = np.empty([len(a) for a in axes], np.float32)
    for i, x in enumerate(axes[0]):
        Y, Z = np.meshgrid(axes[1], axes[2], indexing="ij")
        grid[i] = f(np.stack([np.full_like(Y, x), Y, Z], -1))
    verts, faces, _, _ = marching_cubes(grid, 0.0, spacing=(res,) * 3)
    verts += lo
    corner = np.cross(verts[faces[:, 1]] - verts[faces[:, 0]], verts[faces[:, 2]] - verts[faces[:, 0]])
    if (corner * verts[faces].mean(1)).sum() < 0:  # Outward means the enclosed volume is positive.
        faces = faces[:, ::-1]
    return verts, faces


# Every colour is a surface of its own, so that the edge between two is as sharp as the screen.
layers = [(f, c, *sculpt(f)) for f, c in shape.layers()]
total = sum(len(l[3]) for l in layers)
Vs, Ns, Fs, Cs = [], [], [], []
for f, c, verts, faces in layers:
    # Blender turns the grid into clean topology.
    m = bpy.data.meshes.new("Layer")
    m.from_pydata(verts.tolist(), [], faces.tolist())
    o = bpy.data.objects.new("Layer", m)
    scene.collection.objects.link(o)
    bpy.context.view_layer.objects.active = o
    mod = o.modifiers.new("Reduce", "DECIMATE")
    mod.ratio = min(1.0, shape.triangles / total)
    bpy.ops.object.modifier_apply(modifier=mod.name)
    P = np.array([v.co[:] for v in o.data.vertices])
    n = gradient(f, P)
    P = P - np.clip(f(P), -0.6, 0.6)[:, None] * n  # Back onto the exact shape after the reduction.
    Fs.append(np.array([t.vertices[:] for t in (o.data.calc_loop_triangles() or o.data.loop_triangles)]) + sum(len(v) for v in Vs))
    Vs.append(P)
    Ns.append(gradient(f, P))
    Cs.append(np.full(len(P), c, float))
    bpy.data.objects.remove(o)
V, N, F, colour = np.concatenate(Vs), np.concatenate(Ns), np.concatenate(Fs), np.concatenate(Cs)
mesh = bpy.data.meshes.new("Hand")
mesh.from_pydata(V.tolist(), [], F.tolist())
hand = bpy.data.objects.new("Hand", mesh)
scene.collection.objects.link(hand)
mesh.shade_smooth()

# ---- Weights ------------------------------------------------------------------------------------
def ease(x):
    x = np.clip(x, 0, 1)
    return x * x * (3 - 2 * x)


def soft_weights():
    """Skin bends at the joints and is smooth everywhere else."""
    W = np.zeros((len(V), len(bones)))
    dist = np.stack([shape.finger(V, c) for c in range(5)], -1)
    owner = dist.argmin(-1)


    for c, (_, pts, r) in enumerate(shape.chains):
        own = np.exp(-np.clip(dist[:, c], 0, None) / 4.0)
        if c > 0:
            own = np.where(owner == c, own, 0)
        amounts = []
        for j in range(3):
            a, b = np.array(pts[j], float), np.array(pts[j + 1], float)
            d = (b - a) / np.linalg.norm(b - a)
            if j:
                before = np.array(pts[j], float) - np.array(pts[j - 1], float)
                d = d + before / np.linalg.norm(before)
                d /= np.linalg.norm(d)
            s = (V - a) @ d
            # A thumb bends softly. Its skin gives over a longer stretch.
            width = (r[j] * (1.7 if j == 0 else 1.0)) if c else r[j] * (2.6, 1.7, 1.35)[j]
            amounts.append(ease((s + width) / (2 * width)))
        # Past the first joint, everything belongs to the finger, also the nail that stands proud of it.
        first = np.maximum(amounts[0] * own, np.where(owner == c, amounts[1], 0))
        W[:, 1 + c * 3] = first * (1 - amounts[1])
        W[:, 2 + c * 3] = first * amounts[1] * (1 - amounts[2])
        W[:, 3 + c * 3] = first * amounts[1] * amounts[2]
    total = W[:, 1:].sum(-1)
    W[:, 1:] /= np.maximum(total, 1)[:, None]
    # Smooth over the surface so that no crease shows where fingers meet the palm.
    edges = np.array([e.vertices[:] for e in mesh.edges])
    free = np.clip(1 - total, 0, 1)
    W[:, 0] = 1 - W[:, 1:].sum(-1)
    near = (W[:, 0] > 0.02) & (W[:, 0] < 0.999)
    for _ in range(12):
        acc, n = np.zeros_like(W), np.zeros(len(V))
        for a, b in ((0, 1), (1, 0)):
            np.add.at(acc, edges[:, a], W[edges[:, b]])
            np.add.at(n, edges[:, a], 1)
        W = np.where(near[:, None], 0.5 * W + 0.5 * acc / n[:, None], W)
    return W


if shape.rigid:
    W = np.zeros((len(V), len(bones)))
    for c in set(colour):
        W[colour == c] = np.eye(len(bones))[shape.bones(V[colour == c], c)]
else:
    W = soft_weights()
    # What lies on the skin moves with the skin below it.
    base = colour == 0
    near, at = cKDTree(V[base]).query(V[~base], k=4)
    share = 1 / np.maximum(near, 0.05)
    W[~base] = (W[base][at] * (share / share.sum(-1, keepdims=True))[..., None]).sum(1)
order = np.argsort(-W, axis=1)[:, :4]
weights = np.take_along_axis(W, order, 1)
weights /= weights.sum(-1, keepdims=True)

# How enclosed a point is: darkens the gaps between the fingers.
probe = np.clip(surface(V + N * 7.0) / 7.0, 0, 1)

# ---- Rig ----------------------------------------------------------------------------------------
arm = bpy.data.armatures.new("HandRig")
rig = bpy.data.objects.new("HandRig", arm)
scene.collection.objects.link(rig)
bpy.context.view_layer.objects.active = rig
bpy.ops.object.mode_set(mode="EDIT")
made = []
for name, head, tail, parent in bones:
    b = arm.edit_bones.new(name)
    b.head, b.tail = head, tail
    if parent >= 0:
        b.parent = made[parent]
    made.append(b)
bpy.ops.object.mode_set(mode="OBJECT")
groups = [hand.vertex_groups.new(name=b[0]) for b in bones]
for i in range(len(V)):
    for k in range(4):
        if weights[i, k] > 0.004:
            groups[order[i, k]].add([i], float(weights[i, k]), "REPLACE")
hand.parent = rig
hand.modifiers.new("Rig", "ARMATURE").object = rig


def material(name, color, rough, subsurface):
    m = bpy.data.materials.new(name)
    if not m.node_tree:
        m.use_nodes = True
    s = next(n for n in m.node_tree.nodes if n.type == "BSDF_PRINCIPLED").inputs
    s["Base Color"].default_value = (*color, 1)
    s["Roughness"].default_value = rough
    s["Subsurface Weight"].default_value = subsurface
    s["Subsurface Radius"].default_value = (6, 2.2, 1.2)
    s["Subsurface Scale"].default_value = 1.0
    return m


for name, lit in zip(("Hand", "First", "Second"), PAINT[STYLE]):
    mesh.materials.append(material(name, lit, 0.3 if shape.rigid else 0.45, 0 if shape.rigid else 0.25))
for p in mesh.polygons:
    p.material_index = {0: 0, 1: 1, -1: 2}[int(colour[p.vertices[0]])]
bpy.ops.wm.save_as_mainfile(filepath=os.path.join(os.path.abspath(OUT), f"hand-{STYLE}.blend"))

# ---- For the app --------------------------------------------------------------------------------
tris = np.array([t.vertices[:] for t in (mesh.calc_loop_triangles() or mesh.loop_triangles)], np.uint16)
with open(os.path.join(OUT, f"hand-{STYLE}.bin"), "wb") as f:
    f.write(struct.pack("<4sIII", b"HND1", len(V), len(tris) * 3, len(bones)))
    for _, head, tail, parent in bones:
        f.write(struct.pack("<6fi", *head, *tail, parent))
    row = np.zeros(len(V), dtype=[("p", "<f4", 3), ("n", "i1", 4), ("b", "u1", 4), ("w", "u1", 4)])
    row["p"] = V
    row["n"][:, :3] = np.round(N * 127)
    row["n"][:, 3] = np.round(colour * 127)
    row["b"] = order
    q = np.floor(weights * 255).astype(int)
    q[:, 0] += 255 - q.sum(-1)
    row["w"] = q
    f.write(row.tobytes())
    f.write(np.round(probe * 255).astype(np.uint8).tobytes())
    f.write(b"\0" * (-len(V) % 4))
    f.write(tris.astype("<u2").tobytes())
print("exported", len(V), "vertices", len(tris), "triangles")
