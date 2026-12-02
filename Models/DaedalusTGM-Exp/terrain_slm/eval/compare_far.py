"""Far-field (stationary) multi-scale windows: EXP-2 vs Standard away from spawn (agent SP13, 2026-12-02).

USER DIRECTIVE (2026-12-02): Standard shape 3 has no spawn protection (no home continent, no basin keep): its statistics
are the same everywhere. EXP-2's spawn-area windows (compare_scales spawn / local / block / continent, all centred on
the origin) are shaped by EXP-2's home bump + 18k basin keep, so they are NOT targets for land share, basins, coasts.
This module samples EXP-2 and Standard at the same scales FAR from spawn (r = 100k blocks, where EXP-2's keep is
exp(-15) = 0), at several centres per seed, and scores them with distill_scales (+ a range group).

  window   step  n     EXP-2 source                          centres per seed (of FAR_K on the r = 100k circle)
  fcont    128   640   LAYOUT (controls2_at -> curve; label)  2   (a network mosaic would be 400 lod-16 tiles each)
  fspawn   48    512   network lod-16 mosaic (36 tiles)       4
  flocal   8     512   network lod-8 (4 tiles)                8
  fblock   1     256   network lod-1 (4 tiles)                8

    CUDA_VISIBLE_DEVICES=1 python -m terrain_slm.eval.compare_far exp2 [--windows fblock,flocal,fspawn,fcont]
    python -m terrain_slm.eval.compare_far standard --shape 3 [--params p.json] --tag t
    python -m terrain_slm.eval.compare_far report --tags exp2,s3,t [--json out.json]

Cache: compare_scales.ROOT / <tag> / far_<window>_s<seed>_k<k>.npz. Window water is ocean iff it reaches the window
edge and the generator's own world ocean (compare_scales world plane, +-160k), as in compare_scales.
"""
from __future__ import annotations

import argparse
import json
import math
import time
from concurrent.futures import ProcessPoolExecutor
from pathlib import Path

import numpy as np

from terrain_slm.eval import compare_scales as CS
from terrain_slm.eval import distill_ocean as DO
from terrain_slm.eval import distill_scales as DSC

FAR_R = 100_000
FAR_K = 8
TILE_ALIGN = 4096
# name: (step, n, network lod or None = layout, centre indices)
FAR_WINDOWS = {
    "fcont": (128, 640, None, (0, 4)),
    "fspawn": (48, 512, 16, (0, 2, 4, 6)),
    "flocal": (8, 512, 8, tuple(range(FAR_K))),
    "fblock": (1, 256, 1, tuple(range(FAR_K))),
}


def far_centres(seed: int) -> list[tuple[int, int]]:
    """FAR_K block centres on the r = FAR_R circle, a per-seed phase, snapped to the lod-16 tile grid."""
    phase = (int(seed) * 0x9E3779B97F4A7C15 & 0xFFFFFFFF) / 2.0 ** 32
    out = []
    for k in range(FAR_K):
        a = 2.0 * math.pi * (k + phase) / FAR_K
        out.append((int(round(FAR_R * math.cos(a) / TILE_ALIGN)) * TILE_ALIGN,
                    int(round(FAR_R * math.sin(a) / TILE_ALIGN)) * TILE_ALIGN))
    return out


def window_origin(name: str, seed: int, k: int) -> tuple[int, int, int, int]:
    step, n, _, _ = FAR_WINDOWS[name]
    cx, cz = far_centres(seed)[k]
    half = step * n // 2
    return cx - half, cz - half, step, n


def path(tag: str, name: str, seed: int, k: int) -> Path:
    return CS.ROOT / tag / f"far_{name}_s{seed}_k{k}.npz"


def _save(f: Path, **arrays) -> None:
    f.parent.mkdir(parents=True, exist_ok=True)
    np.savez_compressed(f.with_suffix(".tmp.npz"), **arrays)
    f.with_suffix(".tmp.npz").rename(f)


# ----------------------------------------------------------------------------- EXP-2
def cmd_exp2(args) -> None:
    e = CS.Exp2()
    t0 = time.monotonic()
    names = args.windows.split(",")
    for name in names:
        step, n, lod, ks = FAR_WINDOWS[name]
        for seed in DO.seeds(args.seeds):
            for k in ks:
                f = path("exp2", name, seed, k)
                if f.exists():
                    continue
                x0, z0, step, n = window_origin(name, seed, k)
                if lod is None:
                    s = _layout_sampler()
                    p = s.world_plane(DO.Item(seed, x0, z0, n, step, "world"))
                    _save(f, x0=x0, z0=z0, step=step, height=p["height"], layout=1)
                else:
                    m = e.mosaic(seed, x0, z0, step, n, lod)
                    _save(f, x0=x0, z0=z0, step=step, **m)
                print(f"[{name}] s{seed} k{k} ({x0},{z0}) t={(time.monotonic() - t0) / 60:.1f} min", flush=True)
    print(f"far exp2 done {(time.monotonic() - t0) / 60:.1f} min", flush=True)


_LAYOUT = None


def _layout_sampler():
    global _LAYOUT
    if _LAYOUT is None:
        import torch
        from terrain_slm.eval.distill_sample import game_world
        s = DO.Exp2Sampler.__new__(DO.Exp2Sampler)     # layout only: no network load
        s.torch, s.device = torch, "cuda"
        s.world = game_world("1:4", 2, "belts")
        s.curve = s.world.curve()
        _LAYOUT = s
    return _LAYOUT


# ----------------------------------------------------------------------------- Standard
def _std_job(a):
    tag, shape, params, name, seed, k = a
    from terrain_slm.eval.standard_native import StandardNative
    f = path(tag, name, seed, k)
    if f.exists():
        return f.name
    x0, z0, step, n = window_origin(name, seed, k)
    p = CS.load_params(params, shape) if params else None
    g = StandardNative(seed, shape, params=p, raw=True)
    h, w = g.sample(x0, z0, n, step)
    g.close()
    _save(f, x0=x0, z0=z0, step=step, height=h.astype(np.int16),
          water=np.where(w == -(1 << 31), -1, w).astype(np.int16))
    return f.name


def std_jobs(tag, shape, params, seeds):
    return [(tag, shape, params, name, s, k) for name, (_, _, _, ks) in FAR_WINDOWS.items() for s in seeds for k in ks]


def cmd_standard(args) -> None:
    tag = args.tag or f"s{args.shape}"
    seeds = DO.seeds(args.seeds)
    t0 = time.monotonic()
    with ProcessPoolExecutor(args.workers) as ex:
        for r in ex.map(CS._std_job, [(tag, args.shape, args.params, "world", s) for s in seeds]):
            print(tag, r, flush=True)
        for r in ex.map(_std_job, std_jobs(tag, args.shape, args.params, seeds)):
            print(tag, r, f"{time.monotonic() - t0:.0f} s", flush=True)


# ----------------------------------------------------------------------------- metrics
def window_metrics(h, step, x0, z0, world_h) -> dict:
    wx0, wstep, _, _ = CS.WINDOWS["world"]
    wo = DSC.world_ocean(world_h, wstep)
    ocean = DSC.ocean_for_window(h, step, wo, wx0, wx0, wstep, x0, z0)
    return DSC.window_metrics(h, step, ocean, None)


def metrics_for(src: str, name: str, seed: int, k: int) -> dict | None:
    f = path(src, name, seed, k)
    if not f.exists():
        return None
    z = np.load(f)
    wsrc = "exp2" if src in ("exp2", "layout") else src
    return window_metrics(z["height"].astype(np.int32), int(z["step"]), int(z["x0"]), int(z["z0"]),
                          CS.world_plane(wsrc, seed))


def _metrics_job(a):
    return a, metrics_for(*a)


RANGE_KEYS = ("high_of_land", "massif_width", "high_per_1e6_land", "high_largest", "high_coast_dist")


def range_distance(t: dict, s: dict) -> dict:
    """Ranges (SC1 section 5): massif width p50 / p90, high components per land area, largest massif share, high-ground
    distance to the coast, high share of land; each ~1 at 'clearly different'."""
    def ok(*v):
        return all(x is not None and np.isfinite(x) for x in v)
    g = {}
    terms = [abs(math.log2((a + 50) / (b + 50))) for a, b in zip(t["massif_width"], s["massif_width"]) if ok(a, b)]
    g["r_width"] = float(np.mean(terms)) if terms else 0.0
    g["r_count"] = abs(math.log2((t["high_per_1e6_land"] + 0.02) / (s["high_per_1e6_land"] + 0.02))) \
        if ok(t["high_per_1e6_land"], s["high_per_1e6_land"]) else 0.0
    g["r_largest"] = abs(t["high_largest"] - s["high_largest"]) / 0.1 if ok(t["high_largest"], s["high_largest"]) else 0.0
    terms = [abs(math.log2((a + 50) / (b + 50))) for a, b in zip(t["high_coast_dist"], s["high_coast_dist"]) if ok(a, b)]
    g["r_coast"] = float(np.mean(terms)) if terms else 0.0
    g["r_share"] = abs(t["high_of_land"] - s["high_of_land"]) / 0.05 if ok(t["high_of_land"], s["high_of_land"]) else 0.0
    g["total"] = float(sum(g.values()))
    return g


def summarize(per: list[dict]) -> dict:
    return DSC.mean_metrics(per)


def report(tags: list[str], seeds, workers: int = 12) -> dict:
    jobs = [(t, w, s, k) for w, (_, _, _, ks) in FAR_WINDOWS.items() for t in tags for s in seeds for k in ks]
    res: dict = {}
    with ProcessPoolExecutor(workers) as ex:
        for (t, w, s, k), m in ex.map(_metrics_job, jobs):
            if m is not None:
                res.setdefault(w, {}).setdefault(t, {})[f"{s}_k{k}"] = m
    out = {}
    for w, by in res.items():
        out[w] = {t: {"mean": summarize(list(per.values())), "n": len(per)} for t, per in by.items()}
        if "exp2" in by:
            for t in by:
                if t != "exp2":
                    out[w][t]["distance_to_exp2"] = DSC.distance(out[w]["exp2"]["mean"], out[w][t]["mean"])
                    out[w][t]["ranges_to_exp2"] = range_distance(out[w]["exp2"]["mean"], out[w][t]["mean"])
    return out


def print_report(out: dict) -> None:
    keys = ("land", "water_per_1e6", "enclosed_share", "inland_share", "inland_of_continent", "largest_land",
            "coast_per_1e6", "high_of_land", "high_per_1e6_land", "high_largest")
    for w, by in out.items():
        print(f"\n## {w}  (" + ", ".join(f"{t} n={by[t]['n']}" for t in by) + ")")
        print("| metric | " + " | ".join(by) + " |")
        print("|---|" + "---|" * len(by))
        for k in keys:
            print(f"| {k} | " + " | ".join(f"{by[t]['mean'].get(k, float('nan')):.3g}" for t in by) + " |")
        for k in ("dist_land", "dist_sea", "land_h", "sea_d", "massif_width", "high_coast_dist", "water_size"):
            print(f"| {k} | " + " | ".join("/".join(f"{x:.3g}" for x in by[t]["mean"][k]) for t in by) + " |")
        for t in by:
            if "distance_to_exp2" in by[t]:
                d, r = by[t]["distance_to_exp2"], by[t]["ranges_to_exp2"]
                print(f"| {t} D | {d['total']:.2f} | " + ", ".join(f"{g} {v:.2f}" for g, v in d.items() if g != "total")
                      + f" | ranges {r['total']:.2f}: " + ", ".join(f"{g} {v:.2f}" for g, v in r.items() if g != "total"))


def cmd_report(args) -> None:
    out = report(args.tags.split(","), DO.seeds(args.seeds), args.workers)
    if args.json:
        Path(args.json).write_text(json.dumps(out, indent=1, default=float))
    print_report(out)


def main(argv=None) -> None:
    ap = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    sub = ap.add_subparsers(dest="cmd", required=True)
    a = sub.add_parser("exp2")
    a.add_argument("--seeds", type=int, default=4)
    a.add_argument("--windows", default="fblock,flocal,fcont,fspawn")
    a.set_defaults(fn=cmd_exp2)
    a = sub.add_parser("standard")
    a.add_argument("--shape", type=int, default=3)
    a.add_argument("--seeds", type=int, default=4)
    a.add_argument("--params", default=None)
    a.add_argument("--tag", default=None)
    a.add_argument("--workers", type=int, default=12)
    a.set_defaults(fn=cmd_standard)
    a = sub.add_parser("report")
    a.add_argument("--seeds", type=int, default=4)
    a.add_argument("--tags", default="exp2,s3")
    a.add_argument("--json", default=None)
    a.add_argument("--workers", type=int, default=12)
    a.set_defaults(fn=cmd_report)
    args = ap.parse_args(argv)
    args.fn(args)


if __name__ == "__main__":
    main()


# ----------------------------------------------------------------------------- maps
def render_maps(out_dir: Path, tags: list[str], seeds, prefix: str = "sp13_", k_index: int = 0) -> list[Path]:
    """One PNG per far window class (+ the world plane): rows = seeds (centre FAR_WINDOWS[...][3][k_index]), columns =
    sources (EXP-2 first). Land hypsometric, OPEN OCEAN blue by depth, INLAND water teal (compare_scales_maps)."""
    import matplotlib
    matplotlib.use("Agg")
    import matplotlib.pyplot as plt
    from terrain_slm.eval import compare_scales_maps as M
    out_dir.mkdir(parents=True, exist_ok=True)
    wx0, wstep, _, _ = CS.WINDOWS["world"]
    written = []
    labels = {"exp2": "EXP-2", "s2": "shape 2", "s3": "shape 3 (SF)"}
    for name in ["world"] + list(FAR_WINDOWS):
        fig, axes = plt.subplots(len(seeds), len(tags), figsize=(3.6 * len(tags), 3.7 * len(seeds)), squeeze=False)
        for r, seed in enumerate(seeds):
            for c, t in enumerate(tags):
                ax = axes[r][c]
                wsrc = "exp2" if t in ("exp2", "layout") else t
                try:
                    wh = CS.world_plane(wsrc, seed)
                except FileNotFoundError:
                    ax.axis("off")
                    continue
                wo = DSC.world_ocean(wh, wstep)
                if name == "world":
                    d = {"height": wh, "x0": wx0, "z0": wx0, "step": wstep}
                    ocean = wo
                else:
                    k = FAR_WINDOWS[name][3][k_index % len(FAR_WINDOWS[name][3])]
                    f = path(t, name, seed, k)
                    if not f.exists():
                        ax.axis("off")
                        continue
                    z = np.load(f)
                    d = {"height": z["height"].astype(np.int32), "x0": int(z["x0"]), "z0": int(z["z0"]),
                         "step": int(z["step"])}
                    ocean = DSC.ocean_for_window(d["height"], d["step"], wo, wx0, wx0, wstep, d["x0"], d["z0"])
                h = d["height"]
                land = DSC.land_mask(h, d["step"])
                sea = ~land
                inl = float((sea & ~ocean).sum() / max(sea.sum(), 1))
                lab = labels.get(t, t) + (" (layout)" if t == "exp2" and (name in ("world", "fcont")) else "")
                M._panel(ax, M.height_rgb(h, ocean), d,
                         f"{lab} s{str(seed)[:6]} {name}\nland {land.mean() * 100:.0f}% inland {inl:.2f}")
        fig.tight_layout()
        p = out_dir / f"{prefix}{name}.png"
        fig.savefig(p, dpi=110)
        plt.close(fig)
        written.append(p)
    return written
