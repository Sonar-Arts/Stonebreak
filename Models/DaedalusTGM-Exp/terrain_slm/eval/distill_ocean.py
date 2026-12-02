"""Ocean / continent distillation metrics (agent OM, 2026-12-01): world-wide land and sea for fitting Standard shape 3.

    # EXP-2 world-wide sample (GPU: CUDA_VISIBLE_DEVICES=1), resumable, one file per plane:
    python -m terrain_slm.eval.distill_ocean sample --out /mnt/extrastorage/terrain-slm-data/distill/ocean/exp2-r3
    # the real native Standard generator on the same spec (ctypes into libstonebreak_worldgen, no GPU):
    python -m terrain_slm.eval.distill_ocean standard --lib <libstonebreak_worldgen.so> --shape 2 \\
        --spec <exp2 dir>/spec.json --out /mnt/extrastorage/terrain-slm-data/distill/ocean/standard-s2
    # measure + compare (first dir = target):
    python -m terrain_slm.eval.distill_ocean measure <exp2 dir> <standard dir> [--json out.json]

distill_stats measures the spawn area (2048^2-block overview tiles within 12,000 blocks). EXP-2's oceans are a
world-scale design (controls2: ocean basins ~10,000 cells = 40,000 blocks, spawn kept continental ~18,000 blocks,
shelf -> slope -> abyss, trenches, ridges + rift, abyssal hills, slope canyons, archipelago / skerry coasts, hotspot
volcanoes), so this module samples PLANES of four kinds and measures each where it resolves the feature:

  world   one lattice window per seed, WORLD_N^2 samples every WORLD_STEP blocks centred on spawn (+-160,000 blocks).
          EXP-2: the procedural layout trend (controls2_at, no network) through the height curve; Standard: real
          heights. Continentality: land by distance ring, land share at window scales, continent / basin size
          distributions, open-ocean distance, far-sea depth, oceanic islands.
  tile    lod-16 tiles (256 samples x 16 blocks = 4096 blocks ~ 246 km) at random positions, the same number in every
          distance ring (area weight per tile): depth by coast distance, sea-floor hypsometry, deep percentiles,
          floor relief, trench / ridge shares against the local abyss, seamounts, islands, coast density.
  coast4  lod-4 tiles (1024 blocks ~ 61 km) centred on coast points of the generator's OWN world plane (stratified by
          ring): coastline length / complexity, islands by size, archipelago share, shore profile at 4-block steps.
  coast1  lod-1 tiles (256 blocks) on the coast point nearest the centre of each coast4 tile: block-scale coast
          sharpness (land height / sea depth by distance from the shoreline, width of the 0..N-block bands).

Everything is in game BLOCKS (1:4: 1 block = 60 m, heights through the shape's height curve; metres where a
physical threshold is clearer). Sea = columns below y 64 (pit lakes count as sea on both sides; they are tiny).
Coast / component topology on lod >= 4 planes uses a 1-sample Gaussian-smoothed mask (EXP-2 overview samples are
240 m cell means, Standard samples are points), as distill_stats.coast_metrics does.

Fit API (the same worker-side pattern as distill_stats):
    spec = base_spec(seeds)                               # world + tile items, identical for every generator
    acc = {}; accumulate(h, item, acc)                     # per plane, in a worker (h = int block heights, row = x)
    merge(into, part)                                       # in the main process
    spec2 = coast_spec(acc)                                 # coast4 items from the world planes' coast points
    ... accumulate coast4 planes, then spec3 = fine_spec(acc) -> coast1 items
    r = summarize(acc); g = distance(target_summary, r)     # g["total"] = the objective
or all at once: `measure_generator(height_fn, seeds, workers)` with height_fn(seed, x0, z0, n, step) -> heights.
"""
from __future__ import annotations

import argparse
import json
import math
import time
from dataclasses import asdict, dataclass
from pathlib import Path

import numpy as np
from scipy import ndimage as ndi

SEA = 64
Y_LO, Y_HI = -383, 639
BLOCK_KM = 0.06                      # 1:4: one block = 60 m
MASTER_SEED = 20261101               # distill_sample's: the first 8 seeds are the exp2-r3 spawn sample's first 8

# world lattice
WORLD_STEP = 200                     # blocks (12 km)
WORLD_N = 1600                       # +-160,000 blocks (9,600 km)
WORLD_R = WORLD_STEP * WORLD_N // 2  # disk radius measured (blocks)
WORLD_RINGS = (0, 2_500, 5_000, 10_000, 18_333, 30_000, 50_000, 80_000, 120_000, 160_000)   # blocks; 18,333 = 1,100 km
WINDOW_SCALES = (16, 64, 256)        # window sides in world samples: 3,200 / 12,800 / 51,200 blocks (192 / 768 / 3,072 km)
WINDOW_BINS = (0.0, 0.05, 0.35, 0.65, 0.95, 1.0001)    # window land fraction classes: ocean / mostly sea / mixed / ...
AREA_KM2 = (1e3, 1e4, 1e5, 1e6, 1e7)                    # component size classes (km^2), area-weighted
BASIN_KM = (50.0, 200.0, 600.0, 1500.0)                 # sea component width classes: its largest distance to land
BIG_LAND_KM2 = 1e5                   # "continent" (world) / big land
OCEANIC_KM = 150.0                   # oceanic island: this far from any big land

# lod-16 ring tiles
TILE_LOD = 16
TILE_RINGS = (0, 8_000, 16_000, 32_000, 56_000, 96_000, 160_000)    # blocks
TILES_PER_RING = 16
# depth by distance from land (km): the brief's bins; each plane kind reports the bins it resolves (>= 2 samples)
DIST_KM = (0.0, 0.5, 2.0, 5.0, 15.0, 40.0, 150.0, 500.0, 1500.0, 1e9)
RELIEF_WIN_KM = 5.0                  # sea-floor relief window (~5 km: lod 16 = 5 samples, lod 4 = 21 samples)
ABYSS_SIGMA_KM = 60.0                # local abyss reference: normalised Gaussian mean of the sea floor (land excluded)
TRENCH_M, RIDGE_M = -1500.0, 1000.0  # trench-deep / ridge-high: floor this far below / above the local abyss
OPEN_DEPTH_M, OPEN_DIST_KM = 1500.0, 40.0   # ... among open-sea columns (deeper than this, this far from land)
SEAMOUNT_M = 1000.0                  # seamount: a submerged peak this far above the local abyss ...
SEAMOUNT_PROM_M, SEAMOUNT_KM = 1500.0, 15.0   # ... the highest point within SEAMOUNT_KM, standing SEAMOUNT_PROM_M above
                                              # the lowest point within 2 x SEAMOUNT_KM (a cone, not a broad ridge)

# coast tiles
COAST_RINGS = (0, 10_000, 30_000, 70_000, 150_000)      # blocks
COAST_PER_RING = 6
COAST4_LOD, COAST1_LOD = 4, 1
ISLAND_KM2 = (0.2, 1.0, 10.0, 100.0, 1000.0)            # island size classes (lod 4: one sample = 0.058 km^2)
COASTAL_ZONE_KM = 10.0               # islands are counted per area of sea within this of land
PROFILE_BLOCKS = {1: (1, 2, 4, 8, 16, 32, 64), 4: (4, 8, 16, 32, 64, 128)}   # shore profile distance bins (blocks)
BANDS = (1, 3)                       # 0..N-block bands: land below SEA + N, sea at most N deep


@dataclass(frozen=True)
class Item:
    seed: int
    x0: int                          # block of sample [0, 0]; sample (i, j) at (x0 + i*step, z0 + j*step), row = x
    z0: int
    n: int
    step: int
    kind: str                        # world / tile / coast4 / coast1
    ring: int = -1
    weight: float = 1.0              # tile: ring area / (tiles in ring * tile area)

    def name(self) -> str:
        if self.kind == "world":
            return f"world/s{self.seed}.npz"
        lod = self.step
        return f"{self.kind}/s{self.seed}_x{self.x0 // (256 * lod)}_z{self.z0 // (256 * lod)}_l{lod}.npz"


def seeds(count: int = 8, master: int = MASTER_SEED) -> list[int]:
    rng = np.random.default_rng(master)
    return [int(s) for s in rng.integers(-2**62, 2**62, size=count)]


def _rng(seed: int, salt: int) -> np.random.Generator:
    return np.random.default_rng([seed & 0xFFFFFFFFFFFFFFFF, salt])


def world_item(seed: int) -> Item:
    return Item(seed, -WORLD_R, -WORLD_R, WORLD_N, WORLD_STEP, "world")


def ring_items(seed: int, per_ring: int = TILES_PER_RING) -> list[Item]:
    """lod-16 tiles: `per_ring` distinct tiles whose centre lies in each TILE_RINGS annulus, uniform in area."""
    rng = _rng(seed, 16)
    size = 256 * TILE_LOD
    out = []
    for k, (r0, r1) in enumerate(zip(TILE_RINGS[:-1], TILE_RINGS[1:])):
        got: list[tuple[int, int]] = []
        for _ in range(4000):
            if len(got) >= per_ring:
                break
            r = math.sqrt(rng.uniform(r0 * r0, r1 * r1))
            a = rng.uniform(0, 2 * math.pi)
            tx, tz = math.floor(r * math.cos(a) / size), math.floor(r * math.sin(a) / size)
            c = math.hypot((tx + 0.5) * size, (tz + 0.5) * size)
            if r0 <= c < r1 and (tx, tz) not in got:
                got.append((tx, tz))
        w = math.pi * (r1 * r1 - r0 * r0) / (len(got) * size * size)
        out += [Item(seed, tx * size, tz * size, 256, TILE_LOD, "tile", k, w) for tx, tz in got]
    return out


def base_spec(seed_list) -> list[Item]:
    out = []
    for s in seed_list:
        out.append(world_item(s))
        out += ring_items(s)
    return out


def coast_spec(acc: dict) -> list[Item]:
    """coast4 tiles centred on the coast points the world planes picked (acc['coast_pts'])."""
    size = 256 * COAST4_LOD
    out = []
    for seed, pts in sorted(acc.get("coast_pts", {}).items()):
        seen = set()
        for ring, x, z in pts:
            tx, tz = round((x - size / 2) / size), round((z - size / 2) / size)
            if (tx, tz) not in seen:
                seen.add((tx, tz))
                out.append(Item(int(seed), tx * size, tz * size, 256, COAST4_LOD, "coast4", ring))
    return out


def fine_spec(acc: dict) -> list[Item]:
    """coast1 tiles on the coast point nearest each coast4 tile's centre (acc['fine_pts'])."""
    out = []
    for seed, pts in sorted(acc.get("fine_pts", {}).items()):
        seen = set()
        for ring, x, z in pts:
            tx, tz = round((x - 128) / 256), round((z - 128) / 256)
            if (tx, tz) not in seen:
                seen.add((tx, tz))
                out.append(Item(int(seed), tx * 256, tz * 256, 256, COAST1_LOD, "coast1", ring))
    return out


# ----------------------------------------------------------------------------- helpers
def _land_mask(h: np.ndarray, smooth: bool) -> np.ndarray:
    if not smooth:
        return h >= SEA
    return ndi.gaussian_filter(h.astype(np.float64), 1.0, mode="nearest") >= SEA


def _coast_samples(land: np.ndarray) -> np.ndarray:
    """Land samples with a 4-neighbour sea sample."""
    sea = ~land
    nb = np.zeros_like(land)
    nb[1:] |= sea[:-1]
    nb[:-1] |= sea[1:]
    nb[:, 1:] |= sea[:, :-1]
    nb[:, :-1] |= sea[:, 1:]
    return land & nb


def _edges(m: np.ndarray) -> int:
    return int((m[1:] != m[:-1]).sum() + (m[:, 1:] != m[:, :-1]).sum())


def _edge_dist(n: int) -> np.ndarray:
    a = np.minimum(np.arange(n), np.arange(n)[::-1])
    return np.minimum(a[:, None], a[None, :])


def _hist_add(acc: dict, key: str, values: np.ndarray, weight: float = 1.0, size: int = 1100) -> None:
    """Weighted histogram of non-negative int values (blocks), clipped to size - 1."""
    v = np.clip(values.astype(np.int64), 0, size - 1)
    h = np.bincount(v, minlength=size).astype(np.float64) * weight
    if key in acc:
        acc[key] = acc[key] + h
    else:
        acc[key] = h


def _vec_add(acc: dict, key: str, v) -> None:
    v = np.asarray(v, dtype=np.float64)
    acc[key] = acc[key] + v if key in acc else v.copy()


def _hq(h: np.ndarray, q: float) -> float | None:
    """Quantile of a histogram (bin k = value k)."""
    tot = h.sum()
    if tot <= 0:
        return None
    c = np.cumsum(h) / tot
    return float(np.searchsorted(c, q))


def _dist_bin(d_km: np.ndarray) -> np.ndarray:
    return np.searchsorted(np.asarray(DIST_KM), d_km, side="right") - 1


def _curve():
    from terrain_slm.eval.distill_sample import game_world
    return game_world("1:4", 2).curve()


_CURVE = None


def _metres(h: np.ndarray) -> np.ndarray:
    global _CURVE
    if _CURVE is None:
        _CURVE = _curve()
    return _CURVE.to_elevation(h.astype(np.float64) + 0.5)


# ----------------------------------------------------------------------------- per-plane measurements
def accumulate(h: np.ndarray, item: Item, acc: dict) -> None:
    """Adds one plane's measurements to `acc` (worker side; `merge` combines accumulators)."""
    h = np.asarray(h).astype(np.int32)
    {"world": _world, "tile": _tile, "coast4": _coast4, "coast1": _coast1}[item.kind](h, item, acc)
    acc.setdefault("planes", {}).setdefault(item.kind, 0)
    acc["planes"][item.kind] += 1


def _xz(item: Item):
    xs = item.x0 + np.arange(item.n) * item.step
    zs = item.z0 + np.arange(item.n) * item.step
    return xs, zs


def _world(h, item: Item, acc: dict) -> None:
    n, step = item.n, item.step
    km = step * BLOCK_KM
    xs, zs = _xz(item)
    r = np.hypot(xs[:, None].astype(np.float64), zs[None, :])
    disk = r < WORLD_R
    land = _land_mask(h, True)
    sea = ~land
    # land share by distance ring (smoothed mask: one-sample speckle is not land)
    ring = np.searchsorted(np.asarray(WORLD_RINGS), r, side="right") - 1
    k = len(WORLD_RINGS) - 1
    ok = disk & (ring >= 0) & (ring < k)
    _vec_add(acc, "w_ring_land", np.bincount(ring[ok], weights=land[ok], minlength=k)[:k])
    _vec_add(acc, "w_ring_n", np.bincount(ring[ok], minlength=k)[:k])
    # land share at window scales: distribution of the land fraction of windows inside the disk
    lf = land.astype(np.float64)
    for w in WINDOW_SCALES:
        m = ndi.uniform_filter(lf, w, mode="constant")
        c = np.arange(w // 2, n - w // 2, max(1, w // 2))
        sub = m[np.ix_(c, c)]
        inside = (r[np.ix_(c, c)] + w * step * 0.7072) < WORLD_R
        hist = np.histogram(sub[inside], bins=WINDOW_BINS)[0]
        _vec_add(acc, f"w_window_{w}", hist)
    # components (4-connected, whole square window)
    area1 = km * km
    for name, mask in (("sea", sea), ("land", land)):
        lab, nc = ndi.label(mask)
        if nc == 0:
            _vec_add(acc, f"w_{name}_area_cls", np.zeros(len(AREA_KM2) + 1))
            continue
        sizes = np.bincount(lab.ravel(), minlength=nc + 1)[1:] * area1
        cls = np.searchsorted(np.asarray(AREA_KM2), sizes, side="right")
        _vec_add(acc, f"w_{name}_area_cls", np.bincount(cls, weights=sizes, minlength=len(AREA_KM2) + 1))
        if name == "sea":
            # basin width: each sea component's largest distance to land (km), area-weighted classes
            dist = ndi.distance_transform_edt(sea) * km
            width = ndi.maximum(dist, lab, index=np.arange(1, nc + 1))
            wc = np.searchsorted(np.asarray(BASIN_KM), width, side="right")
            _vec_add(acc, "w_basin_cls", np.bincount(wc, weights=sizes, minlength=len(BASIN_KM) + 1))
        else:
            big = sizes >= BIG_LAND_KM2
            _vec_add(acc, "w_continents", [int(big.sum()), float(sizes.max()), float(sizes.sum())])
            # oceanic islands: land components < BIG_LAND_KM2 / 10 more than OCEANIC_KM from big land
            big_mask = np.isin(lab, np.nonzero(big)[0] + 1)
            d_big = ndi.distance_transform_edt(~big_mask) * km if big_mask.any() else np.full(lab.shape, 1e9)
            small = np.nonzero(sizes < BIG_LAND_KM2 / 10)[0] + 1
            if small.size:
                dmin = ndi.minimum(d_big, lab, index=small)
                n_oce = int((dmin > OCEANIC_KM).sum())
            else:
                n_oce = 0
            _vec_add(acc, "w_oceanic_islands", [n_oce, float((sea & disk).sum() * area1)])
    # distance to land (censored at the window edge) and depth by distance bin
    dist = ndi.distance_transform_edt(sea) * km
    cens = _edge_dist(n) * km >= dist
    s = sea & disk & cens & land.any()
    b = _dist_bin(dist[s])
    depth = SEA - h[s]
    for bi in range(len(DIST_KM) - 1):
        m = b == bi
        if m.any():
            _hist_add(acc, f"w_depth_d{bi}", depth[m])
    _hist_add(acc, "w_open_dist", np.minimum(dist[s], 10_000) / 10.0, size=1001)   # 10 km bins
    # coast points for the coast4 tiles: stratified by ring, random
    coast = _coast_samples(land) & disk
    ci, cj = np.nonzero(coast)
    cr = np.hypot(xs[ci].astype(np.float64), zs[cj])
    rng = _rng(item.seed, 4)
    pts = []
    for kr, (r0, r1) in enumerate(zip(COAST_RINGS[:-1], COAST_RINGS[1:])):
        idx = np.nonzero((cr >= r0) & (cr < r1))[0]
        if idx.size:
            for p in rng.choice(idx, size=min(COAST_PER_RING, idx.size), replace=False):
                pts.append((kr, int(xs[ci[p]]), int(zs[cj[p]])))
    acc.setdefault("coast_pts", {})[item.seed] = pts


def _tile(h, item: Item, acc: dict) -> None:
    w = item.weight
    km = item.step * BLOCK_KM
    n = item.n
    land_raw = h >= SEA
    land = _land_mask(h, True)
    sea = ~land_raw
    _vec_add(acc, "t_ring_land", np.eye(len(TILE_RINGS) - 1)[item.ring] * land_raw.mean() * w)
    _vec_add(acc, "t_ring_w", np.eye(len(TILE_RINGS) - 1)[item.ring] * w)
    if sea.any():
        _hist_add(acc, "t_depth", SEA - h[sea], w)
    # coast density (km of coast per 1000 km^2) on the smoothed mask
    _vec_add(acc, "t_coast", [_edges(land) * km * w, n * n * km * km * w])
    if not sea.any():
        return
    dist = ndi.distance_transform_edt(sea) * km if land_raw.any() else np.full(h.shape, 1e9)
    cens = (_edge_dist(n) * km >= dist) & sea
    b = _dist_bin(dist[cens])
    depth = SEA - h[cens]
    # floor relief: range of a ~5 km window of all-sea samples
    win = max(3, int(round(RELIEF_WIN_KM / km)) | 1)
    rng_b = ndi.maximum_filter(h, win) - ndi.minimum_filter(h, win)
    all_sea = ndi.binary_erosion(sea, np.ones((win, win), bool), border_value=0)
    rb = _dist_bin(dist[cens & all_sea])
    rel = rng_b[cens & all_sea]
    for bi in range(len(DIST_KM) - 1):
        m = b == bi
        if m.any():
            _hist_add(acc, f"t_depth_d{bi}", depth[m], w)
        m = rb == bi
        if m.any():
            _hist_add(acc, f"t_relief_d{bi}", rel[m], w)
    # trench / ridge: the floor against the local abyss (normalised Gaussian mean of the sea floor, land excluded)
    e = _metres(h)
    sm = sea.astype(np.float64)
    sig = ABYSS_SIGMA_KM / km
    num = ndi.gaussian_filter(e * sm, sig, mode="constant")
    den = ndi.gaussian_filter(sm, sig, mode="constant")
    ref = num / np.maximum(den, 1e-6)
    dev = e - ref
    open_sea = sea & (e < -OPEN_DEPTH_M) & (dist > OPEN_DIST_KM) & (den > 0.2)
    no = float(open_sea.sum())
    _vec_add(acc, "t_tecto", [float((dev[open_sea] < TRENCH_M).sum()) * w, float((dev[open_sea] > RIDGE_M).sum()) * w,
                              no * w])
    # seamounts: submerged peaks (cones: local max within SEAMOUNT_KM, prominent over 2 x SEAMOUNT_KM) standing
    # SEAMOUNT_M above the local abyss, per 1e6 km^2 of sea. Broad ridges and abyssal hills do not count.
    rad = max(1, int(round(SEAMOUNT_KM / km)))
    mx = ndi.maximum_filter(e, 2 * rad + 1, mode="nearest")
    mn = ndi.minimum_filter(e, 4 * rad + 1, mode="nearest")
    peaks = (e == mx) & sea & (dev > SEAMOUNT_M) & (e - mn > SEAMOUNT_PROM_M) & (den > 0.2)
    core = _edge_dist(n) >= 4
    lab, k = ndi.label(peaks & core)
    _vec_add(acc, "t_seamounts", [k * w, float(sea.sum()) * km * km * w])
    # islands: land components (raw mask) not touching the tile edge, by size; isolated = no other land within 20 km
    lab, k = ndi.label(land_raw)
    cls_n = np.zeros(len(ISLAND_KM2) + 1)
    iso = 0
    if k:
        edge_l = set(np.unique(np.concatenate([lab[0], lab[-1], lab[:, 0], lab[:, -1]]))) - {0}
        sizes = np.bincount(lab.ravel(), minlength=k + 1) * km * km
        pad = int(round(20.0 / km))
        for li, sl in enumerate(ndi.find_objects(lab), start=1):
            if li in edge_l or sizes[li] < 2 * km * km:
                continue
            cls_n[np.searchsorted(np.asarray(ISLAND_KM2), sizes[li], side="right")] += 1
            a0, a1 = max(0, sl[0].start - pad), min(n, sl[0].stop + pad)
            b0, b1 = max(0, sl[1].start - pad), min(n, sl[1].stop + pad)
            box = lab[a0:a1, b0:b1]
            if not ((box != 0) & (box != li)).any():
                iso += 1
    _vec_add(acc, "t_islands", np.concatenate([cls_n, [iso, float(sea.sum()) * km * km]]) * w)


def _profile(h, land, step: int, bins, acc: dict, key: str) -> None:
    """Shore profile: land height above the sea / sea depth (blocks) by horizontal distance (blocks) from the
    shoreline, as histograms per distance bin."""
    sea = ~land
    if not land.any() or not sea.any():
        return
    d_land = ndi.distance_transform_edt(land) * step         # land: distance to the nearest sea sample
    d_sea = ndi.distance_transform_edt(sea) * step           # sea: distance to the nearest land sample
    core = _edge_dist(h.shape[0]) * step >= bins[-1]
    for k, (a, b) in enumerate(zip(bins[:-1], bins[1:])):
        m = land & core & (d_land >= a) & (d_land < b)
        if m.any():
            _hist_add(acc, f"{key}_up{k}", h[m] - SEA, size=600)
        m = sea & core & (d_sea >= a) & (d_sea < b)
        if m.any():
            _hist_add(acc, f"{key}_dn{k}", SEA - h[m], size=600)


def _coast4(h, item: Item, acc: dict) -> None:
    km = item.step * BLOCK_KM
    n = item.n
    land = _land_mask(h, True)
    sea = ~land
    area = n * n * km * km
    if not land.any() or not sea.any():
        _vec_add(acc, "c4_tiles", [1, 0])
        return
    _vec_add(acc, "c4_tiles", [1, 1])
    # coastline length per area and complexity (length at the sample grid vs a ~4-sample-smoothed coastline)
    e1 = _edges(land)
    e4 = _edges(ndi.gaussian_filter(h.astype(np.float64), 4.0, mode="nearest") >= SEA)
    _vec_add(acc, "c4_coast", [e1 * km, area, e1, max(e4, 1)])
    # islands (not touching the edge) by size, per coastal-zone area; archipelago share = island coast / all coast
    lab, k = ndi.label(land)
    dist = ndi.distance_transform_edt(sea) * km
    zone = float((sea & (dist <= COASTAL_ZONE_KM)).sum()) * km * km
    cls_n = np.zeros(len(ISLAND_KM2) + 1)
    isl_edges = 0
    if k:
        edge_l = np.unique(np.concatenate([lab[0], lab[-1], lab[:, 0], lab[:, -1]]))
        sizes = np.bincount(lab.ravel(), minlength=k + 1) * km * km
        is_isl = np.ones(k + 1, bool)
        is_isl[0] = False
        is_isl[edge_l] = False
        is_isl &= (sizes < ISLAND_KM2[-1]) & (sizes >= 2 * km * km)
        for li in np.nonzero(is_isl)[0]:
            cls_n[np.searchsorted(np.asarray(ISLAND_KM2), sizes[li], side="right")] += 1
        isl = is_isl[lab]
        isl_edges = int(((isl[1:] | isl[:-1]) & (land[1:] != land[:-1])).sum()
                        + ((isl[:, 1:] | isl[:, :-1]) & (land[:, 1:] != land[:, :-1])).sum())
    _vec_add(acc, "c4_islands", np.concatenate([cls_n, [zone, isl_edges, e1]]))
    # near-shore depth by distance from land (raw mask, censored at the tile edge): the 0-0.5 / 0.5-2 / 2-5 km bins
    raw_sea = h < SEA
    d_raw = ndi.distance_transform_edt(raw_sea) * km
    cens = raw_sea & (_edge_dist(n) * km >= d_raw)
    b = _dist_bin(d_raw[cens])
    depth = SEA - h[cens]
    for bi in range(len(DIST_KM) - 1):
        m = b == bi
        if m.any():
            _hist_add(acc, f"c4_depth_d{bi}", depth[m])
    _profile(h, h >= SEA, item.step, PROFILE_BLOCKS[4], acc, "c4")
    # refine: the coast sample nearest the tile centre -> one coast1 tile
    cs = _coast_samples(h >= SEA)
    ci, cj = np.nonzero(cs)
    if ci.size:
        p = int(np.argmin((ci - n / 2) ** 2 + (cj - n / 2) ** 2))
        xs, zs = _xz(item)
        acc.setdefault("fine_pts", {}).setdefault(item.seed, []).append((item.ring, int(xs[ci[p]]), int(zs[cj[p]])))


def _coast1(h, item: Item, acc: dict) -> None:
    land = h >= SEA
    sea = ~land
    if not land.any() or not sea.any():
        _vec_add(acc, "c1_tiles", [1, 0])
        return
    _vec_add(acc, "c1_tiles", [1, 1])
    _profile(h, land, 1, PROFILE_BLOCKS[1], acc, "c1")
    e = _edges(land)
    d_land = ndi.distance_transform_edt(land)
    d_sea = ndi.distance_transform_edt(sea)
    core = _edge_dist(item.n) >= 64
    v = [e, float((core & land).sum() + (core & sea).sum())]
    for nb in BANDS:
        v.append(float((land & core & (h - SEA < nb) & (d_land <= 64)).sum()))
        v.append(float((sea & core & (SEA - h <= nb) & (d_sea <= 64)).sum()))
    # coastline length inside the core (bands are per block of coastline)
    lc = land & core
    v.append(float(_edges(lc) - 0))
    # slope at the shoreline: max neighbour step within 2 blocks of the shore
    f = h.astype(np.float64)
    s = np.maximum(np.abs(np.diff(f, axis=0))[:, :-1], np.abs(np.diff(f, axis=1))[:-1, :])
    shore = ((d_land[:-1, :-1] <= 2) & land[:-1, :-1]) | ((d_sea[:-1, :-1] <= 2) & sea[:-1, :-1])
    shore &= core[:-1, :-1]
    _hist_add(acc, "c1_shore_slope", s[shore], size=200)
    _vec_add(acc, "c1_bands", v)


def merge(into: dict, part: dict) -> None:
    for k, v in part.items():
        if k in ("coast_pts", "fine_pts"):
            d = into.setdefault(k, {})
            for s, pts in v.items():
                d.setdefault(s, []).extend(pts)
        elif k == "planes":
            d = into.setdefault(k, {})
            for kk, vv in v.items():
                d[kk] = d.get(kk, 0) + vv
        else:
            into[k] = into[k] + v if k in into else np.array(v, dtype=np.float64)


# ----------------------------------------------------------------------------- summary
def _km_label(bi: int) -> str:
    a, b = DIST_KM[bi], DIST_KM[bi + 1]
    return f"{a:g}-{b:g}" if b < 1e8 else f"{a:g}+"


def _ratio(a, b):
    return float(a) / float(b) if b else None


def summarize(acc: dict) -> dict:
    r: dict = {"planes": dict(acc.get("planes", {}))}
    # ---- world
    if "w_ring_n" in acc:
        ln, nn = acc["w_ring_land"], acc["w_ring_n"]
        r["land_by_ring"] = {f"{a // 1000}-{b // 1000}k": _ratio(ln[i], nn[i])
                             for i, (a, b) in enumerate(zip(WORLD_RINGS[:-1], WORLD_RINGS[1:]))}
        r["land_world"] = _ratio(ln.sum(), nn.sum())
        r["land_lt_18k"] = _ratio(ln[:4].sum(), nn[:4].sum())               # < 1,100 km
        r["land_18k_80k"] = _ratio(ln[4:7].sum(), nn[4:7].sum())            # 1,100 - 4,800 km
        r["window_land"] = {}
        for w in WINDOW_SCALES:
            hst = acc[f"w_window_{w}"]
            r["window_land"][f"{w * WORLD_STEP // 1000}k"] = (hst / max(hst.sum(), 1)).tolist()
        for name in ("sea", "land"):
            a = acc[f"w_{name}_area_cls"]
            r[f"{name}_size_share"] = (a / max(a.sum(), 1e-9)).tolist()
        a = acc["w_basin_cls"]
        r["basin_width_share"] = (a / max(a.sum(), 1e-9)).tolist()
        c = acc["w_continents"]
        r["continents_per_1e7km2"] = c[0] / max(c[2], 1e-9) * 1e7 if c[2] else 0.0
        r["largest_land_share"] = c[1] / max(c[2], 1e-9)          # sum over seeds: mean-ish of the largest mass
        oi = acc["w_oceanic_islands"]
        r["oceanic_islands_per_1e6km2"] = oi[0] / max(oi[1], 1e-9) * 1e6
        od = acc["w_open_dist"]
        r["open_dist_km"] = {q: (_hq(od, float(q)) or 0) * 10.0 for q in ("0.5", "0.9", "0.99")}
        r["world_depth_by_km"] = {_km_label(b): _hq(acc[f"w_depth_d{b}"], 0.5)
                                  for b in range(len(DIST_KM) - 1) if DIST_KM[b] >= 40.0     # >= 3 world samples
                                  and acc.get(f"w_depth_d{b}") is not None and acc[f"w_depth_d{b}"].sum() > 200}
    # ---- lod-16 tiles
    if "t_ring_w" in acc:
        tl, tw = acc["t_ring_land"], acc["t_ring_w"]
        r["tile_land_by_ring"] = {f"{a // 1000}-{b // 1000}k": _ratio(tl[i], tw[i])
                                  for i, (a, b) in enumerate(zip(TILE_RINGS[:-1], TILE_RINGS[1:]))}
        r["tile_land"] = _ratio(tl.sum(), tw.sum())
        d = acc.get("t_depth")
        if d is not None:
            r["depth_hist"] = (d / d.sum()).tolist()
            r["depth_q"] = {q: _hq(d, float(q)) for q in ("0.1", "0.5", "0.9", "0.99", "0.999")}
        r["depth_by_km"] = {}
        r["relief_by_km"] = {}
        for b in range(len(DIST_KM) - 1):
            hd = acc.get(f"t_depth_d{b}")
            if hd is not None and hd.sum() > 0:
                r["depth_by_km"][_km_label(b)] = {"p10": _hq(hd, 0.1), "p50": _hq(hd, 0.5), "p90": _hq(hd, 0.9)}
            hr = acc.get(f"t_relief_d{b}")
            if hr is not None and hr.sum() > 0:
                r["relief_by_km"][_km_label(b)] = {"p50": _hq(hr, 0.5), "p90": _hq(hr, 0.9),
                                                    "flat1": float(hr[:2].sum() / hr.sum())}
        t = acc.get("t_tecto")
        if t is not None:
            r["trench_share"] = _ratio(t[0], t[2]) or 0.0
            r["ridge_share"] = _ratio(t[1], t[2]) or 0.0
            r["open_sea_share"] = _ratio(t[2] * (TILE_LOD * BLOCK_KM) ** 2, acc["t_coast"][1])   # of all tile area
        s = acc.get("t_seamounts")
        if s is not None:
            r["seamounts_per_1e6km2"] = s[0] / max(s[1], 1e-9) * 1e6
        i = acc.get("t_islands")
        if i is not None:
            area = i[-1]
            r["tile_islands_per_1e6km2_sea"] = (i[:len(ISLAND_KM2) + 1] / max(area, 1e-9) * 1e6).tolist()
            r["isolated_islands_per_1e6km2_sea"] = i[len(ISLAND_KM2) + 1] / max(area, 1e-9) * 1e6
        c = acc["t_coast"]
        r["coast_km_per_1000km2"] = c[0] / max(c[1], 1e-9) * 1000
    # ---- coast4
    if "c4_coast" in acc:
        c = acc["c4_coast"]
        r["c4_coast_km_per_1000km2"] = c[0] / max(c[1], 1e-9) * 1000
        r["c4_complexity"] = c[2] / max(c[3], 1e-9)
        i = acc["c4_islands"]
        k = len(ISLAND_KM2) + 1
        r["c4_islands_per_1e4km2_zone"] = (i[:k] / max(i[k], 1e-9) * 1e4).tolist()
        r["archipelago_share"] = i[k + 1] / max(i[k + 2], 1e-9)
        r["c4_profile"] = _profile_summary(acc, "c4", PROFILE_BLOCKS[4])
        r["c4_depth_by_km"] = {_km_label(b): _hq(acc[f"c4_depth_d{b}"], 0.5) for b in range(len(DIST_KM) - 1)
                               if acc.get(f"c4_depth_d{b}") is not None and acc[f"c4_depth_d{b}"].sum() > 200}
    if "c1_bands" in acc:
        v = acc["c1_bands"]
        r["c1_profile"] = _profile_summary(acc, "c1", PROFILE_BLOCKS[1])
        cl = max(v[-1], 1)
        r["c1_bands"] = {f"land<{nb}": v[2 + 2 * j] / cl for j, nb in enumerate(BANDS)}
        r["c1_bands"].update({f"sea<={nb}": v[3 + 2 * j] / cl for j, nb in enumerate(BANDS)})
        r["c1_coast_edges_per_sample"] = v[0] / max(v[1], 1)
        sl = acc["c1_shore_slope"]
        r["c1_shore_slope"] = {"p50": _hq(sl, 0.5), "p90": _hq(sl, 0.9), "ge2": float(sl[2:].sum() / sl.sum())}
    return r


def _profile_summary(acc: dict, key: str, bins) -> dict:
    out = {}
    for k, (a, b) in enumerate(zip(bins[:-1], bins[1:])):
        up, dn = acc.get(f"{key}_up{k}"), acc.get(f"{key}_dn{k}")
        out[f"{a}-{b}"] = {"up50": _hq(up, 0.5) if up is not None else None,
                           "dn50": _hq(dn, 0.5) if dn is not None else None}
    return out


# ----------------------------------------------------------------------------- distance
def _l2(a, b, eps=1.0):
    return abs(math.log((a + eps) / (b + eps))) / math.log(2)


def _l2r(t, s, floor):
    """|log2| with eps = max(floor, 10 % of the target): 1 at a 2x mismatch, saturating near log2(11) = 3.5 when the
    Standard has none of something the target has (keeps one missing feature from swamping the total)."""
    return _l2(t, s, max(floor, 0.1 * abs(t)))


def _tv(a, b):
    return 0.5 * float(np.abs(np.asarray(a) - np.asarray(b)).sum())


#: Group weights of `distance` (all 1: each group is normalised so ~1 = clearly different).
WEIGHTS = {"land_ring": 1.0, "land_scale": 1.0, "continents": 1.0, "basins": 1.0, "open_ocean": 1.0,
           "sea_depth": 1.0, "hypsometry": 1.0, "deep": 1.0, "floor_relief": 1.0, "tectonics": 1.0,
           "seamounts": 1.0, "islands": 1.0, "coastline": 1.0, "archipelago": 1.0, "shore": 1.0, "bands": 1.0}


def distance(t: dict, s: dict) -> dict:
    """Per-group mismatch (dimensionless, ~0 = match, ~1 = clearly different) and the weighted total.
      land_ring    mean over world rings of |land share difference| / 0.1
      land_scale   mean over the 3 window scales of the TV distance of window land-fraction classes / 0.15
      continents   TV of area-weighted land component size classes / 0.15 + |log2| continents per area (+0.5)
      basins       TV of area-weighted sea component size classes / 0.15 + TV of basin width classes / 0.15
      open_ocean   mean |log2| of distance-to-land p50 / p90 / p99 (km, +10)
      sea_depth    mean |log2| of median depth (blocks, +1) by coast-distance bin: coast4 0-5 km, tiles 5-150 km
      hypsometry   W1 between sea-floor depth CDFs (blocks) / 10
      deep         mean |depth p90 / p99 / p99.9 difference| (blocks) / 20
      floor_relief mean |log2| of the median 5 km floor range (blocks, +1) by distance bin + |flat share diff| / 0.1
      tectonics    |log4| of trench-deep and ridge-high shares of open-sea columns (eps max(0.002, 10 % of target))
      seamounts    |log2| of seamounts per sea area + |log2| of oceanic islands (world) per sea area (eps 10 %)
      islands      mean |log2| of coast4 island counts per size class (eps max(0.5 per 1e4 km^2, 10 %))
      coastline    |log2| of coast density (coast4 + tile) + |complexity difference| / 0.2
      archipelago  |island share of the coastline difference| / 0.1
      shore        mean |log2| of the coast1 / coast4 shore profiles (median height / depth, blocks, +1)
      bands        mean |log2| of coast1 0..N band widths (blocks per block of coastline, +0.5) + shore slope p50"""
    g = {}
    if "land_by_ring" in t and "land_by_ring" in s:
        ks = [k for k in t["land_by_ring"] if t["land_by_ring"][k] is not None and s["land_by_ring"].get(k) is not None]
        g["land_ring"] = float(np.mean([abs(t["land_by_ring"][k] - s["land_by_ring"][k]) for k in ks])) / 0.1
        g["land_scale"] = float(np.mean([_tv(t["window_land"][k], s["window_land"][k]) for k in t["window_land"]])) / 0.15
        g["continents"] = _tv(t["land_size_share"], s["land_size_share"]) / 0.15 + \
            _l2(t["continents_per_1e7km2"], s["continents_per_1e7km2"], 0.5)
        g["basins"] = _tv(t["sea_size_share"], s["sea_size_share"]) / 0.15 + \
            _tv(t["basin_width_share"], s["basin_width_share"]) / 0.15
        g["open_ocean"] = float(np.mean([_l2(t["open_dist_km"][q], s["open_dist_km"][q], 10.0)
                                         for q in ("0.5", "0.9", "0.99")]))
    if "depth_by_km" in t and "depth_by_km" in s:
        terms = []
        for k in ("0-0.5", "0.5-2", "2-5"):
            a, b = t.get("c4_depth_by_km", {}).get(k), s.get("c4_depth_by_km", {}).get(k)
            if a is not None and b is not None:
                terms.append(_l2(a, b))
        for k in ("5-15", "15-40", "40-150"):
            a, b = t["depth_by_km"].get(k), s["depth_by_km"].get(k)
            if a and b and a["p50"] is not None and b["p50"] is not None:
                terms.append(_l2(a["p50"], b["p50"]))
        # (world_depth_by_km is reported, not scored: EXP-2's world planes are the layout trend, whose sea floor
        # sits ~10 blocks below the network's tiles - SO-ocean-measure.md; the tiles' 40-150 km bin is the abyss)
        g["sea_depth"] = float(np.mean(terms)) if terms else 0.0
        if "depth_hist" in t and "depth_hist" in s:
            g["hypsometry"] = float(np.abs(np.cumsum(t["depth_hist"]) - np.cumsum(s["depth_hist"])).sum()) / 10.0
            g["deep"] = float(np.mean([abs(t["depth_q"][q] - s["depth_q"][q]) for q in ("0.9", "0.99", "0.999")])) / 20.0
        terms = []
        for k in ("2-5", "5-15", "15-40", "40-150"):
            a, b = t["relief_by_km"].get(k), s["relief_by_km"].get(k)
            if a and b:
                terms.append(_l2(a["p50"], b["p50"]) + abs(a["flat1"] - b["flat1"]) / 0.1)
        g["floor_relief"] = float(np.mean(terms)) if terms else 0.0
        g["tectonics"] = (_l2r(t["trench_share"], s["trench_share"], 0.002)
                          + _l2r(t["ridge_share"], s["ridge_share"], 0.002)) / 2.0     # log4 = log2 / 2
        g["seamounts"] = _l2r(t["seamounts_per_1e6km2"], s["seamounts_per_1e6km2"], 0.5)
        if "oceanic_islands_per_1e6km2" in t and "oceanic_islands_per_1e6km2" in s:
            g["seamounts"] += _l2r(t["oceanic_islands_per_1e6km2"], s["oceanic_islands_per_1e6km2"], 0.05)
    if "c4_coast_km_per_1000km2" in t and "c4_coast_km_per_1000km2" in s:
        g["islands"] = float(np.mean([_l2r(a, b, 0.5) for a, b in zip(t["c4_islands_per_1e4km2_zone"],
                                                                      s["c4_islands_per_1e4km2_zone"])]))
        g["coastline"] = _l2(t["c4_coast_km_per_1000km2"], s["c4_coast_km_per_1000km2"]) + \
            abs(t["c4_complexity"] - s["c4_complexity"]) / 0.2
        if "coast_km_per_1000km2" in t and "coast_km_per_1000km2" in s:
            g["coastline"] += _l2(t["coast_km_per_1000km2"], s["coast_km_per_1000km2"])
        g["archipelago"] = abs(t["archipelago_share"] - s["archipelago_share"]) / 0.1
    shore = []
    for key in ("c1_profile", "c4_profile"):
        if key in t and key in s:
            for k, a in t[key].items():
                b = s[key].get(k, {})
                for side in ("up50", "dn50"):
                    if a.get(side) is not None and b.get(side) is not None:
                        shore.append(_l2(a[side], b[side]))
    if shore:
        g["shore"] = float(np.mean(shore))
    if "c1_bands" in t and "c1_bands" in s:
        g["bands"] = float(np.mean([_l2(t["c1_bands"][k], s["c1_bands"][k], 0.5) for k in t["c1_bands"]])) + \
            _l2(t["c1_shore_slope"]["p50"], s["c1_shore_slope"]["p50"])
    g = {k: v * WEIGHTS.get(k, 1.0) for k, v in g.items()}
    g["total"] = float(sum(g.values()))
    return g


# ----------------------------------------------------------------------------- whole-generator measurement
_HFN = None


def _job(args):
    item = args
    acc: dict = {}
    accumulate(_HFN(item.seed, item.x0, item.z0, item.n, item.step), item, acc)
    return acc


def _run_stage(items, workers: int, acc: dict) -> None:
    if workers <= 1:
        parts = [_job(i) for i in items]
    else:
        import multiprocessing as mp
        with mp.get_context("fork").Pool(workers) as pool:
            parts = pool.map(_job, items, chunksize=1)
    for p in parts:
        merge(acc, p)


def measure_generator(height_fn, seed_list, workers: int = 8, coast: bool = True) -> dict:
    """All four plane kinds of a generator: height_fn(seed, x0, z0, n, step) -> (n, n) int block heights (row = x).
    Returns the merged accumulator (summarize it for the metrics). Workers fork after height_fn is set."""
    global _HFN
    _HFN = height_fn
    acc: dict = {}
    _run_stage(base_spec(seed_list), workers, acc)
    if coast:
        _run_stage(coast_spec(acc), workers, acc)
        _run_stage(fine_spec(acc), workers, acc)
    return acc


# ----------------------------------------------------------------------------- native Standard (ctypes)
class NativeStandard:
    """The real native Standard generator (libstonebreak_worldgen) at any stride: sbw_sample_columns raw heights.
    Shape >= 2 sends the scale's height-curve v2 rates / knots as NativeTerrain.applyStandardShape does (1:4)."""

    def __init__(self, lib: str, shape: int):
        import ctypes
        self.ct = ctypes
        self.lib = ctypes.CDLL(lib)
        self.lib.sbw_config_size.restype = ctypes.c_int32
        self.lib.sbw_standard_shape_max.restype = ctypes.c_int32
        self.lib.sbw_cv_generator_create.restype = ctypes.c_void_p
        self.lib.sbw_cv_generator_destroy.argtypes = [ctypes.c_void_p]
        self.lib.sbw_last_error.restype = ctypes.c_char_p
        self.lib.sbw_sample_columns.argtypes = [ctypes.c_void_p, ctypes.c_int64, ctypes.c_int64, ctypes.c_int32,
                                                ctypes.c_int32, ctypes.c_uint32, ctypes.c_void_p, ctypes.c_void_p,
                                                ctypes.c_void_p, ctypes.c_void_p]
        if shape > self.lib.sbw_standard_shape_max():
            raise RuntimeError(f"{lib} generates Standard shapes up to {self.lib.sbw_standard_shape_max()}, not {shape}")
        self.shape = shape
        self.gens: dict = {}

    def _gen(self, seed: int):
        g = self.gens.get(seed)
        if g is None:
            ct = self.ct
            buf = (ct.c_uint8 * self.lib.sbw_config_size())()
            self.lib.sbw_config_defaults(buf)
            ct.c_int64.from_buffer(buf, 8).value = seed
            ct.c_uint32.from_buffer(buf, 36).value = 0          # no features / carving: raw heights only
            ct.c_uint16.from_buffer(buf, 238).value = self.shape
            ct.c_int32.from_buffer(buf, 160).value = 256          # small caches: sparse strided samples
            if self.shape >= 2:
                for i, v in enumerate((32.0, 16.0, 24.0, 38.0)):
                    ct.c_double.from_buffer(buf, 48 + 8 * i).value = v
                for i, v in enumerate((600.0, 2000.0, 10.0, 150.0, 300.0)):
                    ct.c_double.from_buffer(buf, 80 + 8 * i).value = v
            g = self.lib.sbw_cv_generator_create(buf)
            if not g:
                raise RuntimeError(self.lib.sbw_last_error().decode())
            for old in list(self.gens):
                self.lib.sbw_cv_generator_destroy(self.gens.pop(old))
            self.gens[seed] = g
        return g

    def __call__(self, seed: int, x0: int, z0: int, n: int, step: int) -> np.ndarray:
        h = np.empty(n * n, np.int32)
        rc = self.lib.sbw_sample_columns(self._gen(seed), x0, z0, n, step, 0, h.ctypes.data, None, None, None)
        if rc != 0:
            raise RuntimeError(f"sbw_sample_columns {rc}: {self.lib.sbw_last_error().decode()}")
        return h.reshape(n, n)


# ----------------------------------------------------------------------------- Python model (distill_fit)
SPARSE_WARP_STEP = 32                # strides above this use the sparse warp (the warp lattice is 16 blocks)
SPARSE_RANGE_GRID = 64               # blocks between range / spur noise samples on the sparse path


def _sparse_warp(ch, p, seed: int, x0: int, z0: int, n: int, step: int):
    """distill_fit.warped_lattice_field for large strides: the fit's dense 8-block grid over a 320,000-block world
    window would be 1.6 G samples. Here the warp is read at the samples themselves (its period >= 400 blocks: the
    16-block lattice's B-spline is the field) and the range / spur fields at the warped positions are bilinear from a
    SPARSE_RANGE_GRID grid (range period >= 900 blocks: < 1 % interpolation error). Statistically the same field."""
    from terrain_slm.eval import distill_fit as DF
    wx = ch.warp.grid(seed + 21, x0, z0, n, n, step).astype(np.float64)
    wz = ch.warp.grid(seed + 22, x0, z0, n, n, step).astype(np.float64)
    xs = x0 + np.arange(n) * step
    zs = z0 + np.arange(n) * step
    px = xs[:, None] + p.warp_amp * wx
    pz = zs[None, :] + p.warp_amp * wz
    G = SPARSE_RANGE_GRID
    pad = int(math.ceil(p.warp_amp * 1.2)) + 2 * G
    ax0, az0 = (int(xs[0]) - pad) // G * G, (int(zs[0]) - pad) // G * G
    mx = (int(xs[-1]) + pad - ax0) // G + 2
    mz = (int(zs[-1]) + pad - az0) // G + 2
    coords = np.stack([((px - ax0) / G).ravel(), ((pz - az0) / G).ravel()])
    s2 = DF.fbm_std(2)
    out = []
    for node, salt in ((ch.range, 8), (ch.spur, 23)):
        d = node.grid(seed + salt, ax0, az0, mx, mz, G)
        out.append(ndi.map_coordinates(d, coords, order=1, mode="nearest").reshape(n, n) / s2)
    return out[0], out[1]


def model_height_fn(params):
    """height_fn over distill_fit's Python model of the Standard shape (`params`: a distill_fit.Params): exact fit
    path for strides <= SPARSE_WARP_STEP (tiles), `_sparse_warp` above (world planes)."""
    from terrain_slm.eval import distill_fit as DF

    def fn(seed: int, x0: int, z0: int, n: int, step: int) -> np.ndarray:
        ch = DF.Channels(params)
        if step <= SPARSE_WARP_STEP:
            return DF.distilled_height(params, ch, seed, x0, z0, n, step)
        orig = DF.warped_lattice_field
        DF.warped_lattice_field = _sparse_warp
        try:
            return DF.distilled_height(params, ch, seed, x0, z0, n, step)
        finally:
            DF.warped_lattice_field = orig
    return fn


# ----------------------------------------------------------------------------- EXP-2 sampler
class Exp2Sampler:
    """EXP-2 planes: world = the layout trend (controls2_at) through the 1:4 v2 curve; tiles = TileBuilder."""

    def __init__(self, device: str, model=None):
        import torch
        from terrain_slm.eval.distill_sample import game_world
        from terrain_slm.model_files import DEFAULT_MODEL
        from terrain_slm.paths import MODEL_DIR
        from terrain_slm.world.generator import GenConfig
        from terrain_slm.world.generator2 import WorldGenerator2
        from terrain_slm.world.tiles import TileBuilder
        self.torch = torch
        self.device = device
        model_dir = Path(model or DEFAULT_MODEL)
        if not model_dir.is_absolute():
            model_dir = MODEL_DIR / model_dir
        self.world = game_world("1:4", 2, "belts")
        self.gen = WorldGenerator2(model_dir, 0, device, GenConfig())
        self.gen.warm_up()
        self.builder = TileBuilder(self.gen, self.world)
        self.curve = self.world.curve()

    def world_plane(self, item: Item) -> dict:
        from terrain_slm.world import controls2 as C2
        torch = self.torch
        xs, zs = _xz(item)
        out = {k: np.empty((item.n, item.n), np.float32) for k in ("trend", "trench", "ridge", "coast")}
        rows = 200
        with torch.no_grad():
            for r0 in range(0, item.n, rows):
                r1 = min(item.n, r0 + rows)
                ci = torch.tensor(xs[r0:r1] / 4.0, device=self.device, dtype=torch.float32).view(-1, 1)
                cj = torch.tensor(zs / 4.0, device=self.device, dtype=torch.float32).view(1, -1)
                ci, cj = ci.expand(r1 - r0, item.n).contiguous(), cj.expand(r1 - r0, item.n).contiguous()
                c = C2.controls2_at(ci, cj, item.seed, "belts")
                for k in out:
                    out[k][r0:r1] = c[k].float().cpu().numpy()
        e = np.maximum(out["trend"].astype(np.float64), -11000.0)
        h = np.clip(np.floor(self.curve.to_block_height_exact(e)), Y_LO, Y_HI).astype(np.int16)
        return {"height": h, **{k: v.astype(np.float16) for k, v in out.items() if k != "trend"},
                "trend": out["trend"]}

    def tile_plane(self, item: Item) -> dict:
        lod = item.step
        with self.torch.no_grad():
            p = self.builder.build(item.seed, item.x0 // (256 * lod), item.z0 // (256 * lod), lod)
        return {"height": np.asarray(p[0]).astype(np.int16), "biome": np.asarray(p[1]).astype(np.int16),
                "water": np.asarray(p[2]).astype(np.int16)}


def _meta(item: Item) -> np.ndarray:
    return np.array([item.seed, item.x0, item.z0, item.n, item.step, item.ring], dtype=np.int64)


def _item_from(kind: str, meta, weight: float = 1.0) -> Item:
    s, x0, z0, n, step, ring = (int(v) for v in meta)
    return Item(s, x0, z0, n, step, kind, ring, weight)


def load_dir(d: Path):
    """(height, Item) for every plane of a sample dir, in stage order (world, tile, coast4, coast1)."""
    spec = json.loads((d / "spec.json").read_text())
    for it in spec["items"]:
        item = Item(**it)
        f = d / item.name()
        if f.exists():
            yield np.load(f)["height"], item


def _save(out: Path, item: Item, planes: dict) -> None:
    f = out / item.name()
    f.parent.mkdir(parents=True, exist_ok=True)
    tmp = f.with_suffix(".tmp.npz")
    np.savez_compressed(tmp, meta=_meta(item), weight=np.float64(item.weight), **planes)
    tmp.rename(f)


def _write_spec(out: Path, items: list[Item], extra: dict | None = None) -> None:
    (out / "spec.json").write_text(json.dumps({"items": [asdict(i) for i in items], **(extra or {})}, indent=0))


def _stage(out: Path, items: list[Item], make, acc: dict, log: str) -> None:
    t0 = time.monotonic()
    for k, item in enumerate(items):
        f = out / item.name()
        if not f.exists():
            t = time.monotonic()
            _save(out, item, make(item))
            print(f"[{log} {k + 1}/{len(items)}] {item.name()} {time.monotonic() - t:.1f} s", flush=True)
        accumulate(np.load(f)["height"], item, acc)
    print(f"{log}: {len(items)} planes, {(time.monotonic() - t0) / 60:.1f} min", flush=True)


def cmd_sample(args) -> None:
    out = Path(args.out)
    out.mkdir(parents=True, exist_ok=True)
    s = seeds(args.seeds, args.master_seed)
    sampler = Exp2Sampler(args.device, args.model)
    (out / "curve.json").write_text(json.dumps({"scale": "1:4", "version": 2, "model": sampler.gen.model_id}) + "\n")
    acc: dict = {}
    spec = base_spec(s)
    worlds = [i for i in spec if i.kind == "world"]
    tiles = [i for i in spec if i.kind == "tile"]
    _stage(out, worlds, sampler.world_plane, acc, "world")
    items = spec + coast_spec(acc)
    _write_spec(out, items)
    _stage(out, coast_spec(acc), sampler.tile_plane, acc, "coast4")
    items = items + fine_spec(acc)
    _write_spec(out, items)
    _stage(out, fine_spec(acc), sampler.tile_plane, acc, "coast1")
    if not args.no_tiles:
        _stage(out, tiles, sampler.tile_plane, acc, "tile")
    _write_spec(out, items)
    print("done", flush=True)


def cmd_standard(args) -> None:
    """The same planes from the real native Standard generator. world + tile items come from --spec (or the default
    seeds); coast items are chosen on the Standard world planes themselves."""
    out = Path(args.out)
    out.mkdir(parents=True, exist_ok=True)
    if args.spec:
        spec = [Item(**i) for i in json.loads(Path(args.spec).read_text())["items"]]
        spec = [i for i in spec if i.kind in ("world", "tile")]
    else:
        spec = base_spec(seeds(args.seeds, args.master_seed))
    (out / "curve.json").write_text(json.dumps({"scale": "1:4", "version": 2 if args.shape >= 2 else 1,
                                                "standard_shape": args.shape, "lib": args.lib}) + "\n")
    global _HFN
    _HFN = NativeStandard(args.lib, args.shape)

    def stage(items):
        todo = [i for i in items if not (out / i.name()).exists()]
        t0 = time.monotonic()
        if todo:
            import multiprocessing as mp
            with mp.get_context("fork").Pool(args.workers) as pool:
                for item, h in zip(todo, pool.imap(_height_job, todo, chunksize=1)):
                    _save(out, item, {"height": h.astype(np.int16)})
        acc_part: dict = {}
        for i in items:
            accumulate(np.load(out / i.name())["height"], i, acc_part)
        print(f"{len(items)} planes ({len(todo)} new) in {time.monotonic() - t0:.1f} s", flush=True)
        return acc_part

    acc = stage(spec)
    c4 = coast_spec(acc)
    merge(acc, stage(c4))
    c1 = fine_spec(acc)
    stage(c1)
    _write_spec(out, spec + c4 + c1)


def _height_job(item: Item) -> np.ndarray:
    return _HFN(item.seed, item.x0, item.z0, item.n, item.step)


def measure_dir(d: Path, workers: int = 8) -> dict:
    items = [(h, i) for h, i in load_dir(Path(d))]
    acc: dict = {}
    if workers > 1:
        import multiprocessing as mp
        with mp.get_context("fork").Pool(workers) as pool:
            for part in pool.imap_unordered(_acc_job, items, chunksize=4):
                merge(acc, part)
    else:
        for h, i in items:
            accumulate(h, i, acc)
    r = summarize(acc)
    r["dir"] = str(d)
    return r


def _acc_job(args):
    h, item = args
    acc: dict = {}
    accumulate(h, item, acc)
    acc.pop("coast_pts", None)
    acc.pop("fine_pts", None)
    return acc


def _flat(d: dict, prefix: str = "") -> dict:
    out = {}
    for k, v in d.items():
        if isinstance(v, dict):
            out.update(_flat(v, f"{prefix}{k}."))
        elif isinstance(v, list) and len(v) <= 8:
            out[f"{prefix}{k}"] = "/".join("-" if x is None else f"{x:.3g}" for x in v)
        else:
            out[f"{prefix}{k}"] = v
    return out


def print_table(results: list[dict]) -> None:
    flats = [_flat({k: v for k, v in r.items() if k not in ("depth_hist",)}) for r in results]
    keys = list(dict.fromkeys(k for f in flats for k in f))
    print(f"{'metric':44s}" + "".join(f"{Path(r.get('dir', '?')).name[:26]:>28s}" for r in results))
    for k in keys:
        cells = []
        for f in flats:
            v = f.get(k)
            cells.append("-" if v is None else (f"{v:.4g}" if isinstance(v, float) else str(v)))
        print(f"{k[:44]:44s}" + "".join(f"{c[:27]:>28s}" for c in cells))


def cmd_measure(args) -> None:
    results = [measure_dir(Path(d), args.workers) for d in args.dirs]
    print_table(results)
    for r in results[1:]:
        g = distance(results[0], r)
        print(f"\ndistance {Path(r['dir']).name} -> {Path(results[0]['dir']).name}:",
              json.dumps({k: round(v, 3) for k, v in g.items()}))
        r["distance"] = g
    if args.json:
        Path(args.json).write_text(json.dumps(results, indent=1))


def main(argv=None) -> None:
    ap = argparse.ArgumentParser()
    sub = ap.add_subparsers(dest="cmd", required=True)
    a = sub.add_parser("sample")
    a.add_argument("--out", required=True)
    a.add_argument("--seeds", type=int, default=8)
    a.add_argument("--master-seed", type=int, default=MASTER_SEED)
    a.add_argument("--device", default="cuda:0")
    a.add_argument("--model", default=None)
    a.add_argument("--no-tiles", action="store_true", help="world + coast planes only")
    a = sub.add_parser("standard")
    a.add_argument("--out", required=True)
    a.add_argument("--lib", required=True)
    a.add_argument("--shape", type=int, default=2)
    a.add_argument("--spec", default=None)
    a.add_argument("--seeds", type=int, default=8)
    a.add_argument("--master-seed", type=int, default=MASTER_SEED)
    a.add_argument("--workers", type=int, default=12)
    a = sub.add_parser("measure")
    a.add_argument("dirs", nargs="+")
    a.add_argument("--json")
    a.add_argument("--workers", type=int, default=8)
    args = ap.parse_args(argv)
    {"sample": cmd_sample, "standard": cmd_standard, "measure": cmd_measure}[args.cmd](args)


if __name__ == "__main__":
    main()
