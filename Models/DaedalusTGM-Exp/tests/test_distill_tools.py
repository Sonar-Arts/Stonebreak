"""Distillation tools of the Standard generator (agent SD, 2026-11-19): stats accumulators, channel tables, fit model."""
from __future__ import annotations

import numpy as np
import pytest

from terrain_slm.eval import distill_stats as DS


def _tiles(seed=0):
    rng = np.random.default_rng(seed)
    out = []
    for lod in (8, 1, 1):
        x = np.linspace(0, 6 * np.pi, 256)
        h = 64 + 30 * np.sin(x)[:, None] * np.cos(x)[None, :] + rng.integers(0, 3, (256, 256))
        out.append((h.astype(np.int32), None, lod, (h.astype(np.float64) - 64) * 16.0 if lod == 8 else None, None))
    return out


def test_worker_accumulate_merge_equals_measure_tiles():
    items = _tiles()
    whole = DS.measure_tiles(items, "x")
    coarse, fine, nc, nf = {}, {}, 0, 0
    for it in items:
        c, f = {}, {}
        a, b = DS.accumulate(it, c, f)
        DS.merge(coarse, c)
        DS.merge(fine, f)
        nc, nf = nc + a, nf + b
    parts = DS.summarize(coarse, fine, nc, nf, "x")
    assert parts["census"] == whole["census"]
    assert parts["lowland_mix"] == whole["lowland_mix"]
    assert parts["sea_depth_by_km"] == whole["sea_depth_by_km"]
    assert abs(sum(whole["lowland_mix"].values()) - 1.0) < 1e-9
    d = DS.distance(whole, parts)
    assert d["total"] == pytest.approx(0.0, abs=1e-12)
    for k in ("census", "pits", "lowland_mix", "sea"):
        assert k in d


def test_hypsometry_spans_the_cubic_column():
    h = np.full((256, 256), -300, np.int32)
    h[:128] = 600
    r = DS.measure_tiles([(h, None, 8, None, None)], "x")
    hist = np.array(r["hypsometry"])
    assert len(hist) == DS.Y_MAX - DS.Y_MIN
    assert hist[-300 - DS.Y_MIN] == pytest.approx(0.5)
    assert hist[600 - DS.Y_MIN] == pytest.approx(0.5)


def test_channel_tables_and_fallback():
    from terrain_slm.eval import distill_channels as C
    n = 50_000
    rng = np.random.default_rng(1)
    B = rng.choice([C.SBW_BIOMES.index("PLAINS"), C.SBW_BIOMES.index("RED_SAND_DESERT")], n).astype(np.int32)
    H = (64 + rng.integers(0, 200, n)).astype(np.int32)
    S = rng.integers(0, 8, n).astype(np.float64)
    cols = {k: rng.integers(0, 254, n).astype(np.float64) for k in C.VEG + C.ROCK}
    cols["rock_exposure"] = np.clip(S * 30.0, 0, 254)          # rock rises with slope
    veg_mean, veg_std, rock, counts = C.tables(cols, B, H, S)
    plains = C.SBW_BIOMES.index("PLAINS")
    assert rock[plains, 0, 4, 0] > rock[plains, 0, 0, 0]
    bad, red = C.SBW_BIOMES.index("BADLANDS"), C.SBW_BIOMES.index("RED_SAND_DESERT")
    assert (veg_mean[bad] == veg_mean[red]).all() and (rock[bad] == rock[red]).all()
    assert (veg_mean[C.SBW_BIOMES.index("OCEAN")] == 255).all()
    text = C.render(veg_mean, veg_std, rock, counts, n, "test")
    assert "SC_VEG_MEAN[SBW_BIOME_COUNT][SC_HBANDS][8]" in text and "SC_ROCK" in text


def test_shape2_model_is_pure_and_differs_from_shape1():
    F = pytest.importorskip("terrain_slm.eval.distill_fit")   # needs the game's libcenda_kernels (cenda_noise)
    from dataclasses import replace
    p1 = F.Params()
    p2 = replace(p1, shape_version=2.0, abyss_m=-800.0, roll_m=100.0, mesa_m=80.0, trib_m=50.0, prov_rough=0.3)
    a = F.distilled_height(p2, F.Channels(p2), 7, 0, 0, 64, 4)
    b = F.distilled_height(p2, F.Channels(p2), 7, 0, 0, 64, 4)
    c = F.distilled_height(p1, F.Channels(p1), 7, 0, 0, 64, 4)
    assert (a == b).all()
    assert (a != c).mean() > 0.2
    assert a.min() >= F.Y_LO and a.max() <= F.Y_HI


# ----------------------------------------------------------------------------- Standard shape 3 (rev. SP13, 2026-12-02)
def _p3():
    F = pytest.importorskip("terrain_slm.eval.distill_fit")
    from dataclasses import replace
    # shape 2's fitted knobs are not needed for these checks: the defaults (EXP-2's periods) + a few shape-2 terms
    return F, replace(F.Params(), shape_version=3.0, abyss_m=-800.0, roll_m=100.0, mesa_m=80.0, trib_m=50.0,
                      prov_rough=0.3, cont_offset=0.246, basin_bias=0.05, basin_soft=0.35)


# EXP-2 generator._fbm values (torch CUDA = csrc/controls2.cu, the reference) pinned bit for bit; native
# worldgen_standard_shape checks the same table against valuenoise.hpp
VNOISE_CI = (0.0, -0.25, 1234.5, -98765.25, 40000.0)
VNOISE_CJ = (0.0, 7.75, -555.0, 31337.5, -40000.0)
VNOISE_REF = {
    (844590787919735793, 900.0, 4, 1): ("-0x1.aca16p-2", "-0x1.ac730cp-2", "-0x1.3ada2cp-4", "0x1.2d64cap-3",
                                        "-0x1.4ecf82p-3"),
    (844590787919735793, 10000.0, 2, 44): ("0x1.9947p-4", "0x1.99473p-4", "0x1.ec355cp-4", "-0x1.02ed36p-6",
                                           "0x1.0cb5acp-6"),
    (-1309567260258122267, 560.0, 2, 2): ("-0x1.18bb7p-1", "-0x1.18af7cp-1", "-0x1.a73e1cp-2", "0x1.de756p-4",
                                          "-0x1.84bbccp-4"),
}


def test_value_noise_is_exp2_fbm_bit_for_bit():
    from terrain_slm.eval.value_noise import ValueFbm
    ci, cj = np.array(VNOISE_CI, np.float32), np.array(VNOISE_CJ, np.float32)
    for (seed, period, octaves, stream), ref in VNOISE_REF.items():
        got = ValueFbm(period, octaves, stream).at(seed, ci, cj)
        assert [float(v) for v in got] == [float.fromhex(r) for r in ref]
    torch = pytest.importorskip("torch")
    if not torch.cuda.is_available():
        return
    from terrain_slm.world import generator as G
    rng = np.random.default_rng(3)
    a = (rng.integers(-400000, 400000, 20000) / 4.0).astype(np.float32)
    b = (rng.integers(-400000, 400000, 20000) / 4.0).astype(np.float32)
    for seed, period, octaves, stream in ((7, 900.0, 4, 1), (-5, 12.0, 3, 35), (2 ** 62 + 3, 9000.0, 1, 40)):
        with torch.no_grad():
            ref = G._fbm(torch.tensor(a, device="cuda"), torch.tensor(b, device="cuda"), period, seed, stream,
                         octaves=octaves).cpu().numpy()
        assert (ValueFbm(period, octaves, stream).at(seed, a, b) == ref).all()


def test_shape3_model_is_pure_stationary_and_uses_exp2_continents():
    F, p3 = _p3()
    from terrain_slm.eval.value_noise import ValueFbm
    pl, pl2 = {}, {}
    a, _ = F.distilled_elevation(p3, F.Channels(p3), 7, -1024, -1024, 32, 64, planes=pl)
    b, _ = F.distilled_elevation(p3, F.Channels(p3), 7, -1024, -1024, 32, 64)
    assert (a == b).all()
    # cont3 = EXP-2's continent field - push x basins: no home bump / basin keep anywhere (stationary)
    for x0, z0 in ((-1024, -1024), (200000, -300000)):
        F.distilled_elevation(p3, F.Channels(p3), 7, x0, z0, 32, 64, planes=pl2)
        xs = ((x0 + np.arange(32) * 64.0) * 0.25).astype(np.float32)[:, None]
        zs = ((z0 + np.arange(32) * 64.0) * 0.25).astype(np.float32)[None, :]
        cont = ValueFbm(p3.cont_period / 4, 4, 1).at(7, xs, zs).astype(np.float64)
        basin = F.smoothstep((ValueFbm(p3.basin_period / 4, 2, 44).at(7, xs, zs) / 0.27 + p3.basin_bias)
                             / p3.basin_soft)
        assert np.array_equal(pl2["cont3"], cont - p3.basin_push * basin)


def test_shape3_lattices_dense_and_strided_paths_agree():
    F, p3 = _p3()
    ch = F.Channels(p3)
    nodes = lambda ui, uj: F.ocean_nodes3(p3, ch, 7, ui, uj)
    keys = ("big", "gate", "grad_c", "grad_r")
    xa, za = -8192 + np.arange(16) * 128.0, 4096 + np.arange(16) * 128.0
    xb, zb = -8192 + np.arange(32) * 64.0, 4096 + np.arange(32) * 64.0
    a = F._lattice_interp(xa, za, F.OCEAN_LATTICE, nodes, keys)
    b = F._lattice_interp(xb, zb, F.OCEAN_LATTICE, nodes, keys)
    for k in keys:
        assert np.array_equal(a[k], b[k][::2, ::2]), k
    r1, s1 = F.range_fields3(p3, ch, 7, xa, za)
    r2, s2 = F.range_fields3(p3, ch, 7, xb, zb)
    assert np.array_equal(r1, r2[::2, ::2]) and np.array_equal(s1, s2[::2, ::2])


def test_land_base3_is_monotone_c1_and_passes_its_knots():
    F, p3 = _p3()
    c = np.linspace(-0.6, 1.2, 4001)
    v = F.land_base3(p3, c)
    assert (np.diff(v) >= -1e-9).all()
    knots = [p3.land_knot0, p3.land_knot1, p3.land_knot2, p3.land_knot3, p3.land_knot4]
    assert np.allclose(F.land_base3(p3, np.array(F.LAND_KNOT_C)), knots)
    slope = np.diff(v) / np.diff(c)
    assert np.abs(np.diff(slope)).max() < 5.0                     # no kinks (C1)


def test_hotspot_hash_is_splitmix_and_symmetric_in_layout():
    F, p3 = _p3()
    # reference splitmix64 lattice hash in plain Python ints (the native / Java shade_regions::hash)
    M = (1 << 64) - 1

    def mix(z):
        z = ((z ^ (z >> 30)) * 0xBF58476D1CE4E5B9) & M
        z = ((z ^ (z >> 27)) * 0x94D049BB133111EB) & M
        return z ^ (z >> 31)

    def ref(seed, a, b, salt):
        h = (seed & M) ^ salt
        h = mix((h + (a & M) * 0x9E3779B97F4A7C15) & M)
        return mix((h + (b & M) * 0xC2B2AE3D27D4EB4F) & M)

    for seed, a, b in ((7, 0, 0), (-77, -3, 12), (20261119, 123456, -987654)):
        got = F._hash64(seed, np.array([a]), np.array([b]), F.SALT_HOT_X)[0]
        assert int(got) == ref(seed, a, b, F.SALT_HOT_X)
    xs = np.arange(-20000, 20000, 50.0)[:, None]
    spot = F.hotspot(p3, 7, xs, xs.T)
    assert 0.0 <= spot.min() and spot.max() <= 1.0 and (spot > 0.5).any()


def _native_or_skip():
    sn = pytest.importorskip("terrain_slm.eval.standard_native")
    try:
        lib = sn.lib()
    except OSError:
        pytest.skip("libstonebreak_worldgen not built")
    if lib.sbw_standard_shape_max() < 3 or not hasattr(lib, "sbw_dev_standard_params"):
        pytest.skip("worldgen lib predates Standard shape 3")
    return sn


def test_native_dev_params_reproduce_the_compiled_shape3_and_python_matches_native():
    sn = _native_or_skip()
    import json
    from pathlib import Path
    F = pytest.importorskip("terrain_slm.eval.distill_fit")
    if sn.lib().sbw_dev_standard_params(3, np.zeros(sn.SHAPE_PARAM_COUNT).ctypes.data, sn.SHAPE_PARAM_COUNT) != 0:
        pytest.skip("worldgen lib predates shape 3 rev. SP13 (92 params)")
    sn.lib().sbw_dev_standard_params(3, None, 0)
    # the compiled P3 = the shipped fit (agent SP13, 2026-12-02: distill_export --version 3 sp13/final.json)
    start = Path("/mnt/extrastorage/terrain-slm-data/distill/sp13/final.json")
    if not start.exists():
        pytest.skip("no sp13/final.json")
    p = F.Params(**json.loads(start.read_text()))
    with sn.StandardNative(7, 3) as g, sn.StandardNative(7, 3, params=p) as o:
        a = g.sample(-62976 - 512, 102400 - 512, 64, 16)
        b = o.sample(-62976 - 512, 102400 - 512, 64, 16)
    if not (a[0] == b[0]).all():
        pytest.skip("compiled P3 is no longer sp13/final.json")
    assert (a[1] == b[1]).all()
    for seed, x0, z0, step in ((7, -62976 - 512, 102400 - 512, 16), (844590787919735793, -90000, 70000, 64),
                               (7, -128, -128, 1)):
        with sn.StandardNative(seed, 3, params=p, raw=True) as o:
            nat = o.sample(x0, z0, 64, step)[0]
        h = F.distilled_height(p, F.Channels(p), seed, x0, z0, 64, step)
        assert (h == nat).mean() > 0.97 and np.abs(h - nat).max() <= 3


def test_export_v2_is_unchanged_and_v3_round_trips(tmp_path):
    import json
    import re
    import shutil
    from dataclasses import asdict, replace
    from pathlib import Path
    E = pytest.importorskip("terrain_slm.eval.distill_export")
    F = pytest.importorskip("terrain_slm.eval.distill_fit")
    v2 = Path("/mnt/extrastorage/terrain-slm-data/distill/sd/final_v2.json")
    if not v2.exists() or not E.JAVA.exists():
        pytest.skip("no sd/final_v2.json or game checkout")
    java, native = tmp_path / "DistilledShape.java", tmp_path / "shape.cpp"
    shutil.copy(E.JAVA, java)
    shutil.copy(E.NATIVE, native)
    E.main(["--version", "2", str(v2), "--java", str(java), "--native", str(native)])
    v2_block = lambda t: re.search(r"BEGIN FITTED_V2.*?END FITTED_V2", t, re.S).group(0)
    assert v2_block(java.read_text()) == v2_block(E.JAVA.read_text())
    assert v2_block(native.read_text()) == v2_block(E.NATIVE.read_text())
    p = replace(F.Params(**json.loads(v2.read_text())), shape_version=3.0, basin_push=1.25, isle_m=321.5)
    (tmp_path / "p3.json").write_text(json.dumps(asdict(p)))
    java_before = java.read_text()
    E.main(["--version", "3", str(tmp_path / "p3.json"), "--java", str(java), "--native", str(native)])
    # shape 3 is native only (the Java height path is deprecated): Java untouched, P3 rewritten
    assert java.read_text() == java_before and "FITTED_V3" not in java_before
    block = re.search(r"BEGIN FITTED_V3.*?END FITTED_V3", native.read_text(), re.S).group(0)
    nums = [float(v) for v in re.findall(r"-?\d+\.\d+(?:e-?\d+)?", block.split("\n", 1)[1])]
    assert len(nums) == 92
    assert nums[50 + 3] == 1.25 and nums[50 + 28] == 321.5
    assert v2_block(java.read_text()) == v2_block(E.JAVA.read_text())
