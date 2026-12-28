"""Renders the app icon in headless Blender: an M of five falling notes, one for every finger.

    python render_icon.py OUT_DIR [SIZE]   then   python make_icon.py OUT_DIR

The left hand is gold, the right hand green, as everywhere in the app.
"""
import math, os, sys
import bpy
from mathutils import Vector

OUT = os.path.abspath(sys.argv[1])
SIZE = int(sys.argv[2]) if len(sys.argv) > 2 else 1024
bpy.ops.wm.read_factory_settings(use_empty=True)
scene = bpy.context.scene

# Middle of a bar, top and bottom, in tenths of the letter's height; lit and deep colour.
GOLD, IVORY, GREEN = ((1.0, 0.55, 0.07), (0.86, 0.10, 0.02)), ((1.0, 0.93, 0.80), (0.86, 0.62, 0.50)), ((0.10, 0.88, 0.42), (0.00, 0.17, 0.36))
BARS = [(-4.2, 5.0, -5.0, GOLD), (-2.1, 4.1, -0.7, GOLD), (0.0, 2.2, -2.8, IVORY), (2.1, 4.1, -0.7, GREEN), (4.2, 5.0, -5.0, GREEN)]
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
    # Notes glow at their lower end, where they are about to sound.
    ramp.color_ramp.elements[0].color = (*lit, 1)
    ramp.color_ramp.elements[1].color = (*deep, 1)
    links.new(ramp.outputs["Color"], s.inputs["Base Color"])
    links.new(ramp.outputs["Color"], s.inputs["Emission Color"])
    s.inputs["Emission Strength"].default_value = 0.62
    s.inputs["Roughness"].default_value = 0.22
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
next(n for n in world.node_tree.nodes if n.type == "BACKGROUND").inputs[0].default_value = (0.10, 0.11, 0.18, 1)


def light(at, size, power, colour=(1, 1, 1), aim=(0, 0, 0)):
    l = bpy.data.objects.new("Light", bpy.data.lights.new("Light", "AREA"))
    l.data.shape, l.data.size, l.data.size_y, l.data.energy, l.data.color = "RECTANGLE", size[0], size[1], power, colour
    l.location = at
    l.rotation_euler = (Vector(aim) - Vector(at)).to_track_quat("-Z", "Y").to_euler()
    scene.collection.objects.link(l)


light((-7, -11, 11), (7, 2), 1100)
light((10, -7, 3), (2, 12), 260, (0.75, 0.85, 1.0))
light((0, 6, 9), (14, 3), 700, (0.8, 0.86, 1.0))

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
