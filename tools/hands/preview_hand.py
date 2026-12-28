"""Renders the rigged hand at rest and curved over keys. python preview_hand.py DIR STYLE"""
import math, os, sys
import bpy
from mathutils import Vector, Matrix

DIR = os.path.abspath(sys.argv[1])
STYLE = sys.argv[2] if len(sys.argv) > 2 else "slim"
CURL = {"thumb": (4, 10, 14), "index": (30, 42, 24), "middle": (32, 46, 26), "ring": (31, 44, 25), "little": (26, 36, 20)}
for view, pose in (("top", False), ("top", True), ("side", True)):
    bpy.ops.wm.open_mainfile(filepath=os.path.join(DIR, f"hand-{STYLE}.blend"))
    scene, rig = bpy.context.scene, bpy.data.objects["HandRig"]
    if pose:
        for finger, angles in CURL.items():
            for i, a in enumerate(angles):
                b = rig.pose.bones[f"{finger}_{i + 1}"]
                axis = Vector((0, 0, 1)).cross(b.bone.tail_local - b.bone.head_local).normalized()
                b.rotation_mode = "QUATERNION"
                b.rotation_quaternion = Matrix.Rotation(math.radians(a), 3, b.bone.matrix_local.to_3x3().inverted() @ axis).to_quaternion()
    cam = bpy.data.objects.new("Cam", bpy.data.cameras.new("Cam"))
    scene.collection.objects.link(cam)
    cam.data.type, cam.data.ortho_scale, cam.data.clip_end = "ORTHO", 330, 5000
    aim, at = Vector((-8, 45, 0)), Vector((0, 0, 900)) if view == "top" else Vector((-800, -300, 380))
    cam.location = aim + at
    cam.rotation_euler = (-at).to_track_quat("-Z", "Y").to_euler() if view == "side" else (0, 0, 0)
    scene.camera = cam
    for loc, size, power in (((-300, 300, 500), 300, 2.2e6), ((400, -100, 400), 400, 0.7e6)):
        l = bpy.data.objects.new("L", bpy.data.lights.new("L", "AREA"))
        l.data.size, l.data.energy, l.location = size, power, loc
        l.rotation_euler = (aim - Vector(loc)).to_track_quat("-Z", "Y").to_euler()
        scene.collection.objects.link(l)
    world = bpy.data.worlds.new("W")
    scene.world = world
    world.color = (0.02, 0.02, 0.03)
    scene.render.engine = "CYCLES"
    scene.cycles.samples, scene.cycles.use_denoising = 24, False
    scene.view_settings.view_transform = "Standard"
    scene.render.resolution_x = scene.render.resolution_y = 640
    scene.render.filepath = os.path.join(DIR, f"{view}-{'curved' if pose else 'rest'}.png")
    bpy.ops.render.render(write_still=True)
