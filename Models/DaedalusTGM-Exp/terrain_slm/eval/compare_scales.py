"""Multi-scale comparison EXP-2 | Standard shape 2 | Standard shape 3 (agent SC1, 2026-12-02).

    # EXP-2 network tiles (GPU; CUDA_VISIBLE_DEVICES=1), cached, resumable. --windows limits the set:
    python -m terrain_slm.eval.compare_scales exp2 [--seeds 4] [--windows spawn,local,block,interior,continent]
    # EXP-2 layout planes (controls2_at, GPU, cheap) for every window:
    python -m terrain_slm.eval.compare_scales layout
    # Standard (real native lib via standard_native, CPU), heights + biomes; --params <json> for a candidate shape 3:
    python -m terrain_slm.eval.compare_scales standard --shape 3 [--params best.json --tag cand]
    # metrics tables + maps:
    python -m terrain_slm.eval.compare_scales report --maps <dir> [--json out.json] [--tags s2,s3,cand]

Windows (blocks; samples at x0 + i*step, row = x), all centred on spawn except `interior`:

  world      +-160,000  step 200  (1600^2)   EXP-2 = the LAYOUT only (labelled): lod-16 network tiles over 320k blocks
                                             would be ~6,000 tiles per seed (distill_ocean measured layout/network
                                             land-sea agreement 96.7 % on lod-16 tiles; re-checked here per window)
  continent  +-40,960   step 128  (640^2)    network: lod-16 mosaic (400 tiles / seed), else layout (labelled)
  spawn      +-12,288   step 48   (512^2)    network: lod-16 mosaic (36 tiles); the user's terrain-mapper view
  local      +-2,048    step 8    (512^2)    network: lod-8 (4 tiles)
  block      +-128      step 1    (256^2)    network: lod-1 (4 tiles)
  rivers     +-2,048    step 2    (2048^2)   network: lod-2 block-path tiles (64): river channels, lakes, valleys
  drainage   +-12,288   step 8    (3072^2)   network: lod-8 overview tiles (144): the river network (flow plane)
  interior   +-12,288 around the deepest continent interior 80-120k blocks from spawn on the generator's OWN world
             plane (distance from open ocean), step 48, network lod-16 (36 tiles)

Each generator's open ocean is its own world plane's (distill_scales.world_ocean); window water is ocean iff it
reaches the window edge and that world ocean, else inland. Cache: /mnt/extrastorage/terrain-slm-data/distill/scales/
  exp2/tiles/s<seed>_l<lod>_x<tx>_z<tz>.npz   (height, biome, water; distill_ocean's lod-16 tiles are reused)
  exp2/<window>_s<seed>.npz                    (network mosaic; height, biome, water)
  layout/<window>_s<seed>.npz                  (height, trend, land2 = continent2 land weight, cont = continent2 field)
  <tag>/<window>_s<seed>.npz                   (Standard: native heights; biome names at a <= 256^2 sub-grid)
"""
from __future__ import annotations

import argparse
import json
import math
import time
from concurrent.futures import ProcessPoolExecutor
from pathlib import Path

import numpy as np
from scipy import ndimage as ndi

from terrain_slm.eval import distill_ocean as DO
from terrain_slm.eval import distill_scales as DSC

ROOT = Path("/mnt/extrastorage/terrain-slm-data/distill/scales")
OM_TILES = Path("/mnt/extrastorage/terrain-slm-data/distill/ocean/exp2-r3/tile")
OM_WORLD = Path("/mnt/extrastorage/terrain-slm-data/distill/ocean/exp2-r3/world")
# name: (x0, step, n, network lod)
WINDOWS = {
    "world": (-160_000, 200, 1600, None),
    "continent": (-40_960, 128, 640, 16),
    "spawn": (-12_288, 48, 512, 16),
    "local": (-2_048, 8, 512, 8),
    "block": (-128, 1, 256, 1),
    "interior": (None, 48, 512, 16),
    "rivers": (-2_048, 2, 2_048, 2),      # block-path tiles (lod 2 = 2 blocks / sample): rivers, lakes, valleys
    "drainage": (-12_288, 8, 3_072, 8),   # overview tiles (lod 8): the hydro sidecar's river network (flow plane)
}
INTERIOR_RING = (80_000, 120_000)
BIOME_N = 256                     # Standard biome sub-grid side (Python selector replica, std_biomes)
EXP2_OCEAN_IDS = (41, 44, 46, 48)
TILE_PLANES = ("height", "biome", "water", "floor", "roof", "flow", "carve")   # tiles.PLANES order


def exp2_biome_names(ids: np.ndarray) -> np.ndarray:
    from terrain_slm.eval.distill_stats import _DAEDALUS_BIOME
    lut = {**_DAEDALUS_BIOME, **{i: "OCEAN" for i in EXP2_OCEAN_IDS}}
    u, inv = np.unique(ids, return_inverse=True)
    names = np.array([lut.get(int(i), "PLAINS") for i in u], dtype=object)
    return names[inv].reshape(ids.shape)


# ----------------------------------------------------------------------------- windows
def world_plane(src: str, seed: int) -> np.ndarray:
    """World plane heights (1600^2, step 200): EXP-2 = distill_ocean's layout plane, Standard = this cache."""
    if src == "exp2":
        return np.load(OM_WORLD / f"s{seed}.npz")["height"].astype(np.int32)
    return np.load(ROOT / src / f"world_s{seed}.npz")["height"].astype(np.int32)


def interior_centre(h: np.ndarray) -> tuple[int, int]:
    """Block (x, z) of the deepest continent interior 80-120k from spawn (max distance from open ocean), on a 4096
    grid (lod-16 tile aligned)."""
    x0, step, n, _ = WINDOWS["world"]
    oc = DSC.world_ocean(h, step)
    d = ndi.distance_transform_edt(~oc)
    xs = x0 + np.arange(n) * step
    r = np.hypot(xs[:, None], xs[None, :])
    d = np.where((r >= INTERIOR_RING[0]) & (r < INTERIOR_RING[1]), d, -1)
    i, j = np.unravel_index(np.argmax(d), d.shape)
    return int(round(xs[i] / 4096) * 4096), int(round(xs[j] / 4096) * 4096)


def window_origin(name: str, src: str, seed: int) -> tuple[int, int, int, int]:
    x0, step, n, _ = WINDOWS[name]
    if name == "interior":
        cx, cz = interior_centre(world_plane(src, seed))
        half = step * n // 2
        return cx - half, cz - half, step, n
    return x0, x0, step, n


# ----------------------------------------------------------------------------- EXP-2
class Exp2:
    def __init__(self):
        self.s = None

    def sampler(self):
        if self.s is None:
            self.s = DO.Exp2Sampler("cuda")
        return self.s

    def tile(self, seed: int, lod: int, tx: int, tz: int) -> dict:
        """One EXP-2 tile (TileBuilder: the network, what a game world gets): every plane (height, biome, water,
        floor, roof, flow, carve; distill_ocean's reused lod-16 tiles carry the first three)."""
        f = ROOT / "exp2/tiles" / f"s{seed}_l{lod}_x{tx}_z{tz}.npz"
        if f.exists():
            z = np.load(f)
            return {k: z[k] for k in z.files}
        om = OM_TILES / f"s{seed}_x{tx}_z{tz}_l{lod}.npz"
        if lod == 16 and om.exists():
            z = np.load(om)
            return {k: z[k] for k in ("height", "biome", "water")}
        t = time.monotonic()
        with self.sampler().torch.no_grad():
            planes = np.asarray(self.sampler().builder.build(seed, tx, tz, lod)).astype(np.int16)
        p = dict(zip(TILE_PLANES, planes))
        f.parent.mkdir(parents=True, exist_ok=True)
        np.savez_compressed(f.with_suffix(".tmp.npz"), **p)
        f.with_suffix(".tmp.npz").rename(f)
        print(f"  tile s{seed} l{lod} ({tx},{tz}) {time.monotonic() - t:.1f} s", flush=True)
        return p

    def mosaic(self, seed: int, x0: int, z0: int, step: int, n: int, lod: int) -> dict:
        size = 256 * lod
        xs = x0 + np.arange(n) * step
        zs = z0 + np.arange(n) * step
        txs, tzs = xs // size, zs // size
        out: dict = {}
        for tx in np.unique(txs):
            for tz in np.unique(tzs):
                p = self.tile(seed, lod, int(tx), int(tz))
                for k in p:
                    out.setdefault(k, np.zeros((n, n), np.int16))
                ii = np.nonzero(txs == tx)[0]
                jj = np.nonzero(tzs == tz)[0]
                li = (xs[ii] - tx * size) // lod
                lj = (zs[jj] - tz * size) // lod
                for k in p:
                    out[k][np.ix_(ii, jj)] = p[k][np.ix_(li, lj)]
        return out


def cmd_exp2(args) -> None:
    e = Exp2()
    t0 = time.monotonic()
    for name in args.windows.split(","):
        seeds = DO.seeds(args.seeds)
        if args.only:
            seeds = [seeds[int(i)] for i in args.only.split(",")]
        for seed in seeds:
            f = ROOT / "exp2" / f"{name}_s{seed}.npz"
            if f.exists():
                continue
            x0, z0, step, n = window_origin(name, "exp2", seed)
            lod = WINDOWS[name][3]
            print(f"[{name}] s{seed} origin ({x0},{z0}) step {step} lod {lod}  t={(time.monotonic() - t0) / 60:.1f} min",
                  flush=True)
            m = e.mosaic(seed, x0, z0, step, n, lod)
            np.savez_compressed(f, x0=x0, z0=z0, step=step, **m)
    print(f"exp2 done {(time.monotonic() - t0) / 60:.1f} min", flush=True)


def cmd_layout(args) -> None:
    """EXP-2 layout planes (controls2_at through the 1:4 v2 curve) + continent2 fields, every window."""
    import torch
    from terrain_slm.world import controls2 as C2
    s = DO.Exp2Sampler.__new__(DO.Exp2Sampler)          # layout only: no network load
    from terrain_slm.eval.distill_sample import game_world
    s.torch, s.device = torch, "cuda"
    s.world = game_world("1:4", 2, "belts")
    s.curve = s.world.curve()
    for name in WINDOWS:
        if name == "world":
            continue
        for seed in DO.seeds(args.seeds):
            f = ROOT / "layout" / f"{name}_s{seed}.npz"
            if f.exists():
                continue
            x0, z0, step, n = window_origin(name, "exp2", seed)
            p = s.world_plane(DO.Item(seed, x0, z0, n, step, "world"))
            xs = (x0 + np.arange(n) * step) / 4.0
            zs = (z0 + np.arange(n) * step) / 4.0
            with torch.no_grad():
                ci = torch.tensor(xs, dtype=torch.float32, device="cuda").view(-1, 1).expand(n, n).contiguous()
                cj = torch.tensor(zs, dtype=torch.float32, device="cuda").view(1, -1).expand(n, n).contiguous()
                c2, land2 = C2.continent2(ci, cj, seed)
            f.parent.mkdir(parents=True, exist_ok=True)
            np.savez_compressed(f, x0=x0, z0=z0, step=step, height=p["height"], trend=p["trend"],
                                cont=c2.cpu().numpy(), land2=land2.cpu().numpy())
            print(f"layout {name} s{seed}", flush=True)


# ----------------------------------------------------------------------------- Standard
# BIOMES_V2 knobs as shape.cpp ships them (BIOME_V2 + T2/M2 + CHILL2), distill_biomes.v2_select order
BIOME_K = (0.3203, 0.5510, 1.1693, 0.7153, 0.6666, 0.4184, 0.1765, 0.3782, 113.0, 185.02)
PARAMS_JSON = {2: "/mnt/extrastorage/terrain-slm-data/distill/sd/final_v2.json",
               3: "/mnt/extrastorage/terrain-slm-data/distill/sp13/final.json"}   # shipped P3 (rev. SP13, 2026-12-02);
# the cached `s3` tag is SF's pre-SP13 shape 3 (s3/final_v3.json on the old library), the `sp13` tag the current one


def load_params(path: str, shape: int):
    from terrain_slm.eval import distill_fit as DF
    d = json.loads(Path(path).read_text())
    p = DF.Params(**{k: v for k, v in d.items() if k in DF.Params.__dataclass_fields__})
    from dataclasses import replace
    return replace(p, shape_version=shape)


def std_biomes(p, seed: int, x0: int, z0: int, n: int, step: int, h: np.ndarray, ch=None) -> np.ndarray:
    """Biome names of the Standard selector (shape.cpp selectBiome + the shape-2 lake rule, BIOMES_V2) on an n x n grid:
    the selector inputs (land, mountain, hilly, rough, shaped height) from distill_fit's Python model of the shape (99 %
    column-exact vs native), the sub-sea / lake decision on the NATIVE heights `h`. (sbw_query_column costs 115 ms per
    isolated column - a whole carved tile - so it is not usable for maps.)"""
    from terrain_slm.eval import distill_biomes as DB
    from terrain_slm.eval import distill_fit as DF
    from terrain_slm.eval.cenda_noise import Fbm
    ch = ch if ch is not None else DF.Channels(p)
    pl: dict = {}
    orig = DF.warped_lattice_field
    if step > DO.SPARSE_WARP_STEP:
        DF.warped_lattice_field = DO._sparse_warp
    try:
        elev, _ = DF.distilled_elevation(p, ch, seed, x0, z0, n, step, planes=pl)
    finally:
        DF.warped_lattice_field = orig
    blocks = DF.CURVES[2].to_block_height_exact(np.maximum(elev, -11000.0))
    shaped = np.clip(np.floor(blocks), DF.Y_LO, DF.Y_HI)
    a = {"h": h.astype(np.float64), "shaped": shaped,
         **{k: np.broadcast_to(pl[k], h.shape).astype(np.float64) for k in ("land", "mountain", "hilly", "rough")},
         "t": Fbm(6, 0.40, 1 / 2000.0, 2.0).grid(seed + 1, x0, z0, n, n, step, -100000, -100000).astype(np.float64),
         "m": Fbm(6, 0.45, 1 / 1500.0, 2.1).grid(seed, x0, z0, n, n, step, 150000, 150000).astype(np.float64)}
    codes = DB.v2_select(a, BIOME_K)
    return np.array(DB.BIOME_NAMES, dtype="U16")[codes]


def _std_job(a):
    tag, shape, params, name, seed = a
    from terrain_slm.eval.standard_native import StandardNative
    f = ROOT / tag / f"{name}_s{seed}.npz"
    if f.exists():
        return f.name
    p = load_params(params or PARAMS_JSON[shape], shape)
    if name == "world":
        x0, step, n, _ = WINDOWS["world"]
        z0 = x0
    else:
        x0, z0, step, n = window_origin(name, tag, seed)
    g = StandardNative(seed, shape, params=p if params else None, raw=True)
    h, w = g.sample(x0, z0, n, step)
    out = {"x0": x0, "z0": z0, "step": step, "height": h.astype(np.int16),
           "water": np.where(w == -(1 << 31), -1, w).astype(np.int16)}
    if name != "world":
        k = max(1, n // BIOME_N)
        nb = n // k
        out["biome"] = std_biomes(p, seed, x0, z0, nb, step * k, h[::k, ::k][:nb, :nb])
        out["biome_k"] = k
    g.close()
    f.parent.mkdir(parents=True, exist_ok=True)
    np.savez_compressed(f.with_suffix(".tmp.npz"), **out)
    f.with_suffix(".tmp.npz").rename(f)
    return f.name


def cmd_standard(args) -> None:
    tag = args.tag or f"s{args.shape}"
    seeds = DO.seeds(args.seeds)
    t0 = time.monotonic()
    with ProcessPoolExecutor(args.workers) as ex:      # world planes first: interior windows read them
        for r in ex.map(_std_job, [(tag, args.shape, args.params, "world", s) for s in seeds]):
            print(tag, r, flush=True)
        jobs = [(tag, args.shape, args.params, w, s) for w in WINDOWS if w != "world" for s in seeds]
        for r in ex.map(_std_job, jobs):
            print(tag, r, f"{time.monotonic() - t0:.0f} s", flush=True)


# ----------------------------------------------------------------------------- report
SOURCES = {"exp2": "EXP-2 network", "layout": "EXP-2 layout", "s2": "Standard shape 2", "s3": "Standard shape 3",
           "a1": "PROTO a1 (Py model)"}


def load_window(src: str, name: str, seed: int) -> dict | None:
    """{height, step, x0, z0, biome (names, full res or None), label} of a window, or None."""
    if name == "world":
        x0, step, n, _ = WINDOWS["world"]
        if src in ("exp2", "layout"):
            return {"height": world_plane("exp2", seed), "step": step, "x0": x0, "z0": x0, "biome": None,
                    "label": "EXP-2 layout"}
        f = ROOT / src / f"world_s{seed}.npz"
        if not f.exists():
            return None
        return {"height": np.load(f)["height"].astype(np.int32), "step": step, "x0": x0, "z0": x0, "biome": None,
                "label": SOURCES.get(src, src)}
    f = ROOT / src / f"{name}_s{seed}.npz"
    if not f.exists():
        return None
    z = np.load(f, allow_pickle=False)
    d = {"height": z["height"].astype(np.int32), "step": int(z["step"]), "x0": int(z["x0"]), "z0": int(z["z0"]),
         "label": SOURCES.get(src, src), "biome": None,
         "water": z["water"].astype(np.int32) if "water" in z else None,
         "flow": z["flow"].astype(np.int32) if "flow" in z else None}
    if src == "exp2":
        d["biome"] = exp2_biome_names(z["biome"])
    elif "biome" in z:
        k = int(z["biome_k"])
        d["biome"] = np.repeat(np.repeat(z["biome"].astype(object), k, 0), k, 1)[:d["height"].shape[0], :d["height"].shape[1]]
    return d


def metrics_for(src: str, name: str, seed: int) -> dict | None:
    d = load_window(src, name, seed)
    if d is None:
        return None
    wsrc = "exp2" if src in ("exp2", "layout") else src
    wh = world_plane(wsrc, seed)
    wx0, wstep, _, _ = WINDOWS["world"]
    wo = DSC.world_ocean(wh, wstep)
    if name == "world":
        ocean = wo
    else:
        ocean = DSC.ocean_for_window(d["height"], d["step"], wo, wx0, wx0, wstep, d["x0"], d["z0"])
    m = DSC.window_metrics(d["height"], d["step"], ocean, d["biome"])
    if d.get("water") is not None and src != "layout":
        m.update(DSC.river_metrics(d["height"], d["water"], d["flow"], d["step"], d["biome"]))
    m["origin"] = [d["x0"], d["z0"]]
    return m


def _metrics_job(a):
    return a, metrics_for(*a)


def cmd_report(args) -> None:
    srcs = args.tags.split(",")
    seeds = DO.seeds(args.seeds)
    jobs = [(s, w, sd) for w in WINDOWS for s in srcs for sd in seeds]
    res: dict = {}
    with ProcessPoolExecutor(args.workers) as ex:
        for (s, w, sd), m in ex.map(_metrics_job, jobs):
            if m is not None:
                res.setdefault(w, {}).setdefault(s, {})[str(sd)] = m
    summary = {}
    for w, by in res.items():
        summary[w] = {}
        for s, per in by.items():
            mm = DSC.mean_metrics(list(per.values()))
            summary[w][s] = {"mean": mm, "seeds": per}
        tgt = "exp2" if "exp2" in by else ("layout" if "layout" in by else None)
        if tgt:
            for s in by:
                if s != tgt:
                    summary[w][s]["distance_to_" + tgt] = DSC.distance(summary[w][tgt]["mean"], summary[w][s]["mean"])
    if args.json:
        Path(args.json).write_text(json.dumps(summary, indent=1, default=float))
    print_tables(summary)
    if args.maps:
        from terrain_slm.eval import compare_scales_maps as M
        M.render_all(Path(args.maps), srcs, seeds)


def print_tables(summary: dict) -> None:
    keys = ("land", "water_per_1e6", "enclosed_share", "inland_share", "inland_of_continent", "largest_land",
            "coast_per_1e6", "ocean_biome_of_inland", "beach_by_inland")
    for w, by in summary.items():
        print(f"\n## {w}")
        print("| metric | " + " | ".join(by) + " |")
        print("|---|" + "---|" * len(by))
        for k in keys:
            row = []
            for s in by:
                v = by[s]["mean"].get(k)
                row.append("-" if v is None or (isinstance(v, float) and not math.isfinite(v)) else f"{v:.3g}")
            print(f"| {k} | " + " | ".join(row) + " |")
        for k in ("dist_land", "dist_sea", "land_h", "sea_d", "water_size", "enclosed_size", "land_size"):
            print(f"| {k} | " + " | ".join("/".join(f"{x:.3g}" for x in by[s]["mean"][k]) for s in by) + " |")
        for s in by:
            for dk in [k for k in by[s] if k.startswith("distance_to_")]:
                print(f"| {s} {dk} total | {by[s][dk]['total']:.2f} | " + ", ".join(
                    f"{g} {v:.2f}" for g, v in by[s][dk].items() if g != "total") + " |")


def main(argv=None) -> None:
    ap = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    sub = ap.add_subparsers(dest="cmd", required=True)
    a = sub.add_parser("exp2")
    a.add_argument("--seeds", type=int, default=4)
    a.add_argument("--windows", default="block,local,spawn,interior")
    a.add_argument("--only", default=None, help="comma-separated seed indices (split seeds across GPUs)")
    a.set_defaults(fn=cmd_exp2)
    a = sub.add_parser("layout")
    a.add_argument("--seeds", type=int, default=4)
    a.set_defaults(fn=cmd_layout)
    a = sub.add_parser("standard")
    a.add_argument("--shape", type=int, default=3)
    a.add_argument("--seeds", type=int, default=4)
    a.add_argument("--params", default=None)
    a.add_argument("--tag", default=None)
    a.add_argument("--workers", type=int, default=16)
    a.set_defaults(fn=cmd_standard)
    a = sub.add_parser("report")
    a.add_argument("--seeds", type=int, default=4)
    a.add_argument("--tags", default="exp2,layout,s2,s3")
    a.add_argument("--json", default=None)
    a.add_argument("--maps", default=None)
    a.add_argument("--workers", type=int, default=12)
    a.set_defaults(fn=cmd_report)
    args = ap.parse_args(argv)
    args.fn(args)


if __name__ == "__main__":
    main()
