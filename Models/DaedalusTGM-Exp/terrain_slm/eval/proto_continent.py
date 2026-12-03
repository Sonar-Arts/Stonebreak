"""Prototype (agent SC1, 2026-12-02; measurement only, NOT a generator change): Standard shape 3 with EXP-2's
continent construction at EXP-2's true scale, evaluated through distill_fit's Python model of the shape.

Finding behind it (SC1-diagnosis.md): EXP-2's `_fbm` is VALUE noise whose `period` is the lattice spacing; FastNoise2
simplex fbm at frequency 1/period has a ~2.7x shorter correlation length (4 octaves: corr = 0.5 at 1,828 vs 672 blocks
for the same 3,600-block period) and much less large-scale power. Shape 2's `cont` (2,976 blocks) therefore has
features ~3.3x smaller than EXP-2's continents -> the 1-3k-block sea mesh.

Variant a1 = the shipped P3 except:
  cont channel   EXP-2 generator._continent's field itself (value fbm, 900 cells = 3,600 blocks, 4 octaves, stream 1),
                 home bump unchanged (0.7, 600 blocks = EXP-2's)
  coast rule     land3 = ss((cont3 + 0.246) / 0.2): EXP-2's 0.2 width; offset so Standard's trend crosses sea level at
                 EXP-2's effective coast (c = -0.166, 70.6 % land before basins)
  basin channel  EXP-2 controls2.basins' field (value fbm, 10,000 cells = 40,000 blocks, 2 octaves, stream 44) with
                 EXP-2's bias 0.05 / soft 0.35 / push 1.6 / keep 18,000 blocks (in Standard's std units: x 0.405/0.27)
  abyss / trench levels back to S3's EXP-2 conversions (abyss2 0.1 / 0.4, trench level 0.35)

    python -m terrain_slm.eval.proto_continent [--tag a1] [--seeds 4]     # writes compare_scales windows under <tag>/
"""
from __future__ import annotations

import argparse
from concurrent.futures import ProcessPoolExecutor
from dataclasses import replace

import numpy as np

from terrain_slm.eval import compare_scales as CS
from terrain_slm.eval import distill_ocean as DO

STD2 = 0.405


class ValueFbm:
    """distill_fit Channels-compatible node over EXP-2's value-noise `_fbm` (block coords -> cells / 4)."""

    def __init__(self, period_blocks: float, octaves: int, stream: int, seed_offset: int, scale: float = 1.0):
        self.period, self.octaves, self.stream, self.offset, self.scale = period_blocks, octaves, stream, seed_offset, scale

    def grid(self, seed: int, x0, z0, nx: int, nz: int, step, x_off: int = 0, z_off: int = 0) -> np.ndarray:
        import torch
        from terrain_slm.world import generator as G
        s = int(seed) - self.offset
        xs = (float(x0) + x_off + np.arange(nx) * float(step)) / 4.0
        zs = (float(z0) + z_off + np.arange(nz) * float(step)) / 4.0
        with torch.no_grad():
            ci = torch.tensor(xs, dtype=torch.float32).view(-1, 1).expand(nx, nz).contiguous()
            cj = torch.tensor(zs, dtype=torch.float32).view(1, -1).expand(nx, nz).contiguous()
            f = G._fbm(ci, cj, self.period / 4.0, s, self.stream, octaves=self.octaves)
        return (self.scale * f.numpy()).astype(np.float32)


def params_a1():
    p = CS.load_params(CS.PARAMS_JSON[3], 3)
    return replace(p, cont_period=3600.0, cont_offset=0.246, coast_width=0.2, basin_period=40000.0, basin_bias=0.05,
                   basin_soft=0.35, basin_push=1.6, basin_home=18000.0, abyss2_start=0.1, abyss2_width=0.4,
                   trench_level=0.35)


def channels_a1(p):
    from terrain_slm.eval import distill_fit as DF
    ch = DF.Channels(p)
    ch.cont = ValueFbm(3600.0, 4, 1, 2)
    ch.basin = ValueFbm(40000.0, 2, 44, 34, STD2 / 0.27)      # / std2 in the formula -> EXP-2's / _FBM2_STD
    return ch


def model_height(p, ch, seed: int, x0: int, z0: int, n: int, step: int) -> np.ndarray:
    """Heights of the Python model at any window (sparse warp above 32 blocks; ocean lattice: steps > 64 must be a
    multiple of 64, so other wide steps are computed at the nearest multiple of 64 and resampled nearest)."""
    from terrain_slm.eval import distill_fit as DF
    if step > 64 and step % 64:
        s2 = max(64, int(round(step / 64)) * 64)
        n2 = int(np.ceil(n * step / s2)) + 1
        h2 = model_height(p, ch, seed, x0, z0, n2, s2)
        idx = np.clip(np.round(np.arange(n) * step / s2).astype(int), 0, n2 - 1)
        return h2[np.ix_(idx, idx)]
    orig = DF.warped_lattice_field
    if step > DO.SPARSE_WARP_STEP:
        DF.warped_lattice_field = DO._sparse_warp
    try:
        return DF.distilled_height(p, ch, seed, x0, z0, n, step)
    finally:
        DF.warped_lattice_field = orig


def _job(a):
    tag, name, seed = a
    import os
    os.environ.setdefault("OMP_NUM_THREADS", "2")
    f = CS.ROOT / tag / f"{name}_s{seed}.npz"
    if f.exists():
        return f.name
    p = params_a1()
    ch = channels_a1(p)
    if name == "world":
        x0, step, n, _ = CS.WINDOWS["world"]
        z0 = x0
    else:
        x0, z0, step, n = CS.window_origin(name, tag, seed)
    h = model_height(p, ch, seed, x0, z0, n, step)
    out = {"x0": x0, "z0": z0, "step": step, "height": h.astype(np.int16)}
    if name != "world":
        k = max(1, n // CS.BIOME_N)
        nb = n // k
        out["biome"] = CS.std_biomes(p, seed, x0, z0, nb, step * k, h[::k, ::k][:nb, :nb], ch=ch)
        out["biome_k"] = k
    f.parent.mkdir(parents=True, exist_ok=True)
    np.savez_compressed(f.with_suffix(".tmp.npz"), **out)
    f.with_suffix(".tmp.npz").rename(f)
    return f.name


def main(argv=None) -> None:
    ap = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    ap.add_argument("--tag", default="a1")
    ap.add_argument("--seeds", type=int, default=4)
    ap.add_argument("--workers", type=int, default=8)
    a = ap.parse_args(argv)
    seeds = DO.seeds(a.seeds)
    with ProcessPoolExecutor(a.workers) as ex:
        for r in ex.map(_job, [(a.tag, "world", s) for s in seeds]):
            print(a.tag, r, flush=True)
        for r in ex.map(_job, [(a.tag, w, s) for w in CS.WINDOWS if w != "world" for s in seeds]):
            print(a.tag, r, flush=True)


if __name__ == "__main__":
    main()
