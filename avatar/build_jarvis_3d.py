"""Procedural Blender 5.0 (bpy) builder for the rigged 3D Jarvis avatar (.glb).

v6 Opus-Guided Precision Pass (H1-H9 + M1-M8 + Materials/Lighting):
- H1: ~4.1 heads tall, balanced ~1.06 leg-to-torso ratio (head x1.10, shorter legs, taller chest).
- H2: Full-size sculpted hands (~28% head width), cupped palm + thenar bulge, chunky near-touching
      3-segment fingers with recessed gunmetal knuckle rings, subtle 5-deg wave splay.
- H3/H4: Tapered barrel chest physically overhanging inset narrower abdomen along a deep curved
      arch seam + subtle vertical abdomen center groove + briefs-shaped narrower pelvis.
- H5/H6/H7: Wide curved recessed visor (~68% head width) with cream bevel lip, saturated glowing
      amber eyes with Fog Glow bloom, thick low slate-blue headband flowing into 3-layer earcups.
- H8/H9: Domed slate kneepads with visible side hinge barrels; elongated boots with toe-cap seam
      groove, beveled slate soles, and domed outer ankle rivets.
- M3-M8: Exposed ribbed dark neck + thick collar torus, x1.3 chunkier arms, big ball shoulders
      with recessed crescent sockets, broken-ring slate chest orbit badge, warm vinyl ceramic PBR.

Usage:
    avatar/.venv-3d/bin/python avatar/build_jarvis_3d.py --render-dir <path> --tag v6
"""

import argparse
import math
from pathlib import Path

import bpy
import bmesh
from mathutils import Euler, Vector


def srgb_to_linear(hex_color: str) -> tuple[float, float, float, float]:
    h = hex_color.lstrip("#")
    r, g, b = (int(h[i : i + 2], 16) / 255.0 for i in (0, 2, 4))

    def to_lin(c: float) -> float:
        return c / 12.92 if c <= 0.04045 else ((c + 0.055) / 1.055) ** 2.4

    return (to_lin(r), to_lin(g), to_lin(b), 1.0)


def clear_scene() -> None:
    bpy.ops.wm.read_factory_settings(use_empty=True)


def make_pbr_material(
    name: str,
    hex_color: str,
    roughness: float = 0.38,
    metallic: float = 0.0,
    coat_weight: float = 0.0,
    coat_roughness: float = 0.15,
    subsurface_weight: float = 0.0,
    emission_hex: str | None = None,
    emission_strength: float = 0.0,
) -> bpy.types.Material:
    mat = bpy.data.materials.new(name=name)
    mat.use_nodes = True
    nt = mat.node_tree
    bsdf = nt.nodes.get("Principled BSDF")
    bsdf.inputs["Base Color"].default_value = srgb_to_linear(hex_color)
    bsdf.inputs["Roughness"].default_value = roughness
    bsdf.inputs["Metallic"].default_value = metallic
    if "Coat Weight" in bsdf.inputs:
        bsdf.inputs["Coat Weight"].default_value = coat_weight
        bsdf.inputs["Coat Roughness"].default_value = coat_roughness
    if subsurface_weight > 0 and "Subsurface Weight" in bsdf.inputs:
        bsdf.inputs["Subsurface Weight"].default_value = subsurface_weight
        if "Subsurface Scale" in bsdf.inputs:
            bsdf.inputs["Subsurface Scale"].default_value = 0.012
    if emission_hex and emission_strength > 0:
        bsdf.inputs["Emission Color"].default_value = srgb_to_linear(emission_hex)
        bsdf.inputs["Emission Strength"].default_value = emission_strength
    return mat


def set_smooth(obj: bpy.types.Object) -> None:
    if obj.type != "MESH":
        return
    for poly in obj.data.polygons:
        poly.use_smooth = True


def make_empty(name: str, location=(0, 0, 0), rotation=(0, 0, 0), parent=None) -> bpy.types.Object:
    emp = bpy.data.objects.new(name, None)
    emp.empty_display_size = 0.03
    emp.location = Vector(location)
    emp.rotation_euler = Euler(rotation, "XYZ")
    bpy.context.collection.objects.link(emp)
    if parent is not None:
        emp.parent = parent
    return emp


def create_lathe_mesh(
    name: str,
    profile_rz: list[tuple[float, float]],
    segments: int = 48,
    scale_xy: tuple[float, float] = (1.0, 1.0),
    mat: bpy.types.Material | None = None,
    parent: bpy.types.Object | None = None,
    location=(0, 0, 0),
    rotation=(0, 0, 0),
    cap_bottom: bool = True,
    cap_top: bool = True,
    z_arch_front: float = 0.0,
    z_arch_indices: set[int] | None = None,
    front_center_groove: tuple[float, float, float] | None = None,
) -> bpy.types.Object:
    """Create a smooth revolved solid with optional upward front arch and vertical center seam."""
    mesh = bpy.data.meshes.new(name)
    bm = bmesh.new()

    rings = []
    sx, sy = scale_xy
    for idx, (r, z) in enumerate(profile_rz):
        ring = []
        apply_arch = z_arch_front != 0.0 and (z_arch_indices is None or idx in z_arch_indices)
        for i in range(segments):
            ang = 2.0 * math.pi * i / segments
            ca, sa = math.cos(ang), math.sin(ang)
            x = r * ca * sx
            y = r * sa * sy
            front_w = max(0.0, -sa) ** 1.25
            z_cur = z + (z_arch_front * front_w if apply_arch else 0.0)
            ring.append(bm.verts.new((x, y, z_cur)))
        rings.append(ring)

    # Optional twin vertical side panel grooves on front abdomen (-Y) matching Target Concept
    if front_center_groove is not None:
        z_lo, z_hi, depth = front_center_groove
        for ring in rings:
            for v in ring:
                if v.co.y < -0.02 and z_lo <= v.co.z <= z_hi:
                    for x_seam in (-0.052, 0.052):
                        dx = abs(v.co.x - x_seam)
                        if dx < 0.0045:
                            g = math.cos((dx / 0.0045) * math.pi * 0.5) ** 2
                            v.co.y += depth * g
                            v.co.x *= 1.0 - 0.008 * g

    for j in range(len(rings) - 1):
        r0, r1 = rings[j], rings[j + 1]
        for i in range(segments):
            ni = (i + 1) % segments
            bm.faces.new((r0[i], r0[ni], r1[ni], r1[i]))

    if cap_bottom and profile_rz[0][0] > 1e-5:
        c_bot = bm.verts.new((0.0, 0.0, profile_rz[0][1]))
        r0 = rings[0]
        for i in range(segments):
            ni = (i + 1) % segments
            bm.faces.new((r0[ni], r0[i], c_bot))

    if cap_top and profile_rz[-1][0] > 1e-5:
        c_top = bm.verts.new((0.0, 0.0, profile_rz[-1][1]))
        rt = rings[-1]
        for i in range(segments):
            ni = (i + 1) % segments
            bm.faces.new((rt[i], rt[ni], c_top))

    bmesh.ops.recalc_face_normals(bm, faces=bm.faces)
    bm.to_mesh(mesh)
    bm.free()

    obj = bpy.data.objects.new(name, mesh)
    obj.location = Vector(location)
    obj.rotation_euler = Euler(rotation, "XYZ")
    bpy.context.collection.objects.link(obj)
    if mat is not None:
        obj.data.materials.append(mat)
    if parent is not None:
        obj.parent = parent
    set_smooth(obj)
    return obj


def create_uv_sphere(
    name: str,
    radius: float,
    scale=(1.0, 1.0, 1.0),
    location=(0, 0, 0),
    rotation=(0, 0, 0),
    segments: int = 36,
    ring_count: int = 24,
    mat: bpy.types.Material | None = None,
    parent: bpy.types.Object | None = None,
) -> bpy.types.Object:
    mesh = bpy.data.meshes.new(name)
    bm = bmesh.new()
    bmesh.ops.create_uvsphere(bm, u_segments=segments, v_segments=ring_count, radius=radius)
    for v in bm.verts:
        v.co.x *= scale[0]
        v.co.y *= scale[1]
        v.co.z *= scale[2]
    bmesh.ops.recalc_face_normals(bm, faces=bm.faces)
    bm.to_mesh(mesh)
    bm.free()

    obj = bpy.data.objects.new(name, mesh)
    obj.location = Vector(location)
    obj.rotation_euler = Euler(rotation, "XYZ")
    bpy.context.collection.objects.link(obj)
    if mat is not None:
        obj.data.materials.append(mat)
    if parent is not None:
        obj.parent = parent
    set_smooth(obj)
    return obj


def create_chamfer_cylinder(
    name: str,
    r_top: float,
    r_bot: float,
    length: float,
    chamfer: float = 0.0035,
    segments: int = 32,
    mat: bpy.types.Material | None = None,
    parent: bpy.types.Object | None = None,
    location=(0, 0, 0),
    rotation=(0, 0, 0),
    scale_xy=(1.0, 1.0),
    mid_swell: float = 1.0,
) -> bpy.types.Object:
    ch = min(chamfer, length * 0.22, r_top * 0.35, r_bot * 0.35)
    r_mid = (r_top * 0.65 + r_bot * 0.35) * mid_swell
    profile = [
        (max(0.001, r_bot - ch), -length),
        (r_bot - ch * 0.25, -length + ch * 0.28),
        (r_bot, -length + ch),
        ((r_bot + r_mid) * 0.5, -length * 0.62),
        (r_mid, -length * 0.30),
        (r_top, -ch),
        (r_top - ch * 0.25, -ch * 0.28),
        (max(0.001, r_top - ch), 0.0),
    ]
    return create_lathe_mesh(
        name=name,
        profile_rz=profile,
        segments=segments,
        scale_xy=scale_xy,
        mat=mat,
        parent=parent,
        location=location,
        rotation=rotation,
    )


def create_torus_mesh(
    name: str,
    major_r: float,
    minor_r: float,
    major_seg: int = 44,
    minor_seg: int = 18,
    scale=(1.0, 1.0, 1.0),
    location=(0, 0, 0),
    rotation=(0, 0, 0),
    mat: bpy.types.Material | None = None,
    parent: bpy.types.Object | None = None,
) -> bpy.types.Object:
    mesh = bpy.data.meshes.new(name)
    bm = bmesh.new()
    rings = []
    for i in range(major_seg):
        theta = 2.0 * math.pi * i / major_seg
        ct, st = math.cos(theta), math.sin(theta)
        ring = []
        for j in range(minor_seg):
            phi = 2.0 * math.pi * j / minor_seg
            r = major_r + minor_r * math.cos(phi)
            x = r * ct * scale[0]
            y = r * st * scale[1]
            z = minor_r * math.sin(phi) * scale[2]
            ring.append(bm.verts.new((x, y, z)))
        rings.append(ring)

    for i in range(major_seg):
        ni = (i + 1) % major_seg
        for j in range(minor_seg):
            nj = (j + 1) % minor_seg
            bm.faces.new((rings[i][j], rings[ni][j], rings[ni][nj], rings[i][nj]))

    bmesh.ops.recalc_face_normals(bm, faces=bm.faces)
    bm.to_mesh(mesh)
    bm.free()

    obj = bpy.data.objects.new(name, mesh)
    obj.location = Vector(location)
    obj.rotation_euler = Euler(rotation, "XYZ")
    bpy.context.collection.objects.link(obj)
    if mat is not None:
        obj.data.materials.append(mat)
    if parent is not None:
        obj.parent = parent
    set_smooth(obj)
    return obj


def create_sculpted_helmet(
    name: str,
    mat: bpy.types.Material,
    parent: bpy.types.Object,
) -> bpy.types.Object:
    """Part 1 precision helmet: tall astronaut crown, gently tapered jawline, arched recessed visor bowl."""
    mesh = bpy.data.meshes.new(name)
    bm = bmesh.new()
    bmesh.ops.create_uvsphere(bm, u_segments=88, v_segments=60, radius=1.0)

    # Taller crown + graceful tapered lower jaw matching Target Concept
    rx, ry, rz = 0.140, 0.132, 0.146
    vhw, vhh, vr = 0.094, 0.053, 0.042
    vz_center = -0.025

    for v in bm.verts:
        x, y, z = v.co.x, v.co.y, v.co.z
        jaw_taper = 1.0 - 0.11 * max(0.0, -z) ** 1.35
        crown_lift = 1.0 + 0.05 * max(0.0, z) ** 1.4
        sx = x * rx * jaw_taper
        sy = y * ry * (0.97 + 0.03 * jaw_taper)
        sz = z * rz * crown_lift

        # Smooth, gentle visor recess (dedicated parametric Visor_Rim handles the crisp rolled lip cleanly)
        if sy < -0.015:
            nx_v = sx / vhw
            arch_offset = 0.008 * (1.0 - min(1.4, nx_v * nx_v))
            z_rel = (sz - vz_center) - arch_offset
            dx = abs(sx) - (vhw - vr)
            dz = abs(z_rel) - (vhh - vr)
            sdf = math.hypot(max(0.0, dx), max(0.0, dz)) + min(0.0, max(dx, dz)) - vr
            if sdf < 0.004:
                t_in = max(0.0, min(1.0, (0.004 - sdf) / 0.016))
                smooth_t = t_in * t_in * (3.0 - 2.0 * t_in)
                sy += 0.014 * smooth_t

        # Crisp temple/crown panel seam behind headband
        if sz > 0.040 and abs(sx) > 0.065:
            seam_y = -0.008 + 0.055 * max(0.0, (sz - 0.040) / 0.10)
            dist_seam = abs(sy - seam_y)
            if dist_seam < 0.0032:
                g = math.cos((dist_seam / 0.0032) * math.pi * 0.5) ** 2
                sx *= 1.0 - 0.012 * g
                sy *= 1.0 - 0.012 * g

        v.co = Vector((sx, sy, sz))

    bmesh.ops.recalc_face_normals(bm, faces=bm.faces)
    bm.to_mesh(mesh)
    bm.free()

    obj = bpy.data.objects.new(name, mesh)
    bpy.context.collection.objects.link(obj)
    obj.data.materials.append(mat)
    obj.parent = parent
    set_smooth(obj)
    return obj


def create_curved_visor_glass(
    name: str,
    width: float,
    height: float,
    corner_r: float,
    curve_rx: float,
    curve_rz: float,
    y_depth: float,
    mat: bpy.types.Material,
    parent: bpy.types.Object,
    z_center: float = -0.022,
) -> bpy.types.Object:
    """Arched curved obsidian glass visor bowl nestled cleanly inside the sculpted cream rim."""
    mesh = bpy.data.meshes.new(name)
    bm = bmesh.new()

    nx, nz = 40, 24
    hw, hh = width * 0.5, height * 0.5

    def clamp_rrect(u: float, v: float) -> tuple[float, float]:
        x = u * hw
        z = v * hh
        ix = max(0.0, abs(x) - (hw - corner_r))
        iz = max(0.0, abs(z) - (hh - corner_r))
        d = math.hypot(ix, iz)
        if d > corner_r and d > 1e-6:
            s = corner_r / d
            x = math.copysign((hw - corner_r) + ix * s, x)
            z = math.copysign((hh - corner_r) + iz * s, z)
        return x, z

    def project_y(x: float, z: float, offset: float = 0.0) -> float:
        val = max(0.05, 1.0 - (x / curve_rx) ** 2 - (z / curve_rz) ** 2)
        return -(y_depth * math.sqrt(val)) - offset

    fg, bg = [], []
    for j in range(nz + 1):
        v = -1.0 + 2.0 * j / nz
        fr, br = [], []
        for i in range(nx + 1):
            u = -1.0 + 2.0 * i / nx
            x, z = clamp_rrect(u, v)
            nx_v = x / hw
            arch = 0.008 * (1.0 - min(1.4, nx_v * nx_v))
            z_curved = z + z_center + arch
            fr.append(bm.verts.new((x, project_y(x, z_curved, 0.002), z_curved)))
            br.append(bm.verts.new((x, project_y(x, z_curved, -0.009), z_curved)))
        fg.append(fr)
        bg.append(br)

    for j in range(nz):
        for i in range(nx):
            bm.faces.new((fg[j][i], fg[j][i + 1], fg[j + 1][i + 1], fg[j + 1][i]))
            bm.faces.new((bg[j][i + 1], bg[j][i], bg[j + 1][i], bg[j + 1][i + 1]))

    for i in range(nx):
        bm.faces.new((fg[0][i + 1], fg[0][i], bg[0][i], bg[0][i + 1]))
        bm.faces.new((fg[nz][i], fg[nz][i + 1], bg[nz][i + 1], bg[nz][i]))
    for j in range(nz):
        bm.faces.new((fg[j][0], fg[j + 1][0], bg[j + 1][0], bg[j][0]))
        bm.faces.new((fg[j + 1][nx], fg[j][nx], bg[j][nx], bg[j + 1][nx]))

    bmesh.ops.recalc_face_normals(bm, faces=bm.faces)
    bm.to_mesh(mesh)
    bm.free()

    obj = bpy.data.objects.new(name, mesh)
    bpy.context.collection.objects.link(obj)
    obj.data.materials.append(mat)
    obj.parent = parent
    set_smooth(obj)
    return obj


def create_crisp_headband(
    name: str,
    rx: float,
    ry: float,
    rz: float,
    z_bot: float,
    z_top: float,
    thick: float,
    mat: bpy.types.Material,
    parent: bpy.types.Object,
) -> bpy.types.Object:
    """Broad brow headband arching high across forehead and sweeping smoothly DOWN into the earcups."""
    mesh = bpy.data.meshes.new(name)
    bm = bmesh.new()

    nu = 60
    v_profile = [
        (0.00, 0.00),
        (0.07, 0.72),
        (0.16, 1.00),
        (0.50, 1.00),
        (0.84, 1.00),
        (0.93, 0.72),
        (1.00, 0.00),
    ]
    nv = len(v_profile) - 1
    outer_grid, inner_grid = [], []

    for t, t_thick in v_profile:
        cur_thick = thick * t_thick
        outer_row, inner_row = [], []
        for i in range(nu + 1):
            s = -1.0 + 2.0 * i / nu
            ang = s * math.radians(96.0)
            # Sweeping arch: broad and prominent across forehead, tapering slightly & sweeping down to earcups
            side_drop = -0.056 * (abs(s) ** 1.75)
            band_h_scale = 1.0 - 0.34 * (abs(s) ** 1.6)
            z_center = (z_bot + z_top) * 0.5 + side_drop
            half_h = (z_top - z_bot) * 0.5 * band_h_scale
            z = z_center + (2.0 * t - 1.0) * half_h

            # Follow the helmet's sculpted crown/jaw profile cleanly
            zn = max(-0.92, min(0.92, z / rz))
            rad_factor = math.sqrt(max(0.05, 1.0 - zn * zn))
            jaw_taper = 1.0 - 0.11 * max(0.0, -zn) ** 1.35
            x_base = rx * jaw_taper * rad_factor * math.sin(ang)
            y_base = -ry * rad_factor * math.cos(ang)

            nx_dir = math.sin(ang)
            ny_dir = -math.cos(ang)
            outer_row.append(bm.verts.new((x_base + nx_dir * cur_thick, y_base + ny_dir * cur_thick, z)))
            inner_row.append(bm.verts.new((x_base - nx_dir * 0.005, y_base - ny_dir * 0.005, z)))
        outer_grid.append(outer_row)
        inner_grid.append(inner_row)

    for j in range(nv):
        for i in range(nu):
            bm.faces.new((outer_grid[j][i], outer_grid[j][i + 1], outer_grid[j + 1][i + 1], outer_grid[j + 1][i]))
            bm.faces.new((inner_grid[j][i + 1], inner_grid[j][i], inner_grid[j + 1][i], inner_grid[j + 1][i + 1]))

    for i in range(nu):
        bm.faces.new((outer_grid[0][i + 1], outer_grid[0][i], inner_grid[0][i], inner_grid[0][i + 1]))
        bm.faces.new((outer_grid[nv][i], outer_grid[nv][i + 1], inner_grid[nv][i + 1], inner_grid[nv][i]))
    for j in range(nv):
        bm.faces.new((outer_grid[j][0], outer_grid[j + 1][0], inner_grid[j + 1][0], inner_grid[j][0]))
        bm.faces.new((outer_grid[j + 1][nu], outer_grid[j][nu], inner_grid[j][nu], inner_grid[j + 1][nu]))

    bmesh.ops.recalc_face_normals(bm, faces=bm.faces)
    bm.to_mesh(mesh)
    bm.free()

    obj = bpy.data.objects.new(name, mesh)
    bpy.context.collection.objects.link(obj)
    obj.data.materials.append(mat)
    obj.parent = parent
    set_smooth(obj)
    return obj


def create_visor_rim_ring(
    name: str,
    width: float,
    height: float,
    corner_r: float,
    tube_r: float,
    curve_rx: float,
    curve_rz: float,
    y_depth: float,
    mat: bpy.types.Material,
    parent: bpy.types.Object,
    z_center: float = -0.025,
) -> bpy.types.Object:
    """Parametric smooth rolled cream bezel ring framing the visor with zero UV-sphere ripples."""
    mesh = bpy.data.meshes.new(name)
    bm = bmesh.new()

    hw, hh = width * 0.5, height * 0.5
    n_loop, n_tube = 72, 16

    def rrect_point(theta: float) -> tuple[float, float]:
        # Smooth superellipse contour matching rounded-rect visor cleanly
        ca, sa = math.cos(theta), math.sin(theta)
        p = 0.62
        x = math.copysign(abs(ca) ** p, ca) * hw
        z = math.copysign(abs(sa) ** p, sa) * hh
        return x, z

    pts = []
    for i in range(n_loop):
        th = 2.0 * math.pi * i / n_loop
        x, z = rrect_point(th)
        arch = 0.008 * (1.0 - min(1.4, (x / hw) ** 2))
        zc = z + z_center + arch
        val = max(0.05, 1.0 - (x / curve_rx) ** 2 - (zc / curve_rz) ** 2)
        y = -(y_depth * math.sqrt(val))
        pts.append(Vector((x, y, zc)))

    rings = []
    for i in range(n_loop):
        p_prev = pts[(i - 1) % n_loop]
        p_cur = pts[i]
        p_next = pts[(i + 1) % n_loop]
        tangent = (p_next - p_prev).normalized()
        outward = Vector((p_cur.x, p_cur.y * 0.5, p_cur.z - z_center)).normalized()
        binorm = tangent.cross(outward).normalized()
        normal = binorm.cross(tangent).normalized()
        ring = []
        for j in range(n_tube):
            phi = 2.0 * math.pi * j / n_tube
            offset = (normal * math.cos(phi) + binorm * math.sin(phi)) * tube_r
            ring.append(bm.verts.new(p_cur + offset))
        rings.append(ring)

    for i in range(n_loop):
        ni = (i + 1) % n_loop
        for j in range(n_tube):
            nj = (j + 1) % n_tube
            bm.faces.new((rings[i][j], rings[ni][j], rings[ni][nj], rings[i][nj]))

    bmesh.ops.recalc_face_normals(bm, faces=bm.faces)
    bm.to_mesh(mesh)
    bm.free()

    obj = bpy.data.objects.new(name, mesh)
    bpy.context.collection.objects.link(obj)
    obj.data.materials.append(mat)
    obj.parent = parent
    set_smooth(obj)
    return obj


def create_happy_eye_arc(
    name: str,
    radius: float,
    thickness: float,
    depth: float,
    mat: bpy.types.Material,
    parent: bpy.types.Object,
    location=(0, 0, 0),
) -> bpy.types.Object:
    """Plump rounded half-moon happy eye (matching Target Concept's warm glowing smile eyes)."""
    mesh = bpy.data.meshes.new(name)
    bm = bmesh.new()
    segs = 36
    front_out, front_in, back_out, back_in = [], [], [], []
    x_scale = 0.96
    for i in range(segs + 1):
        t = i / segs
        ang = math.radians(12.0 + 156.0 * t)
        ca, sa = math.cos(ang), math.sin(ang)
        r_out = radius + thickness * 0.42
        # Soft rounded tips via sin^0.4 envelope so ends are smooth round pills, not sharp hooks
        tip_round = math.sin(t * math.pi) ** 0.45
        inner_r = radius * 0.48 * tip_round
        x_pt = r_out * ca * x_scale
        z_out = r_out * sa - radius * 0.35
        z_in = (r_out * math.sin(math.radians(12.0)) - radius * 0.35) + inner_r
        z_in = min(z_in, z_out - 0.0025 * (0.2 + 0.8 * tip_round))
        front_out.append(bm.verts.new((x_pt, -depth, z_out)))
        front_in.append(bm.verts.new((x_pt * (0.94 + 0.06 * (1.0 - tip_round)), -depth, z_in)))
        back_out.append(bm.verts.new((x_pt, 0.0, z_out)))
        back_in.append(bm.verts.new((x_pt * (0.94 + 0.06 * (1.0 - tip_round)), 0.0, z_in)))

    for i in range(segs):
        bm.faces.new((front_in[i], front_out[i], front_out[i + 1], front_in[i + 1]))
        bm.faces.new((back_out[i], back_in[i], back_in[i + 1], back_out[i + 1]))
        bm.faces.new((front_out[i], back_out[i], back_out[i + 1], front_out[i + 1]))
        bm.faces.new((back_in[i], front_in[i], front_in[i + 1], back_in[i + 1]))

    bm.faces.new((front_in[0], back_in[0], back_out[0], front_out[0]))
    bm.faces.new((front_out[segs], back_out[segs], back_in[segs], front_in[segs]))

    bmesh.ops.recalc_face_normals(bm, faces=bm.faces)
    bm.to_mesh(mesh)
    bm.free()

    obj = bpy.data.objects.new(name, mesh)
    obj.location = Vector(location)
    bpy.context.collection.objects.link(obj)
    obj.data.materials.append(mat)
    obj.parent = parent
    set_smooth(obj)
    return obj


def create_sculpted_palm(
    name: str,
    mat: bpy.types.Material,
    parent: bpy.types.Object,
) -> bpy.types.Object:
    """H2: Full-size cupped robotic palm (~0.074m wide = ~26-28% of head width)."""
    mesh = bpy.data.meshes.new(name)
    bm = bmesh.new()

    z_levels = [
        (0.000, 0.024, 0.014),
        (-0.008, 0.032, 0.0165),
        (-0.026, 0.038, 0.0175),
        (-0.048, 0.040, 0.0160),
        (-0.058, 0.036, 0.0130),
        (-0.063, 0.028, 0.0080),
    ]
    segs = 32
    rings = []
    for z, hx, hy in z_levels:
        ring = []
        for i in range(segs):
            ang = 2.0 * math.pi * i / segs
            ca, sa = math.cos(ang), math.sin(ang)
            x = math.copysign(abs(ca) ** 0.72, ca) * hx
            y = math.copysign(abs(sa) ** 0.72, sa) * hy
            # Subtle inward palm cupping on front face (-Y)
            if sa < 0.0 and -0.050 <= z <= -0.012:
                cup = (1.0 - min(1.0, (x / max(0.001, hx)) ** 2)) * (-sa)
                y += 0.0032 * cup
            ring.append(bm.verts.new((x, y, z)))
        rings.append(ring)

    for j in range(len(rings) - 1):
        r0, r1 = rings[j], rings[j + 1]
        for i in range(segs):
            ni = (i + 1) % segs
            bm.faces.new((r0[i], r0[ni], r1[ni], r1[i]))

    c_top = bm.verts.new((0, 0, z_levels[0][0]))
    c_bot = bm.verts.new((0, 0, z_levels[-1][0]))
    for i in range(segs):
        ni = (i + 1) % segs
        bm.faces.new((rings[0][ni], rings[0][i], c_top))
        bm.faces.new((rings[-1][i], rings[-1][ni], c_bot))

    bmesh.ops.recalc_face_normals(bm, faces=bm.faces)
    bm.to_mesh(mesh)
    bm.free()

    obj = bpy.data.objects.new(name, mesh)
    bpy.context.collection.objects.link(obj)
    obj.data.materials.append(mat)
    obj.parent = parent
    set_smooth(obj)
    return obj


def build_precision_hand(
    side: str,
    sign: float,
    wrist_pivot: bpy.types.Object,
    mat_cream: bpy.types.Material,
    mat_joint: bpy.types.Material,
) -> dict[str, bpy.types.Object]:
    """H2: Full-size sculpted hand with thenar bulge & chunky near-touching 3-segment fingers."""
    hand_pivot = make_empty(f"Hand_{side}", location=(0.0, 0.0, -0.018), parent=wrist_pivot)

    create_sculpted_palm(f"Palm_{side}", mat_cream, hand_pivot)

    # Prominent thenar bulge at thumb base (~45% palm width)
    create_uv_sphere(
        f"ThumbBase_{side}",
        radius=0.022,
        scale=(0.90, 0.78, 1.18),
        location=(-sign * 0.028, -0.005, -0.032),
        mat=mat_cream,
        parent=hand_pivot,
        segments=22,
        ring_count=16,
    )

    finger_pivots = {}
    # Part 3: Chunkier, organically rounded 3-segment fingers with plump dome fingertips matching Concept
    finger_specs = [
        ("Index", -sign * 0.0295, -0.058, 0.058, 0.0102, math.radians(-sign * 2.5)),
        ("Middle", -sign * 0.0098, -0.060, 0.064, 0.0105, math.radians(-sign * 0.5)),
        ("Ring", sign * 0.0098, -0.059, 0.059, 0.0101, math.radians(sign * 1.5)),
        ("Pinky", sign * 0.0285, -0.054, 0.049, 0.0092, math.radians(sign * 4.0)),
    ]

    for fname, fx, fz, flen, frad, spread_y in finger_specs:
        fp = make_empty(
            f"Finger_{fname}_{side}",
            location=(fx, 0.0, fz),
            rotation=(0.0, spread_y, 0.0),
            parent=hand_pivot,
        )
        create_chamfer_cylinder(f"{fname}_Knuckle0_{side}", r_top=frad * 0.88, r_bot=frad * 0.88, length=0.0055, chamfer=0.0012, segments=18, mat=mat_joint, parent=fp, location=(0, 0, 0.002))
        l1 = flen * 0.37
        create_chamfer_cylinder(f"{fname}_Phal1_{side}", r_top=frad, r_bot=frad * 0.96, length=l1, chamfer=0.0032, segments=20, mat=mat_cream, parent=fp, location=(0, 0, -0.0025))

        mid_p = make_empty(f"Finger_{fname}_Mid_{side}", location=(0, 0, -l1 - 0.0045), parent=fp)
        create_chamfer_cylinder(f"{fname}_Knuckle1_{side}", r_top=frad * 0.86, r_bot=frad * 0.86, length=0.0052, chamfer=0.0012, segments=18, mat=mat_joint, parent=mid_p, location=(0, 0, 0.0025))
        l2 = flen * 0.32
        create_chamfer_cylinder(f"{fname}_Phal2_{side}", r_top=frad * 0.95, r_bot=frad * 0.90, length=l2, chamfer=0.0030, segments=20, mat=mat_cream, parent=mid_p, location=(0, 0, -0.002))

        tip_p = make_empty(f"Finger_{fname}_Tip_{side}", location=(0, 0, -l2 - 0.0042), parent=mid_p)
        create_chamfer_cylinder(f"{fname}_Knuckle2_{side}", r_top=frad * 0.82, r_bot=frad * 0.82, length=0.0048, chamfer=0.0012, segments=18, mat=mat_joint, parent=tip_p, location=(0, 0, 0.0022))
        l3 = flen * 0.31
        create_chamfer_cylinder(f"{fname}_Phal3_{side}", r_top=frad * 0.90, r_bot=frad * 0.84, length=l3 * 0.65, chamfer=0.0028, segments=20, mat=mat_cream, parent=tip_p, location=(0, 0, -0.0018))
        # Plump hemispherical fingertip dome (no flat squared finger ends!)
        create_uv_sphere(f"{fname}_TipDome_{side}", radius=frad * 0.86, scale=(1.0, 0.92, 1.15), location=(0, 0, -l3 * 0.68), mat=mat_cream, parent=tip_p, segments=18, ring_count=12)

        finger_pivots[fname] = (fp, mid_p, tip_p)

    # Chunky 2-segment thumb rooted on thenar bulge with plump rounded tip
    thumb_p = make_empty(
        f"Thumb_{side}",
        location=(-sign * 0.038, -0.005, -0.032),
        rotation=(math.radians(8), math.radians(-sign * 42), math.radians(sign * 10)),
        parent=hand_pivot,
    )
    create_chamfer_cylinder(f"Thumb_Knuckle0_{side}", r_top=0.0102, r_bot=0.0102, length=0.0055, chamfer=0.0012, segments=18, mat=mat_joint, parent=thumb_p, location=(0, 0, 0.002))
    create_chamfer_cylinder(f"Thumb_Phal1_{side}", r_top=0.0115, r_bot=0.0108, length=0.025, chamfer=0.0032, segments=20, mat=mat_cream, parent=thumb_p, location=(0, 0, -0.0025))
    thumb_mid = make_empty(f"Thumb_Mid_{side}", location=(0, 0, -0.030), parent=thumb_p)
    create_chamfer_cylinder(f"Thumb_Knuckle1_{side}", r_top=0.0098, r_bot=0.0098, length=0.0052, chamfer=0.0012, segments=18, mat=mat_joint, parent=thumb_mid, location=(0, 0, 0.0025))
    create_chamfer_cylinder(f"Thumb_Phal2_{side}", r_top=0.0106, r_bot=0.0096, length=0.016, chamfer=0.0032, segments=20, mat=mat_cream, parent=thumb_mid, location=(0, 0, -0.002))
    create_uv_sphere(f"Thumb_TipDome_{side}", radius=0.0098, scale=(1.0, 0.92, 1.18), location=(0, 0, -0.018), mat=mat_cream, parent=thumb_mid, segments=18, ring_count=12)
    finger_pivots["Thumb"] = (thumb_p, thumb_mid, None)

    return {"hand": hand_pivot, "fingers": finger_pivots}


def create_broken_orbit_badge(
    parent: bpy.types.Object,
    mat_slate_dark: bpy.types.Material,
    mat_red: bpy.types.Material,
) -> None:
    """Part 2: Circular broken-ring chest orbit badge sitting flat & flush on upper-left chest."""
    badge = make_empty(
        "ChestBadge",
        location=(0.066, -0.104, 0.172),
        rotation=(math.radians(88.0), math.radians(0.0), math.radians(-6.0)),
        parent=parent,
    )
    for arc_idx, (a_start, a_end) in enumerate(((42.0, 198.0), (222.0, 378.0))):
        mesh = bpy.data.meshes.new(f"Badge_Arc_{arc_idx}")
        bm = bmesh.new()
        steps, minor_seg = 24, 12
        major_r, minor_r = 0.022, 0.0019
        rings = []
        for i in range(steps + 1):
            theta = math.radians(a_start + (a_end - a_start) * i / steps)
            ct, st = math.cos(theta), math.sin(theta)
            ring = []
            for j in range(minor_seg):
                phi = 2.0 * math.pi * j / minor_seg
                r = major_r + minor_r * math.cos(phi)
                ring.append(bm.verts.new((r * ct, r * st, minor_r * math.sin(phi) + 0.0018)))
            rings.append(ring)
        for i in range(steps):
            for j in range(minor_seg):
                nj = (j + 1) % minor_seg
                bm.faces.new((rings[i][j], rings[i + 1][j], rings[i + 1][nj], rings[i][nj]))
        bmesh.ops.recalc_face_normals(bm, faces=bm.faces)
        bm.to_mesh(mesh)
        bm.free()
        obj = bpy.data.objects.new(f"Badge_Arc_{arc_idx}", mesh)
        bpy.context.collection.objects.link(obj)
        obj.data.materials.append(mat_slate_dark)
        obj.parent = badge
        set_smooth(obj)

    create_uv_sphere("Badge_Core", radius=0.0095, scale=(1.0, 1.0, 0.42), location=(0, 0, 0.0022), mat=mat_red, parent=badge, segments=24, ring_count=16)
    create_uv_sphere("Badge_Sat1", radius=0.0040, location=(0.016, 0.015, 0.0028), mat=mat_red, parent=badge, segments=16, ring_count=12)
    create_uv_sphere("Badge_Sat2", radius=0.0038, location=(-0.016, -0.015, 0.0028), mat=mat_red, parent=badge, segments=16, ring_count=12)


def create_elongated_boot(
    side: str,
    ankle: bpy.types.Object,
    mat_cream: bpy.types.Material,
    mat_slate: bpy.types.Material,
) -> None:
    """H9: Elongated boot (1.6x width, toe extending forward 60%) with physical toe-cap seam groove & flat sole."""
    # Sculpted boot upper with toe-cap seam groove across the front at ~55% of length
    mesh = bpy.data.meshes.new(f"FootDome_{side}")
    bm = bmesh.new()
    bmesh.ops.create_uvsphere(bm, u_segments=44, v_segments=28, radius=1.0)
    for v in bm.verts:
        x, y, z = v.co.x, v.co.y, v.co.z
        # Flatten bottom so it meets the sole cleanly
        if z < 0.0:
            z *= 0.25
        sx = x * 0.056
        # Elongate forward (-Y) more than backward (+Y)
        sy = y * (0.106 if y < 0 else 0.068) - 0.024
        sz = z * 0.048 - 0.062
        # Crisp visible toe-cap seam groove across top of foot around y = -0.058
        if z > -0.05:
            dist_toe = abs(sy - (-0.060))
            if dist_toe < 0.0065:
                groove = math.cos((dist_toe / 0.0065) * math.pi * 0.5) ** 2
                sz -= 0.0052 * groove
                sy += 0.0015 * groove
        v.co = Vector((sx, sy, sz))
    bmesh.ops.recalc_face_normals(bm, faces=bm.faces)
    bm.to_mesh(mesh)
    bm.free()
    boot = bpy.data.objects.new(f"FootDome_{side}", mesh)
    bpy.context.collection.objects.link(boot)
    boot.data.materials.append(mat_cream)
    boot.parent = ankle
    set_smooth(boot)

    # Crisp flat-bottomed beveled slate-blue sole rim matching boot footprint
    sole_prof = [
        (0.053, -0.080),
        (0.058, -0.077),
        (0.059, -0.065),
        (0.055, -0.062),
    ]
    create_lathe_mesh(
        f"FootSole_{side}",
        sole_prof,
        segments=40,
        scale_xy=(1.0, 1.58),
        mat=mat_slate,
        parent=ankle,
        location=(0.0, -0.032, 0.0),
    )


def build_jarvis_rig() -> dict[str, bpy.types.Object]:
    # Materials tuned per Opus critique (warmer vinyl cream, gunmetal joints, deeper slate & brick red)
    mat_cream = make_pbr_material("Mat_CreamCeramic", "#E3D8C3", roughness=0.38, metallic=0.0, coat_weight=0.14, coat_roughness=0.20, subsurface_weight=0.04)
    mat_slate = make_pbr_material("Mat_SlateBlue", "#5B7499", roughness=0.34, metallic=0.06, coat_weight=0.16, coat_roughness=0.18)
    mat_slate_dark = make_pbr_material("Mat_SlateDark", "#4A5566", roughness=0.38, metallic=0.15)
    mat_red = make_pbr_material("Mat_BrickRed", "#B5483D", roughness=0.34, metallic=0.0, coat_weight=0.14, coat_roughness=0.20)
    mat_joint = make_pbr_material("Mat_GunmetalJoint", "#383D45", roughness=0.40, metallic=0.30)
    mat_visor_bg = make_pbr_material("Mat_VisorGlass", "#050608", roughness=0.05, metallic=0.02, coat_weight=1.0, coat_roughness=0.03)
    mat_eye_glow = make_pbr_material("Mat_EyeGlow", "#FF9A1F", roughness=0.15, emission_hex="#FF8C14", emission_strength=2.3)

    nodes: dict[str, bpy.types.Object] = {}

    # H1 Proportions: ~4.1 heads tall (Head ~0.27m, total height ~1.06m)
    root = make_empty("JarvisRoot", location=(0.0, 0.0, 0.0))
    pelvis = make_empty("Pelvis", location=(0.0, 0.0, 0.425), parent=root)
    torso = make_empty("Torso", location=(0.0, 0.0, 0.048), parent=pelvis)
    neck = make_empty("Neck", location=(0.0, 0.0, 0.236), parent=torso)
    head = make_empty("Head", location=(0.0, 0.0, 0.192), parent=neck)

    nodes.update({"root": root, "pelvis": pelvis, "torso": torso, "neck": neck, "head": head})

    # --- PELVIS (Part 2: Briefs shape + sculpted raised waist-belt band matching Target Concept) ---
    pelvis_profile = [
        (0.032, -0.056),
        (0.064, -0.040),
        (0.085, -0.010),
        (0.092, 0.018),
        (0.093, 0.028),
        (0.096, 0.032),
        (0.097, 0.044),
        (0.094, 0.049),
        (0.085, 0.050),
    ]
    create_lathe_mesh("Pelvis_Shell", pelvis_profile, segments=48, scale_xy=(1.02, 0.78), mat=mat_cream, parent=pelvis)

    # --- TORSO (Part 2: Athletic V-tapered barrel chest, deep dome arch overhang, slim paneled abdomen) ---
    create_lathe_mesh(
        "Torso_InnerCore",
        [(0.082, -0.002), (0.089, 0.055), (0.095, 0.115)],
        segments=36,
        scale_xy=(1.00, 0.76),
        mat=mat_joint,
        parent=torso,
    )

    abdomen_profile = [
        (0.086, 0.003),
        (0.093, 0.008),
        (0.094, 0.048),
        (0.099, 0.094),
        (0.094, 0.100),
    ]
    create_lathe_mesh(
        "Torso_Abdomen",
        abdomen_profile,
        segments=56,
        scale_xy=(1.02, 0.78),
        mat=mat_cream,
        parent=torso,
        z_arch_front=0.054,
        z_arch_indices={3, 4},
        front_center_groove=(0.012, 0.125, 0.0035),
    )

    chest_profile = [
        (0.100, 0.076),
        (0.112, 0.079),
        (0.115, 0.088),
        (0.123, 0.132),
        (0.134, 0.180),
        (0.126, 0.214),
        (0.098, 0.232),
        (0.062, 0.238),
    ]
    create_lathe_mesh(
        "Torso_Chest",
        chest_profile,
        segments=56,
        scale_xy=(1.03, 0.80),
        mat=mat_cream,
        parent=torso,
        z_arch_front=0.056,
        z_arch_indices={0, 1, 2},
    )

    # M8: Broken-ring chest orbit badge
    create_broken_orbit_badge(torso, mat_slate_dark, mat_red)

    # --- NECK & COLLAR (Part 2: Sculpted beveled slate collar flange + taller visible ribbed neck) ---
    collar_profile = [
        (0.050, -0.006),
        (0.076, -0.004),
        (0.078, 0.003),
        (0.074, 0.014),
        (0.064, 0.021),
        (0.050, 0.021),
        (0.048, 0.012),
    ]
    create_lathe_mesh("Neck_Collar", collar_profile, segments=48, scale_xy=(1.05, 0.94), mat=mat_slate, parent=neck)
    create_chamfer_cylinder(
        "Neck_Core",
        r_top=0.046,
        r_bot=0.049,
        length=0.084,
        chamfer=0.002,
        segments=36,
        mat=mat_joint,
        parent=neck,
        location=(0, 0, 0.084),
    )
    create_torus_mesh("Neck_Rib1", major_r=0.048, minor_r=0.0036, location=(0, 0, 0.032), mat=mat_joint, parent=neck)
    create_torus_mesh("Neck_Rib2", major_r=0.047, minor_r=0.0036, location=(0, 0, 0.052), mat=mat_joint, parent=neck)

    # --- HEAD (Part 1 precision: tall crown, broad sweeping headband, tall oval lower earcups, arched visor) ---
    create_sculpted_helmet("Head_Shell", mat_cream, head)

    create_crisp_headband(
        "Head_Band",
        rx=0.140,
        ry=0.132,
        rz=0.146,
        z_bot=0.054,
        z_top=0.106,
        thick=0.0082,
        mat=mat_slate,
        parent=head,
    )

    # Tall vertical-oval 3-layer earcups positioned lower along the visor/jaw level, sweeping from headband
    for side, sgn in (("L", -1.0), ("R", 1.0)):
        ear = make_empty(
            f"Ear_{side}",
            location=(sgn * 0.130, 0.004, -0.022),
            rotation=(math.radians(8.0), math.radians(sgn * 90.0), 0.0),
            parent=head,
        )
        ear_outer_prof = [
            (0.044, -0.014),
            (0.047, -0.008),
            (0.047, 0.012),
            (0.043, 0.017),
            (0.034, 0.017),
            (0.033, 0.009),
        ]
        create_lathe_mesh(f"Ear_Housing_{side}", ear_outer_prof, segments=36, scale_xy=(1.42, 0.92), mat=mat_slate, parent=ear)
        ear_bezel_prof = [
            (0.033, 0.007),
            (0.034, 0.017),
            (0.032, 0.020),
            (0.022, 0.020),
            (0.021, 0.015),
        ]
        create_lathe_mesh(f"Ear_Bezel_{side}", ear_bezel_prof, segments=36, scale_xy=(1.40, 0.90), mat=mat_cream, parent=ear)
        ear_core_prof = [
            (0.021, 0.011),
            (0.021, 0.019),
            (0.019, 0.022),
            (0.011, 0.021),
        ]
        create_lathe_mesh(f"Ear_Core_{side}", ear_core_prof, segments=32, scale_xy=(1.38, 0.88), mat=mat_red, parent=ear)

    # Smooth parametric rolled cream bezel ring + wide arched obsidian visor bowl
    create_visor_rim_ring(
        "Visor_Rim",
        width=0.194,
        height=0.110,
        corner_r=0.042,
        tube_r=0.0072,
        curve_rx=0.141,
        curve_rz=0.147,
        y_depth=0.129,
        mat=mat_cream,
        parent=head,
        z_center=-0.025,
    )
    create_curved_visor_glass(
        "Visor_Glass",
        width=0.184,
        height=0.102,
        corner_r=0.042,
        curve_rx=0.142,
        curve_rz=0.148,
        y_depth=0.119,
        mat=mat_visor_bg,
        parent=head,
        z_center=-0.025,
    )

    # Flush glowing amber OLED eyes (no thick 3D sidewalls)
    eyes_neutral = make_empty("Eyes_Neutral", location=(0, 0, 0), parent=head)
    eyes_happy = make_empty("Eyes_Happy", location=(0, 0, 0), parent=head)
    nodes["eyes_neutral"] = eyes_neutral
    nodes["eyes_happy"] = eyes_happy

    for side, sgn in (("L", -1.0), ("R", 1.0)):
        ex = sgn * 0.041
        ey = -0.1185
        ez = -0.021
        create_uv_sphere(
            f"Eye_Neutral_{side}",
            radius=1.0,
            scale=(0.0145, 0.0020, 0.0225),
            location=(ex, ey, ez),
            rotation=(0, 0, math.radians(-sgn * 13.0)),
            segments=24,
            ring_count=16,
            mat=mat_eye_glow,
            parent=eyes_neutral,
        )
        create_happy_eye_arc(
            f"Eye_Happy_{side}",
            radius=0.0195,
            thickness=0.0175,
            depth=0.0018,
            mat=mat_eye_glow,
            parent=eyes_happy,
            location=(ex, ey + 0.001, ez - 0.002),
        )

    eyes_happy.scale = Vector((0.0001, 0.0001, 0.0001))

    # --- ARMS (M4/M5: Big ball shoulders at collar height, deep dark socket crescents, x1.3 chunkier limbs) ---
    for side, sgn in (("L", -1.0), ("R", 1.0)):
        # Prominent dark gunmetal crescent socket on torso side
        create_uv_sphere(
            f"ShoulderSocket_{side}",
            radius=0.052,
            scale=(0.72, 0.92, 0.96),
            location=(sgn * 0.126, 0.0, 0.192),
            mat=mat_joint,
            parent=torso,
        )
        shoulder = make_empty(
            f"Shoulder_{side}",
            location=(sgn * 0.156, 0.0, 0.194),
            rotation=(0.0, math.radians(-sgn * 20.0), 0.0),
            parent=torso,
        )
        nodes[f"shoulder_{side}"] = shoulder

        create_uv_sphere(f"ShoulderJoint_{side}", radius=0.039, mat=mat_joint, parent=shoulder, segments=24, ring_count=16)
        # Big ball shoulder pauldron (~1.15x upper arm diameter)
        pauldron_prof = [
            (0.043, -0.022),
            (0.049, -0.017),
            (0.052, -0.002),
            (0.048, 0.020),
            (0.035, 0.039),
            (0.015, 0.048),
        ]
        create_lathe_mesh(f"Pauldron_{side}", pauldron_prof, segments=36, scale_xy=(1.02, 0.96), location=(sgn * 0.004, 0, 0), mat=mat_cream, parent=shoulder)
        create_torus_mesh(f"PauldronSeam_{side}", major_r=0.043, minor_r=0.0026, location=(0.0, 0.0, -0.022), mat=mat_joint, parent=shoulder)

        # Chunkier upper arm (x1.3 radius, tapering to elbow)
        create_chamfer_cylinder(
            f"UpperArm_{side}",
            r_top=0.044,
            r_bot=0.037,
            length=0.114,
            chamfer=0.0038,
            segments=32,
            mat=mat_cream,
            parent=shoulder,
            location=(0, 0, -0.025),
        )

        # Recessed gunmetal elbow joint cylinder + ball
        elbow = make_empty(
            f"Elbow_{side}",
            location=(0.0, 0.0, -0.145),
            rotation=(math.radians(8.0), math.radians(sgn * 6.0), 0.0),
            parent=shoulder,
        )
        nodes[f"elbow_{side}"] = elbow
        create_uv_sphere(f"ElbowBall_{side}", radius=0.032, mat=mat_joint, parent=elbow, segments=24, ring_count=16)
        create_chamfer_cylinder(
            f"ElbowHinge_{side}",
            r_top=0.021,
            r_bot=0.021,
            length=0.042,
            chamfer=0.0025,
            segments=24,
            mat=mat_joint,
            parent=elbow,
            location=(0.0, -0.021, 0.0),
            rotation=(math.radians(90.0), 0.0, 0.0),
        )

        # Forearm wider at elbow, tapering to wrist
        create_chamfer_cylinder(
            f"Forearm_{side}",
            r_top=0.039,
            r_bot=0.031,
            length=0.114,
            chamfer=0.0038,
            segments=32,
            mat=mat_cream,
            parent=elbow,
            location=(0, 0, -0.012),
        )

        # Recessed gunmetal wrist cylinder + full-size precision hand
        wrist = make_empty(
            f"Wrist_{side}",
            location=(0.0, 0.0, -0.132),
            rotation=(0.0, math.radians(sgn * 6.0), math.radians(sgn * 14.0)),
            parent=elbow,
        )
        nodes[f"wrist_{side}"] = wrist
        create_chamfer_cylinder(f"WristCollar_{side}", r_top=0.026, r_bot=0.025, length=0.020, chamfer=0.002, segments=24, mat=mat_joint, parent=wrist, location=(0, 0, 0.005))
        nodes[f"hand_rig_{side}"] = build_precision_hand(side, sgn, wrist, mat_cream, mat_joint)

    # --- LEGS & FEET (Part 4: Slim crescent hip sockets, rounded kneepads, flared shin cuffs, crisp toe-cap boots) ---
    for side, sgn in (("L", -1.0), ("R", 1.0)):
        # Slim recessed dark crescent hip socket tucked cleanly under pelvis rim
        create_uv_sphere(
            f"HipSocket_{side}",
            radius=0.039,
            scale=(0.88, 0.85, 0.92),
            location=(sgn * 0.058, 0.002, -0.022),
            mat=mat_joint,
            parent=pelvis,
        )
        hip = make_empty(
            f"Hip_{side}",
            location=(sgn * 0.066, 0.0, -0.030),
            rotation=(0.0, math.radians(-sgn * 2.5), 0.0),
            parent=pelvis,
        )
        nodes[f"hip_{side}"] = hip

        # Athletic subtly-curved thigh
        create_chamfer_cylinder(
            f"Thigh_{side}",
            r_top=0.049,
            r_bot=0.040,
            length=0.132,
            chamfer=0.0055,
            segments=36,
            mat=mat_cream,
            parent=hip,
            location=(0, 0, -0.006),
            mid_swell=1.04,
        )

        # Part 4: Rounder domed slate-blue kneecap (X x 0.85) + clean dark side hinge barrels
        knee = make_empty(f"Knee_{side}", location=(0.0, 0.0, -0.146), parent=hip)
        nodes[f"knee_{side}"] = knee
        create_uv_sphere(f"KneeJoint_{side}", radius=0.033, mat=mat_joint, parent=knee, segments=24, ring_count=16)
        create_chamfer_cylinder(
            f"KneeHinge_{side}",
            r_top=0.018,
            r_bot=0.018,
            length=0.078,
            chamfer=0.003,
            segments=24,
            mat=mat_joint,
            parent=knee,
            location=(0.039, 0.0, 0.0),
            rotation=(0.0, math.radians(90.0), 0.0),
        )
        create_uv_sphere(
            f"KneePad_{side}",
            radius=0.035,
            scale=(0.84, 0.68, 1.14),
            location=(0.0, -0.024, 0.0),
            mat=mat_slate,
            parent=knee,
            segments=28,
            ring_count=20,
        )

        # Flared bell-shaped shin tapering smoothly to a wider ankle cuff
        create_chamfer_cylinder(
            f"Shin_{side}",
            r_top=0.040,
            r_bot=0.056,
            length=0.164,
            chamfer=0.006,
            segments=36,
            mat=mat_cream,
            parent=knee,
            location=(0, 0, -0.018),
            scale_xy=(0.98, 1.02),
            mid_swell=1.02,
        )
        # Prominent domed slate-blue outer ankle rivet
        create_uv_sphere(
            f"AnkleRivet_{side}",
            radius=0.017,
            scale=(0.52, 1.0, 1.0),
            location=(sgn * 0.055, -0.006, -0.158),
            mat=mat_slate,
            parent=knee,
            segments=22,
            ring_count=16,
        )

        ankle = make_empty(f"Ankle_{side}", location=(0.0, 0.0, -0.188), parent=knee)
        nodes[f"ankle_{side}"] = ankle
        create_chamfer_cylinder(f"AnkleBall_{side}", r_top=0.036, r_bot=0.038, length=0.024, chamfer=0.003, segments=28, mat=mat_joint, parent=ankle, location=(0, 0, 0.005))

        create_elongated_boot(side, ankle, mat_cream, mat_slate)

    return nodes


def set_pose_rest(nodes: dict) -> None:
    nodes["pelvis"].rotation_euler = Euler((0, 0, math.radians(-16.0)), "XYZ")
    nodes["torso"].rotation_euler = Euler((0, 0, math.radians(-5.0)), "XYZ")
    nodes["head"].rotation_euler = Euler((math.radians(2.0), math.radians(-2.0), math.radians(-4.0)), "XYZ")
    nodes["eyes_neutral"].scale = Vector((1.0, 1.0, 1.0))
    nodes["eyes_happy"].scale = Vector((0.0001, 0.0001, 0.0001))

    nodes["shoulder_L"].rotation_euler = Euler((math.radians(4.0), math.radians(22.0), 0.0), "XYZ")
    nodes["elbow_L"].rotation_euler = Euler((math.radians(10.0), math.radians(-6.0), 0.0), "XYZ")
    nodes["wrist_L"].rotation_euler = Euler((0.0, math.radians(-6.0), math.radians(-18.0)), "XYZ")

    nodes["shoulder_R"].rotation_euler = Euler((math.radians(4.0), math.radians(-22.0), 0.0), "XYZ")
    nodes["elbow_R"].rotation_euler = Euler((math.radians(10.0), math.radians(6.0), 0.0), "XYZ")
    nodes["wrist_R"].rotation_euler = Euler((0.0, math.radians(6.0), math.radians(18.0)), "XYZ")

    for side in ("L", "R"):
        sgn = -1.0 if side == "L" else 1.0
        for fname, (fp, mid_p, tip_p) in nodes[f"hand_rig_{side}"]["fingers"].items():
            if fname == "Thumb":
                fp.rotation_euler = Euler((math.radians(14), math.radians(-sgn * 34), math.radians(sgn * 14)), "XYZ")
                mid_p.rotation_euler = Euler((0, math.radians(sgn * 16), 0), "XYZ")
            else:
                fp.rotation_euler = Euler((0, math.radians(sgn * 8), 0), "XYZ")
                mid_p.rotation_euler = Euler((0, math.radians(sgn * 18), 0), "XYZ")
                if tip_p:
                    tip_p.rotation_euler = Euler((0, math.radians(sgn * 16), 0), "XYZ")


def set_pose_wave(nodes: dict) -> None:
    set_pose_rest(nodes)
    nodes["pelvis"].rotation_euler = Euler((0, 0, math.radians(8.0)), "XYZ")
    nodes["torso"].rotation_euler = Euler((0, math.radians(-2.0), math.radians(4.0)), "XYZ")
    nodes["head"].rotation_euler = Euler((math.radians(3.0), math.radians(5.0), math.radians(4.0)), "XYZ")

    nodes["eyes_neutral"].scale = Vector((0.0001, 0.0001, 0.0001))
    nodes["eyes_happy"].scale = Vector((1.0, 1.0, 1.0))

    # Part 3: Wave pose — palm forward, thumb on inner (head) side sticking cleanly outward!
    nodes["shoulder_L"].rotation_euler = Euler((math.radians(16.0), math.radians(54.0), math.radians(14.0)), "XYZ")
    nodes["elbow_L"].rotation_euler = Euler((math.radians(8.0), math.radians(102.0), math.radians(-10.0)), "XYZ")
    nodes["wrist_L"].rotation_euler = Euler((math.radians(4.0), math.radians(6.0), math.radians(176.0)), "XYZ")

    # Subtle natural 4-6 deg splay between adjacent waving fingers + clean outward thumb
    for fname, (fp, mid_p, tip_p) in nodes["hand_rig_L"]["fingers"].items():
        if fname == "Thumb":
            fp.rotation_euler = Euler((math.radians(4), math.radians(-52), math.radians(8)), "XYZ")
            mid_p.rotation_euler = Euler((0, math.radians(-6), 0), "XYZ")
        else:
            spread = {"Index": -6.0, "Middle": -1.5, "Ring": 3.0, "Pinky": 8.0}[fname]
            fp.rotation_euler = Euler((0, math.radians(spread), 0), "XYZ")
            mid_p.rotation_euler = Euler((0, 0, 0), "XYZ")
            if tip_p:
                tip_p.rotation_euler = Euler((0, 0, 0), "XYZ")


def setup_studio_render(
    bg_hex: str,
    dark_mode: bool,
    cam_loc: tuple[float, float, float],
    cam_target: tuple[float, float, float],
    lens_mm: float = 60.0,
    with_floor: bool = True,
) -> None:
    scene = bpy.context.scene
    scene.render.engine = "CYCLES"
    scene.cycles.device = "CPU"
    scene.cycles.samples = 48
    scene.cycles.use_denoising = True
    scene.render.threads_mode = "FIXED"
    scene.render.threads = 4
    scene.render.resolution_x = 600
    scene.render.resolution_y = 800
    scene.render.resolution_percentage = 100
    scene.render.image_settings.file_format = "PNG"
    scene.view_settings.view_transform = "AgX"
    scene.view_settings.look = "AgX - Medium High Contrast"

    world = bpy.data.worlds.new("StudioWorld")
    scene.world = world
    world.use_nodes = True
    nt = world.node_tree
    nt.nodes.clear()
    out = nt.nodes.new("ShaderNodeOutputWorld")
    bg_cam = nt.nodes.new("ShaderNodeBackground")
    bg_cam.inputs["Color"].default_value = srgb_to_linear(bg_hex)
    bg_cam.inputs["Strength"].default_value = 1.85 if not dark_mode else 0.72
    bg_env = nt.nodes.new("ShaderNodeBackground")
    bg_env.inputs["Color"].default_value = srgb_to_linear("#F6EFE5" if not dark_mode else "#3C424D")
    bg_env.inputs["Strength"].default_value = 0.80 if not dark_mode else 0.42
    lp = nt.nodes.new("ShaderNodeLightPath")
    mix = nt.nodes.new("ShaderNodeMixShader")
    nt.links.new(lp.outputs["Is Camera Ray"], mix.inputs["Fac"])
    nt.links.new(bg_env.outputs["Background"], mix.inputs[1])
    nt.links.new(bg_cam.outputs["Background"], mix.inputs[2])
    nt.links.new(mix.outputs["Shader"], out.inputs["Surface"])

    for obj in list(bpy.data.objects):
        if obj.type in {"LIGHT", "CAMERA"} or obj.name == "StudioFloor":
            bpy.data.objects.remove(obj, do_unlink=True)

    def add_area(name, loc, target, energy, size, color="#FFFFFF"):
        ldata = bpy.data.lights.new(name=name, type="AREA")
        ldata.energy = energy
        ldata.size = size
        ldata.color = srgb_to_linear(color)[:3]
        lobj = bpy.data.objects.new(name, ldata)
        lobj.location = Vector(loc)
        direction = Vector(target) - lobj.location
        lobj.rotation_euler = direction.to_track_quat("-Z", "Y").to_euler()
        bpy.context.collection.objects.link(lobj)

    # Warm studio softbox key + cool fill + strong rim separation
    add_area("KeyLight", (1.6, -1.4, 2.2), (0.0, 0.0, 0.54), energy=120.0 if not dark_mode else 90.0, size=1.9, color="#FFF3E0")
    add_area("FillLight", (-1.8, -1.1, 1.2), (0.0, 0.0, 0.54), energy=38.0 if not dark_mode else 24.0, size=2.0, color="#E8F0FA")
    add_area("RimLight", (-0.5, 1.6, 1.75), (0.0, 0.0, 0.76), energy=55.0 if not dark_mode else 125.0, size=1.2, color="#FFF6EA")

    if with_floor:
        mesh = bpy.data.meshes.new("StudioFloor")
        bm = bmesh.new()
        bmesh.ops.create_grid(bm, x_segments=1, y_segments=1, size=4.0)
        bm.to_mesh(mesh)
        bm.free()
        floor = bpy.data.objects.new("StudioFloor", mesh)
        floor.location = Vector((0, 0, -0.024))
        floor.is_shadow_catcher = True
        bpy.context.collection.objects.link(floor)

    cam_data = bpy.data.cameras.new("StudioCam")
    cam_data.lens = lens_mm
    cam = bpy.data.objects.new("StudioCam", cam_data)
    cam.location = Vector(cam_loc)
    direction = Vector(cam_target) - cam.location
    cam.rotation_euler = direction.to_track_quat("-Z", "Y").to_euler()
    bpy.context.collection.objects.link(cam)
    scene.camera = cam


def export_glb(out_path: Path) -> None:
    out_path.parent.mkdir(parents=True, exist_ok=True)
    for obj in list(bpy.data.objects):
        if obj.type in {"LIGHT", "CAMERA"} or obj.name == "StudioFloor":
            bpy.data.objects.remove(obj, do_unlink=True)
    bpy.ops.export_scene.gltf(
        filepath=str(out_path),
        export_format="GLB",
        export_yup=True,
        export_apply=False,
        export_materials="EXPORT",
    )


def main() -> None:
    parser = argparse.ArgumentParser()
    parser.add_argument("--glb-out", type=Path, default=Path("avatar/assets/jarvis_3d.glb"))
    parser.add_argument("--render-dir", type=Path, default=None)
    parser.add_argument("--tag", type=str, default="v6")
    args = parser.parse_args()

    clear_scene()
    nodes = build_jarvis_rig()

    set_pose_rest(nodes)
    nodes["pelvis"].rotation_euler = Euler((0, 0, 0), "XYZ")
    nodes["torso"].rotation_euler = Euler((0, 0, 0), "XYZ")
    nodes["head"].rotation_euler = Euler((0, 0, 0), "XYZ")
    export_glb(args.glb_out)
    size_kb = args.glb_out.stat().st_size / 1024.0
    print(f"Exported {args.glb_out} ({size_kb:.1f} KB)")

    if args.render_dir:
        args.render_dir.mkdir(parents=True, exist_ok=True)

        # 1. Full-body Light render (subtle 3/4 camera per L1)
        set_pose_rest(nodes)
        setup_studio_render(
            bg_hex="#F8F6F1",
            dark_mode=False,
            cam_loc=(0.42, -2.18, 0.56),
            cam_target=(0.0, 0.0, 0.51),
            lens_mm=60.0,
            with_floor=True,
        )
        out_light = args.render_dir / f"jarvis_3d_render_light_{args.tag}.png"
        bpy.context.scene.render.filepath = str(out_light)
        bpy.ops.render.render(write_still=True)
        print(f"Rendered {out_light}")

        # 2. Waving Bust Dark render
        set_pose_wave(nodes)
        setup_studio_render(
            bg_hex="#14161A",
            dark_mode=True,
            cam_loc=(-0.08, -1.80, 0.82),
            cam_target=(-0.07, 0.0, 0.78),
            lens_mm=60.0,
            with_floor=False,
        )
        out_dark = args.render_dir / f"jarvis_3d_render_dark_wave_{args.tag}.png"
        bpy.context.scene.render.filepath = str(out_dark)
        bpy.ops.render.render(write_still=True)
        print(f"Rendered {out_dark}")


if __name__ == "__main__":
    main()
