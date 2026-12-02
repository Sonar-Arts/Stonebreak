"""The game's REAL Standard generator (libstonebreak_worldgen) from Python, via ctypes (agent S3, 2026-12-01).

    from terrain_slm.eval.standard_native import StandardNative
    with StandardNative(seed=7, shape=3) as g:              # compiled constants (P3 = DistilledShape.FITTED_V3)
        h, w = g.sample(-4096, -4096, 256, 32)                # (256, 256) heights / water ([ix, iz]), point samples
    with StandardNative(seed=7, shape=3, params=p) as g:    # candidate knobs (distill_fit.Params, shape_version 3)
        ...

The library is `STONEBREAK_WORLDGEN_PATH` or stonebreak-game/native/build/release. Candidate knobs go through
`sbw_dev_standard_params` (distillation tooling only): they apply to generators created while they are set, so a fit
can score the shipped generator itself - bit-exact, any stride, much faster than the numpy model at world scale.
`sample` = sbw_sample_columns: stride 1 reads base tiles, larger strides FastLOD's point samples (equal to the tiles,
pinned by worldgen_standard_shape). Raw heights (no carving); water = SBW_NO_WATER (int32 min) on dry columns.
"""
from __future__ import annotations

import ctypes
import os
import threading
from dataclasses import fields
from pathlib import Path

import numpy as np

from terrain_slm.paths import MODELS_DIR

NO_WATER = -(1 << 31)
CONFIG_SIZE = 376
SBW_KIND_STANDARD = 0
SBW_FLAG_SEA_FLOOR, SBW_FLAG_BOULDERS, SBW_FLAG_LAND_SURFACE, SBW_FLAG_VEGETATION = 0x10, 0x20, 0x40, 0x80
BIOMES = ("PLAINS", "DESERT", "RED_SAND_DESERT", "SNOWY_PLAINS", "TUNDRA", "TAIGA", "STONY_PEAKS", "BEACH",
          "ICE_FIELDS", "BADLANDS", "MEADOW", "OCEAN", "SWAMP", "SHADE")
SHAPE_PARAM_COUNT = 92


def _lib_path() -> Path:
    env = os.getenv("STONEBREAK_WORLDGEN_PATH")
    if env:
        return Path(env)
    return MODELS_DIR.parent / "stonebreak-game/native/build/release/libstonebreak_worldgen.so"


class _ColumnInfo(ctypes.Structure):
    _fields_ = [("height", ctypes.c_int32), ("carved_height", ctypes.c_int32), ("water_level", ctypes.c_int32),
                ("biome", ctypes.c_int32), ("surface_block", ctypes.c_int32), ("pool_depth", ctypes.c_int32),
                ("tree", ctypes.c_int32), ("top", ctypes.c_int32), ("temperature", ctypes.c_float),
                ("moisture", ctypes.c_float)]


_LIB = None
_LOCK = threading.Lock()   # sbw_dev_standard_params is process-wide: set + create under one lock


def lib():
    global _LIB
    if _LIB is None:
        L = ctypes.CDLL(str(_lib_path()))
        L.sbw_config_defaults.argtypes = [ctypes.c_void_p]
        L.sbw_cv_generator_create.restype = ctypes.c_void_p
        L.sbw_cv_generator_create.argtypes = [ctypes.c_void_p]
        L.sbw_cv_generator_destroy.argtypes = [ctypes.c_void_p]
        L.sbw_last_error.restype = ctypes.c_char_p
        L.sbw_standard_shape_max.restype = ctypes.c_int32
        L.sbw_config_size.restype = ctypes.c_int32
        L.sbw_sample_columns.restype = ctypes.c_int32
        L.sbw_sample_columns.argtypes = [ctypes.c_void_p, ctypes.c_int64, ctypes.c_int64, ctypes.c_int32,
                                         ctypes.c_int32, ctypes.c_uint32, ctypes.c_void_p, ctypes.c_void_p,
                                         ctypes.c_void_p, ctypes.c_void_p]
        L.sbw_query_column.restype = ctypes.c_int32
        L.sbw_query_column.argtypes = [ctypes.c_void_p, ctypes.c_int64, ctypes.c_int64, ctypes.POINTER(_ColumnInfo)]
        if hasattr(L, "sbw_dev_standard_params"):
            L.sbw_dev_standard_params.restype = ctypes.c_int32
            L.sbw_dev_standard_params.argtypes = [ctypes.c_int32, ctypes.c_void_p, ctypes.c_int32]
        _LIB = L
    return _LIB


def native_values(p) -> np.ndarray:
    """distill_fit.Params -> the 92 doubles of native ShapeParams (Java record order: every field but shape_version;
    the valley exponent snapped as the game evaluates it)."""
    vals = []
    for f in fields(p):
        if f.name == "shape_version":
            continue
        v = float(getattr(p, f.name))
        if f.name == "valley_power":
            v = min((0.5, 1.0, 1.5, 2.0), key=lambda c: abs(c - v))
        vals.append(v)
    if len(vals) != SHAPE_PARAM_COUNT:
        raise ValueError(f"{len(vals)} params, native ShapeParams has {SHAPE_PARAM_COUNT}")
    return np.ascontiguousarray(vals, np.float64)


class StandardNative:
    """One native Standard generator (1:4 = hm 60, 1:2 = hm 30)."""

    def __init__(self, seed: int, shape: int = 3, hm: float = 60.0, params=None, cache_columns: int = 0,
                 raw: bool = False):
        """`raw`: no surface feature passes (sea floor / land surface / boulders / vegetation): the same heights, faster
        point samples (the land-surface pass reads 4 more columns per sample) - for height-only measurements."""
        L = lib()
        if L.sbw_standard_shape_max() < shape:
            raise RuntimeError(f"{_lib_path()} generates Standard shapes up to {L.sbw_standard_shape_max()}")
        if L.sbw_config_size() != CONFIG_SIZE:
            raise RuntimeError(f"sbw_gen_config is {L.sbw_config_size()} bytes, this binding writes {CONFIG_SIZE}")
        cfg = (ctypes.c_uint8 * CONFIG_SIZE)()
        L.sbw_config_defaults(cfg)
        buf = memoryview(cfg).cast("B")
        np_cfg = np.frombuffer(buf, np.uint8)
        np_cfg[8:16] = np.frombuffer(np.int64(seed).tobytes(), np.uint8)
        k = hm / 60.0
        np_cfg[40:48] = np.frombuffer(np.float64(hm).tobytes(), np.uint8)
        if shape >= 2:
            rates = np.array([32.0, 16.0 * k, 24.0 * k, 38.0 * k])
            knots = np.array([600.0, 2000.0, 10.0, 150.0, 300.0])
        else:
            rates = np.array([48.0 * k, 16.0 * k, 24.0 * k, 38.0 * k])
            knots = np.array([600.0, 2000.0, 60.0, 150.0, 300.0])
        np_cfg[48:80] = np.frombuffer(rates.astype(np.float64).tobytes(), np.uint8)
        np_cfg[80:120] = np.frombuffer(knots.astype(np.float64).tobytes(), np.uint8)
        flags = int(np.frombuffer(np_cfg[36:40].tobytes(), np.uint32)[0])
        if raw:
            flags = 0                                   # heights only (distill_ocean.NativeStandard does the same)
        elif shape >= 2:
            flags |= SBW_FLAG_SEA_FLOOR | SBW_FLAG_LAND_SURFACE | SBW_FLAG_BOULDERS | SBW_FLAG_VEGETATION
        np_cfg[36:40] = np.frombuffer(np.uint32(flags).tobytes(), np.uint8)
        np_cfg[132:144] = np.frombuffer(np.array([0, 1, 2], np.int32).tobytes(), np.uint8)   # water/state/snow layers
        if cache_columns:
            np_cfg[160:164] = np.frombuffer(np.int32(cache_columns).tobytes(), np.uint8)
        np_cfg[238:240] = np.frombuffer(np.uint16(shape).tobytes(), np.uint8)
        np_cfg[240:368] = np.frombuffer(np.arange(64, dtype=np.uint16).tobytes(), np.uint8)       # ids = sbw_block
        with _LOCK:
            if params is not None:
                if not hasattr(L, "sbw_dev_standard_params"):
                    raise RuntimeError("library predates sbw_dev_standard_params")
                vals = native_values(params)
                if L.sbw_dev_standard_params(shape, vals.ctypes.data, len(vals)) != 0:
                    raise RuntimeError("sbw_dev_standard_params refused the values")
            try:
                self.g = L.sbw_cv_generator_create(cfg)
            finally:
                if params is not None:
                    L.sbw_dev_standard_params(shape, None, 0)
        if not self.g:
            raise RuntimeError(f"sbw_cv_generator_create: {L.sbw_last_error().decode()}")
        self.seed, self.shape, self.hm = seed, shape, hm

    def close(self):
        if getattr(self, "g", None):
            lib().sbw_cv_generator_destroy(self.g)
            self.g = None

    def __enter__(self):
        return self

    def __exit__(self, *exc):
        self.close()

    def __del__(self):
        self.close()

    def sample(self, x0: int, z0: int, n: int, stride: int, surface: bool = False):
        """(heights, water[, surface]) as (n, n) int32 arrays [ix, iz] at (x0 + ix*stride, z0 + iz*stride)."""
        h = np.empty(n * n, np.int32)
        w = np.empty(n * n, np.int32)
        s = np.empty(n * n, np.uint16) if surface else None
        rc = lib().sbw_sample_columns(self.g, x0, z0, n, stride, 0, h.ctypes.data, w.ctypes.data,
                                      s.ctypes.data if surface else None, None)
        if rc != 0:
            raise RuntimeError(f"sbw_sample_columns {rc}: {lib().sbw_last_error().decode()}")
        out = (h.reshape(n, n), w.reshape(n, n))
        return out + (s.reshape(n, n),) if surface else out

    def query(self, x: int, z: int) -> dict:
        """One column (sbw_query_column: carved height, water, biome name, climate)."""
        info = _ColumnInfo()
        if lib().sbw_query_column(self.g, x, z, ctypes.byref(info)) != 0:
            raise RuntimeError(lib().sbw_last_error().decode())
        return {"height": info.height, "carved": info.carved_height, "water": info.water_level,
                "biome": BIOMES[info.biome] if 0 <= info.biome < len(BIOMES) else info.biome,
                "temperature": info.temperature, "moisture": info.moisture}


def height_fn(params=None, shape: int = 3, hm: float = 60.0, keep: int = 4):
    """`height_fn(seed, x0, z0, n, step) -> (n, n) int32 heights` of the native generator with `params` (None = the
    compiled constants): the callable distill_ocean.measure_generator takes. Keeps the last `keep` seeds' generators
    (their caches make neighbouring requests cheap). Use one per worker process."""
    gens: dict[int, StandardNative] = {}

    def fn(seed: int, x0: int, z0: int, n: int, step: int):
        g = gens.get(seed)
        if g is None:
            if len(gens) >= keep:
                gens.pop(next(iter(gens))).close()
            g = gens[seed] = StandardNative(seed, shape, hm, params)
        return g.sample(x0, z0, n, step)[0]

    return fn
