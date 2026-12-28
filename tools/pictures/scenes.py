"""Renders the background scenes that come with the app. Everything in them is made here.

    python scenes.py <scene> <out.png> [size] [samples]

Needs the `bpy` module (Blender 4 or newer without its window). Scenes: hall, candles, moon.
"""
import math
import random
import sys

import bpy
from mathutils import Vector


def material(name, color, rough=0.5, metal=0.0, coat=0.0, glow=None, strength=0.0):
    m = bpy.data.materials.new(name)
    m.use_nodes = True
    b = m.node_tree.nodes["Principled BSDF"]
    b.inputs["Base Color"].default_value = (*color, 1)
    b.inputs["Roughness"].default_value = rough
    b.inputs["Metallic"].default_value = metal
    b.inputs["Coat Weight"].default_value = coat
    if glow:
        b.inputs["Emission Color"].default_value = (*glow, 1)
        b.inputs["Emission Strength"].default_value = strength
    return m


def mesh(name, verts, faces, mat, smooth=False):
    d = bpy.data.meshes.new(name)
    d.from_pydata(verts, [], faces)
    d.update()
    o = bpy.data.objects.new(name, d)
    bpy.context.collection.objects.link(o)
    d.materials.append(mat)
    if smooth:
        for p in d.polygons:
            p.use_smooth = True
    return o


def box(name, x0, x1, y0, y1, z0, z1, mat, bevel=0.0):
    v = [(x, y, z) for z in (z0, z1) for x, y in ((x0, y0), (x1, y0), (x1, y1), (x0, y1))]
    f = [(3, 2, 1, 0), (4, 5, 6, 7), (0, 1, 5, 4), (1, 2, 6, 5), (2, 3, 7, 6), (3, 0, 4, 7)]
    o = mesh(name, v, f, mat)
    if bevel:
        b = o.modifiers.new("bevel", "BEVEL")
        b.width = bevel
        b.segments = 3
    return o


def prism(name, outline, z0, z1, mat, bevel=0.0):
    n = len(outline)
    v = [(x, y, z) for z in (z0, z1) for x, y in outline]
    f = [tuple(reversed(range(n))), tuple(range(n, 2 * n))] + [(i, (i + 1) % n, n + (i + 1) % n, n + i) for i in range(n)]
    o = mesh(name, v, f, mat)
    if bevel:
        b = o.modifiers.new("bevel", "BEVEL")
        b.width = bevel
        b.segments = 3
        b.limit_method = "ANGLE"
    return o


def lathe(name, profile, at, mat, steps=48):
    v, f = [], []
    for r, z in profile:
        for i in range(steps):
            a = 2 * math.pi * i / steps
            v.append((at[0] + r * math.cos(a), at[1] + r * math.sin(a), at[2] + z))
    for j in range(len(profile) - 1):
        for i in range(steps):
            k = (i + 1) % steps
            f.append((j * steps + i, j * steps + k, (j + 1) * steps + k, (j + 1) * steps + i))
    return mesh(name, v, f, mat, True)


def light(kind, at, power, color, size=1.0, aim=None, spot=0.6):
    d = bpy.data.lights.new(kind, kind)
    d.energy = power
    d.color = color
    if kind == "AREA":
        d.size = size
    elif kind == "SPOT":
        d.spot_size = spot
        d.spot_blend = 0.5
        d.shadow_soft_size = size
    elif kind == "POINT":
        d.shadow_soft_size = size
    o = bpy.data.objects.new(kind, d)
    o.location = at
    bpy.context.collection.objects.link(o)
    if aim:
        o.rotation_euler = (Vector(aim) - Vector(at)).to_track_quat("-Z", "Y").to_euler()
    return o


def camera(at, aim, lens=50, blur=None, focus=None):
    d = bpy.data.cameras.new("camera")
    d.lens = lens
    if blur:
        d.dof.use_dof = True
        d.dof.aperture_fstop = blur
        d.dof.focus_distance = (Vector(focus or aim) - Vector(at)).length
    o = bpy.data.objects.new("camera", d)
    o.location = at
    o.rotation_euler = (Vector(aim) - Vector(at)).to_track_quat("-Z", "Y").to_euler()
    bpy.context.collection.objects.link(o)
    bpy.context.scene.camera = o


def world(color, strength=1.0):
    w = bpy.data.worlds.new("world")
    w.use_nodes = True
    w.node_tree.nodes["Background"].inputs[0].default_value = (*color, 1)
    w.node_tree.nodes["Background"].inputs[1].default_value = strength
    bpy.context.scene.world = w
    return w


def keyboard(y, z, ivory, ebony, x0=-0.615):
    """88 real-sized keys, their front edge at y."""
    white = 0
    for p in range(21, 109):
        if p % 12 in (1, 3, 6, 8, 10):
            x = x0 + white * 0.0235
            box("black", x - 0.0055, x + 0.0055, y + 0.05, y + 0.148, z, z + 0.012, ebony, 0.002)
        else:
            x = x0 + white * 0.0235
            box("white", x + 0.0005, x + 0.023, y, y + 0.15, z - 0.018, z, ivory, 0.0012)
            white += 1


def grand(length=2.1):
    """A concert grand with its lid up. The player sits at negative y."""
    lacquer = material("lacquer", (0.006, 0.006, 0.008), 0.12, coat=1.0)
    gold = material("gold", (0.85, 0.55, 0.2), 0.3, metal=1.0)
    ivory = material("ivory", (0.85, 0.82, 0.74), 0.25, coat=0.4)
    ebony = material("ebony", (0.01, 0.01, 0.012), 0.25, coat=0.5)
    felt = material("felt", (0.25, 0.01, 0.015), 0.9)
    outline = [(-0.75, 0.0), (0.75, 0.0), (0.75, 0.55)]
    for i in range(25):  # the bent side
        t = i / 24
        x = 0.75 - 1.02 * (3 * t * t - 2 * t * t * t)
        outline.append((x, 0.55 + (length - 0.75) * t))
    for i in range(1, 13):  # the round tail
        a = math.pi * i / 12
        outline.append((-0.51 + 0.24 * math.cos(a), length - 0.2 + 0.2 * math.sin(a)))
    outline = [p for i, p in enumerate(outline) if i == 0 or (Vector(p) - Vector(outline[i - 1])).length > 1e-4]
    prism("case", outline, 0.68, 0.98, lacquer, 0.006)
    inner = [(x * 0.95 - 0.01, 0.30 + (y - 0.30) * 0.965) for x, y in outline if y > 0.3]
    inner = [(0.70, 0.32)] + inner + [(-0.72, 0.32)]
    prism("plate", inner, 0.975, 0.984, gold)
    # Lid, hinged on the long straight side.
    lid = prism("lid", [(x, y) for x, y in outline if y > 0.42] + [(-0.75, 0.42)], 0.0, 0.022, lacquer, 0.004)
    lid.location = (-0.75, 0, 1.0)
    for v in lid.data.vertices:
        v.co.x += 0.75
    lid.rotation_euler = (0, -math.radians(38), 0)
    box("prop", 0.52, 0.535, 0.80, 0.815, 0.98, 1.72, lacquer)
    # Key slip, cheeks and music desk.
    box("bed", -0.75, 0.75, -0.24, 0.02, 0.66, 0.715, lacquer, 0.006)
    box("cheek", -0.75, -0.63, -0.24, 0.02, 0.71, 0.80, lacquer, 0.01)
    box("cheek", 0.63, 0.75, -0.24, 0.02, 0.71, 0.80, lacquer, 0.01)
    box("felt", -0.62, 0.62, -0.05, -0.04, 0.72, 0.752, felt)
    box("board", -0.63, 0.63, -0.036, 0.0, 0.70, 0.97, lacquer, 0.004)
    keyboard(-0.2, 0.748, ivory, ebony)
    desk = box("desk", -0.36, 0.36, 0.0, 0.015, 0.0, 0.25, lacquer, 0.004)
    desk.location = (0, 0.18, 0.99)
    desk.rotation_euler = (-math.radians(18), 0, 0)
    paper = material("paper", (0.85, 0.8, 0.68), 0.8)
    for s in (-1, 1):
        page = box("page", min(0, s * 0.21), max(0, s * 0.21), -0.004, -0.002, 0.012, 0.29, paper)
        page.location = desk.location
        page.rotation_euler = desk.rotation_euler
    leg = [(0.0, 0.70), (0.07, 0.70), (0.06, 0.6), (0.045, 0.3), (0.035, 0.08), (0.05, 0.07), (0.05, 0.05), (0.03, 0.04), (0.03, 0.0)]
    for x, y in ((-0.6, 0.05), (0.6, 0.05), (-0.45, length - 0.35)):
        lathe("leg", leg, (x, y, 0), lacquer)
        lathe("caster", [(0.0, 0.05), (0.03, 0.04), (0.03, 0.0)], (x, y, 0), gold)
    box("lyre", -0.12, -0.10, 0.22, 0.24, 0.12, 0.7, lacquer)
    box("lyre", 0.10, 0.12, 0.22, 0.24, 0.12, 0.7, lacquer)
    box("pedals", -0.15, 0.15, 0.18, 0.28, 0.08, 0.13, lacquer, 0.01)
    for x in (-0.07, 0, 0.07):
        box("pedal", x - 0.012, x + 0.012, 0.06, 0.2, 0.085, 0.095, gold, 0.004)
    box("bench", -0.4, 0.4, -0.85, -0.5, 0.44, 0.52, lacquer, 0.02)
    for x in (-0.36, 0.33):
        for y in (-0.82, -0.56):
            box("benchleg", x, x + 0.03, y, y + 0.03, 0, 0.45, lacquer)


def floor(color=(0.09, 0.04, 0.02), rough=0.22, reach=14):
    m = material("floor", color, rough, coat=0.5)
    t = m.node_tree
    b = t.nodes["Principled BSDF"]
    coord = t.nodes.new("ShaderNodeTexCoord")
    brick = t.nodes.new("ShaderNodeTexBrick")
    brick.inputs["Scale"].default_value = 1.0
    brick.inputs["Brick Width"].default_value = 1.6
    brick.inputs["Row Height"].default_value = 0.12
    brick.inputs["Mortar Size"].default_value = 0.002
    brick.inputs["Color1"].default_value = (*color, 1)
    brick.inputs["Color2"].default_value = (*(c * 0.55 for c in color), 1)
    brick.inputs["Mortar"].default_value = (0.004, 0.002, 0.001, 1)
    t.links.new(coord.outputs["Object"], brick.inputs["Vector"])
    t.links.new(brick.outputs["Color"], b.inputs["Base Color"])
    mesh("floor", [(-reach, -reach, 0), (reach, -reach, 0), (reach, reach, 0), (-reach, reach, 0)], [(0, 1, 2, 3)], m)


def haze(density):
    m = bpy.data.materials.new("haze")
    m.use_nodes = True
    t = m.node_tree
    t.nodes.clear()
    out = t.nodes.new("ShaderNodeOutputMaterial")
    v = t.nodes.new("ShaderNodeVolumeScatter")
    v.inputs["Density"].default_value = density
    v.inputs["Anisotropy"].default_value = 0.35
    t.links.new(v.outputs[0], out.inputs["Volume"])
    box("air", -7, 7, -9, 6.5, 0.01, 8, m)


def hall():
    grand()
    floor()
    cloth = material("curtain", (0.16, 0.008, 0.014), 0.75)
    v, f = [], []
    n = 700
    for i in range(n + 1):
        x = -8 + 16 * i / n
        y = 5.2 + 0.22 * math.sin(x * 9 + 0.8 * math.sin(x * 2.3)) + 0.05 * math.sin(x * 31)
        v += [(x, y, 0), (x, y * 1.0 + 0.05, 8)]
    for i in range(n):
        f.append((2 * i, 2 * i + 2, 2 * i + 3, 2 * i + 1))
    mesh("curtain", v, f, cloth, True)
    world((0.02, 0.015, 0.03), 0.3)
    light("SPOT", (-1.2, -2.6, 6.8), 5200, (1.0, 0.80, 0.55), 0.12, (0, 0.5, 0.7), 0.50)
    light("SPOT", (3.0, 3.6, 6.6), 2600, (0.55, 0.62, 1.0), 0.15, (0, 0.8, 0.9), 0.55)
    light("AREA", (0, 4.0, 5.5), 90, (1.0, 0.35, 0.25), 5, (0, 5.2, 2))
    haze(0.011)
    camera((3.7, -4.1, 1.7), (0.0, 0.75, 1.15), 44)


def candles():
    grand()
    floor((0.05, 0.025, 0.015), 0.35)
    wall = material("wall", (0.05, 0.03, 0.028), 0.9)
    box("wall", -8, 8, 4.2, 4.3, 0, 6, wall)
    wax = material("wax", (0.9, 0.78, 0.6), 0.5, glow=(1.0, 0.5, 0.18), strength=0.35)
    brass = material("brass", (0.75, 0.45, 0.16), 0.28, metal=1.0)
    flame = material("flame", (1, 0.7, 0.3), 0.5, glow=(1.0, 0.55, 0.16), strength=55)
    random.seed(4)

    def candle(x, y, z, tall, power=5.0):
        lathe("dish", [(0.0, 0.0), (0.045, 0.0), (0.05, 0.012), (0.018, 0.016), (0.016, 0.03), (0.0, 0.03)], (x, y, z), brass, 32)
        lathe("wax", [(0.0125, 0.02), (0.0125, tall - 0.004), (0.010, tall), (0.0, tall - 0.004)], (x, y, z), wax, 24)
        lathe("flame", [(0.0, 0.0), (0.0045, 0.006), (0.0055, 0.013), (0.0035, 0.024), (0.0, 0.038)], (x, y, z + tall + 0.006), flame, 16)
        light("POINT", (x, y, z + tall + 0.03), power, (1.0, 0.56, 0.22), 0.012)

    for x, y, t in ((-0.60, 0.13, 0.20), (-0.52, 0.22, 0.14), (0.58, 0.12, 0.22), (0.49, 0.21, 0.15), (0.66, 0.24, 0.12)):
        candle(x, y, 0.985, t, 3.2)
    for i in range(60):  # far lights that melt into soft circles
        x = -4 + 8 * random.random()
        candle(x, 3.2 + 0.7 * random.random(), 0.3 + 2.5 * random.random() ** 1.4, 0.12, 2.0)
    world((0.012, 0.012, 0.03), 0.5)
    light("AREA", (-3.0, -2.0, 3.0), 34, (0.45, 0.55, 1.0), 2.5, (0, 0, 0.8))
    camera((-0.95, -1.28, 1.42), (0.12, 0.10, 0.90), 38, 1.6, (0.0, -0.10, 0.76))


def moon():
    w = world((0, 0, 0))
    t = w.node_tree
    bg = t.nodes["Background"]
    coord = t.nodes.new("ShaderNodeTexCoord")
    split = t.nodes.new("ShaderNodeSeparateXYZ")
    ramp = t.nodes.new("ShaderNodeValToRGB")
    e = ramp.color_ramp.elements
    e[0].position, e[0].color = 0.0, (0.075, 0.095, 0.21, 1)
    e[1].position, e[1].color = 0.55, (0.004, 0.006, 0.022, 1)
    m = e.new(0.16)
    m.color = (0.026, 0.036, 0.10, 1)
    stars = t.nodes.new("ShaderNodeTexVoronoi")
    stars.inputs["Scale"].default_value = 110
    cut = t.nodes.new("ShaderNodeMapRange")
    cut.inputs["From Min"].default_value = 0.075
    cut.inputs["From Max"].default_value = 0.0
    cut.inputs["To Max"].default_value = 1.4
    noise = t.nodes.new("ShaderNodeTexNoise")
    noise.inputs["Scale"].default_value = 60
    some = t.nodes.new("ShaderNodeMapRange")
    some.inputs["From Min"].default_value = 0.5
    some.inputs["From Max"].default_value = 0.75
    times = t.nodes.new("ShaderNodeMath")
    times.operation = "MULTIPLY"
    add = t.nodes.new("ShaderNodeMixRGB")
    add.blend_type = "ADD"
    add.inputs[0].default_value = 1
    L = t.links.new
    L(coord.outputs["Generated"], split.inputs[0])
    L(split.outputs["Z"], ramp.inputs[0])
    L(coord.outputs["Generated"], stars.inputs["Vector"])
    L(coord.outputs["Generated"], noise.inputs["Vector"])
    L(stars.outputs["Distance"], cut.inputs[0])
    L(noise.outputs[0], some.inputs[0])
    L(cut.outputs[0], times.inputs[0])
    L(some.outputs[0], times.inputs[1])
    L(ramp.outputs[0], add.inputs[1])
    L(times.outputs[0], add.inputs[2])
    L(add.outputs[0], bg.inputs[0])
    bg.inputs[1].default_value = 1.0

    disc = bpy.data.materials.new("moon")
    disc.use_nodes = True
    t = disc.node_tree
    t.nodes.clear()
    out = t.nodes.new("ShaderNodeOutputMaterial")
    glow = t.nodes.new("ShaderNodeEmission")
    spots = t.nodes.new("ShaderNodeTexNoise")
    spots.inputs["Scale"].default_value = 0.05
    spots.inputs["Detail"].default_value = 8
    tint = t.nodes.new("ShaderNodeValToRGB")
    tint.color_ramp.elements[0].position, tint.color_ramp.elements[0].color = 0.38, (0.42, 0.42, 0.46, 1)
    tint.color_ramp.elements[1].position, tint.color_ramp.elements[1].color = 0.6, (1.0, 0.95, 0.84, 1)
    where = t.nodes.new("ShaderNodeTexCoord")
    t.links.new(where.outputs["Object"], spots.inputs["Vector"])
    t.links.new(spots.outputs[0], tint.inputs[0])
    t.links.new(tint.outputs[0], glow.inputs[0])
    glow.inputs[1].default_value = 1.05
    t.links.new(glow.outputs[0], out.inputs[0])
    bpy.ops.mesh.primitive_uv_sphere_add(segments=96, ring_count=48, radius=27, location=(0, 440, 150))
    bpy.context.object.data.materials.append(disc)

    water = material("water", (0.002, 0.005, 0.014), 0.06)
    water.node_tree.nodes["Principled BSDF"].inputs["Specular IOR Level"].default_value = 0.9
    t = water.node_tree
    bump = t.nodes.new("ShaderNodeBump")
    waves = t.nodes.new("ShaderNodeTexNoise")
    waves.inputs["Scale"].default_value = 0.55
    waves.inputs["Detail"].default_value = 7
    size = t.nodes.new("ShaderNodeMapping")
    size.inputs["Scale"].default_value = (0.5, 1.5, 1)
    where = t.nodes.new("ShaderNodeTexCoord")
    bump.inputs["Strength"].default_value = 0.35
    bump.inputs["Distance"].default_value = 0.35
    t.links.new(where.outputs["Object"], size.inputs[0])
    t.links.new(size.outputs[0], waves.inputs["Vector"])
    t.links.new(waves.outputs[0], bump.inputs["Height"])
    t.links.new(bump.outputs[0], t.nodes["Principled BSDF"].inputs["Normal"])
    mesh("lake", [(-900, -40, 0), (900, -40, 0), (900, 600, 0), (-900, 600, 0)], [(0, 1, 2, 3)], water)

    random.seed(11)

    def ridge(y, high, color, rough, seed):
        r = random.Random(seed)
        waves = [(r.random() * 6.28, 1.7 ** k * 0.006, high * 0.5 / 1.65 ** k) for k in range(9)]
        v, f = [], []
        n = 900
        for i in range(n + 1):
            x = -520 + 1040 * i / n
            z = sum(a * abs(math.sin(x * w + p)) for p, w, a in waves) * (0.45 + 0.55 * min(1, abs(x) / 190))
            v += [(x, y, -1), (x, y, max(1.0, z))]
        for i in range(n):
            f.append((2 * i, 2 * i + 2, 2 * i + 3, 2 * i + 1))
        m = bpy.data.materials.new("ridge")
        m.use_nodes = True
        m.node_tree.nodes.clear()
        o = m.node_tree.nodes.new("ShaderNodeOutputMaterial")
        g = m.node_tree.nodes.new("ShaderNodeEmission")
        g.inputs[0].default_value = (*color, 1)
        m.node_tree.links.new(g.outputs[0], o.inputs[0])
        mesh("ridge", v, f, m)

    ridge(400, 78, (0.022, 0.030, 0.078), 1, 3)
    ridge(330, 48, (0.010, 0.014, 0.040), 1, 8)
    ridge(250, 20, (0.003, 0.004, 0.013), 1, 21)
    light("SUN", (0, 100, 300), 0.02, (0.8, 0.85, 1.0))
    camera((0, -30, 7.5), (0, 420, 62), 32)


def main():
    scene, out = sys.argv[1], sys.argv[2]
    size = int(sys.argv[3]) if len(sys.argv) > 3 else 1440
    samples = int(sys.argv[4]) if len(sys.argv) > 4 else 96
    bpy.ops.wm.read_factory_settings(use_empty=True)
    {"hall": hall, "candles": candles, "moon": moon}[scene]()
    s = bpy.context.scene
    s.render.engine = "CYCLES"
    s.cycles.device = "CPU"
    s.cycles.samples = samples
    s.cycles.use_denoising = True
    s.cycles.volume_bounces = 0
    s.cycles.max_bounces = 6
    s.render.resolution_x = s.render.resolution_y = size
    s.view_settings.view_transform = "AgX" if scene != "moon" else "Standard"
    s.render.image_settings.file_format = "PNG"
    s.render.filepath = out
    bpy.ops.render.render(write_still=True)


main()
