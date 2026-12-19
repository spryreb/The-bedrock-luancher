package com.example.bedrocklauncher

import android.content.Context
import android.net.Uri
import android.util.Base64

/**
 * Turns a replay into ONE Python file for Blender.
 * In Blender: Scripting tab -> Open -> pick the .py file -> Run Script.
 * It builds every recorded block, the players (moving over time),
 * the camera (with your keyframes) and timeline markers for packs and voice.
 */
object BlenderExport {
    fun script(r: Replay): String {
        val b64 = Base64.encodeToString(r.toJson().toString().toByteArray(Charsets.UTF_8), Base64.NO_WRAP)
        return HEADER + "DATA_B64 = \"" + b64 + "\"\n" + BODY
    }

    fun exportTo(ctx: Context, r: Replay, out: Uri) {
        ctx.contentResolver.openOutputStream(out)!!.use { it.write(script(r).toByteArray(Charsets.UTF_8)) }
    }

    private const val HEADER = "# Spry CLIENT BE replay -> Blender\n# Run this in Blender: Scripting tab > Open > Run Script\n"

    private const val BODY = """
import bpy
import json
import base64
import math
import colorsys

DATA = json.loads(base64.b64decode(DATA_B64).decode("utf-8"))
FPS = 30
CAM_HEIGHT = 14.0

scene = bpy.context.scene
scene.render.fps = FPS
scene.frame_start = 1
scene.frame_end = max(2, int(DATA["durationMs"] / 1000.0 * FPS) + 1)


def frame_of(ms):
    return 1 + int(round(ms / 1000.0 * FPS))


def mc(x, y, z):
    # Minecraft: x east, y up, z south.   Blender: x east, y north, z up.
    return (x, -z, y)


root = bpy.data.collections.new("Replay " + DATA["name"])
scene.collection.children.link(root)


def add(obj):
    root.objects.link(obj)
    return obj


# ---- one cube mesh, copied per block type so each type gets its own colour ----
cube = bpy.data.meshes.new("block_mesh")
verts = [(-.5, -.5, -.5), (.5, -.5, -.5), (.5, .5, -.5), (-.5, .5, -.5),
         (-.5, -.5, .5), (.5, -.5, .5), (.5, .5, .5), (-.5, .5, .5)]
faces = [(0, 1, 2, 3), (4, 7, 6, 5), (0, 4, 5, 1), (1, 5, 6, 2), (2, 6, 7, 3), (3, 7, 4, 0)]
cube.from_pydata(verts, [], faces)
cube.update()

meshes = {}


def mesh_for(block_id):
    if block_id in meshes:
        return meshes[block_id]
    hue = (sum(ord(c) * (i + 1) for i, c in enumerate(block_id)) % 360) / 360.0
    r, g, b = colorsys.hsv_to_rgb(hue, 0.45, 0.8)
    mat = bpy.data.materials.new(block_id)
    mat.diffuse_color = (r, g, b, 1.0)
    me = cube.copy()
    me.name = block_id
    me.materials.append(mat)
    meshes[block_id] = me
    return me


# ---- blocks ----
for entry in DATA.get("blocks", []):
    bx, by, bz, bid = entry
    o = bpy.data.objects.new(bid, mesh_for(bid))
    o.location = mc(bx + 0.5, by + 0.5, bz + 0.5)
    add(o)

# ---- players ----
voice = DATA.get("voice", [])
EYE_OFFSET = 0.0   # raise this (try 1.62) if the first-person cameras sit too low
for tr in DATA.get("tracks", []):
    is_mob = tr["player"].startswith("mob_")
    o = bpy.data.objects.new(tr["player"], mesh_for("mob" if is_mob else "player"))
    o.scale = (0.4, 0.4, 0.8) if is_mob else (0.6, 0.6, 1.8)
    add(o)
    has_rot = len(tr["points"]) > 0 and len(tr["points"][0]) >= 6
    for p in tr["points"]:
        o.location = mc(p[1], p[2], p[3])
        o.keyframe_insert(data_path="location", frame=frame_of(p[0]))
        if len(p) >= 6:
            o.rotation_euler = (0, 0, math.radians(p[4] + 180))
            o.keyframe_insert(data_path="rotation_euler", frame=frame_of(p[0]))
    if has_rot and not is_mob:
        # a first-person camera that follows this player's eyes and view direction
        pov_data = bpy.data.cameras.new("POV " + tr["player"])
        pov = add(bpy.data.objects.new("POV " + tr["player"], pov_data))
        for p in tr["points"]:
            pov.location = mc(p[1], p[2] + EYE_OFFSET, p[3])
            pov.rotation_euler = (math.radians(90 + p[5]), 0, math.radians(p[4] + 180))
            pov.keyframe_insert(data_path="location", frame=frame_of(p[0]))
            pov.keyframe_insert(data_path="rotation_euler", frame=frame_of(p[0]))
    o["speaking"] = 0.0
    o.keyframe_insert(data_path='["speaking"]', frame=1)
    for ev in voice:
        if ev["p"] == tr["player"]:
            o["speaking"] = 1.0 if ev["s"] else 0.0
            o.keyframe_insert(data_path='["speaking"]', frame=frame_of(ev["t"]))

# ---- camera ----
cam_data = bpy.data.cameras.new("Replay camera")
cam = add(bpy.data.objects.new("Replay camera", cam_data))
scene.camera = cam
kfs = DATA.get("keyframes", [])
if kfs:
    for k in kfs:
        if "pitch" in k:
            # camera path imported from a Playback project: full 3D pose
            cam.location = mc(k["x"], k.get("y", CAM_HEIGHT), k["z"])
            cam.rotation_euler = (math.radians(90 + k["pitch"]), 0, math.radians(k["yaw"] + 180))
            if "fov" in k:
                vertical = math.radians(k["fov"])
                cam_data.angle = 2 * math.atan(math.tan(vertical / 2) * 16 / 9)
                cam_data.keyframe_insert(data_path="lens", frame=frame_of(k["t"]))
        else:
            cam.location = mc(k["x"], CAM_HEIGHT, k["z"])
            cam.rotation_euler = (math.radians(60), 0, math.radians(-k["yaw"] - 90))
        cam.keyframe_insert(data_path="location", frame=frame_of(k["t"]))
        cam.keyframe_insert(data_path="rotation_euler", frame=frame_of(k["t"]))
else:
    starts = [t["points"][0] for t in DATA.get("tracks", []) if t["points"]]
    cx = sum(p[1] for p in starts) / len(starts) if starts else 0.0
    cz = sum(p[3] for p in starts) / len(starts) if starts else 0.0
    cam.location = mc(cx, CAM_HEIGHT * 1.5, cz + 12)
    cam.rotation_euler = (math.radians(50), 0, 0)

# ---- timeline markers: resource packs and voice chat ----
for ev in DATA.get("resourcePacks", []):
    scene.timeline_markers.new("Packs: " + ", ".join(ev["packs"]), frame=frame_of(ev["t"]))
for ev in voice:
    scene.timeline_markers.new(ev["p"] + (" talking" if ev["s"] else " stopped"), frame=frame_of(ev["t"]))

print("Replay imported: %d blocks, %d players" % (len(DATA.get("blocks", [])), len(DATA.get("tracks", []))))
"""
}
