"""Standalone Component 1: Head (Helmet, Recessed Visor via Boolean+Bevel, Headband, Earcups, Eyes).

Aligned 1:1 with Target Concept (`jarvis_3d_concept_dark_1797583273142.jpg`) and scored
automatically via `score_component.py` (4-panel strip: Concept | Render | Edge Overlay | Lab ΔE).

Usage:
    avatar/.venv-3d/bin/python avatar/part_head.py --tag iter1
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
    alpha: float = 1.0,
) -> bpy.types.Material:
    """PBR matte vinyl/ceramic material with fine micro-grain bump, low-freq roughness breakup & contact AO."""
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
    if alpha < 1.0:
        bsdf.inputs["Alpha"].default_value = alpha

    # Crisp contact AO in tight creases (band/shell, earcup/shell, visor bezel)
    if grain_bump > 0.0:
        ao = nt.nodes.new("ShaderNodeAmbientOcclusion")
        ao.samples = 8
        ao.inputs["Distance"].default_value = 0.012
        ao.inputs["Color"].default_value = base_col
        mix_ao = nt.nodes.new("ShaderNodeMix")
        mix_ao.data_type = "RGBA"
        mix_ao.blend_type = "MULTIPLY"
        mix_ao.inputs["Factor"].default_value = 0.52
        mix_ao.inputs["A"].default_value = base_col
        nt.links.new(ao.outputs["AO"], mix_ao.inputs["B"])
        nt.links.new(mix_ao.outputs["Result"], bsdf.inputs["Base Color"])

    if grain_bump > 0.0:
        tc = nt.nodes.new("ShaderNodeTexCoord")
        # Fine micro-grain noise for tactile matte vinyl bump
        noise_hi = nt.nodes.new("ShaderNodeTexNoise")
        noise_hi.inputs["Scale"].default_value = grain_scale
        noise_hi.inputs["Detail"].default_value = 5.0
        noise_hi.inputs["Roughness"].default_value = 0.65

        # Low-frequency noise modulating roughness (±0.05) to eliminate sterile CG uniform sheen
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


def make_scanline_eye_mat(name: str) -> bpy.types.Material:
    """Warm amber OLED eye shader with delicate horizontal scanlines."""
    mat = bpy.data.materials.new(name)
    mat.use_nodes = True
    nt = mat.node_tree
    nt.nodes.clear()

    out = nt.nodes.new("ShaderNodeOutputMaterial")
    em = nt.nodes.new("ShaderNodeEmission")
    tex_coord = nt.nodes.new("ShaderNodeTexCoord")
    wave = nt.nodes.new("ShaderNodeTexWave")
    wave.wave_type = "BANDS"
    wave.bands_direction = "Z"
    wave.inputs["Scale"].default_value = 235.0
    wave.inputs["Distortion"].default_value = 0.0

    # Richer warm golden-amber scanline contrast matching Target Concept (not washed-out pale yellow!)
    ramp = nt.nodes.new("ShaderNodeValToRGB")
    ramp.color_ramp.elements[0].position = 0.15
    ramp.color_ramp.elements[0].color = srgb_to_linear("#C85C0C")
    ramp.color_ramp.elements[1].position = 0.85
    ramp.color_ramp.elements[1].color = srgb_to_linear("#FFC454")

    em.inputs["Strength"].default_value = 2.45
    nt.links.new(tex_coord.outputs["Object"], wave.inputs["Vector"])
    nt.links.new(wave.outputs["Fac"], ramp.inputs["Fac"])
    nt.links.new(ramp.outputs["Color"], em.inputs["Color"])
    nt.links.new(em.outputs["Emission"], out.inputs["Surface"])
    return mat


def make_eye_halo_mat(name: str) -> bpy.types.Material:
    """Soft radial warm-amber glow halo behind each eye to simulate LED bloom on the dark visor."""
    mat = bpy.data.materials.new(name)
    mat.use_nodes = True
    nt = mat.node_tree
    nt.nodes.clear()

    out = nt.nodes.new("ShaderNodeOutputMaterial")
    mix = nt.nodes.new("ShaderNodeMixShader")
    transp = nt.nodes.new("ShaderNodeBsdfTransparent")
    em = nt.nodes.new("ShaderNodeEmission")
    em.inputs["Color"].default_value = srgb_to_linear("#FF8C14")
    em.inputs["Strength"].default_value = 1.4

    tc = nt.nodes.new("ShaderNodeTexCoord")
    grad = nt.nodes.new("ShaderNodeTexGradient")
    grad.gradient_type = "QUADRATIC_SPHERE"
    ramp = nt.nodes.new("ShaderNodeValToRGB")
    ramp.color_ramp.elements[0].position = 0.0
    ramp.color_ramp.elements[0].color = (0.0, 0.0, 0.0, 1.0)
    ramp.color_ramp.elements[1].position = 1.0
    ramp.color_ramp.elements[1].color = (0.55, 0.55, 0.55, 1.0)

    nt.links.new(tc.outputs["Object"], grad.inputs["Vector"])
    nt.links.new(grad.outputs["Fac"], ramp.inputs["Fac"])
    nt.links.new(ramp.outputs["Color"], mix.inputs["Fac"])
    nt.links.new(transp.outputs["BSDF"], mix.inputs[1])
    nt.links.new(em.outputs["Emission"], mix.inputs[2])
    nt.links.new(mix.outputs["Shader"], out.inputs["Surface"])
    return mat


def make_clear_visor_glass_mat(name: str) -> bpy.types.Material:
    """Physically transparent glossy visor glass (catches crisp studio reflections without dimming eyes!)."""
    mat = bpy.data.materials.new(name)
    mat.use_nodes = True
    nt = mat.node_tree
    nt.nodes.clear()

    out = nt.nodes.new("ShaderNodeOutputMaterial")
    mix = nt.nodes.new("ShaderNodeMixShader")
    transp = nt.nodes.new("ShaderNodeBsdfTransparent")
    glossy = nt.nodes.new("ShaderNodeBsdfGlossy")
    glossy.inputs["Color"].default_value = (1.0, 1.0, 1.0, 1.0)
    glossy.inputs["Roughness"].default_value = 0.04
    fresnel = nt.nodes.new("ShaderNodeFresnel")
    fresnel.inputs["IOR"].default_value = 1.52

    nt.links.new(fresnel.outputs["Fac"], mix.inputs["Fac"])
    nt.links.new(transp.outputs["BSDF"], mix.inputs[1])
    nt.links.new(glossy.outputs["BSDF"], mix.inputs[2])
    nt.links.new(mix.outputs["Shader"], out.inputs["Surface"])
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


def create_visor_cutter(name: str, hw: float, hh: float, depth: float, z_center: float, mat: bpy.types.Material | None = None) -> bpy.types.Object:
    """Smooth rounded-arch Boolean cutter; its dark material paints the inner cavity walls automatically."""
    mesh = bpy.data.meshes.new(name)
    bm = bmesh.new()

    n_pts = 96
    contour = []
    for i in range(n_pts):
        th = 2.0 * math.pi * (i + 0.5) / n_pts
        ca, sa = math.cos(th), math.sin(th)
        # Balanced rounded-rect visor corners matching Target Concept's exact corner radius!
        x = math.copysign(abs(ca) ** 0.54, ca) * hw
        z = math.copysign(abs(sa) ** 0.54, sa) * hh
        arch = 0.005 * (1.0 - min(1.3, (x / hw) ** 2))
        contour.append((x, z + z_center + arch))

    front_ring = [bm.verts.new((x, -0.22, z)) for x, z in contour]
    back_ring = [bm.verts.new((x, -depth, z)) for x, z in contour]

    for i in range(n_pts):
        ni = (i + 1) % n_pts
        bm.faces.new((front_ring[i], front_ring[ni], back_ring[ni], back_ring[i]))
    bm.faces.new(front_ring[::-1])
    bm.faces.new(back_ring)

    bmesh.ops.recalc_face_normals(bm, faces=bm.faces)
    bm.to_mesh(mesh)
    bm.free()

    obj = bpy.data.objects.new(name, mesh)
    bpy.context.collection.objects.link(obj)
    if mat is not None:
        obj.data.materials.append(mat)
    return obj


def build_head_only() -> bpy.types.Object:
    # Tactile matte ceramic with fine micro-grain tooth (scale 400) & deeper true slate (#364F70 -> renders #546F90 under AgX!)
    mat_cream = make_tactile_mat(
        "Mat_Cream", "#DFD2B8", roughness=0.47, specular_ior=0.44, coat_weight=0.05, coat_roughness=0.25,
        grain_scale=400.0, grain_bump=0.00050, bump_strength=0.22,
    )
    mat_slate = make_tactile_mat(
        "Mat_Slate", "#364F70", roughness=0.50, metallic=0.03, specular_ior=0.40, coat_weight=0.06, coat_roughness=0.24,
        grain_scale=340.0, grain_bump=0.00035, bump_strength=0.14,
    )
    mat_red = make_tactile_mat(
        "Mat_Red", "#9A4036", roughness=0.44, specular_ior=0.38, coat_weight=0.06, coat_roughness=0.22,
        grain_scale=280.0, grain_bump=0.00025, bump_strength=0.10,
    )
    mat_dark = make_tactile_mat("Mat_Dark", "#252930", roughness=0.40, metallic=0.24, grain_bump=0.0)
    mat_visor_wall = make_tactile_mat("Mat_VisorWall", "#0B0C0E", roughness=0.55, grain_bump=0.0)
    # Glossy curved sapphire watch-crystal glass (#151210) catching crisp Fresnel edge rim + soft hazy reflection!
    mat_visor_glass = make_tactile_mat("Mat_VisorGlass", "#151210", roughness=0.045, metallic=0.0, specular_ior=0.72, coat_weight=1.0, coat_roughness=0.045, grain_bump=0.0)
    mat_eye = make_scanline_eye_mat("Mat_EyeScanline")

    head = make_empty("Head")

    # 1. Sleek rounded-capsule helmet (taller crown + fuller vertical cheeks + broader sculpted chin, NOT a round bowling ball!)
    h_mesh = bpy.data.meshes.new("Helmet_Base")
    bm = bmesh.new()
    bmesh.ops.create_uvsphere(bm, u_segments=96, v_segments=64, radius=1.0)
    rx, ry = 0.138, 0.138
    rz_top, rz_bot = 0.150, 0.158

    def helmet_radii(z_unit: float) -> tuple[float, float, float]:
        w = 0.5 + 0.5 * math.tanh(z_unit * 2.2)
        rz_eff = rz_bot * (1.0 - w) + rz_top * w
        # Fuller vertical cheeks beside visor & broader rounded chin below (capsule/TV-helmet silhouette!)
        low = max(0.0, -z_unit)
        cheek_full = 1.0 + 0.095 * (low ** 1.15) * (1.0 - 0.55 * (low ** 2.2))
        return rx * cheek_full, ry * (1.0 + 0.04 * low * (1.0 - low)), rz_eff

    for v in bm.verts:
        x, y, z = v.co.x, v.co.y, v.co.z
        rx_e, ry_e, rz_e = helmet_radii(z)
        # Subtle chin-bottom flattening below z < -0.75 so jaw reads broad & sculpted, not pointy ball
        chin_flat = 1.0 - 0.035 * max(0.0, (-z - 0.72) / 0.28) ** 2
        sx = x * rx_e
        sy = y * ry_e
        sz = z * rz_e * chin_flat

        # Visible machined temple-to-crown hairline seam arcing up from headband over the right side of the crown!
        if sz > 0.032 and sx > 0.040:
            seam_y = -0.018 + 0.062 * max(0.0, (sz - 0.032) / 0.115)
            dist_s = abs(sy - seam_y)
            if dist_s < 0.0028:
                g = math.cos((dist_s / 0.0028) * math.pi * 0.5) ** 2
                sx *= 1.0 - 0.022 * g
                sy *= 1.0 - 0.022 * g
                sz *= 1.0 - 0.012 * g

        v.co = Vector((sx, sy, sz))
    bmesh.ops.recalc_face_normals(bm, faces=bm.faces)
    bm.to_mesh(h_mesh)
    bm.free()

    helmet = bpy.data.objects.new("Helmet_Shell", h_mesh)
    bpy.context.collection.objects.link(helmet)
    helmet.data.materials.append(mat_cream)
    helmet.parent = head
    set_smooth(helmet)

    # User feedback iter36: Raise screen (+0.011) for fuller chin & centered face balance!
    visor_hw, visor_hh, visor_zc = 0.098, 0.0495, -0.0220
    helmet.data.materials.append(mat_visor_wall)
    cutter = create_visor_cutter("Visor_Cutter", hw=visor_hw, hh=visor_hh, depth=0.046, z_center=visor_zc, mat=mat_visor_wall)
    bool_mod = helmet.modifiers.new("VisorCut", type="BOOLEAN")
    bool_mod.operation = "DIFFERENCE"
    bool_mod.solver = "EXACT"
    bool_mod.object = cutter

    bpy.context.view_layer.objects.active = helmet
    bpy.ops.object.modifier_apply(modifier="VisorCut")
    bpy.data.objects.remove(cutter, do_unlink=True)
    set_smooth(helmet)

    # Tight crisp 2.2mm machined ceramic lip bevel (zero wide shadowed funnel!)
    bev = helmet.modifiers.new("VisorBevel", type="BEVEL")
    bev.limit_method = "ANGLE"
    bev.angle_limit = math.radians(32.0)
    bev.width = 0.0022
    bev.segments = 4
    bev.profile = 0.70
    bev.use_clamp_overlap = True
    bpy.ops.object.modifier_apply(modifier="VisorBevel")
    set_smooth(helmet)

    # 2. Flush-seated watch-crystal curved glass dome catching crisp Fresnel perimeter highlight!
    def make_visor_shell(name: str, y_scale: float, mat: bpy.types.Material) -> bpy.types.Object:
        m = bpy.data.meshes.new(name)
        b = bmesh.new()
        bmesh.ops.create_uvsphere(b, u_segments=64, v_segments=48, radius=1.0)
        for v in b.verts:
            if v.co.y > 0.15:
                v.co.y = 0.15
            dome = 1.0 + 0.018 * max(0.0, -v.co.y) ** 2
            v.co = Vector((v.co.x * 0.132, v.co.y * y_scale * dome, v.co.z * 0.130))
        bmesh.ops.recalc_face_normals(b, faces=b.faces)
        b.to_mesh(m)
        b.free()
        o = bpy.data.objects.new(name, m)
        bpy.context.collection.objects.link(o)
        o.data.materials.append(mat)
        o.parent = head
        set_smooth(o)
        return o

    # Seated safely ~2.5mm inside the helmet shell so glass NEVER pokes through the cream forehead!
    make_visor_shell("Visor_Glass", y_scale=0.1318, mat=mat_visor_glass)

    # 3. Tight-fitting machined headband hugging the helmet contour seamlessly & tapering cleanly into the slate earcup collar!
    hb_mesh = bpy.data.meshes.new("Head_Band")
    bm = bmesh.new()
    nu = 84
    v_prof = [
        (0.00, 0.00),
        (0.02, 0.72),
        (0.05, 0.96),
        (0.08, 1.00),
        (0.50, 1.00),
        (0.92, 1.00),
        (0.95, 0.96),
        (0.98, 0.72),
        (1.00, 0.00),
    ]
    nv = len(v_prof) - 1
    out_g, in_g = [], []
    thick = 0.0052
    for t, tf in v_prof:
        o_row, i_row = [], []
        for i in range(nu + 1):
            s = -1.0 + 2.0 * i / nu
            # User feedback iter36: Raise headband higher (+0.012) and make it ~15% thinner (hh=0.0245)!
            cth = thick * tf * (1.0 - 0.35 * max(0.0, (abs(s) - 0.65) / 0.35) ** 1.5)
            ang = s * math.radians(92.0)
            side_drop = -0.074 * (abs(s) ** 1.90)
            h_scale = 1.0 - 0.28 * (abs(s) ** 1.45)
            zc = 0.077 + side_drop
            hh = 0.0265 * h_scale
            z = zc + (2.0 * t - 1.0) * hh
            # Invert z -> z_unit approximately for exact flush surface projection
            rz_approx = rz_top if z >= 0 else rz_bot
            zn = max(-0.92, min(0.92, z / rz_approx))
            rx_e, ry_e, _ = helmet_radii(zn)
            rf = math.sqrt(max(0.05, 1.0 - zn * zn))
            xb = rx_e * rf * math.sin(ang)
            yb = -ry_e * rf * math.cos(ang)
            nx, ny = math.sin(ang), -math.cos(ang)
            o_row.append(bm.verts.new((xb + nx * cth, yb + ny * cth, z)))
            i_row.append(bm.verts.new((xb - nx * 0.010, yb - ny * 0.010, z)))
        out_g.append(o_row)
        in_g.append(i_row)
    for j in range(nv):
        for i in range(nu):
            bm.faces.new((out_g[j][i], out_g[j][i + 1], out_g[j + 1][i + 1], out_g[j + 1][i]))
            bm.faces.new((in_g[j][i + 1], in_g[j][i], in_g[j + 1][i], in_g[j + 1][i + 1]))
    for i in range(nu):
        bm.faces.new((out_g[0][i + 1], out_g[0][i], in_g[0][i], in_g[0][i + 1]))
        bm.faces.new((out_g[nv][i], out_g[nv][i + 1], in_g[nv][i + 1], in_g[nv][i]))
    for j in range(nv):
        bm.faces.new((out_g[j][0], out_g[j + 1][0], in_g[j + 1][0], in_g[j][0]))
        bm.faces.new((out_g[j + 1][nu], out_g[j][nu], in_g[j][nu], in_g[j + 1][nu]))
    bmesh.ops.recalc_face_normals(bm, faces=bm.faces)
    bm.to_mesh(hb_mesh)
    bm.free()
    hb_obj = bpy.data.objects.new("Head_Band", hb_mesh)
    bpy.context.collection.objects.link(hb_obj)
    hb_obj.data.materials.append(mat_slate)
    hb_obj.parent = head
    set_smooth(hb_obj)

    # 4. Seamless Earcups seated deeply & flush into the helmet side contour!
    def lathe(name, prof, scale_xy, mat, parent):
        m = bpy.data.meshes.new(name)
        b = bmesh.new()
        segs = 48
        rings = []
        for r, z in prof:
            rings.append([b.verts.new((r * math.cos(2 * math.pi * i / segs) * scale_xy[0], r * math.sin(2 * math.pi * i / segs) * scale_xy[1], z)) for i in range(segs)])
        for j in range(len(rings) - 1):
            for i in range(segs):
                ni = (i + 1) % segs
                b.faces.new((rings[j][i], rings[j][ni], rings[j + 1][ni], rings[j + 1][i]))
        if prof[-1][0] > 1e-5:
            ct = b.verts.new((0, 0, prof[-1][1]))
            for i in range(segs):
                b.faces.new((rings[-1][i], rings[-1][(i + 1) % segs], ct))
        bmesh.ops.recalc_face_normals(b, faces=b.faces)
        b.to_mesh(m)
        b.free()
        o = bpy.data.objects.new(name, m)
        bpy.context.collection.objects.link(o)
        o.data.materials.append(mat)
        o.parent = parent
        set_smooth(o)
        return o

    # 4. Seamless flush D-cup earcups strictly perpendicular to the floor (90 deg Y-tilt -> top & bottom aligned | |!)
    for side, sgn in (("L", -1.0), ("R", 1.0)):
        ear = make_empty(
            f"Ear_{side}",
            loc=(sgn * 0.132, -0.002, -0.016),
            rot=(0.0, math.radians(sgn * 90.0), 0.0),
            parent=head,
        )
        # Wide rounded slate outer housing embedded seamlessly into helmet cheek (zero gap, frames cream ring cleanly!)
        lathe(
            f"Ear_Slate_{side}",
            [
                (0.049, -0.026),
                (0.052, -0.004),
                (0.052, 0.0105),
                (0.050, 0.0155),
                (0.0465, 0.0178),
                (0.0415, 0.0180),
                (0.0390, 0.0160),
            ],
            (1.18, 0.94),
            mat_slate,
            ear,
        )
        # Flush-seated sculpted cream ring (only +0.0024 proud of slate lip so it integrates like one smooth machined housing!)
        lathe(
            f"Ear_Cream_{side}",
            [
                (0.0396, 0.0120),
                (0.0398, 0.0172),
                (0.0388, 0.0196),
                (0.0365, 0.0204),
                (0.0265, 0.0204),
                (0.0248, 0.0192),
                (0.0244, 0.0165),
            ],
            (1.16, 0.92),
            mat_cream,
            ear,
        )
        # Crisp dark micro-seam groove
        lathe(
            f"Ear_Groove_{side}",
            [
                (0.0246, 0.0160),
                (0.0246, 0.0192),
                (0.0232, 0.0192),
                (0.0232, 0.0160),
            ],
            (1.15, 0.91),
            mat_dark,
            ear,
        )
        # Flush-seated smooth matte terracotta center pad (visible cleanly in 3/4 view matching Target Concept!)
        lathe(
            f"Ear_Red_{side}",
            [
                (0.0232, 0.0160),
                (0.0232, 0.0204),
                (0.0220, 0.0213),
                (0.0145, 0.0218),
                (0.0045, 0.0220),
            ],
            (1.15, 0.91),
            mat_red,
            ear,
        )

    # 5. Exact pixel-measured Target Concept eye contour (symmetrized 2D profile with raised rounded bullnose heels, H/W = 0.632!)
    # Measured directly from jarvis_3d_concept_dark_1797583273142.jpg right eye pixels:
    eye_prof_half = [
        (0.00, 1.000, 0.302),
        (0.10, 0.996, 0.300),
        (0.20, 0.977, 0.296),
        (0.30, 0.955, 0.282),
        (0.40, 0.925, 0.244),
        (0.50, 0.880, 0.205),
        (0.60, 0.822, 0.150),
        (0.70, 0.750, 0.075),
        (0.80, 0.655, 0.025),
        (0.90, 0.500, 0.018),
        (0.96, 0.370, 0.070),
        (0.99, 0.275, 0.140),
        (1.00, 0.205, 0.205),
    ]

    def sample_eye_profile(u_abs: float) -> tuple[float, float]:
        for idx in range(len(eye_prof_half) - 1):
            u0, t0, b0 = eye_prof_half[idx]
            u1, t1, b1 = eye_prof_half[idx + 1]
            if u0 <= u_abs <= u1:
                f = (u_abs - u0) / max(1e-6, u1 - u0)
                return t0 + (t1 - t0) * f, b0 + (b1 - b0) * f
        return 0.205, 0.205

    for side, sgn in (("L", -1.0), ("R", 1.0)):
        m = bpy.data.meshes.new(f"Eye_Happy_{side}")
        b = bmesh.new()
        rx_e = 0.0235
        eh_e = 0.0297  # exact measured H/W = 0.632
        n_seg = 64

        def curve_y(px: float, pz: float) -> float:
            return 0.0022 * ((px / 0.024) ** 2) + 0.0014 * (((pz - 0.014) / 0.018) ** 2)

        outer_v, inner_v = [], []
        for i in range(n_seg + 1):
            # Cosine spacing concentrates vertices cleanly around the rounded bullnose tips (|u| -> 1)!
            u = math.cos(math.pi * i / n_seg)  # +1 -> -1
            zt, zb = sample_eye_profile(abs(u))
            ox = rx_e * u
            oz_top = eh_e * zt
            oz_bot = eh_e * zb
            outer_v.append(b.verts.new((ox, curve_y(ox, oz_top), oz_top)))
            inner_v.append(b.verts.new((ox, curve_y(ox, oz_bot), oz_bot)))

        for i in range(n_seg):
            b.faces.new((inner_v[i], outer_v[i], outer_v[i + 1], inner_v[i + 1]))

        bmesh.ops.recalc_face_normals(b, faces=b.faces)
        b.to_mesh(m)
        b.free()
        eye = bpy.data.objects.new(f"Eye_Happy_{side}", m)
        # Tucked cleanly 7mm BEHIND Visor_Glass apex (y=-0.1240) -> ZERO side-profile poke-through!
        eye.location = Vector((sgn * 0.0465, -0.1240, -0.036))
        eye.rotation_euler = Euler((0, 0, math.radians(-sgn * 11.0)), "XYZ")
        eye.visible_glossy = False
        bpy.context.collection.objects.link(eye)
        eye.data.materials.append(mat_eye)
        eye.parent = head
        set_smooth(eye)

        # Toggleable Neutral glowing rounded-pill eye (matching jarvis_3d_concept_light!)
        nm = bpy.data.meshes.new(f"Eye_Neutral_{side}")
        nb = bmesh.new()
        pw, ph = 0.0175, 0.0265
        n_ring = 40
        ring_v = []
        for i in range(n_ring):
            th = 2.0 * math.pi * i / n_ring
            ca, sa = math.cos(th), math.sin(th)
            # Superellipse p=3.2 rounded stadium pill
            px = math.copysign(abs(ca) ** (2.0 / 3.2), ca) * pw
            pz = math.copysign(abs(sa) ** (2.0 / 3.2), sa) * ph
            py = 0.0020 * ((px / 0.020) ** 2) + 0.0012 * ((pz / 0.026) ** 2)
            ring_v.append(nb.verts.new((px, py, pz)))
        nb.faces.new(ring_v)
        bmesh.ops.recalc_face_normals(nb, faces=nb.faces)
        nb.to_mesh(nm)
        nb.free()
        n_eye = bpy.data.objects.new(f"Eye_Neutral_{side}", nm)
        n_eye.location = Vector((sgn * 0.0455, -0.1240, -0.021))
        n_eye.rotation_euler = Euler((0, 0, math.radians(-sgn * 11.0)), "XYZ")
        n_eye.visible_glossy = False
        bpy.context.collection.objects.link(n_eye)
        n_eye.data.materials.append(mat_eye)
        n_eye.parent = head
        set_smooth(n_eye)
        # Default: happy eyes visible in standalone part_head.py, neutral toggled during assembly/runtime
        n_eye.hide_viewport = True
        n_eye.hide_render = True

    # Ribbed neck stub matching Cyan's lower neck position
    n_mesh = bpy.data.meshes.new("Neck_Stub")
    b = bmesh.new()
    bmesh.ops.create_cone(b, cap_ends=True, segments=36, radius1=0.048, radius2=0.046, depth=0.07)
    b.to_mesh(n_mesh)
    b.free()
    n_obj = bpy.data.objects.new("Neck_Stub", n_mesh)
    n_obj.location = Vector((0, 0, -0.192))
    bpy.context.collection.objects.link(n_obj)
    n_obj.data.materials.append(mat_dark)
    n_obj.parent = head
    set_smooth(n_obj)

    return head


def render_and_score(tag: str) -> tuple[Path, dict]:
    bpy.ops.wm.read_factory_settings(use_empty=True)
    head = build_head_only()
    # Opus iter9 Fix 1: Match Target Concept camera (12 deg yaw, -5 deg pitch, 85 mm portrait lens!)
    head.scale = Vector((1.0, 1.0, 1.0))
    head.location = Vector((0.0, 0.0, 0.0))
    head.rotation_euler = Euler((math.radians(0.0), math.radians(0.0), math.radians(-12.0)), "XYZ")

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
    # Opus iter16 Fix 1 & 2: Split World rays ->
    #   Camera Ray: clean #1D1F22 studio backdrop
    #   Diffuse Ray: low dark ambient (#202226, 0.28) so lower-right shadow drops to rich #8F8676!
    #   Glossy Ray: bright warm-grey upper gradient so visor glass catches a silky 12-18% gradient fading downward!
    bg_c = nt.nodes.new("ShaderNodeBackground")
    bg_c.inputs["Color"].default_value = srgb_to_linear("#1D1F22")
    bg_c.inputs["Strength"].default_value = 0.92

    bg_d = nt.nodes.new("ShaderNodeBackground")
    bg_d.inputs["Color"].default_value = srgb_to_linear("#26282E")
    bg_d.inputs["Strength"].default_value = 0.28

    # Fix 3: Smooth organic studio World glossy gradient (hazy warm upper-right reflection, ZERO hard rectangle patches!)
    tc_w = nt.nodes.new("ShaderNodeTexCoord")
    sep_w = nt.nodes.new("ShaderNodeSeparateXYZ")
    nt.links.new(tc_w.outputs["Generated"], sep_w.inputs["Vector"])

    m_x = nt.nodes.new("ShaderNodeMath")
    m_x.operation = "MULTIPLY"
    m_x.inputs[1].default_value = 0.55
    nt.links.new(sep_w.outputs["X"], m_x.inputs[0])

    m_z = nt.nodes.new("ShaderNodeMath")
    m_z.operation = "MULTIPLY"
    m_z.inputs[1].default_value = 0.85
    nt.links.new(sep_w.outputs["Z"], m_z.inputs[0])

    m_add = nt.nodes.new("ShaderNodeMath")
    m_add.operation = "ADD"
    nt.links.new(m_x.outputs["Value"], m_add.inputs[0])
    nt.links.new(m_z.outputs["Value"], m_add.inputs[1])

    ramp_w = nt.nodes.new("ShaderNodeValToRGB")
    ramp_w.color_ramp.elements[0].position = 0.12
    ramp_w.color_ramp.elements[0].color = srgb_to_linear("#161412")
    ramp_w.color_ramp.elements[1].position = 0.88
    ramp_w.color_ramp.elements[1].color = srgb_to_linear("#CFC6B8")
    bg_g = nt.nodes.new("ShaderNodeBackground")
    bg_g.inputs["Strength"].default_value = 1.45
    nt.links.new(m_add.outputs["Value"], ramp_w.inputs["Fac"])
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

    def add_area(name, loc, target, energy, size, color="#FFFFFF", glossy=True, diffuse=True, shape="DISK", size_y=None):
        ld = bpy.data.lights.new(name, type="AREA")
        ld.shape = shape
        ld.energy = energy
        ld.size = size
        if size_y is not None and shape == "RECTANGLE":
            ld.size_y = size_y
        ld.color = srgb_to_linear(color)[:3]
        lo = bpy.data.objects.new(name, ld)
        lo.location = Vector(loc)
        lo.rotation_euler = (Vector(target) - lo.location).to_track_quat("-Z", "Y").to_euler()
        lo.visible_glossy = glossy
        lo.visible_diffuse = diffuse
        bpy.context.collection.objects.link(lo)

    # Opus iter18 Fix 1 & 2: Clean iter17 studio lighting (no strong under-bounce, warm #E6DCCA crown, silky visor sheen)
    add_area("Key", (-0.98, -1.08, 1.22), (0, 0, 0), energy=120.0, size=1.85, color="#FFE6C2", glossy=False, diffuse=True, shape="DISK")
    add_area("Fill", (1.15, -0.65, 0.15), (0, 0, 0), energy=8.5, size=1.6, color="#EDE3D5", glossy=False, diffuse=True, shape="DISK")
    add_area("Rim", (0.76, 0.86, 0.62), (0, 0, 0), energy=175.0, size=0.34, color="#DCEBFF", glossy=True, diffuse=True, shape="DISK")
    # Ultra-subtle grazing left-edge Fresnel kiss (far back-left, zero bright stripe across left eye!)
    add_area("LeftFresnel", (-2.10, 0.35, 0.05), (0, -0.10, -0.02), energy=6.0, size=0.8, size_y=1.8, color="#F6EFE2", glossy=True, diffuse=False, shape="RECTANGLE")

    cam_d = bpy.data.cameras.new("Cam")
    cam_d.lens = 85.0
    cam = bpy.data.objects.new("Cam", cam_d)
    # 5 deg downward pitch from slightly above (+Z = 0.082 at distance 0.94 -> atan(0.082/0.94) ≈ 5 deg)
    cam.location = Vector((0.0, -0.94, 0.082))
    cam.rotation_euler = (Vector((0.0, 0.0, 0.0)) - cam.location).to_track_quat("-Z", "Y").to_euler()
    bpy.context.collection.objects.link(cam)
    scene.camera = cam

    raw_path = OUT_DIR / f"part1_head_raw_{tag}.png"
    scene.render.filepath = str(raw_path)
    bpy.ops.render.render(write_still=True)

    # Aligned concept crop matching exact head center & scale
    concept_im = Image.open(CONCEPT_DARK).convert("RGB")
    w, h = concept_im.size
    crop = concept_im.crop((int(w * 0.28), int(h * 0.14), int(w * 0.92), int(h * 0.56)))
    render_im = Image.open(raw_path).convert("RGB")
    # Simulate Filament's native real-time Bloom on emissive warm-amber eye pixels
    import numpy as np
    from PIL import ImageFilter

    arr = np.asarray(render_im, dtype=np.float32)
    # Dual-radius Fog Glow bloom strictly restricted to emissive amber eye pixels inside the visor region!
    h_im, w_im = arr.shape[:2]
    visor_roi = np.zeros((h_im, w_im), dtype=bool)
    visor_roi[int(h_im * 0.42) : int(h_im * 0.72), int(w_im * 0.20) : int(w_im * 0.80)] = True
    amber_mask = (
        visor_roi & (arr[..., 0] > 195.0) & (arr[..., 1] > 105.0) & ((arr[..., 0] - arr[..., 2]) > 80.0)
    ).astype(np.float32)
    glow_src = np.zeros_like(arr)
    glow_src[..., 0] = amber_mask * 255.0
    glow_src[..., 1] = amber_mask * 126.0
    glow_src[..., 2] = amber_mask * 20.0
    glow_im_src = Image.fromarray(glow_src.astype(np.uint8))
    glow_tight = np.asarray(glow_im_src.filter(ImageFilter.GaussianBlur(radius=10.0)), dtype=np.float32)
    glow_wide = np.asarray(glow_im_src.filter(ImageFilter.GaussianBlur(radius=24.0)), dtype=np.float32)
    bloomed = np.clip(arr + glow_tight * 0.68 + glow_wide * 0.45, 0, 255).astype(np.uint8)
    render_im = Image.fromarray(bloomed)
    render_im.save(raw_path)

    out_4panel = OUT_DIR / f"part1_head_4panel_{tag}.png"
    metrics = score_component.build_4panel(
        concept_im=crop,
        render_im=render_im,
        title=f"COMPONENT 1: HEAD ({tag})",
        out_path=out_4panel,
    )
    return out_4panel, metrics


if __name__ == "__main__":
    p = argparse.ArgumentParser()
    p.add_argument("--tag", default="iter1")
    args = p.parse_args()
    out_path, metrics = render_and_score(args.tag)
    print(f"4-panel saved: {out_path}")
    print(json.dumps(metrics, indent=2))
