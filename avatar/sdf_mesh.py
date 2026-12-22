"""Signed-distance-field modelling helpers for the procedural Jarvis model.

Every shell is described as a distance function over numpy point arrays (N, 3), so seams, cut-outs
and joints all get the same moulded fillet from one smooth min/max. `mesh_object` turns a field into
a decimated Blender mesh whose shading normals come from the field itself, not from the triangles.
"""

from collections.abc import Callable

import bpy
import numpy as np

Field = Callable[[np.ndarray], np.ndarray]


# --- Primitives -------------------------------------------------------------------------------


def _length(v: np.ndarray) -> np.ndarray:
    return np.sqrt(np.einsum("ij,ij->i", v, v))


def ellipsoid(p: np.ndarray, center, radii) -> np.ndarray:
    r = np.asarray(radii, float)
    q = p - np.asarray(center, float)
    k0 = _length(q / r)
    k1 = _length(q / (r * r))
    return np.where(k1 > 1e-9, k0 * (k0 - 1.0) / np.maximum(k1, 1e-9), -r.min())


def superellipsoid(p: np.ndarray, center, radii, power: float) -> np.ndarray:
    """Ellipsoid with squarer shoulders as `power` rises above 2 (gradient-normalised distance)."""
    r = np.asarray(radii, float)
    q = np.abs((p - np.asarray(center, float)) / r) + 1e-9
    s = np.sum(q**power, axis=1)
    f = s ** (1.0 / power)
    grad = (q ** (power - 1.0)) * (s ** (1.0 / power - 1.0))[:, None] / r
    return (f - 1.0) / np.maximum(_length(grad), 1e-6)


def rounded_box(p: np.ndarray, center, half, radius: float) -> np.ndarray:
    q = np.abs(p - np.asarray(center, float)) - (np.asarray(half, float) - radius)
    return _length(np.maximum(q, 0.0)) + np.minimum(q.max(axis=1), 0.0) - radius


def capsule(p: np.ndarray, a, b, ra: float, rb: float | None = None) -> np.ndarray:
    rb = ra if rb is None else rb
    a, b = np.asarray(a, float), np.asarray(b, float)
    ab = b - a
    t = np.clip((p - a) @ ab / (ab @ ab), 0.0, 1.0)
    return _length(p - a - t[:, None] * ab) - (ra + (rb - ra) * t)


def cylinder(p: np.ndarray, center, axis, radius: float, half: float, fillet: float = 0.0) -> np.ndarray:
    q = p - np.asarray(center, float)
    ax = np.asarray(axis, float)
    ax = ax / np.linalg.norm(ax)
    h = q @ ax
    r = _length(q - h[:, None] * ax)
    dr, dh = r - (radius - fillet), np.abs(h) - (half - fillet)
    return np.hypot(np.maximum(dr, 0.0), np.maximum(dh, 0.0)) + np.minimum(np.maximum(dr, dh), 0.0) - fillet


def torus(p: np.ndarray, center, axis, major: float, minor: float) -> np.ndarray:
    q = p - np.asarray(center, float)
    ax = np.asarray(axis, float)
    ax = ax / np.linalg.norm(ax)
    h = q @ ax
    return np.hypot(_length(q - h[:, None] * ax) - major, h) - minor


def halfspace(p: np.ndarray, point, normal) -> np.ndarray:
    """Negative on the side `normal` points away from."""
    n = np.asarray(normal, float)
    return (p - np.asarray(point, float)) @ (n / np.linalg.norm(n))


def loft(p: np.ndarray, zs, rx, ry, power: float = 2.0, cx=0.0, cy=0.0) -> np.ndarray:
    """Side wall of a vertical body whose (super)elliptical section follows smooth key values over z."""
    z = p[:, 2]
    a, b = smooth_interp(z, zs, rx), smooth_interp(z, zs, ry)
    x = p[:, 0] - (smooth_interp(z, zs, cx) if np.ndim(cx) else cx)
    y = p[:, 1] - (smooth_interp(z, zs, cy) if np.ndim(cy) else cy)
    qx, qy = np.abs(x / a) + 1e-9, np.abs(y / b) + 1e-9
    s = qx**power + qy**power
    f = s ** (1.0 / power)
    gx = qx ** (power - 1.0) * s ** (1.0 / power - 1.0) / a
    gy = qy ** (power - 1.0) * s ** (1.0 / power - 1.0) / b
    return (f - 1.0) / np.maximum(np.hypot(gx, gy), 1e-6)


def smooth_interp(x: np.ndarray, xs, ys) -> np.ndarray:
    """Monotone cubic (PCHIP) interpolation, clamped at both ends."""
    xs, ys = np.asarray(xs, float), np.asarray(ys, float)
    if xs[0] > xs[-1]:
        xs, ys = xs[::-1], ys[::-1]
    h, d = np.diff(xs), np.diff(ys) / np.diff(xs)
    m = np.zeros_like(ys)
    if len(xs) > 2:
        same = d[:-1] * d[1:] > 0
        w1, w2 = 2 * h[1:] + h[:-1], h[1:] + 2 * h[:-1]
        with np.errstate(divide="ignore", invalid="ignore"):
            hm = (w1 + w2) / (w1 / d[:-1] + w2 / d[1:])
        m[1:-1] = np.where(same, hm, 0.0)
    m[0], m[-1] = d[0], d[-1]
    x = np.clip(x, xs[0], xs[-1])
    i = np.clip(np.searchsorted(xs, x) - 1, 0, len(xs) - 2)
    t = (x - xs[i]) / h[i]
    t2, t3 = t * t, t * t * t
    return (
        (2 * t3 - 3 * t2 + 1) * ys[i]
        + (t3 - 2 * t2 + t) * h[i] * m[i]
        + (-2 * t3 + 3 * t2) * ys[i + 1]
        + (t3 - t2) * h[i] * m[i + 1]
    )


# --- Smooth booleans --------------------------------------------------------------------------


def union(a: np.ndarray, b: np.ndarray, k: float = 0.0) -> np.ndarray:
    if k <= 0.0:
        return np.minimum(a, b)
    h = np.maximum(k - np.abs(a - b), 0.0) / k
    return np.minimum(a, b) - h * h * k * 0.25


def intersect(a: np.ndarray, b: np.ndarray, k: float = 0.0) -> np.ndarray:
    return -union(-a, -b, k)


def cut(a: np.ndarray, b: np.ndarray, k: float = 0.0) -> np.ndarray:
    """`a` minus `b`, with the resulting edge rounded over `k`."""
    return intersect(a, -b, k)


def groove(body: np.ndarray, seam: np.ndarray, width: float, depth: float) -> np.ndarray:
    """Press a soft V-groove into `body` wherever the `seam` surface crosses it."""
    return body + depth * np.exp(-((seam / width) ** 2))


# --- Meshing ----------------------------------------------------------------------------------


def _gradient(f: Field, p: np.ndarray, e: float) -> np.ndarray:
    g = np.empty_like(p)
    for i in range(3):
        d = np.zeros(3)
        d[i] = e
        g[:, i] = (f(p + d) - f(p - d)) / (2 * e)
    return g


def _evaluate(f: Field, p: np.ndarray, chunk: int = 400_000) -> np.ndarray:
    return np.concatenate([f(p[i : i + chunk]) for i in range(0, len(p), chunk)])


def surface_nets(f: Field, lo, hi, voxel: float, block: int = 8) -> tuple[np.ndarray, np.ndarray]:
    """Mesh the zero level of `f` inside a box. Returns (vertices, quads)."""
    lo, hi = np.asarray(lo, float), np.asarray(hi, float)
    nb = np.ceil((hi - lo) / (voxel * block)).astype(int)
    n = nb * block + 1

    # Only blocks near the surface are sampled finely; the bound is loose because fields are inexact.
    centers = np.stack(np.meshgrid(*[np.arange(k) for k in nb], indexing="ij"), -1).reshape(-1, 3)
    size = voxel * block
    near = np.abs(_evaluate(f, lo + (centers + 0.5) * size)) < size * 1.9
    vals = np.full(n, np.nan)
    mask = np.zeros(n, bool)
    for c in centers[near]:
        s = c * block
        mask[s[0] : s[0] + block + 1, s[1] : s[1] + block + 1, s[2] : s[2] + block + 1] = True
    idx = np.argwhere(mask)
    vals[mask] = _evaluate(f, lo + idx * voxel)

    # One vertex per cell with a sign change, at the mean of its edge crossings.
    c = [vals[i : n[0] - 1 + i, j : n[1] - 1 + j, k : n[2] - 1 + k] for i in (0, 1) for j in (0, 1) for k in (0, 1)]
    stack = np.stack(c)
    active = (stack.min(0) < 0) & (stack.max(0) >= 0) & ~np.isnan(stack).any(0)
    cells = np.argwhere(active)
    cv = stack[:, active]
    corner = np.array([(i, j, k) for i in (0, 1) for j in (0, 1) for k in (0, 1)], float)
    acc, cnt = np.zeros((len(cells), 3)), np.zeros(len(cells))
    for a in range(8):
        for b in range(a + 1, 8):
            if np.abs(corner[a] - corner[b]).sum() != 1:
                continue
            hit = (cv[a] < 0) != (cv[b] < 0)
            t = np.where(hit, cv[a] / np.where(hit, cv[a] - cv[b], 1.0), 0.0)
            acc += np.where(hit[:, None], corner[a] + t[:, None] * (corner[b] - corner[a]), 0.0)
            cnt += hit
    verts = lo + (cells + acc / cnt[:, None]) * voxel

    ids = np.full(active.shape, -1)
    ids[tuple(cells.T)] = np.arange(len(cells))
    quads = []
    for ax in range(3):
        u, v = (ax + 1) % 3, (ax + 2) % 3
        a = vals[tuple(slice(0, n[i] - 1) for i in range(3))]
        shift = [slice(0, n[i] - 1) for i in range(3)]
        shift[ax] = slice(1, n[ax])
        b = vals[tuple(shift)]
        edge = np.argwhere(((a < 0) != (b < 0)) & ~np.isnan(a) & ~np.isnan(b))
        edge = edge[(edge[:, u] > 0) & (edge[:, v] > 0)]
        du, dv = np.eye(3, dtype=int)[u], np.eye(3, dtype=int)[v]
        q = np.stack([ids[tuple((edge - o).T)] for o in (du + dv, dv, 0 * du, du)], 1)
        inside_low = a[tuple(edge.T)] < 0
        q = np.where(inside_low[:, None], q, q[:, ::-1])
        quads.append(q[(q >= 0).all(1)])
    return verts, np.concatenate(quads)


def mesh_object(
    name: str,
    f: Field,
    lo,
    hi,
    materials,
    voxel: float = 0.0016,
    tris: int = 6000,
    parent: bpy.types.Object | None = None,
    location=(0.0, 0.0, 0.0),
    paint: Callable[[np.ndarray], np.ndarray] | None = None,
) -> bpy.types.Object:
    """Build a smooth-shaded object from `f`; `paint(centroids)` picks each face's material slot."""
    verts, quads = surface_nets(f, lo, hi, voxel)
    if not len(quads):
        raise ValueError(f"{name}: no surface inside the sampling box")
    for _ in range(3):
        g = _gradient(f, verts, voxel * 0.25)
        step = f(verts) / np.maximum(np.einsum("ij,ij->i", g, g), 0.05)
        verts = verts - np.clip(step, -voxel, voxel)[:, None] * g

    mesh = bpy.data.meshes.new(name)
    mesh.from_pydata(verts.tolist(), [], quads.tolist())
    obj = bpy.data.objects.new(name, mesh)
    bpy.context.collection.objects.link(obj)
    if len(quads) * 2 > tris:
        mod = obj.modifiers.new("Decimate", "DECIMATE")
        mod.ratio = tris / (len(quads) * 2)
        mod.use_collapse_triangulate = True
        bpy.context.view_layer.objects.active = obj
        bpy.ops.object.modifier_apply(modifier=mod.name)
        mesh = obj.data

    n = len(mesh.vertices)
    co = np.empty(n * 3)
    mesh.vertices.foreach_get("co", co)
    co = co.reshape(-1, 3)
    for m in materials if isinstance(materials, (list, tuple)) else [materials]:
        mesh.materials.append(m)
    if paint is not None:
        cen = np.empty(len(mesh.polygons) * 3)
        mesh.polygons.foreach_get("center", cen)
        mesh.polygons.foreach_set("material_index", paint(cen.reshape(-1, 3)).astype(int))
    mesh.polygons.foreach_set("use_smooth", np.ones(len(mesh.polygons), bool))
    normals = _gradient(f, co, voxel * 0.5)
    normals /= np.maximum(_length(normals), 1e-9)[:, None]
    mesh.normals_split_custom_set_from_vertices(normals.tolist())
    mesh.update()
    obj.parent = parent
    obj.location = location
    return obj
