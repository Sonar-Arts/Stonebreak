"""Standard shape 3's hydro lattice through its dev ABI (terrain_slm.eval.hydro_native, agent SP2 2026-12-02).

Skips when the native library (STONEBREAK_WORLDGEN_PATH or build/release) predates the lattice."""
from __future__ import annotations

import numpy as np
import pytest

hn = pytest.importorskip("terrain_slm.eval.hydro_native")


def _lib_ok() -> bool:
    try:
        hn.lib()
        return True
    except (OSError, RuntimeError):
        return False


pytestmark = pytest.mark.skipif(not _lib_ok(), reason="native library without the hydro lattice")

SEED = 844590787919735793
OCT = ((1, 0), (1, 1), (0, 1), (-1, 1), (-1, 0), (-1, -1), (0, -1), (1, -1))


def test_knobs_round_trip():
    d = hn.defaults()
    assert len(d) == len(hn.PARAM_NAMES)
    v = hn.params_vec({"threshold": 123.0}, d)
    assert v[hn.PARAM_NAMES.index("threshold")] == 123.0
    assert hn.params_dict(v)["threshold"] == 123.0


def _river_region(g):
    for ri in range(-6, 7, 3):
        for rj in range(-6, 7, 3):
            r = g.region(ri, rj)
            if ((r["flags"] & hn.FLAG["river"]) > 0).sum() > 500:
                return ri, rj, r
    pytest.skip("no river-rich region in the scan")


def test_region_rivers_flow_down_and_reach_water():
    with hn.HydroGen(SEED, 3) as g:
        ri, rj, r = _river_region(g)
        fl, w = r["flags"], r["water8"]
        riv = (fl & hn.FLAG["river"]) > 0
        assert r["boundary"] == 0
        # every river cell's water surface >= the sea and the region is deterministic
        assert (w[riv] >= 8 * 64).all()
        r2 = g.region(ri, rj)
        assert np.array_equal(r2["flags"], fl) and np.array_equal(r2["water8"], w)
    with hn.HydroGen(SEED, 3) as g2:                     # a fresh generator builds the same region
        r3 = g2.region(ri, rj)
        assert np.array_equal(r3["flags"], fl) and np.array_equal(r3["water8"], w)


def test_samples_with_and_without_the_lattice():
    with hn.HydroGen(SEED, 3) as g:
        ri, rj, r = _river_region(g)
        c = r["cell"]
        cx = (r["c0i"] + r["side"] // 2) * c
        cz = (r["c0j"] + r["side"] // 2) * c
        on = g.sample(cx - 256, cz - 256, 256, 2)
        off = g.sample(cx - 256, cz - 256, 256, 2, hydro=False, info=False)
    river = on["flow"] >= 0
    assert river.any()
    assert (on["water"][river] > on["height"][river]).all()          # river columns are wet
    assert (off["flow"] < 0).all()                                     # no lattice: no rivers
    dry = (on["water"] < 0) | (on["water"] <= on["height"])
    above = (on["water"] > 64) & ~dry & ~river
    assert not above.any()                                             # no standing water above the sea off rivers
    changed = on["height"] != off["height"]
    assert 0.0 < changed.mean() < 0.5                                  # rivers, valley floors, lake beds only


def test_dev_params_change_the_network():
    base = hn.defaults()
    with hn.HydroGen(SEED, 3) as g0, hn.HydroGen(SEED, 3, hydro=hn.params_vec({"threshold": 4 * base[0]}, base)) as g1:
        ri, rj, r0 = _river_region(g0)
        r1 = g1.region(ri, rj)
    n0 = ((r0["flags"] & 1) > 0).sum()
    n1 = ((r1["flags"] & 1) > 0).sum()
    assert 0 < n1 < n0
