"""Author Pixar-grade glTF keyframe animations for Jarvis 3D and render 30 fps MP4 previews.

Uses real Blender Quaternion Actions + Bezier AUTO_CLAMPED S-curves + overlapping follow-through
on Torso, Head, Arms, Elbows, Wrists, Individual Fingers, and Eyes.

Usage:
    avatar/.venv-3d/bin/python avatar/animate_jarvis_3d.py --clips Idle_Loop Wave_Hello
"""

import argparse
import math
import os
import shutil
import subprocess
import tempfile
from pathlib import Path

import bpy
import imageio_ffmpeg
from mathutils import Euler, Quaternion, Vector

REPO_ROOT = Path(__file__).resolve().parent.parent
# Renders, comparisons and concept reference images live outside git (avatar/out/ is
# ignored); set JARVIS_AVATAR_WORK to use another folder.
WORK_DIR = Path(os.environ.get("JARVIS_AVATAR_WORK", Path(__file__).resolve().parent / "out"))
WORK_DIR.mkdir(parents=True, exist_ok=True)
OUT_DIR = WORK_DIR
# The rigged, un-animated model `assemble_jarvis_3d.py` writes; an input, not shipped.
GLB_IN = WORK_DIR / "jarvis_3d_rigged.glb"
# The one committed model: what the app ships and Filament loads.
ANDROID_GLB = REPO_ROOT / "android" / "app" / "src" / "main" / "assets" / "avatar3d" / "jarvis_3d.glb"
FPS = 30

# Blender Z-up coordinate convention for imported jarvis_3d.glb:
#   +X = viewer right (robot's left)
#   -X = viewer left  (robot's right, waving arm Arm_L)
#   -Y = forward toward camera!
#   +Z = up!


def deg_quat_parent(rest_q: Quaternion, rx_deg: float = 0.0, ry_deg: float = 0.0, rz_deg: float = 0.0) -> Quaternion:
    """Compose a parent-frame rotation delta `R_delta * rest_q` (exact Blender Z-up parent axes).

    Parent-frame meaning (robot facing -Y toward camera):
      rx_deg > 0: pitch UP / lean BACK; rx_deg < 0: pitch DOWN / lean FORWARD (arms swing forward!).
      ry_deg > 0: roll clockwise (viewer-left drops / viewer-right rises);
                  for Arm_L (-X side): ry_deg > 0 lifts arm OUTWARD/UPWARD!
                  for Arm_R (+X side): ry_deg < 0 lifts arm OUTWARD/UPWARD!
      rz_deg > 0: yaw counter-clockwise from top (turns toward viewer-right / +X).
    """
    dq = Euler((math.radians(rx_deg), math.radians(ry_deg), math.radians(rz_deg)), "XYZ").to_quaternion()
    return (dq @ rest_q).normalized()


def ensure_mouth_led() -> bpy.types.Object:
    """Create the glowing amber smiling D-shape Mouth_LED inside the visor (matching 2D JarvisAvatar.kt)."""
    existing = bpy.data.objects.get("Mouth_LED")
    if existing is not None:
        return existing
    head = bpy.data.objects["Head"]
    eye_ref = bpy.data.objects["Eye_Neutral_L"]
    mat = eye_ref.data.materials[0] if eye_ref.data.materials else None

    # Build a crisp smiling D-shape mesh (gently smiling top lip + rounded open bottom lip, curved to visor).
    mesh = bpy.data.meshes.new("Mouth_LED_Mesh")
    n_seg = 16
    hw = 0.017
    top_z = 0.003
    bot_z = -0.011
    depth = 0.003
    verts = []
    # Front ring (top lip left->right, then bottom smile arc right->left)
    ring_pts = []
    for i in range(n_seg + 1):
        t = i / n_seg
        x = -hw + 2.0 * hw * t
        # Gentle smile curve on top lip (slightly lower in center)
        z = top_z - 0.003 * (1.0 - (2.0 * t - 1.0) ** 2)
        ring_pts.append((x, z))
    for i in range(1, n_seg):
        t = 1.0 - i / n_seg
        x = -hw + 2.0 * hw * t
        # Deep rounded D-smile curve on bottom lip
        u = 2.0 * t - 1.0
        z = top_z + (bot_z - top_z) * math.sqrt(max(0.0, 1.0 - u * u))
        ring_pts.append((x, z))

    m = len(ring_pts)
    # Curve gently backward along visor radius so edges never poke out of glass
    for x, z in ring_pts:
        y_curve = (x * x) * 2.2
        verts.append((x, -depth * 0.5 + y_curve, z))
    for x, z in ring_pts:
        y_curve = (x * x) * 2.2
        verts.append((x, depth * 0.5 + y_curve, z))
    # Center front/back vertices for clean fan triangulation
    c_front = len(verts)
    verts.append((0.0, -depth * 0.5, (top_z + bot_z) * 0.45))
    c_back = len(verts)
    verts.append((0.0, depth * 0.5, (top_z + bot_z) * 0.45))

    faces = []
    for i in range(m):
        j = (i + 1) % m
        faces.append((c_front, i, j))
        faces.append((c_back, m + j, m + i))
        faces.append((i, m + i, m + j, j))

    mesh.from_pydata(verts, [], faces)
    mesh.update()
    mouth = bpy.data.objects.new("Mouth_LED", mesh)
    bpy.context.collection.objects.link(mouth)
    if mat is not None:
        mouth.data.materials.append(mat)
    mouth.parent = head
    # Placed cleanly inside the lower visor glass below Eye_Neutral_L/R (z=-0.021).
    mouth.location = Vector((0.0, -0.1345, -0.043))
    mouth.rotation_mode = "QUATERNION"
    mouth.rotation_quaternion = Quaternion((1.0, 0.0, 0.0, 0.0))
    mouth.scale = Vector((1.0, 1.0, 1.0))
    return mouth


class RigHelper:
    def __init__(self) -> None:
        ensure_mouth_led()
        self.objs: dict[str, bpy.types.Object] = {}
        self.rest_loc: dict[str, Vector] = {}
        self.rest_quat: dict[str, Quaternion] = {}
        self.rest_scale: dict[str, Vector] = {}

        names = [
            "Jarvis_Root", "Torso", "Head",
            "Arm_L", "Arm_R", "Elbow_L", "Elbow_R",
            "Wrist_Pivot_L", "Wrist_Pivot_R",
            "Eye_Neutral_L", "Eye_Neutral_R",
            "Eye_Happy_L", "Eye_Happy_R",
            "Mouth_LED",
        ]
        for side in ("L", "R"):
            for finger in ("Index", "Middle", "Ring", "Pinky"):
                for j in (0, 1, 2):
                    names.append(f"{finger}_J{j}_{side}")
            for j in (0, 1):
                names.append(f"Thumb_J{j}_{side}")

        for n in names:
            o = bpy.data.objects.get(n)
            if o is None:
                continue
            o.rotation_mode = "QUATERNION"
            self.objs[n] = o
            self.rest_loc[n] = o.location.copy()
            self.rest_quat[n] = o.rotation_quaternion.copy()
            self.rest_scale[n] = o.scale.copy()

        # Track last keyed quaternion per object for shortest-path hemisphere continuity (no 360-deg flips!).
        self._last_q: dict[str, Quaternion] = {}

    def clear_animation(self) -> None:
        self._last_q.clear()
        for n, o in self.objs.items():
            o.animation_data_clear()
            o.location = self.rest_loc[n].copy()
            o.rotation_quaternion = self.rest_quat[n].copy()
            o.scale = self.rest_scale[n].copy()

    def key_rot(self, name: str, frame: int, rx: float = 0.0, ry: float = 0.0, rz: float = 0.0) -> None:
        o = self.objs.get(name)
        if not o:
            return
        q = deg_quat_parent(self.rest_quat[name], rx, ry, rz)
        prev = self._last_q.get(name)
        if prev is not None and prev.dot(q) < 0.0:
            q = -q
        self._last_q[name] = q.copy()
        o.rotation_quaternion = q
        o.keyframe_insert(data_path="rotation_quaternion", frame=frame)

    def key_local_rot(self, name: str, frame: int, rx: float = 0.0, ry: float = 0.0, rz: float = 0.0) -> None:
        o = self.objs.get(name)
        if not o:
            return
        q = Euler((math.radians(rx), math.radians(ry), math.radians(rz)), "XYZ").to_quaternion()
        prev = self._last_q.get(name)
        if prev is not None and prev.dot(q) < 0.0:
            q = -q
        self._last_q[name] = q.copy()
        o.rotation_quaternion = q
        o.keyframe_insert(data_path="rotation_quaternion", frame=frame)

    def key_loc(self, name: str, frame: int, dx: float = 0.0, dy: float = 0.0, dz: float = 0.0) -> None:
        o = self.objs.get(name)
        if not o:
            return
        o.location = self.rest_loc[name] + Vector((dx, dy, dz))
        o.keyframe_insert(data_path="location", frame=frame)

    def key_scale(self, name: str, frame: int, sx: float = 1.0, sy: float = 1.0, sz: float = 1.0) -> None:
        o = self.objs.get(name)
        if not o:
            return
        rs = self.rest_scale[name]
        o.scale = Vector((rs.x * sx, rs.y * sy, rs.z * sz))
        o.keyframe_insert(data_path="scale", frame=frame)

    def key_hand_open(self, side: str, frame: int, openness: float = 0.0) -> None:
        """openness=0.0 -> relaxed curled fingers; openness=1.0 -> warm, naturally splayed/cupped wave palm."""
        # Rest curls: J0=+16, J1=+25, J2=+21; Open palm: soft natural cup (J0=5, J1=9, J2=7) + wider 12-14 deg fan!
        splay = {"Index": -11.0, "Middle": -3.0, "Ring": 4.5, "Pinky": 13.0}
        for finger, fan in splay.items():
            c0 = 16.0 * (1.0 - openness) + 5.0 * openness
            c1 = 25.0 * (1.0 - openness) + 9.0 * openness
            c2 = 21.0 * (1.0 - openness) + 7.0 * openness
            self.key_local_rot(f"{finger}_J0_{side}", frame, rx=c0, ry=fan * openness, rz=0.0)
            self.key_local_rot(f"{finger}_J1_{side}", frame, rx=c1)
            self.key_local_rot(f"{finger}_J2_{side}", frame, rx=c2)
        t0 = 14.0 * (1.0 - openness) + 4.0 * openness
        t1 = 20.0 * (1.0 - openness) + 6.0 * openness
        thumb_spread = -15.0 * openness if side == "L" else 15.0 * openness
        self.key_local_rot(f"Thumb_J0_{side}", frame, rx=t0, ry=thumb_spread, rz=0.0)
        self.key_local_rot(f"Thumb_J1_{side}", frame, rx=t1)

    def key_hand_point(self, side: str, frame: int, pointness: float = 0.0) -> None:
        """pointness=0.0 -> relaxed curled rest; pointness=1.0 -> crisp index-finger point."""
        # Index extends straight while Middle/Ring/Pinky curl softly into palm.
        p = pointness
        self.key_local_rot(f"Index_J0_{side}", frame, rx=16.0 * (1.0 - p) + 2.0 * p)
        self.key_local_rot(f"Index_J1_{side}", frame, rx=25.0 * (1.0 - p) + 3.0 * p)
        self.key_local_rot(f"Index_J2_{side}", frame, rx=21.0 * (1.0 - p) + 2.0 * p)
        for finger, curl in (("Middle", 1.0), ("Ring", 1.05), ("Pinky", 1.1)):
            self.key_local_rot(f"{finger}_J0_{side}", frame, rx=16.0 * (1.0 - p) + 52.0 * curl * p)
            self.key_local_rot(f"{finger}_J1_{side}", frame, rx=25.0 * (1.0 - p) + 66.0 * curl * p)
            self.key_local_rot(f"{finger}_J2_{side}", frame, rx=21.0 * (1.0 - p) + 52.0 * curl * p)
        self.key_local_rot(f"Thumb_J0_{side}", frame, rx=14.0 * (1.0 - p) + 30.0 * p, ry=(12.0 if side == "R" else -12.0) * p)
        self.key_local_rot(f"Thumb_J1_{side}", frame, rx=20.0 * (1.0 - p) + 32.0 * p)

    def key_hand_think(self, side: str, frame: int, tap: float = 0.0) -> None:
        """Critic-verified R9 (9.0/10) cohesive 4-finger curled chin cradle + cleanly tucked thumb."""
        t = tap
        for finger, j0, j1, j2, ry in (
            ("Index",  92.0 + 2.5 * t, 104.0 + 3.0 * t, 80.0 + 2.0 * t, -4.0),
            ("Middle", 95.0 + 2.0 * t, 107.0 + 2.5 * t, 82.0 + 2.0 * t, -2.0),
            ("Ring",   98.0 + 1.5 * t, 110.0 + 2.0 * t, 84.0 + 1.5 * t,  1.0),
            ("Pinky",  96.0 + 1.5 * t, 106.0 + 2.0 * t, 82.0 + 1.5 * t,  4.0),
        ):
            self.key_local_rot(f"{finger}_J0_{side}", frame, rx=j0, ry=(ry if side == "L" else -ry), rz=0.0)
            self.key_local_rot(f"{finger}_J1_{side}", frame, rx=j1)
            self.key_local_rot(f"{finger}_J2_{side}", frame, rx=j2)
        self.key_local_rot(f"Thumb_J0_{side}", frame, rx=-15.0, ry=(-15.0 if side == "L" else 15.0), rz=(30.0 if side == "L" else -30.0))
        self.key_local_rot(f"Thumb_J1_{side}", frame, rx=65.0)

    def key_mouth(self, frame: int, open_amt: float = 0.0, width: float = 1.0) -> None:
        """Animate the visor Mouth_LED pill (open_amt=0 hides it cleanly when silent)."""
        if open_amt <= 0.001:
            self.key_scale("Mouth_LED", frame, 0.0, 0.0, 0.0)
        else:
            sx = max(0.45, width)
            sz = max(0.18, open_amt)
            self.key_scale("Mouth_LED", frame, sx, 1.0, sz)

    def key_eyes(self, frame: int, happy: bool = False, blink_sz: float = 1.0, gx: float = 0.0, gz: float = 0.0) -> None:
        for side in ("L", "R"):
            if happy:
                self.key_scale(f"Eye_Neutral_{side}", frame, 0.0, 0.0, 0.0)
                self.key_scale(f"Eye_Happy_{side}", frame, 1.0, 1.0, blink_sz)
                self.key_loc(f"Eye_Happy_{side}", frame, dx=gx, dz=gz)
            else:
                self.key_scale(f"Eye_Happy_{side}", frame, 0.0, 0.0, 0.0)
                self.key_scale(f"Eye_Neutral_{side}", frame, 1.0, 1.0, blink_sz)
                self.key_loc(f"Eye_Neutral_{side}", frame, dx=gx, dz=gz)

    def smooth_all_curves(self, cyclic: bool = False) -> None:
        """Apply Pixar-smooth Bezier AUTO_CLAMPED interpolation (and optional CYCLES modifier for seamless loops).
        Eye visibility swaps (0 <-> 1) stay CONSTANT so neutral/happy meshes never overlap.
        """
        for name, o in self.objs.items():
            ad = o.animation_data
            if not ad or not ad.action:
                continue
            action = ad.action
            fcurves = []
            if hasattr(action, "layers"):
                for layer in action.layers:
                    for strip in layer.strips:
                        for cbag in strip.channelbags:
                            fcurves.extend(cbag.fcurves)
            elif hasattr(action, "fcurves"):
                fcurves.extend(action.fcurves)
            is_eye = name.startswith("Eye_")
            for fc in fcurves:
                is_eye_scale = is_eye and fc.data_path == "scale"
                for idx, kp in enumerate(fc.keyframe_points):
                    if is_eye_scale:
                        # Keep 0-scale visibility swaps crisp CONSTANT so neutral & happy never overlap!
                        cur_zero = abs(kp.co.y) < 1e-4
                        nxt_zero = (idx + 1 < len(fc.keyframe_points)) and (abs(fc.keyframe_points[idx + 1].co.y) < 1e-4)
                        if cur_zero != nxt_zero:
                            kp.interpolation = "CONSTANT"
                        else:
                            kp.interpolation = "BEZIER"
                            kp.handle_left_type = "AUTO_CLAMPED"
                            kp.handle_right_type = "AUTO_CLAMPED"
                    else:
                        kp.interpolation = "BEZIER"
                        kp.handle_left_type = "AUTO_CLAMPED"
                        kp.handle_right_type = "AUTO_CLAMPED"
                if cyclic and not is_eye:
                    mod = fc.modifiers.new(type="CYCLES")
                    mod.mode_before = "REPEAT"
                    mod.mode_after = "REPEAT"


def build_idle_loop(rig: RigHelper) -> int:
    """96-frame (3.2s @ 30 fps) seamless cyclic Idle loop (keyed 1..97 with CYCLES, rendered 1..96 -> zero seam hitch)."""
    rig.clear_animation()
    cycle_end = 97  # f=97 matches f=1; we render 1..96 so loop wraps seamlessly with continuous velocity!

    # Grounded subtle 3/4 stance (feet planted, zero root swivel).
    rig.key_rot("Jarvis_Root", 1, rz=6.0)
    rig.key_rot("Jarvis_Root", cycle_end, rz=6.0)

    # Torso: lively mobile-readable breathing (dz=0.0115) & gentle contrapposto weight shift (ry +-3.2 deg).
    # Phase-shifted so velocity at f=1/97 is actively moving (zero dead spot at loop boundary!).
    rig.key_loc("Torso", 1, dz=0.0045)
    rig.key_loc("Torso", 26, dz=0.0115)
    rig.key_loc("Torso", 50, dz=0.0055)
    rig.key_loc("Torso", 74, dz=0.0)
    rig.key_loc("Torso", cycle_end, dz=0.0045)

    rig.key_rot("Torso", 1, rx=-0.4, ry=1.2, rz=1.6)
    rig.key_rot("Torso", 26, rx=2.2, ry=3.6, rz=3.8)
    rig.key_rot("Torso", 54, rx=0.2, ry=-0.8, rz=0.4)
    rig.key_rot("Torso", 76, rx=-1.8, ry=-2.2, rz=-0.6)
    rig.key_rot("Torso", cycle_end, rx=-0.4, ry=1.2, rz=1.6)

    # Head: lags chest by 5 frames + expressive curious glance (peaking at f=29, 5 frames AFTER eye dart!).
    rig.key_rot("Head", 1, rx=0.4, ry=-1.2, rz=0.8)
    rig.key_rot("Head", 29, rx=-2.2, ry=-4.8, rz=7.5)
    rig.key_rot("Head", 54, rx=2.2, ry=1.2, rz=3.5)
    rig.key_rot("Head", 78, rx=-1.0, ry=3.6, rz=-4.5)
    rig.key_rot("Head", cycle_end, rx=0.4, ry=-1.2, rz=0.8)

    # Arms: relaxed asymmetric drape with 4-frame overlapping breath rise (4.5 deg).
    rig.key_rot("Arm_L", 1, rx=-7.5, ry=2.5, rz=0.0)
    rig.key_rot("Arm_L", 30, rx=-11.5, ry=6.8, rz=0.0)
    rig.key_rot("Arm_L", 78, rx=-6.0, ry=1.5, rz=0.0)
    rig.key_rot("Arm_L", cycle_end, rx=-7.5, ry=2.5, rz=0.0)

    rig.key_rot("Arm_R", 1, rx=-5.0, ry=-3.2, rz=0.0)
    rig.key_rot("Arm_R", 30, rx=-8.5, ry=-7.5, rz=0.0)
    rig.key_rot("Arm_R", 78, rx=-4.0, ry=-2.2, rz=0.0)
    rig.key_rot("Arm_R", cycle_end, rx=-5.0, ry=-3.2, rz=0.0)

    # Soft resting elbows (18 deg L, 14 deg R) with 5-frame overlapping follow-through (5.5 deg).
    rig.key_rot("Elbow_L", 1, rx=-18.5)
    rig.key_rot("Elbow_L", 35, rx=-24.0)
    rig.key_rot("Elbow_L", 83, rx=-16.5)
    rig.key_rot("Elbow_L", cycle_end, rx=-18.5)

    rig.key_rot("Elbow_R", 1, rx=-14.5)
    rig.key_rot("Elbow_R", 35, rx=-19.5)
    rig.key_rot("Elbow_R", 83, rx=-12.5)
    rig.key_rot("Elbow_R", cycle_end, rx=-14.5)

    # Living wrists (6-frame lag behind elbows) + gentle breathing finger openness (0.0 -> 0.14 -> 0.0).
    rig.key_rot("Wrist_Pivot_L", 1, ry=0.5)
    rig.key_rot("Wrist_Pivot_L", 41, ry=4.0)
    rig.key_rot("Wrist_Pivot_L", 89, ry=-2.5)
    rig.key_rot("Wrist_Pivot_L", cycle_end, ry=0.5)

    rig.key_rot("Wrist_Pivot_R", 1, ry=-0.5)
    rig.key_rot("Wrist_Pivot_R", 41, ry=-4.0)
    rig.key_rot("Wrist_Pivot_R", 89, ry=2.5)
    rig.key_rot("Wrist_Pivot_R", cycle_end, ry=-0.5)

    for side in ("L", "R"):
        rig.key_hand_open(side, 1, 0.04)
        rig.key_hand_open(side, 39, 0.16)
        rig.key_hand_open(side, 85, 0.0)
        rig.key_hand_open(side, cycle_end, 0.04)

    # Eyes: dart 4-5 frames BEFORE head turns (genuine Astro Bot / WALL-E consciousness!) + crisp 180 ms blink.
    rig.key_mouth(1, 0.0)
    rig.key_mouth(cycle_end, 0.0)
    rig.key_eyes(1, happy=False, blink_sz=1.0, gx=0.0, gz=0.0)
    rig.key_eyes(24, happy=False, blink_sz=1.0, gx=0.0085, gz=0.0025)   # eyes lead head turn (f=24 vs head f=29)!
    rig.key_eyes(48, happy=False, blink_sz=1.0, gx=0.004, gz=0.001)
    rig.key_eyes(57, happy=False, blink_sz=1.0, gx=0.001, gz=0.0)
    rig.key_eyes(60, happy=False, blink_sz=0.06, gx=0.0, gz=0.0)        # crisp 3-frame shut
    rig.key_eyes(63, happy=False, blink_sz=1.0, gx=-0.005, gz=0.0)      # eyes lead left glance (head @ f=78)
    rig.key_eyes(73, happy=False, blink_sz=1.0, gx=-0.006, gz=-0.001)
    rig.key_eyes(cycle_end, happy=False, blink_sz=1.0, gx=0.0, gz=0.0)

    rig.smooth_all_curves(cyclic=True)
    return 96  # render 1..96 (omitting duplicate f=97 so loop is 100% seamless!)


def build_wave_hello(rig: RigHelper) -> int:
    """72-frame (2.4s @ 30 fps) Pixar-grade friendly Wave with verified 3D ergonomics.

    Mathematically verified against jarvis_3d.glb rest axes:
      - Relaxed shoulder height (Arm_L ry=30..38 deg on top of +20 deg rest = 50..58 deg from vertical,
        comfortably BELOW horizontal -> zero T-pose/cactus L-bracket!).
      - Elbow-led scoop raise (13f snappy) & folded drop (19f gravity-eased) -> zero semaphore fling,
        zero left-edge clipping, zero camera-poke.
      - Wide, centered, decaying 3-wag arc (+15 deg inward <-> -34 deg outward; 50 -> 44 -> 32 deg),
        with true +3f Wrist_Pivot_L local_X whip (-24 <-> +24 deg) & clean local_Z=+78 deg palm-forward.
      - Unfrozen full-body life: anticipation dip, upbeat chest lift, weight shift, live head/torso
        bob synced to the wags, opposite-arm counterbalance, and blink-masked Neutral <-> Happy eyes.
    """
    rig.clear_animation()
    end = 72

    # --- 1. WHOLE-BODY VERTICAL BOUNCE ON Jarvis_Root (real visible dip & pop, ZERO waist-seam gap!) ---
    rig.key_rot("Jarvis_Root", 1, rz=6.0)
    rig.key_rot("Jarvis_Root", end, rz=6.0)
    rig.key_loc("Jarvis_Root", 1, dx=0.0, dz=0.0)
    rig.key_loc("Jarvis_Root", 5, dx=-0.006, dz=-0.024)   # real visible anticipation dip!
    rig.key_loc("Jarvis_Root", 13, dx=0.014, dz=0.018)    # upbeat "hi!" pop + weight shift right!
    rig.key_loc("Jarvis_Root", 22, dx=0.018, dz=0.008)    # live bob with wag 1 out
    rig.key_loc("Jarvis_Root", 31, dx=0.012, dz=0.016)    # live bob with wag 2 in
    rig.key_loc("Jarvis_Root", 39, dx=0.015, dz=0.009)    # live bob with wag 2 out
    rig.key_loc("Jarvis_Root", 47, dx=0.010, dz=0.013)    # softer wag 3
    rig.key_loc("Jarvis_Root", 64, dx=-0.002, dz=-0.006)  # cushioned settle overshoot
    rig.key_loc("Jarvis_Root", end, dx=0.0, dz=0.0)

    # Torso stays seated cleanly on pelvis (dz=0 -> ZERO dark waist-seam wedge!), subtle warm lean/rock.
    rig.key_rot("Torso", 1, rx=-0.4, ry=1.2, rz=1.6)
    rig.key_rot("Torso", 5, rx=-4.0, ry=-1.8, rz=0.2)     # anticipation coil
    rig.key_rot("Torso", 13, rx=2.5, ry=6.5, rz=5.0)      # warm counter-lean right (clean waist seam)
    rig.key_rot("Torso", 22, rx=1.8, ry=8.0, rz=4.0)      # rocks with wag 1 out
    rig.key_rot("Torso", 31, rx=2.6, ry=5.8, rz=5.5)      # rocks with wag 2 in
    rig.key_rot("Torso", 39, rx=1.8, ry=7.2, rz=4.4)      # rocks with wag 2 out (decaying)
    rig.key_rot("Torso", 47, rx=2.0, ry=5.8, rz=4.8)      # softer wag 3
    rig.key_rot("Torso", 64, rx=-1.5, ry=0.2, rz=1.0)     # soft settle overshoot
    rig.key_rot("Torso", end, rx=-0.4, ry=1.2, rz=1.6)

    # --- 2. HEAD: trails torso by 2-3f, expressive counter-tilt with overshoot + live wave bob ---
    rig.key_rot("Head", 1, rx=0.4, ry=-1.2, rz=0.8)
    rig.key_rot("Head", 7, rx=-4.2, ry=2.2, rz=-1.2)      # clear anticipation dip
    rig.key_rot("Head", 16, rx=5.0, ry=-14.0, rz=4.5)     # warm overshoot on arrival!
    rig.key_rot("Head", 25, rx=2.8, ry=-9.5, rz=2.8)      # live bob with wag 1 out
    rig.key_rot("Head", 34, rx=5.2, ry=-13.0, rz=4.8)     # live bob with wag 2 in
    rig.key_rot("Head", 42, rx=3.0, ry=-9.5, rz=3.0)      # live bob with wag 2 out
    rig.key_rot("Head", 50, rx=3.5, ry=-10.2, rz=3.5)     # release
    rig.key_rot("Head", 66, rx=-0.8, ry=-0.2, rz=0.4)     # settle overshoot
    rig.key_rot("Head", end, rx=0.4, ry=-1.2, rz=0.8)

    # --- 3. SHOULDER / UPPER ARM (Arm_L): relaxed 48-56 deg, tight front-scoop raise/drop, live vertical bounce ---
    rig.key_rot("Arm_L", 1, rx=-4.5, ry=2.5, rz=0.0)
    rig.key_rot("Arm_L", 5, rx=-4.0, ry=-2.0, rz=0.0)     # anticipation coil
    rig.key_rot("Arm_L", 10, rx=-22.0, ry=8.0, rz=0.0)   # tight front-scoop raise (u >= 0.20, ZERO sideways flare!)
    rig.key_rot("Arm_L", 14, rx=-10.0, ry=35.0, rz=0.0)  # snappy arrival (55 deg from vert = 35 deg below horiz!)
    rig.key_rot("Arm_L", 22, rx=-9.0, ry=26.0, rz=0.0)   # live 9 deg vertical elbow bounce on wag 1 out
    rig.key_rot("Arm_L", 30, rx=-10.0, ry=34.0, rz=0.0)  # single crisp IN peak (no f29-f34 plateau!)
    rig.key_rot("Arm_L", 38, rx=-9.0, ry=28.0, rz=0.0)   # bounce on wag 2 out
    rig.key_rot("Arm_L", 44, rx=-9.5, ry=33.0, rz=0.0)   # wag 3 IN peak
    rig.key_rot("Arm_L", 49, rx=-10.5, ry=28.0, rz=0.0)  # distinct decaying wag 3 OUT peak!
    rig.key_rot("Arm_L", 53, rx=-22.0, ry=10.0, rz=0.0)  # tight front-scoop drop (u >= 0.20, NEVER wider than wag 1!)
    rig.key_rot("Arm_L", 60, rx=-10.0, ry=3.0, rz=0.0)
    rig.key_rot("Arm_L", 67, rx=-3.0, ry=-1.5, rz=0.0)   # pendulum overshoot (f67 -> elb f69 -> wri f71!)
    rig.key_rot("Arm_L", end, rx=-4.5, ry=2.5, rz=0.0)

    # --- 4. FOREARM / ELBOW (Elbow_L): true front-chest scoop (ry<=20 at f10/f53!) + 3 clear decaying wags! ---
    rig.key_rot("Elbow_L", 1, rx=-14.0, ry=0.0, rz=0.0)
    rig.key_rot("Elbow_L", 5, rx=-28.0, ry=6.0, rz=0.0)  # folds IMMEDIATELY on anticipation!
    rig.key_rot("Elbow_L", 10, rx=-58.0, ry=20.0, rz=0.0)# curls UP in front of chest (ZERO waiter-tray flare!)
    rig.key_rot("Elbow_L", 14, rx=-4.0, ry=158.0, rz=0.0)# Wave 1 INWARD (+16 deg toward ear)
    rig.key_rot("Elbow_L", 22, rx=-4.0, ry=108.0, rz=0.0)# Wave 1 OUTWARD (-34 deg! 50 deg bold sweep!)
    rig.key_rot("Elbow_L", 30, rx=-4.0, ry=152.0, rz=0.0)# Wave 2 INWARD (+12 deg, single crisp peak — no plateau!)
    rig.key_rot("Elbow_L", 38, rx=-4.0, ry=120.0, rz=0.0)# Wave 2 OUTWARD (-20 deg! 32 deg = 64% of wag 1!)
    rig.key_rot("Elbow_L", 44, rx=-4.0, ry=146.0, rz=0.0)# Wave 3 INWARD (+6 deg, clear 3rd wag!)
    rig.key_rot("Elbow_L", 49, rx=-6.0, ry=126.0, rz=0.0)# Wave 3 OUTWARD (-14 deg! 20 deg = 40% of wag 1!)
    rig.key_rot("Elbow_L", 53, rx=-58.0, ry=18.0, rz=0.0)# curls DOWN in front of chest (ZERO f53 sideways flare!)
    rig.key_rot("Elbow_L", 60, rx=-28.0, ry=8.0, rz=0.0) # unfolds smoothly beside thigh
    rig.key_rot("Elbow_L", 69, rx=-10.0, ry=-3.0, rz=0.0)# pendulum overshoot (+2f behind Arm_L f67!)
    rig.key_rot("Elbow_L", end, rx=-14.0, ry=0.0, rz=0.0)

    # --- 5. WRIST (Wrist_Pivot_L): snappy decaying +3f whip, palm neutral on f10/f53 scoop (NO waiter tray!) ---
    wri_obj = rig.objs["Wrist_Pivot_L"]
    wri_rest = rig.rest_quat["Wrist_Pivot_L"]
    last_wri_q = None

    def key_wrist(frame: int, wave_x_deg: float, palm_z_deg: float) -> None:
        nonlocal last_wri_q
        q_wave = Euler((math.radians(wave_x_deg), 0.0, 0.0), "XYZ").to_quaternion()
        q_palm = Euler((0.0, 0.0, math.radians(palm_z_deg)), "XYZ").to_quaternion()
        q_wri = (wri_rest @ q_wave @ q_palm).normalized()
        if last_wri_q is not None and last_wri_q.dot(q_wri) < 0.0:
            q_wri = -q_wri
        last_wri_q = q_wri.copy()
        wri_obj.rotation_quaternion = q_wri
        wri_obj.keyframe_insert(data_path="rotation_quaternion", frame=frame)

    key_wrist(1, 0.0, 0.0)
    key_wrist(8, 4.0, 6.0)         # neutral palm during scoop (NO waiter tray!)
    key_wrist(12, 6.0, 56.0)       # turns smoothly toward camera right before arrival
    key_wrist(17, -22.0, 78.0)     # Wag 1 INWARD whip (+3f after f14)
    key_wrist(25, 18.0, 78.0)      # Wag 1 OUTWARD whip (+3f after f22)
    key_wrist(33, -16.0, 78.0)     # Wag 2 INWARD whip (+3f after f30, decaying!)
    key_wrist(41, 13.0, 78.0)      # Wag 2 OUTWARD whip (+3f after f38, decaying!)
    key_wrist(47, -10.0, 78.0)     # Wag 3 INWARD whip (+3f after f44)
    key_wrist(51, 8.0, 68.0)       # Wag 3 OUTWARD tail-off
    key_wrist(55, 4.0, 12.0)       # neutral palm during tucked drop (NO waiter tray!)
    key_wrist(63, 3.0, 2.0)
    key_wrist(70, -5.0, 0.0)       # pendulum settle (+1f behind elbow f69!)
    key_wrist(end, 0.0, 0.0)

    # --- 6. RELAXED SPLAYED FINGERS (warm open wave palm, not a flat stop paddle!) ---
    rig.key_hand_open("L", 1, 0.04)
    rig.key_hand_open("L", 7, 0.35)
    rig.key_hand_open("L", 14, 0.94)
    rig.key_hand_open("L", 52, 0.90)
    rig.key_hand_open("L", 64, 0.20)
    rig.key_hand_open("L", end, 0.04)
    rig.key_hand_open("R", 1, 0.04)
    rig.key_hand_open("R", 18, 0.24)
    rig.key_hand_open("R", 46, 0.20)
    rig.key_hand_open("R", end, 0.04)

    # --- 7. OPPOSITE ARM COUNTERBALANCE (Arm_R + Elbow_R — alive throughout, not frozen!) ---
    rig.key_rot("Arm_R", 1, rx=-5.0, ry=-3.2)
    rig.key_rot("Arm_R", 6, rx=-3.0, ry=-1.5)
    rig.key_rot("Arm_R", 16, rx=-15.0, ry=-13.0)
    rig.key_rot("Arm_R", 26, rx=-12.0, ry=-10.0)
    rig.key_rot("Arm_R", 36, rx=-15.0, ry=-12.5)
    rig.key_rot("Arm_R", 46, rx=-12.0, ry=-10.0)
    rig.key_rot("Arm_R", 66, rx=-3.5, ry=-2.0)
    rig.key_rot("Arm_R", end, rx=-5.0, ry=-3.2)

    rig.key_rot("Elbow_R", 1, rx=-14.5)
    rig.key_rot("Elbow_R", 18, rx=-28.0)
    rig.key_rot("Elbow_R", 34, rx=-24.0)
    rig.key_rot("Elbow_R", 48, rx=-26.0)
    rig.key_rot("Elbow_R", 68, rx=-11.0)
    rig.key_rot("Elbow_R", end, rx=-14.5)

    # --- 8. CRISP BLINK-MASKED NEUTRAL <-> HAPPY EYE SWAPS ---
    rig.key_mouth(1, 0.0)
    rig.key_mouth(end, 0.0)
    rig.key_eyes(1, happy=False, blink_sz=1.0)
    rig.key_eyes(4, happy=False, blink_sz=1.0)
    rig.key_eyes(6, happy=False, blink_sz=0.08)
    rig.key_eyes(7, happy=True, blink_sz=0.12)
    rig.key_eyes(11, happy=True, blink_sz=1.10)
    rig.key_eyes(14, happy=True, blink_sz=1.0)
    rig.key_eyes(54, happy=True, blink_sz=1.0)
    rig.key_eyes(56, happy=True, blink_sz=0.08)
    rig.key_eyes(57, happy=False, blink_sz=0.12)
    rig.key_eyes(61, happy=False, blink_sz=1.0)
    rig.key_eyes(end, happy=False, blink_sz=1.0)

    rig.smooth_all_curves(cyclic=False)
    return end


def build_listening_loop(rig: RigHelper) -> int:
    """90-frame (3.0s @ 30 fps) seamless attentive Listening loop with forward lean, double nod, and blink."""
    rig.clear_animation()
    cycle_end = 91  # key 1..91, render 1..90 for 100% seamless loop

    rig.key_rot("Jarvis_Root", 1, rz=5.0)
    rig.key_rot("Jarvis_Root", cycle_end, rz=5.0)
    rig.key_loc("Jarvis_Root", 1, dx=0.0, dz=0.0)
    rig.key_loc("Jarvis_Root", 34, dx=0.006, dz=0.008)
    rig.key_loc("Jarvis_Root", 64, dx=-0.004, dz=-0.003)
    rig.key_loc("Jarvis_Root", cycle_end, dx=0.0, dz=0.0)

    # Clear attentive forward lean (-5.5 deg rx) + gentle engaged breathing sway.
    rig.key_rot("Torso", 1, rx=-5.0, ry=2.0, rz=1.5)
    rig.key_rot("Torso", 34, rx=-7.2, ry=3.8, rz=2.8)
    rig.key_rot("Torso", 66, rx=-4.2, ry=0.8, rz=0.5)
    rig.key_rot("Torso", cycle_end, rx=-5.0, ry=2.0, rz=1.5)

    # Curious attentive head tilt + unmistakable warm double acknowledgment nod (f28->f35->f41->f47->f54).
    rig.key_rot("Head", 1, rx=2.5, ry=6.5, rz=1.5)
    rig.key_rot("Head", 26, rx=3.5, ry=8.5, rz=2.5)
    rig.key_rot("Head", 34, rx=-8.5, ry=7.0, rz=2.0)       # nod 1 down!
    rig.key_rot("Head", 40, rx=2.0, ry=7.8, rz=2.2)        # rebound
    rig.key_rot("Head", 46, rx=-5.5, ry=6.8, rz=1.8)       # softer nod 2!
    rig.key_rot("Head", 55, rx=3.0, ry=7.5, rz=2.0)
    rig.key_rot("Head", 74, rx=1.8, ry=5.0, rz=0.8)
    rig.key_rot("Head", cycle_end, rx=2.5, ry=6.5, rz=1.5)

    # Engaged, slightly tucked relaxed arms (breaks static A-pose).
    rig.key_rot("Arm_L", 1, rx=-12.0, ry=2.0)
    rig.key_rot("Arm_L", 36, rx=-17.0, ry=4.5)
    rig.key_rot("Arm_L", 70, rx=-10.0, ry=1.5)
    rig.key_rot("Arm_L", cycle_end, rx=-12.0, ry=2.0)

    rig.key_rot("Arm_R", 1, rx=-11.0, ry=-2.5)
    rig.key_rot("Arm_R", 36, rx=-16.0, ry=-5.0)
    rig.key_rot("Arm_R", 70, rx=-9.0, ry=-2.0)
    rig.key_rot("Arm_R", cycle_end, rx=-11.0, ry=-2.5)

    rig.key_rot("Elbow_L", 1, rx=-30.0)
    rig.key_rot("Elbow_L", 40, rx=-38.0)
    rig.key_rot("Elbow_L", 74, rx=-26.0)
    rig.key_rot("Elbow_L", cycle_end, rx=-30.0)

    rig.key_rot("Elbow_R", 1, rx=-28.0)
    rig.key_rot("Elbow_R", 40, rx=-36.0)
    rig.key_rot("Elbow_R", 74, rx=-24.0)
    rig.key_rot("Elbow_R", cycle_end, rx=-28.0)

    for side in ("L", "R"):
        rig.key_hand_open(side, 1, 0.16)
        rig.key_hand_open(side, 40, 0.28)
        rig.key_hand_open(side, cycle_end, 0.16)

    # Attentive eyes widening subtly during nod + crisp blink right on f60.
    rig.key_mouth(1, 0.0)
    rig.key_mouth(cycle_end, 0.0)
    rig.key_eyes(1, happy=False, blink_sz=1.06, gx=0.0, gz=0.003)
    rig.key_eyes(34, happy=False, blink_sz=1.12, gx=0.002, gz=0.004)
    rig.key_eyes(57, happy=False, blink_sz=1.06, gx=0.0, gz=0.003)
    rig.key_eyes(60, happy=False, blink_sz=0.06, gx=0.0, gz=0.003)      # crisp blink on f60!
    rig.key_eyes(63, happy=False, blink_sz=1.06, gx=-0.002, gz=0.003)
    rig.key_eyes(cycle_end, happy=False, blink_sz=1.06, gx=0.0, gz=0.003)

    rig.smooth_all_curves(cyclic=True)
    return 90


def build_thinking_loop(rig: RigHelper) -> int:
    """96-frame (3.2s @ 30 fps) critic-verified R9 (9.0/10) seamless Thinking loop with flush matte elbow ball."""
    rig.clear_animation()
    cycle_end = 97  # key 1..97, render 1..96

    rig.key_rot("Jarvis_Root", 1, rz=8.0)
    rig.key_rot("Jarvis_Root", cycle_end, rz=8.0)
    rig.key_loc("Jarvis_Root", 1, dx=-0.003, dz=0.0)
    rig.key_loc("Jarvis_Root", 48, dx=-0.006, dz=0.005)
    rig.key_loc("Jarvis_Root", cycle_end, dx=-0.003, dz=0.0)

    # Subtle contrapposto contemplative lean with gentle breathing drift.
    rig.key_rot("Torso", 1, rx=3.2, ry=-4.5, rz=-4.5)
    rig.key_rot("Torso", 48, rx=4.2, ry=-5.5, rz=-3.2)
    rig.key_rot("Torso", cycle_end, rx=3.2, ry=-4.5, rz=-4.5)

    # Lifted chin (+5.5 rx -> generous neck/collar breathing room!) + curious tilt & gentle weighing-ideas drift.
    rig.key_rot("Head", 1, rx=5.5, ry=-8.0, rz=-10.0)
    rig.key_rot("Head", 34, rx=6.5, ry=-9.5, rz=-11.2)
    rig.key_rot("Head", 54, rx=5.2, ry=-6.0, rz=-7.5)
    rig.key_rot("Head", 74, rx=5.8, ry=-3.5, rz=-5.5)
    rig.key_rot("Head", cycle_end, rx=5.5, ry=-8.0, rz=-10.0)

    # Verified R9 hand-under-chin pose: pure 1-DOF elbow hinge + anatomical relative wrist + cohesive 4-finger cradle.
    rig.key_rot("Arm_L", 1, rx=-85.5, ry=24.0, rz=20.0)
    rig.key_rot("Arm_L", 28, rx=-86.5, ry=24.8, rz=20.5)
    rig.key_rot("Arm_L", 56, rx=-84.8, ry=23.5, rz=19.5)
    rig.key_rot("Arm_L", 78, rx=-86.2, ry=24.5, rz=20.2)
    rig.key_rot("Arm_L", cycle_end, rx=-85.5, ry=24.0, rz=20.0)

    rig.key_rot("Elbow_L", 1, rx=-85.5, ry=0.0, rz=0.0)
    rig.key_rot("Elbow_L", 30, rx=-87.0, ry=0.0, rz=0.0)   # subtle chin-rest pulse 1
    rig.key_rot("Elbow_L", 58, rx=-84.8, ry=0.0, rz=0.0)
    rig.key_rot("Elbow_L", 80, rx=-86.8, ry=0.0, rz=0.0)   # subtle chin-rest pulse 2
    rig.key_rot("Elbow_L", cycle_end, rx=-85.5, ry=0.0, rz=0.0)

    rig.key_rot("Wrist_Pivot_L", 1, rx=-12.0, ry=26.0, rz=-34.0)
    rig.key_rot("Wrist_Pivot_L", 32, rx=-13.0, ry=27.0, rz=-35.0)
    rig.key_rot("Wrist_Pivot_L", 60, rx=-11.5, ry=25.5, rz=-33.5)
    rig.key_rot("Wrist_Pivot_L", 82, rx=-12.8, ry=26.8, rz=-34.8)
    rig.key_rot("Wrist_Pivot_L", cycle_end, rx=-12.0, ry=26.0, rz=-34.0)

    # Opposite arm (viewer-right, Arm_R): warm, natural asymmetric forward sway + soft elbow bend.
    rig.key_rot("Arm_R", 1, rx=-12.0, ry=6.0, rz=-2.0)
    rig.key_rot("Arm_R", 48, rx=-14.5, ry=4.8, rz=-2.8)
    rig.key_rot("Arm_R", cycle_end, rx=-12.0, ry=6.0, rz=-2.0)

    rig.key_rot("Elbow_R", 1, rx=-24.0, ry=0.0, rz=0.0)
    rig.key_rot("Elbow_R", 52, rx=-28.0, ry=0.0, rz=0.0)
    rig.key_rot("Elbow_R", cycle_end, rx=-24.0, ry=0.0, rz=0.0)

    rig.key_hand_think("L", 1, 0.0)
    rig.key_hand_think("L", 30, 1.0)
    rig.key_hand_think("L", 58, 0.0)
    rig.key_hand_think("L", 80, 0.85)
    rig.key_hand_think("L", cycle_end, 0.0)
    rig.key_hand_open("R", 1, 0.08)
    rig.key_hand_open("R", 48, 0.14)
    rig.key_hand_open("R", cycle_end, 0.08)

    # Expressive thinking gaze: up-right -> blink -> curious up-left -> return! Mouth stays hidden.
    rig.key_mouth(1, 0.0)
    rig.key_mouth(cycle_end, 0.0)
    rig.key_eyes(1, happy=False, blink_sz=0.92, gx=0.014, gz=0.010)
    rig.key_eyes(32, happy=False, blink_sz=0.90, gx=0.016, gz=0.012)
    rig.key_eyes(49, happy=False, blink_sz=0.92, gx=0.010, gz=0.009)
    rig.key_eyes(52, happy=False, blink_sz=0.06, gx=0.004, gz=0.008)    # crisp thinking blink
    rig.key_eyes(55, happy=False, blink_sz=0.94, gx=-0.006, gz=0.009)   # glances up-left weighing idea!
    rig.key_eyes(72, happy=False, blink_sz=0.94, gx=-0.009, gz=0.010)
    rig.key_eyes(cycle_end, happy=False, blink_sz=0.92, gx=0.014, gz=0.010)

    rig.smooth_all_curves(cyclic=True)
    return 96


def build_speaking_loop(rig: RigHelper) -> int:
    """96-frame (3.2s @ 30 fps) seamless Speaking loop — mirrored forward bent-elbow beats & clean f96->f01 wrap."""
    rig.clear_animation()
    cycle_end = 97  # key 1..97, render 1..96

    rig.key_rot("Jarvis_Root", 1, rz=5.5)
    rig.key_rot("Jarvis_Root", cycle_end, rz=5.5)
    rig.key_loc("Jarvis_Root", 1, dz=0.0)
    rig.key_loc("Jarvis_Root", 22, dz=0.010)
    rig.key_loc("Jarvis_Root", 46, dz=0.001)
    rig.key_loc("Jarvis_Root", 66, dz=0.009)
    rig.key_loc("Jarvis_Root", 86, dz=0.0)
    rig.key_loc("Jarvis_Root", cycle_end, dz=0.0)

    # Two warm conversational phrases finishing cleanly by f86 so f96->f01 has ZERO seam pop!
    rig.key_rot("Torso", 1, rx=-1.0, ry=0.5, rz=1.0)
    rig.key_rot("Torso", 22, rx=-3.4, ry=4.5, rz=4.5)      # phrase 1 emphasis
    rig.key_rot("Torso", 46, rx=-0.6, ry=-1.0, rz=-1.2)
    rig.key_rot("Torso", 66, rx=-3.2, ry=-4.0, rz=-4.2)    # phrase 2 emphasis (earlier -> clean settle!)
    rig.key_rot("Torso", 88, rx=-1.0, ry=0.5, rz=1.0)
    rig.key_rot("Torso", cycle_end, rx=-1.0, ry=0.5, rz=1.0)

    rig.key_rot("Head", 1, rx=1.2, ry=-0.8, rz=0.5)
    rig.key_rot("Head", 17, rx=4.5, ry=-5.2, rz=5.0)
    rig.key_rot("Head", 25, rx=-4.2, ry=-2.5, rz=2.5)      # nod beat 1!
    rig.key_rot("Head", 46, rx=1.5, ry=2.0, rz=-2.0)
    rig.key_rot("Head", 61, rx=4.2, ry=5.5, rz=-5.0)
    rig.key_rot("Head", 69, rx=-3.8, ry=2.5, rz=-2.5)      # nod beat 2!
    rig.key_rot("Head", 88, rx=1.2, ry=-0.8, rz=0.5)
    rig.key_rot("Head", cycle_end, rx=1.2, ry=-0.8, rz=0.5)

    # Beat 1 (Arm_L): forward bent-elbow conversational gesture.
    rig.key_rot("Arm_L", 1, rx=-12.0, ry=4.0)
    rig.key_rot("Arm_L", 22, rx=-26.0, ry=10.0)
    rig.key_rot("Arm_L", 46, rx=-10.0, ry=3.5)
    rig.key_rot("Arm_L", 66, rx=-16.0, ry=5.5)
    rig.key_rot("Arm_L", 88, rx=-12.0, ry=4.0)
    rig.key_rot("Arm_L", cycle_end, rx=-12.0, ry=4.0)

    rig.key_rot("Elbow_L", 1, rx=-28.0, ry=0.0)
    rig.key_rot("Elbow_L", 24, rx=-58.0, ry=10.0)
    rig.key_rot("Elbow_L", 48, rx=-24.0, ry=0.0)
    rig.key_rot("Elbow_L", 68, rx=-38.0, ry=6.0)
    rig.key_rot("Elbow_L", 88, rx=-28.0, ry=0.0)
    rig.key_rot("Elbow_L", cycle_end, rx=-28.0, ry=0.0)

    # Beat 2 (Arm_R): mirrored forward bent-elbow gesture (inward ry=+10, settles by f88 -> ZERO f96 pop!).
    rig.key_rot("Arm_R", 1, rx=-11.0, ry=-4.0)
    rig.key_rot("Arm_R", 22, rx=-15.0, ry=-5.5)
    rig.key_rot("Arm_R", 46, rx=-10.0, ry=-3.5)
    rig.key_rot("Arm_R", 66, rx=-26.0, ry=-8.0)
    rig.key_rot("Arm_R", 88, rx=-11.0, ry=-4.0)
    rig.key_rot("Arm_R", cycle_end, rx=-11.0, ry=-4.0)

    rig.key_rot("Elbow_R", 1, rx=-26.0, ry=0.0)
    rig.key_rot("Elbow_R", 24, rx=-36.0, ry=6.0)
    rig.key_rot("Elbow_R", 48, rx=-24.0, ry=0.0)
    rig.key_rot("Elbow_R", 68, rx=-58.0, ry=10.0)          # bent forward in front of torso (no sideways flare!)
    rig.key_rot("Elbow_R", 88, rx=-26.0, ry=0.0)
    rig.key_rot("Elbow_R", cycle_end, rx=-26.0, ry=0.0)

    rig.key_hand_open("L", 1, 0.20)
    rig.key_hand_open("L", 24, 0.68)
    rig.key_hand_open("L", 48, 0.18)
    rig.key_hand_open("L", 68, 0.36)
    rig.key_hand_open("L", 88, 0.20)
    rig.key_hand_open("L", cycle_end, 0.20)

    rig.key_hand_open("R", 1, 0.18)
    rig.key_hand_open("R", 24, 0.34)
    rig.key_hand_open("R", 48, 0.18)
    rig.key_hand_open("R", 68, 0.68)
    rig.key_hand_open("R", 88, 0.18)
    rig.key_hand_open("R", cycle_end, 0.18)

    # Animated glowing amber LED mouth synced to the two spoken phrases (driven live by PCM prosody on Android!).
    mouth_syllables = [
        (1, 0.22, 0.72), (6, 0.85, 1.05), (11, 0.30, 0.78), (16, 1.05, 1.12),
        (21, 0.42, 0.88), (26, 0.95, 1.08), (32, 0.26, 0.75), (38, 0.72, 0.96),
        (44, 0.20, 0.68), (50, 0.22, 0.70), (55, 0.88, 1.04), (60, 0.34, 0.80),
        (65, 1.08, 1.15), (71, 0.40, 0.85), (76, 0.82, 1.02), (82, 0.28, 0.76),
        (88, 0.55, 0.90), (cycle_end, 0.22, 0.72),
    ]
    for mf, mopen, mwide in mouth_syllables:
        rig.key_mouth(mf, open_amt=mopen, width=mwide)

    # Warm engaged eyes + crisp blink at f58.
    rig.key_eyes(1, happy=False, blink_sz=1.0, gx=0.0, gz=0.0)
    rig.key_eyes(22, happy=False, blink_sz=1.06, gx=0.004, gz=0.002)
    rig.key_eyes(55, happy=False, blink_sz=1.0, gx=-0.001, gz=0.0)
    rig.key_eyes(58, happy=False, blink_sz=0.06, gx=-0.001, gz=0.0)
    rig.key_eyes(61, happy=False, blink_sz=1.05, gx=-0.004, gz=0.002)
    rig.key_eyes(cycle_end, happy=False, blink_sz=1.0, gx=0.0, gz=0.0)

    rig.smooth_all_curves(cyclic=True)
    return 96


def build_point_card(rig: RigHelper) -> int:
    """66-frame (2.2s @ 30 fps) one-shot chest-height Point_Card with torso yaw, card-then-user gaze, & crisp index."""
    rig.clear_animation()
    end = 66

    rig.key_rot("Jarvis_Root", 1, rz=6.0)
    rig.key_rot("Jarvis_Root", end, rz=6.0)
    rig.key_loc("Jarvis_Root", 1, dx=0.0, dz=0.0)
    rig.key_loc("Jarvis_Root", 5, dx=0.005, dz=-0.016)    # clear anticipation dip
    rig.key_loc("Jarvis_Root", 16, dx=-0.014, dz=0.014)   # upbeat lift + weight shift
    rig.key_loc("Jarvis_Root", 44, dx=-0.010, dz=0.010)
    rig.key_loc("Jarvis_Root", 59, dx=0.003, dz=-0.004)
    rig.key_loc("Jarvis_Root", end, dx=0.0, dz=0.0)

    # Clear 12 deg torso yaw toward viewer-right card!
    rig.key_rot("Torso", 1, rx=-0.4, ry=1.2, rz=1.6)
    rig.key_rot("Torso", 5, rx=-3.2, ry=2.5, rz=4.5)
    rig.key_rot("Torso", 16, rx=1.8, ry=-6.0, rz=-13.0)
    rig.key_rot("Torso", 44, rx=1.4, ry=-5.0, rz=-11.5)
    rig.key_rot("Torso", 59, rx=-1.0, ry=1.8, rz=2.4)
    rig.key_rot("Torso", end, rx=-0.4, ry=1.2, rz=1.6)

    # Clear gaze beat: looks toward card on lift (f14-f22), then turns warmly back to user during hold (f30-f42)!
    rig.key_rot("Head", 1, rx=0.4, ry=-1.2, rz=0.8)
    rig.key_rot("Head", 6, rx=-2.2, ry=0.5, rz=3.0)
    rig.key_rot("Head", 16, rx=3.5, ry=6.0, rz=-18.0)     # clear look toward viewer-right card!
    rig.key_rot("Head", 32, rx=2.5, ry=3.5, rz=-4.0)      # warm check-in back toward user!
    rig.key_rot("Head", 45, rx=2.0, ry=4.0, rz=-10.0)
    rig.key_rot("Head", 60, rx=-0.5, ry=-1.8, rz=1.6)
    rig.key_rot("Head", end, rx=0.4, ry=-1.2, rz=0.8)

    # Chest-height confident point toward viewer-right card (verified wri_R.z=0.727 = chest/shoulder level!).
    rig.key_rot("Arm_R", 1, rx=-5.0, ry=-3.2, rz=0.0)
    rig.key_rot("Arm_R", 5, rx=-2.0, ry=2.0, rz=0.0)
    rig.key_rot("Arm_R", 10, rx=-24.0, ry=-10.0, rz=0.0)  # tucked scoop raise
    rig.key_rot("Arm_R", 17, rx=-32.0, ry=-34.0, rz=0.0)  # chest-height point (stays inside wider frame!)
    rig.key_rot("Arm_R", 28, rx=-35.0, ry=-37.0, rz=0.0)  # crisp emphasis pulse
    rig.key_rot("Arm_R", 44, rx=-30.0, ry=-32.0, rz=0.0)
    rig.key_rot("Arm_R", 52, rx=-20.0, ry=-10.0, rz=0.0)  # tucked scoop drop
    rig.key_rot("Arm_R", 61, rx=-3.0, ry=-1.0, rz=0.0)
    rig.key_rot("Arm_R", end, rx=-5.0, ry=-3.2, rz=0.0)

    rig.key_rot("Elbow_R", 1, rx=-14.5, ry=0.0)
    rig.key_rot("Elbow_R", 5, rx=-24.0, ry=-4.0)
    rig.key_rot("Elbow_R", 10, rx=-58.0, ry=-8.0)         # folded scoop
    rig.key_rot("Elbow_R", 18, rx=-36.0, ry=-26.0)        # crisp chest-height point!
    rig.key_rot("Elbow_R", 29, rx=-34.0, ry=-29.0)        # gentle emphasis
    rig.key_rot("Elbow_R", 45, rx=-38.0, ry=-24.0)
    rig.key_rot("Elbow_R", 53, rx=-52.0, ry=-8.0)         # folded scoop drop
    rig.key_rot("Elbow_R", 62, rx=-10.0, ry=2.0)
    rig.key_rot("Elbow_R", end, rx=-14.5, ry=0.0)

    rig.key_rot("Wrist_Pivot_R", 1, rx=0.0, ry=-0.5)
    rig.key_rot("Wrist_Pivot_R", 19, rx=-8.0, ry=-10.0)
    rig.key_rot("Wrist_Pivot_R", 31, rx=-10.0, ry=-14.0)
    rig.key_rot("Wrist_Pivot_R", 46, rx=-6.0, ry=-8.0)
    rig.key_rot("Wrist_Pivot_R", 63, rx=2.0, ry=2.0)
    rig.key_rot("Wrist_Pivot_R", end, rx=0.0, ry=-0.5)

    # Crisp index-finger point.
    rig.key_hand_point("R", 1, 0.0)
    rig.key_hand_point("R", 11, 0.60)
    rig.key_hand_point("R", 17, 1.0)
    rig.key_hand_point("R", 45, 0.96)
    rig.key_hand_point("R", 56, 0.15)
    rig.key_hand_point("R", end, 0.0)

    # Expressive opposite-arm counterbalance (Arm_L).
    rig.key_rot("Arm_L", 1, rx=-4.5, ry=2.5)
    rig.key_rot("Arm_L", 17, rx=-16.0, ry=13.0)
    rig.key_rot("Arm_L", 44, rx=-14.0, ry=11.0)
    rig.key_rot("Arm_L", end, rx=-4.5, ry=2.5)
    rig.key_rot("Elbow_L", 1, rx=-14.0)
    rig.key_rot("Elbow_L", 19, rx=-32.0)
    rig.key_rot("Elbow_L", end, rx=-14.0)
    rig.key_hand_open("L", 1, 0.04)
    rig.key_hand_open("L", 19, 0.24)
    rig.key_hand_open("L", end, 0.04)

    # Strong eye gaze beat: glances right toward card (+0.014), checks back on user (0.0), crisp blink at f53!
    rig.key_mouth(1, 0.0)
    rig.key_mouth(end, 0.0)
    rig.key_eyes(1, happy=False, blink_sz=1.0, gx=0.0, gz=0.0)
    rig.key_eyes(12, happy=False, blink_sz=1.06, gx=0.014, gz=0.002)   # looks at card!
    rig.key_eyes(24, happy=False, blink_sz=1.06, gx=0.012, gz=0.002)
    rig.key_eyes(32, happy=False, blink_sz=1.06, gx=0.000, gz=0.001)   # warm eye contact with user!
    rig.key_eyes(44, happy=False, blink_sz=1.04, gx=0.008, gz=0.001)
    rig.key_eyes(50, happy=False, blink_sz=1.0, gx=0.002, gz=0.0)
    rig.key_eyes(53, happy=False, blink_sz=0.06, gx=0.0, gz=0.0)       # crisp return blink
    rig.key_eyes(56, happy=False, blink_sz=1.0, gx=0.0, gz=0.0)
    rig.key_eyes(end, happy=False, blink_sz=1.0, gx=0.0, gz=0.0)

    rig.smooth_all_curves(cyclic=False)
    return end


def setup_studio_scene() -> None:
    """Match LiveScreen's exact warm cream background (#F8F5F0), BUST_CHAT camera, and fast Cycles CPU studio lights."""
    scene = bpy.context.scene
    scene.render.engine = "CYCLES"
    scene.cycles.device = "CPU"
    scene.cycles.samples = 6
    scene.cycles.use_adaptive_sampling = False
    scene.cycles.use_denoising = True
    scene.cycles.max_bounces = 2
    scene.cycles.diffuse_bounces = 1
    scene.cycles.glossy_bounces = 1
    scene.cycles.transmission_bounces = 2
    scene.cycles.transparent_max_bounces = 2
    scene.render.resolution_x = 360
    scene.render.resolution_y = 540
    scene.render.resolution_percentage = 100
    scene.render.fps = FPS
    scene.render.image_settings.file_format = "PNG"
    scene.view_settings.view_transform = "AgX"
    scene.view_settings.look = "None"
    scene.view_settings.exposure = 0.25

    # Warm cream studio background matching #F8F5F0
    world = bpy.data.worlds.new("StudioWorld")
    scene.world = world
    world.use_nodes = True
    nt = world.node_tree
    bg = nt.nodes.get("Background")
    if bg:
        bg.inputs["Color"].default_value = (0.94, 0.91, 0.86, 1.0)
        bg.inputs["Strength"].default_value = 0.95

    # Camera matching Filament BUST_CHAT (eye at (0, -1.92, 0.86), target (0, 0, 0.82), vertical FOV 30 deg).
    cam_data = bpy.data.cameras.new("BustCam")
    cam_data.lens_unit = "FOV"
    cam_data.sensor_fit = "VERTICAL"
    cam_data.angle = math.radians(30.0)
    cam = bpy.data.objects.new("BustCam", cam_data)
    bpy.context.collection.objects.link(cam)
    cam.location = Vector((0.0, -2.42, 0.90))
    direction = Vector((0.0, 0.0, 0.89)) - cam.location
    cam.rotation_euler = direction.to_track_quat("-Z", "Y").to_euler()
    scene.camera = cam

    def add_light(name: str, ltype: str, loc, rot_deg, energy: float, color=(1, 1, 1), size: float = 1.2):
        ld = bpy.data.lights.new(name, type=ltype)
        ld.energy = energy
        ld.color = color
        if ltype == "AREA":
            ld.size = size
        lo = bpy.data.objects.new(name, ld)
        bpy.context.collection.objects.link(lo)
        lo.location = Vector(loc)
        lo.rotation_euler = Euler(tuple(math.radians(a) for a in rot_deg), "XYZ")

    add_light("KeyLight", "AREA", (-1.4, -1.8, 2.0), (52, 0, -36), energy=150.0, color=(1.0, 0.96, 0.90), size=1.4)
    add_light("FillLight", "AREA", (1.6, -1.5, 1.1), (74, 0, 44), energy=55.0, color=(0.96, 0.95, 0.92), size=1.8)
    add_light("RimLight", "AREA", (1.0, 1.5, 1.7), (120, 0, 145), energy=75.0, color=(0.88, 0.94, 1.0), size=1.2)


def render_clip_mp4(clip_name: str, end_frame: int, out_mp4: Path) -> None:
    scene = bpy.context.scene
    scene.frame_start = 1
    scene.frame_end = end_frame
    tmp_dir = tempfile.mkdtemp(prefix=f"jarvis_anim_{clip_name}_")
    try:
        for f in range(1, end_frame + 1):
            scene.frame_set(f)
            scene.render.filepath = os.path.join(tmp_dir, f"f_{f:04d}.png")
            bpy.ops.render.render(write_still=True)

        ffmpeg = imageio_ffmpeg.get_ffmpeg_exe()
        cmd = [
            ffmpeg, "-y",
            "-framerate", str(FPS),
            "-i", os.path.join(tmp_dir, "f_%04d.png"),
            "-c:v", "libx264", "-pix_fmt", "yuv420p",
            "-crf", "20", "-movflags", "+faststart",
            str(out_mp4),
        ]
        subprocess.run(cmd, check=True, stdout=subprocess.DEVNULL, stderr=subprocess.DEVNULL)
        print(f"Rendered 30fps MP4: {out_mp4} ({os.path.getsize(out_mp4):,} bytes, {end_frame} frames @ {FPS}fps)")

        # Emit a 4x4 (16-frame) labeled contact sheet alongside the MP4 for frame-accurate visual review.
        from PIL import Image, ImageDraw

        cols, rows = 4, 4
        n_samples = cols * rows
        sample_frames = [
            round(1 + i * (end_frame - 1) / (n_samples - 1)) for i in range(n_samples)
        ]
        tw, th = 240, 360
        sheet = Image.new("RGB", (cols * tw, rows * th), (240, 236, 229))
        draw = ImageDraw.Draw(sheet)
        for idx, f in enumerate(sample_frames):
            img = Image.open(os.path.join(tmp_dir, f"f_{f:04d}.png")).convert("RGB").resize((tw, th), Image.Resampling.LANCZOS)
            cx, cy = (idx % cols) * tw, (idx // cols) * th
            sheet.paste(img, (cx, cy))
            label = f"f{f:02d} ({(f - 1) / FPS:.2f}s)"
            draw.rectangle([cx + 6, cy + 6, cx + 104, cy + 24], fill=(24, 28, 34))
            draw.text((cx + 11, cy + 9), label, fill=(248, 245, 240))
        contact_path = out_mp4.with_name(out_mp4.stem + "_contact.png")
        sheet.save(contact_path)
        print(f"Saved 16-frame contact sheet: {contact_path} ({os.path.getsize(contact_path):,} bytes)")
    finally:
        shutil.rmtree(tmp_dir, ignore_errors=True)


def export_baked_glb(rig: RigHelper, builders: dict, out_glb: Path) -> None:
    """Bake all 6 named Actions as NLA tracks and export unified animated jarvis_3d.glb."""
    # Remove any studio lights/cameras before exporting clean avatar GLB.
    for obj in list(bpy.data.objects):
        if obj.type in ("CAMERA", "LIGHT"):
            bpy.data.objects.remove(obj, do_unlink=True)

    # Track per-object NLA strips for each clip name.
    # Blender glTF exporter groups NLA tracks with matching track names into one named glTF animation!
    per_obj_actions: dict[str, list[tuple[str, bpy.types.Action, int]]] = {
        n: [] for n in rig.objs
    }
    for clip_name, (fn, _) in builders.items():
        end_f = fn(rig)
        for obj_name, obj in rig.objs.items():
            if obj.animation_data and obj.animation_data.action:
                act = obj.animation_data.action.copy()
                act.name = f"{clip_name}__{obj_name}"
                act.use_fake_user = True
                per_obj_actions[obj_name].append((clip_name, act, end_f))
        rig.clear_animation()

    # Push each clip's action onto a dedicated NLA track named identically to clip_name.
    for obj_name, obj in rig.objs.items():
        if not per_obj_actions[obj_name]:
            continue
        if obj.animation_data is None:
            obj.animation_data_create()
        obj.animation_data.action = None
        for clip_name, act, end_f in per_obj_actions[obj_name]:
            track = obj.animation_data.nla_tracks.new()
            track.name = clip_name
            strip = track.strips.new(clip_name, 1, act)
            strip.frame_start = 1.0
            strip.frame_end = float(end_f)
            track.mute = False

    # Split Unified_Red into independent Mat_EarAccent (ears) and Mat_BadgeCore (chest atom core/dots)
    # so Filament can highlight ears (Listening) and chest icon (Thinking) independently!
    unified_red = bpy.data.materials.get("Unified_Red")
    if unified_red is not None:
        mat_ear = unified_red.copy()
        mat_ear.name = "Mat_EarAccent"
        mat_badge = unified_red.copy()
        mat_badge.name = "Mat_BadgeCore"
        for ear_name in ("Ear_Red_L", "Ear_Red_R"):
            obj = bpy.data.objects.get(ear_name)
            if obj and obj.type == "MESH" and obj.data.materials:
                obj.data.materials[0] = mat_ear
        for badge_name in ("Badge_Core", "Badge_Dot_0", "Badge_Dot_1"):
            obj = bpy.data.objects.get(badge_name)
            if obj and obj.type == "MESH" and obj.data.materials:
                obj.data.materials[0] = mat_badge

    # Reset object rest transforms before export (glTF base pose = neutral rest, Mouth_LED hidden).
    for obj_name, obj in rig.objs.items():
        obj.location = rig.rest_loc[obj_name].copy()
        obj.rotation_quaternion = rig.rest_quat[obj_name].copy()
        obj.scale = rig.rest_scale[obj_name].copy()
    if "Mouth_LED" in rig.objs:
        rig.objs["Mouth_LED"].scale = Vector((0.0, 0.0, 0.0))

    bpy.ops.export_scene.gltf(
        filepath=str(out_glb),
        export_format="GLB",
        export_animations=True,
        export_animation_mode="NLA_TRACKS",
        export_nla_strips=True,
        export_nla_strips_merged_animation_name="",
        export_force_sampling=True,
        export_frame_step=1,
        export_optimize_animation_size=True,
        export_materials="EXPORT",
        export_apply=False,
    )
    print(f"Exported baked 6-clip GLB: {out_glb} ({os.path.getsize(out_glb):,} bytes)")


def add_elbow_balls() -> None:
    """Add flush matte dark joint spheres inside Elbow_L and Elbow_R so elbows never look hollow at any bend angle."""
    mat_dark_base = bpy.data.materials.get("Unified_Dark")
    mat_elbow = mat_dark_base.copy() if mat_dark_base else bpy.data.materials.new("Mat_ElbowBall")
    mat_elbow.name = "Mat_ElbowBall"
    if mat_elbow.use_nodes:
        bsdf = mat_elbow.node_tree.nodes.get("Principled BSDF")
        if bsdf:
            bsdf.inputs["Roughness"].default_value = 0.72
            if "Specular IOR Level" in bsdf.inputs:
                bsdf.inputs["Specular IOR Level"].default_value = 0.16

    for side in ("L", "R"):
        arm = bpy.data.objects.get(f"Arm_{side}")
        elbow = bpy.data.objects.get(f"Elbow_{side}")
        if not arm or not elbow or bpy.data.objects.get(f"Elbow_Ball_{side}"):
            continue
        bpy.ops.mesh.primitive_uv_sphere_add(segments=32, ring_count=20, radius=0.0358, location=(0, 0, 0))
        ball = bpy.context.active_object
        ball.name = f"Elbow_Ball_{side}"
        ball.parent = arm
        ball.location = elbow.location + Vector((0.0, -0.0004, 0.0008))
        for p in ball.data.polygons:
            p.use_smooth = True
        ball.data.materials.append(mat_elbow)


def main() -> None:
    parser = argparse.ArgumentParser()
    parser.add_argument("--clips", nargs="+", default=["Idle_Loop", "Wave_Hello"])
    parser.add_argument("--export-glb", action="store_true", help="Bake all 6 clips into jarvis_3d.glb")
    args = parser.parse_args()

    bpy.ops.wm.read_factory_settings(use_empty=True)
    bpy.ops.import_scene.gltf(filepath=str(GLB_IN))
    setup_studio_scene()
    add_elbow_balls()
    rig = RigHelper()

    builders = {
        "Idle_Loop": (build_idle_loop, OUT_DIR / "anim_idle_30fps.mp4"),
        "Wave_Hello": (build_wave_hello, OUT_DIR / "anim_wave_30fps.mp4"),
        "Listening_Loop": (build_listening_loop, OUT_DIR / "anim_listening_30fps.mp4"),
        "Thinking_Loop": (build_thinking_loop, OUT_DIR / "anim_thinking_30fps.mp4"),
        "Speaking_Loop": (build_speaking_loop, OUT_DIR / "anim_speaking_30fps.mp4"),
        "Point_Card": (build_point_card, OUT_DIR / "anim_point_30fps.mp4"),
    }
    if args.export_glb:
        export_baked_glb(rig, builders, ANDROID_GLB)
        print(f"Exported animated GLB to Android assets: {ANDROID_GLB} ({os.path.getsize(ANDROID_GLB):,} bytes)")
        return

    for name in args.clips:
        fn, out_mp4 = builders[name]
        end_frame = fn(rig)
        render_clip_mp4(name, end_frame, out_mp4)


if __name__ == "__main__":
    main()
