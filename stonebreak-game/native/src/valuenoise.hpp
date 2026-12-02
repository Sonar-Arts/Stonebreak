/* DaedalusTGM-Exp-2's value-noise fbm (terrain_slm/world/generator.py `_value_noise` / `_fbm`), ported for Standard
 * shape 3 (agent SP13, 2026-12-02).
 *
 * WHY: EXP-2's `_fbm(ci, cj, period, seed, stream, octaves)` is VALUE noise whose `period` is the lattice spacing.
 * FastNoise2 simplex fbm at frequency 1/period has a ~2.5-2.7x shorter correlation length and less large-scale power,
 * so Standard's continents were a fine sponge of inland seas (SC1-diagnosis.md). Shape 3 now evaluates EXP-2's own
 * fields (continent, basins, ranges, the ocean layer) with this port, at EXP-2's periods and streams.
 *
 * DEFINITION (float32 throughout, every operation a separately rounded IEEE single op - the library is built with
 * -ffp-contract=off, x86-64 / AArch64 evaluate float in float, FLT_EVAL_METHOD 0). It mirrors EXP-2's CUDA reference
 * kernel terrain_slm/kernels/csrc/controls2.cu (`vnoise` / `fbm`, bit-identical to torch on CUDA), op for op:
 *   base[o]  = lowbias32((seed * 0x9E3779B1 + (16 * stream + o) * 0x632BE5AB) mod 2^32)
 *   invp[o]  = float32(1.0 / (period / 2^o))           taken in DOUBLE, then rounded (torch CUDA's tensor / scalar)
 *   x = ci * invp, y = cj * invp; x0 = floor(x), y0 = floor(y); ux = quintic(x - x0), uy = quintic(y - y0)
 *   corner(dx, dy) = float(lowbias32(lowbias32(u32(x0 + dx) ^ base) ^ u32(y0 + dy))) * 2^-31 - 1
 *   noise = (a (1 - uy) + b uy) (1 - ux) + (c (1 - uy) + d uy) ux        (a = (0,0), b = (0,1), c = (1,0), d = (1,1))
 *   fbm   = ((noise_0 + 0) + 0.5 noise_1 + 0.25 noise_2 + ...) * float32(1 / (1 + 0.5 + ...))   (x 1 for 1 octave)
 * `ci`, `cj` are EXP-2 CELL coordinates (one cell = 4 shape blocks at 1:4): Standard passes float32(xs / 4).
 * At integer cells (shape blocks that are multiples of 4) this equals EXP-2's continent / basin / range fields
 * bit for bit for the same world seed; the Python mirror is terrain_slm/eval/value_noise.py (pinned by its tests). */
#pragma once

#include <cmath>
#include <cstdint>

namespace sbw::vnoise {

constexpr int MAX_OCTAVES = 6;

inline uint32_t lowbias32(uint32_t x) {
    x ^= x >> 16;
    x *= UINT32_C(0x7FEB352D);
    x ^= x >> 15;
    x *= UINT32_C(0x846CA68B);
    return x ^ (x >> 16);
}

inline float quintic(float f) {
    const float f3 = (f * f) * f;
    return f3 * ((f * ((f * 6.0f) - 15.0f)) + 10.0f);
}

inline float corner(uint32_t xi, uint32_t yi, uint32_t base) {
    const uint32_t h = lowbias32(lowbias32(xi ^ base) ^ yi);
    return static_cast<float>(h) * 4.656612873077393e-10f - 1.0f;   /* h.float() / 2^31 (exact) - 1 */
}

/* The 4 corner values of the last lattice cell per (octave base) slot, per thread: neighbouring columns share cells
 * (low octaves: whole tiles), so most calls skip the 8 hashes. Pure memo - the values are the hashes' own. */
struct CornerMemo {
    uint32_t base, xi, yi;
    bool valid;
    float a, b, c, d;
};

/* one octave (G._value_noise) */
inline float value(float ci, float cj, float invp, uint32_t base) {
    const float x = ci * invp, y = cj * invp;
    const float x0 = std::floor(x), y0 = std::floor(y);
    const float ux = quintic(x - x0), uy = quintic(y - y0);
    const auto xi = static_cast<uint32_t>(static_cast<int64_t>(x0));
    const auto yi = static_cast<uint32_t>(static_cast<int64_t>(y0));
    thread_local CornerMemo memo[128] = {};
    CornerMemo& m = memo[(base ^ (base >> 7) ^ (base >> 14)) & 127u];
    if (!m.valid || m.base != base || m.xi != xi || m.yi != yi) {
        m = CornerMemo{base, xi, yi, true, corner(xi, yi, base), corner(xi, yi + 1u, base), corner(xi + 1u, yi, base),
                       corner(xi + 1u, yi + 1u, base)};
    }
    const float a = m.a, b = m.b, c = m.c, d = m.d;
    const float vy = 1.0f - uy;
    return ((a * vy) + (b * uy)) * (1.0f - ux) + ((c * vy) + (d * uy)) * ux;
}

/* One EXP-2 `_fbm` channel: (period in cells, octaves, stream) for one world seed. */
struct Fbm {
    int octaves = 0;
    uint32_t base[MAX_OCTAVES] = {};
    float invp[MAX_OCTAVES] = {};
    float invNorm = 1.0f;

    void init(int64_t seed, int stream, double periodCells, int oct) {
        octaves = oct < 1 ? 1 : (oct > MAX_OCTAVES ? MAX_OCTAVES : oct);
        double norm = 0.0, amp = 1.0, p = periodCells;
        for (int o = 0; o < octaves; o++) {
            const uint64_t key = static_cast<uint64_t>(seed) * UINT64_C(0x9E3779B1)
                                 + static_cast<uint64_t>(stream * 16 + o) * UINT64_C(0x632BE5AB);
            base[o] = lowbias32(static_cast<uint32_t>(key & UINT64_C(0xFFFFFFFF)));
            invp[o] = static_cast<float>(1.0 / p);
            norm += amp;
            amp *= 0.5;
            p *= 0.5;
        }
        invNorm = octaves == 1 ? 1.0f : static_cast<float>(1.0 / norm);
    }

    [[nodiscard]] float at(float ci, float cj) const {
        float tot = value(ci, cj, invp[0], base[0]) + 0.0f;
        float amp = 0.5f;
        for (int o = 1; o < octaves; o++) {
            tot = tot + amp * value(ci, cj, invp[o], base[o]);
            amp *= 0.5f;
        }
        return tot * invNorm;
    }
};

} // namespace sbw::vnoise
