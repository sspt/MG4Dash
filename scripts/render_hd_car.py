"""Render the optional MG4Dash turntable from the original MG4 Electric GLB.

Run with Blender 4.5: blender -b --python-exit-code 1 --python scripts/render_hd_car.py -- MODEL OUTPUT [INDICES...]
The default renders all 120 angles. Use OUTPUT/car_NNN.webp as a separate, non-commercial asset pack.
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
        "blinn12.001": {"Roughness": .32, "Coat Weight": .14, "Coat Roughness": .29},
        "windowglass": {"Roughness": .16, "Alpha": .17, "Specular IOR Level": .23},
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
    options = parser.parse_args(argv)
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
    lamp_frames = []
    head = [((-0.41, -2.04, .79), (-.80, -1.73, .88)),
            ((.41, -2.04, .79), (.80, -1.73, .88))]
    tail = [((-.06, 2.08, .96), (-.81, 1.96, 1.02)),
            ((.06, 2.08, .96), (.81, 1.96, 1.02))]
    stop = [((-.33, 1.83, 1.37), (.33, 1.83, 1.37))]
    # Keep the transparent frame the same size at all angles for an even turntable.
    for i in range(COUNT):
        if not 0 <= i < COUNT:
            raise ValueError(f"Frame {i} is outside 0–{COUNT - 1}")
        angle = math.tau * i / COUNT
        camera.location = (-9.8 * math.sin(angle), -9.8 * math.cos(angle), 3.8)
        target = Vector((0, 0, .76))
        aim(camera, target)
        # Camera-space X is screen right, so the key stays on the left throughout the orbit.
        moon.location = target + camera.rotation_euler.to_quaternion() @ Vector((-4.6, 3.8, 3.8))
        aim(moon, target)
        bpy.context.view_layer.update()
        def segment(points):
            coords = [world_to_camera_view(scene, camera, Vector(point)) for point in points]
            return [value for p in coords for value in (round(p.x, 5), round(1 - p.y, 5))]
        lamp_frames.append([segment(p) for p in head + tail + stop])
        if options.frames and i not in options.frames:
            continue
        scene.render.filepath = str(output / f"car_{i:03}.webp")
        bpy.ops.render.render(write_still=True)
    if all((output / f"car_{i:03}.webp").is_file() for i in range(COUNT)):
        (output / "lamps.json").write_text(json.dumps(lamp_frames, separators=(",", ":")), encoding="utf-8")
        attribution = Path(__file__).resolve().parents[1] / "licenses" / "mg4-hd-ATTRIBUTION.txt"
        shutil.copyfile(attribution, output / "ATTRIBUTION.txt")


if __name__ == "__main__":
    main(sys.argv[sys.argv.index("--") + 1:])
