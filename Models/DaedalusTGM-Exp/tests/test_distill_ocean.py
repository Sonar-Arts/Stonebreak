"""Ocean / continent distillation metrics (agent OM, 2026-12-01): accumulators, specs, distance."""
from __future__ import annotations

import math

import numpy as np
import pytest

from terrain_slm.eval import distill_ocean as O


def _world_fn(seed, x0, z0, n, step):
    """A synthetic world: a continent around spawn, an ocean outside, a few islands, a sloping floor."""
    xs = (x0 + np.arange(n) * step).astype(np.float64)
    zs = (z0 + np.arange(n) * step).astype(np.float64)
    r = np.hypot(xs[:, None], zs[None, :])
    rng = np.random.default_rng(abs(seed) % 1000)
    wob = 2000 * np.sin(xs[:, None] / 3000.0 + seed % 7) * np.cos(zs[None, :] / 2500.0)
    h = 64 + 40 - (r + wob) / 400.0                                  # land to ~16,000 blocks, then deeper sea
    isl = (np.sin(xs[:, None] / 700.0) * np.sin(zs[None, :] / 900.0) > 0.97) & (r > 40_000)
    h = np.where(isl, 70, h) + rng.integers(0, 2, h.shape)
    return np.clip(np.floor(h), O.Y_LO, O.Y_HI).astype(np.int32)


def _small_spec():
    s = O.seeds(2)
    spec = [O.world_item(s[0])]
    spec += O.ring_items(s[0], per_ring=2)
    return spec


def test_seeds_and_ring_spec_are_deterministic():
    assert O.seeds(3) == O.seeds(3)
    a = O.ring_items(O.seeds(1)[0], per_ring=4)
    assert a == O.ring_items(O.seeds(1)[0], per_ring=4)
    size = 256 * O.TILE_LOD
    for it in a:
        c = math.hypot(it.x0 + size / 2, it.z0 + size / 2)
        assert O.TILE_RINGS[it.ring] <= c < O.TILE_RINGS[it.ring + 1]
    # weights: every ring's tiles cover the ring's area
    for k in range(len(O.TILE_RINGS) - 1):
        w = sum(it.weight for it in a if it.ring == k) * size * size
        assert w == pytest.approx(math.pi * (O.TILE_RINGS[k + 1] ** 2 - O.TILE_RINGS[k] ** 2))


def test_accumulate_merge_summarize_distance():
    spec = _small_spec()
    whole: dict = {}
    parts = []
    for it in spec:
        a: dict = {}
        O.accumulate(_world_fn(it.seed, it.x0, it.z0, it.n, it.step), it, a)
        parts.append(a)
        O.accumulate(_world_fn(it.seed, it.x0, it.z0, it.n, it.step), it, whole)
    merged: dict = {}
    for p in parts:
        O.merge(merged, p)
    c4 = O.coast_spec(merged)
    assert c4 and all(i.kind == "coast4" for i in c4)
    for it in c4:
        O.accumulate(_world_fn(it.seed, it.x0, it.z0, it.n, it.step), it, merged)
    c1 = O.fine_spec(merged)
    for it in c1:
        O.accumulate(_world_fn(it.seed, it.x0, it.z0, it.n, it.step), it, merged)
    r = O.summarize(merged)
    assert 0.0 < r["land_world"] < 1.0
    assert r["land_by_ring"]["0-2k"] == pytest.approx(1.0)        # the synthetic continent
    assert sum(r["sea_size_share"]) == pytest.approx(1.0)
    for v in r["window_land"].values():
        assert sum(v) == pytest.approx(1.0)
    g = O.distance(r, r)
    assert g["total"] == pytest.approx(0.0, abs=1e-12)
    for k in ("land_ring", "land_scale", "basins", "sea_depth", "coastline"):
        assert k in g
    # a world with twice the depth is clearly different on the depth terms
    def deeper(seed, x0, z0, n, step):
        h = _world_fn(seed, x0, z0, n, step)
        return np.where(h < 64, 64 - 2 * (64 - h), h)
    r2 = O.summarize(O.measure_generator(deeper, [O.seeds(1)[0]], workers=1, coast=False))
    r1 = O.summarize(O.measure_generator(_world_fn, [O.seeds(1)[0]], workers=1, coast=False))
    g = O.distance(r1, r2)
    assert g["sea_depth"] > 0.5 and g["land_ring"] < 0.05     # (the smoothed coast moves a little)
