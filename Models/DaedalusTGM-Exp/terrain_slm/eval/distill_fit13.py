"""Standard shape 3 rev. SP13 fit: EXP-2's value-noise continents + ranges, one joint refit (agent SP13, 2026-12-02).

Every height comes from the REAL native generator (`standard_native`, candidate knobs via sbw_dev_standard_params).
The shape is STATIONARY (user directive 2026-12-02: no spawn protection), so EXP-2's spawn-area statistics (its home
continent + 18k basin keep) are not land / coast targets. Objective:

  J = WIDE_land + 0.25 * OCEAN_far + 0.25 * SCALES_far + 0.5 * RANGES

  WIDE_land   distill_stats distance on the 432-tile exp2-r3 spawn sample WITHOUT its land / hypsometry / coast / sea
              groups (relief, texture, slopes, summits, chains, census, pits, lowland mix: terms conditioned on land)
  OCEAN_far   distill_ocean distance (4 ocean seeds), its land-by-ring group restricted to rings >= 50k blocks
  SCALES_far  distill_scales distance per far window class (compare_far: fcont / fspawn / flocal / fblock at r = 100k,
              + compare_scales' interior window), subsampled for speed (see FIT_SUB), summed over classes
  RANGES      compare_far.range_distance on fcont + fspawn + interior (massif width, count, largest, coast distance,
              high share) - weight 0.5: SC1's phase 3 metrics, otherwise drowned by the many land / coast terms

    python -m terrain_slm.eval.distill_fit13 --init start.json --out <dir> --eval-only [--tag t]
    python -m terrain_slm.eval.distill_fit13 --init start.json --out <dir> --keys a,b --hours 1.5

`STONEBREAK_WORLDGEN_PATH` = a library with shape 3 rev. SP13 (92 dev params).
"""
from __future__ import annotations

import argparse
import json
import math
import multiprocessing as mp
import threading
import time
from dataclasses import asdict, replace
from pathlib import Path

import numpy as np

from terrain_slm.eval import compare_far as CF
from terrain_slm.eval import compare_scales as CS
from terrain_slm.eval import distill_fit as DF
from terrain_slm.eval import distill_fit3 as F3
from terrain_slm.eval import distill_ocean as DO
from terrain_slm.eval import distill_scales as DSC
from terrain_slm.eval import distill_stats as DS

DATA = Path("/mnt/extrastorage/terrain-slm-data/distill")
TARGET_CACHE = DATA / "sp13/far_target.json"
# far window class -> subsample factor used in the fit (EXP-2 targets subsampled the same way)
FIT_SUB = {"fcont": 2, "fspawn": 2, "flocal": 2, "fblock": 1, "interior": 2}
RANGE_CLASSES = ("fcont", "fspawn", "interior")
WIDE_DROP = ("land", "hypsometry", "coast", "sea")
FAR_RINGS = ("50-80k", "80-120k", "120-160k")
W_OCEAN, W_SCALES, W_RANGES = 0.25, 0.25, 0.5
PHASE1 = ("cont_offset", "coast_width", "land_knot0", "land_knot1", "land_knot2", "land_knot3", "land_knot4",
          "basin_bias", "basin_soft", "basin_push", "abyss2_start", "abyss2_width", "trench_level", "coast_bias",
          "coast_band_m", "isle_m")
PHASE3 = ("spine_width", "spine_m", "spur_m", "foot_m", "along_bias")


# ----------------------------------------------------------------------------- windows
def far_windows(seeds, sub: dict = FIT_SUB):
    """[(class, seed, k, x0, z0, step, n)] of the fit's far windows (interior: per generator, filled later)."""
    out = []
    for name, (step, n, _, ks) in CF.FAR_WINDOWS.items():
        f = sub[name]
        for s in seeds:
            for k in ks:
                x0, z0, _, _ = CF.window_origin(name, s, k)
                out.append((name, s, k, x0, z0, step * f, n // f))
    return out


def interior_window(world_h, sub: int):
    x0, step, n, _ = CS.WINDOWS["interior"]
    cx, cz = CS.interior_centre(world_h)
    half = step * n // 2
    return cx - half, cz - half, step * sub, n // sub


def far_target(seeds) -> dict:
    """EXP-2 means per far class (fit subsampling), cached."""
    if TARGET_CACHE.exists():
        return json.loads(TARGET_CACHE.read_text())
    per: dict = {}
    for name, s, k, x0, z0, step, n in far_windows(seeds):
        z = np.load(CF.path("exp2", name, s, k))
        f = FIT_SUB[name]
        h = z["height"].astype(np.int32)[::f, ::f]
        per.setdefault(name, []).append(CF.window_metrics(h, step, x0, z0, CS.world_plane("exp2", s)))
    for s in seeds:
        z = np.load(CS.ROOT / "exp2" / f"interior_s{s}.npz")
        f = FIT_SUB["interior"]
        h = z["height"].astype(np.int32)[::f, ::f]
        per.setdefault("interior", []).append(
            CF.window_metrics(h, int(z["step"]) * f, int(z["x0"]), int(z["z0"]), CS.world_plane("exp2", s)))
    out = {name: DSC.mean_metrics(v) for name, v in per.items()}
    TARGET_CACHE.parent.mkdir(parents=True, exist_ok=True)
    TARGET_CACHE.write_text(json.dumps(out, default=float))
    return out


# ----------------------------------------------------------------------------- worker side
class Compiled:
    """Marker params: the library's COMPILED shape-3 constants (the 'before' reference: run with the old library)."""
    shape_version = 3.0
    compiled = True


def _gen13(p, seed: int):
    if getattr(p, "compiled", False):
        key = (seed, "compiled")
        g = F3._GENS.get(key)
        if g is None:
            while len(F3._GENS) >= 6:
                F3._GENS.pop(next(iter(F3._GENS))).close()
            g = F3._GENS[key] = F3.SN.StandardNative(seed, 3, 60.0, None, raw=True)
        return g
    return _gen_orig(p, seed)


_gen_orig = F3._gen
F3._gen = _gen13          # F3._heights (workers fork after import) resolves _gen through the module


def _far_job(args):
    _, p, name, seed, x0, z0, step, n, (wo, wx0, wz0) = args
    h = F3._heights(p, seed, x0, z0, n, step).astype(np.int32)
    ocean = DSC.ocean_for_window(h, step, wo, wx0, wz0, CS.WINDOWS["world"][1], x0, z0)
    return name, DSC.window_metrics(h, step, ocean, None)


def world_ocean_crop(wo: np.ndarray, x0: int, z0: int, step: int, n: int):
    """(crop of the world-ocean mask covering a window, its x0, z0) - small pickles for the far jobs."""
    wx0, wstep = CS.WINDOWS["world"][0], CS.WINDOWS["world"][1]
    i0 = max(0, int((x0 - wx0) // wstep) - 2)
    j0 = max(0, int((z0 - wx0) // wstep) - 2)
    i1 = min(wo.shape[0], int((x0 + step * n - wx0) // wstep) + 3)
    j1 = min(wo.shape[1], int((z0 + step * n - wx0) // wstep) + 3)
    return wo[i0:i1, j0:j1].copy(), wx0 + i0 * wstep, wx0 + j0 * wstep


def _wide_job(args):
    """distill_stats tile at the seed's land ANCHOR + the EXP-2 tile's offset from spawn (stationary shape 3: its origin
    may be sea; EXP-2's spawn tiles sit on its home continent - compare land with land)."""
    if F3._CURVE is None:
        F3._CURVE = DS.game_curve("1:4", 2)
    _, p, (s, x, z, lod), (ax, az) = args
    h = F3._heights(p, s, ax + x * 256 * lod, az + z * 256 * lod, 256, lod)
    coarse, fine = {}, {}
    nc, nf = DS.accumulate((h, None, lod, None, None), coarse, fine, F3._CURVE)
    return coarse, fine, nc, nf


def _job(args):
    if args[0] == "far":
        return _far_job(args)
    if args[0] == "wide13":
        return _wide_job(args)
    return F3._job(args)


ANCHOR_FILE = DATA / "sp13/wide_anchors.json"
ANCHOR_R, ANCHOR_GRID, ANCHOR_HALF, ANCHOR_STEP = 65536, 4096, 12288, 512


def _anchor_job(args):
    p, seed = args
    n = 2 * (ANCHOR_R + ANCHOR_HALF) // ANCHOR_STEP
    x0 = -(ANCHOR_R + ANCHOR_HALF)
    land = (F3._heights(p, seed, x0, x0, n, ANCHOR_STEP) >= DS.SEA).astype(np.float64)
    k = 2 * ANCHOR_HALF // ANCHOR_STEP
    c = np.cumsum(np.cumsum(np.pad(land, ((1, 0), (1, 0))), 0), 1)
    best, at = -1.0, (0, 0)
    for cx in range(-ANCHOR_R, ANCHOR_R + 1, ANCHOR_GRID):
        for cz in range(-ANCHOR_R, ANCHOR_R + 1, ANCHOR_GRID):
            i, j = (cx - ANCHOR_HALF - x0) // ANCHOR_STEP, (cz - ANCHOR_HALF - x0) // ANCHOR_STEP
            f = (c[i + k, j + k] - c[i, j + k] - c[i + k, j] + c[i, j]) / (k * k)
            if f > best + 1e-9 or (abs(f - best) <= 1e-9 and cx * cx + cz * cz < at[0] ** 2 + at[1] ** 2):
                best, at = f, (cx, cz)
    return seed, at, best


def wide_anchors(pool, p, seeds) -> dict:
    """Per seed: the centre (4096 grid, |x|, |z| <= 64k) of the +-12k box with the most land under `p`, cached in
    ANCHOR_FILE (fixed for the whole fit, so the objective stays smooth)."""
    if ANCHOR_FILE.exists():
        return {int(k): tuple(v) for k, v in json.loads(ANCHOR_FILE.read_text()).items()}
    out = {}
    for seed, at, f in pool.map(_anchor_job, [(p, s) for s in seeds]):
        out[seed] = at
        print(f"  anchor s{seed}: {at} land {f:.2f}", flush=True)
    ANCHOR_FILE.write_text(json.dumps({str(k): v for k, v in out.items()}))
    return out


# ----------------------------------------------------------------------------- evaluation
class Evaluator(F3.Evaluator):
    def __init__(self, workers: int, ocean_seeds, wide_spec, far_seeds, anchor_params=None):
        super().__init__(workers, ocean_seeds, wide_spec)
        self.far_seeds = list(far_seeds)
        self.anchors = wide_anchors(self.pool, anchor_params, sorted({t[0] for t in self.wide_spec})) \
            if anchor_params is not None else {}

    def run13(self, p, ocean: bool = True, wide: bool = True, far: bool = True):
        """-> (wide summary, ocean summary, far metrics {class: mean}, seconds)"""
        t0 = time.monotonic()
        pool = self.pool
        seeds_w = sorted(set(self.ocean_seeds) | set(self.far_seeds)) if (ocean or far) else []
        world_items = {s: DO.world_item(s) for s in seeds_w}
        blocks = {}
        for s, it in world_items.items():
            for bx in range(0, it.n, F3.BLOCK):
                for bz in range(0, it.n, F3.BLOCK):
                    blocks[(s, bx, bz)] = pool.apply_async(
                        _job, (("block", p, s, it.x0 + bx * it.step, it.z0 + bz * it.step, F3.BLOCK, it.step),))
        tiles = [pool.apply_async(_job, (("plane", p, it),)) for it in (self.tiles if ocean else [])]
        wides = [pool.apply_async(_job, (("wide13", p, t, self.anchors.get(t[0], (0, 0))),))
                 for t in (self.wide_spec if wide else [])]
        world_h = {}
        for s, it in world_items.items():
            h = np.empty((it.n, it.n), np.int16)
            for bx in range(0, it.n, F3.BLOCK):
                for bz in range(0, it.n, F3.BLOCK):
                    h[bx:bx + F3.BLOCK, bz:bz + F3.BLOCK] = blocks[(s, bx, bz)].get()
            world_h[s] = h.astype(np.int32)
        fars = []
        if far:
            wos = {s: DSC.world_ocean(world_h[s], CS.WINDOWS["world"][1]) for s in self.far_seeds}
            for name, s, k, x0, z0, step, n in far_windows(self.far_seeds):
                fars.append(pool.apply_async(_job, (("far", p, name, s, x0, z0, step, n,
                                                     world_ocean_crop(wos[s], x0, z0, step, n)),)))
            for s in self.far_seeds:
                x0, z0, step, n = interior_window(world_h[s], FIT_SUB["interior"])
                fars.append(pool.apply_async(_job, (("far", p, "interior", s, x0, z0, step, n,
                                                     world_ocean_crop(wos[s], x0, z0, step, n)),)))
        worlds = [pool.apply_async(_job, (("world", world_items[s], world_h[s].astype(np.int16)),))
                  for s in self.ocean_seeds] if ocean else []
        r_ocean = None
        if ocean:
            acc: dict = {}
            for w in worlds:
                DO.merge(acc, w.get())
            c4 = [pool.apply_async(_job, (("plane", p, it),)) for it in DO.coast_spec(acc)]
            for t in tiles:
                DO.merge(acc, t.get())
            for c in c4:
                DO.merge(acc, c.get())
            c1 = [pool.apply_async(_job, (("plane", p, it),)) for it in DO.fine_spec(acc)]
            for c in c1:
                DO.merge(acc, c.get())
            r_ocean = DO.summarize(acc)
        r_wide = None
        if wide:
            coarse, fine = {}, {}
            nc = nf = 0
            for w in wides:
                c, f, a, b = w.get()
                DS.merge(coarse, c)
                DS.merge(fine, f)
                nc += a
                nf += b
            r_wide = DS.summarize(coarse, fine, nc, nf, "standard-native")
        r_far = None
        if far:
            per: dict = {}
            for f in fars:
                name, m = f.get()
                per.setdefault(name, []).append(m)
            r_far = {name: DSC.mean_metrics(v) for name, v in per.items()}
        return r_wide, r_ocean, r_far, time.monotonic() - t0


def ocean_far_distance(to: dict, ro: dict) -> dict:
    g = DO.distance(to, ro)
    g.pop("land_ring", None)
    g.pop("total", None)
    ks = [k for k in FAR_RINGS if to["land_by_ring"].get(k) is not None and ro["land_by_ring"].get(k) is not None]
    g["land_ring_far"] = float(np.mean([abs(to["land_by_ring"][k] - ro["land_by_ring"][k]) for k in ks])) / 0.1
    g["total"] = float(sum(g.values()))
    return g


def score(tw, to, tf, rw, ro, rf) -> dict:
    gw = DS.distance(tw, rw) if rw is not None else {"total": 0.0}
    for k in WIDE_DROP:
        gw.pop(k, None)
    gw["total"] = float(sum(v for k, v in gw.items() if k != "total"))
    go = ocean_far_distance(to, ro) if ro is not None else {"total": 0.0}
    gs, gr = {}, {}
    if rf is not None:
        for name in tf:
            if name in rf:
                gs[name] = DSC.distance(tf[name], rf[name])["total"]
                if name in RANGE_CLASSES:
                    gr[name] = CF.range_distance(tf[name], rf[name])["total"]
    gs["total"] = float(sum(gs.values()))
    gr["total"] = float(sum(gr.values()))
    J = gw["total"] + W_OCEAN * go["total"] + W_SCALES * gs["total"] + W_RANGES * gr["total"]
    return {"J": J, "wide": gw, "ocean": go, "scales": gs, "ranges": gr}


def _fmt(sc):
    return (f"J {sc['J']:.3f} = wide {sc['wide']['total']:.3f} + {W_OCEAN} x ocean {sc['ocean']['total']:.3f} + "
            f"{W_SCALES} x scales {sc['scales']['total']:.3f} + {W_RANGES} x ranges {sc['ranges']['total']:.3f}")


# ----------------------------------------------------------------------------- main
def main(argv=None) -> None:
    ap = argparse.ArgumentParser()
    ap.add_argument("--init", required=True)
    ap.add_argument("--out", required=True)
    ap.add_argument("--keys", help="comma list (default: PHASE1 + PHASE3)")
    ap.add_argument("--iters", type=int, default=400)
    ap.add_argument("--workers", type=int, default=12)
    ap.add_argument("--ocean-seeds", type=int, default=4)
    ap.add_argument("--far-seeds", type=int, default=4)
    ap.add_argument("--wide-coarse", type=int, default=None)
    ap.add_argument("--wide-fine", type=int, default=None)
    ap.add_argument("--eval-only", action="store_true")
    ap.add_argument("--full", action="store_true", help="eval-only: 8 ocean seeds (far: the 4 sampled seeds)")
    ap.add_argument("--tag", default="eval")
    ap.add_argument("--set", default="")
    ap.add_argument("--step", type=float, default=0.12)
    ap.add_argument("--min-step", type=float, default=0.02)
    ap.add_argument("--hours", type=float, default=1.5)
    ap.add_argument("--anchor-params", default=None, help="params the WIDE land anchors are found with (cached)")
    ap.add_argument("--compiled", action="store_true", help="eval-only: the library's compiled shape 3 (before)")
    args = ap.parse_args(argv)
    out = Path(args.out)
    out.mkdir(parents=True, exist_ok=True)
    tw = F3.wide_target(DATA / "s3/wide_target.json")
    to = F3.ocean_target()
    far_seeds = DO.seeds(4)[:args.far_seeds]
    tf = far_target(DO.seeds(4))
    base = DF.Params(**json.loads(Path(args.init).read_text()))
    base = replace(base, shape_version=3.0)
    if args.compiled:
        args.eval_only = True
    if args.set:
        base = replace(base, **{k: float(v) for k, v in (kv.split("=") for kv in args.set.split(","))})
    if args.full:
        args.ocean_seeds = 8
    anchor_p = DF.Params(**json.loads(Path(args.anchor_params).read_text())) if args.anchor_params else base
    ev = Evaluator(args.workers, DO.seeds(8)[:args.ocean_seeds], F3.wide_spec(args.wide_coarse, args.wide_fine),
                   far_seeds, replace(anchor_p, shape_version=3.0))
    rw, ro, rf, dt = ev.run13(Compiled() if args.compiled else base)
    sc = score(tw, to, tf, rw, ro, rf)
    print(f"[{args.tag}] {_fmt(sc)} ({dt:.1f} s)", flush=True)
    for k in ("wide", "ocean", "scales", "ranges"):
        print(f"  {k}:", json.dumps({g: round(v, 3) for g, v in sc[k].items()}), flush=True)
    (out / f"{args.tag}.json").write_text(json.dumps({"score": sc, "wide": rw, "ocean": ro, "far": rf,
                                                      "params": asdict(base), "seconds": dt}, indent=1, default=float))
    if args.eval_only:
        ev.close()
        return

    keys = args.keys.split(",") if args.keys else list(PHASE1 + PHASE3)
    best = {"J": sc["J"], "p": base}
    log = (out / "fit.jsonl").open("a")
    n_eval = [0]
    lock = threading.Lock()
    t_end = time.monotonic() + args.hours * 3600

    def objective(v):
        p = DF.from_vec(v, base, keys)
        try:
            rw, ro, rf, dt = ev.run13(p)
            s = score(tw, to, tf, rw, ro, rf)
        except Exception as e:  # noqa: BLE001 - a degenerate world is just a bad candidate
            print("eval failed:", repr(e), flush=True)
            return 1e3
        with lock:
            n_eval[0] += 1
            rec = {"n": n_eval[0], "J": s["J"], "t": round(dt, 1), "x": {k: getattr(p, k) for k in keys},
                   **{g: s[g]["total"] for g in ("wide", "ocean", "scales", "ranges")},
                   "g": {f"{a}.{k}": round(x, 4) for a in ("wide", "ocean", "scales", "ranges")
                         for k, x in s[a].items()}}
            log.write(json.dumps(rec) + "\n")
            log.flush()
            if s["J"] < best["J"]:
                best.update(J=s["J"], p=p)
                (out / "best.json").write_text(json.dumps(asdict(p), indent=1))
                print(f"#{n_eval[0]} best {_fmt(s)} ({dt:.0f} s) "
                      + json.dumps({k: round(getattr(p, k), 4) for k in keys}), flush=True)
            return s["J"]

    F3.compass(objective, DF.to_vec(base, keys), sc["J"], keys, args.iters, args.step, args.min_step, t_end,
               window=10 ** 9)
    (out / "best.json").write_text(json.dumps(asdict(best["p"]), indent=1))
    print(f"done: best J {best['J']:.3f} after {n_eval[0]} evals", flush=True)
    ev.close()


if __name__ == "__main__":
    main()
