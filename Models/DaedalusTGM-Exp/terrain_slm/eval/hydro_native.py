"""Standard shape 3's hydro lattice (rivers + lakes, native hydro.cpp) from Python, via ctypes (agent SP2, 2026-12-02).

    from terrain_slm.eval.hydro_native import HydroGen
    with HydroGen(seed=7) as g:                       # compiled knobs (hydro.cpp HYDRO_P)
        p = g.sample(x0, z0, n, step)                 # dict of (n, n) planes [ix, iz]: height, water, biome, flow, dist
        r = g.region(0, 0)                            # one region's stored cells (flags, acc, water, node height)
    with HydroGen(seed=7, hydro=vals) as g:           # candidate knobs (HYDRO_PARAM_COUNT doubles, HydroParams order)

The library is `STONEBREAK_WORLDGEN_PATH` or stonebreak-game/native/build/release (standard_native._lib_path). The
dev entry points (`sbw_dev_hydro_*`) are tooling only: the game never calls them. `sample(..., hydro=False)` gives the
same generator's columns without the lattice (the shape probe's own heights: the "before" of every comparison).
"""
from __future__ import annotations

import ctypes
from dataclasses import dataclass, fields

import numpy as np

from terrain_slm.eval import standard_native as SN

PARAM_NAMES = ("threshold", "runoff_base", "runoff_moist", "hw_base", "hw_log", "hw_min", "hw_max", "depth_base",
               "depth_log", "depth_min", "depth_max", "bank_drop", "valley_reach", "valley_strength", "valley0",
               "valley8", "valley32", "valley128", "levee", "ocean_grow", "lake_depth_m0", "lake_depth_slope", "jitter",
               "valley_max_cut", "margin_cells")
_HLOCK = __import__("threading").Lock()   # sbw_dev_hydro_params is process-wide: set + create + bind under one lock
FLAG = {"river": 1, "sub": 2, "ocean": 4, "source": 8, "boundary": 16, "lake": 32}


def lib():
    L = SN.lib()
    if not hasattr(L, "_hydro_bound"):
        if not hasattr(L, "sbw_dev_hydro_sample"):
            raise RuntimeError(f"{SN._lib_path()} has no hydro lattice (sbw_dev_hydro_*)")
        L.sbw_dev_hydro_params.restype = ctypes.c_int32
        L.sbw_dev_hydro_params.argtypes = [ctypes.c_void_p, ctypes.c_int32]
        L.sbw_dev_hydro_defaults.restype = ctypes.c_int32
        L.sbw_dev_hydro_defaults.argtypes = [ctypes.c_void_p]
        L.sbw_dev_hydro_bind.restype = ctypes.c_int32
        L.sbw_dev_hydro_bind.argtypes = [ctypes.c_void_p]
        L.sbw_dev_hydro_sample.restype = ctypes.c_int32
        L.sbw_dev_hydro_sample.argtypes = [ctypes.c_void_p, ctypes.c_int64, ctypes.c_int64, ctypes.c_int32,
                                           ctypes.c_int32, ctypes.c_int32] + [ctypes.c_void_p] * 6
        L.sbw_dev_hydro_region.restype = ctypes.c_int32
        L.sbw_dev_hydro_region.argtypes = [ctypes.c_void_p, ctypes.c_int64, ctypes.c_int64] + [ctypes.c_void_p] * 5
        L._hydro_bound = True
    return L


def defaults() -> np.ndarray:
    n = len(PARAM_NAMES)
    out = np.zeros(n, np.float64)
    if lib().sbw_dev_hydro_defaults(out.ctypes.data) != n:
        raise RuntimeError("HydroParams count differs from PARAM_NAMES")
    return out


def params_dict(v: np.ndarray) -> dict:
    return {k: float(x) for k, x in zip(PARAM_NAMES, v)}


def params_vec(d: dict, base: np.ndarray | None = None) -> np.ndarray:
    v = defaults() if base is None else np.array(base, np.float64)
    for k, x in d.items():
        v[PARAM_NAMES.index(k)] = float(x)
    return v


class HydroGen(SN.StandardNative):
    """A native Standard generator (shape 3 by default) whose hydro lattice is bound at creation with `hydro` knobs."""

    def __init__(self, seed: int, shape: int = 3, hm: float = 60.0, params=None, hydro=None, raw: bool = False):
        L = lib()
        with _HLOCK:   # (not SN._LOCK: StandardNative.__init__ takes that one itself)
            if hydro is not None:
                v = np.ascontiguousarray(hydro, np.float64)
                if L.sbw_dev_hydro_params(v.ctypes.data, len(v)) != 0:
                    raise RuntimeError("sbw_dev_hydro_params refused the values")
            try:
                super().__init__(seed, shape, hm, params, raw=raw)
                if shape >= 3:
                    L.sbw_dev_hydro_bind(self.g)
            finally:
                if hydro is not None:
                    L.sbw_dev_hydro_params(None, 0)
        self.hydro = None if hydro is None else np.array(hydro, np.float64)

    def sample(self, x0: int, z0: int, n: int, step: int, hydro: bool = True, info: bool = True) -> dict:
        """(n, n) planes [ix, iz] at (x0 + ix*step, z0 + iz*step): height, water (-1 = dry), biome (names), flow (D8
        octant, -1 none), dist (blocks to the nearest river curve, -1 none within reach), flags (the cell's)."""
        L = lib()
        h = np.empty(n * n, np.int32)
        w = np.empty(n * n, np.int32)
        b = np.empty(n * n, np.int32)
        f = np.empty(n * n, np.int32)
        d = np.empty(n * n, np.float32) if info else None
        fl = np.empty(n * n, np.uint8) if info else None
        rc = L.sbw_dev_hydro_sample(self.g, x0, z0, n, step, 1 if hydro else 0, h.ctypes.data, w.ctypes.data,
                                    b.ctypes.data, f.ctypes.data, d.ctypes.data if info else None,
                                    fl.ctypes.data if info else None)
        if rc != 0:
            raise RuntimeError(f"sbw_dev_hydro_sample: {L.sbw_last_error().decode()}")
        names = np.array(SN.BIOMES, dtype="U16")[np.clip(b, 0, len(SN.BIOMES) - 1)]
        out = {"height": h.reshape(n, n), "water": np.where(w == SN.NO_WATER, -1, w).reshape(n, n),
               "biome": names.reshape(n, n), "flow": f.reshape(n, n)}
        if info:
            out["dist"] = d.reshape(n, n)
            out["flags"] = fl.reshape(n, n)
        return out

    def region(self, ri: int, rj: int) -> dict:
        L = lib()
        info = np.zeros(8)
        if L.sbw_dev_hydro_region(self.g, ri, rj, info.ctypes.data, None, None, None, None) != 0:
            raise RuntimeError("sbw_dev_hydro_region failed")
        s = int(info[0])
        fl = np.empty(s * s, np.uint8)
        acc = np.empty(s * s, np.float32)
        wat = np.empty(s * s, np.int32)
        nh = np.empty(s * s, np.int32)
        L.sbw_dev_hydro_region(self.g, ri, rj, info.ctypes.data, fl.ctypes.data, acc.ctypes.data, wat.ctypes.data,
                               nh.ctypes.data)
        # stored row-major z then x -> [ix, iz] like the sample planes
        t = lambda a: a.reshape(s, s).T.copy()
        return {"side": s, "c0i": int(info[1]), "c0j": int(info[2]), "cell": int(info[3]), "boundary": int(info[4]),
                "build_ms": float(info[5]), "probe_ms": float(info[6]), "bytes": int(info[7]),
                "flags": t(fl), "acc": t(acc), "water8": t(wat), "node_h": t(nh)}
