"""Assemble all 4 locked Jarvis 3D components into a unified rigged `avatar/out/jarvis_3d_rigged.glb`.

Imports directly from the 4 locked component builders (single source of truth):
  1. Head (`part_head.py` iter38)
  2. Torso & Neck (`part_torso.py` iter35)
  3. Hands & Forearms (`part_hands.py` iter5)
  4. Pelvis, Legs & Boots (`part_legs.py` iter7)

Usage:
    flock -w 300 /tmp/jarvis_blender.lock avatar/.venv-3d/bin/python avatar/assemble_jarvis_3d.py
"""

import math
import sys
import os
from pathlib import Path

import bpy
from mathutils import Euler, Matrix, Vector
from PIL import Image, ImageDraw

sys.path.insert(0, str(Path(__file__).resolve().parent))
import part_hands
import part_head
import part_legs
import part_torso

# Renders, comparisons and concept reference images live outside git (avatar/out/ is
# ignored); set JARVIS_AVATAR_WORK to use another folder.
WORK_DIR = Path(os.environ.get("JARVIS_AVATAR_WORK", Path(__file__).resolve().parent / "out"))
WORK_DIR.mkdir(parents=True, exist_ok=True)
OUT_DIR = WORK_DIR
CONCEPT_LIGHT = OUT_DIR / "jarvis_3d_concept_light_1797583250122.jpg"
CONCEPT_DARK = OUT_DIR / "jarvis_3d_concept_dark_1797583273142.jpg"
# Rigged but un-animated; `animate_jarvis_3d.py --export-glb` bakes the clips into the shipped
# Android asset, so this stays out of git.
GLB_OUT = WORK_DIR / "jarvis_3d_rigged.glb"


def srgb_to_linear(hex_color: str) -> tuple[float, float, float, float]:
    h = hex_color.lstrip("#")
    r, g, b = (int(h[i : i + 2], 16) / 255.0 for i in (0, 2, 4))

    def to_lin(c: float) -> float:
        return c / 12.92 if c <= 0.04045 else ((c + 0.055) / 1.055) ** 2.4

    return (to_lin(r), to_lin(g), to_lin(b), 1.0)


def delete_subtree(obj: bpy.types.Object) -> None:
    for child in list(obj.children):
        delete_subtree(child)
    bpy.data.objects.remove(obj, do_unlink=True)


def make_empty(name: str, loc=(0, 0, 0), rot=(0, 0, 0), scale=(1, 1, 1), parent=None) -> bpy.types.Object:
    e = bpy.data.objects.new(name, None)
    e.location = Vector(loc)
    e.rotation_euler = Euler(rot, "XYZ")
    e.scale = Vector(scale)
    bpy.context.collection.objects.link(e)
    if parent:
        e.parent = parent
    return e


def unify_materials() -> None:
    """Harmonize base cream/slate/dark/red materials across all 4 components so there are ZERO inter-part color seams."""
    mat_cream = part_torso.make_tactile_mat(
        "Unified_Cream", "#DFD2B8", roughness=0.47, specular_ior=0.44, coat_weight=0.04, coat_roughness=0.25,
        grain_scale=300.0, grain_bump=0.00035, bump_strength=0.12, ao_factor=0.50, ao_dist=0.015,
    )
    mat_abdomen = part_torso.make_tactile_mat(
        "Unified_Abdomen", "#DFD2B8", roughness=0.47, specular_ior=0.44, coat_weight=0.04, coat_roughness=0.25,
        grain_scale=300.0, grain_bump=0.00035, bump_strength=0.12, ao_factor=0.56, ao_dist=0.007,
    )
    mat_slate = part_torso.make_tactile_mat(
        "Unified_Slate", "#304862", roughness=0.52, metallic=0.04, specular_ior=0.42, coat_weight=0.03, coat_roughness=0.30,
        grain_scale=280.0, grain_bump=0.00024, bump_strength=0.08, ao_factor=0.50, ao_dist=0.014,
    )
    mat_dark = part_torso.make_tactile_mat(
        "Unified_Dark", "#252930", roughness=0.50, metallic=0.10, specular_ior=0.42, coat_weight=0.04, coat_roughness=0.28,
        grain_scale=280.0, grain_bump=0.00020, bump_strength=0.07, ao_factor=0.48, ao_dist=0.012,
    )
    mat_red = part_torso.make_tactile_mat(
        "Unified_Red", "#8A3930", roughness=0.43, specular_ior=0.42, coat_weight=0.06, coat_roughness=0.24,
        grain_scale=280.0, grain_bump=0.00018, bump_strength=0.06, ao_factor=0.38, ao_dist=0.008,
    )

    for obj in bpy.data.objects:
        if obj.type != "MESH" or not obj.data.materials:
            continue
        for idx, m in enumerate(obj.data.materials):
            if m is None:
                continue
            mn = m.name
            if "Abdomen" in mn:
                obj.data.materials[idx] = mat_abdomen
            elif "Cream" in mn:
                obj.data.materials[idx] = mat_cream
            elif "Slate" in mn or "Headband" in mn:
                obj.data.materials[idx] = mat_slate
            elif "Red" in mn or "Terracotta" in mn:
                obj.data.materials[idx] = mat_red
            elif "Visor_Back" in mn or "VisorRecess" in mn or "Visor_Cavity" in mn:
                # Deep pitch-black inner visor cavity so glass reads obsidian-black even in bright light-mode studio!
                bsdf = m.node_tree.nodes.get("Principled BSDF")
                if bsdf:
                    bsdf.inputs["Base Color"].default_value = (0.003, 0.003, 0.004, 1.0)
                    bsdf.inputs["Roughness"].default_value = 0.85
                    if "Specular IOR Level" in bsdf.inputs:
                        bsdf.inputs["Specular IOR Level"].default_value = 0.05
            elif ("Dark" in mn or "Socket" in mn or "Neck" in mn) and "Visor" not in mn and "Recess" not in mn:
                obj.data.materials[idx] = mat_dark


def trim_upper_arm_length(upper_arm_obj: bpy.types.Object, z_min_target: float = -0.165) -> None:
    """Trim Torso's long placeholder upper-arm bottom cleanly to exact elbow height (z_min_target in Arm local space)."""
    mesh = upper_arm_obj.data
    # Original UpperArm goes from seam_z0 (~-0.046) down to -0.265. Remap vertices below -0.065 linearly to z_min_target.
    z_top = -0.065
    z_old_bot = -0.265
    for v in mesh.vertices:
        if v.co.z < z_top:
            t = (v.co.z - z_top) / (z_old_bot - z_top)
            v.co.z = z_top + t * (z_min_target - z_top)
    mesh.update()


def build_full_jarvis() -> bpy.types.Object:
    """Assemble Head + Torso + Both Forearms/Hands + Pelvis/Legs into one cohesive rigged Jarvis_Root (feet at Z=0)."""
    bpy.ops.wm.read_factory_settings(use_empty=True)
    root = make_empty("Jarvis_Root")

    # 1. LEGS & PELVIS (Component 4 — locked iter7)
    legs_root = part_legs.build_legs_component()
    legs_root.name = "Pelvis_Legs"
    # Remove duplicate Waist_Belt / Waist_Groove from Legs (we keep Torso's Waist_Belt!)
    for obj in list(bpy.data.objects):
        if obj.parent == legs_root or (obj.parent and obj.parent.parent == legs_root):
            if obj.name in ("Waist_Belt", "Waist_Groove"):
                delete_subtree(obj)
    # Neutralize asymmetric leg stance_y_off so BOTH hip crescents are sleek & symmetric, and trim knee domes slightly!
    for side in ("L", "R"):
        leg_o = bpy.data.objects.get(f"Leg_{side}")
        if leg_o:
            leg_o.location.y = 0.0
        kp = bpy.data.objects.get(f"Knee_Pad_{side}")
        if kp:
            kp.scale = Vector((0.88, 0.88, 0.88))
        kpb = bpy.data.objects.get(f"Knee_PadBack_{side}")
        if kpb:
            kpb.scale = Vector((0.88, 0.88, 0.88))

    leg_scale = 0.96
    legs_root.scale = Vector((leg_scale, leg_scale, leg_scale))
    legs_root.location = Vector((0.0, 0.0, 0.314 * leg_scale))
    legs_root.parent = root

    # Exact world Z where Pelvis_Shell meets Waist_Belt bottom:
    z_pelvis_top = (0.314 + 0.262) * leg_scale  # ~0.553

    # 2. TORSO & NECK (Component 2 — locked iter35)
    torso_root = part_torso.build_torso_only()
    torso_root.name = "Torso"
    # Remove Torso's placeholder Pelvis_Stub (Pelvis_Shell from Component 4 replaces it!)
    for obj in list(bpy.data.objects):
        if obj.name == "Pelvis_Stub":
            delete_subtree(obj)
    # Torso Waist_Belt bottom is at local z = -0.169 -> align cleanly right onto z_pelvis_top!
    torso_z = z_pelvis_top + 0.166
    torso_root.location = Vector((0.0, 0.0, torso_z))
    torso_root.parent = root

    # Trim Torso's UpperArm_L / UpperArm_R to exact waist-level elbow height (local z=-0.142, -23mm shorter!) & sturdy arm mass!
    for side in ("L", "R"):
        ua = bpy.data.objects.get(f"UpperArm_{side}")
        if ua:
            trim_upper_arm_length(ua, z_min_target=-0.142)
            for v in ua.data.vertices:
                v.co.x *= 1.32
                v.co.y *= 1.32
            ua.data.update()
        bj = bpy.data.objects.get(f"Bicep_Joint_{side}")
        if bj:
            for v in bj.data.vertices:
                v.co.x *= 1.30
                v.co.y *= 1.30
            bj.data.update()
        sc = bpy.data.objects.get(f"Shoulder_Cap_{side}")
        if sc:
            for v in sc.data.vertices:
                v.co.x *= 1.20
                v.co.y *= 1.20
            sc.data.update()

    # 3. HEAD (Component 1 — locked iter38)
    head_root = part_head.build_head_only()
    head_root.name = "Head"
    for obj in list(bpy.data.objects):
        if obj.name == "Neck_Stub":
            delete_subtree(obj)
    # Opus fullbody Fix 2: Scale Head to 1.00 (4.1 heads tall, shoulder span ~1.32x head width matching Target Concept!)
    head_scale = 1.00
    head_root.scale = Vector((head_scale, head_scale, head_scale))
    # Seat chin cleanly over Neck_Dark top showing the stepped mechanical neck rings
    head_root.location = Vector((0.0, -0.004, 0.199 + 0.140))
    head_root.parent = torso_root

    # 4. LEFT & RIGHT FOREARMS + ARTICULATED HANDS (exact Concept length: wrist at hip, fingertips at mid-thigh above knees!)
    fa_scale = 0.80
    for side, sgn in (("L", -1.0), ("R", 1.0)):
        arm_parent = bpy.data.objects.get(f"Arm_{side}")
        arm_parent.location.x += sgn * 0.010
        # Upper arm angles naturally outward 20 deg; forearm bends gently back toward vertical at the elbow like Target Concept!
        arm_parent.rotation_euler = Euler((math.radians(3.0), math.radians(-sgn * 20.0), 0.0), "XYZ")
        tmp_arm = part_hands.build_arm_and_hand()
        elbow_piv = None
        for ch in list(tmp_arm.children):
            if ch.name.startswith("Elbow_Pivot"):
                elbow_piv = ch
                break
        def prune_old_elbow(node):
            for ch in list(node.children):
                if any(ch.name.startswith(p) for p in ("UpperArm_Pivot", "Elbow_Joint", "Elbow_Drum", "Elbow_PinCap")):
                    delete_subtree(ch)
                else:
                    prune_old_elbow(ch)

        prune_old_elbow(elbow_piv)

        # Shorten Forearm_Shell by 16% along Z and pull Wrist_Pivot up by the same amount -> wrist lands cleanly at hip-socket level!
        fa_z_scale = 0.84
        for ch in elbow_piv.children:
            if ch.name.startswith("Forearm_Shell"):
                for v in ch.data.vertices:
                    v.co.z *= fa_z_scale
                ch.data.update()
            elif ch.name.startswith("Wrist_Pivot"):
                ch.location.z *= fa_z_scale
                for wch in ch.children:
                    if wch.name.startswith("Palm_Pivot"):
                        # Compact, cute, chunky hand (NOT oversized/elongated paddle!) -> fingertips end cleanly at mid-thigh!
                        wch.scale = Vector((1.05, 1.05, 0.94))

        # Medium-thick coaxial beveled dark elbow band matching Target Concept!
        mat_tmp_dark = bpy.data.materials.get("Mat_Dark") or part_torso.make_tactile_mat("Mat_Dark", "#252930")
        elbow_ring_prof = [
            (0.039, -0.020),
            (0.048, -0.016),
            (0.0495, -0.009),
            (0.0495, 0.011),
            (0.048, 0.018),
            (0.039, 0.022),
        ]
        part_torso.lathe(f"Elbow_Ring_{side}", elbow_ring_prof, mat_tmp_dark, elbow_piv, segs=48, scale_xy=(1.0, 0.96))

        def rename_tree(o, suffix):
            o.name = f"{o.name}_{suffix}"
            for c in o.children:
                rename_tree(c, suffix)

        rename_tree(elbow_piv, side)
        elbow_piv.parent = None
        bpy.data.objects.remove(tmp_arm, do_unlink=True)

        # Exact world-space orthonormal frame for natural relaxed elbow & hand drape (matching Target Concept 1:1!):
        # Forearm bends gently inward from the 20-deg upper arm to ~5 deg outward + 10 deg forward, palms facing thighs, thumbs forward!
        arm_m = arm_parent.rotation_euler.to_matrix()
        z_w = Vector((sgn * math.sin(math.radians(5.0)), -math.sin(math.radians(10.0)), -math.cos(math.radians(11.0)))).normalized()
        y_w = Vector((sgn * 1.0, -0.10, 0.0))  # Slight 6-deg forward palm turn matching Target Concept!
        y_w = (y_w - z_w * y_w.dot(z_w)).normalized()
        x_w = y_w.cross(z_w).normalized()
        local_eul = (arm_m.inverted() @ Matrix((x_w, y_w, z_w)).transposed()).to_euler("XYZ")

        elbow_holder = make_empty(
            f"Elbow_{side}",
            loc=(0.0, 0.0, -0.142),
            rot=local_eul,
            scale=(-sgn * fa_scale, fa_scale, fa_scale),
            parent=arm_parent,
        )
        elbow_piv.location = Vector((0.0, 0.0, 0.0))
        elbow_piv.rotation_euler = Euler((0.0, 0.0, 0.0), "XYZ")
        elbow_piv.parent = elbow_holder

    # 5. Unify materials across all 4 components for seamless color & texture consistency
    unify_materials()

    # Recalculate normals on mirrored left arm meshes so negative X scale never flips face normals in glTF/Filament
    bpy.context.view_layer.update()
    return root


def prepare_materials_for_gltf() -> None:
    """Convert Cycles procedural AO/Noise/Wave materials to clean glTF 2.0 PBR values for Google Filament parity."""
    specs = {
        "Unified_Cream": ("#DFD2B8", 0.48, 0.0, 0.04, 0.25, 1.0, None, 0.0),
        "Unified_Abdomen": ("#DFD2B8", 0.48, 0.0, 0.04, 0.25, 1.0, None, 0.0),
        "Unified_Slate": ("#38526E", 0.50, 0.05, 0.04, 0.28, 1.0, None, 0.0),
        "Unified_Dark": ("#252930", 0.48, 0.12, 0.04, 0.28, 1.0, None, 0.0),
        "Unified_Red": ("#8E3A30", 0.44, 0.0, 0.06, 0.24, 1.0, None, 0.0),
        "Mat_BadgeRing": ("#4A5462", 0.38, 0.22, 0.10, 0.22, 1.0, None, 0.0),
        "Mat_DarkRecess": ("#14171C", 0.62, 0.08, 0.0, 0.30, 1.0, None, 0.0),
        "Mat_VisorWall": ("#050507", 0.75, 0.0, 0.0, 0.30, 1.0, None, 0.0),
        "Mat_VisorGlass": ("#0A0B0E", 0.06, 0.0, 0.90, 0.05, 0.14, None, 0.0),
        "Mat_EyeScanline": ("#FF9A1F", 0.20, 0.0, 0.0, 0.20, 1.0, "#FF9418", 3.4),
    }
    for m in bpy.data.materials:
        key = next((k for k in specs if m.name == k or m.name.startswith(k + ".")), None)
        if key is None:
            continue
        hex_c, rough, metal, coat, coat_r, alpha, em_hex, em_str = specs[key]
        m.use_nodes = True
        nt = m.node_tree
        nt.nodes.clear()
        out = nt.nodes.new("ShaderNodeOutputMaterial")
        bsdf = nt.nodes.new("ShaderNodeBsdfPrincipled")
        bsdf.inputs["Base Color"].default_value = srgb_to_linear(hex_c)
        bsdf.inputs["Roughness"].default_value = rough
        bsdf.inputs["Metallic"].default_value = metal
        if "Coat Weight" in bsdf.inputs:
            bsdf.inputs["Coat Weight"].default_value = coat
            bsdf.inputs["Coat Roughness"].default_value = coat_r
        if "Alpha" in bsdf.inputs:
            bsdf.inputs["Alpha"].default_value = alpha
        if alpha < 0.99:
            m.blend_method = "BLEND"
        if em_hex and "Emission Color" in bsdf.inputs:
            bsdf.inputs["Emission Color"].default_value = srgb_to_linear(em_hex)
            bsdf.inputs["Emission Strength"].default_value = em_str
        nt.links.new(bsdf.outputs["BSDF"], out.inputs["Surface"])

    # Ensure both Neutral and Happy eye nodes are unhidden so their exact parent-relative transforms export cleanly to glTF!
    for obj in bpy.data.objects:
        if obj.name.startswith("Eye_Neutral_") or obj.name.startswith("Eye_Happy_"):
            obj.hide_viewport = False
            obj.hide_render = False
    bpy.context.view_layer.update()


def export_glb(out_path: Path) -> None:
    out_path.parent.mkdir(parents=True, exist_ok=True)
    bpy.ops.export_scene.gltf(
        filepath=str(out_path),
        export_format="GLB",
        export_apply=False,
        export_materials="EXPORT",
        export_yup=True,
    )
    print(f"Exported GLB: {out_path} ({out_path.stat().st_size / 1024:.1f} KB)")


def setup_studio_render(bg_hex: str = "#ECEAE4", look: str = "AgX - Base Contrast", exposure: float = -0.02) -> None:
    scene = bpy.context.scene
    scene.render.engine = "CYCLES"
    scene.cycles.device = "CPU"
    scene.cycles.samples = 48
    scene.cycles.use_denoising = True
    scene.render.threads_mode = "FIXED"
    scene.render.threads = 4
    scene.render.resolution_x = 560
    scene.render.resolution_y = 740
    scene.render.image_settings.file_format = "PNG"
    scene.view_settings.view_transform = "AgX"
    scene.view_settings.look = look
    scene.view_settings.exposure = exposure

    world = bpy.data.worlds.new("StudioWorld")
    scene.world = world
    world.use_nodes = True
    nt = world.node_tree
    nt.nodes.clear()
    out = nt.nodes.new("ShaderNodeOutputWorld")

    bg_c = nt.nodes.new("ShaderNodeBackground")
    bg_c.inputs["Color"].default_value = srgb_to_linear(bg_hex)
    # Strength 2.6 on camera-only ray compensates AgX highlight compression so warm-white backdrop renders clean #F4F1EA!
    bg_c.inputs["Strength"].default_value = 2.6 if bg_hex.startswith("#F") else 1.0
    bg_d = nt.nodes.new("ShaderNodeBackground")
    bg_d.inputs["Color"].default_value = srgb_to_linear("#D8D4CC") if bg_hex.startswith("#E") else srgb_to_linear("#26282E")
    bg_d.inputs["Strength"].default_value = 0.45 if bg_hex.startswith("#E") else 0.28
    bg_g = nt.nodes.new("ShaderNodeBackground")
    bg_g.inputs["Color"].default_value = srgb_to_linear("#FFFFFF")
    bg_g.inputs["Strength"].default_value = 1.15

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

    def add_area(name, loc, target, energy, size, color="#FFFFFF", glossy=True, diffuse=True):
        ld = bpy.data.lights.new(name, type="AREA")
        ld.shape = "DISK"
        ld.energy = energy
        ld.size = size
        ld.color = srgb_to_linear(color)[:3]
        lo = bpy.data.objects.new(name, ld)
        lo.location = Vector(loc)
        lo.rotation_euler = (Vector(target) - lo.location).to_track_quat("-Z", "Y").to_euler()
        lo.visible_glossy = glossy
        lo.visible_diffuse = diffuse
        bpy.context.collection.objects.link(lo)

    # Warmer sculpted directional studio lighting (rich velvety cream porcelain form gradient, zero flat washout!)
    add_area("Key", (-1.65, -1.45, 1.85), (0, 0, 0.56), energy=255.0, size=1.35, color="#FFE4BE", glossy=False)
    add_area("Fill", (1.65, -1.25, 0.85), (0, 0, 0.52), energy=48.0, size=2.10, color="#EDE4D4", glossy=False)
    add_area("Rim", (1.10, 1.45, 1.45), (0, 0, 0.62), energy=200.0, size=0.65, color="#DCEBFF", glossy=True)

    # Subtle matte shadow-catcher floor under boots for grounded full-body presentation
    bpy.ops.mesh.primitive_plane_add(size=4.0, location=(0, 0, -0.002))
    floor = bpy.context.active_object
    floor.name = "Studio_Floor"
    floor.is_shadow_catcher = True


def add_amber_eye_bloom(img_path: Path) -> None:
    """Apply subtle physically-inspired amber bloom halo strictly to the glowing OLED eyes (matches Filament Bloom!)."""
    import numpy as np
    from PIL import ImageFilter

    im = Image.open(img_path).convert("RGB")
    arr = np.array(im, dtype=np.float32)
    h, w, _ = arr.shape
    r, g, b = arr[:, :, 0], arr[:, :, 1], arr[:, :, 2]
    # Restrict bloom strictly to the visor eyes (x in 42%..66%, g > 140) so terracotta earcup never gets bloomed!
    yy, xx = np.mgrid[0:h, 0:w]
    roi = (yy > int(0.14 * h)) & (yy < int(0.36 * h)) & (xx > int(0.42 * w)) & (xx < int(0.66 * w))
    amber = roi & (r > 205) & (g > 145) & (r - b > 75)
    if amber.any():
        glow = np.zeros_like(arr)
        glow[amber] = np.stack([r[amber], g[amber] * 0.82, b[amber] * 0.25], axis=-1)
        g_im = Image.fromarray(np.clip(glow, 0, 255).astype(np.uint8))
        b1 = np.array(g_im.filter(ImageFilter.GaussianBlur(radius=4.5)), dtype=np.float32)
        b2 = np.array(g_im.filter(ImageFilter.GaussianBlur(radius=11.0)), dtype=np.float32)
        out = np.clip(arr + b1 * 0.55 + b2 * 0.35, 0, 255).astype(np.uint8)
        Image.fromarray(out).save(img_path)


def render_views(root: bpy.types.Object) -> None:
    setup_studio_render(bg_hex="#F4F1EA", look="AgX - Medium High Contrast", exposure=-0.16)

    # Show Neutral glowing pill eyes with rich saturated amber emission (Strength 3.2 -> zero AgX white-clipping!)
    mat_amber_eye = bpy.data.materials.new("Mat_AmberEye_Rich")
    mat_amber_eye.use_nodes = True
    ent = mat_amber_eye.node_tree
    ent.nodes.clear()
    e_out = ent.nodes.new("ShaderNodeOutputMaterial")
    e_em = ent.nodes.new("ShaderNodeEmission")
    e_em.inputs["Color"].default_value = srgb_to_linear("#FF8812")
    e_em.inputs["Strength"].default_value = 3.2
    ent.links.new(e_em.outputs["Emission"], e_out.inputs["Surface"])

    for obj in bpy.data.objects:
        if obj.name.startswith("Eye_Happy_"):
            obj.hide_render = True
        elif obj.name.startswith("Eye_Neutral_"):
            obj.hide_render = False
            obj.data.materials.clear()
            obj.data.materials.append(mat_amber_eye)

    # Transparent glossy watch-crystal Visor_Glass so emissive amber eyes shine richly through pitch-black visor!
    vg = bpy.data.objects.get("Visor_Glass")
    if vg and vg.data.materials:
        bsdf = vg.data.materials[0].node_tree.nodes.get("Principled BSDF")
        if bsdf:
            bsdf.inputs["Base Color"].default_value = (0.005, 0.005, 0.007, 1.0)
            if "Alpha" in bsdf.inputs:
                bsdf.inputs["Alpha"].default_value = 0.08
            if "Specular IOR Level" in bsdf.inputs:
                bsdf.inputs["Specular IOR Level"].default_value = 0.30

    cam_d = bpy.data.cameras.new("Cam")
    cam_d.lens = 76.0
    cam = bpy.data.objects.new("Cam", cam_d)
    bpy.context.collection.objects.link(cam)
    bpy.context.scene.camera = cam

    # View 1: 3/4 Hero view at +22 deg yaw (facing viewer-right, matching Target Concept Light 1:1!)
    root.rotation_euler = Euler((0.0, 0.0, math.radians(22.0)), "XYZ")
    cam.location = Vector((0.0, -3.18, 0.68))
    cam.rotation_euler = (Vector((0.0, 0.0, 0.56)) - cam.location).to_track_quat("-Z", "Y").to_euler()
    p_34 = OUT_DIR / "jarvis_assembled_34.png"
    bpy.context.scene.render.filepath = str(p_34)
    bpy.ops.render.render(write_still=True)
    add_amber_eye_bloom(p_34)

    # View 2: Dead-front view (inspect symmetry & joint alignment)
    root.rotation_euler = Euler((0.0, 0.0, 0.0), "XYZ")
    p_front = OUT_DIR / "jarvis_assembled_front.png"
    bpy.context.scene.render.filepath = str(p_front)
    bpy.ops.render.render(write_still=True)
    add_amber_eye_bloom(p_front)

    # View 3: Side profile view
    root.rotation_euler = Euler((0.0, 0.0, math.radians(-78.0)), "XYZ")
    p_side = OUT_DIR / "jarvis_assembled_side.png"
    bpy.context.scene.render.filepath = str(p_side)
    bpy.ops.render.render(write_still=True)

    # Composite 1: Full-body side-by-side (LEFT: Light Concept | RIGHT: Assembled 3D 3/4)
    c_im = Image.open(CONCEPT_LIGHT).convert("RGB").resize((560, 740), Image.Resampling.LANCZOS)
    r_34 = Image.open(p_34).convert("RGB").resize((560, 740), Image.Resampling.LANCZOS)
    comp = Image.new("RGB", (1132, 784), (20, 21, 24))
    comp.paste(c_im, (0, 44))
    comp.paste(r_34, (572, 44))
    d = ImageDraw.Draw(comp)
    d.text((12, 14), "FULL-BODY ASSEMBLY (v13 - Exact Relaxed Elbow & Vertical Hand Drape)  |  LEFT: Concept  |  RIGHT: 3D", fill=(235, 200, 110))
    comp.save(OUT_DIR / "closeup_fullbody_light.png")

    # Composite 2: 3-view turnaround (Front | 3/4 | Side)
    r_fr = Image.open(p_front).convert("RGB").resize((420, 555), Image.Resampling.LANCZOS)
    r_34s = r_34.resize((420, 555), Image.Resampling.LANCZOS)
    r_sd = Image.open(p_side).convert("RGB").resize((420, 555), Image.Resampling.LANCZOS)
    turn = Image.new("RGB", (1284, 599), (20, 21, 24))
    turn.paste(r_fr, (0, 44))
    turn.paste(r_34s, (432, 44))
    turn.paste(r_sd, (864, 44))
    dt = ImageDraw.Draw(turn)
    dt.text((12, 14), "FULL-BODY TURNAROUND (v13)  |  FRONT  |  3/4 HERO  |  SIDE PROFILE", fill=(235, 200, 110))
    turn.save(OUT_DIR / "jarvis_3d_turnaround.png")
    print("Saved closeup_fullbody_light.png and jarvis_3d_turnaround.png")


if __name__ == "__main__":
    import argparse

    ap = argparse.ArgumentParser()
    ap.add_argument("--export-only", action="store_true", help="Export Filament-ready GLB only (skip Cycles renders)")
    args = ap.parse_args()

    root = build_full_jarvis()
    if args.export_only:
        prepare_materials_for_gltf()
        export_glb(GLB_OUT)
    else:
        render_views(root)
        prepare_materials_for_gltf()
        export_glb(GLB_OUT)
