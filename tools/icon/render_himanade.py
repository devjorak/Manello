"""Renders the icon of Himanade in headless Blender. It is a piano, and the name joins three words, and so does the picture:

  himig  (Filipino, melody)   the sun of the Philippine flag with its eight rays, rising from the piano like a tone
  mano   (Italian, hand)      two black keys that end in the slabs of a Roman capital
  kanade (Japanese, to play)  one brushed wave between them, which makes the two keys an H

    python render_himanade.py OUT_DIR [SIZE]   then   python make_icon.py OUT_DIR
"""
import math, os, sys
import bpy
from mathutils import Vector

OUT = os.path.abspath(sys.argv[1])
SIZE = int(sys.argv[2]) if len(sys.argv) > 2 else 1024
bpy.ops.wm.read_factory_settings(use_empty=True)
scene = bpy.context.scene


def material(name, colour, metal=0.0, rough=0.2, glow=0.0):
    m = bpy.data.materials.new(name)
    m.use_nodes = True
    s = next(n for n in m.node_tree.nodes if n.type == "BSDF_PRINCIPLED")
    s.inputs["Base Color"].default_value = (*colour, 1)
    s.inputs["Emission Color"].default_value = (*colour, 1)
    s.inputs["Emission Strength"].default_value = glow
    s.inputs["Metallic"].default_value = metal
    s.inputs["Roughness"].default_value = rough
    s.inputs["Coat Weight"].default_value = 0.6
    s.inputs["Coat Roughness"].default_value = 0.06
    return m


IVORY = material("Ivory", (1.0, 0.94, 0.83), rough=0.2, glow=0.42)
EBONY = material("Ebony", (0.012, 0.012, 0.016), rough=0.16)
FELT = material("Felt", (0.50, 0.02, 0.035), rough=0.8, glow=0.12)
GOLD = material("Gold", (1.0, 0.60, 0.10), metal=0.6, rough=0.28, glow=0.5)


def solid(name, outlines, depth, mat, y=0.0, bevel=0.14):
    """A flat shape of straight or round outlines in the x-z plane, with a thickness and soft edges."""
    curve = bpy.data.curves.new(name, "CURVE")
    curve.dimensions, curve.fill_mode = "2D", "BOTH"
    curve.extrude, curve.bevel_depth, curve.bevel_resolution, curve.offset = depth / 2 - bevel, bevel, 6, -bevel
    for points in outlines:
        line = curve.splines.new("POLY")
        line.points.add(len(points) - 1)
        for p, (x, z) in zip(line.points, points):
            p.co = (x, z, 0, 1)
        line.use_cyclic_u = True
    o = bpy.data.objects.new(name, curve)
    o.rotation_euler = (math.pi / 2, 0, 0)
    o.location = (0, y, 0)
    curve.materials.append(mat)
    scene.collection.objects.link(o)
    return o


def block(x0, x1, z0, z1, round_foot):
    """A key: square at the wood of the piano, round at its front."""
    foot = [(x1 - round_foot + round_foot * math.sin(a), z0 + round_foot - round_foot * math.cos(a)) for a in [math.pi / 2 * i / 12 for i in range(13)]]
    return [(x1, z1), (x0, z1)] + [(x0 + x1 - x, z) for x, z in foot[::-1]] + foot


# One unit is 6 dp. A launcher shows 12 by 12 of them, or a circle in there, and the picture goes on beyond that.
EDGE, FRONT, WIDE = 1.1, -5.35, 3.36
for x in range(-3, 4):
    solid("White", [block(x * WIDE - WIDE / 2 + 0.07, x * WIDE + WIDE / 2 - 0.07, FRONT, EDGE, 0.4)], 1.2, IVORY, bevel=0.13)


def black_key(x):
    """The stem of a Roman capital that hangs from the wood: slabs at head and foot, joined by quarter circles."""
    half, slab, sweep, wide = 0.74, 0.30, 0.22, 1.06
    top, low = EDGE + 0.02, -3.1
    turn = [math.pi / 2 * i / 12 for i in range(13)]
    right = [(wide, top), (wide, top - slab)]
    right += [(half + sweep - sweep * math.sin(a), top - slab - sweep + sweep * math.cos(a)) for a in turn]
    right += [(half + sweep - sweep * math.cos(a), low + slab + sweep - sweep * math.sin(a)) for a in turn]
    right += [(wide, low + slab), (wide, low)]
    return [(x + px, pz) for px, pz in right] + [(x - px, pz) for px, pz in reversed(right)]


STEM = WIDE / 2
for x in (-STEM, STEM):
    solid("Black", [black_key(x)], 1.5, EBONY, y=-1.0, bevel=0.08)

# The black keys next to them are as on any piano.
for x in (-STEM - WIDE, STEM + WIDE):
    solid("Black", [block(x - 0.84, x + 0.84, -3.1, EDGE + 0.02, 0.22)], 1.5, EBONY, y=-1.0, bevel=0.13)

# The bar is a wave, as a brush draws it: it swells in the middle of each curve and thins where it turns.
reach, n = STEM - 0.45, 80
middle, edge = [], []
for i in range(n + 1):
    t = i / n
    high = 0.30
    x, z = -reach + 2 * reach * t, -0.95 + high * math.sin(2 * math.pi * t)
    slope = high * 2 * math.pi * math.cos(2 * math.pi * t) / (2 * reach)
    long = math.hypot(1, slope)
    wide = 0.30 + 0.06 * math.sin(2 * math.pi * t) ** 2
    middle.append((x - slope / long * wide, z + wide / long))
    edge.append((x + slope / long * wide, z - wide / long))
solid("Wave", [middle + edge[::-1]], 1.2, EBONY, y=-1.0, bevel=0.05)

# The red felt where the keys go into the wood, and the sun that rises there.
solid("Felt", [[(-11, EDGE - 0.02), (11, EDGE - 0.02), (11, EDGE + 0.2), (-11, EDGE + 0.2)]], 0.9, FELT, y=-0.2, bevel=0.05)
cz, disc = EDGE + 0.1, 1.42
solid("Sun", [[(disc * math.cos(math.pi * i / 64), cz + disc * math.sin(math.pi * i / 64)) for i in range(65)]], 1.0, GOLD, y=1.2, bevel=0.16)
for k in range(5):
    a = math.pi / 4 * k
    along, across = (math.cos(a), math.sin(a)), (-math.sin(a), math.cos(a))
    at = lambda r, w: (along[0] * r + across[0] * w, cz + along[1] * r + across[1] * w)
    ray = [at(1.82, -0.36), at(3.75, 0), at(1.82, 0.36)]
    if k in (0, 4):
        ray = [(x, max(z, cz)) for x, z in ray]
    solid("Ray", [ray], 0.8, GOLD, y=1.2, bevel=0.06)

world = bpy.data.worlds.new("World")
scene.world = world
world.use_nodes = True
next(n for n in world.node_tree.nodes if n.type == "BACKGROUND").inputs[0].default_value = (0.13, 0.125, 0.12, 1)


def light(at, size, power, colour=(1, 1, 1), aim=(0, 0, 0)):
    l = bpy.data.objects.new("Light", bpy.data.lights.new("Light", "AREA"))
    l.data.shape, l.data.size, l.data.size_y, l.data.energy, l.data.color = "RECTANGLE", size[0], size[1], power, colour
    l.location = at
    l.rotation_euler = (Vector(aim) - Vector(at)).to_track_quat("-Z", "Y").to_euler()
    scene.collection.objects.link(l)


light((-7, -11, 11), (7, 2), 1100)
light((10, -7, 3), (2, 12), 260, (0.92, 0.95, 1.0))
light((0, 6, 9), (14, 3), 700, (1.0, 0.96, 0.9))

cam = bpy.data.objects.new("Camera", bpy.data.cameras.new("Camera"))
scene.collection.objects.link(cam)
cam.data.type = "ORTHO"
cam.data.ortho_scale = 18
cam.location = (0, -60, 0)
cam.rotation_euler = (math.pi / 2, 0, 0)
scene.camera = cam
scene.render.engine = "CYCLES"
scene.cycles.samples = 64
scene.cycles.use_denoising = True
scene.render.film_transparent = True
scene.view_settings.view_transform = "Standard"
scene.render.resolution_x = scene.render.resolution_y = SIZE
scene.render.filepath = os.path.join(OUT, "bars.png")
bpy.ops.render.render(write_still=True)
bpy.ops.wm.save_as_mainfile(filepath=os.path.join(OUT, "icon.blend"))
