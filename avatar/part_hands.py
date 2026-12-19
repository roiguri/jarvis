"""Standalone Component 3: Hands, Articulated 3-Segment Fingers & Arms.

Aligned 1:1 with Target Concept (`jarvis_3d_concept_dark_1797583273142.jpg` raised waving arm & hand)
and scored automatically via `score_component.py` (4-panel strip: Concept | Render | Edge Overlay | Lab ΔE).

Usage:
    flock -w 300 /tmp/jarvis_blender.lock avatar/.venv-3d/bin/python avatar/part_hands.py --tag iter2
"""

import argparse
import json
import math
import os
from pathlib import Path

import bpy
import bmesh
from mathutils import Euler, Vector
from PIL import Image

import score_component

# Renders, comparisons and concept reference images live outside git (avatar/out/ is
# ignored); set JARVIS_AVATAR_WORK to use another folder.
WORK_DIR = Path(os.environ.get("JARVIS_AVATAR_WORK", Path(__file__).resolve().parent / "out"))
WORK_DIR.mkdir(parents=True, exist_ok=True)
CONCEPT_DARK = WORK_DIR / "jarvis_3d_concept_dark_1797583273142.jpg"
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
    """Calibrated PBR matte vinyl/ceramic material (head iter19: no SSS, neutral warm cream)."""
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
    if parent is not None:
        e.parent = parent
    return e


def make_lathe(
    name: str,
    profile: list[tuple[float, float]],
    mat: bpy.types.Material,
    parent: bpy.types.Object | None = None,
    scale_xy: tuple[float, float] = (1.0, 1.0),
    segs: int = 44,
    cap_bottom: bool = True,
    cap_top: bool = True,
    loc=(0, 0, 0),
    rot=(0, 0, 0),
) -> bpy.types.Object:
    """Create a smooth revolved mesh along local +Z from (radius, z) profile points."""
    m = bpy.data.meshes.new(name)
    bm = bmesh.new()
    rings = []
    for r, z in profile:
        r_clamped = max(1e-5, r)
        ring = [
            bm.verts.new(
                (
                    r_clamped * math.cos(2.0 * math.pi * i / segs) * scale_xy[0],
                    r_clamped * math.sin(2.0 * math.pi * i / segs) * scale_xy[1],
                    z,
                )
            )
            for i in range(segs)
        ]
        rings.append(ring)

    for j in range(len(rings) - 1):
        for i in range(segs):
            ni = (i + 1) % segs
            bm.faces.new((rings[j][i], rings[j][ni], rings[j + 1][ni], rings[j + 1][i]))

    if cap_bottom and profile[0][0] > 1e-4:
        cb = bm.verts.new((0.0, 0.0, profile[0][1]))
        for i in range(segs):
            ni = (i + 1) % segs
            bm.faces.new((rings[0][ni], rings[0][i], cb))

    if cap_top and profile[-1][0] > 1e-4:
        ct = bm.verts.new((0.0, 0.0, profile[-1][1]))
        for i in range(segs):
            ni = (i + 1) % segs
            bm.faces.new((rings[-1][i], rings[-1][ni], ct))

    bmesh.ops.recalc_face_normals(bm, faces=bm.faces)
    bm.to_mesh(m)
    bm.free()

    obj = bpy.data.objects.new(name, m)
    obj.location = Vector(loc)
    obj.rotation_euler = Euler(rot, "XYZ")
    bpy.context.collection.objects.link(obj)
    obj.data.materials.append(mat)
    if parent is not None:
        obj.parent = parent
    set_smooth(obj)
    return obj


def build_phalanx_profile(r_bot: float, r_top: float, length: float, is_tip: bool = False) -> list[tuple[float, float]]:
    """Chunky rolled-bevel industrial-design finger phalanx profile along Z=[0, length]."""
    bev = min(0.0028, length * 0.14)
    if not is_tip:
        return [
            (r_bot * 0.74, 0.0),
            (r_bot * 0.94, bev * 0.35),
            (r_bot * 1.00, bev),
            (0.5 * (r_bot + r_top) * 1.01, length * 0.5),
            (r_top * 1.00, length - bev),
            (r_top * 0.94, length - bev * 0.35),
            (r_top * 0.74, length),
        ]
    # Smooth rounded dome fingertip
    dome_h = r_top * 1.25
    body_h = max(bev * 1.5, length - dome_h)
    pts = [
        (r_bot * 0.74, 0.0),
        (r_bot * 0.94, bev * 0.35),
        (r_bot * 1.00, bev),
        (r_top * 1.00, body_h),
    ]
    n_dome = 8
    for k in range(1, n_dome + 1):
        ang = (k / n_dome) * (math.pi * 0.5)
        r = r_top * math.cos(ang)
        z = body_h + dome_h * math.sin(ang)
        pts.append((max(0.0002, r), z))
    return pts


def build_knuckle_joint(
    name: str,
    radius: float,
    height: float,
    mat_dark: bpy.types.Material,
    parent: bpy.types.Object,
    scale_xy: tuple[float, float] = (1.0, 0.88),
) -> bpy.types.Object:
    """Dark gunmetal inset knuckle ring/pin joint (inset ~0.92x finger radius)."""
    h2 = height * 0.5
    prof = [
        (radius * 0.80, -h2 * 1.30),
        (radius * 0.96, -h2 * 0.80),
        (radius * 1.00, -h2 * 0.30),
        (radius * 0.97, 0.0),
        (radius * 1.00, h2 * 0.30),
        (radius * 0.96, h2 * 0.80),
        (radius * 0.80, h2 * 1.30),
    ]
    return make_lathe(name, prof, mat_dark, parent=parent, scale_xy=scale_xy, segs=36)


def build_finger(
    name: str,
    base_loc: tuple[float, float, float],
    base_rot_deg: tuple[float, float, float],
    seg_lengths: list[float],
    seg_radii: list[tuple[float, float]],
    joint_curls_deg: list[float],
    joint_gaps: list[float],
    mat_cream: bpy.types.Material,
    mat_dark: bpy.types.Material,
    parent: bpy.types.Object,
    scale_y: float = 0.86,
) -> bpy.types.Object:
    """Build a multi-segment articulated finger with dark MCP/PIP/DIP knuckle joints."""
    root = make_empty(
        f"{name}_Root",
        loc=base_loc,
        rot=tuple(math.radians(a) for a in base_rot_deg),
        parent=parent,
    )
    curr_parent = root
    n_segs = len(seg_lengths)

    for idx in range(n_segs):
        r_bot, r_top = seg_radii[idx]
        length = seg_lengths[idx]
        gap = joint_gaps[idx]
        curl = math.radians(joint_curls_deg[idx])

        z_offset = 0.0 if idx == 0 else (seg_lengths[idx - 1] + joint_gaps[idx - 1] * 0.5 + gap * 0.5)
        joint_pivot = make_empty(
            f"{name}_J{idx}",
            loc=(0.0, 0.0, z_offset),
            rot=(curl, 0.0, 0.0),
            parent=curr_parent,
        )

        # Opus iter3 Fix 1: Make MCP knuckle base ring clearly visible where finger meets palm!
        k_rad = r_bot * (0.96 if idx == 0 else 0.92)
        k_h = gap * (1.55 if idx == 0 else 1.25)
        build_knuckle_joint(
            f"{name}_Knuckle_{idx}",
            radius=k_rad,
            height=k_h,
            mat_dark=mat_dark,
            parent=joint_pivot,
            scale_xy=(1.0, scale_y * 0.98),
        )

        prof = build_phalanx_profile(r_bot, r_top, length, is_tip=(idx == n_segs - 1))
        make_lathe(
            f"{name}_Phalanx_{idx}",
            prof,
            mat_cream,
            parent=joint_pivot,
            scale_xy=(1.0, scale_y),
            segs=36,
            loc=(0.0, 0.0, gap * 0.5),
        )
        curr_parent = joint_pivot

    return root


def build_palm(
    mat_cream: bpy.types.Material,
    parent: bpy.types.Object,
) -> bpy.types.Object:
    """Opus iter3 Fix 1: Firm, flatter trapezoidal palm plate (width x0.88, depth x0.75, crisp perimeter bevel) + sleek 0.32x thenar mound."""
    mesh = bpy.data.meshes.new("Palm_Main")
    bm = bmesh.new()
    bmesh.ops.create_uvsphere(bm, u_segments=96, v_segments=72, radius=1.0)

    # Local palm coords (firm architectural plate, width ≈ 1.0x forearm wrist-end width):
    #   Z in [0.000, 0.098]: wrist base at Z=0, arched knuckle ridge at Z~0.092-0.098
    #   X in [-0.048, +0.050]: width x0.88 vs iter3 (no mitten puff!)
    #   Y in [-0.0155, +0.0155]: depth x0.75 vs iter3, flat-ish front/back with crisp perimeter bevel
    for v in bm.verts:
        ux, uy, uz = v.co.x, v.co.y, v.co.z
        t = 0.5 * (uz + 1.0)

        # Clean firm trapezoidal silhouette: snug at wrist (0.032), widening smoothly to knuckles (0.0475)
        half_w = 0.032 + 0.0158 * (math.sin(t * math.pi * 0.66) ** 0.72)
        if t > 0.84:
            top_t = (t - 0.84) / 0.16
            half_w *= 1.0 - 0.07 * (top_t ** 2)

        # Subtle thumb-side contour flare on lower-right (+X)
        thenar_flare = 0.0042 * math.exp(-((t - 0.38) ** 2) / 0.06) if ux > 0 else 0.0
        ux_plate = math.copysign(abs(ux) ** 0.86, ux)
        x = ux_plate * half_w + (ux * thenar_flare if ux > 0 else 0.0)

        # Gently arched knuckle ridge along top (slightly lower on pinky side -X)
        arch = 0.0045 * (1.0 - ((ux - 0.10) ** 2)) - 0.0075 * max(0.0, -ux) ** 1.25
        z_norm = math.copysign(abs(uz) ** 0.82, uz)
        z = 0.047 + 0.046 * z_norm + arch * (t ** 1.55)

        # Firm flat-ish front/back plate (depth x0.75 -> 0.0155m half-thick) with crisp perimeter bevel
        half_thick = 0.0155 * (1.0 - 0.14 * (t ** 1.5))
        uy_flat = math.copysign(abs(uy) ** 0.44, uy)
        y = uy_flat * half_thick

        # Subtle palm center hollow on front (-Y)
        hollow = 0.0014 * math.exp(-(((x + 0.004) / 0.030) ** 2 + ((z - 0.050) / 0.026) ** 2))
        if uy < 0:
            y += hollow * abs(uy)

        # Opus iter4 Fix 1: Seamless single-mesh thenar contour (gentle rise + soft C-shaped medial crease ONLY, no ball outline!)
        dx_m = (x - 0.030) / 0.022
        dz_m = (z - 0.036) / 0.030
        r_m = math.hypot(dx_m, dz_m)

        if uy < 0.05:
            front_w = min(1.0, max(0.0, (0.05 - uy) / 0.40))
            if r_m < 1.0:
                # Broad, gentle organic swell (no protruding sphere!)
                mound = (1.0 - r_m * r_m) ** 1.8
                y -= 0.0028 * mound * front_w
            # Soft C-shaped palmar crease ONLY on the medial/inner edge facing palm center (x < 0.024)
            if 0.002 < x < 0.024 and 0.012 < z < 0.066:
                medial_fade = min(1.0, max(0.0, (0.024 - x) / 0.012))
                d_seam = abs(r_m - 1.00)
                if d_seam < 0.16:
                    g = (math.cos((d_seam / 0.16) * math.pi * 0.5) ** 2) * medial_fade
                    y += 0.0022 * g * front_w

        v.co = Vector((x, y, z))

    bmesh.ops.recalc_face_normals(bm, faces=bm.faces)
    bm.to_mesh(mesh)
    bm.free()

    palm_obj = bpy.data.objects.new("Palm_Main", mesh)
    bpy.context.collection.objects.link(palm_obj)
    palm_obj.data.materials.append(mat_cream)
    palm_obj.parent = parent
    sub = palm_obj.modifiers.new("PalmSubsurf", type="SUBSURF")
    sub.levels = 1
    sub.render_levels = 1
    set_smooth(palm_obj)
    return palm_obj


def build_elbow_joint(mat_dark: bpy.types.Material, parent: bpy.types.Object) -> bpy.types.Object:
    """Opus iter2 Fix 2: Prominent dark #252930 rounded elbow hinge drum + camera-facing circular pin disc (r ≈ 0.5x forearm_r)."""
    elbow = make_empty("Elbow_Assembly", parent=parent)

    # Dark curved elbow hinge drum protruding clearly below the forearm & upper-arm cuffs
    drum_len = 0.086
    drum_r = 0.048
    h = drum_len * 0.5
    drum_prof = [
        (drum_r * 0.68, -h),
        (drum_r * 0.92, -h * 0.86),
        (drum_r * 0.99, -h * 0.64),
        (drum_r * 1.00, -h * 0.34),
        (drum_r * 0.94, -h * 0.26),  # crisp circumferential hinge rib groove
        (drum_r * 1.00, -h * 0.18),
        (drum_r * 1.00, h * 0.18),
        (drum_r * 0.94, h * 0.26),
        (drum_r * 1.00, h * 0.34),
        (drum_r * 0.99, h * 0.64),
        (drum_r * 0.92, h * 0.86),
        (drum_r * 0.68, h),
    ]
    make_lathe(
        "Elbow_Drum",
        drum_prof,
        mat_dark,
        parent=elbow,
        segs=48,
        loc=(0.010, 0.0, -0.016),
        rot=(math.radians(90.0), 0.0, 0.0),
    )

    # Prominent camera-facing circular hinge pin disc (r ≈ 0.50 * forearm_r ≈ 0.027m) on lower-right elbow face!
    cap_prof = [
        (0.0305, 0.000),
        (0.0305, 0.005),
        (0.0285, 0.0085),
        (0.0260, 0.0090),
        (0.0245, 0.0060),  # deep circular bezel groove catching highlight!
        (0.0228, 0.0095),
        (0.0185, 0.0106),
        (0.0020, 0.0110),
    ]
    make_lathe(
        "Elbow_PinCap_Front",
        cap_prof,
        mat_dark,
        parent=elbow,
        segs=48,
        loc=(0.026, -0.034, -0.016),
        rot=(math.radians(92.0), math.radians(-10.0), math.radians(-18.0)),
    )
    return elbow


def build_arm_and_hand() -> bpy.types.Object:
    """Build Component 3 with Opus iter1 Fixes 1 & 2 applied."""
    # Exact neutral Mat_Cream #DFD2B8 (head iter19: NO SSS!)
    mat_cream = make_tactile_mat(
        "Mat_Cream",
        "#DFD2B8",
        roughness=0.51,
        specular_ior=0.40,
        coat_weight=0.01,
        grain_scale=300.0,
        grain_bump=0.00045,
        bump_strength=0.16,
        ao_dist=0.015,
        ao_fac=0.55,
    )
    mat_dark = make_tactile_mat(
        "Mat_Dark",
        "#252930",
        roughness=0.40,
        metallic=0.24,
        grain_bump=0.0,
    )

    arm_root = make_empty("Arm_Root")

    # 1. ELBOW-ANCHORED LAYOUT (Opus iter4 Fix 2: lean forearm ~8 deg further toward viewer-left: -9 -> -16.5 deg!)
    elbow_pivot = make_empty(
        "Elbow_Pivot",
        loc=(0.026, 0.0, -0.228),
        rot=(math.radians(2.0), math.radians(-16.5), math.radians(2.0)),
        parent=arm_root,
    )
    build_elbow_joint(mat_dark, elbow_pivot)

    # 2. UPPER ARM + SHOULDER CAP (Opus iter5 Fix 1: radius x1.12, lowered a further 6 deg -> +71 deg, crisp 0.05*ua_len dark ring!)
    upper_arm_pivot = make_empty(
        "UpperArm_Pivot",
        loc=(0.022, 0.014, 0.006),
        rot=(math.radians(-4.0), math.radians(71.0), math.radians(0.0)),
        parent=elbow_pivot,
    )

    ua_len = 0.198
    ua_prof = [
        (0.040, 0.012),
        (0.054, 0.024),
        (0.0577, 0.040),
        (0.0600, ua_len * 0.48),
        (0.0622, ua_len * 0.88),
        (0.0622, ua_len - 0.006),
        (0.0598, ua_len - 0.002),
        (0.0525, ua_len),
    ]
    make_lathe(
        "Upper_Arm",
        ua_prof,
        mat_cream,
        parent=upper_arm_pivot,
        scale_xy=(1.02, 0.94),
        segs=48,
    )

    # Crisp dark shoulder-bicep ring band (~0.05 * ua_len ≈ 0.010m visible near right frame edge!)
    sring_prof = [
        (0.054, ua_len - 0.006),
        (0.0585, ua_len + 0.001),
        (0.0585, ua_len + 0.010),
        (0.054, ua_len + 0.016),
    ]
    make_lathe(
        "Shoulder_Joint_Ring",
        sring_prof,
        mat_dark,
        parent=upper_arm_pivot,
        scale_xy=(1.02, 0.95),
        segs=44,
    )

    # Smooth cream shoulder cap dome scaled x1.12 to match upper arm
    cap_prof = [
        (0.049, ua_len + 0.009),
        (0.0615, ua_len + 0.011),
        (0.0680, ua_len + 0.019),
        (0.0715, ua_len + 0.033),
        (0.0705, ua_len + 0.050),
        (0.0650, ua_len + 0.068),
        (0.0540, ua_len + 0.084),
        (0.0360, ua_len + 0.096),
        (0.0160, ua_len + 0.102),
        (0.0010, ua_len + 0.104),
    ]
    make_lathe(
        "Shoulder_Cap",
        cap_prof,
        mat_cream,
        parent=upper_arm_pivot,
        scale_xy=(1.04, 0.96),
        segs=48,
    )

    # =========================================================================
    # 3. FOREARM SHELL (Opus iter3 Fix 2: radius -6%, clean taper 1.0 at elbow -> 0.85 at wrist!)
    # =========================================================================
    fa_len = 0.214
    fa_prof = [
        (0.028, 0.006),
        (0.043, 0.016),
        (0.0500, 0.034),
        (0.0518, 0.062),
        (0.0490, 0.114),
        (0.0455, 0.168),
        (0.0438, fa_len - 0.010),
        (0.0424, fa_len - 0.003),
        (0.0398, fa_len + 0.001),  # crisp rounded wrist cuff rim (0.85x elbow radius!)
        (0.0365, fa_len - 0.001),
        (0.0352, fa_len - 0.012),  # recessed wrist socket wall
    ]
    make_lathe(
        "Forearm_Shell",
        fa_prof,
        mat_cream,
        parent=elbow_pivot,
        scale_xy=(1.02, 0.94),
        segs=52,
        cap_top=True,
    )

    # =========================================================================
    # 4. WRIST JOINT (Opus iter4 Fix 2: compensate +4.5 deg CW so hand stays upright as forearm leans left!)
    # =========================================================================
    wrist_pivot = make_empty(
        "Wrist_Pivot",
        loc=(0.0, 0.0, fa_len + 0.004),
        rot=(math.radians(-2.0), math.radians(10.5), math.radians(-2.0)),
        parent=elbow_pivot,
    )
    wr_prof = [
        (0.032, -0.016),
        (0.0365, -0.008),
        (0.0378, 0.000),
        (0.0365, 0.008),
        (0.031, 0.015),
    ]
    make_lathe(
        "Wrist_Joint",
        wr_prof,
        mat_dark,
        parent=wrist_pivot,
        scale_xy=(1.02, 0.90),
        segs=44,
    )

    # =========================================================================
    # 5. PALM & 5 CHUNKY ARTICULATED FINGERS (Opus iter4 Fix 1: scale hand group x1.12 -> 1.21, thumb len x1.15!)
    # =========================================================================
    palm_pivot = make_empty(
        "Palm_Pivot",
        loc=(0.0, 0.0, 0.006),
        rot=(math.radians(0.0), math.radians(2.0), math.radians(0.0)),
        parent=wrist_pivot,
    )
    palm_pivot.scale = Vector((1.21, 1.21, 1.21))
    build_palm(mat_cream, palm_pivot)

    # Relaxed, clustered Pixar-style fingers: minimal splay (<=2.5 deg), warm natural cup curl (18/28/24 deg)!
    fingers_spec = [
        (
            "Pinky",
            (-0.0390, -0.001, 0.0835),
            (8.0, -2.5, 1.5),
            [0.0205, 0.0178, 0.0215],
            [(0.0128, 0.0120), (0.0118, 0.0110), (0.0108, 0.0098)],
            [18.0, 28.0, 24.0],
            [0.0032, 0.0024, 0.0021],
        ),
        (
            "Ring",
            (-0.0190, -0.001, 0.0920),
            (7.5, -1.2, 0.8),
            [0.0248, 0.0222, 0.0258],
            [(0.0144, 0.0136), (0.0134, 0.0126), (0.0122, 0.0112)],
            [18.0, 28.0, 24.0],
            [0.0034, 0.0025, 0.0022],
        ),
        (
            "Middle",
            (0.0030, -0.001, 0.0965),
            (7.0, 0.0, 0.0),
            [0.0274, 0.0240, 0.0284],
            [(0.0152, 0.0144), (0.0142, 0.0132), (0.0130, 0.0118)],
            [17.0, 26.0, 22.0],
            [0.0036, 0.0026, 0.0023],
        ),
        (
            "Index",
            (0.0250, -0.001, 0.0945),
            (7.0, 1.5, -0.8),
            [0.0258, 0.0222, 0.0258],
            [(0.0150, 0.0142), (0.0140, 0.0130), (0.0128, 0.0116)],
            [16.0, 25.0, 21.0],
            [0.0034, 0.0025, 0.0022],
        ),
    ]

    for fname, floc, frot, slens, srads, curls, gaps in fingers_spec:
        build_finger(
            name=fname,
            base_loc=floc,
            base_rot_deg=frot,
            seg_lengths=slens,
            seg_radii=srads,
            joint_curls_deg=curls,
            joint_gaps=gaps,
            mat_cream=mat_cream,
            mat_dark=mat_dark,
            parent=palm_pivot,
            scale_y=0.90,
        )

    # Chunky 2-segment thumb resting gently forward along the index finger
    build_finger(
        name="Thumb",
        base_loc=(0.0400, -0.0080, 0.0420),
        base_rot_deg=(12.0, 20.0, -10.0),
        seg_lengths=[0.0355, 0.0415],
        seg_radii=[(0.0174, 0.0162), (0.0160, 0.0142)],
        joint_curls_deg=[14.0, 20.0],
        joint_gaps=[0.0040, 0.0028],
        mat_cream=mat_cream,
        mat_dark=mat_dark,
        parent=palm_pivot,
        scale_y=0.92,
    )

    return arm_root


def get_concept_crop() -> Image.Image:
    """Extract clean square crop flush-right so shoulder cap naturally exits the right frame border."""
    im = Image.open(CONCEPT_DARK).convert("RGB")
    crop = im.crop((0, 485, 314, 965))
    bg = im.getpixel((10, 500))
    sq = Image.new("RGB", (480, 480), bg)
    sq.paste(crop, (480 - crop.width, 0))
    return sq


def render_and_score(tag: str) -> tuple[Path, dict]:
    bpy.ops.wm.read_factory_settings(use_empty=True)
    arm = build_arm_and_hand()
    arm.location = Vector((0.0, 0.0, 0.0))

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
    scene.view_settings.view_transform = "AgX"
    scene.view_settings.look = "AgX - Medium High Contrast"
    scene.view_settings.exposure = 0.05

    # Exact calibrated studio World from head iter19
    world = bpy.data.worlds.new("W")
    scene.world = world
    world.use_nodes = True
    nt = world.node_tree
    nt.nodes.clear()
    out = nt.nodes.new("ShaderNodeOutputWorld")

    bg_c = nt.nodes.new("ShaderNodeBackground")
    bg_c.inputs["Color"].default_value = srgb_to_linear("#1D1F22")
    bg_c.inputs["Strength"].default_value = 0.92

    bg_d = nt.nodes.new("ShaderNodeBackground")
    bg_d.inputs["Color"].default_value = srgb_to_linear("#26282E")
    bg_d.inputs["Strength"].default_value = 0.22

    tc_w = nt.nodes.new("ShaderNodeTexCoord")
    sep_w = nt.nodes.new("ShaderNodeSeparateXYZ")
    ramp_w = nt.nodes.new("ShaderNodeValToRGB")
    ramp_w.color_ramp.elements[0].position = 0.0
    ramp_w.color_ramp.elements[0].color = srgb_to_linear("#121418")
    ramp_w.color_ramp.elements[1].position = 0.42
    ramp_w.color_ramp.elements[1].color = srgb_to_linear("#D6CFC2")
    bg_g = nt.nodes.new("ShaderNodeBackground")
    bg_g.inputs["Strength"].default_value = 1.75
    nt.links.new(tc_w.outputs["Generated"], sep_w.inputs["Vector"])
    nt.links.new(sep_w.outputs["Z"], ramp_w.inputs["Fac"])
    nt.links.new(ramp_w.outputs["Color"], bg_g.inputs["Color"])

    lp = nt.nodes.new("ShaderNodeLightPath")
    mix_dg = nt.nodes.new("ShaderNodeMixShader")
    nt.links.new(lp.outputs["Is Glossy Ray"], mix_dg.inputs["Fac"])
    nt.links.new(bg_d.outputs["Background"], mix_dg.inputs[1])
    nt.links.new(bg_g.outputs["Background"], mix_dg.inputs[2])

    mix_cam = nt.nodes.new("ShaderNodeMixShader")
    nt.links.new(lp.outputs["Is Camera Ray"], mix_cam.inputs["Fac"])
    nt.links.new(mix_dg.outputs["Shader"], mix_cam.inputs[1])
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

    # Opus iter5 Fix 2: Key angled camera-right-high + fill reduced ~25% so forearm's left side falls into soft #8E8678 shadow!
    target_pt = (0.01, 0.0, 0.00)
    add_area("Key", (0.82, -1.08, 1.28), target_pt, energy=122.0, size=1.80, color="#FFF0DC", glossy=True, diffuse=True)
    add_area("Fill", (-1.15, -0.65, 0.15), target_pt, energy=6.0, size=1.6, color="#F2ECE2", glossy=False, diffuse=True)
    add_area("Rim", (-0.78, 0.86, 0.62), target_pt, energy=165.0, size=0.36, color="#DCEBFF", glossy=True, diffuse=True)

    # 85mm portrait lens framing fingertips near top, elbow near bottom, shoulder cap exiting right edge!
    cam_d = bpy.data.cameras.new("Cam")
    cam_d.lens = 85.0
    cam = bpy.data.objects.new("Cam", cam_d)
    cam.location = Vector((-0.055, -1.24, 0.010))
    cam.rotation_euler = (Vector((-0.055, 0.0, 0.005)) - cam.location).to_track_quat("-Z", "Y").to_euler()
    bpy.context.collection.objects.link(cam)
    scene.camera = cam

    raw_path = OUT_DIR / f"part3_hands_raw_{tag}.png"
    scene.render.filepath = str(raw_path)
    bpy.ops.render.render(write_still=True)

    crop = get_concept_crop()
    render_im = Image.open(raw_path).convert("RGB")
    out_4panel = OUT_DIR / f"part3_hands_4panel_{tag}.png"
    metrics = score_component.build_4panel(
        concept_im=crop,
        render_im=render_im,
        title=f"COMPONENT 3: HANDS & ARM ({tag})",
        out_path=out_4panel,
        auto_align=True,
    )
    return out_4panel, metrics


if __name__ == "__main__":
    p = argparse.ArgumentParser()
    p.add_argument("--tag", default="iter2")
    args = p.parse_args()
    out_path, metrics = render_and_score(args.tag)
    print(f"4-panel saved: {out_path}")
    print(json.dumps(metrics, indent=2))
