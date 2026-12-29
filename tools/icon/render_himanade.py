"""Renders the icon of Himanade in headless Blender. The name joins three words, and so does the picture:

  himig  (Filipino, melody)   the sun of the Philippine flag with its eight rays, rising like a tone
  mano   (Italian, hand)      an H in the manner of Roman capitals, of ivory like two keys under a hand
  kanade (Japanese, to play)  the bar of the H is one brushed wave, and all lies in gold and ivory on black lacquer

    python render_himanade.py OUT_DIR [SIZE]   then   python make_icon.py OUT_DIR himanade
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


IVORY = material("Ivory", (1.0, 0.93, 0.80), rough=0.2, glow=0.32)
GOLD = material("Gold", (0.95, 0.56, 0.14), metal=0.75, rough=0.28, glow=0.34)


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


def upright(x):
    """A stem of a Roman capital: thin slabs at head and foot, joined to the stem by quarter circles."""
    half, foot, top, slab, sweep = 0.98, 1.85, 5.0, 0.42, 0.87
    corner = [(half + sweep - sweep * math.sin(a), top - slab - sweep + sweep * math.cos(a)) for a in [math.pi / 2 * i / 14 for i in range(15)]]
    right = [(foot, top), (foot, top - slab)] + corner
    right += [(px, -pz) for px, pz in reversed(right)]
    return [(x + px, pz) for px, pz in right] + [(x - px, pz) for px, pz in reversed(right)]


STEM = 3.75
solid("H", [upright(-STEM), upright(STEM)], 1.6, IVORY, bevel=0.12)

# The bar is a wave, as a brush draws it: it swells in the middle of each curve and thins where it turns.
reach, n = STEM - 0.55, 80
middle, edge = [], []
for i in range(n + 1):
    t = i / n
    x, z = -reach + 2 * reach * t, -1.55 + 0.78 * math.sin(2 * math.pi * t)
    slope = 0.78 * 2 * math.pi * math.cos(2 * math.pi * t) / (2 * reach)
    long = math.hypot(1, slope)
    wide = 0.36 + 0.20 * math.sin(2 * math.pi * t) ** 2
    middle.append((x - slope / long * wide, z + wide / long))
    edge.append((x + slope / long * wide, z - wide / long))
solid("Wave", [middle + edge[::-1]], 1.3, IVORY, bevel=0.1)

# The sun stands above it, with the eight rays of the Philippine flag.
cz, disc = 2.55, 1.02
solid("Sun", [[(disc * math.cos(2 * math.pi * i / 96), cz + disc * math.sin(2 * math.pi * i / 96)) for i in range(96)]], 1.4, GOLD, bevel=0.24)
for k in range(8):
    a = math.pi / 4 * k
    along, across = (math.cos(a), math.sin(a)), (-math.sin(a), math.cos(a))
    at = lambda r, w: (along[0] * r + across[0] * w, cz + along[1] * r + across[1] * w)
    solid("Ray", [[at(1.30, -0.27), at(2.42, 0), at(1.30, 0.27)]], 1.0, GOLD, bevel=0.06)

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
cam.data.lens = 340
cam.location = (0, -150, 20)
cam.rotation_euler = (Vector((0, 0, 0)) - cam.location).to_track_quat("-Z", "Y").to_euler()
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
