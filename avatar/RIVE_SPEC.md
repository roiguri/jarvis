# Jarvis Full-Body Rive Rig & State Machine Spec

This document defines the exact Rive contract shared by:
1. The **offline video generator** (`avatar/` in Phase 2 — supports both full-body and bust crops)
2. The **future live voice chat UI** (Android `rive-android` / Web `@rive-app/canvas` in Phase 3)

Machine-readable contract: [`avatar/contract.json`](./contract.json).
Visual reference: [`avatar/assets/jarvis_fullbody_ref.png`](./assets/jarvis_fullbody_ref.png).

---

## 1. Import `jarvis.svg` into Rive

1. Open [rive.app](https://rive.app) and create a new file.
2. Create an Artboard named **`Jarvis`** with size **`512 × 680`** (transparent background so both light `#f8f4ee` and dark `#12161c` themes work automatically).
3. Drag **`avatar/assets/jarvis.svg`** onto the artboard and align it to `(0, 0)`.
4. Notice the limbs are **already nested parent → child** for FK rotation:
   - `upper_body` → `head_group`, `arm_left_upper` → `arm_left_forearm` → `hand_left`, `arm_right_upper` → `arm_right_forearm` → `hand_right`
   - `leg_left_thigh` → `leg_left_shin` → `foot_left`, `leg_right_thigh` → `leg_right_shin` → `foot_right`
5. **Set pivot points** (press `Y` in Rive to freeze/move origin):

| Node | Pivot `(x, y)` | Purpose |
| :--- | :--- | :--- |
| `upper_body` | `(256, 368)` | Waist breathing bob & subtle lean |
| `head_group` | `(256, 214)` | Neck joint (nods & tilts) |
| `eye_left` / `eye_right` | `(255, 154)` / `(300, 154)` | Clean vertical blink scaling |
| `voice_mouth` | `(278, 174)` | Option C minimal LED mouth |
| `chest_atom` | `(304, 264)` | Subtle thinking spin / pulse |
| `arm_left_upper` / `forearm` / `hand_left` | `(180, 260)` / `(148, 330)` / `(135, 392)` | Left arm gestures |
| `arm_right_upper` / `forearm` / `hand_right` | `(322, 260)` / `(346, 330)` / `(374, 388)` | Right arm gestures |
| `leg_left_thigh` / `shin` / `foot_left` | `(224, 414)` / `(220, 496)` / `(214, 594)` | Left leg stance |
| `leg_right_thigh` / `shin` / `foot_right` | `(294, 414)` / `(300, 494)` / `(296, 584)` | Right leg stance |

---

## 2. State Machine Contract (`JarvisSM`)

Create one State Machine named **`JarvisSM`** with these exact inputs:

| Input Name | Type | Range / Values | Purpose |
| :--- | :--- | :--- | :--- |
| `mode` | Number | `0` idle, `1` listening, `2` thinking, `3` speaking | Main state transitions |
| `expression` | Number | `0` neutral, `1` happy, `2` curious, `3` focused | Eye/posture mood |
| `gesture` | Number | `0` none, `1` wave, `2` explain, `3` point | Arm/hand gesture overlay |
| `energy` | Number | `0.0` – `1.0` | Smoothed speech loudness (Option C mouth open + subtle nod + ear glow) |
| `headTilt` | Number | `-1.0` – `1.0` | Subtle head tilt (`-6°` to `+6°`) |
| `blink` | Trigger | — | Quick 180ms blink on `eye_left` & `eye_right` |

> **Start minimal!** You only need `mode`, `energy`, and `blink` wired up for your first speaking test — `gesture`, `expression`, and `headTilt` can be added incrementally without changing any code.

---

## 3. Recommended State Machine Layers

### Layer 1: `Base` (driven by `mode`)
- **`idle`** (loop, 3.0s): `upper_body` Y bobs `0 → -2.5 → 0`; `head_group` Y bobs `0 → -3 → 0` (offset 0.15s); gentle idle arm sway (`±2°`). *(Optional: set `voice_mouth` opacity to `0%` in `idle` if you want resting Jarvis to match the mouthless logo.)*
- **`listening`** (loop, 1.8s): slight forward tilt (`head_group` rotation `+3°`); `ear_left_core` pulses gently; eyes scale `105%`.
- **`thinking`** (loop, 2.0s): eyes glance slightly up-right (`x +3, y -3`); `chest_atom` rotates `0° → 360°`.
- **`speaking`** (loop, 1.5s): `voice_mouth` opacity `100%`; subtle active body cadence.
- Transitions: `Any State → idle/listening/thinking/speaking` with `150ms` blend duration.

### Layer 2: `VoiceMouth` (1D Blend State driven by `energy`)
- Blend between:
  - **`mouth_closed`** (`energy = 0.0`): resting curved amber arc (`mouth_arc`), `head_group` neutral.
  - **`mouth_open`** (`energy = 1.0`): filled rounded amber LED D-mouth (or scaled open mouth shape), `head_group` Y `-2.5` & rotation `-2°`, `ear_left_core` opacity `100%`.

### Layer 3: `Blink` (driven by `blink` trigger)
- **`blink_open`** → on `blink` trigger → **`blink_close`** (one-shot, 180ms: `eye_left` & `eye_right` `scaleY: 100% → 8% → 100%`) → exit time `100%` back to `blink_open`.

### Layer 4: `Gestures` (driven by `gesture`)
- **`gesture_none`** (`gesture == 0`): relaxed A-pose arms.
- **`gesture_wave`** (`gesture == 1`): raise `arm_left_upper` (`+120°`), bend `arm_left_forearm`, wave `hand_left` smoothly.
- **`gesture_explain`** (`gesture == 2`): both forearms raised slightly (~`45°`) with palms open, gently bobbing in sync with speech.
- **`gesture_point`** (`gesture == 3`): extend `arm_right_upper` / `arm_right_forearm` outward (great for pointing at slides/cards next to Jarvis in videos!).

### Layer 5 (Optional): `HeadTilt` (1D Blend State driven by `headTilt`)
- Blend between **`tilt_left`** (`-1.0` → `-6°`) and **`tilt_right`** (`+1.0` → `+6°`).

---

## 4. Export

Export the Rive runtime file (**Export → For newest runtime `.riv`**) and save it to:

```text
avatar/assets/jarvis.riv
```
