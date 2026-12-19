"""Standalone Component 4: Pelvis, Crescent Hip Sockets, Knees, Legs & Toe-Cap Boots.

Aligned 1:1 with Target Concept (`jarvis_3d_concept_light_1797583250122.jpg`) and scored
automatically via `score_component.py` (4-panel strip: Concept | Render | Edge Overlay | Lab dE).

Usage:
    flock -w 300 /tmp/jarvis_blender.lock avatar/.venv-3d/bin/python avatar/part_legs.py --tag iter1
"""

import argparse
import json
import math
import os
from pathlib import Path

import bpy
import bmesh
from mathutils import Euler, Matrix, Vector
import numpy as np
from PIL import Image

import score_component

# Renders, comparisons and concept reference images live outside git (avatar/out/ is
# ignored); set JARVIS_AVATAR_WORK to use another folder.
WORK_DIR = Path(os.environ.get("JARVIS_AVATAR_WORK", Path(__file__).resolve().parent / "out"))
WORK_DIR.mkdir(parents=True, exist_ok=True)
CONCEPT_LIGHT = WORK_DIR / "jarvis_3d_concept_light_1797583250122.jpg"
OUT_DIR = WORK_DIR


def srgb_to_linear(hex_color: str) -> tuple[float, float, float, float]:
    h = hex_color.lstrip("#")
    r, g, b = (int(h[i : i + 2], 16) / 255.0 for i in (0, 2, 4))

    def to_lin(c: float) -> float:
        return c / 12.92 if c <= 0.04045 else ((c + 0.055) / 1.055) ** 2.4

    return (to_lin(r), to_lin(g), to_lin(b), 1.0)


def make_tactile_mat(
    name: str,
    hex_color: str,
    roughness: float = 0.40,
    metallic: float = 0.0,
    specular_ior: float = 0.50,
    coat_weight: float = 0.0,
    coat_roughness: float = 0.20,
    grain_scale: float = 300.0,
    grain_bump: float = 0.00045,
    bump_strength: float = 0.14,
    ao_dist: float = 0.014,
    ao_fac: float = 0.52,
) -> bpy.types.Material:
    """Calibrated PBR matte vinyl/ceramic material from part_head.py with micro-grain, roughness breakup & AO."""
    mat = bpy.data.materials.new(name)
    mat.use_nodes = True
    nt = mat.node_tree
    bsdf = nt.nodes.get("Principled BSDF")
    base_col = srgb_to_linear(hex_color)
    bsdf.inputs["Base Color"].default_value = base_col
    bsdf.inputs["Metallic"].default_value = metallic
    if "Specular IOR Level" in bsdf.inputs:
        bsdf.inputs["Specular IOR Level"].default_value = specular_ior
    if "Coat Weight" in bsdf.inputs:
        bsdf.inputs["Coat Weight"].default_value = coat_weight
        bsdf.inputs["Coat Roughness"].default_value = coat_roughness

    if grain_bump > 0.0:
        ao = nt.nodes.new("ShaderNodeAmbientOcclusion")
        ao.samples = 8
        ao.inputs["Distance"].default_value = ao_dist
        ao.inputs["Color"].default_value = base_col
        mix_ao = nt.nodes.new("ShaderNodeMix")
        mix_ao.data_type = "RGBA"
        mix_ao.blend_type = "MULTIPLY"
        mix_ao.inputs["Factor"].default_value = ao_fac
        mix_ao.inputs["A"].default_value = base_col
        nt.links.new(ao.outputs["AO"], mix_ao.inputs["B"])
        nt.links.new(mix_ao.outputs["Result"], bsdf.inputs["Base Color"])

        tc = nt.nodes.new("ShaderNodeTexCoord")
        noise_hi = nt.nodes.new("ShaderNodeTexNoise")
        noise_hi.inputs["Scale"].default_value = grain_scale
        noise_hi.inputs["Detail"].default_value = 5.0
        noise_hi.inputs["Roughness"].default_value = 0.65

        noise_lo = nt.nodes.new("ShaderNodeTexNoise")
        noise_lo.inputs["Scale"].default_value = 28.0
        noise_lo.inputs["Detail"].default_value = 2.5
        noise_lo.inputs["Roughness"].default_value = 0.5

        rmap = nt.nodes.new("ShaderNodeMapRange")
        rmap.inputs["From Min"].default_value = 0.25
        rmap.inputs["From Max"].default_value = 0.75
        rmap.inputs["To Min"].default_value = max(0.05, roughness - 0.05)
        rmap.inputs["To Max"].default_value = min(0.95, roughness + 0.05)

        bump = nt.nodes.new("ShaderNodeBump")
        bump.inputs["Strength"].default_value = bump_strength
        bump.inputs["Distance"].default_value = grain_bump

        nt.links.new(tc.outputs["Object"], noise_hi.inputs["Vector"])
        nt.links.new(tc.outputs["Object"], noise_lo.inputs["Vector"])
        nt.links.new(noise_lo.outputs["Fac"], rmap.inputs["Value"])
        nt.links.new(rmap.outputs["Result"], bsdf.inputs["Roughness"])
        nt.links.new(noise_hi.outputs["Fac"], bump.inputs["Height"])
        nt.links.new(bump.outputs["Normal"], bsdf.inputs["Normal"])
    else:
        bsdf.inputs["Roughness"].default_value = roughness

    return mat


def set_smooth(obj: bpy.types.Object) -> None:
    for p in obj.data.polygons:
        p.use_smooth = True


def make_empty(name: str, loc=(0, 0, 0), rot=(0, 0, 0), parent=None) -> bpy.types.Object:
    e = bpy.data.objects.new(name, None)
    e.location = Vector(loc)
    e.rotation_euler = Euler(rot, "XYZ")
    bpy.context.collection.objects.link(e)
    if parent:
        e.parent = parent
    return e


def superellipse_pt(th: float, rx: float, ry: float, p: float = 0.90) -> tuple[float, float]:
    ca, sa = math.cos(th), math.sin(th)
    x = math.copysign(abs(ca) ** p, ca) * rx
    y = math.copysign(abs(sa) ** p, sa) * ry
    return x, y


def build_loft_closed(
    name: str,
    rings_xyz: list[list[tuple[float, float, float]]],
    mat: bpy.types.Material,
    parent: bpy.types.Object,
    cap_bottom: bool = True,
    cap_top: bool = True,
) -> bpy.types.Object:
    """Create a smooth closed lofted mesh from a list of equal-length 3D rings."""
    mesh = bpy.data.meshes.new(name)
    bm = bmesh.new()
    segs = len(rings_xyz[0])
    bm_rings = [[bm.verts.new(pt) for pt in ring] for ring in rings_xyz]

    for j in range(len(bm_rings) - 1):
        r0, r1 = bm_rings[j], bm_rings[j + 1]
        for i in range(segs):
            ni = (i + 1) % segs
            bm.faces.new((r0[i], r0[ni], r1[ni], r1[i]))

    if cap_bottom:
        cx = sum(v.co.x for v in bm_rings[0]) / segs
        cy = sum(v.co.y for v in bm_rings[0]) / segs
        cz = sum(v.co.z for v in bm_rings[0]) / segs
        cb = bm.verts.new((cx, cy, cz))
        for i in range(segs):
            ni = (i + 1) % segs
            bm.faces.new((bm_rings[0][ni], bm_rings[0][i], cb))

    if cap_top:
        cx = sum(v.co.x for v in bm_rings[-1]) / segs
        cy = sum(v.co.y for v in bm_rings[-1]) / segs
        cz = sum(v.co.z for v in bm_rings[-1]) / segs
        ct = bm.verts.new((cx, cy, cz))
        for i in range(segs):
            ni = (i + 1) % segs
            bm.faces.new((bm_rings[-1][i], bm_rings[-1][ni], ct))

    bmesh.ops.recalc_face_normals(bm, faces=bm.faces)
    bm.to_mesh(mesh)
    bm.free()

    obj = bpy.data.objects.new(name, mesh)
    bpy.context.collection.objects.link(obj)
    obj.data.materials.append(mat)
    obj.parent = parent
    set_smooth(obj)
    return obj


def make_lathe(
    name: str,
    profile_rz: list[tuple[float, float]],
    mat: bpy.types.Material,
    parent: bpy.types.Object,
    segs: int = 48,
    scale_xy: tuple[float, float] = (1.0, 1.0),
    cap_top: bool = True,
    cap_bottom: bool = False,
) -> bpy.types.Object:
    mesh = bpy.data.meshes.new(name)
    bm = bmesh.new()
    rings = []
    for r, z in profile_rz:
        ring = [
            bm.verts.new((
                r * math.cos(2.0 * math.pi * i / segs) * scale_xy[0],
                r * math.sin(2.0 * math.pi * i / segs) * scale_xy[1],
                z,
            ))
            for i in range(segs)
        ]
        rings.append(ring)
    for j in range(len(rings) - 1):
        for i in range(segs):
            ni = (i + 1) % segs
            bm.faces.new((rings[j][i], rings[j][ni], rings[j + 1][ni], rings[j + 1][i]))
    if cap_bottom and profile_rz[0][0] > 1e-5:
        cb = bm.verts.new((0.0, 0.0, profile_rz[0][1]))
        for i in range(segs):
            bm.faces.new((rings[0][(i + 1) % segs], rings[0][i], cb))
    if cap_top and profile_rz[-1][0] > 1e-5:
        ct = bm.verts.new((0.0, 0.0, profile_rz[-1][1]))
        for i in range(segs):
            bm.faces.new((rings[-1][i], rings[-1][(i + 1) % segs], ct))
    bmesh.ops.recalc_face_normals(bm, faces=bm.faces)
    bm.to_mesh(mesh)
    bm.free()

    obj = bpy.data.objects.new(name, mesh)
    bpy.context.collection.objects.link(obj)
    obj.data.materials.append(mat)
    obj.parent = parent
    set_smooth(obj)
    return obj


def build_pelvis_assembly(
    root: bpy.types.Object,
    mat_cream: bpy.types.Material,
    mat_dark: bpy.types.Material,
    mat_dark_recess: bpy.types.Material,
) -> None:
    """Build sculpted waist belt, pelvis shell with Boolean crescent hip cutouts, and dark hip joints."""
    pelvis_root = make_empty("Pelvis_Root", loc=(0.0, 0.0, 0.0), parent=root)

    # 1. Waist Belt Collar (Z = +0.268 .. +0.312) widened x1.06 to match wider 1.6x leg separation!
    segs = 72
    belt_prof = [
        # (z, rx, ry, p)
        (0.268, 0.109, 0.077, 0.88),
        (0.271, 0.119, 0.084, 0.88),
        (0.277, 0.122, 0.086, 0.88),
        (0.299, 0.121, 0.085, 0.88),
        (0.306, 0.118, 0.083, 0.88),
        (0.310, 0.110, 0.078, 0.88),
        (0.312, 0.100, 0.070, 0.88),
    ]
    belt_rings = []
    for z, rx, ry, p in belt_prof:
        ring = []
        for i in range(segs):
            th = 2.0 * math.pi * i / segs
            x, y = superellipse_pt(th, rx, ry, p)
            dz = 0.0025 * max(0.0, -math.sin(th))
            ring.append((x, y, z + dz))
        belt_rings.append(ring)
    build_loft_closed("Waist_Belt", belt_rings, mat_cream, pelvis_root, cap_bottom=True, cap_top=True)

    # Dark recessed waist groove ring between belt and lower pelvis
    groove_rings = []
    for z, rx, ry in [(0.262, 0.111, 0.078), (0.272, 0.111, 0.078)]:
        groove_rings.append([(*superellipse_pt(2.0 * math.pi * i / segs, rx, ry, 0.88), z) for i in range(segs)])
    build_loft_closed("Waist_Groove", groove_rings, mat_dark_recess, pelvis_root, cap_bottom=True, cap_top=True)

    # 2. Sculpted Cream Pelvis Shell (Z = +0.132 .. +0.270) — Opus iter5 Fix 2: lower crotch 0.03*frame_h (~18mm)!
    pelvis_prof = [
        (0.132, 0.026, 0.049, 0.92),
        (0.138, 0.044, 0.062, 0.92),
        (0.150, 0.065, 0.073, 0.90),
        (0.168, 0.088, 0.080, 0.89),
        (0.192, 0.108, 0.084, 0.88),
        (0.218, 0.118, 0.086, 0.88),
        (0.245, 0.121, 0.086, 0.88),
        (0.262, 0.119, 0.084, 0.88),
        (0.269, 0.111, 0.078, 0.88),
    ]
    pelvis_rings = []
    for z, rx, ry, p in pelvis_prof:
        ring = []
        for i in range(segs):
            th = 2.0 * math.pi * i / segs
            x, y = superellipse_pt(th, rx, ry, p)
            # Slight fuller forward belly curve in mid pelvis
            if y < 0:
                y *= 1.04
            ring.append((x, y, z))
        pelvis_rings.append(ring)
    pelvis_obj = build_loft_closed("Pelvis_Shell", pelvis_rings, mat_cream, pelvis_root, cap_bottom=True, cap_top=True)
    pelvis_obj.data.materials.append(mat_dark_recess)

    # Carve symmetric diagonal crescent hip socket cutouts on L (-X) and R (+X)
    for side, sgn in (("R", -1.0), ("L", 1.0)):
        c_mesh = bpy.data.meshes.new(f"HipCutter_{side}")
        bm = bmesh.new()
        bmesh.ops.create_uvsphere(bm, u_segments=48, v_segments=32, radius=1.0)
        for v in bm.verts:
            # Bold crescent hip socket cutter wrapping the outer-top of each thigh!
            v.co = Vector((v.co.x * 0.078, v.co.y * 0.102, v.co.z * 0.065))
        bmesh.ops.recalc_face_normals(bm, faces=bm.faces)
        bm.to_mesh(c_mesh)
        bm.free()

        cutter = bpy.data.objects.new(f"HipCutter_{side}", c_mesh)
        bpy.context.collection.objects.link(cutter)
        cutter.data.materials.append(mat_dark_recess)
        cutter.location = Vector((sgn * 0.103, 0.0, 0.168))
        cutter.rotation_euler = Euler((0.0, math.radians(sgn * 40.0), 0.0), "XYZ")

        bool_mod = pelvis_obj.modifiers.new(f"HipCut_{side}", type="BOOLEAN")
        bool_mod.operation = "DIFFERENCE"
        bool_mod.solver = "EXACT"
        bool_mod.object = cutter

        bpy.context.view_layer.objects.active = pelvis_obj
        bpy.ops.object.modifier_apply(modifier=f"HipCut_{side}")
        bpy.data.objects.remove(cutter, do_unlink=True)
        set_smooth(pelvis_obj)

    # Crisp 2-segment bevel on the bold crescent hip socket rims (Opus iter5 Fix 2)
    bev = pelvis_obj.modifiers.new("PelvisBevel", type="BEVEL")
    bev.limit_method = "ANGLE"
    bev.angle_limit = math.radians(30.0)
    bev.width = 0.0032
    bev.segments = 2
    bev.use_clamp_overlap = True
    bpy.context.view_layer.objects.active = pelvis_obj
    bpy.ops.object.modifier_apply(modifier="PelvisBevel")
    set_smooth(pelvis_obj)

    # 3. Bold Dark Mechanical Hip Ball-and-Socket Joints (~0.12*thigh_w visible crescent band!)
    for side, sgn in (("R", -1.0), ("L", 1.0)):
        hip_j = make_empty(
            f"Hip_Joint_{side}",
            loc=(sgn * 0.076, 0.0, 0.188),
            rot=(0.0, math.radians(sgn * 36.0), 0.0),
            parent=pelvis_root,
        )
        h_mesh = bpy.data.meshes.new(f"Hip_Ball_{side}")
        bm = bmesh.new()
        bmesh.ops.create_uvsphere(bm, u_segments=48, v_segments=32, radius=1.0)
        for v in bm.verts:
            groove = 1.0 - 0.035 * math.exp(-((v.co.z / 0.14) ** 2))
            v.co = Vector((v.co.x * 0.064 * groove, v.co.y * 0.066 * groove, v.co.z * 0.068))
        bmesh.ops.recalc_face_normals(bm, faces=bm.faces)
        bm.to_mesh(h_mesh)
        bm.free()
        h_obj = bpy.data.objects.new(f"Hip_Ball_{side}", h_mesh)
        bpy.context.collection.objects.link(h_obj)
        h_obj.data.materials.append(mat_dark)
        h_obj.parent = hip_j
        set_smooth(h_obj)


def build_leg(
    side: str,
    sgn: float,
    root: bpy.types.Object,
    mat_cream: bpy.types.Material,
    mat_slate: bpy.types.Material,
    mat_dark: bpy.types.Material,
    mat_dark_recess: bpy.types.Material,
    foot_yaw_deg: float,
    stance_y_off: float = 0.0,
) -> None:
    """Build one complete leg: tapered thigh, knee pad + compact hinge, flared shin + slate ankle rivet, crescent ankle gap, toe-cap boot."""
    # Opus iter5 Fix 1: Scale thigh/shin radii x1.16 while keeping outer silhouette edges fixed
    # by reducing leg_root loc_x by the added radius (0.084 -> 0.076) -> exact ~0.4x inter-leg gap!
    leg_root = make_empty(
        f"Leg_{side}",
        loc=(sgn * 0.076, stance_y_off, 0.199),
        rot=(0.0, math.radians(-sgn * 2.2), 0.0),
        parent=root,
    )
    # Local coordinates relative to hip pivot (z=0 is hip center +0.199m, z=-0.511 is ground -0.312m -> total h=0.624m)

    # -------------------------------------------------------------------------
    # 1. CHUNKY SCULPTED CREAM THIGH (local z = -0.190 .. +0.010)
    # -------------------------------------------------------------------------
    segs = 72
    n_v = 28
    thigh_rings = []
    for j in range(n_v + 1):
        t = j / n_v  # 0 = bottom (knee), 1 = top (hip)
        bevel_r = 1.0
        if t < 0.05:
            bevel_r = 0.89 + 0.11 * math.sin((t / 0.05) * math.pi * 0.5)
        elif t > 0.94:
            bevel_r = 0.88 + 0.12 * math.sin(((1.0 - t) / 0.06) * math.pi * 0.5)

        # Opus iter6 final pass: widen thigh tops x1.05 right under hip crescents so they fill sockets cleanly!
        rx = (0.0540 + 0.0110 * (t ** 0.72)) * bevel_r
        ry = (0.0570 + 0.0115 * (t ** 0.72)) * bevel_r
        bulge = 1.0 + 0.036 * math.sin(t * math.pi)
        rx *= bulge
        ry *= bulge

        ring = []
        for i in range(segs):
            th = 2.0 * math.pi * i / segs
            x, y = superellipse_pt(th, rx, ry, 0.94)
            outer_f = sgn * math.cos(th)
            # Lowered z_top by 8mm so bold dark crescent hip band (~0.12*thigh_w) wraps outer-top of thigh!
            z_top = -0.016 + 0.027 * outer_f - 0.006 * (1.0 - abs(outer_f))
            front_f = max(0.0, -math.sin(th))
            z_bot = -0.188 + 0.022 * (front_f ** 1.7)
            z = z_bot + t * (z_top - z_bot)
            x_off = sgn * 0.002 * (t ** 1.3)
            ring.append((x + x_off, y, z))
        thigh_rings.append(ring)
    build_loft_closed(f"Thigh_{side}", thigh_rings, mat_cream, leg_root, cap_bottom=True, cap_top=True)

    # -------------------------------------------------------------------------
    # 2. KNEE ASSEMBLY (local z = -0.207) — Opus iter5 Fix 2: Scale knee-pad domes x1.08!
    # -------------------------------------------------------------------------
    knee_z = -0.207
    knee_root = make_empty(f"Knee_{side}", loc=(0.0, 0.0, knee_z), parent=leg_root)

    # Compact dark horizontal hinge barrel peeking cleanly ~0.006m past wider knee sides
    hinge_prof = [
        (0.016, -0.055),
        (0.0205, -0.053),
        (0.0215, -0.042),
        (0.0215, 0.042),
        (0.0205, 0.053),
        (0.016, 0.055),
    ]
    hinge_obj = make_lathe(f"Knee_Hinge_{side}", hinge_prof, mat_dark, knee_root, segs=48, cap_top=True, cap_bottom=True)
    hinge_obj.rotation_euler = Euler((0.0, math.radians(90.0), 0.0), "XYZ")
    hinge_obj.location = Vector((0.0, 0.004, 0.0))

    # Dark inner vertical knee core bridging thigh cavity & shin cavity seamlessly
    core_mesh = bpy.data.meshes.new(f"Knee_Core_{side}")
    bm = bmesh.new()
    bmesh.ops.create_uvsphere(bm, u_segments=36, v_segments=24, radius=1.0)
    for v in bm.verts:
        v.co = Vector((v.co.x * 0.046, v.co.y * 0.048, v.co.z * 0.042))
    bmesh.ops.recalc_face_normals(bm, faces=bm.faces)
    bm.to_mesh(core_mesh)
    bm.free()
    core_obj = bpy.data.objects.new(f"Knee_Core_{side}", core_mesh)
    bpy.context.collection.objects.link(core_obj)
    core_obj.data.materials.append(mat_dark_recess)
    core_obj.parent = knee_root
    set_smooth(core_obj)

    # Compact circular mechanical knee pivot caps on outer & inner ends of hinge barrel
    for b_side, b_sgn in (("Out", sgn), ("In", -sgn)):
        bolt_root = make_empty(
            f"Knee_BoltRoot_{side}_{b_side}",
            loc=(b_sgn * 0.053, 0.004, 0.0),
            rot=(0.0, math.radians(b_sgn * 90.0), 0.0),
            parent=knee_root,
        )
        make_lathe(
            f"Knee_BoltBezel_{side}_{b_side}",
            [
                (0.0180, -0.003),
                (0.0180, 0.0028),
                (0.0165, 0.0040),
                (0.0135, 0.0040),
                (0.0122, 0.0018),
            ],
            mat_dark,
            bolt_root,
            segs=36,
            cap_top=False,
        )
        make_lathe(
            f"Knee_BoltCap_{side}_{b_side}",
            [
                (0.0118, 0.0010),
                (0.0115, 0.0036),
                (0.0088, 0.0048),
                (0.0038, 0.0052),
            ],
            mat_dark,
            bolt_root,
            segs=36,
            cap_top=True,
        )

    # Thin crisp dark backing rim directly behind the projecting slate-blue knee pad
    pad_back_mesh = bpy.data.meshes.new(f"Knee_PadBack_{side}")
    bm = bmesh.new()
    bmesh.ops.create_uvsphere(bm, u_segments=48, v_segments=32, radius=1.0)
    for v in bm.verts:
        x = math.copysign(abs(v.co.x) ** 0.84, v.co.x) * 0.0480
        y = v.co.y * 0.034
        z = math.copysign(abs(v.co.z) ** 0.84, v.co.z) * 0.0535
        v.co = Vector((x, y, z))
    bmesh.ops.recalc_face_normals(bm, faces=bm.faces)
    bm.to_mesh(pad_back_mesh)
    bm.free()
    pad_back = bpy.data.objects.new(f"Knee_PadBack_{side}", pad_back_mesh)
    pad_back.location = Vector((0.0, -0.024, 0.0))
    bpy.context.collection.objects.link(pad_back)
    pad_back.data.materials.append(mat_dark_recess)
    pad_back.parent = knee_root
    set_smooth(pad_back)

    # Plump strongly-domed Slate-Blue Knee Pad (#48607A) — Opus final pass: Y depth x1.25, scale x1.05!
    pad_mesh = bpy.data.meshes.new(f"Knee_Pad_{side}")
    bm = bmesh.new()
    bmesh.ops.create_uvsphere(bm, u_segments=56, v_segments=40, radius=1.0)
    for v in bm.verts:
        x = math.copysign(abs(v.co.x) ** 0.80, v.co.x) * 0.0452
        taper = 1.0 + 0.07 * v.co.z
        x *= taper
        y = v.co.y * 0.0450
        z = math.copysign(abs(v.co.z) ** 0.80, v.co.z) * 0.0510
        v.co = Vector((x, y, z))
    bmesh.ops.recalc_face_normals(bm, faces=bm.faces)
    bm.to_mesh(pad_mesh)
    bm.free()
    pad_obj = bpy.data.objects.new(f"Knee_Pad_{side}", pad_mesh)
    pad_obj.location = Vector((0.0, -0.032, 0.0))
    bpy.context.collection.objects.link(pad_obj)
    pad_obj.data.materials.append(mat_slate)
    pad_obj.parent = knee_root
    set_smooth(pad_obj)

    # -------------------------------------------------------------------------
    # 3. BELL-BOTTOM FLARED SCULPTED CREAM SHIN (local z = -0.440 .. -0.224)
    # Opus final pass: true bell-bottom flare (0.95x at knee -> 1.08x at ankle cuff) + crisp 2-seg cuff lip!
    # -------------------------------------------------------------------------
    n_vs = 34
    shin_rings = []
    for j in range(n_vs + 1):
        t = j / n_vs  # 0 = bottom (ankle cuff), 1 = top (below knee)
        bevel_r = 1.0
        if t < 0.035:
            # Crisp 2-segment bevel lip at bottom cuff so the flare stays bold all the way to the rim!
            bevel_r = 0.93 + 0.07 * (t / 0.035)
        elif t > 0.94:
            bevel_r = 0.89 + 0.11 * math.sin(((1.0 - t) / 0.06) * math.pi * 0.5)

        # True retro bell-bottom flare: narrow at knee (0.0505) flaring boldly out to cuff (0.0760)!
        flare = (1.0 - t) ** 0.95
        rx = (0.0505 + 0.0255 * flare) * bevel_r
        ry = (0.0535 + 0.0245 * flare) * bevel_r

        ring = []
        for i in range(segs):
            th = 2.0 * math.pi * i / segs
            x, y = superellipse_pt(th, rx, ry, 0.94)
            front_f = max(0.0, -math.sin(th))
            z_top = -0.223 - 0.023 * (front_f ** 1.7)
            z_bot = -0.440 + 0.028 * (front_f ** 1.5)
            z = z_bot + t * (z_top - z_bot)
            ring.append((x, y, z))
        shin_rings.append(ring)
    build_loft_closed(f"Shin_{side}", shin_rings, mat_cream, leg_root, cap_bottom=True, cap_top=True)

    # Prominent Slate-Blue Ankle Rivet Discs seated flush on wider bell-bottom shin cuff
    for a_side, a_sgn in (("Out", sgn), ("In", -sgn)):
        bolt_e = make_empty(
            f"Ankle_Medallion_{side}_{a_side}",
            loc=(a_sgn * 0.0725, -0.011, -0.408),
            rot=(0.0, math.radians(a_sgn * 83.0), math.radians(-a_sgn * 10.0)),
            parent=leg_root,
        )
        make_lathe(
            f"Ankle_Ring_{side}_{a_side}",
            [
                (0.0210, -0.006),
                (0.0210, 0.0025),
                (0.0192, 0.0042),
                (0.0168, 0.0040),
                (0.0158, 0.0015),
            ],
            mat_dark,
            bolt_e,
            segs=36,
            cap_top=False,
        )
        make_lathe(
            f"Ankle_Cap_{side}_{a_side}",
            [
                (0.0160, 0.0005),
                (0.0158, 0.0038),
                (0.0122, 0.0056),
                (0.0048, 0.0062),
            ],
            mat_slate,
            bolt_e,
            segs=36,
            cap_top=True,
        )

    # -------------------------------------------------------------------------
    # 4. DARK ANKLE JOINT SPHERE (local z = -0.432)
    # -------------------------------------------------------------------------
    ank_mesh = bpy.data.meshes.new(f"Ankle_Joint_{side}")
    bm = bmesh.new()
    bmesh.ops.create_uvsphere(bm, u_segments=48, v_segments=32, radius=1.0)
    for v in bm.verts:
        v.co = Vector((v.co.x * 0.058, v.co.y * 0.060, v.co.z * 0.040))
    bmesh.ops.recalc_face_normals(bm, faces=bm.faces)
    bm.to_mesh(ank_mesh)
    bm.free()
    ank_obj = bpy.data.objects.new(f"Ankle_Joint_{side}", ank_mesh)
    ank_obj.location = Vector((0.0, -0.011, -0.432))
    bpy.context.collection.objects.link(ank_obj)
    ank_obj.data.materials.append(mat_dark)
    ank_obj.parent = leg_root
    set_smooth(ank_obj)

    # -------------------------------------------------------------------------
    # 5. CHUNKY BULBOUS CREAM TOE-CAP BOOT + THICKER FLARED SLATE-BLUE SOLE
    # Opus iter5 Fix 1: Scale boot width x1.10, keeping length/width ~1.65!
    # -------------------------------------------------------------------------
    boot_root = make_empty(
        f"Boot_{side}",
        loc=(0.0, -0.014, -0.511),  # z=0 in boot_root is the floor plane (world z = -0.312)!
        rot=(0.0, math.radians(sgn * 2.2), math.radians(foot_yaw_deg)),
        parent=leg_root,
    )

    def boot_footprint(th: float, expand: float = 0.0) -> tuple[float, float]:
        """Chunky bulbous astronaut-boot footprint: width ~0.145m (x1.10), length ~0.232m (~1.60x width)."""
        ca, sa = math.cos(th), math.sin(th)
        y_len = 0.142 if sa < 0 else 0.088
        fore_f = max(0.0, -sa)
        x_w = 0.065 + 0.0085 * (fore_f ** 0.75)
        p = 0.87
        x = math.copysign(abs(ca) ** p, ca) * (x_w + expand)
        y = math.copysign(abs(sa) ** p, sa) * (y_len + expand)
        return x, y

    def toe_spring_z(y: float) -> float:
        """Subtle 3.5 deg upward toe spring for the front 35% of the boot sole."""
        if y < -0.055:
            return (-0.055 - y) * math.tan(math.radians(3.5))
        return 0.0

    # 5A. Thicker Flared Slate-Blue Outsole (height = 0.0195m with subtle outward flare!)
    sole_prof = [
        (0.000, 0.0045),
        (0.003, 0.0072),
        (0.008, 0.0076),
        (0.014, 0.0066),
        (0.018, 0.0048),
        (0.0195, 0.0010),
    ]
    sole_rings = []
    for z, exp in sole_prof:
        ring = []
        for i in range(segs):
            x, y = boot_footprint(2.0 * math.pi * i / segs, expand=exp)
            ring.append((x, y, z + toe_spring_z(y)))
        sole_rings.append(ring)
    build_loft_closed(f"Boot_Sole_{side}", sole_rings, mat_slate, boot_root, cap_bottom=True, cap_top=True)

    # 5B. Crisp Dark Recessed Welt Seam between sole and cream upper
    welt_rings = []
    for z in (0.017, 0.023):
        ring = []
        for i in range(segs):
            x, y = boot_footprint(2.0 * math.pi * i / segs, expand=-0.0012)
            ring.append((x, y, z + toe_spring_z(y)))
        welt_rings.append(ring)
    build_loft_closed(f"Boot_Welt_{side}", welt_rings, mat_dark_recess, boot_root, cap_bottom=False, cap_top=False)

    # 5C. Chunky Bulbous Cream Boot Upper (+12% fuller toe dome + crisp arched Toe-Cap Seam!)
    n_vb = 36
    boot_rings = []
    for j in range(n_vb + 1):
        t = j / n_vb  # 0 = sole welt, 1 = top ankle opening
        ring = []
        for i in range(segs):
            th = 2.0 * math.pi * i / segs
            bx, by = boot_footprint(th, expand=0.0008)
            sa = math.sin(th)
            front_f = max(0.0, -sa)

            # Plump bulbous dome: stays full and wide longer before curving smoothly over toe!
            rad_shrink = math.cos(t * math.pi * 0.5) ** 0.52
            x = bx * rad_shrink
            y_center = 0.012 * (t ** 1.1)
            y = y_center + (by - y_center) * rad_shrink

            z_base = 0.0195 + toe_spring_z(y)
            z_dome = z_base + 0.072 * (math.sin(t * math.pi * 0.5) ** 0.74)
            # Fuller rounded toe cap (+12% higher toe profile!)
            toe_drop = 0.011 * front_f * (math.sin(t * math.pi) ** 1.15)
            z = z_dome - toe_drop

            # Crisp arched Toe-Cap Panel Seam at ~55% of boot length
            if y < -0.022 and z > 0.022:
                y_seam = -0.062 + 0.030 * min(1.0, (x / 0.073) ** 2)
                dist_seam = abs(y - y_seam)
                if dist_seam < 0.0046:
                    g = math.cos((dist_seam / 0.0046) * math.pi * 0.5) ** 2
                    x *= 1.0 - 0.032 * g
                    y += 0.0020 * g
                    z -= 0.0032 * g

            ring.append((x, y, z))
        boot_rings.append(ring)
    build_loft_closed(f"Boot_Upper_{side}", boot_rings, mat_cream, boot_root, cap_bottom=True, cap_top=True)

    # 5D. Rolled Cream Boot Cuff Ring around the top ankle opening
    cuff_prof = [
        (0.058, 0.072),
        (0.061, 0.075),
        (0.062, 0.079),
        (0.060, 0.082),
        (0.054, 0.081),
    ]
    cuff_obj = make_lathe(f"Boot_Cuff_{side}", cuff_prof, mat_cream, boot_root, segs=48, scale_xy=(1.0, 1.08), cap_top=False)
    cuff_obj.location = Vector((0.0, 0.008, 0.0))


def build_legs_component() -> bpy.types.Object:
    # Neutral Mat_Cream #DFD2B8 (no SSS -> eliminates peach cast and matches Filament parity!)
    mat_cream = make_tactile_mat(
        "Mat_Cream", "#DFD2B8", roughness=0.51, specular_ior=0.40, coat_weight=0.01,
        grain_scale=300.0, grain_bump=0.00045, bump_strength=0.16,
    )

    mat_slate = make_tactile_mat(
        "Mat_Slate", "#48607A", roughness=0.55, metallic=0.02, specular_ior=0.30, coat_weight=0.0,
        grain_scale=280.0, grain_bump=0.00035, bump_strength=0.12,
    )
    mat_dark = make_tactile_mat("Mat_Dark", "#252930", roughness=0.40, metallic=0.24, grain_bump=0.0)
    mat_dark_recess = make_tactile_mat("Mat_DarkRecess", "#14171C", roughness=0.60, metallic=0.10, grain_bump=0.0)

    root = make_empty("Legs_Component")
    build_pelvis_assembly(root, mat_cream, mat_dark, mat_dark_recess)

    # Opus iter4 Fix 1: Match 12 deg root yaw -> viewer-left boot points ~straight forward, viewer-right boot angled out!
    build_leg("R", -1.0, root, mat_cream, mat_slate, mat_dark, mat_dark_recess, foot_yaw_deg=-6.0, stance_y_off=-0.016)
    build_leg("L", 1.0, root, mat_cream, mat_slate, mat_dark, mat_dark_recess, foot_yaw_deg=30.0, stance_y_off=0.014)

    return root


def build_concept_crop() -> Image.Image:
    """Crop lower body cleanly from the light concept, starting right at the waist belt top."""
    im = Image.open(CONCEPT_LIGHT).convert("RGB")
    w, h = im.size
    x0, y0, x1, y1 = int(w * 0.335), int(h * 0.532), int(w * 0.695), int(h * 0.948)
    crop = im.crop((x0, y0, x1, y1))
    arr = np.asarray(crop).copy()
    bg_col = np.array([244, 241, 234], dtype=np.uint8)
    # Clean tiny top-right wrist sliver so foreground_mask sees only pelvis/legs/boots
    arr[:50, 260:] = bg_col
    ch, cw = arr.shape[:2]
    side = ch + 28
    sq = np.full((side, side, 3), bg_col, dtype=np.uint8)
    pad_x = (side - cw) // 2
    sq[16 : 16 + ch, pad_x : pad_x + cw] = arr
    return Image.fromarray(sq)


def render_and_score(tag: str) -> tuple[Path, dict]:
    bpy.ops.wm.read_factory_settings(use_empty=True)
    root = build_legs_component()

    # Opus iter4 Fix 1: Reduce yaw 23° -> 12° to eliminate stance foreshortening!
    root.location = Vector((0.0, 0.0, 0.0))
    root.rotation_euler = Euler((0.0, 0.0, math.radians(12.0)), "XYZ")

    scene = bpy.context.scene
    scene.render.engine = "CYCLES"
    scene.cycles.device = "CPU"
    scene.cycles.samples = 48
    scene.cycles.use_denoising = True
    scene.render.threads_mode = "FIXED"
    scene.render.threads = 4
    scene.render.resolution_x = 560
    scene.render.resolution_y = 560
    scene.render.image_settings.file_format = "PNG"
    # Opus iter4 Fix 2: High-key studio look (AgX - Base Contrast) so shadows stay soft warm #C9BFAE!
    scene.view_settings.view_transform = "AgX"
    scene.view_settings.look = "AgX - Base Contrast"
    scene.view_settings.exposure = 0.05

    world = bpy.data.worlds.new("W")
    scene.world = world
    world.use_nodes = True
    nt = world.node_tree
    nt.nodes.clear()
    out = nt.nodes.new("ShaderNodeOutputWorld")

    # Camera ray: warm off-white studio seamless calibrated for AgX Medium Contrast -> #F3EFE8
    bg_c = nt.nodes.new("ShaderNodeBackground")
    bg_c.inputs["Color"].default_value = srgb_to_linear("#F4EFE6")
    bg_c.inputs["Strength"].default_value = 3.8

    # Opus iter4 Fix 2: Raise diffuse world +45% (0.45 -> 0.68) for soft high-key studio bounce!
    bg_d = nt.nodes.new("ShaderNodeBackground")
    bg_d.inputs["Color"].default_value = srgb_to_linear("#F2EDE4")
    bg_d.inputs["Strength"].default_value = 0.68

    lp = nt.nodes.new("ShaderNodeLightPath")
    mix_cam = nt.nodes.new("ShaderNodeMixShader")
    nt.links.new(lp.outputs["Is Camera Ray"], mix_cam.inputs["Fac"])
    nt.links.new(bg_d.outputs["Background"], mix_cam.inputs[1])
    nt.links.new(bg_c.outputs["Background"], mix_cam.inputs[2])
    nt.links.new(mix_cam.outputs["Shader"], out.inputs["Surface"])

    def add_area(name, loc, target, energy, size, color="#FFFFFF", glossy=True, diffuse=True, shape="DISK"):
        ld = bpy.data.lights.new(name, type="AREA")
        ld.shape = shape
        ld.energy = energy
        ld.size = size
        ld.color = srgb_to_linear(color)[:3]
        lo = bpy.data.objects.new(name, ld)
        lo.location = Vector(loc)
        lo.rotation_euler = (Vector(target) - lo.location).to_track_quat("-Z", "Y").to_euler()
        lo.visible_glossy = glossy
        lo.visible_diffuse = diffuse
        bpy.context.collection.objects.link(lo)

    # Opus iter4 Fix 2: High-key studio lighting with large soft camera-right Fill (~50% of Key) -> soft #C9BFAE shadows!
    add_area("Key", (-1.15, -1.35, 1.55), (0, 0, 0), energy=135.0, size=2.3, color="#FFF6EA", glossy=True, diffuse=True)
    add_area("Fill", (1.35, -0.95, 0.35), (0, 0, 0), energy=70.0, size=2.6, color="#FAF4EA", glossy=False, diffuse=True)
    add_area("Rim", (0.95, 1.05, 0.75), (0, 0, 0), energy=110.0, size=0.55, color="#EDF3FF", glossy=True, diffuse=True)

    cam_d = bpy.data.cameras.new("Cam")
    cam_d.lens = 85.0
    cam = bpy.data.objects.new("Cam", cam_d)
    # 85mm portrait lens with -8 deg downward pitch framing full waist belt through chunky boots!
    cam.location = Vector((0.0, -2.38, 0.34))
    cam.rotation_euler = (Vector((0.0, 0.0, -0.002)) - cam.location).to_track_quat("-Z", "Y").to_euler()
    bpy.context.collection.objects.link(cam)
    scene.camera = cam

    raw_path = OUT_DIR / f"part4_legs_raw_{tag}.png"
    scene.render.filepath = str(raw_path)
    bpy.ops.render.render(write_still=True)

    concept_crop = build_concept_crop()
    render_im = Image.open(raw_path).convert("RGB")
    out_4panel = OUT_DIR / f"part4_legs_4panel_{tag}.png"
    metrics = score_component.build_4panel(
        concept_im=concept_crop,
        render_im=render_im,
        title=f"COMPONENT 4: PELVIS, LEGS & BOOTS ({tag})",
        out_path=out_4panel,
        auto_align=True,
    )
    return out_4panel, metrics


if __name__ == "__main__":
    p = argparse.ArgumentParser()
    p.add_argument("--tag", default="iter1")
    args = p.parse_args()
    out_path, metrics = render_and_score(args.tag)
    print(f"4-panel saved: {out_path}")
    print(json.dumps(metrics, indent=2))
