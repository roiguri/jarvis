"""Build the rigged 3D Jarvis model from scratch, proportioned to the `jarvis_3d_concept_*` renders.

Frame: Blender Z-up, metres-like units, feet on Z=0, crown at about 1.21. The robot faces -Y, and
`_L` parts sit on -X (viewer-left, the waving arm). Every pivot rests with an identity rotation, so
an animation angle always means the same anatomical direction on both sides.

Usage:
    avatar/.venv-3d/bin/python avatar/build_jarvis_3d.py     # writes <work>/jarvis_3d_rigged.blend
"""

import math
import os
from pathlib import Path

import bpy
import numpy as np
import sdf_mesh as sdf
from mathutils import Vector
from sdf_mesh import cut, groove, intersect, mesh_object, smooth_interp, union

# Renders and intermediates live outside git (avatar/out/ is ignored).
WORK_DIR = Path(os.environ.get("JARVIS_AVATAR_WORK", Path(__file__).resolve().parent / "out"))
WORK_DIR.mkdir(parents=True, exist_ok=True)
RIGGED_BLEND = WORK_DIR / "jarvis_3d_rigged.blend"

SIDES = (("L", -1.0), ("R", 1.0))

# World-space joint positions for the right-hand side; the left side mirrors X.
HIPS = Vector((0.0, 0.0, 0.500))
SPINE = Vector((0.0, 0.0, 0.572))
CHEST = Vector((0.0, 0.0, 0.660))
NECK = Vector((0.0, 0.004, 0.870))
HEAD = Vector((0.0, 0.0, 1.060))
SHOULDER = Vector((0.156, 0.002, 0.797))
HIP_JOINT = Vector((0.072, 0.0, 0.492))
UPPER_ARM_LEN = 0.150
FOREARM_LEN = 0.132
THIGH_LEN = 0.207
SHIN_LEN = 0.197
ANKLE_HEIGHT = HIP_JOINT.z - THIGH_LEN - SHIN_LEN

# name: (base color, roughness, metallic, coat, emission color, emission strength)
PALETTE = {
    "Unified_Cream": ("#ECDCBA", 0.42, 0.0, 0.10, None, 0.0),
    "Unified_Slate": ("#3B5777", 0.42, 0.05, 0.12, None, 0.0),
    "Unified_Dark": ("#23262C", 0.42, 0.10, 0.08, None, 0.0),
    "Mat_EarAccent": ("#9A4A42", 0.42, 0.0, 0.10, None, 0.0),
    "Mat_BadgeCore": ("#A8443A", 0.40, 0.0, 0.10, None, 0.0),
    "Mat_BadgeRing": ("#4A6078", 0.40, 0.10, 0.10, None, 0.0),
    "Mat_VisorBack": ("#040405", 0.90, 0.0, 0.0, None, 0.0),
}


def srgb_to_linear(hex_color: str) -> tuple[float, float, float, float]:
    h = hex_color.lstrip("#")
    c = [int(h[i : i + 2], 16) / 255.0 for i in (0, 2, 4)]
    return (*[v / 12.92 if v <= 0.04045 else ((v + 0.055) / 1.055) ** 2.4 for v in c], 1.0)


# --- Materials --------------------------------------------------------------------------------


def make_material(name: str) -> bpy.types.Material:
    hex_c, rough, metal, coat, em_hex, em = PALETTE[name]
    mat = bpy.data.materials.new(name)
    mat.use_nodes = True
    bsdf = mat.node_tree.nodes["Principled BSDF"]
    bsdf.inputs["Base Color"].default_value = srgb_to_linear(hex_c)
    bsdf.inputs["Roughness"].default_value = rough
    bsdf.inputs["Metallic"].default_value = metal
    bsdf.inputs["Coat Weight"].default_value = coat
    bsdf.inputs["Coat Roughness"].default_value = 0.22
    if em_hex:
        bsdf.inputs["Emission Color"].default_value = srgb_to_linear(em_hex)
        bsdf.inputs["Emission Strength"].default_value = em
    return mat


def make_image(name: str, rgba: np.ndarray) -> bpy.types.Image:
    """Pack an (H, W, 4) sRGB array, row 0 at the bottom, as an embedded PNG."""
    h, w = rgba.shape[:2]
    img = bpy.data.images.new(name, w, h, alpha=True)
    img.alpha_mode = "STRAIGHT"
    img.pixels.foreach_set(np.clip(rgba, 0, 1).astype(np.float32).ravel())
    img.file_format = "PNG"
    img.pack()
    return img


def make_textured(name: str, img: bpy.types.Image, emission: float, rough: float, alpha: bool, coat: float = 0.0, lit: bool = True):
    mat = bpy.data.materials.new(name)
    mat.use_nodes = True
    nt = mat.node_tree
    bsdf = nt.nodes["Principled BSDF"]
    tex = nt.nodes.new("ShaderNodeTexImage")
    tex.image = img
    bsdf.inputs["Roughness"].default_value = rough
    bsdf.inputs["Coat Weight"].default_value = coat
    bsdf.inputs["Coat Roughness"].default_value = 0.05
    if lit:
        nt.links.new(tex.outputs["Color"], bsdf.inputs["Base Color"])
    else:
        bsdf.inputs["Base Color"].default_value = (0, 0, 0, 1)
    if emission:
        nt.links.new(tex.outputs["Color"], bsdf.inputs["Emission Color"])
        bsdf.inputs["Emission Strength"].default_value = emission
    if alpha:
        nt.links.new(tex.outputs["Alpha"], bsdf.inputs["Alpha"])
        mat.surface_render_method = "BLENDED"
    return mat


def eye_image() -> bpy.types.Image:
    """Amber LED: gold core, deeper rim, faint scanlines. Saturated on purpose: AgX bleaches emitters."""
    h, w = 160, 96
    y, x = np.mgrid[0:h, 0:w]
    u, v = (x + 0.5) / w * 2 - 1, (y + 0.5) / h * 2 - 1
    edge = np.clip(np.maximum(np.abs(u) ** 3, np.abs(v) ** 5), 0, 1)
    core, rim = np.array([1.00, 0.72, 0.02]), np.array([1.00, 0.48, 0.00])
    rgb = core + (rim - core) * edge[..., None]
    rgb *= (0.93 + 0.07 * np.cos(y * 2 * np.pi / 6))[..., None]
    return make_image("Tex_Eye", np.dstack([rgb, np.ones((h, w))]))


def halo_image() -> bpy.types.Image:
    n = 128
    y, x = np.mgrid[0:n, 0:n]
    r = np.hypot((x + 0.5) / n * 2 - 1, (y + 0.5) / n * 2 - 1)
    a = np.clip(1 - r, 0, 1) ** 2.4 * 0.42
    rgb = np.broadcast_to(np.array([1.0, 0.60, 0.08]), (n, n, 3))
    return make_image("Tex_EyeHalo", np.dstack([rgb, a]))


def visor_image() -> bpy.types.Image:
    """Soft studio-window reflections; Filament lights us with SH only, so it has nothing to mirror."""
    h, w = 256, 512
    y, x = np.mgrid[0:h, 0:w]
    u, v = (x + 0.5) / w * 2 - 1, (y + 0.5) / h * 2 - 1

    def step(lo, hi, t):
        t = np.clip((t - lo) / (hi - lo), 0, 1)
        return t * t * (3 - 2 * t)

    slant = u + 0.22 * v
    pane = step(-0.02, 0.06, slant) * step(0.56, 0.48, slant) * step(0.20, 0.42, v)
    pane *= 0.75 + 0.25 * step(0.25, 0.21, np.abs(slant - 0.02) % 1.0)
    side = step(-0.94, -0.80, u) * step(-0.52, -0.66, u) * step(-0.75, 0.6, v) * 0.35
    low = step(-0.55, -0.98, v) * 0.16
    a = np.clip(0.30 * pane * step(0.1, 1.0, v) + 0.16 * side + 0.5 * low, 0, 1) + 0.025
    # Vanish before the rim, where the panel tucks under the helmet lip.
    qx = np.abs(u) * VISOR_HALF[0] - (VISOR_HALF[0] - VISOR_CORNER)
    qy = np.abs(v) * VISOR_HALF[1] - (VISOR_HALF[1] - VISOR_CORNER)
    inset = VISOR_CORNER - np.hypot(np.maximum(qx, 0), np.maximum(qy, 0)) - np.minimum(np.maximum(qx, qy), 0)
    a = a * step(0.003, 0.010, inset)
    rgb = np.broadcast_to(np.array([0.93, 0.92, 0.90]), (h, w, 3)) * np.clip(a / 0.10, 0.1, 1)[..., None]
    return make_image("Tex_VisorReflection", np.dstack([rgb, a]))


# --- Scene helpers ----------------------------------------------------------------------------


def pivot(name: str, world: Vector, parent: bpy.types.Object | None = None) -> bpy.types.Object:
    e = bpy.data.objects.new(name, None)
    bpy.context.collection.objects.link(e)
    e.parent = parent
    e["world"] = tuple(world)
    e.location = world - Vector(parent["world"]) if parent else world
    return e


def mirrored(v: Vector, sgn: float) -> Vector:
    return Vector((v.x * sgn, v.y, v.z))


def raw_mesh(name, verts, faces, mat, parent, uvs=None, normals=None) -> bpy.types.Object:
    m = bpy.data.meshes.new(name)
    m.from_pydata([tuple(v) for v in verts], [], faces)
    m.materials.append(mat)
    m.polygons.foreach_set("use_smooth", [True] * len(m.polygons))
    if uvs is not None:
        layer = m.uv_layers.new(name="UVMap")
        for loop in m.loops:
            layer.data[loop.index].uv = uvs[loop.vertex_index]
    if normals is not None:
        m.normals_split_custom_set_from_vertices([tuple(n) for n in normals])
    m.update()
    o = bpy.data.objects.new(name, m)
    bpy.context.collection.objects.link(o)
    o.parent = parent
    return o


def join_into(obj: bpy.types.Object, *others: bpy.types.Object) -> bpy.types.Object:
    """Merge meshes under one node (saves draw nodes and keeps blink scaling in one place)."""
    bpy.ops.object.select_all(action="DESELECT")
    for o in (*others, obj):
        o.select_set(True)
    bpy.context.view_layer.objects.active = obj
    bpy.ops.object.join()
    return obj


# --- Head -------------------------------------------------------------------------------------

HEAD_RADII = (0.151, 0.146, 0.151)
HEAD_POWER = 2.32
VISOR_HALF = (0.125, 0.0600)
VISOR_CORNER = 0.050
VISOR_Z = -0.024


def head_surface(p: np.ndarray) -> np.ndarray:
    return sdf.superellipsoid(p, (0, 0, 0), HEAD_RADII, HEAD_POWER)


def wrap_coords(p: np.ndarray) -> tuple[np.ndarray, np.ndarray]:
    """Unroll the face: arc length around Z from dead ahead, and height."""
    return 0.148 * np.arctan2(p[:, 0], -p[:, 1]), p[:, 2]


def visor_outline(p: np.ndarray, grow: float = 0.0) -> np.ndarray:
    u, v = wrap_coords(p)
    r = VISOR_CORNER + grow
    qx = np.abs(u) - (VISOR_HALF[0] + grow - r)
    qy = np.abs(v - VISOR_Z) + 0.005 * np.minimum(u / VISOR_HALF[0], 1) ** 2 - (VISOR_HALF[1] + grow - r)
    return np.hypot(np.maximum(qx, 0), np.maximum(qy, 0)) + np.minimum(np.maximum(qx, qy), 0) - r


def helmet_field(p: np.ndarray) -> np.ndarray:
    body = head_surface(p)
    back = p[:, 1] + 0.004 - smooth_interp(p[:, 2], (-0.16, -0.05, 0.03, 0.16), (0.030, 0.004, 0.012, 0.070))
    body = np.where(p[:, 1] < 0.12, groove(body, back * 0.92, 0.0015, 0.0026), body)
    recess = np.maximum(visor_outline(p), -(head_surface(p) + 0.020))
    recess = np.where(p[:, 1] < 0, recess, 1.0)
    return cut(body, recess, 0.011)


def visor_bowl(p: np.ndarray) -> np.ndarray:
    """Black tray lining the visor cut-out: floor clear of the darting eyes, rim just short of the glass."""
    depth = head_surface(p)
    tray = np.maximum(np.maximum(visor_outline(p, 0.0035), depth + 0.0085), -(depth + 0.024))
    hollow = np.maximum(visor_outline(p, -0.0020), -(depth + 0.0190))
    return np.where(p[:, 1] < 0, np.maximum(tray, -hollow), 1.0)


def band_field(p: np.ndarray) -> np.ndarray:
    ang = np.abs(np.arctan2(p[:, 0], -p[:, 1]))
    t = np.clip(ang / (math.pi / 2), 0, 1.25)
    zc = 0.088 - 0.110 * t**2.4
    slope = 0.110 * 2.4 * t**1.4 / (math.pi / 2) / 0.145
    half = 0.0275 - 0.004 * np.clip(t, 0, 1)
    strip = np.abs(p[:, 2] - zc) / np.sqrt(1 + slope**2) - half
    shell = np.maximum(head_surface(p) - 0.0085, -(head_surface(p) + 0.006))
    ends = (ang - math.radians(86)) * 0.14
    return intersect(intersect(shell, strip, 0.008), ends, 0.004)


def head_point(u: float, v: float, depth: float) -> np.ndarray:
    """Point on the head surface at unrolled (u, v), pushed `depth` inwards."""
    ang = u / 0.148
    k = HEAD_POWER
    rx, ry, rz = (r - depth for r in HEAD_RADII)
    rem = max(1e-6, 1 - (abs(v) / rz) ** k)
    s = (rem / (abs(math.sin(ang) / rx) ** k + abs(math.cos(ang) / ry) ** k)) ** (1 / k)
    return np.array([s * math.sin(ang), -s * math.cos(ang), v])


def face_patch(name, mat, parent, center, outline, depth: float, rings: int, uv_half, slab: float = 0.0, spine=None):
    """Curved panel that follows the visor. `outline` lists its (du, dv) rim points around `center`;
    a shape its centre cannot see all of gives the inner `spine` point each rim point grows from."""
    cu, cv = center
    origin = head_point(cu, cv, depth)
    n = len(outline)
    pts = [(0.0, 0.0)]
    for r in range(1, rings + 1):
        pts += [(a + (du - a) * r / rings, b + (dv - b) * r / rings) for (du, dv), (a, b) in zip(outline, spine or [(0.0, 0.0)] * n)]
    verts = [head_point(cu + a, cv + b, depth) - origin for a, b in pts]
    uvs = [(0.5 + a / uv_half[0] / 2, 0.5 + b / uv_half[1] / 2) for a, b in pts]
    normals = []
    for a, b in pts:
        q = head_point(cu + a, cv + b, depth)[None]
        g = np.array([(head_surface(q + e) - head_surface(q - e))[0] for e in np.eye(3) * 1e-4])
        normals.append(g / np.linalg.norm(g))
    if spine:
        first = len(verts)
        verts += [head_point(cu + a, cv + b, depth) - origin for a, b in spine]
        uvs += [(0.5 + a / uv_half[0] / 2, 0.5 + b / uv_half[1] / 2) for a, b in spine]
        normals += normals[1:1 + n]
        faces = [(first + i, 1 + i, 1 + (i + 1) % n, first + (i + 1) % n) for i in range(n) if math.dist(spine[i], spine[(i + 1) % n]) > 1e-6]
        faces += [(first + i, 1 + i, 1 + (i + 1) % n) for i in range(n) if math.dist(spine[i], spine[(i + 1) % n]) <= 1e-6]
    else:
        faces = [(0, 1 + i, 1 + (i + 1) % n) for i in range(n)]
    for r in range(rings - 1):
        a, b = 1 + r * n, 1 + (r + 1) * n
        faces += [(a + i, b + i, b + (i + 1) % n, a + (i + 1) % n) for i in range(n)]
    if slab:
        rim, base = 1 + (rings - 1) * n, len(verts)
        for i in range(n):
            a, b = outline[i]
            verts.append(head_point(cu + a, cv + b, depth + slab) - origin)
            uvs.append(uvs[rim + i])
            normals.append(normals[rim + i])
        faces += [(rim + i, base + i, base + (i + 1) % n, rim + (i + 1) % n) for i in range(n)]
    o = raw_mesh(name, verts, faces, mat, parent, uvs, normals)
    o.location = origin
    return o


def stadium(hw: float, hh: float, corner: float, n: int = 48) -> list[tuple[float, float]]:
    """Rounded rectangle, counter-clockwise from outside."""
    out = []
    for i in range(n):
        a = 2 * math.pi * (i + 0.5) / n
        c, s = math.cos(a), math.sin(a)
        out.append((math.copysign(hw - corner, c) + corner * c, math.copysign(hh - corner, s) + corner * s))
    return out


def arch(n: int = 18, cap: int = 7) -> tuple[list[tuple[float, float]], list[tuple[float, float]]]:
    """Happy ^ eye: a plump arc with rounded feet. Returns its rim and the centreline under each rim point."""
    def centre(a):
        return np.array([0.0205 * math.cos(a), -0.0105 + 0.0180 * math.sin(a)])

    rim, spine = [], []

    def add(a, turn):
        t = np.array([-0.0205 * math.sin(a), 0.0180 * math.cos(a)])
        out = np.array([t[1], -t[0]]) / np.linalg.norm(t)
        c, s = math.cos(turn), math.sin(turn)
        out = np.array([c * out[0] - s * out[1], s * out[0] + c * out[1]])
        rim.append(tuple(centre(a) + out * (0.0055 + 0.0028 * math.sin(a))))
        spine.append(tuple(centre(a)))

    for a in np.linspace(0, math.pi, n):
        add(a, 0.0)
    for k in range(1, cap):
        add(math.pi, math.pi * k / cap)
    for a in np.linspace(math.pi, 0, n):
        add(a, math.pi)
    for k in range(1, cap):
        add(0.0, math.pi + math.pi * k / cap)
    return rim, spine


def lidded(hw: float, hh: float, corner: float, top: float, slope: float = 0.0, n: int = 48) -> list[tuple[float, float]]:
    """`stadium` with its top lowered to the line `top + slope * x`, keeping every corner round."""
    k = 0.011

    def field(x, y):
        qx, qy = abs(x) - hw + corner, abs(y) - hh + corner
        body = math.hypot(max(qx, 0.0), max(qy, 0.0)) + min(max(qx, qy), 0.0) - corner
        lid = (y - top - slope * x) / math.hypot(1.0, slope)
        h = max(k - abs(body - lid), 0.0) / k
        return max(body, lid) + h * h * k / 4

    out = []
    for i in range(n):
        a = 2 * math.pi * (i + 0.5) / n
        c, s = math.cos(a), math.sin(a)
        near, far = 0.0, hw + hh
        for _ in range(40):
            mid = (near + far) / 2
            near, far = (mid, far) if field(mid * c, mid * s) < 0 else (near, mid)
        out.append((near * c, near * s))
    return out


def eye_shapes(sgn: float) -> dict[str, tuple]:
    """kind: (rim, spine, half size). `sgn` is +1 for the eye on +X, so +x * sgn points away from the nose."""
    rest = stadium(0.0165, 0.0275, 0.0160)
    return {
        "Neutral": (rest, None, (0.0165, 0.0275)),
        "Happy": (*arch(), (0.0260, 0.0165)),
        "Concerned": (lidded(0.0175, 0.0275, 0.0165, top=0.0150, slope=-0.55 * sgn), None, (0.0165, 0.0275)),
        "Surprised": (stadium(0.0205, 0.0310, 0.0200), None, (0.0205, 0.0310)),
        "Unsure": (lidded(0.0165, 0.0275, 0.0160, top=0.0190, slope=-0.18 * sgn), None, (0.0165, 0.0275)),
    }


def curved_mouth(hw: float, bend: float, thick: float, wave: float = 0.0, n: int = 24, cap: int = 6):
    """Rounded stroke; `bend` > 0 turns the corners down, `wave` makes it an S. Returns rim and spine."""
    def centre(t):
        return np.array([hw * t, bend * (0.5 - t * t) + wave * math.sin(math.pi * t)])

    def normal(t):
        d = np.array([hw, -2 * bend * t + wave * math.pi * math.cos(math.pi * t)])
        return np.array([-d[1], d[0]]) / np.linalg.norm(d)

    rim, spine = [], []
    for t in np.linspace(1, -1, n):
        rim.append(tuple(centre(t) + thick * normal(t)))
        spine.append(tuple(centre(t)))
    for end, first in ((-1.0, normal(-1.0)), (1.0, -normal(1.0))):
        if end > 0:
            for t in np.linspace(-1, 1, n):
                rim.append(tuple(centre(t) - thick * normal(t)))
                spine.append(tuple(centre(t)))
        for k in range(1, cap):
            a = math.pi * k / cap
            c, s = math.cos(a), math.sin(a)
            rim.append(tuple(centre(end) + thick * np.array([c * first[0] - s * first[1], s * first[0] + c * first[1]])))
            spine.append(tuple(centre(end)))
    return rim, spine


def mouth_shapes() -> dict[str, tuple]:
    """kind: (rim, spine, half size) of each mouth fully open."""
    smile = [(0.0175 * math.cos(a), 0.0025 * math.cos(2 * a) + (0.0125 * math.sin(a) if math.sin(a) < 0 else 0.0))
             for a in np.linspace(0, 2 * math.pi, 41)[:-1]]
    return {
        "Neutral": (stadium(0.0150, 0.0080, 0.0078), None, (0.0150, 0.0080)),
        "Happy": (smile, None, (0.0175, 0.013)),
        "Concerned": (*curved_mouth(0.0120, 0.0060, 0.0046), (0.0170, 0.0100)),
        "Surprised": (stadium(0.0100, 0.0115, 0.0099), None, (0.0100, 0.0115)),
        "Unsure": (*curved_mouth(0.0135, 0.0, 0.0038, wave=0.0036), (0.0175, 0.0080)),
    }


def build_face(m: dict, head: bpy.types.Object) -> None:
    """One pair of eyes and one mouth per mood; the app shows one of each and hides the rest at zero scale."""
    for side, sgn in SIDES:
        at = (sgn * 0.0535, VISOR_Z + 0.002)
        for kind, (rim, spine, half) in eye_shapes(sgn).items():
            eye = face_patch(f"Eye_{kind}_{side}", m["Mat_EyeScanline"], head, at, rim, 0.0105, 4, half, slab=0.002, spine=spine)
            glow = [(math.cos(a) * half[0] * 2.1, math.sin(a) * half[1] * 1.7) for a in np.linspace(0, 2 * math.pi, 33)[:-1]]
            halo = face_patch("halo", m["Mat_EyeHalo"], head, at, glow, 0.0088, 5, (half[0] * 2.1, half[1] * 1.7))
            join_into(eye, halo)
            if kind != "Neutral":
                eye.scale = (0, 0, 0)

    for kind, (rim, spine, half) in mouth_shapes().items():
        mouth = face_patch(f"Mouth_{kind}", m["Mat_EyeScanline"], head, (0.0, VISOR_Z - 0.026), rim, 0.0105, 3, half, slab=0.002, spine=spine)
        mouth.scale = (0, 0, 0)


def build_head(m: dict, neck: bpy.types.Object) -> None:
    head = pivot("Head", HEAD, neck)
    box = 0.175
    mesh_object("Helmet_Shell", helmet_field, (-box,) * 3, (box,) * 3, m["Unified_Cream"],
                voxel=0.0017, tris=11000, parent=head)
    mesh_object("Visor_Bowl", visor_bowl, (-box, -box, -0.10), (box, 0.0, 0.05), m["Mat_VisorBack"],
                voxel=0.0016, tris=4000, parent=head)
    mesh_object("Head_Band", band_field, (-box, -box, -0.09), (box, 0.05, 0.13), m["Unified_Slate"],
                voxel=0.0015, tris=5000, parent=head)

    glass = [(a, b - math.copysign(0.005 * (a / VISOR_HALF[0]) ** 2, b)) for a, b in stadium(*(h + 0.0025 for h in VISOR_HALF), VISOR_CORNER + 0.0025, 72)]
    face_patch("Visor_Glass", m["Mat_VisorGlass"], head, (0.0, VISOR_Z), glass, 0.0046, 14, VISOR_HALF)

    build_face(m, head)

    ax = (1, 0, 0)
    for side, sgn in SIDES:
        ear = pivot(f"Ear_{side}", HEAD + Vector((sgn * 0.146, 0.004, -0.020)), head)
        b = 0.064

        def cup(p, sgn=sgn):
            q = p * (sgn, 1, 1)
            body = sdf.cylinder(q, (-0.012, 0, 0), ax, 0.0555, 0.031, 0.011)
            return cut(body, sdf.cylinder(q, (0.030, 0, 0), ax, 0.0425, 0.021, 0.004), 0.005)

        def ring(p, sgn=sgn):
            q = p * (sgn, 1, 1)
            return sdf.torus(q * (0.86, 1, 1), (0.0165 * 0.86, 0, 0), ax, 0.0345, 0.0098)

        def red(p, sgn=sgn):
            return sdf.ellipsoid(p * (sgn, 1, 1), (0.0135, 0, 0), (0.0110, 0.0290, 0.0290))

        mesh_object(f"Ear_Slate_{side}", cup, (-b,) * 3, (b,) * 3, m["Unified_Slate"], tris=3600, parent=ear)
        mesh_object(f"Ear_Cream_{side}", ring, (-b,) * 3, (b,) * 3, m["Unified_Cream"], tris=2600, parent=ear)
        mesh_object(f"Ear_Red_{side}", red, (-b,) * 3, (b,) * 3, m["Mat_EarAccent"], tris=900, parent=ear)


# --- Torso ------------------------------------------------------------------------------------


def chest_body(p: np.ndarray) -> np.ndarray:
    """Breastplate silhouette in world coordinates, before the hem and arm openings are cut."""
    zs = (0.600, 0.640, 0.700, 0.760, 0.800, 0.835, 0.900)
    wall = sdf.loft(p, zs, (0.117, 0.121, 0.130, 0.137, 0.138, 0.134, 0.120),
                    (0.086, 0.091, 0.101, 0.105, 0.100, 0.090, 0.078), 2.35, cy=(0, 0, -0.003, -0.005, -0.003, 0.0, 0.002))
    top = p[:, 2] - (0.884 - 2.0 * p[:, 0] ** 2 - 1.7 * p[:, 1] ** 2)
    return intersect(wall, top, 0.034)


def chest_hem(p: np.ndarray) -> np.ndarray:
    """Height of the chest's lower edge: a broad arch in front, almost level behind."""
    front = 0.050 * np.exp(-((np.abs(p[:, 0]) / 0.074) ** 2.6))
    back = 0.012 * np.exp(-((p[:, 0] / 0.07) ** 2))
    w = 1 / (1 + np.exp(p[:, 1] / 0.012))
    return 0.640 + front * w + back * (1 - w)


def chest_field(p: np.ndarray) -> np.ndarray:
    d = intersect(chest_body(p), (chest_hem(p) - p[:, 2]) * 0.85, 0.012)
    q = np.column_stack([np.abs(p[:, 0]), p[:, 1:]])
    socket = sdf.cylinder(q, (0.172, SHOULDER.y, 0.794), (1, 0, 0.12), 0.0665, 0.052)
    return cut(d, socket, 0.010)


def on_chest(x: float, z: float) -> np.ndarray:
    """Front-surface point of the breastplate at world (x, z)."""
    lo, hi = -0.2, 0.0
    for _ in range(40):
        mid = (lo + hi) / 2
        lo, hi = (lo, mid) if chest_field(np.array([[x, mid, z]]))[0] < 0 else (mid, hi)
    return np.array([x, hi, z])


def build_badge(m: dict, chest: bpy.types.Object) -> None:
    """Orbit emblem: a fine ring lying on the plate, a domed core, and two electrons on the ring."""
    base = np.array(CHEST)
    cx, cz, r = 0.060, 0.795, 0.0285
    root = pivot("Orbit_Badge", CHEST, chest)
    e = 1e-4
    grad = np.array([(chest_field(on_chest(cx, cz)[None] + d) - chest_field(on_chest(cx, cz)[None] - d))[0] for d in np.eye(3) * e])
    normal = grad / np.linalg.norm(grad)
    dots = (math.radians(48), math.radians(228))
    for i, start in enumerate(dots):
        path = []
        for a in np.linspace(start + 0.16, start + math.pi - 0.16, 26):
            path.append(on_chest(cx + r * math.cos(a), cz + r * math.sin(a)) + normal * 0.0006)
        verts, faces, k = [], [], 8
        for j, c in enumerate(path):
            t = path[min(j + 1, len(path) - 1)] - path[max(j - 1, 0)]
            t = t / np.linalg.norm(t)
            s = np.cross(normal, t)
            verts += [c - base + 0.0017 * (math.cos(b) * s + math.sin(b) * normal) for b in np.linspace(0, 2 * math.pi, k + 1)[:-1]]
        for j in range(len(path) - 1):
            faces += [(j * k + b, j * k + (b + 1) % k, (j + 1) * k + (b + 1) % k, (j + 1) * k + b) for b in range(k)]
        faces += [tuple(range(k))[::-1], tuple(range((len(path) - 1) * k, len(path) * k))]
        raw_mesh(f"Badge_Arc_{i}", verts, faces, m["Mat_BadgeRing"], root)

    def dome(name, at, radius, height, parent, tris):
        g = pivot(name + "_Piv", Vector(at), parent)
        o = mesh_object(name, lambda p: sdf.ellipsoid(p, (0, 0, 0), (radius, height, radius)), (-0.02,) * 3, (0.02,) * 3,
                        m["Mat_BadgeCore"], voxel=0.0009, tris=tris, parent=g)
        g.rotation_euler = Vector((0, -1, 0)).rotation_difference(Vector(normal)).to_euler()
        return o

    dome("Badge_Core", on_chest(cx, cz), 0.0118, 0.0052, root, 900)
    for i, a in enumerate(dots):
        dome(f"Badge_Dot_{i}", on_chest(cx + r * math.cos(a), cz + r * math.sin(a)), 0.0064, 0.0050, root, 500)


def build_torso(m: dict, hips: bpy.types.Object) -> tuple[bpy.types.Object, bpy.types.Object]:
    torso = pivot("Torso", SPINE, hips)
    chest = pivot("Chest", CHEST, torso)
    cream, dark, slate = m["Unified_Cream"], m["Unified_Dark"], m["Unified_Slate"]

    def abdomen(p):
        w = p + np.array(SPINE)
        d = sdf.loft(w, (0.545, 0.590, 0.640, 0.700), (0.104, 0.107, 0.111, 0.113), (0.078, 0.080, 0.084, 0.089), 2.35)
        d = intersect(d, np.abs(w[:, 2] - 0.627) - 0.083, 0.006)
        seam = np.abs(w[:, 0]) - smooth_interp(w[:, 2], (0.55, 0.62, 0.71), (0.049, 0.054, 0.066))
        return np.where(w[:, 1] < 0, groove(d, seam, 0.0012, 0.0022), d)

    mesh_object("Abdomen", abdomen, (-0.13, -0.11, -0.04), (0.13, 0.11, 0.15), cream, voxel=0.0017, tris=5500, parent=torso)

    off = np.array(CHEST)
    mesh_object("Chest_Plate", lambda p: chest_field(p + off), (-0.15, -0.125, -0.04), (0.15, 0.12, 0.23), cream,
                voxel=0.0017, tris=11000, parent=chest)

    # The gasket rings line the arm openings; the plug behind them closes the opening off.
    def gaskets(p):
        w = p + off
        q = np.column_stack([np.abs(w[:, 0]), w[:, 1:]])
        ring = sdf.torus(q * (0.80, 1, 1), (0.1255 * 0.80, SHOULDER.y, 0.7950), (1, 0, 0.12), 0.0565, 0.0090)
        return union(ring, sdf.cylinder(q, (0.108, SHOULDER.y, 0.798), (1, 0, 0.1), 0.058, 0.009, 0.004), 0.004)

    mesh_object("Shoulder_Gaskets", gaskets, (-0.15, -0.08, 0.05), (0.15, 0.08, 0.22), dark, tris=6000, parent=chest)

    def collar(p):
        """Sloping neckline trim: a rounded band laid on a cone, dipping towards the front."""
        w = p + off - np.array((0.0, -0.001, 0.8725))
        c, s = math.cos(math.radians(11)), math.sin(math.radians(11))
        y, z = w[:, 1] * c - w[:, 2] * s, w[:, 1] * s + w[:, 2] * c
        rad = np.hypot(w[:, 0], y) - 0.0765
        lean = math.radians(-24)
        along, over = rad * math.cos(lean) + z * math.sin(lean), -rad * math.sin(lean) + z * math.cos(lean)
        return np.hypot(np.maximum(np.abs(along) - 0.0105, 0), np.maximum(np.abs(over) - 0.0020, 0)) - 0.0085

    mesh_object("Collar_Slate", collar, (-0.115, -0.115, 0.15), (0.115, 0.115, 0.26), slate, tris=5000, parent=chest)

    neck = pivot("Neck", NECK, chest)
    noff = np.array(NECK)

    def neck_field(p):
        w = p + noff
        r = np.hypot(w[:, 0], w[:, 1] - 0.003)
        ribs = 0.0024 * np.cos((w[:, 2] - 0.884) * np.pi / 0.0165) ** 10
        return intersect(r - 0.0550 + ribs, np.abs(w[:, 2] - 0.888) - 0.045, 0.006)

    mesh_object("Neck_Dark", neck_field, (-0.065, -0.065, -0.04), (0.065, 0.065, 0.075), dark, tris=3500, parent=neck)
    build_badge(m, chest)
    return chest, neck


# --- Pelvis and legs --------------------------------------------------------------------------


def leg_opening(w: np.ndarray, shrink: float = 0.0) -> np.ndarray:
    """Arched leg cut-out (front view), shared by the briefs and the matching thigh rim."""
    x, z = np.abs(w[:, 0]) - 0.130, w[:, 2] - 0.424
    a, b = 0.100 - shrink, 0.104 - shrink
    k0 = np.hypot(x / a, z / b)
    k1 = np.hypot(x / a**2, z / b**2)
    return k0 * (k0 - 1) / np.maximum(k1, 1e-6)


def build_pelvis(m: dict, hips: bpy.types.Object) -> None:
    off = np.array(HIPS)

    def shell(p):
        w = p + off
        d = sdf.loft(w, (0.41, 0.440, 0.480, 0.530, 0.575, 0.60), (0.100, 0.108, 0.117, 0.122, 0.122, 0.119),
                     (0.045, 0.066, 0.083, 0.090, 0.091, 0.088), 2.3)
        d = intersect(d, w[:, 2] - (0.583 - 0.8 * np.maximum(-w[:, 1], 0) ** 2), 0.014)
        d = intersect(d, 0.419 + 6.0 * w[:, 0] ** 2 - w[:, 2], 0.020)
        return cut(d, leg_opening(w), 0.010)

    mesh_object("Pelvis_Shell", shell, (-0.135, -0.105, -0.095), (0.135, 0.105, 0.095), m["Unified_Cream"],
                voxel=0.0016, tris=7500, parent=hips)

    for side, sgn in SIDES:
        hip = np.array(mirrored(HIP_JOINT, sgn))
        mesh_object(f"Hip_Socket_{side}",
                    lambda p, sgn=sgn, hip=hip: intersect(thigh_body(p + off - hip, sgn, 0.0055), np.abs((p + off)[:, 2] - 0.468) - 0.052, 0.010),
                    (-0.135, -0.08, -0.11), (0.135, 0.08, 0.03), m["Unified_Dark"], voxel=0.002, tris=2000, parent=hips)


def thigh_body(p: np.ndarray, sgn: float, inset: float = 0.0) -> np.ndarray:
    """Upper-leg volume in hip-local coordinates."""
    d = sdf.loft(p, (-THIGH_LEN, -0.150, -0.080, -0.020, 0.040), (0.0435, 0.0485, 0.0535, 0.0550, 0.0530),
                 (0.0460, 0.0515, 0.0590, 0.0640, 0.0620), 2.2, cx=(0, 0, 0, sgn * 0.001, sgn * 0.002))
    return d + inset


def build_leg(m: dict, hips: bpy.types.Object, side: str, sgn: float) -> None:
    cream, slate, dark = m["Unified_Cream"], m["Unified_Slate"], m["Unified_Dark"]
    hip = mirrored(HIP_JOINT, sgn)
    leg = pivot(f"Leg_{side}", hip, hips)
    knee = pivot(f"Knee_{side}", hip - Vector((0, 0, THIGH_LEN)), leg)
    ankle = pivot(f"Ankle_{side}", hip - Vector((0, 0, THIGH_LEN + SHIN_LEN)), knee)
    kz = -THIGH_LEN

    # Pad clearance shared by thigh and shin, in knee-local coordinates.
    def pad_clear(q):
        return sdf.superellipsoid(q, (0, -0.040, 0.001), (0.0375, 0.034, 0.0490), 2.3)

    def thigh(p):
        w = p + np.array(hip)
        d = thigh_body(p, sgn)
        rim = union(leg_opening(w, 0.0155), w[:, 2] - 0.418, 0.014)
        d = intersect(d, rim, 0.010)
        d = intersect(d, (kz + 0.0235) - p[:, 2], 0.009)
        return cut(d, pad_clear(p - (0, 0, kz)), 0.007)

    mesh_object(f"Thigh_{side}", thigh, (-0.07, -0.075, -0.20), (0.07, 0.075, 0.05), cream, tris=6000, parent=leg)

    def knee_core(p):
        q = p * (1, 1, 1)
        drum = sdf.cylinder(q, (0, 0.002, 0), (1, 0, 0), 0.0290, 0.0400, 0.004)
        disc = sdf.cylinder(np.abs(q) * (1, 0, 0) + q * (0, 1, 1), (0.0405, 0.0, 0), (1, 0, 0), 0.0215, 0.0065, 0.0035)
        dimple = sdf.torus(np.abs(q) * (1, 0, 0) + q * (0, 1, 1), (0.047, 0, 0), (1, 0, 0), 0.0135, 0.0018)
        return cut(union(union(drum, disc, 0.002), sdf.ellipsoid(q, (0, 0, 0), (0.037, 0.034, 0.036)), 0.004), dimple, 0.002)

    mesh_object(f"Knee_Core_{side}", knee_core, (-0.055, -0.045, -0.045), (0.055, 0.045, 0.045), dark, tris=3000, parent=knee)
    mesh_object(f"Knee_Pad_{side}", lambda p: cut(sdf.superellipsoid(p, (0, -0.034, 0.001), (0.0325, 0.0235, 0.0440), 2.3),
                                                  sdf.halfspace(p, (0, -0.030, 0), (0, -1, 0)), 0.006),
                (-0.045, -0.07, -0.055), (0.045, 0.0, 0.055), slate, tris=2600, parent=knee)

    az = -SHIN_LEN

    def shin(p):
        d = sdf.loft(p, (0.0, -0.040, -0.110, -0.170, -0.235), (0.0415, 0.0445, 0.0510, 0.0585, 0.0625),
                     (0.0455, 0.0480, 0.0545, 0.0620, 0.0650), 2.25, cy=(0, 0.001, 0.003, 0.003, 0.002))
        d = intersect(d, p[:, 2] + 0.0255, 0.009)
        d = cut(d, pad_clear(p), 0.007)
        hem = az - 0.038 + 0.066 * np.exp(-((p[:, 0] / 0.047) ** 4)) * np.clip(0.5 - p[:, 1] / 0.05, 0.0, 1.0)
        return intersect(d, (hem - p[:, 2]) * 0.8, 0.010)

    mesh_object(f"Shin_{side}", shin, (-0.075, -0.08, -0.25), (0.075, 0.08, 0.0), cream, tris=6000, parent=knee)
    for s in (-1.0, 1.0):
        cap = mesh_object(f"Ankle_Cap_{side}_{'Out' if s == sgn else 'In'}",
                          lambda p, s=s: sdf.ellipsoid(p * (s, 1, 1), (0.0, 0, 0), (0.0075, 0.0215, 0.0235)),
                          (-0.03,) * 3, (0.03,) * 3, slate, tris=900, parent=knee)
        cap.location = (s * 0.0590, 0.004, az - 0.004)

    foot = np.array((0.0, 0.0, -ANKLE_HEIGHT))

    def outline(p, grow):
        """Footprint: rounded heel, slightly wider rounded toe box."""
        y = p[:, 1]
        r = smooth_interp(y, (-0.092, -0.05, 0.02), (0.0545, 0.0540, 0.0490)) + grow
        t = np.clip(y, -0.080, 0.022)
        return np.hypot(p[:, 0], y - t) - r

    def boot(p):
        w = p - foot
        d = outline(w, 0.0)
        roof = smooth_interp(w[:, 1], (-0.140, -0.100, -0.060, -0.020, 0.030, 0.075), (0.046, 0.071, 0.088, 0.110, 0.118, 0.110))
        d = intersect(d, (w[:, 2] - roof + 9.0 * w[:, 0] ** 2) * 0.80, 0.052)
        d = intersect(d, 0.014 - w[:, 2], 0.004)
        toe = w[:, 1] + 0.058 - 5.0 * w[:, 0] ** 2 + 0.25 * (w[:, 2] - 0.05)
        return groove(d, toe, 0.0016, 0.0030)

    mesh_object(f"Boot_Upper_{side}", boot, (-0.07, -0.145, -0.09), (0.07, 0.085, 0.045), cream, tris=6000, parent=ankle)
    mesh_object(f"Boot_Sole_{side}", lambda p: intersect(outline(p - foot, 0.0045), np.abs((p - foot)[:, 2] - 0.0105) - 0.0105, 0.007),
                (-0.07, -0.150, -0.095), (0.07, 0.085, -0.06), slate, tris=3000, parent=ankle)
    mesh_object(f"Ankle_Joint_{side}", lambda p: sdf.ellipsoid(p, (0, 0.002, 0.004), (0.0500, 0.0530, 0.0400)),
                (-0.06, -0.07, -0.05), (0.06, 0.07, 0.06), dark, voxel=0.002, tris=2200, parent=ankle)


# --- Arms and hands ---------------------------------------------------------------------------

# finger: (offset towards the thumb side, knuckle height below the wrist, segment lengths, radius)
FINGERS = {
    "Index": (-0.0300, -0.0740, (0.0265, 0.0205, 0.0195), 0.0108),
    "Middle": (-0.0100, -0.0780, (0.0290, 0.0225, 0.0205), 0.0110),
    "Ring": (0.0100, -0.0760, (0.0270, 0.0210, 0.0195), 0.0107),
    "Pinky": (0.0292, -0.0700, (0.0215, 0.0165, 0.0170), 0.0098),
}
THUMB_BASE = Vector((0.010, -0.0320, -0.0290))
THUMB_DIR = Vector((0.20, -0.52, -0.83)).normalized()
THUMB_SEGMENTS = (0.0270, 0.0245)


def build_hand(m: dict, wrist: bpy.types.Object, side: str, sgn: float) -> None:
    """Hand hanging along -Z, palm facing the body, thumb forwards (-Y)."""
    cream, dark = m["Unified_Cream"], m["Unified_Dark"]
    flip = np.array((-sgn, 1.0, 1.0))  # field coordinates always have the palm facing +X
    at = Vector(wrist["world"])

    def palm(p):
        q = p * flip
        d = sdf.rounded_box(q, (0.0, 0.0, -0.0430), (0.0175, 0.0395, 0.0330), 0.0160)
        d = union(d, sdf.capsule(q, (0, 0, -0.012), (0, 0, -0.035), 0.0215, 0.0200), 0.018)
        d = union(d, sdf.capsule(q, (0.006, -0.0170, -0.0230), tuple(THUMB_BASE + THUMB_DIR * 0.002), 0.0155, 0.0130), 0.012)
        d = cut(d, sdf.ellipsoid(q, (0.027, 0.006, -0.046), (0.0145, 0.022, 0.022)), 0.014)
        d = intersect(d, q[:, 2] + 0.0085, 0.006)
        for y, z, _, r in FINGERS.values():
            d = cut(d, sdf.capsule(q, (0, y, z - 0.004), (0, y, z - 0.03), r * 0.95), 0.003)
        return cut(d, sdf.capsule(q, tuple(THUMB_BASE + THUMB_DIR * 0.012), tuple(THUMB_BASE + THUMB_DIR * 0.04), 0.0112), 0.004)

    mesh_object(f"Palm_Main_{side}", palm, (-0.045, -0.062, -0.095), (0.045, 0.05, 0.0), cream, voxel=0.0011, tris=5000, parent=wrist)

    def digit(finger: str, base: Vector, axis: Vector, lengths, radius: float) -> None:
        parent, joint = wrist, at + mirrored(base, -sgn)
        ax = np.array(mirrored(axis, -sgn))
        for j, length in enumerate(lengths):
            node = pivot(f"{finger}_J{j}_{side}", joint, parent)
            r = radius * (1 - 0.045 * j)
            last = j == len(lengths) - 1
            lo, hi = 0.0008, length - (0.0 if last else 0.0008)

            def segment(p, r=r, lo=lo, hi=hi, last=last):
                if last:
                    body = sdf.capsule(p, ax * -0.01, ax * (hi - r * 0.86), r, r * 0.86)
                    return intersect(body, lo - p @ ax, 0.0018)
                body = sdf.capsule(p, ax * -0.01, ax * (hi + 0.01), r, r * 0.97)
                return intersect(intersect(body, lo - p @ ax, 0.0018), p @ ax - hi, 0.0018)

            box = length + 0.014
            mesh_object(f"{finger}_Phalanx_{j}_{side}", segment, (-box,) * 3, (box,) * 3, cream, voxel=0.0011, tris=460, parent=node)
            mesh_object(f"{finger}_Knuckle_{j}_{side}", lambda p, r=r: sdf.capsule(p, ax * -0.003, ax * 0.002, r * 0.87),
                        (-0.02,) * 3, (0.02,) * 3, dark, voxel=0.0014, tris=220, parent=node)
            parent, joint = node, joint + mirrored(axis, -sgn) * length

    for finger, (y, z, lengths, radius) in FINGERS.items():
        digit(finger, Vector((0, y, z)), Vector((0, 0, -1)), lengths, radius)
    digit("Thumb", THUMB_BASE + THUMB_DIR * 0.009, THUMB_DIR, THUMB_SEGMENTS, 0.0122)


def build_arm(m: dict, chest: bpy.types.Object, side: str, sgn: float) -> None:
    cream, dark = m["Unified_Cream"], m["Unified_Dark"]
    shoulder = mirrored(SHOULDER, sgn)
    arm = pivot(f"Arm_{side}", shoulder, chest)
    elbow = pivot(f"Elbow_{side}", shoulder - Vector((0, 0, UPPER_ARM_LEN)), arm)
    twist = pivot(f"Forearm_{side}", Vector(elbow["world"]), elbow)
    wrist = pivot(f"Wrist_{side}", Vector(elbow["world"]) - Vector((0, 0, FOREARM_LEN)), twist)
    out = np.array((sgn, 1.0, 1.0))
    ez = -UPPER_ARM_LEN

    def seam(q):
        """Deltoid seam: falls from the outside of the arm towards the armpit."""
        return q[:, 2] + 0.0420 - 0.30 * q[:, 0]

    def cap(p):
        q = p * out
        d = sdf.superellipsoid(q, (0.002, 0, -0.001), (0.0590, 0.0585, 0.0590), 2.0)
        d = union(d, sdf.capsule(q, (0, 0, -0.01), (0, 0, -0.06), 0.0520, 0.0490), 0.02)
        return intersect(d, -seam(q) + 0.002, 0.009)

    mesh_object(f"Shoulder_Cap_{side}", cap, (-0.07,) * 3, (0.07,) * 3, cream, tris=4500, parent=arm)

    def sleeve(p):
        q = p * out
        d = sdf.loft(q, (ez, -0.120, -0.080, -0.030), (0.0395, 0.0415, 0.0445, 0.0465), (0.0400, 0.0425, 0.0460, 0.0480), 2.1)
        d = intersect(d, seam(q) + 0.0035, 0.007)
        hem = ez + 0.0170 - 0.22 * q[:, 1]
        return intersect(d, hem - q[:, 2], 0.009)

    mesh_object(f"UpperArm_{side}", sleeve, (-0.06, -0.06, -0.15), (0.06, 0.06, 0.0), cream, tris=4500, parent=arm)
    mesh_object(f"Bicep_Joint_{side}", lambda p: sdf.capsule(p, (0, 0, -0.02), (0, 0, ez + 0.02), 0.0435, 0.034),
                (-0.05, -0.05, -0.17), (0.05, 0.05, 0.03), dark, voxel=0.002, tris=1600, parent=arm)

    def drum(p):
        q = np.column_stack([np.abs(p[:, 0]), p[:, 1:]])
        body = sdf.cylinder(p, (0, 0, 0), (1, 0, 0), 0.0305, 0.0350, 0.005)
        for x in (0.0, 0.0165):
            body = groove(body, q[:, 0] - x, 0.0013, 0.0024)
        return cut(body, sdf.torus(q, (0.0357, 0, 0), (1, 0, 0), 0.0190, 0.0018), 0.002)

    mesh_object(f"Elbow_Ball_{side}", drum, (-0.045, -0.04, -0.04), (0.045, 0.04, 0.04), dark, tris=3000, parent=elbow)

    def forearm(p):
        q = p * out
        d = sdf.loft(q, (0.0, -0.035, -0.080, -FOREARM_LEN), (0.0405, 0.0430, 0.0400, 0.0325), (0.0415, 0.0440, 0.0405, 0.0325), 2.1)
        top = -0.0150 - 0.22 * q[:, 1] - 0.0060 * np.cos(np.clip(q[:, 0] / 0.040, -1, 1) * math.pi / 2)
        d = intersect(d, q[:, 2] - top, 0.009)
        return intersect(d, -FOREARM_LEN + 0.010 - q[:, 2], 0.009)

    mesh_object(f"Forearm_Shell_{side}", forearm, (-0.055, -0.055, -0.14), (0.055, 0.055, 0.02), cream, tris=5000, parent=twist)

    def cuff(p):
        d = sdf.cylinder(p, (0, 0, 0.002), (0, 0, 1), 0.0255, 0.0165, 0.004)
        return groove(d, p[:, 2] + 0.003, 0.0012, 0.0018)

    mesh_object(f"Wrist_Joint_{side}", cuff, (-0.035, -0.035, -0.03), (0.035, 0.035, 0.03), dark, tris=1500, parent=wrist)
    build_hand(m, wrist, side, sgn)


def build() -> None:
    bpy.ops.wm.read_factory_settings(use_empty=True)
    m = {name: make_material(name) for name in PALETTE}
    m["Mat_EyeScanline"] = make_textured("Mat_EyeScanline", eye_image(), 2.8, 0.4, alpha=False, lit=False)
    m["Mat_EyeHalo"] = make_textured("Mat_EyeHalo", halo_image(), 1.2, 0.8, alpha=True, lit=False)
    m["Mat_VisorGlass"] = make_textured("Mat_VisorGlass", visor_image(), 0.0, 0.08, alpha=True, coat=0.6)

    root = pivot("Jarvis_Root", Vector((0, 0, 0)))
    hips = pivot("Hips", HIPS, root)
    chest, neck = build_torso(m, hips)
    build_head(m, neck)
    build_pelvis(m, hips)
    for side, sgn in SIDES:
        build_arm(m, chest, side, sgn)
        build_leg(m, hips, side, sgn)
    for o in bpy.data.objects:
        o.rotation_mode = "QUATERNION"
    bpy.ops.wm.save_as_mainfile(filepath=str(RIGGED_BLEND))
    total = sum(len(o.data.polygons) for o in bpy.data.objects if o.type == "MESH")
    print(f"Built {RIGGED_BLEND.name}: {total:,} faces in {len(bpy.data.objects)} nodes")


if __name__ == "__main__":
    build()
