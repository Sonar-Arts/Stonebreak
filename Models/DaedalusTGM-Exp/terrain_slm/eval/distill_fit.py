"""Distillation fit: retune a Daedalus-shaped noise formula for the Standard generator against DaedalusTGM-Exp.

    python -m terrain_slm.eval.distill_fit --target /mnt/extrastorage/terrain-slm-data/distill/v4 \
        --out reports/distill --iters 400

The candidate (`distilled_height`) is DaedalusTGM-Exp's own procedural control layer
(world/generator.py `procedural_controls_torch`: continents with a home bump, mountain ranges along
the zero lines of a domain-warped field, spurs inside the range body, rise and fall along the chain,
lowland hill provinces), written in BLOCK coordinates over the game's real FastNoise2
(`cenda_noise`), plus a roughness-scaled surrogate for what the learned stages add (V valleys on
the zero lines of an fbm, fine texture) and the game's metres -> blocks height curve. The fit
moves its knobs until `distill_stats.distance` to the Daedalus sample is smallest.

Domain warp is evaluated on a globally anchored lattice (`WARP_LATTICE` blocks) and B-spline
interpolated, so every column stays a pure function of its position (Java and C++ can reproduce it
bit for bit with single-point fills), with no position-array API needed from Cenda.

Standard shape 3 (`--version 3`; rev. SP13 2026-12-02, `distilled_elevation3`): DaedalusTGM-Exp-2's own VALUE-noise
fields (value_noise.py, bit-exact with EXP-2 and native valuenoise.hpp) for continents, basins, ranges and the ocean
layer (world/controls2.py: abyssal stage, ocean tectonics, coast provinces, hotspots), stationary (no origin-centred
term), the land base a monotone spline of cont3; the slow tectonic terms come from a globally anchored OCEAN_LATTICE
(`ocean_nodes3` / `_lattice_interp`, B-spline like the warp lattice). The model matches the native generator to
~99.8 % of columns (max 2 blocks: FastNoise float bits at block edges, the pit-puddle fill). For world-scale samples use `terrain_slm.eval.standard_native` (the real generator via ctypes, candidate
knobs through `sbw_dev_standard_params`): this model's warp lattice is a dense box, too big for sparse strides.
"""
from __future__ import annotations

import argparse
import json
import math
import time
from dataclasses import asdict, dataclass, fields, replace
from pathlib import Path

import numpy as np
from scipy import optimize

from terrain_slm.eval import distill_stats as DS
from terrain_slm.eval.cenda_noise import Fbm
from terrain_slm.world.world_config import WorldConfig

WARP_LATTICE = 16
EXACT_WARP = False   # True = the single-point path Java/C++ use (slow in Python); False = fit-speed interpolation
CURVE = WorldConfig.GAME.curve()


def _game_curve(version: int):
    """The 1:4 game curve of a Standard shape version: v1 = the original (ocean 48 m per block to the shore), v2 = the
    height-curve v2 sea bands (shallows 4 / shelf 6 / deep 32 m per block, 2026-11-19), in the cubic column."""
    from terrain_slm.eval.distill_sample import game_world
    return game_world("1:4", 2 if version >= 2 else 1).curve()


CURVES = {1: _game_curve(1), 2: _game_curve(2)}
CURVES[3] = CURVES[2]          # shape 3 keeps shape 2's height curve (v2 sea bands, table from -11 km)
Y_LO, Y_HI = -383, 639        # the native clamp: [min_y + 1, max_y - 1]


@dataclass(frozen=True)
class Params:
    # continents (Daedalus: fbm 900 cells = 3600 blocks, 4 octaves; land = smoothstep((c + 0.35) / 0.2))
    cont_period: float = 3600.0
    cont_offset: float = 0.35
    cont_width: float = 0.20
    home_radius: float = 600.0
    home_amp: float = 0.7
    # ranges (560 cells = 2240 blocks; warp 60 cells over 400-cell fields)
    range_period: float = 2240.0
    warp_period: float = 1600.0
    warp_amp: float = 240.0
    spine_width: float = 0.5
    spur_period: float = 520.0
    along_period: float = 3600.0
    along_bias: float = 0.2
    spine_m: float = 2800.0
    spur_m: float = 900.0
    foot_m: float = 500.0
    # lowland
    hills_period: float = 280.0
    hilly_period: float = 1400.0
    hill_bias: float = 0.8
    hill_softness: float = 2.4
    hill_plains_m: float = 100.0
    hill_country_m: float = 360.0
    land_base_m: float = 600.0
    sea_floor_m: float = -300.0
    # learned-relief surrogate
    rough_floor: float = 0.14
    rough_hill: float = 0.55
    valley_period: float = 600.0
    valley_m: float = 600.0          # at rough = 1
    valley_power: float = 1.0        # |v|^k: < 1 = narrow V floors between broad shoulders, > 1 = rounded bottoms
    texture_period: float = 48.0
    texture_m: float = 40.0          # at rough = 1
    texture_floor_m: float = 4.0     # at rough = 0
    # block-space fuzz (the old DETAIL_AMPLITUDE)
    detail_blocks: float = 1.0
    # summit soft cap (generator.soft_cap_peaks: 4300 / 850 m)
    peak_knee_m: float = 4300.0
    peak_span_m: float = 850.0
    # ---- Standard shape v2 (2026-11-19, distilled from DaedalusTGM-Exp-2): ignored unless shape_version >= 2 ----
    shape_version: float = 1.0
    # open ocean: the sea floor drops from sea_floor_m (the shelf) by abyss_m once the continent field is
    # shelf_width below the coast, over abyss_width (EXP-2: shelf, slope, abyssal plain)
    shelf_width: float = 0.05
    abyss_width: float = 0.2
    abyss_m: float = 0.0
    # landform provinces in the lowland (EXP-2 controls2.landforms): rolling hills everywhere in a province, plus
    # mesa country (smoothstep levels joined by scarps) where the style field says so
    prov_period: float = 2400.0
    prov_bias: float = 0.0
    roll_period: float = 300.0
    roll_m: float = 0.0
    mesa_period: float = 160.0
    mesa_level: float = 0.3
    mesa_m: float = 0.0
    style_period: float = 4000.0
    style_bias: float = 0.0
    # dendritic tributaries: a finer valley field cut only near the main valleys (branches, not orange peel)
    trib_period: float = 150.0
    trib_m: float = 0.0
    trib_reach: float = 0.25
    # landform provinces are also the rugged country: their fine relief (valleys, texture) is raised by prov_rough,
    # so the lowland splits into flat plains and rugged hills (EXP-2's lowland block mix is bimodal)
    prov_rough: float = 0.0
    # ---- Standard shape v3 (2026-12-01): DaedalusTGM-Exp-2's ocean layer (world/controls2.py), ignored unless
    # shape_version >= 3. Defaults = the EXP-2 constants converted to Standard (1 EXP-2 cell = 4 shape blocks at 1:4;
    # EXP-2's 2-octave noise / 0.27 has std 1.25, so its biases / softness are divided by 1.25 into std units).
    # ocean basins (BASIN_*): cont3 = cont - push * ss((n / std + bias) / soft) * (1 - bell(r^2 / 2 home^2))
    basin_period: float = 40000.0       # BASIN_PERIOD_CELLS 10,000
    basin_bias: float = 0.04            # BASIN_BIAS 0.05 / 1.25
    basin_soft: float = 0.28            # BASIN_SOFT 0.35 / 1.25
    basin_push: float = 1.6             # BASIN_PUSH
    basin_home: float = 18000.0         # BASIN_HOME_KEEP_CELLS 4,500
    # land3 = ss((cont3 + cont_offset) / coast_width): the coast rule of shape 3 (EXP-2: 0.2 on its field; the start
    # json takes shape 2's fitted cont_width so coasts outside the basins start where shape 2 has them)
    coast_width: float = 0.2
    # the abyssal plain: a second floor stage keyed on cont3, EXP-2's `deep` = ss((-(c + 0.35) - 0.1) / 0.4) in
    # Standard's field units (ABYSS_CONTINENT -0.45 / -0.85); -3250 m on top of shape 2's -950 m = ABYSS_M -4200 m
    abyss2_start: float = 0.1
    abyss2_width: float = 0.4
    abyss2_m: float = -3250.0
    # ocean tectonics (ocean_tectonics): big-ocean ring gate, trenches, ridges + rift, abyssal hills, slope canyons
    big_radius: float = 1000.0          # BIG_OCEAN_RADIUS_CELLS 250
    trench_level: float = 0.35          # TRENCH_LEVEL -0.7: -(c + 0.35) = 0.35 field units below the coast
    trench_m: float = 5500.0            # TRENCH_M
    trench_sigma: float = 220.0         # TRENCH_SIGMA_CELLS 55
    trench_period: float = 12000.0      # TRENCH_PERIOD_CELLS 3,000 (margin provinces; polarity field at 2x)
    trench_bias: float = -0.28          # TRENCH_BIAS -0.35 / 1.25 (softness 0.5 / 1.25 = 0.4, fixed)
    ridge_period: float = 36000.0       # RIDGE_PERIOD_CELLS 9,000 (1 octave)
    ridge_m: float = 2200.0             # RIDGE_M
    ridge_sigma: float = 640.0          # RIDGE_SIGMA_CELLS 160
    rift_m: float = 900.0               # RIFT_M
    rift_sigma: float = 48.0            # RIFT_SIGMA_CELLS 12
    ohills_m: float = 220.0             # HILLS_M (abyssal hills)
    ohills_period: float = 56.0         # HILLS_PERIOD_CELLS 14
    canyon_m: float = 600.0             # CANYON_M
    canyon_period: float = 280.0        # CANYON_PERIOD_CELLS 70
    canyon_width: float = 0.30          # CANYON_WIDTH
    # coast-complexity provinces (COAST_* / ISLAND_* / SKERRY_*): island noise in a band around sea level
    coast_period: float = 2000.0        # COAST_PERIOD_CELLS 500
    coast_bias: float = -0.6            # COAST_SHARE_BIAS (3 octaves: EXP-2's std 0.30 is right; softness 0.8 fixed)
    coast_band_m: float = 450.0         # COAST_BAND_M
    isle_m: float = 650.0               # ISLAND_M
    isle_period: float = 160.0          # ISLAND_PERIOD_CELLS 40
    skerry_period: float = 48.0         # SKERRY_PERIOD_CELLS 12
    # hotspots (hotspots / VOLCANO_*): jittered lattice, cones rising from the floor they stand on
    hotspot_period: float = 1200.0      # HOTSPOT_PERIOD_CELLS 300
    hotspot_chance: float = 0.12        # HOTSPOT_CHANCE
    volcano_radius: float = 180.0       # VOLCANO_RADIUS_CELLS 45 (also the cone jitter noise period)
    volcano_m: float = 2600.0           # VOLCANO_M
    volcano_rise_m: float = 4500.0      # VOLCANO_RISE_M
    # ---- shape 3 rev. SP13 (2026-12-02): EXP-2's VALUE-noise fields (value_noise.py; cont / basin / along / range /
    # spur / warp / ocean-layer channels at EXP-2 streams, periods = these knobs / 4 cells), STATIONARY (no home bump,
    # no basin keep, no hilly home floor), the land base as a monotone cubic spline of cont3 (knots at LAND_KNOT_C) and
    # the pointwise lake threshold (sub-sea + land3 >= lake_land = lake). Biases / softnesses are in EXP-2's units
    # (2-octave fields / 0.27, 3-octave / 0.30).
    land_knot0: float = 220.6
    land_knot1: float = 302.4
    land_knot2: float = 384.1
    land_knot3: float = 486.2
    land_knot4: float = 629.2
    lake_land: float = 0.999


# Bounds for the optimiser, (lo, hi) per field, log-scaled when both are > 0 and span > 4x.
BOUNDS = {
    "cont_period": (1500, 9000), "cont_offset": (0.0, 0.7), "cont_width": (0.05, 0.6),
    "range_period": (900, 6000), "warp_period": (400, 4000), "warp_amp": (0, 600),
    "spine_width": (0.2, 1.2), "spur_period": (200, 1600), "along_period": (1200, 9000),
    "along_bias": (-0.8, 1.0), "spine_m": (800, 4500), "spur_m": (0, 2500), "foot_m": (0, 1500),
    "hills_period": (80, 1000), "hilly_period": (500, 4000), "hill_bias": (-0.5, 2.0),
    "hill_softness": (0.8, 5.0), "hill_plains_m": (0, 300), "hill_country_m": (50, 900),
    "land_base_m": (100, 1200), "sea_floor_m": (-900, -50),
    "rough_floor": (0.0, 0.5), "rough_hill": (0.0, 1.0), "valley_period": (150, 2500),
    "valley_m": (0, 1500), "valley_power": (0.4, 2.5), "texture_period": (12, 200), "texture_m": (0, 150), "texture_floor_m": (0, 30),
    "detail_blocks": (0, 3), "peak_knee_m": (2000, 4800), "peak_span_m": (200, 1500),
}
# Standard shape v2 knobs (fit with --version 2; sea_floor_m may now reach the abyss's shelf break)
BOUNDS_V2 = {
    "shelf_width": (0.0, 0.4), "abyss_width": (0.02, 0.8), "abyss_m": (-4500, 0),
    "prov_period": (600, 9000), "prov_bias": (-1.5, 1.5), "roll_period": (60, 1200), "roll_m": (0, 300),
    "mesa_period": (60, 1200), "mesa_level": (-0.8, 0.8), "mesa_m": (0, 250),
    "style_period": (1000, 12000), "style_bias": (-1.5, 1.5),
    "trib_period": (40, 600), "trib_m": (0, 600), "trib_reach": (0.05, 1.0), "prov_rough": (0.0, 1.0),
}
# Standard shape v3 knobs (the EXP-2 ocean layer; fit with --version 3, which fits only these by default)
BOUNDS_V3 = {
    "basin_period": (15000, 120000), "basin_bias": (-1.5, 1.5), "basin_soft": (0.08, 1.0), "basin_push": (0.0, 3.0),
    "basin_home": (4000, 60000), "coast_width": (0.04, 0.4),
    "abyss2_start": (-0.2, 1.0), "abyss2_width": (0.05, 1.0), "abyss2_m": (-5000, 0),
    "big_radius": (300, 4000), "trench_level": (0.1, 1.0), "trench_m": (0, 7000), "trench_sigma": (60, 800),
    "trench_period": (3000, 48000), "trench_bias": (-1.5, 1.5),
    "ridge_period": (8000, 120000), "ridge_m": (0, 3500), "ridge_sigma": (150, 2500), "rift_m": (0, 1500),
    "rift_sigma": (12, 200), "ohills_m": (0, 600), "ohills_period": (20, 240),
    "canyon_m": (0, 1200), "canyon_period": (80, 1200), "canyon_width": (0.08, 0.8),
    "coast_period": (500, 8000), "coast_bias": (-2.0, 1.0), "coast_band_m": (100, 1500), "isle_m": (0, 1500),
    "isle_period": (40, 640), "skerry_period": (16, 200),
    "hotspot_period": (400, 5000), "hotspot_chance": (0.0, 0.5), "volcano_radius": (60, 600), "volcano_m": (0, 4000),
    "volcano_rise_m": (0, 7000),
}

# Shape 3 rev. SP13 knobs: phase 1 (continents + coast + land base + ocean / lake) and phase 3 (ranges)
BOUNDS_V3B = {
    "cont_offset": (0.0, 0.6), "coast_width": (0.05, 0.5),
    "land_knot0": (-150.0, 600.0), "land_knot1": (-100.0, 700.0), "land_knot2": (0.0, 900.0),
    "land_knot3": (0.0, 1200.0), "land_knot4": (0.0, 1600.0),
    "basin_bias": (-1.0, 1.0), "basin_soft": (0.1, 1.2), "basin_push": (0.3, 3.0), "basin_period": (15000, 120000),
    "abyss2_start": (-0.2, 1.0), "abyss2_width": (0.05, 1.0), "trench_level": (0.1, 1.2),
    "coast_bias": (-2.0, 1.0), "coast_band_m": (100, 1500), "isle_m": (0, 1500), "hotspot_chance": (0.0, 0.5),
    "cont_period": (1800, 7200), "lake_land": (0.3, 1.0),
    "spine_width": (0.2, 1.2), "spine_m": (800, 4500), "spur_m": (0, 2500), "foot_m": (0, 1500),
    "along_bias": (-0.8, 1.0), "warp_amp": (0, 600), "range_period": (1200, 6000), "spur_period": (200, 1600),
    "along_period": (1800, 9000),
}
LAND_KNOT_C = (-0.3, -0.1, 0.1, 0.35, 0.7)   # native shape.cpp LAND_KNOT_C
VSTD2, VSTD3 = 0.27, 0.30                   # EXP-2 generator._FBM2_STD / _FBM3_STD
TRENCH_SOFT3 = 0.5
# value-noise channels (native shape.cpp VCh): name -> (period field, period factor, octaves, EXP-2 stream)
V_CHANNELS = {
    "cont": ("cont_period", 1.0, 4, 1), "basin": ("basin_period", 1.0, 2, 44), "along": ("along_period", 1.0, 2, 7),
    "ridge": ("ridge_period", 1.0, 1, 40), "ohills": ("ohills_period", 1.0, 3, 41),
    "canyon": ("canyon_period", 1.0, 3, 42), "coast": ("coast_period", 1.0, 3, 33), "isle": ("isle_period", 1.0, 3, 34),
    "skerry": ("skerry_period", 1.0, 3, 35), "vjit": ("volcano_radius", 1.0, 3, 37),
    "margin": ("trench_period", 1.0, 2, 39), "polx": ("trench_period", 2.0, 2, 43), "polz": ("trench_period", 2.0, 2, 47),
    "warpx": ("warp_period", 1.0, 2, 4), "warpz": ("warp_period", 1.0, 2, 5), "range": ("range_period", 1.0, 2, 2),
    "spur": ("spur_period", 1.0, 2, 6),
}

# Std of FastNoise2 simplex fbm (gain 0.5, lacunarity 2) by octave count, measured once over 6 seeds x
# 512^2 samples (spread < 0.3%) and frozen: the game carries these literals, so they must not drift.
FBM_STD = {2: 0.405, 3: 0.3555, 4: 0.3337}


def fbm_std(octaves: int) -> float:
    return FBM_STD[octaves]


def smoothstep(x):
    x = np.clip(x, 0.0, 1.0)
    return x * x * (3 - 2 * x)


# Port arithmetic (PORT_SAFE): Java and the native worldgen lib must agree bit for bit, and Java's
# Math.exp/pow and glibc's are not guaranteed to round alike. With PORT_SAFE the formula uses only
# + - * /, sqrt, abs and min/max (IEEE exact on both sides, the native lib is built -ffp-contract=off).
PORT_SAFE = True


def bell(u):
    """exp(-u) look-alike for u >= 0 (u = squared normalised distance): (1 - u/3)^3, 0 past u = 3."""
    if not PORT_SAFE:
        return np.exp(-u)
    t = np.maximum(1.0 - u / 3.0, 0.0)
    return t * t * t


def valley_shape(a, k):
    """a^k with k snapped to {0.5, 1, 1.5, 2} under PORT_SAFE (sqrt and products only)."""
    if not PORT_SAFE:
        return np.power(a, k)
    k = min((0.5, 1.0, 1.5, 2.0), key=lambda c: abs(c - k))
    if k == 0.5:
        return np.sqrt(a)
    if k == 1.0:
        return a
    if k == 1.5:
        return a * np.sqrt(a)
    return a * a


def bspline_weights(t):
    t2, t3 = t * t, t * t * t
    return np.stack([(1 - t) ** 3, 3 * t3 - 6 * t2 + 4, -3 * t3 + 3 * t2 + 3 * t + 1, t3]) / 6


class Channels:
    """Noise nodes for one Params (frequencies live in the nodes)."""

    def __init__(self, p: Params):
        self.cont = Fbm(4, 0.5, 1 / p.cont_period)
        self.warp = Fbm(2, 0.5, 1 / p.warp_period)
        self.range = Fbm(2, 0.5, 1 / p.range_period)
        self.spur = Fbm(2, 0.5, 1 / p.spur_period)
        self.along = Fbm(2, 0.5, 1 / p.along_period)
        self.hills = Fbm(4, 0.5, 1 / p.hills_period)
        self.hilly = Fbm(3, 0.5, 1 / p.hilly_period)
        self.valley = Fbm(4, 0.5, 1 / p.valley_period)
        self.texture = Fbm(4, 0.5, 1 / p.texture_period)
        self.detail = Fbm(3, 0.5, 1 / 45.0)
        if p.shape_version >= 2:
            self.prov = Fbm(3, 0.5, 1 / p.prov_period)
            self.roll = Fbm(2, 0.5, 1 / p.roll_period)
            self.mesa = Fbm(2, 0.5, 1 / p.mesa_period)
            self.style = Fbm(2, 0.5, 1 / p.style_period)
            self.trib = Fbm(3, 0.5, 1 / p.trib_period)
        if p.shape_version >= 3:
            from terrain_slm.eval.value_noise import ValueFbm
            # shape 3 (rev. SP13): EXP-2's value-noise channels (V_CHANNELS); the FastNoise cont / along / warp /
            # range / spur nodes above are unused by it
            self.v = {k: ValueFbm(getattr(p, f) * m / 4.0, o, st) for k, (f, m, o, st) in V_CHANNELS.items()}
            self.temp = Fbm(6, 0.40, 1 / 2000.0, 2.0)          # the game's temperature channel (skerries where cold)


def warped_lattice_field(ch: Channels, p: Params, seed: int, x0: int, z0: int, n: int, step: int):
    """(range, spur) normalised fields at the n x n sample grid, through the warp lattice."""
    L = WARP_LATTICE
    xs = x0 + np.arange(n) * step
    zs = z0 + np.arange(n) * step
    li0, lj0 = xs[0] // L - 1, zs[0] // L - 1
    li1, lj1 = xs[-1] // L + 3, zs[-1] // L + 3
    gi, gj = np.arange(li0, li1) * L, np.arange(lj0, lj1) * L
    nx, nz = len(gi), len(gj)
    wx = ch.warp.grid(seed + 21, int(gi[0]), int(gj[0]), nx, nz, L)
    wz = ch.warp.grid(seed + 22, int(gi[0]), int(gj[0]), nx, nz, L)
    px = gi[:, None] + p.warp_amp * wx
    pz = gj[None, :] + p.warp_amp * wz
    if EXACT_WARP:
        rng = np.empty((nx, nz), np.float32)
        spr = np.empty((nx, nz), np.float32)
        # Single-point fills at warped positions (what Java/C++ do per lattice node).
        from terrain_slm.eval.cenda_noise import _LIB, java_long_hash
        out = np.empty(1, np.float32)
        s_r, s_s = java_long_hash(seed + 8), java_long_hash(seed + 23)
        for i in range(nx):
            for j in range(nz):
                _LIB.ck_gen_grid_2d(ch.range.node, out.ctypes.data, float(pz[i, j]), float(px[i, j]), 1, 1, 1.0, 1.0, s_r)
                rng[i, j] = out[0]
                _LIB.ck_gen_grid_2d(ch.spur.node, out.ctypes.data, float(pz[i, j]), float(px[i, j]), 1, 1, 1.0, 1.0, s_s)
                spr[i, j] = out[0]
    else:
        # Fit-speed path: both fields are smooth at the lattice scale (periods >= 200 blocks), so a dense
        # 8-block grid + cubic interpolation at the warped positions is statistically the same field.
        from scipy.ndimage import map_coordinates
        G = 8
        pad = int(math.ceil(p.warp_amp * 1.2)) + 4 * G
        ax0, az0 = int(gi[0]) - pad, int(gj[0]) - pad
        mx = (int(gi[-1]) + pad - ax0) // G + 1
        mz = (int(gj[-1]) + pad - az0) // G + 1
        dr = ch.range.grid(seed + 8, ax0, az0, mx, mz, G)
        ds = ch.spur.grid(seed + 23, ax0, az0, mx, mz, G)
        coords = np.stack([((px - ax0) / G).ravel(), ((pz - az0) / G).ravel()])
        rng = map_coordinates(dr, coords, order=3, mode="nearest").reshape(nx, nz)
        spr = map_coordinates(ds, coords, order=3, mode="nearest").reshape(nx, nz)
    # B-spline over the 4 x 4 nodes around each sample
    fi = (xs - gi[0]) / L
    fj = (zs - gj[0]) / L
    i0 = np.floor(fi).astype(int)
    j0 = np.floor(fj).astype(int)
    wi = bspline_weights(fi - i0)   # 4 x n  (nodes i0-1 .. i0+2)
    wj = bspline_weights(fj - j0)

    def interp(f):
        acc = np.zeros((n, n), np.float64)
        for a in range(4):
            rows = f[i0 - 1 + a]                     # n x nz
            for b in range(4):
                acc += wi[a][:, None] * wj[b][None, :] * rows[:, j0 - 1 + b]
        return acc

    s2 = fbm_std(2)
    return interp(rng) / s2, interp(spr) / s2


# ----------------------------------------------------------------------------- shape 3: the EXP-2 ocean layer
# Constants + hotspot lattice shared with native shape.cpp (rev. SP13 below: the value-noise shape 3).
OCEAN_LATTICE = 64                 # ocean-lattice node spacing, shape blocks
GRAD_H = 4.0                       # central-difference half step (one EXP-2 cell)
GRAD_MIN = 2.5e-7                  # EXP-2's |grad| floor 1e-6 per cell
RING_DIAG = 0.7071067811865476     # sin(pi / 4)
COLD_RAW, COLD_SPAN = -0.534, 0.562   # shape-2 climate raw temperature at T_COLD 0.38 .. T_FREEZING 0.20
SALT_HOT_ALIVE, SALT_HOT_X, SALT_HOT_Z = 0x484F5453504F5441, 0x484F5453504F5458, 0x484F5453504F545A
_M64 = 0xFFFFFFFFFFFFFFFF


def _mix64(z):
    z = (z ^ (z >> np.uint64(30))) * np.uint64(0xBF58476D1CE4E5B9)
    z = (z ^ (z >> np.uint64(27))) * np.uint64(0x94D049BB133111EB)
    return z ^ (z >> np.uint64(31))


def _hash64(seed: int, a, b, salt: int):
    """shade_regions::hash (native) / DistilledShape.hash (Java) on int64 arrays a, b."""
    with np.errstate(over="ignore"):
        h = np.uint64(((seed & _M64) ^ salt) & _M64)
        h = _mix64(h + a.astype(np.int64).astype(np.uint64) * np.uint64(0x9E3779B97F4A7C15))
        return _mix64(h + b.astype(np.int64).astype(np.uint64) * np.uint64(0xC2B2AE3D27D4EB4F))


def _unit(h):
    return (h >> np.uint64(11)).astype(np.float64) * 2.0 ** -53


def hotspot(p: Params, seed: int, xs, zs):
    """Nearest live hotspot cone bell(d^2 / 2 r^2) over the 3 x 3 lattice cells (native hotspot); xs, zs broadcast."""
    period = p.hotspot_period
    gi = np.floor(xs / period).astype(np.int64)
    gj = np.floor(zs / period).astype(np.int64)
    gi, gj = np.broadcast_arrays(gi, gj)
    xb, zb = np.broadcast_arrays(xs, zs)
    out = np.zeros(gi.shape, np.float64)
    for di in (-1, 0, 1):
        for dj in (-1, 0, 1):
            a, b = gi + di, gj + dj
            alive = _unit(_hash64(seed, a, b, SALT_HOT_ALIVE)) < p.hotspot_chance
            px = (a.astype(np.float64) + _unit(_hash64(seed, a, b, SALT_HOT_X))) * period
            pz = (b.astype(np.float64) + _unit(_hash64(seed, a, b, SALT_HOT_Z))) * period
            d2 = (xb - px) * (xb - px) + (zb - pz) * (zb - pz)
            out = np.where(alive, np.maximum(out, bell(d2 / (2.0 * p.volcano_radius * p.volcano_radius))), out)
    return out


# ----------------------------------------------------------------------------- shape 3 rev. SP13: EXP-2 value noise
# Mirrors native shape.cpp shapeCore3 / latticeNode (v3) / cont3At / oceanNode (agent SP13, 2026-12-02).
def _vgrid(ch: Channels, name: str, seed: int, xs, zs) -> np.ndarray:
    """Value-noise channel at shape-space positions xs (rows) x zs (cols), float64 (cells = float32(block / 4))."""
    ci = (np.asarray(xs, np.float64) * 0.25).astype(np.float32)
    cj = (np.asarray(zs, np.float64) * 0.25).astype(np.float32)
    return ch.v[name].at(seed, ci[:, None], cj[None, :]).astype(np.float64)


def _vpts(ch: Channels, name: str, seed: int, px, pz) -> np.ndarray:
    """Value-noise channel at paired positions (any equal shapes)."""
    return ch.v[name].at(seed, (np.asarray(px, np.float64) * 0.25).astype(np.float32),
                         (np.asarray(pz, np.float64) * 0.25).astype(np.float32)).astype(np.float64)


def land_base3(p: Params, c):
    """Monotone cubic Hermite (Fritsch-Butland) land base of cont3, linear past the end knots (native landBase3)."""
    v = [p.land_knot0, p.land_knot1, p.land_knot2, p.land_knot3, p.land_knot4]
    kc = LAND_KNOT_C
    h = [kc[k + 1] - kc[k] for k in range(4)]
    d = [(v[k + 1] - v[k]) / h[k] for k in range(4)]
    m = [d[0], 0.0, 0.0, 0.0, d[3]]
    for k in range(1, 4):
        if d[k - 1] * d[k] <= 0.0:
            m[k] = 0.0
        else:
            w1, w2 = 2.0 * h[k] + h[k - 1], h[k] + 2.0 * h[k - 1]
            m[k] = (w1 + w2) / (w1 / d[k - 1] + w2 / d[k])
    c = np.asarray(c, np.float64)
    k = np.clip(np.searchsorted(np.asarray(kc), c, side="left") - 1, 0, 3)
    ka = np.asarray(kc)[k]
    ha = np.asarray(h)[k]
    va, vb = np.asarray(v)[k], np.asarray(v)[k + 1]
    ma, mb = np.asarray(m)[k], np.asarray(m)[k + 1]
    t = (c - ka) / ha
    t2 = t * t
    t3 = t2 * t
    mid = (2.0 * t3 - 3.0 * t2 + 1.0) * va + (t3 - 2.0 * t2 + t) * ha * ma + (-2.0 * t3 + 3.0 * t2) * vb \
        + (t3 - t2) * ha * mb
    lo = v[0] + m[0] * (c - kc[0])
    hi = v[4] + m[4] * (c - kc[4])
    return np.where(c <= kc[0], lo, np.where(c >= kc[4], hi, mid))


def _cont3_v(p: Params, ch: Channels, seed: int, px, pz):
    """cont3 at paired positions (native cont3At): EXP-2 continent - push * basins, no home terms."""
    basin = smoothstep((_vpts(ch, "basin", seed, px, pz) / VSTD2 + p.basin_bias) / p.basin_soft)
    return _vpts(ch, "cont", seed, px, pz) - p.basin_push * basin


def ocean_nodes3(p: Params, ch: Channels, seed: int, li, lj) -> dict:
    """Ocean-lattice nodes at index arrays li (rows) x lj (cols) (native oceanNode, shape 3)."""
    L = OCEAN_LATTICE
    gx = (np.asarray(li, np.int64) * L).astype(np.float64)[:, None] + np.zeros((1, len(lj)))
    gz = (np.asarray(lj, np.int64) * L).astype(np.float64)[None, :] + np.zeros((len(li), 1))
    R, D = p.big_radius, p.big_radius * RING_DIAG
    total = 0.0
    for ox, oz in ((0.0, R), (D, D), (R, 0.0), (D, -D), (0.0, -R), (-D, -D), (-R, 0.0), (-D, D)):
        depth_u = -(_cont3_v(p, ch, seed, gx + ox, gz + oz) + p.cont_offset)
        total = total + smoothstep((depth_u - p.abyss2_start) / p.abyss2_width)
    big = smoothstep((total * 0.125 - 0.3) / 0.3)
    cgx = (_cont3_v(p, ch, seed, gx + GRAD_H, gz) - _cont3_v(p, ch, seed, gx - GRAD_H, gz)) / (2.0 * GRAD_H)
    cgz = (_cont3_v(p, ch, seed, gx, gz + GRAD_H) - _cont3_v(p, ch, seed, gx, gz - GRAD_H)) / (2.0 * GRAD_H)
    grad_c = np.sqrt(cgx * cgx + cgz * cgz)
    dx = _vpts(ch, "polx", seed, gx, gz)
    dz = _vpts(ch, "polz", seed, gx, gz)
    dn = np.sqrt(dx * dx + dz * dz)
    facing = (cgx * dx + cgz * dz) / (np.maximum(grad_c, GRAD_MIN) * np.maximum(dn, 1e-12))
    side = smoothstep((facing - 0.25) / 0.5)
    margin = smoothstep((_vpts(ch, "margin", seed, gx, gz) / VSTD2 + p.trench_bias) / TRENCH_SOFT3)
    rgx = (_vpts(ch, "ridge", seed, gx + GRAD_H, gz) - _vpts(ch, "ridge", seed, gx - GRAD_H, gz)) / (2.0 * GRAD_H)
    rgz = (_vpts(ch, "ridge", seed, gx, gz + GRAD_H) - _vpts(ch, "ridge", seed, gx, gz - GRAD_H)) / (2.0 * GRAD_H)
    return {"big": big, "gate": margin * side, "grad_c": grad_c, "grad_r": np.sqrt(rgx * rgx + rgz * rgz)}


def _lattice_interp(xs, zs, L: int, node_fn, keys):
    """B-spline interpolation over the 4 x 4 lattice nodes around each sample of the xs x zs grid; nodes computed only
    on the union of the needed node indices per axis (exact at any stride)."""
    fi, fj = np.floor(xs / L), np.floor(zs / L)
    wi = bspline_weights((xs - fi * L) / L)
    wj = bspline_weights((zs - fj * L) / L)
    ii = (fi.astype(np.int64)[None, :] + np.arange(-1, 3)[:, None])        # 4 x n node indices
    jj = (fj.astype(np.int64)[None, :] + np.arange(-1, 3)[:, None])
    ui, ri = np.unique(ii, return_inverse=True)
    uj, rj = np.unique(jj, return_inverse=True)
    ri, rj = ri.reshape(ii.shape), rj.reshape(jj.shape)
    nodes = node_fn(ui, uj)
    out = {k: np.zeros((len(xs), len(zs)), np.float64) for k in keys}
    for a in range(4):
        for b in range(4):
            w = wi[a][:, None] * wj[b][None, :]
            for k in keys:
                out[k] += w * nodes[k][ri[a][:, None], rj[b][None, :]]
    return out


def range_fields3(p: Params, ch: Channels, seed: int, xs, zs):
    """(range, spur) raw value-noise fields through the warp lattice (native latticeNode v3 + latticeFields)."""
    L = WARP_LATTICE

    def nodes(ui, uj):
        gx = (ui * L).astype(np.float64)[:, None] + np.zeros((1, len(uj)))
        gz = (uj * L).astype(np.float64)[None, :] + np.zeros((len(ui), 1))
        px = gx + p.warp_amp * _vpts(ch, "warpx", seed, gx, gz)
        pz = gz + p.warp_amp * _vpts(ch, "warpz", seed, gx, gz)
        return {"range": _vpts(ch, "range", seed, px, pz), "spur": _vpts(ch, "spur", seed, px, pz)}

    f = _lattice_interp(xs, zs, L, nodes, ("range", "spur"))
    return f["range"], f["spur"]


def distilled_elevation3(p: Params, ch: Channels, seed: int, x0: int, z0: int, n: int, step: int,
                         planes: dict | None = None):
    """Shape 3 (rev. SP13) elevation + detail on the n x n grid (native shapeCore3)."""
    xs = (x0 + np.arange(n) * step).astype(np.float64)
    zs = (z0 + np.arange(n) * step).astype(np.float64)
    V = lambda name: _vgrid(ch, name, seed, xs, zs)
    g = lambda c, off: c.grid(seed + off, x0, z0, n, n, step).astype(np.float64)
    basin = smoothstep((V("basin") / VSTD2 + p.basin_bias) / p.basin_soft)
    cont3 = V("cont") - p.basin_push * basin
    land = smoothstep((cont3 + p.cont_offset) / p.coast_width)
    f_range, f_spur = range_fields3(p, ch, seed, xs, zs)
    n_range, n_spur = f_range / VSTD2, f_spur / VSTD2
    w = p.spine_width
    spine = bell((n_range / w) ** 2)
    foot = bell((n_range / (2.4 * w)) ** 2)
    body = bell((n_range / (1.6 * w)) ** 2)
    spur = bell((n_spur / 0.6) ** 2) * body
    along = smoothstep((V("along") / VSTD2 + p.along_bias) / 1.2)
    hills = g(ch.hills, 25)
    hilly = smoothstep((g(ch.hilly, 26) / fbm_std(3) + p.hill_bias) / p.hill_softness)
    mountains = along * (p.spine_m * spine + p.spur_m * spur + p.foot_m * foot)
    hill_m = p.hill_plains_m + (p.hill_country_m - p.hill_plains_m) * hilly + 200.0 * along * foot
    base = land_base3(p, cont3)
    trend = p.sea_floor_m + (base - p.sea_floor_m) * land + land * (mountains + hill_m * hills)
    depth_u = -(cont3 + p.cont_offset)
    deep = smoothstep((depth_u - p.shelf_width) / p.abyss_width)
    trend = trend + (1.0 - land) * p.abyss_m * deep
    prov = smoothstep((g(ch.prov, 29) / fbm_std(3) + p.prov_bias) / 1.2)
    lowland = land * (1.0 - along * body) * prov
    prov_low = (1.0 - along * body) * prov
    roll = g(ch.roll, 30) / fbm_std(2)
    mesa = smoothstep((g(ch.mesa, 31) / fbm_std(2) - p.mesa_level) / 0.35)
    style = smoothstep((g(ch.style, 32) / fbm_std(2) + p.style_bias) / 0.8)
    trend = trend + lowland * (p.roll_m * roll + style * p.mesa_m * (mesa - 0.5))
    # abyssal stage + tectonics
    oc = _lattice_interp(xs, zs, OCEAN_LATTICE, lambda ui, uj: ocean_nodes3(p, ch, seed, ui, uj),
                         ("big", "gate", "grad_c", "grad_r"))
    deep2 = smoothstep((depth_u - p.abyss2_start) / p.abyss2_width)
    d_t = (depth_u - p.trench_level) / np.maximum(oc["grad_c"], GRAD_MIN)
    trench = oc["big"] * oc["gate"] * bell((d_t / p.trench_sigma) ** 2) * smoothstep(3.0 * deep2)
    d_r = V("ridge") / np.maximum(oc["grad_r"], GRAD_MIN)
    far = oc["big"] * smoothstep((deep2 - 0.7) / 0.2)
    rise = bell((d_r / p.ridge_sigma) ** 2)
    ridge = far * rise
    rift = far * bell((d_r / p.rift_sigma) ** 2)
    ahills = p.ohills_m * deep2 * (0.4 + 0.6 * rise) * (V("ohills") / VSTD3)
    zone = smoothstep(deep2 / 0.12) * (1.0 - smoothstep((deep2 - 0.75) / 0.2))
    cn = V("canyon") / VSTD3 / p.canyon_width
    canyon = zone * bell(cn * cn) * (1.0 - trench)
    offset = -p.trench_m * trench + p.ridge_m * ridge - p.rift_m * rift + ahills \
        - p.canyon_m * canyon * (0.4 + 0.6 * deep2)
    trend = np.where(land < 1.0, trend + (1.0 - land) * (p.abyss2_m * deep2 + offset), trend)
    # coast provinces
    coast = smoothstep((V("coast") / VSTD3 + p.coast_bias) / 0.8)
    band = bell((trend / p.coast_band_m) ** 2)
    isl = V("isle") / VSTD3
    t_raw = ch.temp.grid(seed + 1, x0, z0, n, n, step, -100000, -100000).astype(np.float64)
    cold = smoothstep((COLD_RAW - t_raw) / COLD_SPAN)
    noise = np.where(cold > 0.0, (1.0 - cold) * isl + cold * (0.6 * isl + 0.4 * (V("skerry") / VSTD3)), isl)
    trend = np.where((coast > 0.0) & (band > 0.0), trend + coast * band * p.isle_m * noise, trend)
    # hotspots
    spot = hotspot(p, seed, xs[:, None], zs[None, :])
    jit = V("vjit") / VSTD3
    cone = np.clip(spot * np.minimum(np.maximum(1.0 + 0.2 * jit, 0.5), 1.5), 0.0, 1.0)
    peak = np.minimum(p.volcano_m, trend + p.volcano_rise_m * (1.0 + 0.35 * jit))
    trend = np.where(spot > 0.0, np.maximum(trend, trend + cone * (peak - trend)), trend)
    rough_in = p.rough_floor + p.rough_hill * hilly + along * (0.9 * spine + 0.45 * spur + 0.25 * foot) \
        + 0.25 * (0.3 + along * foot) * np.abs(hills) + p.prov_rough * prov_low
    rough = np.clip(rough_in, 0, 1) * land
    a = np.abs(g(ch.valley, 27)) / (2 * fbm_std(4))
    valleys = p.valley_m * rough * (valley_shape(a, p.valley_power) - 0.5)
    b = np.abs(g(ch.trib, 33)) / (2 * fbm_std(3))
    near = bell(a * a / p.trib_reach)
    valleys = valleys + p.trib_m * rough * near * (valley_shape(b, p.valley_power) - 0.5)
    tex = (p.texture_floor_m + (p.texture_m - p.texture_floor_m) * rough) * g(ch.texture, 28)
    det = ch.detail.grid(seed + 3, x0, z0, n, n, step)
    e = trend + valleys + tex
    if planes is not None:
        planes.update(land=land, mountain=along * body, hilly=hilly, rough=rough, cont3=cont3, trench=trench,
                      ridge=ridge, spot=spot, spine=along * spine)
    d = np.maximum(e - p.peak_knee_m, 0.0)
    return e - d + d / (1.0 + d / p.peak_span_m), det


def distilled_elevation(p: Params, ch: Channels, seed: int, x0: int, z0: int, n: int, step: int,
                        planes: dict | None = None):
    """(elevation metres, detail noise) on the n x n grid; `planes` (optional) receives the biome inputs land,
    mountain (along x body), hilly, rough."""
    if p.shape_version >= 3:
        return distilled_elevation3(p, ch, seed, x0, z0, n, step, planes)
    xs = (x0 + np.arange(n) * step).astype(np.float64)
    zs = (z0 + np.arange(n) * step).astype(np.float64)
    r2 = xs[:, None] ** 2 + zs[None, :] ** 2
    home = bell(r2 / (2 * p.home_radius ** 2))
    cont = ch.cont.grid(seed + 2, x0, z0, n, n, step) + p.home_amp * home
    cont3 = cont
    land = smoothstep((cont + p.cont_offset) / p.cont_width)
    n_range, n_spur = warped_lattice_field(ch, p, seed, x0, z0, n, step)
    w = p.spine_width
    spine = bell((n_range / w) ** 2)
    foot = bell((n_range / (2.4 * w)) ** 2)
    body = bell((n_range / (1.6 * w)) ** 2)
    spur = bell((n_spur / 0.6) ** 2) * body
    along = smoothstep((ch.along.grid(seed + 24, x0, z0, n, n, step) / fbm_std(2) + p.along_bias) / 1.2)
    hills = ch.hills.grid(seed + 25, x0, z0, n, n, step)
    hilly = smoothstep((ch.hilly.grid(seed + 26, x0, z0, n, n, step) / fbm_std(3) + p.hill_bias) / p.hill_softness)
    hilly = np.maximum(hilly, 0.55 * home)
    mountains = along * (p.spine_m * spine + p.spur_m * spur + p.foot_m * foot)
    hill_m = p.hill_plains_m + (p.hill_country_m - p.hill_plains_m) * hilly + 200.0 * along * foot
    trend = p.sea_floor_m + (p.land_base_m - p.sea_floor_m) * land * (0.6 + 0.5 * cont) \
        + land * (mountains + hill_m * hills)
    v2 = p.shape_version >= 2
    prov_low = 0.0
    if v2:
        # open ocean: shelf, then the slope down to the abyssal plain
        deep = smoothstep((-(cont3 + p.cont_offset) - p.shelf_width) / p.abyss_width)
        trend = trend + (1.0 - land) * p.abyss_m * deep
        # lowland landform provinces (fade out toward the ranges)
        prov = smoothstep((ch.prov.grid(seed + 29, x0, z0, n, n, step) / fbm_std(3) + p.prov_bias) / 1.2)
        lowland = land * (1.0 - along * body) * prov
        prov_low = (1.0 - along * body) * prov
        roll = ch.roll.grid(seed + 30, x0, z0, n, n, step) / fbm_std(2)
        mesa = smoothstep((ch.mesa.grid(seed + 31, x0, z0, n, n, step) / fbm_std(2) - p.mesa_level) / 0.35)
        style = smoothstep((ch.style.grid(seed + 32, x0, z0, n, n, step) / fbm_std(2) + p.style_bias) / 0.8)
        trend = trend + lowland * (p.roll_m * roll + style * p.mesa_m * (mesa - 0.5))
    rough_in = p.rough_floor + p.rough_hill * hilly + along * (0.9 * spine + 0.45 * spur + 0.25 * foot) \
        + 0.25 * (0.3 + along * foot) * np.abs(hills)
    if v2:
        rough_in = rough_in + p.prov_rough * prov_low
    rough = np.clip(rough_in, 0, 1) * land
    v = ch.valley.grid(seed + 27, x0, z0, n, n, step)
    a = np.abs(v) / (2 * fbm_std(4))                                        # ~[0, 1+], zero lines = valley floors
    valleys = p.valley_m * rough * (valley_shape(a, p.valley_power) - 0.5)     # V valleys on zero lines
    if v2:
        b = np.abs(ch.trib.grid(seed + 33, x0, z0, n, n, step)) / (2 * fbm_std(3))
        near = bell(a * a / p.trib_reach)
        valleys = valleys + p.trib_m * rough * near * (valley_shape(b, p.valley_power) - 0.5)
    tex = (p.texture_floor_m + (p.texture_m - p.texture_floor_m) * rough) * ch.texture.grid(seed + 28, x0, z0, n, n, step)
    det = ch.detail.grid(seed + 3, x0, z0, n, n, step)
    e = trend + valleys + tex
    if planes is not None:
        planes.update(land=land, mountain=along * body, hilly=hilly, rough=rough)
    d = np.maximum(e - p.peak_knee_m, 0.0)
    return e - d + d / (1.0 + d / p.peak_span_m), det


def distilled_height(p: Params, ch: Channels, seed: int, x0: int, z0: int, n: int, step: int,
                     with_elev: bool = False):
    elev, det = distilled_elevation(p, ch, seed, x0, z0, n, step)
    curve = CURVES[2 if p.shape_version >= 2 else 1]
    blocks = curve.to_block_height_exact(np.maximum(elev, -4000.0 if p.shape_version < 2 else -11000.0)) \
        + p.detail_blocks * det
    # floor, as the model's own tiles quantise (HeightCurve.to_block_height): ground occupies y < height; clamped as
    # the native generator does ([min_y + 1, max_y - 1]; the v1 table also floors elevation at -4 km)
    h = np.clip(np.floor(blocks), Y_LO, Y_HI).astype(np.int32)
    return (h, elev) if with_elev else h


# ----------------------------------------------------------------------------- fitting
_WORKERS = 10


def spec_from_target(target: Path, coarse: int, fine: int, shuffle_seed: int = 7):
    metas = []
    for f in sorted(target.glob("*.npz")):
        s, x, z, lod = (int(v) for v in np.load(f)["meta"])
        metas.append((s, x, z, lod))
    rng = np.random.default_rng(shuffle_seed)
    c = [m for m in metas if m[3] == 8]
    f = [m for m in metas if m[3] == 1]
    rng.shuffle(c)
    rng.shuffle(f)
    return c[:coarse] + f[:fine]


def _tile_job(args):
    """Worker: build + measure one tile (tile-local metrics are additive across tiles)."""
    p, (s, x, z, lod) = args
    ch = Channels(p)
    h, e = distilled_height(p, ch, s, x * 256 * lod, z * 256 * lod, 256, lod, with_elev=True)
    # measured here, in the worker: the main process only merges (it was the bottleneck)
    coarse, fine = {}, {}
    nc, nf = DS.accumulate((h, None, lod, e if lod == 8 else None, None), coarse, fine)
    return coarse, fine, nc, nf


_POOL = None


def evaluate(p: Params, spec, workers: int | None = None) -> dict:
    global _POOL
    workers = _WORKERS if workers is None else workers
    if workers <= 1:
        parts = [_tile_job((p, t)) for t in spec]
    else:
        if _POOL is None:
            import multiprocessing as mp
            _POOL = mp.get_context("fork").Pool(workers)
        parts = _POOL.map(_tile_job, [(p, t) for t in spec], chunksize=1)
    coarse, fine = {}, {}
    nc = nf = 0
    for c, f, a, b in parts:
        DS.merge(coarse, c)
        DS.merge(fine, f)
        nc += a
        nf += b
    return DS.summarize(coarse, fine, nc, nf, "distilled")


def _bounds(k):
    for b in (BOUNDS_V3B, BOUNDS, BOUNDS_V2, BOUNDS_V3):
        if k in b:
            return b[k]
    raise KeyError(k)


def to_vec(p: Params, keys):
    v = []
    for k in keys:
        lo, hi = _bounds(k)
        x = getattr(p, k)
        if lo > 0 and hi / lo > 4:
            v.append((math.log(x) - math.log(lo)) / (math.log(hi) - math.log(lo)))
        else:
            v.append((x - lo) / (hi - lo))
    return np.array(v)


def from_vec(v, base: Params, keys) -> Params:
    kw = {}
    for k, x in zip(keys, np.clip(v, 0, 1)):
        lo, hi = _bounds(k)
        kw[k] = math.exp(math.log(lo) + x * (math.log(hi) - math.log(lo))) if lo > 0 and hi / lo > 4 else lo + x * (hi - lo)
    return replace(base, **kw)


def main(argv=None) -> None:
    ap = argparse.ArgumentParser()
    ap.add_argument("--target", required=True)
    ap.add_argument("--out", required=True)
    ap.add_argument("--coarse", type=int, default=40)
    ap.add_argument("--fine", type=int, default=40)
    ap.add_argument("--iters", type=int, default=300)
    ap.add_argument("--init", help="params json to start from")
    ap.add_argument("--keys", help="comma list of knobs to fit (default: all)")
    ap.add_argument("--eval-only", action="store_true")
    ap.add_argument("--version", type=int, default=1,
                    help="Standard shape version to fit (2 = EXP-2 distillation, 3 = + the EXP-2 ocean layer)")
    ap.add_argument("--workers", type=int, default=10)
    ap.add_argument("--seed", type=int, default=7, help="tile subset shuffle")
    args = ap.parse_args(argv)
    out = Path(args.out)
    out.mkdir(parents=True, exist_ok=True)

    print("measuring target ...", flush=True)
    target = DS.measure(Path(args.target))
    spec = spec_from_target(Path(args.target), args.coarse, args.fine, args.seed)
    base = Params(**json.loads(Path(args.init).read_text())) if args.init else Params()
    if args.version != int(base.shape_version):
        base = replace(base, shape_version=float(args.version))
    if args.keys:
        keys = args.keys.split(",")
    elif args.version >= 3:
        keys = list(BOUNDS_V3)          # shape 3: the ocean layer only (shapes 1-2's knobs are fitted)
    else:
        keys = list(BOUNDS) + (list(BOUNDS_V2) if args.version >= 2 else [])
    global _WORKERS
    _WORKERS = args.workers

    t0 = time.monotonic()
    r0 = evaluate(base, spec)
    d0 = DS.distance(target, r0)
    print(f"init distance {d0['total']:.3f} ({time.monotonic() - t0:.1f} s/eval):",
          json.dumps({k: round(v, 3) for k, v in d0.items()}), flush=True)
    if args.eval_only:
        DS.print_table([target, r0])
        return

    best = {"d": d0["total"], "p": base, "g": d0}
    log = (out / "fit.log").open("a")

    def objective(v):
        p = from_vec(v, base, keys)
        try:
            g = DS.distance(target, evaluate(p, spec))
        except Exception as e:  # noqa: BLE001 - a degenerate world (no land, ...) is just a bad candidate
            print("eval failed:", e, flush=True)
            return 1e3
        if g["total"] < best["d"]:
            best.update(d=g["total"], p=p, g=g)
            (out / "best.json").write_text(json.dumps(asdict(p), indent=1))
            print(f"best {g['total']:.3f}", json.dumps({k: round(x, 3) for k, x in g.items()}), flush=True)
        log.write(json.dumps({"d": g["total"], **{k: round(x, 4) for k, x in g.items()}}) + "\n")
        log.flush()
        return g["total"]

    x0 = to_vec(base, keys)
    optimize.minimize(objective, x0, method="Powell", bounds=[(0, 1)] * len(keys),
                      options={"maxfev": args.iters, "xtol": 1e-3, "ftol": 1e-4})
    final = evaluate(best["p"], spec)
    DS.print_table([target, final])
    print("final distance:", json.dumps({k: round(x, 3) for k, x in DS.distance(target, final).items()}))
    (out / "final_stats.json").write_text(json.dumps([target, final], indent=1))


if __name__ == "__main__":
    main()
