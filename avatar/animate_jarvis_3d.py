"""Animate the rigged Jarvis and export the GLB the app ships.

Each clip is a function of time that returns target joint angles. Three passes make them move like a
body rather than a puppet:

1. Joints start a move one after another, from the spine out to the fingertips.
2. Every joint chases its target through a damped spring, slower towards the extremities, which adds
   the drag and settle of real limbs. Hanging arms also swing under gravity as the torso leans.
3. Leg angles are solved from the hips to feet that stay planted, so any weight shift bends the knees.

Usage:
    avatar/.venv-3d/bin/python avatar/animate_jarvis_3d.py --preview Idle_Loop Wave_Hello
    avatar/.venv-3d/bin/python avatar/animate_jarvis_3d.py --export-glb
"""

import argparse
import math
import shutil
import tempfile
from pathlib import Path

import bpy
import numpy as np
from build_jarvis_3d import (
    ANKLE_HEIGHT,
    FOREARM_LEN,
    HIP_JOINT,
    HIPS,
    RIGGED_BLEND,
    SHIN_LEN,
    SIDES,
    THIGH_LEN,
    UPPER_ARM_LEN,
    WORK_DIR,
)
from mathutils import Matrix, Quaternion, Vector

REPO_ROOT = Path(__file__).resolve().parent.parent
ANDROID_GLB = REPO_ROOT / "android" / "app" / "src" / "main" / "assets" / "avatar3d" / "jarvis_3d.glb"
FPS = 30
SUBSTEPS = 4

X, Y, Z = Vector((1, 0, 0)), Vector((0, 1, 0)), Vector((0, 0, 1))
SIGN = dict(SIDES)
FINGER_NAMES = ("Index", "Middle", "Ring", "Pinky")
STANCE_X = 0.080
TOE_OUT_DEG = 9.0

# joint group: (delay behind the spine in seconds, spring frequency in Hz, damping ratio)
RESPONSE = {
    "Hips": (0.00, 1.9, 1.00),
    "Torso": (0.02, 2.2, 0.95),
    "Chest": (0.05, 2.4, 0.90),
    "Neck": (0.06, 2.8, 0.90),
    "Head": (0.09, 2.8, 0.85),
    "Arm": (0.05, 2.9, 0.88),
    "Elbow": (0.08, 3.1, 0.82),
    "Forearm": (0.10, 3.2, 0.85),
    "Wrist": (0.13, 3.4, 0.70),
    "Finger": (0.16, 3.8, 0.80),
}


# --- Pose vocabulary --------------------------------------------------------------------------


def rot(axis: Vector, deg: float) -> Quaternion:
    return Quaternion(axis, math.radians(deg))


def ease(t: float, start: float, end: float) -> float:
    """Minimum-jerk progress from 0 to 1, the velocity profile of a natural human reach."""
    u = min(1.0, max(0.0, (t - start) / (end - start)))
    return u * u * u * (10 - 15 * u + 6 * u * u)


def pulse(t: float, start: float, peak: float, release: float, end: float) -> float:
    return ease(t, start, peak) - ease(t, release, end)


def spine(pitch: float = 0.0, roll: float = 0.0, yaw: float = 0.0) -> Quaternion:
    """pitch > 0 leans forward, roll > 0 drops the +X side, yaw > 0 turns towards viewer-right."""
    return rot(Z, yaw) @ rot(Y, roll) @ rot(X, pitch)


def group_of(joint: str) -> str:
    head = joint.split("_")[0]
    return "Finger" if head in (*FINGER_NAMES, "Thumb") else head


def arm_pose(side: str, abduct=0.0, swing=0.0, twist=0.0, elbow=0.0, pronate=0.0, wrist=0.0, deviate=0.0) -> dict[str, Quaternion]:
    """Anatomical arm angles in degrees; the same numbers give mirrored poses on both sides.

    abduct lifts sideways, swing lifts forwards, twist rotates outwards, elbow flexes, pronate turns
    the palm backwards, wrist folds towards the palm, deviate tips the hand towards the thumb.
    """
    s = -SIGN[side]
    return {
        f"Arm_{side}": rot(Y, s * abduct) @ rot(X, -swing) @ rot(Z, -s * twist),
        f"Elbow_{side}": rot(X, -elbow),
        f"Forearm_{side}": rot(Z, s * pronate),
        f"Wrist_{side}": rot(Y, -s * wrist) @ rot(X, -deviate),
    }


def hand_pose(side: str, index, middle, ring, pinky, thumb=(8.0, 10.0), spread=0.0) -> dict[str, Quaternion]:
    """Curl per finger in degrees at the knuckle; the outer joints follow in human proportion."""
    s = -SIGN[side]
    out = {}
    for i, (name, curl) in enumerate(zip(FINGER_NAMES, (index, middle, ring, pinky))):
        fan = spread * (1.2, 0.35, -0.45, -1.4)[i]
        k, m, d = curl if isinstance(curl, tuple) else (curl * 0.85, curl * 1.15, curl * 0.75)
        out[f"{name}_J0_{side}"] = rot(X, -fan) @ rot(Y, -s * k)
        out[f"{name}_J1_{side}"] = rot(Y, -s * m)
        out[f"{name}_J2_{side}"] = rot(Y, -s * d)
    out[f"Thumb_J0_{side}"] = rot(Y, -s * thumb[0])
    out[f"Thumb_J1_{side}"] = rot(X, 0.45 * thumb[1]) @ rot(Y, -s * thumb[1])
    return out


def relaxed_hand(side: str, extra: float = 0.0) -> dict[str, Quaternion]:
    return hand_pose(side, 11 + extra, 15 + extra, 19 + extra, 22 + extra, thumb=(6, 9))


def arm_reach(side: str, shoulder: Vector, target: Vector, elbow_dir: Vector, fingers: Vector, palm: Vector) -> dict[str, Quaternion]:
    """Place the wrist at `target` with the hand oriented, all in chest space (two-bone IK)."""
    s = -SIGN[side]
    a, b = UPPER_ARM_LEN, FOREARM_LEN
    d = target - shoulder
    dist = min(d.length, (a + b) * 0.995)
    d.normalize()
    bend = math.pi - math.acos((a * a + b * b - dist * dist) / (2 * a * b))
    hint = (elbow_dir - d * elbow_dir.dot(d)).normalized()
    alpha = math.acos((a * a + dist * dist - b * b) / (2 * a * dist))
    upper = d * math.cos(alpha) + hint * math.sin(alpha)
    lower = (d * dist - upper * a) / b
    # The hinge turns about local X, carrying the forearm from straight down towards -Y.
    z = -upper
    y = -(lower - upper * lower.dot(upper)).normalized()
    arm = Matrix((y.cross(z), y, z)).transposed().to_quaternion()
    elbow = rot(X, -math.degrees(bend))
    hz = -fingers.normalized()
    hx = (palm - hz * palm.dot(hz)).normalized() * s
    hand = Matrix((hx, hz.cross(hx), hz)).transposed().to_quaternion()
    local = (arm @ elbow).inverted() @ hand
    twist = Quaternion((local.w, 0, 0, local.z)).normalized()
    return {f"Arm_{side}": arm, f"Elbow_{side}": elbow, f"Forearm_{side}": twist, f"Wrist_{side}": twist.inverted() @ local}


class Pose(dict):
    """Joint name -> local rotation, plus the hips offset."""

    def __init__(self, *parts, hips=(0.0, 0.0, 0.0)):
        super().__init__()
        for p in parts:
            self.update(p)
        self.hips = Vector(hips)


def stand(weight: float) -> Pose:
    """Relaxed contrapposto. weight +1 rests on the viewer-left leg, -1 on the viewer-right one."""
    w = weight
    return Pose(
        {
            "Hips": spine(pitch=-1.0, roll=2.4 * w, yaw=2.6 * w),
            "Torso": spine(pitch=1.2, roll=-2.2 * w, yaw=-1.4 * w),
            "Chest": spine(pitch=0.8, roll=-1.9 * w, yaw=-1.6 * w),
            "Neck": spine(pitch=-0.6, roll=0.9 * w),
            "Head": spine(pitch=-0.4, roll=1.6 * w, yaw=0.4 * w),
        },
        arm_pose("L", abduct=15.0 + 0.8 * w, swing=3.0 - 1.5 * w, twist=-14, elbow=19 + 2 * w, pronate=4, wrist=4, deviate=2),
        arm_pose("R", abduct=15.0 - 0.8 * w, swing=3.0 + 1.5 * w, twist=-14, elbow=19 - 2 * w, pronate=4, wrist=4, deviate=2),
        relaxed_hand("L"),
        relaxed_hand("R", 2.0),
        hips=(-0.0135 * w, 0.0, -0.0050 + 0.0012 * abs(w)),
    )


def turn(pose: Pose, joint: str, q: Quaternion) -> None:
    pose[joint] = pose[joint] @ q if joint in pose else q


def blend(a: Pose, b: dict, amount) -> Pose:
    """Move towards `b`; joints missing from it stay. `amount` maps a joint group to 0..1."""
    out = Pose(a, hips=a.hips)
    for j, q in b.items():
        out[j] = a[j].slerp(q, amount(group_of(j)))
    if isinstance(b, Pose):
        out.hips = a.hips.lerp(b.hips, amount("Hips"))
    return out


def move(pose: Pose, target: dict, t: float, start: float, end: float) -> Pose:
    """Reach for `target` between two times, each joint lagging by its place in the chain."""
    return blend(pose, target, lambda g: ease(t - RESPONSE[g][0], start, end))


def breathe(pose: Pose, t: float, period: float, depth: float = 1.0) -> None:
    """Quicker inhale, longer exhale and a short rest; shoulders and head answer the ribcage."""

    def lungs(at: float) -> float:
        u = (at / period) % 1.0
        return ease(u, 0.0, 0.40) - ease(u, 0.44, 0.92)

    b, late = lungs(t) * depth, lungs(t - 0.14) * depth
    turn(pose, "Chest", rot(X, -1.7 * b))
    turn(pose, "Torso", rot(X, -0.4 * b))
    turn(pose, "Neck", rot(X, 0.9 * late))
    turn(pose, "Head", rot(X, 0.8 * late))
    for side, sgn in SIDES:
        pose[f"Arm_{side}"] = rot(Y, -sgn * 1.7 * b) @ pose[f"Arm_{side}"]
    pose.hips.z += 0.0010 * b


def drift(pose: Pose, t: float, period: float, amount: float = 1.0) -> None:
    """The small postural sway nobody can suppress: slow, uneven, and seamless over `period`."""

    def wave(seed: int, cycles: tuple[int, ...]) -> float:
        return sum(math.sin(2 * math.pi * (c * t / period) + seed * 1.7 + c * 2.399) / (i + 1.4) for i, c in enumerate(cycles)) * amount

    pose.hips.x += 0.0016 * wave(1, (2, 3, 5))
    pose.hips.y += 0.0020 * wave(2, (1, 3, 4))
    turn(pose, "Torso", spine(0.35 * wave(3, (2, 3)), 0.3 * wave(4, (1, 4)), 0.45 * wave(5, (2, 3))))
    turn(pose, "Head", spine(0.55 * wave(6, (2, 5)), 0.55 * wave(7, (1, 3)), 0.8 * wave(8, (2, 3, 7))))
    for i, side in enumerate("LR"):
        turn(pose, f"Elbow_{side}", rot(X, 0.8 * wave(9 + i, (1, 3))))
        turn(pose, f"Forearm_{side}", rot(Z, 1.4 * wave(11 + i, (2, 3))))
        for k, name in enumerate(FINGER_NAMES):
            turn(pose, f"{name}_J1_{side}", rot(Y, 2.2 * wave(13 + 5 * i + k, (2, 3, 5))))


# --- Clips ------------------------------------------------------------------------------------


def idle(t: float, period: float) -> Pose:
    """Waiting at ease: two unhurried weight shifts, one glance aside, one thoughtful tilt."""
    weight = 0.75 - 1.5 * (ease(t, 4.3, 6.0) - ease(t, 11.4, 13.2))
    p = stand(weight)
    shift = pulse(t, 4.2, 5.1, 5.1, 6.3) + pulse(t, 11.3, 12.2, 12.2, 13.5)
    p.hips.z += 0.0022 * shift
    glance, tilt = pulse(t, 1.7, 2.4, 3.3, 4.2), pulse(t, 7.6, 8.5, 9.9, 10.9)
    turn(p, "Chest", spine(yaw=-1.8 * glance + 1.2 * tilt))
    turn(p, "Neck", spine(pitch=0.8 * tilt, yaw=-3.5 * glance + 1.5 * tilt, roll=1.2 * tilt))
    turn(p, "Head", spine(pitch=-1.2 * glance + 2.2 * tilt, yaw=-6.0 * glance + 2.5 * tilt, roll=4.0 * tilt - 1.2 * glance))
    fidget = pulse(t, 8.2, 8.8, 9.2, 10.0)
    p = blend(p, relaxed_hand("R", 16), lambda g: 0.8 * fidget)
    turn(p, "Wrist_R", rot(Y, 7 * fidget))
    breathe(p, t, period / 4)
    drift(p, t, period)
    return p


def thinking(t: float, period: float) -> Pose:
    """Hand to chin, weight settled on one leg, the gaze drifting while an idea is weighed."""
    p = stand(0.9)
    sway = math.sin(2 * math.pi * t / period)
    ponder = pulse(t, 3.6, 4.7, 6.8, 8.0)
    p["Hips"] = spine(pitch=-1.5, roll=2.4, yaw=4)
    p["Torso"] = spine(pitch=2.0, roll=-2.0 + 0.5 * sway, yaw=-1)
    p["Chest"] = spine(pitch=3.0, roll=-1.0 - 0.5 * sway, yaw=1)
    p["Neck"] = spine(pitch=2.0 - 1.5 * ponder, roll=-1.5 + 2.5 * ponder, yaw=2.0 - 3 * ponder)
    p["Head"] = spine(pitch=1.0 - 4.5 * ponder, roll=-5.0 + 8.0 * ponder, yaw=6.0 - 9.0 * ponder)
    chin = Vector((-0.050, -0.158, 0.186 + 0.002 * sway))
    shoulder = Vector((-0.156, 0.002, 0.137))
    p.update(arm_reach("L", shoulder, chin, Vector((-0.75, -0.25, -1)), Vector((0.42, 0.30, 0.86)), Vector((0.55, 0.75, -0.3))))
    tap = sum(pulse(t, s, s + 0.16, s + 0.18, s + 0.38) for s in (1.5, 1.95, 8.9))
    p.update(hand_pose("L", (14 + 13 * tap, 26, 16), (62, 70, 34), (68, 74, 36), (72, 76, 38), thumb=(-6, 4)))
    p.update(arm_pose("R", abduct=13, swing=2, twist=6, elbow=52 + 2 * sway, pronate=0, wrist=8))
    p.update(relaxed_hand("R", 12))
    breathe(p, t, period / 3, 0.8)
    drift(p, t, period, 0.7)
    return p


def wave_hello(t: float, _: float) -> Pose:
    """A friendly wave: load, lift, rock from the elbow with a trailing hand, and let the arm fall."""
    p = stand(0.75 - 1.45 * ease(t, 0.05, 0.75) + 1.45 * ease(t, 2.35, 3.2))
    load = pulse(t, 0.0, 0.18, 0.18, 0.45)
    p.hips.z -= 0.0060 * load
    turn(p, "Torso", spine(pitch=1.8 * load))
    lifted = pulse(t, 0.14, 0.80, 2.15, 2.95)
    turn(p, "Torso", spine(roll=1.8 * lifted, yaw=1.5 * lifted))
    turn(p, "Chest", spine(pitch=-2.0 * lifted, roll=2.6 * lifted, yaw=2.0 * lifted))
    beat = 2 * math.pi * 1.9 * (t - 0.72)
    env = pulse(t, 0.62, 0.95, 1.85, 2.35)
    rock, trail = math.sin(beat) * env, math.sin(beat - 0.95) * env
    turn(p, "Neck", spine(roll=-1.5 * lifted))
    turn(p, "Head", spine(pitch=-2.5 * lifted, roll=-5.0 * lifted + 1.1 * trail, yaw=-3.0 * lifted))
    # Elbow tucked beside the ribs so the hand rocks next to the head and inside a phone's frame.
    shoulder = Vector((-0.156, 0.002, 0.137))
    upper = Vector((-0.60, -0.24, -0.76)).normalized()
    lean, flick = math.radians(5 + 13 * rock), math.radians(2 + 24 * trail)
    wrist = shoulder + upper * UPPER_ARM_LEN + Vector((-math.sin(lean), -0.16, math.cos(lean))).normalized() * FOREARM_LEN
    raised = {
        **arm_reach("L", shoulder, wrist, upper, Vector((-math.sin(flick), -0.10, math.cos(flick))), Vector((0.12, -1.0, -0.10))),
        **hand_pose("L", 5 + 3 * trail, 4, 6 - 3 * trail, 9, thumb=(-8, 2), spread=5),
    }
    p = move(p, raised, t, 0.14, 0.78)
    p = move(p, {j: q for j, q in stand(0.75).items() if j.endswith("_L")}, t, 2.15, 2.95)
    # The free arm drifts out a little to balance the lifted one.
    p["Arm_R"] = rot(Y, -3.5 * lifted) @ p["Arm_R"]
    turn(p, "Elbow_R", rot(X, -6 * lifted))
    breathe(p, t + 0.4, 3.4)
    return p


def point_card(t: float, _: float) -> Pose:
    """Glance down at the card, point at it twice, look back up while still pointing, then relax.

    Cards line up from the left edge of the screen under Jarvis, so the viewer-left hand points down.
    """
    p = stand(0.75 - 1.45 * ease(t, 0.0, 0.7) + 1.45 * ease(t, 2.45, 3.25))
    look, out = pulse(t, 0.0, 0.45, 1.45, 1.95), pulse(t, 0.14, 0.80, 2.3, 3.05)
    back = out - min(look, out)
    p.hips.z -= 0.0040 * pulse(t, 0.0, 0.2, 0.2, 0.5)
    turn(p, "Hips", spine(yaw=-2 * out))
    turn(p, "Torso", spine(pitch=2.0 * out, yaw=-3 * out))
    turn(p, "Chest", spine(pitch=2.5 * out, roll=-1.5 * out, yaw=-3 * out))
    turn(p, "Neck", spine(pitch=5 * look - 1.5 * back, yaw=-4 * look + 3 * back))
    turn(p, "Head", spine(pitch=11 * look - 2.5 * back, yaw=-8 * look + 5 * back, roll=-1.5 * look - 3.5 * back))
    # Two small dips of the hand, "this one here", the second softer than the first.
    dip = pulse(t, 0.82, 0.98, 1.00, 1.18) + 0.6 * pulse(t, 1.22, 1.38, 1.40, 1.60)
    wrist = Vector((-0.196, -0.215, 0.052 - 0.030 * dip))
    target = {
        **arm_reach("L", Vector((-0.156, 0.002, 0.137)), wrist, Vector((-0.80, 0.35, -0.75)),
                    Vector((-0.12, -0.20 + 0.10 * dip, -0.96)), Vector((0.55, 0.80, -0.22))),
        **hand_pose("L", (4, 5, 4), (58, 66, 34), (64, 70, 36), (68, 72, 38), thumb=(12, 24)),
    }
    p = move(p, target, t, 0.14, 0.82)
    p = move(p, {j: q for j, q in stand(0.75).items() if j.endswith("_L")}, t, 2.3, 3.05)
    p["Arm_R"] = rot(Y, -2.5 * out) @ p["Arm_R"]
    breathe(p, t + 0.4, 3.4)
    return p


# name: (pose function, seconds, loops)
CLIPS = {
    "Idle_Loop": (idle, 14.0, True),
    "Wave_Hello": (wave_hello, 3.3, False),
    "Thinking_Loop": (thinking, 10.0, True),
    "Point_Card": (point_card, 3.4, False),
}


# --- Dynamics ---------------------------------------------------------------------------------


def hang(pose: Pose, side: str) -> None:
    """A loose arm keeps pointing down: undo most of the torso lean at the shoulder."""
    lean = pose["Hips"] @ pose["Torso"] @ pose["Chest"]
    down = lean.inverted() @ Vector((0, 0, -1))
    arm = pose[f"Arm_{side}"]
    loose = max(0.0, (arm @ Vector((0, 0, -1))).dot(Vector((0, 0, -1)))) ** 3
    fix = Vector((0, 0, -1)).rotation_difference(down)
    pose[f"Arm_{side}"] = Quaternion().slerp(fix, 0.7 * loose) @ arm


def simulate(fn, seconds: float, loops: bool) -> tuple[list[str], np.ndarray, np.ndarray]:
    """Sample a clip and run every joint through its spring. Loops settle for one lap first."""
    n = round(seconds * FPS)
    poses = []
    for i in range(n if loops else n + 1):
        p = fn(i / FPS, seconds)
        for side, _ in SIDES:
            hang(p, side)
        poses.append(p)
    joints = sorted(poses[0])
    quats = np.array([[p[j][:] for j in joints] for p in poses])
    for i in range(1, len(quats)):
        quats[i] *= np.where((quats[i] * quats[i - 1]).sum(-1, keepdims=True) < 0, -1, 1)
    hips = np.array([p.hips[:] for p in poses])
    freq = np.array([2 * math.pi * RESPONSE[group_of(j)][1] for j in joints])
    damp = np.array([RESPONSE[group_of(j)][2] for j in joints])

    target = np.concatenate([quats.reshape(len(poses), -1), hips], axis=1)
    freq = np.concatenate([np.repeat(freq, 4), [2 * math.pi * RESPONSE["Hips"][1]] * 3])
    damp = np.concatenate([np.repeat(damp, 4), [RESPONSE["Hips"][2]] * 3])
    # Feed the target's velocity forward so the springs shape motion without adding heavy delay.
    vel = (np.roll(target, -1, 0) - np.roll(target, 1, 0)) * FPS / 2
    if not loops:
        vel[0] = vel[-1] = 0
    x, v = target[0].copy(), vel[0].copy()
    dt = 1 / (FPS * SUBSTEPS)
    laps = 2 if loops else 1
    out = np.zeros_like(target)
    for i in range(laps * len(poses)):
        k = i % len(poses)
        out[k] = x
        nxt = (k + 1) % len(poses) if loops else min(k + 1, len(poses) - 1)
        for s in range(SUBSTEPS):
            u = (s + 1) / SUBSTEPS
            goal, goal_v = target[k] * (1 - u) + target[nxt] * u, vel[k] * (1 - u) + vel[nxt] * u
            v += (freq**2 * (goal - x) + 2 * damp * freq * (0.6 * goal_v - v)) * dt
            x = x + v * dt
    quats = out[:, :-3].reshape(quats.shape)
    quats /= np.linalg.norm(quats, axis=-1, keepdims=True)
    return joints, quats, out[:, -3:]


def solve_leg(side: str, hips_loc: Vector, hips_rot: Quaternion) -> dict[str, Quaternion]:
    """Hip, knee and ankle rotations that keep the sole flat on its mark."""
    s = SIGN[side]
    joint = Vector((HIP_JOINT.x * s, HIP_JOINT.y, HIP_JOINT.z)) - HIPS
    foot = Vector((STANCE_X * s, 0.004, ANKLE_HEIGHT))
    d = hips_rot.inverted() @ (foot - (hips_loc + hips_rot @ joint))
    a, b = THIGH_LEN, SHIN_LEN
    dist = min(d.length, (a + b) * 0.9995)
    flex = math.acos((dist * dist - a * a - b * b) / (2 * a * b))
    toe = rot(Z, TOE_OUT_DEG * s)
    reach = toe @ Vector((0, b * math.sin(flex), -a - b * math.cos(flex)))
    leg = reach.rotation_difference(d) @ toe
    knee = Quaternion(X, flex)
    return {f"Leg_{side}": leg, f"Knee_{side}": knee, f"Ankle_{side}": (hips_rot @ leg @ knee).inverted() @ toe}


def bake(name: str) -> int:
    """Key every joint on every frame of a clip; returns its last frame."""
    fn, seconds, loops = CLIPS[name]
    joints, quats, hips = simulate(fn, seconds, loops)
    frames = list(range(len(quats))) + ([0] if loops else [])
    channels: dict[str, list] = {j: [quats[f, i] for f in frames] for i, j in enumerate(joints)}
    hips_loc = [HIPS + Vector(hips[f]) for f in frames]
    for k, loc in enumerate(hips_loc):
        turned = Quaternion(channels["Hips"][k])
        for side, _ in SIDES:
            for j, q in solve_leg(side, loc, turned).items():
                channels.setdefault(j, []).append(np.array(q[:]))
    for j, rows in channels.items():
        obj = bpy.data.objects[j]
        obj.rotation_mode = "QUATERNION"
        rows = np.array(rows)
        for i in range(1, len(rows)):
            if rows[i] @ rows[i - 1] < 0:
                rows[i] = -rows[i]
        key_channel(obj, name, "rotation_quaternion", rows)
    key_channel(bpy.data.objects["Hips"], name, "location", np.array([v[:] for v in hips_loc]))
    return len(frames) - 1


def key_channel(obj: bpy.types.Object, clip: str, path: str, rows: np.ndarray) -> None:
    data = obj.animation_data or obj.animation_data_create()
    action = data.action
    if action is None:
        action = bpy.data.actions.new(f"{clip}__{obj.name}")
        data.action = action
    for c in range(rows.shape[1]):
        curve = action.fcurve_ensure_for_datablock(obj, path, index=c)
        curve.keyframe_points.add(len(rows))
        co = np.column_stack([np.arange(len(rows)), rows[:, c]]).astype(np.float32)
        curve.keyframe_points.foreach_set("co", co.ravel())
        for kp in curve.keyframe_points:
            kp.interpolation = "LINEAR"
        curve.update()


def clear_animation() -> None:
    for o in bpy.data.objects:
        o.animation_data_clear()


# --- Output -----------------------------------------------------------------------------------


def setup_preview(width: int, height: int, full_body: bool) -> None:
    """The app's camera and roughly its three-light studio, on the live screen's background."""
    scene = bpy.context.scene
    scene.render.engine = "BLENDER_WORKBENCH"
    scene.display.shading.light = "STUDIO"
    scene.display.shading.color_type = "MATERIAL"
    scene.display.shading.show_cavity = True
    scene.display.shading.show_shadows = False
    scene.display.render_aa = "8"
    for mat in bpy.data.materials:
        bsdf = mat.node_tree.nodes.get("Principled BSDF") if mat.node_tree else None
        if bsdf and not bsdf.inputs["Base Color"].is_linked:
            mat.diffuse_color = bsdf.inputs["Base Color"].default_value
    bpy.data.materials["Mat_EyeScanline"].diffuse_color = (1.0, 0.45, 0.05, 1)
    bpy.data.materials["Mat_EyeHalo"].diffuse_color = (1.0, 0.4, 0.05, 0.0)
    bpy.data.materials["Mat_VisorGlass"].diffuse_color = (0.0, 0.0, 0.0, 0.0)
    scene.render.film_transparent = False
    world = bpy.data.worlds.new("Preview")
    world.color = (0.90, 0.87, 0.82)
    scene.world = world
    scene.view_settings.view_transform = "Standard"
    cam = bpy.data.objects.new("Preview_Cam", bpy.data.cameras.new("Preview_Cam"))
    scene.collection.objects.link(cam)
    scene.camera = cam
    cam.data.sensor_fit = "VERTICAL"
    cam.data.angle = math.radians(30)
    eye, aim = ((0, -2.48, 0.64), (0, 0, 0.60)) if full_body else ((0, -1.94, 0.79), (0, 0, 0.76))
    cam.location = eye
    cam.rotation_euler = (Vector(aim) - Vector(eye)).to_track_quat("-Z", "Y").to_euler()
    scene.render.resolution_x, scene.render.resolution_y = width, height


def render_preview(name: str, full_body: bool) -> Path:
    import imageio_ffmpeg
    from PIL import Image

    scene = bpy.context.scene
    clear_animation()
    end = bake(name)
    tmp = Path(tempfile.mkdtemp(prefix="jarvis_anim_"))
    out = WORK_DIR / f"{name}{'_full' if full_body else ''}.mp4"
    size = (scene.render.resolution_x, scene.render.resolution_y)
    writer = imageio_ffmpeg.write_frames(str(out), size, fps=FPS, quality=8, macro_block_size=2)
    writer.send(None)
    for f in range(end + 1):
        scene.frame_set(f)
        scene.render.filepath = str(tmp / "f.png")
        bpy.ops.render.render(write_still=True)
        writer.send(np.array(Image.open(tmp / "f.png").convert("RGB")).tobytes())
    writer.close()
    shutil.rmtree(tmp)
    print(f"Rendered {out.name}: {end + 1} frames")
    return out


def export_glb(out: Path) -> None:
    """Bake all clips onto NLA tracks; tracks that share a name become one glTF animation."""
    tracks: dict[str, list] = {}
    for name in CLIPS:
        clear_animation()
        end = bake(name)
        for o in bpy.data.objects:
            if o.animation_data and o.animation_data.action:
                action = o.animation_data.action
                action.use_fake_user = True
                tracks.setdefault(o.name, []).append((name, action, end))
    clear_animation()
    for obj_name, clips in tracks.items():
        o = bpy.data.objects[obj_name]
        data = o.animation_data_create()
        for name, action, end in clips:
            track = data.nla_tracks.new()
            track.name = name
            strip = track.strips.new(name, 0, action)
            strip.action_slot = action.slots[0]
            strip.frame_start, strip.frame_end = 0.0, float(end)
        o.rotation_quaternion = Quaternion()
    out.parent.mkdir(parents=True, exist_ok=True)
    bpy.context.scene.render.fps = FPS
    bpy.ops.export_scene.gltf(
        filepath=str(out),
        export_format="GLB",
        export_animations=True,
        export_animation_mode="NLA_TRACKS",
        export_nla_strips=True,
        export_force_sampling=True,
        export_frame_step=1,
        export_optimize_animation_size=True,
        export_yup=True,
        export_apply=False,
    )
    print(f"Exported {out.name}: {len(CLIPS)} clips, {out.stat().st_size:,} bytes")


def main() -> None:
    parser = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    parser.add_argument("--preview", nargs="*", metavar="CLIP", choices=list(CLIPS), help="render MP4s into the work folder")
    parser.add_argument("--full-body", action="store_true", help="preview with the full-body camera")
    parser.add_argument("--export-glb", action="store_true", help="write the model the Android app ships")
    args = parser.parse_args()
    bpy.ops.wm.open_mainfile(filepath=str(RIGGED_BLEND))
    if args.preview is not None:
        setup_preview(480, 640, args.full_body)
        for name in args.preview or CLIPS:
            render_preview(name, args.full_body)
    if args.export_glb:
        bpy.ops.wm.open_mainfile(filepath=str(RIGGED_BLEND))
        export_glb(ANDROID_GLB)


if __name__ == "__main__":
    main()
