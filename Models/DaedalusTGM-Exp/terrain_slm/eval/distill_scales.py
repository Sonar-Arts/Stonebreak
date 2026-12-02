"""Multi-scale land / sea / water-body metrics (agent SC1, 2026-12-02): EXP-2 vs Standard at every view scale.

distill_ocean measures the world (+-160k blocks, a 200-block lattice) and coast tiles; distill_stats the spawn area's
height statistics. Neither sees WHAT KIND of water a continent holds: Standard shape 3 matched EXP-2's world land share
and basin sizes while its continents stayed a sponge of 1-3k-block inland seas (user, 2026-12-01). This module measures
one square WINDOW plane (int block heights, row = x, sample spacing `step` blocks) at a time:

  land          land share (columns >= y 64)
  water bodies  4-connected sub-sea components: count per 1e6 blocks^2 of window, area-weighted size classes
                (blocks^2), and ENCLOSED water (components that do not touch the window edge: inland at this scale)
  ocean         `ocean` mask (optional, same shape): water that a WORLD-scale plane connects to the open ocean (see
                `world_ocean`). inland = sub-sea and not ocean. Reported: inland share of all water, inland water as a
                share of the continent (land + inland water)
  land masses   largest land component's share of land, area-weighted land component size classes
  coast         coastline length (sample edges x step) per 1e6 blocks^2
  distance      distance to the coast (blocks, Euclidean on the sample grid) p10 / p50 / p90 for land and for sea
  hypsometry    land height above sea and sea depth quantiles (blocks)
  biome         optional biome-name plane: OCEAN-biome share of inland water and of ocean water (EXP-2 / shape 2-3 lake
                rules), BEACH share of land within 2 samples of inland water

Planes with step >= 4 use a 1-sample Gaussian-smoothed land mask for topology (EXP-2 overview samples are 240 m cell
means, Standard samples are points; distill_ocean does the same). `distance(t, s)` scores one window class (same
scale) of a candidate against a target, every group ~1 at "clearly different".
"""
from __future__ import annotations

import math

import numpy as np
from scipy import ndimage as ndi

SEA = 64
SIZE_EDGES = (1e4, 1e5, 1e6, 1e7, 1e8, 1e9)        # blocks^2: 100^2, 316^2, 1k^2, 3.2k^2, 10k^2, 32k^2
OCEAN_MIN_AREA = 1e9                               # world plane: a water body this big (or touching the world edge) is
                                                   # open ocean (~3.6e6 km^2 at 1:4; EXP-2's world ocean is >1e7 km^2)
DIST_Q = (0.1, 0.5, 0.9)
LAND_Q = (0.1, 0.5, 0.9, 0.99)
SEA_Q = (0.1, 0.5, 0.9)
OCEAN_BIOMES = ("OCEAN",)                          # a sub-sea column with any other biome is a lake (land biome)


def land_mask(h: np.ndarray, step: float) -> np.ndarray:
    if step < 4:
        return h >= SEA
    return ndi.gaussian_filter(h.astype(np.float64), 1.0, mode="nearest") >= SEA


def _components(m: np.ndarray):
    lab, n = ndi.label(m)
    if n == 0:
        return lab, np.zeros(0, np.int64), np.zeros(0, bool)
    sizes = np.bincount(lab.ravel(), minlength=n + 1)[1:]
    edge = np.zeros(n + 1, bool)
    for e in (lab[0], lab[-1], lab[:, 0], lab[:, -1]):
        edge[np.unique(e)] = True
    return lab, sizes, edge[1:]


def _size_classes(sizes_blocks: np.ndarray) -> list[float]:
    """Area-weighted share of the total in each SIZE_EDGES class."""
    tot = sizes_blocks.sum()
    if tot <= 0:
        return [0.0] * (len(SIZE_EDGES) + 1)
    k = np.searchsorted(np.asarray(SIZE_EDGES), sizes_blocks, side="right")
    return [float(sizes_blocks[k == i].sum() / tot) for i in range(len(SIZE_EDGES) + 1)]


def world_ocean(h: np.ndarray, step: float) -> np.ndarray:
    """Open-ocean mask of a WORLD plane: sea components touching the plane's edge or larger than OCEAN_MIN_AREA."""
    sea = ~land_mask(h, step)
    lab, sizes, edge = _components(sea)
    big = edge | (sizes * step * step >= OCEAN_MIN_AREA)
    keep = np.concatenate([[False], big])
    return keep[lab]


def ocean_for_window(h: np.ndarray, step: float, world_ocean_mask: np.ndarray, world_x0: float, world_z0: float,
                     world_step: float, x0: float, z0: float) -> np.ndarray:
    """Window ocean mask: a window sea component is ocean if it touches the window edge AND overlaps a world-ocean
    sample (it continues out to the open ocean); components enclosed by the window are inland at every scale."""
    sea = ~land_mask(h, step)
    lab, sizes, edge = _components(sea)
    xs = x0 + np.arange(h.shape[0]) * step
    zs = z0 + np.arange(h.shape[1]) * step
    wi = np.clip(np.round((xs - world_x0) / world_step).astype(int), 0, world_ocean_mask.shape[0] - 1)
    wj = np.clip(np.round((zs - world_z0) / world_step).astype(int), 0, world_ocean_mask.shape[1] - 1)
    wo = world_ocean_mask[wi][:, wj]
    hit = np.zeros(len(sizes) + 1, bool)
    hit[np.unique(lab[wo & sea])] = True
    hit[0] = False
    ok = np.concatenate([[False], edge]) & hit
    return ok[lab]


def window_metrics(h: np.ndarray, step: float, ocean: np.ndarray | None = None, biome: np.ndarray | None = None) -> dict:
    """Metrics of one window plane (see the module docstring). `ocean` / `biome` optional, same shape as `h`."""
    n0, n1 = h.shape
    area = n0 * n1 * step * step
    land = land_mask(h, step)
    sea = ~land
    out: dict = {"land": float(land.mean())}
    lab, sizes, edge = _components(sea)
    sz = sizes * step * step
    min_area = 4 * step * step                      # resolvable bodies only (>= 2 x 2 samples) are counted
    out["water_per_1e6"] = float((sz >= min_area).sum() / area * 1e6)
    out["water_size"] = _size_classes(sz)
    wtot = max(sz.sum(), 1e-9)
    out["enclosed_share"] = float(sz[~edge].sum() / wtot) if len(sz) else 0.0
    out["enclosed_per_1e6"] = float(((sz >= min_area) & ~edge).sum() / area * 1e6)
    out["enclosed_size"] = _size_classes(sz[~edge])
    if ocean is None:
        ocean = np.concatenate([[False], edge])[lab]          # fallback: edge-connected water = ocean
    oc = ocean & sea
    inland = sea & ~oc
    out["inland_share"] = float(inland.sum() / max(sea.sum(), 1))
    out["inland_of_continent"] = float(inland.sum() / max(land.sum() + inland.sum(), 1))
    llab, lsizes, _ = _components(land)
    lsz = lsizes * step * step
    out["largest_land"] = float(lsz.max() / lsz.sum()) if len(lsz) else 0.0
    out["land_size"] = _size_classes(lsz)
    edges = (land[1:] != land[:-1]).sum() + (land[:, 1:] != land[:, :-1]).sum()
    out["coast_per_1e6"] = float(edges * step / area * 1e6)
    if land.any() and sea.any():
        dl = ndi.distance_transform_edt(land) * step
        ds = ndi.distance_transform_edt(sea) * step
        out["dist_land"] = [float(v) for v in np.quantile(dl[land], DIST_Q)]
        out["dist_sea"] = [float(v) for v in np.quantile(ds[sea], DIST_Q)]
    else:
        out["dist_land"] = out["dist_sea"] = [float("nan")] * len(DIST_Q)
    hl = h[h >= SEA] - SEA
    hs = SEA - h[h < SEA]
    out["land_h"] = [float(v) for v in np.quantile(hl, LAND_Q)] if hl.size else [float("nan")] * len(LAND_Q)
    out["sea_d"] = [float(v) for v in np.quantile(hs, SEA_Q)] if hs.size else [float("nan")] * len(SEA_Q)
    out.update(range_metrics(h, step, land))
    if biome is not None:
        is_ocean_b = np.isin(biome, OCEAN_BIOMES)
        sub = h < SEA
        inl = sub & inland
        out["ocean_biome_of_inland"] = float((is_ocean_b & inl).sum() / max(inl.sum(), 1)) if inl.any() else float("nan")
        ocs = sub & oc
        out["ocean_biome_of_ocean"] = float((is_ocean_b & ocs).sum() / max(ocs.sum(), 1)) if ocs.any() else float("nan")
        out["ocean_biome_of_sub"] = float((is_ocean_b & sub).sum() / max(sub.sum(), 1)) if sub.any() else float("nan")
        ring = ndi.binary_dilation(inl, iterations=2) & (h >= SEA)
        out["beach_by_inland"] = float((biome[ring] == "BEACH").mean()) if ring.any() else float("nan")
    return out


HIGH_Y = 150                                       # high ground (~2.2 km at 1:4, distill_biomes.HIGH_Y)


def range_metrics(h: np.ndarray, step: float, land: np.ndarray | None = None) -> dict:
    """Mountain-range structure (the tectonics question): high ground (y >= HIGH_Y) share of land, massif width
    (2 x distance to the massif edge, p50 / p90 over high ground, blocks), high-ground components per 1e6 blocks^2 of
    land and their area-weighted size classes, the largest one's share, and how far high ground stands from the coast
    (p50 / p90 blocks)."""
    land = land if land is not None else land_mask(h, step)
    high = h >= HIGH_Y
    out = {"high_of_land": float(high.sum() / max(land.sum(), 1))}
    if high.sum() < 4:
        out.update(massif_width=[float("nan")] * 2, high_per_1e6_land=0.0, high_size=[0.0] * (len(SIZE_EDGES) + 1),
                   high_largest=float("nan"), high_coast_dist=[float("nan")] * 2)
        return out
    w = 2.0 * ndi.distance_transform_edt(high) * step
    out["massif_width"] = [float(v) for v in np.quantile(w[high], (0.5, 0.9))]
    _, sizes, _ = _components(high)
    sz = sizes * step * step
    out["high_per_1e6_land"] = float((sz >= 4 * step * step).sum() / max(land.sum() * step * step, 1) * 1e6)
    out["high_size"] = _size_classes(sz)
    out["high_largest"] = float(sz.max() / sz.sum())
    dc = ndi.distance_transform_edt(land) * step
    out["high_coast_dist"] = [float(v) for v in np.quantile(dc[high], (0.5, 0.9))]
    return out


RIVER_PROFILE = (2, 4, 8, 16, 32, 64, 128, 256)    # blocks from the nearest river channel (valley cross-section bins)


def river_metrics(h: np.ndarray, water: np.ndarray, flow: np.ndarray | None, step: float,
                  biome: np.ndarray | None = None) -> dict:
    """Rivers and lakes of a window (EXP-2 tile planes: water = first non-water y or -1, flow = D8 octant or -1).
    river = flow >= 0. Channel length from the medial axis (river samples at a local maximum of their distance to the
    bank), density per 1e6 blocks^2 of land, widths (2 x medial distance) and depths (water - ground) p10/p50/p90,
    the share of river channel (components) ending in the sea / in a lake / at neither (the window edge), sinuosity
    (medial length / bounding-box diagonal of components >= 64 blocks long), land distance to the nearest river
    p50 / p90, the valley cross-section (median ground above the nearest river's water by distance bin), and lakes:
    above sea (water > ground, water > sea level, not river) and sub-sea lakes (below sea, not the OCEAN biome)."""
    land = h >= SEA
    area_land = max(land.sum() * step * step, 1.0)
    out: dict = {}
    river = (flow >= 0) if flow is not None else np.zeros(h.shape, bool)
    wet = water > h
    above_lake = wet & (water > SEA) & ~ndi.binary_dilation(river, iterations=2)
    sub = h < SEA
    ocean_b = np.isin(biome, OCEAN_BIOMES) if biome is not None else sub
    sub_lake = sub & ~ocean_b
    for name, m in (("lake_above", above_lake), ("lake_sub", sub_lake)):
        _, sizes, _ = _components(m)
        sz = sizes * step * step
        keep = sz >= 4 * step * step
        out[f"{name}_per_1e6_land"] = float(keep.sum() / area_land * 1e6)
        out[f"{name}_share_land"] = float(m.sum() * step * step / area_land)
        out[f"{name}_size"] = _size_classes(sz)
    if above_lake.any():
        out["lake_above_level"] = [float(v) for v in np.quantile(water[above_lake] - SEA, (0.1, 0.5, 0.9))]
    else:
        out["lake_above_level"] = [float("nan")] * 3
    if not river.any():
        out.update(river_per_1e6_land=0.0, river_width=[float("nan")] * 3, river_depth=[float("nan")] * 3,
                   river_end=[float("nan")] * 3, river_sinuosity=float("nan"), river_spacing=[float("nan")] * 2,
                   valley_profile=[float("nan")] * (len(RIVER_PROFILE) - 1))
        return out
    d_in = ndi.distance_transform_edt(river)
    medial = river & (d_in >= ndi.maximum_filter(d_in, size=3) - 1e-9)
    length = medial.sum() * step
    out["river_per_1e6_land"] = float(length / area_land * 1e6)
    out["river_width"] = [float(v) for v in np.quantile(np.maximum(2 * d_in[medial] - 1, 1) * step, (0.1, 0.5, 0.9))]
    dep = (water - h)[river & wet]
    out["river_depth"] = [float(v) for v in np.quantile(dep, (0.1, 0.5, 0.9))] if dep.size else [float("nan")] * 3
    lab, n = ndi.label(river, structure=np.ones((3, 3)))
    near_sea = ndi.binary_dilation(sub & ocean_b, iterations=2)
    near_lake = ndi.binary_dilation(sub_lake | above_lake, iterations=2)
    mlen = ndi.sum(medial, lab, index=np.arange(1, n + 1)) * step
    sea_hit = ndi.maximum(near_sea, lab, index=np.arange(1, n + 1)) > 0
    lake_hit = ndi.maximum(near_lake, lab, index=np.arange(1, n + 1)) > 0
    tot = max(mlen.sum(), 1e-9)
    out["river_end"] = [float(mlen[sea_hit].sum() / tot), float(mlen[~sea_hit & lake_hit].sum() / tot),
                        float(mlen[~sea_hit & ~lake_hit].sum() / tot)]
    sl = ndi.find_objects(lab)
    sin = []
    for k, s_ in enumerate(sl):
        if mlen[k] < 64:
            continue
        diag = math.hypot((s_[0].stop - s_[0].start) * step, (s_[1].stop - s_[1].start) * step)
        sin.append(mlen[k] / max(diag, step))
    out["river_sinuosity"] = float(np.median(sin)) if sin else float("nan")
    dist, idx = ndi.distance_transform_edt(~river, return_indices=True)
    dist = dist * step
    dl = dist[land & ~river]
    out["river_spacing"] = [float(v) for v in np.quantile(dl, (0.5, 0.9))] if dl.size else [float("nan")] * 2
    wl = np.where(wet, water, h)[idx[0], idx[1]]
    above = (h - wl).astype(np.float64)
    prof = []
    for a, b in zip(RIVER_PROFILE[:-1], RIVER_PROFILE[1:]):
        m = land & (dist >= a) & (dist < b)
        prof.append(float(np.median(above[m])) if m.sum() > 20 else float("nan"))
    out["valley_profile"] = prof
    return out


def mean_metrics(ms: list[dict]) -> dict:
    """Element-wise mean over windows (NaN-aware) of metric dicts with the same keys."""
    out = {}
    for k in ms[0]:
        vals = [m[k] for m in ms if k in m]
        if isinstance(vals[0], list):
            a = np.array(vals, dtype=np.float64)
            out[k] = [float(v) for v in np.nanmean(a, axis=0)]
        else:
            a = np.array(vals, dtype=np.float64)
            out[k] = float(np.nanmean(a)) if np.isfinite(a).any() else float("nan")
    return out


def _lg(a, b, eps):
    return abs(math.log2((a + eps) / (b + eps)))


def _tv(a, b):
    return 0.5 * sum(abs(x - y) for x, y in zip(a, b))


def distance(t: dict, s: dict) -> dict:
    """Per-group distance of candidate `s` to target `t` (window metrics or their means, same window class)."""
    g = {
        "land": abs(t["land"] - s["land"]) / 0.1,
        "water_count": _lg(t["water_per_1e6"], s["water_per_1e6"], 0.05),
        "water_size": _tv(t["water_size"], s["water_size"]) / 0.15,
        "inland": abs(t["inland_share"] - s["inland_share"]) / 0.1
                  + abs(t["inland_of_continent"] - s["inland_of_continent"]) / 0.05,
        "land_mass": abs(t["largest_land"] - s["largest_land"]) / 0.1 + _tv(t["land_size"], s["land_size"]) / 0.15,
        "coast": _lg(t["coast_per_1e6"], s["coast_per_1e6"], 1.0),
        "dist": float(np.nanmean([_lg(a, b, 10.0) for a, b in zip(t["dist_land"] + t["dist_sea"],
                                                                  s["dist_land"] + s["dist_sea"])])),
        "hyps": float(np.nanmean([abs(a - b) / 10.0 for a, b in zip(t["land_h"] + t["sea_d"], s["land_h"] + s["sea_d"])])),
    }
    g = {k: (0.0 if not np.isfinite(v) else float(v)) for k, v in g.items()}
    g["total"] = float(sum(g.values()))
    return g
