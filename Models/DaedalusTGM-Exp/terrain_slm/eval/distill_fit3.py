"""Standard shape 3 fit on the REAL native generator (agent SF, 2026-12-01).

Objective = distill_stats WIDE (spawn area, the 432-tile exp2-r3 sample or a subset) + w * distill_ocean total (world
planes, lod-16 ring tiles, coast4 / coast1 planes; a seed subset of OM's 8 seeds). Every height comes from
libstonebreak_worldgen through `standard_native` with the candidate knobs set by `sbw_dev_standard_params`
(bit-exact to the shipped generator, any stride), so the score is the game's own terrain - no Python model.

    python -m terrain_slm.eval.distill_fit3 --init <params.json> --out <dir> --eval-only [--full]
    python -m terrain_slm.eval.distill_fit3 --init <params.json> --out <dir> --keys a,b,c --iters 200 --w 0.25

`STONEBREAK_WORLDGEN_PATH` picks the library (a private build with shape 3 + sbw_dev_standard_params).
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
from scipy import optimize

from terrain_slm.eval import distill_fit as DF
from terrain_slm.eval import distill_ocean as DO
from terrain_slm.eval import distill_stats as DS
from terrain_slm.eval import standard_native as SN

DATA = Path("/mnt/extrastorage/terrain-slm-data/distill")
WIDE_TARGET_DIR = DATA / "exp2-r3"
OCEAN_TARGET = DATA / "ocean/measure_2026-12-01.json"
BLOCK = 200                       # world-plane sub-block side (samples) computed per job

# ----------------------------------------------------------------------------- worker side
_GENS: dict = {}
_CURVE = None


def _gen(p, seed: int):
    shape = int(p.shape_version)
    key = (seed, shape, tuple(SN.native_values(p)) if shape >= 3 else None)
    g = _GENS.get(key)
    if g is None:
        while len(_GENS) >= 6:
            _GENS.pop(next(iter(_GENS))).close()
        g = _GENS[key] = SN.StandardNative(seed, shape, 60.0, p if shape >= 3 else None, raw=True)
    return g


def _heights(p, seed, x0, z0, n, step):
    return _gen(p, seed).sample(x0, z0, n, step)[0]


def _job(args):
    kind = args[0]
    if kind == "block":                      # world-plane block -> heights
        _, p, seed, x0, z0, n, step = args
        return _heights(p, seed, x0, z0, n, step).astype(np.int16)
    if kind == "wide":                       # distill_stats tile -> (coarse, fine, nc, nf)
        global _CURVE
        if _CURVE is None:
            _CURVE = DS.game_curve("1:4", 2)
        _, p, (s, x, z, lod) = args
        h = _heights(p, s, x * 256 * lod, z * 256 * lod, 256, lod)
        coarse, fine = {}, {}
        nc, nf = DS.accumulate((h, None, lod, None, None), coarse, fine, _CURVE)
        return coarse, fine, nc, nf
    if kind == "plane":                      # distill_ocean plane (tile / coast4 / coast1)
        _, p, item = args
        acc: dict = {}
        DO.accumulate(_heights(p, item.seed, item.x0, item.z0, item.n, item.step), item, acc)
        return acc
    if kind == "world":                      # distill_ocean world plane from stitched heights
        _, item, h = args
        acc = {}
        DO.accumulate(h, item, acc)
        return acc
    raise ValueError(kind)


# ----------------------------------------------------------------------------- evaluation
class Evaluator:
    def __init__(self, workers: int, ocean_seeds, wide_spec, tiles_per_ring: int = DO.TILES_PER_RING):
        self.pool = mp.get_context("fork").Pool(workers)
        self.ocean_seeds = list(ocean_seeds)
        self.wide_spec = list(wide_spec)
        self.tiles = []
        for s in self.ocean_seeds:
            self.tiles += DO.ring_items(s, tiles_per_ring)

    def close(self):
        self.pool.close()
        self.pool.join()

    def run(self, p, ocean: bool = True, wide: bool = True):
        """-> (wide summary or None, ocean summary or None, seconds)"""
        t0 = time.monotonic()
        pool = self.pool
        world_items = {s: DO.world_item(s) for s in self.ocean_seeds} if ocean else {}
        blocks = {}
        for s, it in world_items.items():
            for bx in range(0, it.n, BLOCK):
                for bz in range(0, it.n, BLOCK):
                    blocks[(s, bx, bz)] = pool.apply_async(
                        _job, (("block", p, s, it.x0 + bx * it.step, it.z0 + bz * it.step, BLOCK, it.step),))
        tiles = [pool.apply_async(_job, (("plane", p, it),)) for it in (self.tiles if ocean else [])]
        wides = [pool.apply_async(_job, (("wide", p, t),)) for t in (self.wide_spec if wide else [])]
        acc: dict = {}
        worlds = []
        for s, it in world_items.items():
            h = np.empty((it.n, it.n), np.int16)
            for bx in range(0, it.n, BLOCK):
                for bz in range(0, it.n, BLOCK):
                    h[bx:bx + BLOCK, bz:bz + BLOCK] = blocks[(s, bx, bz)].get()
            worlds.append(pool.apply_async(_job, (("world", it, h),)))
        r_ocean = None
        if ocean:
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
        return r_wide, r_ocean, time.monotonic() - t0


def wide_target(cache: Path) -> dict:
    if cache.exists():
        return json.loads(cache.read_text())
    t = DS.measure(WIDE_TARGET_DIR)
    cache.write_text(json.dumps(t))
    return json.loads(cache.read_text())


def ocean_target() -> dict:
    return json.loads(OCEAN_TARGET.read_text())[0]


def wide_spec(coarse: int | None, fine: int | None, seed: int = 7):
    """All 432 tiles (None) or distill_fit's shuffled subset."""
    if coarse is None:
        metas = []
        for f in sorted(WIDE_TARGET_DIR.glob("*.npz")):
            s, x, z, lod = (int(v) for v in np.load(f)["meta"])
            metas.append((s, x, z, lod))
        return metas
    return DF.spec_from_target(WIDE_TARGET_DIR, coarse, fine, seed)


def score(tw, to, rw, ro, w: float) -> dict:
    gw = DS.distance(tw, rw) if rw is not None else {"total": 0.0}
    go = DO.distance(to, ro) if ro is not None else {"total": 0.0}
    return {"J": gw["total"] + w * go["total"], "wide": gw, "ocean": go}


def land_rings(r: dict) -> dict:
    return {k: round(v, 3) for k, v in r["land_by_ring"].items()}


# ----------------------------------------------------------------------------- main
def main(argv=None) -> None:
    ap = argparse.ArgumentParser()
    ap.add_argument("--init", required=True)
    ap.add_argument("--out", required=True)
    ap.add_argument("--keys", help="comma list of knobs (default: all of BOUNDS_V3)")
    ap.add_argument("--iters", type=int, default=200)
    ap.add_argument("--w", type=float, default=0.25, help="ocean weight")
    ap.add_argument("--workers", type=int, default=14)
    ap.add_argument("--ocean-seeds", type=int, default=4, help="first N of distill_ocean.seeds(8)")
    ap.add_argument("--tiles-per-ring", type=int, default=DO.TILES_PER_RING)
    ap.add_argument("--wide-coarse", type=int, default=None, help="distill_fit subset; default all 432 tiles")
    ap.add_argument("--wide-fine", type=int, default=None)
    ap.add_argument("--eval-only", action="store_true")
    ap.add_argument("--full", action="store_true", help="eval-only on the FULL sample (8 seeds, 432 tiles)")
    ap.add_argument("--shape", type=int, default=3, help="2 = the compiled shape 2 (eval-only reference)")
    ap.add_argument("--tag", default="eval")
    ap.add_argument("--set", default="", help="k=v,... overrides on --init (diagnostics)")
    ap.add_argument("--wide-only", action="store_true", help="eval-only: the spawn-area WIDE term alone")
    ap.add_argument("--method", choices=("compass", "powell"), default="compass")
    ap.add_argument("--step", type=float, default=0.15, help="compass: initial step (unit knob space)")
    ap.add_argument("--min-step", type=float, default=0.02)
    ap.add_argument("--hours", type=float, default=3.0, help="time budget")
    args = ap.parse_args(argv)
    out = Path(args.out)
    out.mkdir(parents=True, exist_ok=True)

    tw = wide_target(DATA / "s3/wide_target.json")
    to = ocean_target()
    base = DF.Params(**json.loads(Path(args.init).read_text()))
    base = replace(base, shape_version=float(args.shape))
    if args.set:
        base = replace(base, **{k: float(v) for k, v in (kv.split("=") for kv in args.set.split(","))})
    if args.full:
        args.ocean_seeds, args.tiles_per_ring, args.wide_coarse = 8, DO.TILES_PER_RING, None
    ev = Evaluator(args.workers, DO.seeds(8)[:args.ocean_seeds],
                   wide_spec(args.wide_coarse, args.wide_fine), args.tiles_per_ring)
    rw, ro, dt = ev.run(base if args.shape >= 3 else _Shape2(), ocean=not args.wide_only)
    sc = score(tw, to, rw, ro, args.w)
    print(f"[{args.tag}] J {sc['J']:.3f} = wide {sc['wide']['total']:.3f} + {args.w} x ocean {sc['ocean']['total']:.3f}"
          f" ({dt:.1f} s)", flush=True)
    print("  wide :", json.dumps({k: round(v, 3) for k, v in sc["wide"].items()}), flush=True)
    print("  ocean:", json.dumps({k: round(v, 3) for k, v in sc["ocean"].items()}), flush=True)
    if ro is not None:
        print("  land by ring:", json.dumps(land_rings(ro)), flush=True)
    (out / f"{args.tag}.json").write_text(json.dumps({"score": sc, "wide": rw, "ocean": ro, "w": args.w,
                                                      "params": asdict(base), "seconds": dt}, indent=1))
    if args.eval_only:
        ev.close()
        return

    keys = args.keys.split(",") if args.keys else list(DF.BOUNDS_V3)
    best = {"J": sc["J"], "p": base}
    log = (out / "fit.jsonl").open("a")
    n_eval = [0]
    lock = threading.Lock()
    t_end = time.monotonic() + args.hours * 3600

    def objective(v):
        p = DF.from_vec(v, base, keys)
        try:
            rw, ro, dt = ev.run(p)
            s = score(tw, to, rw, ro, args.w)
        except Exception as e:  # noqa: BLE001 - a degenerate world is just a bad candidate
            print("eval failed:", repr(e), flush=True)
            return 1e3
        with lock:
            return _record(p, s, dt)

    def _record(p, s, dt):
        n_eval[0] += 1
        rec = {"n": n_eval[0], "J": s["J"], "wide": s["wide"]["total"], "ocean": s["ocean"]["total"],
               "t": round(dt, 1), "x": {k: getattr(p, k) for k in keys},
               "g": {**{"w." + k: round(x, 4) for k, x in s["wide"].items()},
                     **{"o." + k: round(x, 4) for k, x in s["ocean"].items()}}}
        log.write(json.dumps(rec) + "\n")
        log.flush()
        if s["J"] < best["J"]:
            best.update(J=s["J"], p=p)
            (out / "best.json").write_text(json.dumps(asdict(p), indent=1))
            print(f"#{n_eval[0]} best J {s['J']:.3f} wide {s['wide']['total']:.3f} ocean {s['ocean']['total']:.3f}"
                  f" ({dt:.0f} s) " + json.dumps({k: round(getattr(p, k), 4) for k in keys}), flush=True)
        return s["J"]

    x0 = DF.to_vec(base, keys)
    if args.method == "powell":
        optimize.minimize(objective, x0, method="Powell", bounds=[(0, 1)] * len(keys),
                          options={"maxfev": args.iters, "xtol": 1e-3, "ftol": 1e-4})
    else:
        compass(objective, x0, sc["J"], keys, args.iters, args.step, args.min_step, t_end)
    (out / "best.json").write_text(json.dumps(asdict(best["p"]), indent=1))
    print(f"done: best J {best['J']:.3f} after {n_eval[0]} evals", flush=True)
    ev.close()


def compass(objective, x0, f0, keys, iters, step0, min_step, t_end, eps=0.005, window=100, min_gain=0.05):
    """Coordinate compass search in the unit knob space: per knob, +step and -step evaluated concurrently (two threads
    share the worker pool, so one eval's serial stages overlap the other's); the better one is taken if it beats the
    current point by eps (step x1.5), else the step halves. Stops when every step is under min_step, at the eval or
    time budget, or when the last `window` evals gained less than `min_gain` (checked after each full sweep)."""
    from concurrent.futures import ThreadPoolExecutor
    x, f = np.array(x0, float), f0
    steps = np.full(len(x), step0)
    n, trace = 0, [(0, f0)]
    with ThreadPoolExecutor(2) as ex:
        while n < iters and time.monotonic() < t_end and (steps >= min_step).any():
            for i in range(len(x)):
                if steps[i] < min_step or n >= iters or time.monotonic() >= t_end:
                    continue
                cands = []
                for d in (1.0, -1.0):
                    y = x.copy()
                    y[i] = float(np.clip(x[i] + d * steps[i], 0.0, 1.0))
                    if abs(y[i] - x[i]) > 1e-9:
                        cands.append(y)
                fs = list(ex.map(objective, cands))
                n += len(cands)
                j = int(np.argmin(fs)) if fs else -1
                if fs and fs[j] < f - eps:
                    x, f = cands[j], fs[j]
                    steps[i] = min(steps[i] * 1.5, 0.4)
                    print(f"  [{n}] {keys[i]} -> J {f:.3f} (step {steps[i]:.3f})", flush=True)
                else:
                    steps[i] *= 0.5
                trace.append((n, f))
            old = [fv for nv, fv in trace if nv <= n - window]
            if old and old[-1] - f < min_gain:
                print(f"stop: gain {old[-1] - f:.3f} over the last {window} evals", flush=True)
                break
    return x, f


class _Shape2:
    """Marker params: the compiled shape 2 (eval-only reference, no dev params)."""
    shape_version = 2.0


if __name__ == "__main__":
    main()
