"""Renders the app icon in headless Blender: an M of five falling notes, one for every finger.

    python render_icon.py OUT_DIR [SIZE] [ivory|ebony]   then   python make_icon.py OUT_DIR

They are ivory and ebony like the keys of a piano: the icon is ivory on black lacquer.
"""
import math, os, sys
import bpy
from mathutils import Vector

OUT = os.path.abspath(sys.argv[1])
SIZE = int(sys.argv[2]) if len(sys.argv) > 2 else 1024
KIND = sys.argv[3] if len(sys.argv) > 3 else "ivory"
bpy.ops.wm.read_factory_settings(use_empty=True)
scene = bpy.context.scene

# Middle of a bar, top and bottom, in tenths of the letter's height; colours at the lower and at the upper end.
IVORY, EBONY = ((1.0, 0.95, 0.84), (0.93, 0.83, 0.66)), ((0.012, 0.012, 0.015), (0.004, 0.004, 0.005))
KEY = IVORY if KIND == "ivory" else EBONY
BARS = [(-4.2, 5.0, -5.0, KEY), (-2.1, 4.1, -0.7, KEY), (0.0, 2.2, -2.8, KEY), (2.1, 4.1, -0.7, KEY), (4.2, 5.0, -5.0, KEY)]
WIDTH, DEPTH = 1.9, 1.5


def material(name, lit, deep, top, bottom):
    m = bpy.data.materials.new(name)
    m.use_nodes = True
    nodes, links = m.node_tree.nodes, m.node_tree.links
    s = next(n for n in nodes if n.type == "BSDF_PRINCIPLED")
    place, split = nodes.new("ShaderNodeNewGeometry"), nodes.new("ShaderNodeSeparateXYZ")
    ramp, scale = nodes.new("ShaderNodeValToRGB"), nodes.new("ShaderNodeMapRange")
    links.new(place.outputs["Position"], split.inputs[0])
    links.new(split.outputs["Z"], scale.inputs["Value"])
    scale.inputs["From Min"].default_value, scale.inputs["From Max"].default_value = bottom, top
    links.new(scale.outputs["Result"], ramp.inputs[0])
    # Notes are brighter at their lower end, where they are about to sound.
    ramp.color_ramp.elements[0].color = (*lit, 1)
    ramp.color_ramp.elements[1].color = (*deep, 1)
    links.new(ramp.outputs["Color"], s.inputs["Base Color"])
    links.new(ramp.outputs["Color"], s.inputs["Emission Color"])
    s.inputs["Emission Strength"].default_value = 0.34 if KIND == "ivory" else 0.0
    s.inputs["Roughness"].default_value = 0.18
    s.inputs["Coat Weight"].default_value = 1.0
    s.inputs["Coat Roughness"].default_value = 0.05
    return m


for i, (x, top, bottom, (lit, deep)) in enumerate(BARS):
    bpy.ops.mesh.primitive_cube_add(size=1, location=(x, 0, (top + bottom) / 2))
    bar = bpy.context.object
    bar.scale = (WIDTH, DEPTH, top - bottom)
    bpy.ops.object.transform_apply(location=False, scale=True)
    mod = bar.modifiers.new("Round", "BEVEL")
    mod.width, mod.segments, mod.limit_method = 0.7, 16, "NONE"
    bpy.ops.object.shade_smooth()
    bar.data.materials.append(material(f"Note {i + 1}", lit, deep, top, bottom))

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
cam.location = (0, -150, 26)
cam.rotation_euler = (Vector((0, 0, 0)) - cam.location).to_track_quat("-Z", "Y").to_euler()
scene.camera = cam
scene.render.engine = "CYCLES"
scene.cycles.samples = 96
scene.cycles.use_denoising = True
scene.render.film_transparent = True
scene.view_settings.view_transform = "Standard"
scene.render.resolution_x = scene.render.resolution_y = SIZE
scene.render.filepath = os.path.join(OUT, "bars.png")
bpy.ops.render.render(write_still=True)
bpy.ops.wm.save_as_mainfile(filepath=os.path.join(OUT, "icon.blend"))
