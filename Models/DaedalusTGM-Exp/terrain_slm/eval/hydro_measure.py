"""Rivers + lakes of Standard shape 3 (the native hydro lattice) vs DaedalusTGM-Exp-2, every scale (agent SP2, 2026-12-02).

Writes compare_scales-compatible window planes for the real native generator WITH the lattice (tag `sp2`) and the same
generator WITHOUT it (tag `sp2pre`: the shape probe's columns, the "before"), so

    python -m terrain_slm.eval.hydro_measure windows [--seeds 4] [--tag sp2] [--hydro <knobs.json>]
    python -m terrain_slm.eval.compare_scales report --tags exp2,sp2pre,sp2 --json r.json
    python -m terrain_slm.eval.hydro_measure maps --tags sp2pre,sp2 --out <dir>     # sp2_*.png (rivers / drainage / ...)
    python -m terrain_slm.eval.hydro_measure fit                                     # lattice-level threshold sweep

compare_centres every Standard window but `world`, `continent` and `interior` on a LAND centre (the most land in a
+-12k window within +-64k of the origin, 4096-snapped): shape 3 is stationary (SP-interface 2b, no spawn continent), and
the game's SpawnLocator also searches for land; EXP-2's windows sit on its own spawn, which is land. River metrics are
per land area. Planes: height, water (-1 dry), biome (the native selector's names, after the lattice), flow (river
column's D8 octant, -1 none). `drainage` (step 8) marks a sample as river where the nearest channel curve is within
max(half-width, 4) blocks - EXP-2's lod-8 overview marks its sidecar's river cells 1 sample wide the same way.
`world` / `continent` go through sbw_sample_columns' coarse path (stride >= 64: the pointwise column, no lattice).
"""
from __future__ import annotations

import argparse
import json
import time
from concurrent.futures import ProcessPoolExecutor
from pathlib import Path

import numpy as np
from scipy import ndimage as ndi

from terrain_slm.eval import compare_scales as CS
from terrain_slm.eval import distill_ocean as DO
from terrain_slm.eval import distill_scales as DSC

ROOT = CS.ROOT
CENTRED = ("spawn", "local", "block", "rivers", "drainage")
STRIP = 256          # rows per job (parallel strips of one window)


def land_centre(seed: int, hydro=None) -> tuple[int, int]:
    """Block (x, z) of the land-richest +-12k window within +-64k of the origin (4096-snapped, nearest on ties)."""
    from terrain_slm.eval.hydro_native import HydroGen
    f = ROOT / "sp2centres.json"
    cache = json.loads(f.read_text()) if f.exists() else {}
    if str(seed) in cache:
        return tuple(cache[str(seed)])
    with HydroGen(seed, 3, raw=True) as g:
        h, _ = SN_sample(g, -64 * 1024, -64 * 1024, 257, 512)
    land = (h >= DSC.SEA).astype(np.float64)
    lf = ndi.uniform_filter(land, 48, mode="constant")
    xs = -64 * 1024 + np.arange(257) * 512
    r = np.hypot(xs[:, None], xs[None, :])
    score = lf - 1e-7 * r
    sub = np.zeros_like(score, bool)
    sub[::8, ::8] = True                               # 4096 grid
    i, j = np.unravel_index(np.argmax(np.where(sub, score, -1)), score.shape)
    c = (int(xs[i]), int(xs[j]))
    cache[str(seed)] = c
    f.write_text(json.dumps(cache, indent=1))
    return c


def SN_sample(g, x0, z0, n, step):
    """sbw_sample_columns (coarse strides skip the lattice): (heights, water) [ix, iz]."""
    from terrain_slm.eval import standard_native as SN
    return SN.StandardNative.sample(g, x0, z0, n, step)


def window_box(name: str, tag: str, seed: int) -> tuple[int, int, int, int]:
    x0, step, n, _ = CS.WINDOWS[name]
    if name == "world":
        return x0, x0, step, n
    if name in CENTRED:
        cx, cz = land_centre(seed)
        half = step * n // 2
        return cx - half, cz - half, step, n
    return CS.window_origin(name, tag, seed)


_GENS: dict = {}


def _gen(seed: int, hydro_vals):
    """One generator per worker process and (seed, knobs): its cached regions serve every strip of the window."""
    from terrain_slm.eval.hydro_native import HydroGen
    key = (seed, None if hydro_vals is None else tuple(np.asarray(hydro_vals).tolist()))
    if key not in _GENS:
        if len(_GENS) >= 2:
            _GENS.pop(next(iter(_GENS))).close()
        _GENS[key] = HydroGen(seed, 3, hydro=hydro_vals)
    return _GENS[key]


def _strip_job(a):
    tag, hydro_on, hydro_vals, name, seed, x0, z0, step, n, r0, r1 = a
    g = _gen(seed, hydro_vals)
    if True:
        rows = r1 - r0
        # sample a rows x n strip: the dev sampler takes squares, so walk n-wide square blocks
        out = {k: np.zeros((rows, n), dt) for k, dt in (("height", np.int16), ("water", np.int16), ("flow", np.int16),
                                                         ("dist", np.float32))}
        bio = np.zeros((rows, n), "U16")
        for c0 in range(0, n, rows):
            m = min(rows, n - c0)
            p = g.sample(x0 + r0 * step, z0 + c0 * step, rows, step, hydro=hydro_on, info=hydro_on)
            for k in ("height", "water", "flow"):
                out[k][:, c0:c0 + m] = p[k][:, :m]
            if hydro_on:
                out["dist"][:, c0:c0 + m] = p["dist"][:, :m]
            bio[:, c0:c0 + m] = p["biome"][:, :m]
    return r0, out, bio


def make_window(ex, tag: str, hydro_on: bool, hydro_vals, name: str, seed: int) -> str:
    f = ROOT / tag / f"{name}_s{seed}.npz"
    if f.exists():
        return f.name
    x0, z0, step, n = window_box(name, tag, seed)
    coarse = name in ("world", "continent")    # stride >= 64: the game's coarse path skips the lattice too
    if coarse:
        hydro_on = False
        twin = ROOT / (tag[:-3] if tag.endswith("pre") else tag + "pre") / f"{name}_s{seed}.npz"
        if twin.exists():                       # identical without the lattice: share the file
            f.parent.mkdir(parents=True, exist_ok=True)
            f.symlink_to(twin.resolve())
            return f.name
    if True:
        strip = 64 if coarse else STRIP
        jobs = [(tag, hydro_on, hydro_vals, name, seed, x0, z0, step, n, r, min(n, r + strip))
                for r in range(0, n, strip)]
        planes = {k: np.zeros((n, n), dt) for k, dt in (("height", np.int16), ("water", np.int16), ("flow", np.int16),
                                                         ("dist", np.float32))}
        bio = np.zeros((n, n), "U16")
        for r0, o, b in ex.map(_strip_job, jobs):
            for k in planes:
                planes[k][r0:r0 + o[k].shape[0]] = o[k]
            bio[r0:r0 + b.shape[0]] = b
        if name == "drainage" and hydro_on:   # overview: a sample is river where a channel is within half a sample
            near = (planes["dist"] >= 0) & (planes["dist"] <= max(4.0, step / 2.0)) & (planes["height"] >= DSC.SEA - 1)
            planes["flow"] = np.where((planes["flow"] < 0) & near, 0, planes["flow"]).astype(np.int16)
        out = {"x0": x0, "z0": z0, "step": step, "height": planes["height"], "water": planes["water"]}
        if not coarse:
            out.update(flow=planes["flow"], biome=bio, biome_k=1)
    f.parent.mkdir(parents=True, exist_ok=True)
    np.savez_compressed(f.with_suffix(".tmp.npz"), **out)
    f.with_suffix(".tmp.npz").rename(f)
    return f.name


def cmd_windows(args) -> None:
    hydro_vals = None
    if args.hydro:
        from terrain_slm.eval.hydro_native import params_vec
        hydro_vals = params_vec(json.loads(Path(args.hydro).read_text()))
    seeds = DO.seeds(args.seeds)
    names = args.windows.split(",")
    t0 = time.monotonic()
    with ProcessPoolExecutor(args.workers) as ex:
        for seed in seeds:
            land_centre(seed)
            for tag, on in ((args.tag, True), (args.tag + "pre", False)):
                for name in ["world"] + [w for w in names if w != "world"]:
                    r = make_window(ex, tag, on, hydro_vals, name, seed)
                    print(tag, r, f"{time.monotonic() - t0:.0f} s", flush=True)


# --------------------------------------------------------------------------------------------- lattice-level fit
def lattice_stats(seed: int, hydro_vals, regions) -> dict:
    """River density / spacing / termination on the lattice (owned cells of `regions`), blocks per 1e6 blocks^2 of
    land: river cells x their chord length (16 or 22.6 blocks), spacing = land cell distance to the nearest river
    cell."""
    from terrain_slm.eval.hydro_native import HydroGen, FLAG
    with HydroGen(seed, 3, hydro=hydro_vals) as g:
        dens_len = land_area = 0.0
        dists = []
        ends = {"sea": 0, "lake": 0}
        build = []
        for ri, rj in regions:
            r = g.region(ri, rj)
            build.append(r["build_ms"])
            k = (r["side"] - 512) // 2
            fl = r["flags"]
            own = fl[k:k + 512, k:k + 512]
            riv = (own & FLAG["river"]) > 0
            land = (own & FLAG["sub"]) == 0
            land_area += land.sum() * r["cell"] ** 2
            dens_len += riv.sum() * r["cell"] * 1.08            # mean D8 chord ~ 1.08 cells (measured below)
            if riv.any() and land.any():
                d = ndi.distance_transform_edt(~((fl & FLAG["river"]) > 0))[k:k + 512, k:k + 512] * r["cell"]
                dists.append(d[land & ~riv])
        dd = np.concatenate(dists) if dists else np.zeros(1)
        return {"density": dens_len / max(land_area, 1) * 1e6, "spacing": [float(np.percentile(dd, 50)),
                                                                          float(np.percentile(dd, 90))],
                "build_ms": float(np.mean(build))}


def cmd_fit(args) -> None:
    from terrain_slm.eval.hydro_native import defaults
    seeds = DO.seeds(args.seeds)
    base = defaults()
    for thr in [float(t) for t in args.thresholds.split(",")]:
        v = base.copy()
        v[0] = thr
        rs = []
        for s in seeds:
            cx, cz = land_centre(s)
            ri, rj = (cx // 16 + 256) // 512, (cz // 16 + 256) // 512
            rs.append(lattice_stats(s, v, [(ri + a, rj + b) for a in (0, 1) for b in (0, 1)]))
        print(f"threshold {thr:g}: density {np.mean([r['density'] for r in rs]):.0f}  spacing p50/p90 "
              f"{np.mean([r['spacing'][0] for r in rs]):.0f} / {np.mean([r['spacing'][1] for r in rs]):.0f}  "
              f"region build {np.mean([r['build_ms'] for r in rs]):.0f} ms", flush=True)


# --------------------------------------------------------------------------------------------- maps
def river_rgb(h: np.ndarray, water: np.ndarray, flow: np.ndarray, biome: np.ndarray | None) -> np.ndarray:
    hh = h.astype(np.float64)
    t = np.clip((hh - DSC.SEA) / 80.0, 0, 1)
    img = np.stack([0.30 + 0.5 * t, 0.55 + 0.35 * t, 0.25 + 0.6 * t], -1)
    sub = hh < DSC.SEA
    oceanb = np.isin(biome, DSC.OCEAN_BIOMES) if biome is not None else sub
    img[sub & oceanb] = (0.10, 0.30, 0.70)
    img[sub & ~oceanb] = (0.20, 0.65, 0.65)              # lakes (land biome under sea-level water)
    img[flow >= 0] = (0.0, 0.55, 1.0)
    above = (water > hh) & (water > DSC.SEA) & (flow < 0)
    img[above] = (1.0, 0.2, 0.6)                          # standing water above the sea off the rivers (should be none)
    return img


def cmd_maps(args) -> None:
    import matplotlib
    matplotlib.use("Agg")
    import matplotlib.pyplot as plt
    out = Path(args.out)
    out.mkdir(parents=True, exist_ok=True)
    seeds = DO.seeds(args.seeds)
    tags = ["exp2"] + args.tags.split(",")
    for name in args.windows.split(","):
        fig, ax = plt.subplots(len(seeds), len(tags) + 1, figsize=(5.2 * (len(tags) + 1), 5.2 * len(seeds)),
                               squeeze=False)
        for r, seed in enumerate(seeds):
            for c, tag in enumerate(tags):
                d = CS.load_window(tag, name, seed)
                a = ax[r, c]
                if d is None:
                    a.axis("off")
                    continue
                flow = d.get("flow") if d.get("flow") is not None else np.full(d["height"].shape, -1)
                water = d.get("water") if d.get("water") is not None else np.full(d["height"].shape, -1)
                img = river_rgb(d["height"], water, flow, d["biome"])
                ext = [d["x0"], d["x0"] + d["step"] * d["height"].shape[0], d["z0"], d["z0"] + d["step"] * d["height"].shape[1]]
                a.imshow(img.transpose(1, 0, 2), origin="lower", extent=ext, interpolation="nearest")
                land = (d["height"] >= DSC.SEA).mean()
                a.set_title(f"{tag} s{seed} {name}\nland {100 * land:.0f}%, river cols {100 * (flow >= 0).mean():.2f}%",
                            fontsize=8)
                a.tick_params(labelsize=6)
            # the height change of the lattice (sp2 - sp2pre)
            a = ax[r, -1]
            d1, d0 = CS.load_window(tags[-1], name, seed), CS.load_window(tags[-2], name, seed) if len(tags) > 2 else None
            if d1 is not None and d0 is not None:
                diff = d1["height"].astype(np.float64) - d0["height"]
                a.imshow(diff.T, origin="lower", cmap="RdBu", vmin=-8, vmax=8, interpolation="nearest")
                a.set_title(f"{tags[-1]} - {tags[-2]} height (blocks)\nlowered {100 * (diff < 0).mean():.1f}% raised "
                            f"{100 * (diff > 0).mean():.2f}%", fontsize=8)
            else:
                a.axis("off")
        fig.suptitle(f"{name}: land green-white, OCEAN blue, LAKE teal, rivers bright blue, standing water above the "
                     f"sea off rivers magenta", fontsize=10)
        fig.tight_layout()
        fig.savefig(out / f"sp2_{name}.png", dpi=args.dpi)
        plt.close(fig)
        print("wrote", out / f"sp2_{name}.png", flush=True)


def main(argv=None) -> None:
    ap = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    sub = ap.add_subparsers(dest="cmd", required=True)
    a = sub.add_parser("windows")
    a.add_argument("--seeds", type=int, default=4)
    a.add_argument("--tag", default="sp2")
    a.add_argument("--hydro", default=None)
    a.add_argument("--windows", default="world,continent,spawn,interior,local,block,rivers,drainage")
    a.add_argument("--workers", type=int, default=12)
    a.set_defaults(fn=cmd_windows)
    a = sub.add_parser("fit")
    a.add_argument("--seeds", type=int, default=4)
    a.add_argument("--thresholds", default="150,200,280,400")
    a.set_defaults(fn=cmd_fit)
    a = sub.add_parser("maps")
    a.add_argument("--seeds", type=int, default=4)
    a.add_argument("--tags", default="sp2pre,sp2")
    a.add_argument("--windows", default="rivers,drainage,local,spawn")
    a.add_argument("--out", default=str(Path(__file__).resolve().parents[4] / "Dev Working/docs/exp2-work/SC-maps"))
    a.add_argument("--dpi", type=int, default=60)
    a.set_defaults(fn=cmd_maps)
    args = ap.parse_args(argv)
    args.fn(args)


if __name__ == "__main__":
    main()
