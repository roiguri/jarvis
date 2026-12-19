"""Standalone Component 2: Torso, Neck, Collar, Chest Arch & Broken-Ring Orbit Badge.

Rebuilt cleanly from scratch for true industrial-design fidelity against Target Concept:
- Sleek anatomically tapered convex breastplate (NOT a boxy bucket!)
- Bold sweeping ergonomic ∩ chest bottom arch with smooth rounded cream roll lip
- Recessed dark mechanical shoulder socket rings + seated shoulder balls + jointed upper arms
- Crisp machined beveled slate collar + 2-groove dark mechanical neck
- Smooth recessed abdomen with 2 crisp converging vertical panel seams + flush contoured waist belt
- Fine-wire broken-ring orbit chest badge

Usage:
    flock -w 300 /tmp/jarvis_blender.lock avatar/.venv-3d/bin/python avatar/part_torso.py --tag iter11
"""

import argparse
import json
import math
import os
from pathlib import Path

import bpy
import bmesh
from mathutils import Euler, Matrix, Vector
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
    roughness: float = 0.46,
    metallic: float = 0.0,
    specular_ior: float = 0.45,
    coat_weight: float = 0.04,
    coat_roughness: float = 0.24,
    grain_scale: float = 300.0,
    grain_bump: float = 0.00035,
    bump_strength: float = 0.12,
    ao_factor: float = 0.50,
    ao_dist: float = 0.016,
) -> bpy.types.Material:
    """Calibrated matte vinyl/ceramic PBR material matching part_head.py."""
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

    if ao_factor > 0.0:
        ao = nt.nodes.new("ShaderNodeAmbientOcclusion")
        ao.samples = 8
        ao.inputs["Distance"].default_value = ao_dist
        ao.inputs["Color"].default_value = base_col
        mix_ao = nt.nodes.new("ShaderNodeMix")
        mix_ao.data_type = "RGBA"
        mix_ao.blend_type = "MULTIPLY"
        mix_ao.inputs["Factor"].default_value = ao_factor
        mix_ao.inputs["A"].default_value = base_col
        nt.links.new(ao.outputs["AO"], mix_ao.inputs["B"])
        nt.links.new(mix_ao.outputs["Result"], bsdf.inputs["Base Color"])

    if grain_bump > 0.0:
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
        rmap.inputs["To Min"].default_value = max(0.05, roughness - 0.045)
        rmap.inputs["To Max"].default_value = min(0.95, roughness + 0.045)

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


def superellipse_pt(theta: float, rx: float, ry: float, p: float = 2.35) -> tuple[float, float]:
    ca, sa = math.cos(theta), math.sin(theta)
    exp = 2.0 / p
    x = math.copysign(abs(ca) ** exp, ca) * rx
    y = math.copysign(abs(sa) ** exp, sa) * ry
    return x, y


def chest_surface_xy(theta: float, z: float) -> tuple[float, float]:
    """Plump, sculpted 3D convex chest peaking cleanly in upper-mid chest (35% below collar) and rolling smoothly in at the hem."""
    u = max(0.0, min(1.0, (z + 0.125) / 0.285))
    rx_base = 0.114 + 0.044 * (u ** 0.62)
    # Peak convexity higher in upper-mid chest (u ~ 0.62), tucking smoothly inward at bottom hem (rolled lip, not belly ledge!)
    ry_base = 0.086 + 0.036 * (math.sin(min(1.0, u ** 0.78) * math.pi * 0.94))
    rx, ry = rx_base, ry_base

    x, y = superellipse_pt(theta, rx, ry, p=1.92)
    if y < 0.0:
        front_fac = (-y / max(1e-4, ry)) ** 1.25
        # Peak convex pectoral/chest fullness at u~0.62, tapering 20% tighter in lowest 15% near the arch lip
        u_peak = min(1.0, u ** 0.72)
        chest_puff = 0.032 * (math.sin(u_peak * math.pi) ** 0.95) * front_fac
        y -= chest_puff
    return x, y


def chest_hem_z(theta: float) -> float:
    """Compact, sweeping curved ∩ arch (slightly higher/tighter vertical chest proportion, zero empty chest space)."""
    alpha_f = abs(math.atan2(math.cos(theta), -math.sin(theta)))
    alpha_b = math.pi - alpha_f
    z_flank = -0.108
    z_front_apex = -0.022
    z_back = -0.082
    tf = min(1.0, alpha_f / (math.pi * 0.45))
    tb = min(1.0, alpha_b / (math.pi * 0.45))
    arch_f = (math.cos(tf * math.pi * 0.5)) ** 1.85
    arch_b = (math.cos(tb * math.pi * 0.5)) ** 1.85
    return z_flank + (z_front_apex - z_flank) * arch_f + (z_back - z_flank) * arch_b


def build_chest_plate(
    mat_cream: bpy.types.Material,
    mat_socket: bpy.types.Material,
    parent: bpy.types.Object,
) -> bpy.types.Object:
    """Sculpted thick-walled ergonomic breastplate with continuous curved shoulder dome + plump rounded ∩ roll lip!"""
    mesh = bpy.data.meshes.new("Chest_Plate")
    bm = bmesh.new()

    n_seg = 96
    n_body = 22
    n_dome = 10
    outer_rings = []

    # 1. Continuous curved 10-ring quarter-ellipse shoulder dome rolling smoothly from collar (r=0.072) to upper chest (z=0.112)
    for j in range(n_dome):
        phi = (math.pi * 0.5) * (j / n_dome)
        sp, cp = math.sin(phi), math.cos(phi)
        ring = []
        for i in range(n_seg):
            th = 2.0 * math.pi * i / n_seg
            front = max(0.0, -math.sin(th))
            z_collar = 0.156 - 0.014 * (front ** 1.4)
            z_join = 0.112
            z = z_join + (z_collar - z_join) * cp
            x_join, y_join = chest_surface_xy(th, z_join)
            x_col = 0.072 * math.cos(th)
            y_col = 0.068 * math.sin(th)
            x = x_col + (x_join - x_col) * (sp ** 0.80)
            y = y_col + (y_join - y_col) * (sp ** 0.80)
            ring.append(bm.verts.new((x, y, z)))
        outer_rings.append(ring)

    # 2. Main sculpted tapered chest body from z_join (0.112) down to deep fluid ∩ arch hem
    for j in range(n_body + 1):
        v_t = j / n_body
        ring = []
        for i in range(n_seg):
            th = 2.0 * math.pi * i / n_seg
            z_join = 0.112
            z_bot = chest_hem_z(th)
            z = z_join * (1.0 - v_t) + z_bot * v_t
            x, y = chest_surface_xy(th, z)
            ring.append(bm.verts.new((x, y, z)))
        outer_rings.append(ring)

    # Plump 9mm rounded cream roll lip tucking tightly onto abdomen
    lip_prof = [
        (0.996, -0.0025),
        (0.986, -0.0052),
        (0.970, -0.0062),
        (0.952, -0.0046),
        (0.938, -0.0005),
        (0.930, 0.0100),
        (0.922, 0.0450),
    ]
    for r_scale, dz in lip_prof:
        ring = []
        for i in range(n_seg):
            th = 2.0 * math.pi * i / n_seg
            zb = chest_hem_z(th)
            x, y = chest_surface_xy(th, zb)
            ring.append(bm.verts.new((x * r_scale, y * r_scale, zb + dz)))
        outer_rings.append(ring)

    # Cap top collar opening cleanly inward
    top_inner = []
    for i in range(n_seg):
        th = 2.0 * math.pi * i / n_seg
        top_inner.append(bm.verts.new((0.048 * math.cos(th), 0.048 * math.sin(th), 0.148)))
    outer_rings.insert(0, top_inner)

    for j in range(len(outer_rings) - 1):
        for i in range(n_seg):
            ni = (i + 1) % n_seg
            bm.faces.new((outer_rings[j][i], outer_rings[j][ni], outer_rings[j + 1][ni], outer_rings[j + 1][i]))

    # Close top and bottom inner caps to keep solid manifold
    bm.faces.new(outer_rings[0][::-1])
    bm.faces.new(outer_rings[-1])

    bmesh.ops.recalc_face_normals(bm, faces=bm.faces)
    bm.to_mesh(mesh)
    bm.free()

    chest = bpy.data.objects.new("Chest_Plate", mesh)
    bpy.context.collection.objects.link(chest)
    chest.data.materials.append(mat_cream)
    chest.data.materials.append(mat_socket)
    chest.parent = parent
    set_smooth(chest)

    # Boolean-subtract smooth concave spherical shoulder socket cups directly into Chest_Plate!
    # Assigning mat_socket to the cutter means the carved concave cup automatically inherits Mat_Socket:
    # -> 100% flush, continuous, uniform-width dark C-socket from shoulder top to armpit, ZERO clipping, ZERO air gap, ZERO armpit beak!
    for side, sgn in (("L", -1.0), ("R", 1.0)):
        cm = bpy.data.meshes.new(f"ShoulderCut_{side}")
        cb = bmesh.new()
        # Snug spherical cup (radius 0.058) hugging the shoulder ball tightly -> ZERO empty scooped-out bowl!
        bmesh.ops.create_uvsphere(cb, u_segments=56, v_segments=36, radius=0.058)
        for v in cb.verts:
            v.co = Vector((v.co.x * 0.94, v.co.y * 0.96, v.co.z * 1.15))
        bmesh.ops.recalc_face_normals(cb, faces=cb.faces)
        cb.to_mesh(cm)
        cb.free()
        cutter = bpy.data.objects.new(f"ShoulderCut_{side}", cm)
        cutter.data.materials.append(mat_socket)
        cutter.location = Vector((sgn * 0.153, -0.010, 0.060))
        cutter.rotation_euler = Euler((math.radians(3.0), math.radians(-sgn * 6.0), 0.0), "XYZ")
        bpy.context.collection.objects.link(cutter)
        set_smooth(cutter)

        bm_mod = chest.modifiers.new(f"Cut_{side}", type="BOOLEAN")
        bm_mod.operation = "DIFFERENCE"
        bm_mod.solver = "EXACT"
        bm_mod.object = cutter
        bpy.context.view_layer.objects.active = chest
        bpy.ops.object.modifier_apply(modifier=f"Cut_{side}")
        bpy.data.objects.remove(cutter, do_unlink=True)

    # Extract exact 3D boundary edge loops where Mat_Cream (slot 0) meets Mat_Socket (slot 1)
    # and sweep a smooth convex rounded rubber gasket tube directly along each exact 3D curve!
    # -> 100% flush to chest curvature, ZERO clipping, ZERO armpit beak, ZERO empty bowl, soft rubber highlight!
    bm_c = bmesh.new()
    bm_c.from_mesh(chest.data)
    bm_c.edges.ensure_lookup_table()
    boundary_edges = []
    for e in bm_c.edges:
        mats = {f.material_index for f in e.link_faces}
        if 0 in mats and 1 in mats:
            boundary_edges.append((e.verts[0].index, e.verts[1].index))
    vert_coords = {v.index: v.co.copy() for v in bm_c.verts}
    bm_c.free()

    # Chain boundary edges into closed ordered loops (one for L shoulder, one for R shoulder)
    adj: dict[int, list[int]] = {}
    for a, b in boundary_edges:
        adj.setdefault(a, []).append(b)
        adj.setdefault(b, []).append(a)
    visited = set()
    loops: list[list[Vector]] = []
    for start in adj:
        if start in visited:
            continue
        loop_idx = [start]
        visited.add(start)
        cur = start
        while True:
            nxt = None
            for nb in adj.get(cur, []):
                if nb not in visited:
                    nxt = nb
                    break
            if nxt is None:
                break
            visited.add(nxt)
            loop_idx.append(nxt)
            cur = nxt
        if len(loop_idx) >= 12:
            loops.append([vert_coords[idx] for idx in loop_idx])

    for li, pts in enumerate(loops):
        # Resample & Laplacian-smooth the 3D boundary loop into 64 clean uniform points
        n_pts = len(pts)
        # 4 passes of gentle Laplacian smoothing to keep the gasket silky-smooth
        sm = [p.copy() for p in pts]
        for _ in range(4):
            sm = [0.25 * sm[(i - 1) % n_pts] + 0.50 * sm[i] + 0.25 * sm[(i + 1) % n_pts] for i in range(n_pts)]
        ctr = sum(sm, Vector((0.0, 0.0, 0.0))) / len(sm)
        sgn = 1.0 if ctr.x > 0.0 else -1.0

        gm = bpy.data.meshes.new(f"Shoulder_Gasket_{li}")
        gb = bmesh.new()
        n_sec = 20
        r_tube_out = 0.0082
        r_tube_rad = 0.0108
        g_rings = []
        for i in range(n_pts):
            p = sm[i]
            tang = (sm[(i + 1) % n_pts] - sm[(i - 1) % n_pts]).normalized()
            out_n = Vector((p.x, p.y, 0.2 * (p.z - 0.06))).normalized()
            out_n = (out_n - tang * out_n.dot(tang)).normalized()
            rad_n = tang.cross(out_n).normalized()
            if rad_n.dot(p - ctr) < 0.0:
                rad_n = -rad_n
            ring = []
            for k in range(n_sec):
                ang = 2.0 * math.pi * k / n_sec
                # Chunky flattened-oval rubber gasket ring (radial 1.0 : depth 0.76, tucked slightly inward toward ball)
                offset = out_n * (math.cos(ang) * r_tube_out) + rad_n * (math.sin(ang) * r_tube_rad - 0.0022)
                ring.append(gb.verts.new(p + offset))
            g_rings.append(ring)
        for i in range(n_pts):
            ni = (i + 1) % n_pts
            for k in range(n_sec):
                nk = (k + 1) % n_sec
                gb.faces.new((g_rings[i][k], g_rings[i][nk], g_rings[ni][nk], g_rings[ni][k]))
        bmesh.ops.recalc_face_normals(gb, faces=gb.faces)
        gb.to_mesh(gm)
        gb.free()
        g_obj = bpy.data.objects.new(f"Shoulder_Gasket_{li}", gm)
        bpy.context.collection.objects.link(g_obj)
        g_obj.data.materials.append(mat_socket)
        g_obj.parent = parent
        set_smooth(g_obj)

    # Crisp subtle bevel on the cream rim meeting the rubber gasket
    bev = chest.modifiers.new("SocketBevel", type="BEVEL")
    bev.limit_method = "ANGLE"
    bev.angle_limit = math.radians(36.0)
    bev.width = 0.0028
    bev.segments = 2
    bev.use_clamp_overlap = True
    bpy.context.view_layer.objects.active = chest
    bpy.ops.object.modifier_apply(modifier="SocketBevel")
    set_smooth(chest)

    return chest


def lathe(
    name: str,
    prof: list[tuple[float, float]],
    mat: bpy.types.Material,
    parent: bpy.types.Object,
    segs: int = 64,
    scale_xy: tuple[float, float] = (1.0, 1.0),
    cap_top: bool = False,
    cap_bot: bool = False,
) -> bpy.types.Object:
    m = bpy.data.meshes.new(name)
    b = bmesh.new()
    rings = []
    for r, z in prof:
        rings.append(
            [
                b.verts.new(
                    (
                        r * math.cos(2.0 * math.pi * i / segs) * scale_xy[0],
                        r * math.sin(2.0 * math.pi * i / segs) * scale_xy[1],
                        z,
                    )
                )
                for i in range(segs)
            ]
        )
    for j in range(len(rings) - 1):
        for i in range(segs):
            ni = (i + 1) % segs
            b.faces.new((rings[j][i], rings[j][ni], rings[j + 1][ni], rings[j + 1][i]))
    if cap_bot:
        b.faces.new(rings[0][::-1])
    if cap_top:
        b.faces.new(rings[-1])
    bmesh.ops.recalc_face_normals(b, faces=b.faces)
    b.to_mesh(m)
    b.free()
    o = bpy.data.objects.new(name, m)
    bpy.context.collection.objects.link(o)
    o.data.materials.append(mat)
    o.parent = parent
    set_smooth(o)
    return o


def build_collar_and_neck(
    mat_slate: bpy.types.Material,
    mat_neck: bpy.types.Material,
    parent: bpy.types.Object,
) -> None:
    """Crisp beveled slate collar + deep dark inner cup + shorter ultra-matte 2-groove mechanical neck."""
    collar_pivot = make_empty(
        "Collar_Pivot",
        loc=(0.0, -0.005, 0.149),
        rot=(math.radians(13.0), 0.0, 0.0),
        parent=parent,
    )
    collar_prof = [
        (0.105, -0.028),
        (0.104, -0.008),
        (0.102, 0.002),
        (0.097, 0.011),
        (0.087, 0.018),
        (0.073, 0.020),
        (0.067, 0.018),
        (0.064, 0.012),
        (0.061, -0.016),
    ]
    lathe("Collar_Slate", collar_prof, mat_slate, collar_pivot, segs=72, scale_xy=(1.03, 0.96))

    # Deep dark recessed collar cup framing the ribbed neck
    cup_prof = [
        (0.065, 0.014),
        (0.063, 0.008),
        (0.055, -0.004),
        (0.046, -0.004),
    ]
    lathe("Collar_Inner_Dark", cup_prof, mat_neck, collar_pivot, segs=64, scale_xy=(1.03, 0.96))

    # Shorter (-40% visible height!) ultra-matte dark mechanical neck with 2 crisp subtle grooves (zero chrome glare!)
    neck_prof = [
        (0.055, 0.142),
        (0.053, 0.162),
        (0.049, 0.166),
        (0.049, 0.175),
        (0.0468, 0.177),  # Groove 1
        (0.049, 0.179),
        (0.049, 0.188),
        (0.0468, 0.190),  # Groove 2
        (0.049, 0.192),
        (0.049, 0.199),
    ]
    lathe("Neck_Dark", neck_prof, mat_neck, parent, segs=64, scale_xy=(1.02, 0.98), cap_top=True)


def build_abdomen_and_waist(
    mat_cream: bpy.types.Material,
    mat_abdomen: bpy.types.Material,
    mat_dark: bpy.types.Material,
    parent: bpy.types.Object,
) -> None:
    """192-segment abdomen mathematically inset ~6mm behind chest_surface_xy (ZERO dark hollow gap!) + crisp seams + clean belt."""
    m = bpy.data.meshes.new("Abdomen")
    bm = bmesh.new()
    n_seg = 192
    n_rings = 30
    z_top, z_bot = -0.006, -0.142
    rings = []
    for j in range(n_rings + 1):
        t = j / n_rings
        z = z_top * (1.0 - t) + z_bot * t
        seam_x = 0.062 - 0.012 * t
        seam_fade = 1.0 if t < 0.86 else max(0.0, (0.96 - t) / 0.10)
        # Tight 3.8mm flush porcelain panel step behind chest_surface_xy (eliminates remaining dark shadow space under arch!)
        blend_waist = t ** 1.25
        ring = []
        for i in range(n_seg):
            th = 2.0 * math.pi * i / n_seg
            cx, cy = chest_surface_xy(th, max(z, -0.105))
            r_c = math.hypot(cx, cy)
            inset = 0.0038
            scale_in = max(0.5, (r_c - inset) / max(1e-4, r_c))
            ax_top, ay_top = cx * scale_in, cy * scale_in
            ax_bot, ay_bot = superellipse_pt(th, 0.109, 0.088, p=2.15)
            x = ax_top * (1.0 - blend_waist) + ax_bot * blend_waist
            y = ay_top * (1.0 - blend_waist) + ay_bot * blend_waist
            if y < -0.02 and seam_fade > 0.0:
                d_seam = abs(abs(x) - seam_x)
                # Crisp clearly-readable hairline groove (half-width 2.2mm, depth 2.6mm)
                if d_seam < 0.0022:
                    g = (1.0 - d_seam / 0.0022) * seam_fade
                    y += 0.0026 * g
            ring.append(bm.verts.new((x, y, z)))
        rings.append(ring)

    for j in range(n_rings):
        for i in range(n_seg):
            ni = (i + 1) % n_seg
            bm.faces.new((rings[j][i], rings[j][ni], rings[j + 1][ni], rings[j + 1][i]))
    bm.faces.new(rings[0][::-1])
    bm.faces.new(rings[-1])
    bmesh.ops.recalc_face_normals(bm, faces=bm.faces)
    bm.to_mesh(m)
    bm.free()

    abd = bpy.data.objects.new("Abdomen", m)
    bpy.context.collection.objects.link(abd)
    abd.data.materials.append(mat_abdomen)
    abd.parent = parent
    set_smooth(abd)

    # Single clean contoured cream waist band raised 12mm for compact torso proportion
    wm = bpy.data.meshes.new("Waist_Belt")
    bw = bmesh.new()
    belt_prof = [
        (0.992, -0.140),
        (1.032, -0.1415),
        (1.044, -0.145),
        (1.044, -0.164),
        (1.032, -0.1675),
        (0.992, -0.169),
    ]
    wrings = []
    for rs, z in belt_prof:
        wrings.append([bw.verts.new((*superellipse_pt(2.0 * math.pi * i / 96, 0.111 * rs, 0.088 * rs, p=2.22), z)) for i in range(96)])
    for j in range(len(wrings) - 1):
        for i in range(96):
            ni = (i + 1) % 96
            bw.faces.new((wrings[j][i], wrings[j][ni], wrings[j + 1][ni], wrings[j + 1][i]))
    bw.faces.new(wrings[0][::-1])
    bw.faces.new(wrings[-1])
    bmesh.ops.recalc_face_normals(bw, faces=bw.faces)
    bw.to_mesh(wm)
    bw.free()
    belt = bpy.data.objects.new("Waist_Belt", wm)
    bpy.context.collection.objects.link(belt)
    belt.data.materials.append(mat_cream)
    belt.parent = parent
    set_smooth(belt)

    # Lower pelvis continuation stub below belt
    pm = bpy.data.meshes.new("Pelvis_Stub")
    bp = bmesh.new()
    pel_prof = [(0.110, -0.167), (0.107, -0.195), (0.098, -0.219)]
    prings = []
    for r, z in pel_prof:
        prings.append([bp.verts.new((*superellipse_pt(2.0 * math.pi * i / 64, r, r * 0.79, p=2.22), z)) for i in range(64)])
    for j in range(len(prings) - 1):
        for i in range(64):
            ni = (i + 1) % 64
            bp.faces.new((prings[j][i], prings[j][ni], prings[j + 1][ni], prings[j + 1][i]))
    bmesh.ops.recalc_face_normals(bp, faces=bp.faces)
    bp.to_mesh(pm)
    bp.free()
    pel = bpy.data.objects.new("Pelvis_Stub", pm)
    bpy.context.collection.objects.link(pel)
    pel.data.materials.append(mat_cream)
    pel.parent = parent
    set_smooth(pel)

    # Subtle hairline shadow groove between abdomen and waist belt
    lathe("Waist_Groove", [(0.1095, -0.139), (0.111, -0.1405), (0.1095, -0.142)], mat_dark, parent, segs=64, scale_xy=(1.0, 0.79))


def build_shoulders_and_arms(mat_cream: bpy.types.Material, mat_socket: bpy.types.Material, parent: bpy.types.Object) -> None:
    """Shoulder balls seated concentrically inside the Boolean-carved dark concave cups (ZERO separate torus clipping!)."""
    for side, sgn in (("L", -1.0), ("R", 1.0)):
        # Seated snugly right inside the exact-contour rubber gasket ring (zero gap, clear dark C-gasket on both sides!)
        arm = make_empty(
            f"Arm_{side}",
            loc=(sgn * 0.161, -0.004, 0.060),
            rot=(math.radians(2.0), math.radians(-sgn * 2.0), 0.0),
            parent=parent,
        )
        # Upward-into-armpit deltoid seam (15 deg slope)
        seam_slope = -sgn * 0.20
        seam_z0 = -0.044

        def make_sheared_lathe(name, prof, mat, cap_top=False, cap_bot=False, shear_band=None):
            m = bpy.data.meshes.new(name)
            b = bmesh.new()
            segs = 56
            rings = []
            for r, z in prof:
                ring = []
                # Apply shear smoothly where z is within shear_band (or everywhere if None)
                if shear_band is None:
                    w_s = 1.0
                else:
                    z_a, z_b = shear_band
                    w_s = max(0.0, min(1.0, (z - z_a) / (z_b - z_a))) if z_b != z_a else 1.0
                for i in range(segs):
                    th = 2.0 * math.pi * i / segs
                    vx = r * math.cos(th) * 0.94
                    vy = r * math.sin(th)
                    vz = z + seam_slope * vx * w_s
                    ring.append(b.verts.new((vx, vy, vz)))
                rings.append(ring)
            for j in range(len(rings) - 1):
                for i in range(segs):
                    ni = (i + 1) % segs
                    b.faces.new((rings[j][i], rings[j][ni], rings[j + 1][ni], rings[j + 1][i]))
            if cap_bot:
                b.faces.new(rings[0][::-1])
            if cap_top:
                b.faces.new(rings[-1])
            bmesh.ops.recalc_face_normals(b, faces=b.faces)
            b.to_mesh(m)
            b.free()
            o = bpy.data.objects.new(name, m)
            bpy.context.collection.objects.link(o)
            o.data.materials.append(mat)
            o.parent = arm
            set_smooth(o)
            return o

        # Distinct rounded shoulder ball (1.30x upper-arm diameter) tapering cleanly into a crisp waist at the deltoid seam!
        cap_prof = [
            (0.001, 0.054),
            (0.018, 0.051),
            (0.032, 0.042),
            (0.042, 0.027),
            (0.0460, 0.008),
            (0.0450, -0.010),
            (0.0395, -0.026),
            (0.0335, -0.038),
            (0.0305, seam_z0 + 0.0018),
        ]
        make_sheared_lathe(f"Shoulder_Cap_{side}", cap_prof, mat_cream, cap_top=True, shear_band=(-0.005, seam_z0))

        # Crisp dark mechanical ball-to-arm junction seam mating flush between rounded shoulder ball and narrower upper arm
        joint_prof = [
            (0.0295, seam_z0 + 0.0030),
            (0.0332, seam_z0 + 0.0008),
            (0.0332, seam_z0 - 0.0022),
            (0.0295, seam_z0 - 0.0044),
        ]
        make_sheared_lathe(f"Bicep_Joint_{side}", joint_prof, mat_socket, shear_band=None)

        # Distinct narrower tapered upper arm (ball_r / arm_r ~ 1.30 -> natural articulated robot arm, NOT a single sausage!)
        arm_prof = [
            (0.0305, seam_z0 - 0.0018),
            (0.0338, seam_z0 - 0.0075),
            (0.0342, seam_z0 - 0.022),
            (0.0315, -0.175),
            (0.0295, -0.265),
        ]
        make_sheared_lathe(f"UpperArm_{side}", arm_prof, mat_cream, cap_bot=True, shear_band=(-0.120, seam_z0))


def chest_surface_point_and_normal(wx: float, wz: float) -> tuple[Vector, Vector]:
    """Exact analytic 3D point + outward unit normal on the front of chest_surface_xy for any (wx, wz)."""
    lo_th, hi_th = -math.pi * 0.5, 0.0
    if wx < 0.0:
        lo_th, hi_th = -math.pi, -math.pi * 0.5
    for _ in range(20):
        mid = 0.5 * (lo_th + hi_th)
        mx, _ = chest_surface_xy(mid, wz)
        if mx < wx:
            lo_th = mid
        else:
            hi_th = mid
    th = 0.5 * (lo_th + hi_th)
    px, py = chest_surface_xy(th, wz)
    x1, y1 = chest_surface_xy(th - 0.015, wz)
    x2, y2 = chest_surface_xy(th + 0.015, wz)
    tx = Vector((x2 - x1, y2 - y1, 0.0)).normalized()
    _, py_dn = chest_surface_xy(th, wz - 0.008)
    _, py_up = chest_surface_xy(th, wz + 0.008)
    tz = Vector((0.0, py_up - py_dn, 0.016)).normalized()
    n_out = tz.cross(tx).normalized()
    if n_out.y > 0.0:
        n_out = -n_out
    return Vector((px, py, wz)), n_out


def build_orbit_badge(mat_red: bpy.types.Material, mat_slate: bpy.types.Material, parent: bpy.types.Object) -> None:
    """Precision flat-relief broken-ring orbit badge projected EXACTLY onto chest_surface_xy (100% ZERO clipping!)."""
    bx, bz = 0.062, 0.068
    p_c, n_c = chest_surface_point_and_normal(bx, bz)
    # Build tangent frame at badge center
    t_x = Vector((1.0, 0.0, 0.0))
    t_x = (t_x - n_c * t_x.dot(n_c)).normalized()
    t_z = t_x.cross(n_c).normalized()
    if t_z.z < 0.0:
        t_z = -t_z

    badge = make_empty("Orbit_Badge", loc=(0.0, 0.0, 0.0), rot=(0.0, 0.0, 0.0), parent=parent)

    # Central terracotta core seated flush on exact chest normal
    core_piv = make_empty("Badge_Core_Piv", loc=p_c, parent=badge)
    core_piv.rotation_euler = (-n_c).to_track_quat("-Z", "Y").to_euler()
    core_prof = [(0.0132, -0.0030), (0.0132, 0.0014), (0.0120, 0.0028), (0.0092, 0.0034), (0.001, 0.0036)]
    lathe("Badge_Core", core_prof, mat_red, core_piv, segs=48, cap_top=True)

    # True circular orbit ring matching the official Jarvis icon identically!
    rx_b, rz_b = 0.0285, 0.0285
    tilt = math.radians(28.0)
    half_w = 0.0016
    depth_f = 0.0020

    def local_to_world_surface(lx_u: float, lz_u: float) -> tuple[Vector, Vector]:
        px = lx_u * math.cos(tilt) - lz_u * math.sin(tilt)
        pz = lx_u * math.sin(tilt) + lz_u * math.cos(tilt)
        guess = p_c + t_x * px + t_z * pz
        return chest_surface_point_and_normal(guess.x, guess.z)

    for idx_a, (a0_deg, a1_deg) in enumerate(((26.0, 156.0), (206.0, 336.0))):
        m = bpy.data.meshes.new(f"Badge_Arc_{idx_a}")
        bm = bmesh.new()
        n_u = 44
        prof = [
            (-half_w, -0.0025),
            (-half_w, depth_f * 0.65),
            (-half_w * 0.65, depth_f),
            (half_w * 0.65, depth_f),
            (half_w, depth_f * 0.65),
            (half_w, -0.0025),
        ]
        n_v = len(prof)
        pts_n = []
        for i in range(n_u + 1):
            a = math.radians(a0_deg + (a1_deg - a0_deg) * (i / n_u))
            pts_n.append(local_to_world_surface(rx_b * math.cos(a), rz_b * math.sin(a)))
        rings = []
        for i in range(n_u + 1):
            ctr, n_out = pts_n[i]
            if i == 0:
                tang = (pts_n[1][0] - ctr).normalized()
            elif i == n_u:
                tang = (ctr - pts_n[n_u - 1][0]).normalized()
            else:
                tang = (pts_n[i + 1][0] - pts_n[i - 1][0]).normalized()
            b_vec = tang.cross(n_out).normalized()
            rings.append([bm.verts.new(ctr + b_vec * bw + n_out * bd) for bw, bd in prof])
        for i in range(n_u):
            for k in range(n_v):
                nk = (k + 1) % n_v
                bm.faces.new((rings[i][k], rings[i][nk], rings[i + 1][nk], rings[i + 1][k]))
        bm.faces.new(rings[0][::-1])
        bm.faces.new(rings[-1])
        bmesh.ops.recalc_face_normals(bm, faces=bm.faces)
        bm.to_mesh(m)
        bm.free()
        arc_o = bpy.data.objects.new(f"Badge_Arc_{idx_a}", m)
        bpy.context.collection.objects.link(arc_o)
        arc_o.data.materials.append(mat_slate)
        arc_o.parent = badge
        set_smooth(arc_o)

    # Two equal symmetric satin terracotta satellites projected EXACTLY onto the chest surface in the ring gaps!
    for idx_d, deg in enumerate((1.0, 181.0)):
        a = math.radians(deg)
        ctr, n_out = local_to_world_surface(rx_b * math.cos(a), rz_b * math.sin(a))
        dm = bpy.data.meshes.new(f"Badge_Dot_{idx_d}")
        db = bmesh.new()
        bmesh.ops.create_uvsphere(db, u_segments=24, v_segments=16, radius=0.0056)
        for v in db.verts:
            v.co.z *= 0.65
        bmesh.ops.recalc_face_normals(db, faces=db.faces)
        db.to_mesh(dm)
        db.free()
        dot = bpy.data.objects.new(f"Badge_Dot_{idx_d}", dm)
        dot.location = ctr + n_out * 0.0010
        dot.rotation_euler = (-n_out).to_track_quat("-Z", "Y").to_euler()
        bpy.context.collection.objects.link(dot)
        dot.data.materials.append(mat_red)
        dot.parent = badge
        set_smooth(dot)


def build_torso_only() -> bpy.types.Object:
    mat_cream = make_tactile_mat(
        "Mat_Cream", "#DFD2B8", roughness=0.46, specular_ior=0.45, coat_weight=0.05, coat_roughness=0.24,
        grain_scale=300.0, grain_bump=0.00035, bump_strength=0.12, ao_factor=0.52, ao_dist=0.016,
    )
    # Calibrated AO distance (0.007) on abdomen so the 2 hairline panel seams read crisply at 2x!
    mat_abdomen = make_tactile_mat(
        "Mat_Abdomen", "#DFD2B8", roughness=0.46, specular_ior=0.45, coat_weight=0.05, coat_roughness=0.24,
        grain_scale=300.0, grain_bump=0.00035, bump_strength=0.12, ao_factor=0.56, ao_dist=0.007,
    )
    # Satin slate collar (roughness 0.58 so key light doesn't wash out the rich blue!)
    mat_slate = make_tactile_mat(
        "Mat_Slate", "#324A64", roughness=0.58, metallic=0.04, specular_ior=0.42, coat_weight=0.02, coat_roughness=0.32,
        grain_scale=280.0, grain_bump=0.00022, bump_strength=0.08, ao_factor=0.48, ao_dist=0.014,
    )
    mat_red = make_tactile_mat(
        "Mat_Red", "#823830", roughness=0.44, specular_ior=0.40, coat_weight=0.06, coat_roughness=0.24,
        grain_scale=280.0, grain_bump=0.00018, bump_strength=0.06, ao_factor=0.38, ao_dist=0.008,
    )
    # Soft satin rubber-gasket socket material (roughness 0.52 -> clean soft highlight, not plastic hose!)
    mat_socket = make_tactile_mat(
        "Mat_Socket", "#2A2F38", roughness=0.52, metallic=0.10, specular_ior=0.45, coat_weight=0.04, coat_roughness=0.28,
        grain_scale=280.0, grain_bump=0.00020, bump_strength=0.07, ao_factor=0.50, ao_dist=0.010,
    )
    # Ultra-matte dark charcoal mechanical neck (roughness 0.66, metallic 0.04, coat 0.0 -> ZERO chrome reflections!)
    mat_neck = make_tactile_mat(
        "Mat_Neck", "#1C2026", roughness=0.66, metallic=0.04, specular_ior=0.32, coat_weight=0.0, coat_roughness=0.40,
        grain_scale=280.0, grain_bump=0.00020, bump_strength=0.08, ao_factor=0.48, ao_dist=0.010,
    )
    mat_badge_ring = make_tactile_mat(
        "Mat_BadgeRing", "#4A5462", roughness=0.36, metallic=0.22, specular_ior=0.50, coat_weight=0.12,
        grain_bump=0.0, ao_factor=0.35, ao_dist=0.008,
    )

    torso = make_empty("Torso")
    build_chest_plate(mat_cream, mat_socket, torso)
    build_collar_and_neck(mat_slate, mat_neck, torso)
    build_abdomen_and_waist(mat_cream, mat_abdomen, mat_neck, torso)
    build_shoulders_and_arms(mat_cream, mat_socket, torso)
    build_orbit_badge(mat_red, mat_badge_ring, torso)
    return torso


def crop_concept_torso(concept_path: Path) -> Image.Image:
    """Clean square crop of torso + neck + collar + waist from the dark concept, preserving 1:1 aspect."""
    im = Image.open(concept_path).convert("RGB")
    w, h = im.size
    x0, y0, x1, y1 = int(w * 0.335), int(h * 0.515), int(w * 0.845), int(h * 0.995)
    cropped = im.crop((x0, y0, x1, y1))
    cw, ch = cropped.size
    side = max(cw, ch)
    bg = im.getpixel((12, 12))
    canvas = Image.new("RGB", (side, side), bg)
    canvas.paste(cropped, ((side - cw) // 2, (side - ch) // 2))
    return canvas


def render_and_score(tag: str) -> tuple[Path, dict]:
    bpy.ops.wm.read_factory_settings(use_empty=True)
    torso = build_torso_only()
    torso.rotation_euler = Euler((0.0, 0.0, math.radians(-22.0)), "XYZ")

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
    scene.view_settings.exposure = -0.04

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
    bg_d.inputs["Strength"].default_value = 0.28
    bg_g = nt.nodes.new("ShaderNodeBackground")
    bg_g.inputs["Color"].default_value = srgb_to_linear("#9EA6B2")
    bg_g.inputs["Strength"].default_value = 1.2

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

    add_area("Key", (-1.15, -0.95, 1.15), (0, 0, 0.01), energy=126.0, size=1.15, color="#FFE8C8", glossy=True, diffuse=True)
    add_area("Fill", (1.10, -0.80, 0.20), (0, 0, 0.00), energy=20.0, size=1.80, color="#EDE4D6", glossy=False, diffuse=True)
    add_area("Rim", (0.76, 0.86, 0.62), (0, 0, 0.02), energy=150.0, size=0.42, color="#DCEBFF", glossy=True, diffuse=True)

    cam_d = bpy.data.cameras.new("Cam")
    cam_d.lens = 85.0
    cam = bpy.data.objects.new("Cam", cam_d)
    # Slight downward portrait pitch (~11 deg) matching Target Concept so beveled collar top band reads clearly
    cam.location = Vector((0.0, -1.04, 0.195))
    cam.rotation_euler = (Vector((0.0, 0.0, -0.012)) - cam.location).to_track_quat("-Z", "Y").to_euler()
    bpy.context.collection.objects.link(cam)
    scene.camera = cam

    raw_path = OUT_DIR / f"part2_torso_raw_{tag}.png"
    scene.render.filepath = str(raw_path)
    bpy.ops.render.render(write_still=True)

    crop = crop_concept_torso(CONCEPT_DARK)
    render_im = Image.open(raw_path).convert("RGB")
    out_4panel = OUT_DIR / f"part2_torso_4panel_{tag}.png"
    metrics = score_component.build_4panel(
        concept_im=crop,
        render_im=render_im,
        title=f"COMPONENT 2: TORSO ({tag})",
        out_path=out_4panel,
        auto_align=True,
    )
    return out_4panel, metrics


if __name__ == "__main__":
    p = argparse.ArgumentParser()
    p.add_argument("--tag", default="iter11")
    args = p.parse_args()
    out_path, metrics = render_and_score(args.tag)
    print(f"4-panel saved: {out_path}")
    print(json.dumps(metrics, indent=2))
