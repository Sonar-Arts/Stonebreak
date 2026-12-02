"""numpy mirror of the native value-noise port (stonebreak-game/native/src/valuenoise.hpp, agent SP13 2026-12-02).

EXP-2's `generator._fbm` (value noise, period = lattice spacing in 240 m cells) as Standard shape 3 evaluates it:
float32, one rounded op at a time, in the order of EXP-2's CUDA reference kernel (kernels/csrc/controls2.cu `vnoise` /
`fbm`), so this == native == EXP-2 (torch CUDA) bit for bit at the same float32 cell coordinates.

    ValueFbm(period_cells, octaves, stream).at(seed, ci, cj)      # ci, cj: float32 arrays of cell coordinates
"""
from __future__ import annotations

import numpy as np

F = np.float32
_M32 = 0xFFFFFFFF


def lowbias32(x: np.ndarray) -> np.ndarray:
    x = np.asarray(x, np.uint32)
    with np.errstate(over="ignore"):
        x = x ^ (x >> np.uint32(16))
        x = x * np.uint32(0x7FEB352D)
        x = x ^ (x >> np.uint32(15))
        x = x * np.uint32(0x846CA68B)
        return x ^ (x >> np.uint32(16))


def lowbias32_int(x: int) -> int:
    x &= _M32
    x ^= x >> 16
    x = (x * 0x7FEB352D) & _M32
    x ^= x >> 15
    x = (x * 0x846CA68B) & _M32
    return x ^ (x >> 16)


def _quintic(f):
    return ((f * f) * f) * ((f * ((f * F(6.0)) - F(15.0))) + F(10.0))


def _corner(xi, yi, base: int):
    h = lowbias32(lowbias32(xi ^ np.uint32(base)) ^ yi)
    return h.astype(np.float32) * F(4.656612873077393e-10) - F(1.0)


def value(ci, cj, invp: float, base: int):
    x = ci * F(invp)
    y = cj * F(invp)
    x0, y0 = np.floor(x), np.floor(y)
    ux, uy = _quintic(x - x0), _quintic(y - y0)
    xi = x0.astype(np.int64).astype(np.uint32)
    yi = y0.astype(np.int64).astype(np.uint32)
    one = np.uint32(1)
    with np.errstate(over="ignore"):
        a, b = _corner(xi, yi, base), _corner(xi, yi + one, base)
        c, d = _corner(xi + one, yi, base), _corner(xi + one, yi + one, base)
    vy = F(1.0) - uy
    return ((a * vy) + (b * uy)) * (F(1.0) - ux) + ((c * vy) + (d * uy)) * ux


class ValueFbm:
    """One EXP-2 `_fbm` channel (period in cells, octaves, stream)."""

    def __init__(self, period_cells: float, octaves: int, stream: int):
        self.period, self.octaves, self.stream = float(period_cells), int(octaves), int(stream)
        self.invp = [float(F(1.0 / (self.period / 2 ** o))) for o in range(self.octaves)]
        norm = sum(0.5 ** o for o in range(self.octaves))
        self.inv_norm = 1.0 if self.octaves == 1 else float(F(1.0 / norm))

    def bases(self, seed: int) -> list[int]:
        return [lowbias32_int((int(seed) * 0x9E3779B1 + (self.stream * 16 + o) * 0x632BE5AB) & _M32)
                for o in range(self.octaves)]

    def at(self, seed: int, ci, cj) -> np.ndarray:
        ci = np.asarray(ci, np.float32)
        cj = np.asarray(cj, np.float32)
        ci, cj = np.broadcast_arrays(ci, cj)
        bs = self.bases(seed)
        tot = value(ci, cj, self.invp[0], bs[0]) + F(0.0)
        amp = F(0.5)
        for o in range(1, self.octaves):
            tot = tot + amp * value(ci, cj, self.invp[o], bs[o])
            amp = amp * F(0.5)
        return tot * F(self.inv_norm)

    def grid(self, seed: int, x0: float, z0: float, nx: int, nz: int, step: float) -> np.ndarray:
        """At shape-space blocks (x0 + i*step, z0 + j*step): cells = float32(block / 4) (native shape 3)."""
        xs = ((float(x0) + np.arange(nx, dtype=np.float64) * float(step)) * 0.25).astype(np.float32)
        zs = ((float(z0) + np.arange(nz, dtype=np.float64) * float(step)) * 0.25).astype(np.float32)
        return self.at(seed, xs[:, None], zs[None, :])
