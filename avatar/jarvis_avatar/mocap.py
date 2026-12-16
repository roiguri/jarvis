"""MediaPipe Pose human-motion importer -> Rive Rig v2 `<LinearAnimation>` RML.

Record a short 2-5s video of a real person waving, explaining, or pointing, then:

    PYTHONPATH=avatar avatar/.venv/bin/python -m jarvis_avatar mocap \
      --video wave.mp4 --name gesture_wave_human --id 0:120 --out wave.rml

Paste the generated `<LinearAnimation>` directly into `avatar/rive/scene.rml`!
"""

from __future__ import annotations

from dataclasses import dataclass
import math
from pathlib import Path
import subprocess
import tempfile

import imageio_ffmpeg
import numpy as np
from PIL import Image
from scipy.signal import savgol_filter


# Jarvis Rig v2 rest angles in screen coordinates (y-down, 0=+X right, pi/2=+Y down)
# Viewer-left arm hangs down-left (~112 deg = 1.95 rad); viewer-right arm hangs down-right (~72 deg = 1.26 rad)
REST_ARM_LEFT_UPPER = 1.95
REST_ARM_LEFT_FOREARM = 1.78
REST_ARM_RIGHT_UPPER = 1.26
REST_ARM_RIGHT_FOREARM = 1.15


@dataclass(frozen=True)
class PoseLandmarks2D:
    """Normalized 2D upper-body landmarks in image space (x right, y down, 0..1)."""

    # Viewer-left side of image (subject's right arm when facing camera)
    vleft_shoulder: tuple[float, float]
    vleft_elbow: tuple[float, float]
    vleft_wrist: tuple[float, float]
    # Viewer-right side of image (subject's left arm when facing camera)
    vright_shoulder: tuple[float, float]
    vright_elbow: tuple[float, float]
    vright_wrist: tuple[float, float]
    # Torso / head reference
    hip_center: tuple[float, float]
    nose: tuple[float, float]


@dataclass(frozen=True)
class RigPoseFrame:
    """Solved Rig v2 joint rotations (radians) + automatic Solo hand IDs."""

    torso_rot: float          # objectId 0:10
    head_tilt: float          # objectId 0:11
    arm_l_upper: float        # objectId 0:18
    arm_l_forearm: float      # objectId 0:19
    arm_r_upper: float        # objectId 0:21
    arm_r_forearm: float      # objectId 0:22
    hand_left_solo_id: str    # 0:90 relaxed, 0:91 wave_front, 0:92 open_left
    hand_right_solo_id: str   # 0:93 relaxed, 0:94 open_right, 0:95 point_right


def _vec_angle(p0: tuple[float, float], p1: tuple[float, float]) -> float:
    return math.atan2(p1[1] - p0[1], p1[0] - p0[0])


def _wrap_pi(rad: float) -> float:
    while rad > math.pi:
        rad -= 2.0 * math.pi
    while rad < -math.pi:
        rad += 2.0 * math.pi
    return rad


def solve_rig_angles(lm: PoseLandmarks2D) -> RigPoseFrame:
    """Convert 2D human upper-body landmarks into Rig v2 joint rotations & hand swaps."""
    sh_mid = (
        0.5 * (lm.vleft_shoulder[0] + lm.vright_shoulder[0]),
        0.5 * (lm.vleft_shoulder[1] + lm.vright_shoulder[1]),
    )
    # Torso lean relative to vertical up (-pi/2)
    torso_vec = _vec_angle(lm.hip_center, sh_mid)
    torso_rot = max(-0.18, min(0.18, _wrap_pi(torso_vec - (-math.pi / 2.0)) * 0.5))

    # Head tilt relative to vertical up
    head_vec = _vec_angle(sh_mid, lm.nose)
    head_tilt = max(-0.22, min(0.22, _wrap_pi(head_vec - (-math.pi / 2.0)) * 0.6))

    # Viewer-left arm (0:18 upper, 0:19 forearm)
    al_u_abs = _vec_angle(lm.vleft_shoulder, lm.vleft_elbow)
    al_f_abs = _vec_angle(lm.vleft_elbow, lm.vleft_wrist)
    arm_l_upper = _wrap_pi(al_u_abs - REST_ARM_LEFT_UPPER - torso_rot)
    arm_l_forearm = _wrap_pi((al_f_abs - al_u_abs) - (REST_ARM_LEFT_FOREARM - REST_ARM_LEFT_UPPER))

    # Viewer-right arm (0:21 upper, 0:22 forearm)
    ar_u_abs = _vec_angle(lm.vright_shoulder, lm.vright_elbow)
    ar_f_abs = _vec_angle(lm.vright_elbow, lm.vright_wrist)
    arm_r_upper = _wrap_pi(ar_u_abs - REST_ARM_RIGHT_UPPER - torso_rot)
    arm_r_forearm = _wrap_pi((ar_f_abs - ar_u_abs) - (REST_ARM_RIGHT_FOREARM - REST_ARM_RIGHT_UPPER))

    # Automatic anatomical Solo hand selection
    # If viewer-left wrist is raised above shoulder -> palm-forward wave hand (0:91)
    if lm.vleft_wrist[1] < lm.vleft_shoulder[1] - 0.02:
        hl_solo = "0:91"
    else:
        hl_solo = "0:90"

    # If viewer-right wrist is extended cleanly outward to the right near shoulder height -> pointing hand (0:95)
    sh_span = max(0.05, abs(lm.vright_shoulder[0] - lm.vleft_shoulder[0]))
    if (
        lm.vright_wrist[0] > lm.vright_shoulder[0] + sh_span * 0.85
        and abs(lm.vright_wrist[1] - lm.vright_shoulder[1]) < sh_span * 0.7
    ):
        hr_solo = "0:95"
    else:
        hr_solo = "0:93"

    return RigPoseFrame(
        torso_rot=torso_rot,
        head_tilt=head_tilt,
        arm_l_upper=arm_l_upper,
        arm_l_forearm=arm_l_forearm,
        arm_r_upper=arm_r_upper,
        arm_r_forearm=arm_r_forearm,
        hand_left_solo_id=hl_solo,
        hand_right_solo_id=hr_solo,
    )


def smooth_pose_sequence(poses: list[RigPoseFrame], window: int = 7) -> list[RigPoseFrame]:
    """Smooth joint rotation curves with Savitzky-Golay filter to remove webcam jitter."""
    n = len(poses)
    if n < 5:
        return poses
    win = min(window, n if n % 2 == 1 else n - 1)
    if win < 5:
        return poses

    def _filt(vals: list[float]) -> np.ndarray:
        unwrapped = np.unwrap(np.array(vals, dtype=np.float64))
        return savgol_filter(unwrapped, window_length=win, polyorder=2)

    t_r = _filt([p.torso_rot for p in poses])
    h_t = _filt([p.head_tilt for p in poses])
    alu = _filt([p.arm_l_upper for p in poses])
    alf = _filt([p.arm_l_forearm for p in poses])
    aru = _filt([p.arm_r_upper for p in poses])
    arf = _filt([p.arm_r_forearm for p in poses])

    return [
        RigPoseFrame(
            torso_rot=float(t_r[i]),
            head_tilt=float(h_t[i]),
            arm_l_upper=float(alu[i]),
            arm_l_forearm=float(alf[i]),
            arm_r_upper=float(aru[i]),
            arm_r_forearm=float(arf[i]),
            hand_left_solo_id=poses[i].hand_left_solo_id,
            hand_right_solo_id=poses[i].hand_right_solo_id,
        )
        for i in range(n)
    ]


def export_rml_animation(
    poses: list[RigPoseFrame],
    *,
    name: str,
    anim_id: str = "0:120",
    src_fps: float = 30.0,
    target_fps: int = 60,
    sample_step: int = 3,
    loop: bool = True,
) -> str:
    """Emit a ready-to-paste Rive `<LinearAnimation>` XML block for Rig v2."""
    if not poses:
        raise ValueError("Cannot export empty pose sequence")

    scale = target_fps / max(1.0, src_fps)
    duration = max(1, int(round((len(poses) - 1) * scale)))
    indices = list(range(0, len(poses), max(1, sample_step)))
    if indices[-1] != len(poses) - 1:
        indices.append(len(poses) - 1)

    def _keyed_rot(obj_id: str, getter) -> str:
        lines = [
            f'            <KeyedObject objectId="{obj_id}">',
            '                <KeyedProperty propertyKey="15">',
        ]
        for k, idx in enumerate(indices):
            frame = int(round(idx * scale))
            val = getter(poses[idx])
            if k < len(indices) - 1:
                lines.append(
                    f'                    <KeyFrameDouble value="{val:.4f}" frame="{frame}" interpolationType="cubic">'
                    '<CubicEaseInterpolator x1="0.42" y1="0" x2="0.58" y2="1"/></KeyFrameDouble>'
                )
            else:
                lines.append(
                    f'                    <KeyFrameDouble value="{val:.4f}" frame="{frame}" interpolationType="linear"/>'
                )
        lines.append("                </KeyedProperty>")
        lines.append("            </KeyedObject>")
        return "\n".join(lines)

    def _keyed_solo(obj_id: str, getter) -> str:
        lines = [
            f'            <KeyedObject objectId="{obj_id}">',
            '                <KeyedProperty propertyKey="296">',
        ]
        last_val = None
        for idx in indices:
            val = getter(poses[idx])
            if val != last_val:
                frame = int(round(idx * scale))
                lines.append(f'                    <KeyFrameId value="{val}" frame="{frame}"/>')
                last_val = val
        lines.append("                </KeyedProperty>")
        lines.append("            </KeyedObject>")
        return "\n".join(lines)

    loop_attr = ' loopValue="loop"' if loop else ""
    blocks = [
        f'        <LinearAnimation fps="{target_fps}" duration="{duration}"{loop_attr} name="{name}" id="{anim_id}">',
        _keyed_rot("0:10", lambda p: p.torso_rot),
        _keyed_rot("0:18", lambda p: p.arm_l_upper),
        _keyed_rot("0:19", lambda p: p.arm_l_forearm),
        _keyed_rot("0:21", lambda p: p.arm_r_upper),
        _keyed_rot("0:22", lambda p: p.arm_r_forearm),
        _keyed_solo("0:24", lambda p: p.hand_left_solo_id),
        _keyed_solo("0:25", lambda p: p.hand_right_solo_id),
        "        </LinearAnimation>",
    ]
    return "\n".join(blocks) + "\n"


def extract_landmarks_from_video(video_path: Path, *, sample_fps: int = 24) -> list[PoseLandmarks2D]:
    """Extract 2D human upper-body landmarks from a reference video using MediaPipe Pose."""
    try:
        import mediapipe as mp
    except ImportError as exc:
        raise RuntimeError(
            "MediaPipe is not installed in avatar/.venv. Install it with:\n"
            "  avatar/.venv/bin/pip install mediapipe"
        ) from exc

    if not video_path.exists():
        raise FileNotFoundError(f"Video not found: {video_path}")

    ffmpeg = imageio_ffmpeg.get_ffmpeg_exe()
    landmarks_out: list[PoseLandmarks2D] = []

    with tempfile.TemporaryDirectory(prefix="jarvis_mocap_") as tmp:
        tmp_dir = Path(tmp)
        subprocess.run(
            [
                ffmpeg,
                "-y",
                "-loglevel",
                "error",
                "-i",
                str(video_path),
                "-vf",
                f"fps={sample_fps},scale=480:-2",
                str(tmp_dir / "f_%05d.png"),
            ],
            check=True,
        )
        frame_files = sorted(tmp_dir.glob("f_*.png"))
        pose_cls = mp.solutions.pose.Pose
        with pose_cls(static_image_mode=False, model_complexity=1) as pose:
            for fp in frame_files:
                rgb = np.array(Image.open(fp).convert("RGB"))
                res = pose.process(rgb)
                if not res.pose_landmarks:
                    continue
                lm = res.pose_landmarks.landmark
                # MediaPipe indices (when facing camera, subject's right=12/14/16 is viewer-left!)
                landmarks_out.append(
                    PoseLandmarks2D(
                        vleft_shoulder=(lm[12].x, lm[12].y),
                        vleft_elbow=(lm[14].x, lm[14].y),
                        vleft_wrist=(lm[16].x, lm[16].y),
                        vright_shoulder=(lm[11].x, lm[11].y),
                        vright_elbow=(lm[13].x, lm[13].y),
                        vright_wrist=(lm[15].x, lm[15].y),
                        hip_center=(0.5 * (lm[23].x + lm[24].x), 0.5 * (lm[23].y + lm[24].y)),
                        nose=(lm[0].x, lm[0].y),
                    )
                )
    return landmarks_out
