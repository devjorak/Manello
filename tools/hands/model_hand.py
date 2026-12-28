"""Models, rigs and exports the piano hand in headless Blender.

    pip install bpy scikit-image scipy && python model_hand.py OUT_DIR

The shape is described by the bones inside it: tapered limbs that melt into each other.
That gives a clean surface, exact normals and exact joint weights. Millimetres, right hand seen
from above: x to the little finger, y away from the player, z up.
"""
import math, struct, sys, os
import numpy as np
import bpy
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
THUMB = ("thumb", (-17.0, 17, -7.0), (-47, -33, -22), (46, 37, 31), (10.5, 9.0, 8.0, 6.0))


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


def limb(P, a, b, ra, rb, flat=1.0):
    """Distance to a tapered limb. [flat] below 1 makes it wider than it is thick."""
    a, b = np.array(a, float), np.array(b, float)
    d = b - a
    t = np.clip(((P - a) @ d) / (d @ d), 0, 1)
    q = P - (a + t[..., None] * d)
    q = q * np.array([1, 1, 1 / flat])
    return np.sqrt((q * q).sum(-1)) - (ra + (rb - ra) * t)


def melt(a, b, k):
    h = np.clip(0.5 + 0.5 * (b - a) / k, 0, 1)
    return b + (a - b) * h - k * h * (1 - h)


def nail(pts, r):
    """Centre, axes and size of the nail on the last bone."""
    a, b = np.array(pts[-2], float), np.array(pts[-1], float)
    along = (b - a) / np.linalg.norm(b - a)
    side = np.cross(along, [0, 0, 1.0])
    side /= np.linalg.norm(side)
    up = np.cross(side, along)
    return b - along * r * 0.75 + up * r * 0.80, along, side, up


def finger(P, pts, r, thumb=False):
    # The last bone ends inside the pad, so that the fingertip surface is at its end.
    d = np.array(pts[3], float) - np.array(pts[2], float)
    end = np.array(pts[3], float) - d / np.linalg.norm(d) * r[3]
    f = limb(P, pts[0], pts[1], r[0], r[1] * 0.93, 0.96)
    f = melt(f, limb(P, pts[1], pts[2], r[1] * 0.94, r[2] * 0.93, 0.94), 2.6)
    f = melt(f, limb(P, pts[2], end, r[2] * 0.94, r[3], 0.88), 2.2)
    # The soft pad under the tip.
    f = melt(f, np.sqrt(((P - (end - d / np.linalg.norm(d) * r[3] * 0.9 - [0, 0, r[3] * 0.35])) ** 2).sum(-1)) - r[3] * 0.93, 3.0)
    return f


def nail_plate(P, pts, r):
    c, along, side, up = nail(pts, r[3])
    q = P - c
    x, y, z = q @ side / (r[3] * 0.80), q @ along / (r[3] * 1.35), q @ up / (r[3] * 0.42)
    return (np.sqrt((np.abs(x) ** 2.6 + np.abs(y) ** 2.6) ** (2 / 2.6) + z * z) - 1) * r[3] * 0.42


def palm(P):
    wrist = (0, 0, -2)
    roots = [(-10, 12, 0), (-3, 12, 1), (5, 11, 1), (12, 9, -1)]
    f = None
    for (_, k, *_), root, r in zip(FINGERS, roots, (10.0, 10.2, 9.8, 9.0)):
        b = limb(P, root, (k[0], k[1] - 3, k[2] - 3.5), 12.0, r - 0.9, 0.86)
        f = b if f is None else melt(f, b, 9)
    # Ball of the thumb, heel of the hand, and the web between thumb and index finger.
    t = chains[0][1]
    f = melt(f, limb(P, (-9, 14, -9), (t[1][0] + 9, t[1][1] - 8, t[1][2] - 1), 13, 8.6), 12)
    f = melt(f, limb(P, (13, 16, -8), (30, 60, -6), 12, 8), 11)
    f = melt(f, limb(P, (-24, 40, -5), (-25, 66, -2), 8, 5.5, 0.75), 13)
    # A slim wrist that widens a little into the forearm.
    f = melt(f, limb(P, (0, 14, -3), (1, -14, -3), 20.5, 19.0, 0.72), 14)
    f = melt(f, limb(P, (1, -14, -3), (7, -270, -3), 19.0, 36.0, 0.76), 16)
    # Knuckles and the tendons behind them.
    for _, k, *_ in FINGERS:
        k = np.array(k, float)
        f = melt(f, np.sqrt(((P - (k + [0, -3, 0.2])) ** 2).sum(-1)) - 8.2, 9)
        f = melt(f, limb(P, k + [0, -6, 5.3], (k[0] * 0.38, 26, 7.2), 1.9, 1.3), 5.5)
    return f


def skin(P):
    f = palm(P)
    parts = [finger(P, pts, r) for _, pts, r in chains]
    # Neighbouring fingers must not melt into each other, only into the palm.
    f = melt(f, parts[0], 8)
    base = f
    for part in parts[1:]:
        f = np.minimum(f, melt(base, part, 6))
    return f


def surface(P):
    f = skin(P)
    for _, pts, r in chains:
        f = np.minimum(f, nail_plate(P, pts, r))
    return f


CUT = -230.0
res = 1.15
lo, hi = np.array([-100.0, CUT - 4, -34]), np.array([72.0, 216.0, 26])
axes = [np.arange(l, h, res) for l, h in zip(lo, hi)]
grid = np.empty([len(a) for a in axes], np.float32)
for i, x in enumerate(axes[0]):
    Y, Z = np.meshgrid(axes[1], axes[2], indexing="ij")
    grid[i] = surface(np.stack([np.full_like(Y, x), Y, Z], -1))
verts, faces, _, _ = marching_cubes(grid, 0.0, spacing=(res,) * 3)
verts += lo
corner = np.cross(verts[faces[:, 1]] - verts[faces[:, 0]], verts[faces[:, 2]] - verts[faces[:, 0]])
if (corner * verts[faces].mean(1)).sum() < 0:  # Outward means the enclosed volume is positive.
    faces = faces[:, ::-1]
print("sculpted", len(verts), "vertices")

# ---- Blender: clean, even topology --------------------------------------------------------------
bpy.ops.wm.read_factory_settings(use_empty=True)
scene = bpy.context.scene
scene.unit_settings.scale_length = 0.001
mesh = bpy.data.meshes.new("Hand")
mesh.from_pydata(verts.tolist(), [], faces.tolist())
hand = bpy.data.objects.new("Hand", mesh)
scene.collection.objects.link(hand)
bpy.context.view_layer.objects.active = hand
hand.select_set(True)
mod = hand.modifiers.new("Reduce", "DECIMATE")
mod.ratio = 11000 / len(faces)
bpy.ops.object.modifier_apply(modifier=mod.name)
mesh = hand.data
V = np.array([v.co[:] for v in mesh.vertices])


def gradient(f, P, e=0.35):
    g = np.stack([f(P + d) - f(P - d) for d in np.eye(3) * e], -1)
    return g / np.linalg.norm(g, axis=-1, keepdims=True)


N = gradient(surface, V)
V = V - surface(V)[:, None] * N  # Back onto the exact shape after the reduction.
for v, co in zip(mesh.vertices, V):
    v.co = co
mesh.shade_smooth()

# ---- Weights ------------------------------------------------------------------------------------
W = np.zeros((len(V), len(bones)))
dist = np.stack([finger(V, pts, r) for _, pts, r in chains], -1)
owner = dist.argmin(-1)


def ease(x):
    x = np.clip(x, 0, 1)
    return x * x * (3 - 2 * x)


for c, (_, pts, r) in enumerate(chains):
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
        width = (r[j] * (1.7 if j == 0 else 1.0)) if c else r[j] * (2.2 if j == 0 else 1.1)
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
for _ in range(6):
    acc, n = np.zeros_like(W), np.zeros(len(V))
    for a, b in ((0, 1), (1, 0)):
        np.add.at(acc, edges[:, a], W[edges[:, b]])
        np.add.at(n, edges[:, a], 1)
    W = np.where(near[:, None], 0.5 * W + 0.5 * acc / n[:, None], W)
order = np.argsort(-W, axis=1)[:, :4]
weights = np.take_along_axis(W, order, 1)
weights /= weights.sum(-1, keepdims=True)

nails = np.stack([nail_plate(V, pts, r) for _, pts, r in chains], -1).min(-1)
is_nail = np.clip(1 - (nails - 0.02) / 0.25, 0, 1) * (skin(V) > 0.06)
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


mesh.materials.append(material("Skin", (0.86, 0.60, 0.46), 0.45, 0.25))
mesh.materials.append(material("Nail", (0.92, 0.66, 0.58), 0.18, 0.15))
for p in mesh.polygons:
    p.material_index = int(is_nail[list(p.vertices)].mean() > 0.5)
bpy.ops.wm.save_as_mainfile(filepath=os.path.join(os.path.abspath(OUT), "hand.blend"))

# ---- For the app --------------------------------------------------------------------------------
tris = np.array([t.vertices[:] for t in (mesh.calc_loop_triangles() or mesh.loop_triangles)], np.uint16)
with open(os.path.join(OUT, "hand.bin"), "wb") as f:
    f.write(struct.pack("<4sIII", b"HND1", len(V), len(tris) * 3, len(bones)))
    for _, head, tail, parent in bones:
        f.write(struct.pack("<6fi", *head, *tail, parent))
    row = np.zeros(len(V), dtype=[("p", "<f4", 3), ("n", "i1", 4), ("b", "u1", 4), ("w", "u1", 4)])
    row["p"] = V
    row["n"][:, :3] = np.round(N * 127)
    row["n"][:, 3] = np.round(is_nail * 127)
    row["b"] = order
    q = np.floor(weights * 255).astype(int)
    q[:, 0] += 255 - q.sum(-1)
    row["w"] = q
    f.write(row.tobytes())
    f.write(np.round(probe * 255).astype(np.uint8).tobytes())
    f.write(b"\0" * (-len(V) % 4))
    f.write(tris.astype("<u2").tobytes())
print("exported", len(V), "vertices", len(tris), "triangles")
