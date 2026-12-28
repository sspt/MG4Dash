"""Render the optional MG4Dash turntable from the original MG4 Electric GLB.

Run with Blender 4.5: blender -b --python-exit-code 1 --python scripts/render_hd_car.py -- MODEL OUTPUT [INDICES...]
The default renders 120 headings at each 5° tilt from -25° to +25°.
Use OUTPUT as a separate, non-commercial asset pack; --tilts 0 rebuilds the legacy row.
"""

import argparse
import json
import math
import shutil
import sys
from pathlib import Path

import bpy
from mathutils import Matrix, Vector
from bpy_extras.object_utils import world_to_camera_view


COUNT = 120
CAR_LENGTH = 4.287


def normalise_car():
    points = [obj.matrix_world @ Vector(vertex) for obj in bpy.context.scene.objects
              if obj.type == "MESH" for vertex in obj.bound_box]
    if not points:
        raise ValueError("The GLB contains no car mesh")
    low = Vector(tuple(min(p[i] for p in points) for i in range(3)))
    high = Vector(tuple(max(p[i] for p in points) for i in range(3)))
    length = high.y - low.y
    if length <= 0 or length <= high.x - low.x:
        raise ValueError("Expected the supplied MG4 GLB with its nose along negative Y")
    pivot = Vector(((low.x + high.x) / 2, (low.y + high.y) / 2, low.z))
    transform = Matrix.Scale(CAR_LENGTH / length, 4) @ Matrix.Translation(-pivot)
    for obj in bpy.context.scene.objects:
        if obj.parent is None:
            obj.matrix_world = transform @ obj.matrix_world


def tune_materials():
    # Keep the source paint colour, textures, body, optics, wheels and emblems.
    # Soften the configurator shaders under the stronger studio lighting.
    settings = {
        "blinn12.001": {"Roughness": .43, "Specular IOR Level": .28,
                        "Coat Weight": .12, "Coat Roughness": .35},
        "phong1": {"Roughness": .32},
        "blinn11": {"Roughness": .14, "Alpha": .12, "Emission Strength": .08},
        "phong5": {"Roughness": .12, "Alpha": .32, "Transmission Weight": .2},
        "Material.001": {"Emission Strength": 0.0},
        "calaveras prendidas": {"Emission Strength": 0.0},
    }
    for name, values in settings.items():
        material = bpy.data.materials.get(name)
        if material is None or material.node_tree is None:
            continue
        bsdf = next((node for node in material.node_tree.nodes if node.type == "BSDF_PRINCIPLED"), None)
        if bsdf:
            for field, value in values.items():
                bsdf.inputs[field].default_value = value
    tune_window_glass(bpy.data.materials["windowglass"])


def tune_window_glass(material):
    # The source mesh represents thin glazing. A Fresnel split keeps it clear
    # head-on and picks up sharper reflections towards the grazing angles.
    tree = material.node_tree
    tree.nodes.clear()
    clear = tree.nodes.new("ShaderNodeBsdfTransparent")
    clear.inputs["Color"].default_value = (.86, .86, .86, 1)
    reflection = tree.nodes.new("ShaderNodeBsdfGlossy")
    reflection.inputs["Color"].default_value = (.78, .78, .78, 1)
    reflection.inputs["Roughness"].default_value = .085
    fresnel = tree.nodes.new("ShaderNodeFresnel")
    fresnel.inputs["IOR"].default_value = 1.45
    mix = tree.nodes.new("ShaderNodeMixShader")
    output = tree.nodes.new("ShaderNodeOutputMaterial")
    tree.links.new(fresnel.outputs["Fac"], mix.inputs[0])
    tree.links.new(clear.outputs[0], mix.inputs[1])
    tree.links.new(reflection.outputs[0], mix.inputs[2])
    tree.links.new(mix.outputs[0], output.inputs["Surface"])


def aim(obj, point):
    obj.rotation_euler = (Vector(point) - obj.location).to_track_quat("-Z", "Y").to_euler()


def softbox(name, energy, width, height):
    light = bpy.data.lights.new(name, "AREA")
    light.energy, light.shape, light.size, light.size_y = energy, "RECTANGLE", width, height
    obj = bpy.data.objects.new(name, light)
    bpy.context.collection.objects.link(obj)
    return obj


def main(argv):
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("model", type=Path)
    parser.add_argument("output", type=Path)
    parser.add_argument("frames", nargs="*", type=int)
    parser.add_argument("--tilts", default="-25,-20,-15,-10,-5,0,5,10,15,20,25",
                        help="Comma-separated multiples of 5 degrees; 0 is the original camera")
    options = parser.parse_args(argv)
    if any(not 0 <= frame < COUNT for frame in options.frames):
        parser.error(f"frame indices must be between 0 and {COUNT - 1}")
    tilts = sorted(set(map(int, options.tilts.split(","))))
    if any(t < -25 or t > 25 or t % 5 for t in tilts):
        parser.error("tilts must be multiples of 5 between -25 and 25")
    if any(i < 0 or i >= COUNT for i in options.frames):
        parser.error("frame index outside 0–119")
    output = options.output.resolve()
    output.mkdir(parents=True, exist_ok=True)
    bpy.ops.wm.read_factory_settings(use_empty=True)
    bpy.ops.import_scene.gltf(filepath=str(options.model.resolve()))
    normalise_car()
    tune_materials()
    # Share the paint material so the roof is tinted with the body in the widget.
    bpy.data.objects["Techo"].data.materials[0] = bpy.data.materials["blinn12.001"]

    scene = bpy.context.scene
    scene.render.engine = "CYCLES"
    scene.cycles.samples = 12
    scene.cycles.use_denoising = True
    scene.cycles.max_bounces = 4
    scene.cycles.transparent_max_bounces = 8
    scene.render.use_persistent_data = True
    scene.render.resolution_x, scene.render.resolution_y = 640, 380
    scene.render.resolution_percentage = 100
    scene.render.film_transparent = True
    scene.render.image_settings.file_format = "WEBP"
    scene.render.image_settings.color_mode = "RGBA"
    scene.render.image_settings.quality = 93
    scene.view_settings.view_transform = "AgX"
    scene.world = bpy.data.worlds.new("Studio ambience")
    scene.world.use_nodes = True
    background = scene.world.node_tree.nodes.get("Background")
    background.inputs["Color"].default_value = (.58, .69, .86, 1)
    background.inputs["Strength"].default_value = .35
    moon = softbox("Moon key", 1120, 5.5, 5.5)
    moon.data.color = (.85, .91, 1.0)

    camera = bpy.data.objects.new("Orbit camera", bpy.data.cameras.new("Orbit camera"))
    bpy.context.collection.objects.link(camera)
    scene.camera = camera
    camera.data.lens = 68
    camera.data.clip_start = .1
    camera.data.clip_end = 50
    head = [((-0.41, -2.04, .79), (-.80, -1.73, .88)),
            ((.41, -2.04, .79), (.80, -1.73, .88))]
    tail = [((-.06, 2.08, .96), (-.81, 1.96, 1.02)),
            ((.06, 2.08, .96), (.81, 1.96, 1.02))]
    stop = [((-.33, 1.83, 1.37), (.33, 1.83, 1.37))]
    # Keep the camera radius fixed across every view.
    base_elevation = math.atan2(3.8 - .76, 9.8)
    radius = math.hypot(9.8, 3.8 - .76)
    target = Vector((0, 0, .76))
    for tilt in tilts:
        row = output if tilt == 0 else output / f"tilt_{tilt}"
        row.mkdir(parents=True, exist_ok=True)
        lamp_frames = []
        elevation = base_elevation + math.radians(tilt)
        horizontal = radius * math.cos(elevation)
        # Preserve the original framing at neutral tilt, zoom out for steeper angles.
        extent = 4.6 * abs(math.sin(elevation)) + 1.5 * math.cos(elevation)
        camera.data.lens = 68 * min(1.0, 2.8 / extent)
        for i in range(COUNT):
            angle = math.tau * i / COUNT
            camera.location = (-horizontal * math.sin(angle), -horizontal * math.cos(angle),
                               target.z + radius * math.sin(elevation))
            aim(camera, target)
            moon.location = target + camera.rotation_euler.to_quaternion() @ Vector((-4.6, 3.8, 3.8))
            aim(moon, target)
            bpy.context.view_layer.update()
            def segment(points):
                coords = [world_to_camera_view(scene, camera, Vector(point)) for point in points]
                return [value for p in coords for value in (round(p.x, 5), round(1 - p.y, 5))]
            lamp_frames.append([segment(p) for p in head + tail + stop])
            if options.frames and i not in options.frames:
                continue
            scene.render.filepath = str(row / f"car_{i:03}.webp")
            bpy.ops.render.render(write_still=True)
        if all((row / f"car_{i:03}.webp").is_file() for i in range(COUNT)):
            (row / "lamps.json").write_text(json.dumps(lamp_frames, separators=(",", ":")), encoding="utf-8")
    if all((output / f"car_{i:03}.webp").is_file() for i in range(COUNT)):
        attribution = Path(__file__).resolve().parents[1] / "licenses" / "mg4-hd-ATTRIBUTION.txt"
        shutil.copyfile(attribution, output / "ATTRIBUTION.txt")


if __name__ == "__main__":
    main(sys.argv[sys.argv.index("--") + 1:])
