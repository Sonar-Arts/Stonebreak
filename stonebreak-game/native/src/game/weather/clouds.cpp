#include "game/weather/clouds.hpp"

#include "game/java.hpp"
#include "game/java_math.hpp"

#include <algorithm>
#include <cmath>
#include <limits>
#include <memory>
#include <numbers>

namespace stonebreak {

using weather::smoothstep;

namespace clouds {

// Large clouds are few and small ones many, as in the sky (the law of their sizes has an exponent of about 1.7).
const std::array<std::array<float, 3>, 3> SIZES = {{{0.10f, 0.50f, 0.75f}, {0.45f, 1.00f, 0.35f}, {1.00f, 0.50f, 0.25f}}};

int32_t type_of(float wetness) {
    if (wetness >= SBG_CLOUD_STORM_FROM) return SBG_CLOUD_CUMULONIMBUS;
    if (wetness >= SBG_CLOUD_RAIN_FROM) return SBG_CLOUD_NIMBOSTRATUS;
    return wetness < SBG_CLOUD_STRATUS_BELOW ? SBG_CLOUD_STRATUS : SBG_CLOUD_CUMULUS;
}

float rain(float density, float build, float wet) {
    if (density <= 0) return 0;
    const auto past = [wet](float split) { return smoothstep(-SBG_CLOUD_TYPE_BLEND, SBG_CLOUD_TYPE_BLEND, wet - split); };
    const float cumulus = past(SBG_CLOUD_STRATUS_BELOW), nimbostratus = past(SBG_CLOUD_RAIN_FROM), cumulonimbus = past(SBG_CLOUD_STORM_FROM);
    const std::array<float, SBG_CLOUD_TYPES> share = {cumulus * (1.0f - nimbostratus), 1.0f - cumulus, nimbostratus * (1.0f - cumulonimbus), cumulonimbus};
    float rate = 0;
    for (size_t i = 0; i < share.size(); i++) rate += share[i] * TYPES[i].rain;
    return density * rate * (SBG_CLOUD_SMALL_RAIN + (1.0f - SBG_CLOUD_SMALL_RAIN) * build);
}

std::array<float, 6> life(double seconds) {
    std::array<float, 6> out{};
    size_t i = 0;
    for (const double turn : {SBG_CLOUD_HEAP_TURN, SBG_CLOUD_CLOUD_TURN, SBG_CLOUD_PUFF_TURN}) {
        const double angle = 2.0 * std::numbers::pi * (seconds / turn - std::floor(seconds / turn));
        out[i++] = static_cast<float>(java::cos(angle));
        out[i++] = static_cast<float>(java::sin(angle));
    }
    return out;
}

std::array<float, 2> wind() {
    const double speed = java::hypot(SBG_WIND_X, SBG_WIND_Z);
    return {static_cast<float>(SBG_WIND_X / speed), static_cast<float>(SBG_WIND_Z / speed)};
}

// ---- The cells of a stratocumulus deck: inverted Worley noise, baked into bytes that the GPU gets too, so that rain and light agree with the cloud
// as drawn about where the holes are.

namespace {

constexpr int32_t SIZE = SBG_CLOUD_CELLS, ACROSS = SBG_CLOUD_CELLS_ACROSS;

int32_t cell_hash(int32_t x, int32_t z) {
    uint32_t h = (static_cast<uint32_t>(x) * 0x8DA6B343u) ^ (static_cast<uint32_t>(z) * 0xD8163841u);
    h ^= h >> 15;
    h *= 0x2C1B3C6Du;
    h ^= h >> 12;
    h *= 0x297A2D39u;
    return static_cast<int32_t>(h ^ (h >> 15));
}

float unit(uint32_t h) { return static_cast<float>(h >> 8) * (1.0f / static_cast<float>(1 << 24)); }

// 1 less the squared distance to the nearest heart, in cells. The square makes domes; the distance itself would come to a point.
float dome(float x, float z) {
    constexpr float JITTER = 0.85f;  // how far a heart strays from its lattice point; below 1, so that cells are alike in size
    const auto cx = static_cast<int32_t>(std::floor(x)), cz = static_cast<int32_t>(std::floor(z));
    float best = std::numeric_limits<float>::max();
    for (int32_t dz = -2; dz <= 2; dz++) {
        for (int32_t dx = -2; dx <= 2; dx++) {
            const auto h = static_cast<uint32_t>(cell_hash(java::floor_mod(cx + dx, ACROSS), java::floor_mod(cz + dz, ACROSS)));
            const float px = static_cast<float>(cx + dx) + 0.5f + JITTER * (unit(h) - 0.5f) - x;
            const float pz = static_cast<float>(cz + dz) + 0.5f + JITTER * (unit(h * 0x27D4EB2Fu) - 0.5f) - z;
            best = std::min(best, px * px + pz * pz);
        }
    }
    return 1.0f - best;
}

using Cells = std::array<uint8_t, static_cast<size_t>(SIZE) * SIZE>;

std::unique_ptr<const Cells> bake() {
    constexpr float CLIP = 0.01f;  // share of texels cut off at each end when the noise is spread over the bytes
    std::vector<float> values;
    values.reserve(Cells{}.size());
    for (int32_t j = 0; j < SIZE; j++) {
        for (int32_t i = 0; i < SIZE; i++) {
            values.push_back(dome((static_cast<float>(i) + 0.5f) * static_cast<float>(ACROSS) / static_cast<float>(SIZE),
                                  (static_cast<float>(j) + 0.5f) * static_cast<float>(ACROSS) / static_cast<float>(SIZE)));
        }
    }
    std::vector<float> sorted = values;
    std::sort(sorted.begin(), sorted.end());
    const auto last = static_cast<float>(sorted.size() - 1);
    const float low = sorted[static_cast<size_t>(CLIP * last)], high = sorted[static_cast<size_t>((1.0f - CLIP) * last)];
    auto out = std::make_unique<Cells>();
    for (size_t k = 0; k < values.size(); k++) {
        (*out)[k] = static_cast<uint8_t>(java::round(java::clamp((values[k] - low) / (high - low), 0, 1) * 255.0f));
    }
    return out;
}

}  // namespace

std::span<const uint8_t, SBG_CLOUD_CELLS * SBG_CLOUD_CELLS> cells() {
    static const std::unique_ptr<const Cells> BAKED = bake();
    return *BAKED;
}

float cell_at(double cloud_x, double cloud_z) {
    const auto texels = cells();
    const double u = cloud_x / SBG_CLOUD_CELLS_TEXEL - 0.5, v = cloud_z / SBG_CLOUD_CELLS_TEXEL - 0.5;
    const int64_t i = java::floor_long(u), j = java::floor_long(v);
    const auto fu = static_cast<float>(u - static_cast<double>(i)), fv = static_cast<float>(v - static_cast<double>(j));
    const auto x = static_cast<size_t>(java::long_mod(i, SIZE)), row = static_cast<size_t>(java::long_mod(j, SIZE)) * SIZE;
    const size_t x_next = (x + 1) % SIZE, row_next = (row + SIZE) % texels.size();
    const auto between = [&](int32_t a, int32_t b) { return static_cast<float>(a) + static_cast<float>(b - a) * fu; };
    const float low = between(texels[row + x], texels[row + x_next]), high = between(texels[row_next + x], texels[row_next + x_next]);
    return (low + (high - low) * fv) / 255.0f;
}

// ---- From channels to a column. Mirrored by cloudResolve and what it calls in cloud_field.glsl ------------------------------------------------

namespace {

float threshold(const Bias& bias) { return SBG_CLOUD_THRESHOLD - SBG_CLOUD_BIAS_SPAN * bias.coverage; }

// How far the moisture of a whole region makes a storm: none below rain, full at storm.
float storminess(const Channels& ch, const Bias& bias) { return smoothstep(SBG_CLOUD_RAIN_FROM, SBG_CLOUD_STORM_FROM, ch.wetness + bias.wetness); }

float organisation(const Channels& ch) { return smoothstep(SBG_CLOUD_ORGANISED_FROM, SBG_CLOUD_ORGANISED_TO, ch.organisation); }

// How far the system here has become one mass: fair weather clumps, storms fuse. Only smooth channels, so a system does it as one.
float organised(const Channels& ch, const Bias& bias) {
    return organisation(ch) * (SBG_CLOUD_FAIR_ORGANISATION + (1.0f - SBG_CLOUD_FAIR_ORGANISATION) * storminess(ch, bias));
}

float organised_storm(const Channels& ch, const Bias& bias) { return organisation(ch) * storminess(ch, bias); }

// Scattered cells lean on the cumulus. Organising leans on the smooth organisation instead, but only fills in: it never clears a cloud that is there.
float coverage(float cumulus, float organisation, float organised) {
    const float scattered = SBG_CLOUD_ORGANISATION * organisation + (1.0f - SBG_CLOUD_ORGANISATION) * cumulus;
    const float merged = SBG_CLOUD_ORGANISED * organisation + (1.0f - SBG_CLOUD_ORGANISED) * cumulus;
    return scattered + organised * java::max(0, merged - scattered);
}

// Scattered storms follow the cumulus blobs a little, so their towers stand apart in a rain area; an organised system is of one type throughout.
float wetness(const Channels& ch, const Bias& bias, float organised, float storm) {
    const float cellular = (1.0f - SBG_CLOUD_CELL_WETNESS) * ch.wetness + SBG_CLOUD_CELL_WETNESS * ch.cumulus;
    return cellular + (ch.wetness - cellular) * organised + SBG_CLOUD_ORGANISED_WETNESS * storm + bias.wetness;
}

// The large-scale moisture is smooth, so a deck forms and breaks up together; the column's own wetness keeps each that rains out of it.
float deck(const Bias& bias, float moisture, float wet) {
    if (bias.inversion <= SBG_INVERSION_ONSET) return 0;
    return smoothstep(SBG_INVERSION_ONSET, SBG_INVERSION_FULL, bias.inversion)
        * (1.0f - smoothstep(SBG_INVERSION_DRY, SBG_INVERSION_BROKEN, java::max(moisture, wet)));
}

float openness(const Bias& bias) {
    return (1.0f - smoothstep(SBG_INVERSION_CLOSED_FROM, SBG_INVERSION_CLOSED_TO, bias.inversion))
        * (1.0f - smoothstep(SBG_INVERSION_OPEN_COVERAGE, SBG_INVERSION_CLOSED_COVERAGE, bias.coverage));
}

// Tops are highest over the hearts of closed cells and the rings of open ones, where the air rises.
float lid(float cell, float open) {
    const float lump = cell + (1.0f - 2.0f * cell) * open;
    return static_cast<float>(SBG_INVERSION_CAP_Y) - SBG_INVERSION_RELIEF * (1.0f - lump);
}

// It reads only the weather, which is smooth over kilometres, so no cloud slopes.
float lift(const Bias& bias) {
    return java::clamp(SBG_CLOUD_LIFT_INSTABILITY * (bias.instability - 0.5f) - SBG_CLOUD_LIFT_WETNESS * (bias.wetness - SBG_CLOUD_LIFT_FAIR_WETNESS),
                       SBG_CLOUD_LIFT_MIN, SBG_CLOUD_LIFT_MAX);
}

float stature(const Bias& bias) {
    return SBG_CLOUD_STABLE_HEIGHT + (SBG_CLOUD_UNSTABLE_HEIGHT - SBG_CLOUD_STABLE_HEIGHT) * java::clamp(bias.instability, 0, 1);
}

}  // namespace

float wetness(const Channels& ch, const Bias& bias) { return wetness(ch, bias, organised(ch, bias), organised_storm(ch, bias)); }

float mass(const Channels& ch, const Bias& bias) {
    const float t = threshold(bias);
    // Cumulus noise is 0.5 on average. Organising is left out: it changes faster across the sky than steering may, and that tore clouds apart.
    return smoothstep(t, t + SBG_CLOUD_DOME_RAMP, coverage(0.5f, ch.organisation, 0));
}

float deck(const Channels& ch, const Bias& bias) { return deck(bias, ch.wetness + bias.wetness, wetness(ch, bias)); }

Column resolve(const Channels& ch, const Bias& bias) {
    const float organised_here = organised(ch, bias), storm = organised_storm(ch, bias);
    const float c = coverage(ch.cumulus, ch.organisation, organised_here) + SBG_CLOUD_ORGANISED_COVERAGE * storm;
    const float wet = wetness(ch, bias, organised_here, storm);

    const float t = threshold(bias);
    // Under an inversion the cover fills in and the hearts of open cells clear. Only the density: how far a cloud has grown stays its own noise's.
    const float decked = deck(bias, ch.wetness + bias.wetness, wet);
    const float open = openness(bias);
    const float filled = t + (java::min(t, SBG_INVERSION_THRESHOLD) - t) * decked;
    const float kept = 1.0f - decked * open * smoothstep(SBG_INVERSION_HOLE_FROM, SBG_INVERSION_HOLE_TO, ch.cell);
    const float density = smoothstep(filled, filled + SBG_CLOUD_EDGE, c) * kept;
    if (density <= 0) return CLEAR;

    const int32_t type = type_of(wet);
    const sbg_cloud_type& kind = TYPES[static_cast<size_t>(type)];
    const bool rains = kind.rain > 0;
    float raised = lift(bias) * (1.0f - decked);  // a deck's base is where it always is
    if (rains) raised = java::max(raised, 0);
    const float base = static_cast<float>(kind.base_y) + raised;
    auto height = static_cast<float>(kind.max_height);
    if (!rains) height *= stature(bias);
    if (kind.storm != 0) {
        const auto floor = static_cast<float>(TYPES[SBG_CLOUD_NIMBOSTRATUS].max_height);
        height = floor + (height - floor) * smoothstep(SBG_CLOUD_STORM_FROM, SBG_CLOUD_STORM_FROM + SBG_CLOUD_TOWER_RAMP, wet);
    }
    const float ramp = SBG_CLOUD_STABLE_BUILD + (SBG_CLOUD_UNSTABLE_BUILD - SBG_CLOUD_STABLE_BUILD) * java::clamp(bias.instability, 0, 1);
    const float dome = smoothstep(t, t + ramp, c);
    const float build = dome * dome * (0.75f + 0.25f * ch.detail);
    const float natural = java::min(height * build, static_cast<float>(slab_top()) - base);
    const float capped = (lid(ch.cell, open) - base) * (SBG_INVERSION_EDGE_RISE + (1.0f - SBG_INVERSION_EDGE_RISE) * density);
    const float tall = natural + (capped - natural) * decked;
    const int32_t voxels = std::max(1, java::to_int(std::floor(tall / SBG_CLOUD_VOXEL + 0.5f)));
    const int32_t base_y = java::round(base / SBG_CLOUD_VOXEL) * SBG_CLOUD_VOXEL;
    return {density, type, base_y, std::min(base_y + voxels * SBG_CLOUD_VOXEL, slab_top()), build, wet};
}

}  // namespace clouds

// ---- The noise ------------------------------------------------------------------------------------------------------------------------------

namespace {

// Heaps of some 400 blocks, ordinary clouds of 170, puffs of 60; mixed by the day they give many small clouds and few large ones.
constexpr float HEAP = 1.0f / 34.0f, CLOUD = 1.0f / 14.0f, PUFF = 1.0f / 5.0f;
constexpr float ORGANISATION = 1.0f / 160.0f;  // about two kilometres: clouds come in fields with clear stretches between them
constexpr float WETNESS = 1.0f / 200.0f;

uint32_t to_byte(float noise) {
    constexpr float GAIN = 1.7f;  // fractal noise is mostly near 0; this spreads it over most of 0 .. 1
    const float v = 0.5f + 0.5f * noise * GAIN;
    return static_cast<uint32_t>(java::round(java::clamp(v, 0, 1) * 255.0f));
}

constexpr uint32_t packed(uint32_t r, uint32_t g, uint32_t b, uint32_t a) { return r | g << 8 | b << 16 | a << 24; }

// Weights of heaps, clouds and puffs, scaled so that their mix spreads alike on every day. cloudSizeMix in cloud_field.glsl.
std::array<float, 3> size_mix(float instability) {
    const float u = java::clamp(instability, 0, 1) * 2.0f;
    const auto& a = clouds::SIZES[u < 1 ? 0 : 1];
    const auto& b = clouds::SIZES[u < 1 ? 1 : 2];
    const float f = u < 1 ? u : u - 1.0f;
    const float h = a[0] + (b[0] - a[0]) * f, c = a[1] + (b[1] - a[1]) * f, p = a[2] + (b[2] - a[2]) * f;
    const float k = SBG_CLOUD_SIZE_SPREAD / std::sqrt(h * h + c * c + p * p);
    return {h * k, c * k, p * k};
}

// The eight raw channels, 0 .. 255, at a moment. cloudRawAt in cloud_field.glsl.
Channels mix(const std::array<float, 8>& raw, float cell, double seconds, float instability) {
    const std::array<float, 6> life = clouds::life(seconds);
    const auto turned = [&](size_t of, float first, float second) { return life[of] * (first / 255.0f - 0.5f) + life[of + 1] * (second / 255.0f - 0.5f); };
    const float heap = turned(0, raw[0], raw[2]), cloud = turned(2, raw[4], raw[5]), puff = turned(4, raw[6], raw[7]);
    const std::array<float, 3> k = size_mix(instability);
    return {java::clamp(0.5f + k[0] * heap + k[1] * cloud + k[2] * puff, 0, 1), raw[1] / 255.0f, java::clamp(0.5f + puff, 0, 1), raw[3] / 255.0f, cell};
}

float byte_of(uint32_t texel, int c) { return static_cast<float>((texel >> (8 * c)) & 0xFF); }

// The weights of the four cells around `f` in a cubic B-spline: smooth in value and slope, so that nothing shows the cells.
std::array<float, 4> spline(float f) {
    const float f2 = f * f, f3 = f2 * f;
    return {(1.0f - 3.0f * f + 3.0f * f2 - f3) / 6.0f, (4.0f - 6.0f * f2 + 3.0f * f3) / 6.0f, (1.0f + 3.0f * f + 3.0f * f2 - 3.0f * f3) / 6.0f, f3 / 6.0f};
}

}  // namespace

CloudField::CloudField(int64_t seed, float inversion)
    : seed_(seed),
      inversion_(inversion),
      coverage_(seed ^ 0x434C4F5544LL, 2, 0.5, 2.0),
      organisation_(seed ^ 0x4F5247LL, 2, 0.5, 2.0),
      wetness_(seed ^ 0x5745545BLL, 2, 0.5, 2.0),
      climate_(seed ^ 0x434C494DLL, 2, 0.5, 2.0) {}

uint32_t CloudField::raw(int32_t x, int32_t z) const {
    const auto fx = static_cast<float>(x), fz = static_cast<float>(z);
    return packed(to_byte(coverage_.noise(fx * HEAP + 311.7f, fz * HEAP - 97.3f)), to_byte(wetness_.noise(fx * WETNESS, fz * WETNESS)),
                  to_byte(coverage_.noise(fx * HEAP - 643.1f, fz * HEAP + 429.9f)), to_byte(organisation_.noise(fx * ORGANISATION, fz * ORGANISATION)));
}

uint32_t CloudField::raw_life(int32_t x, int32_t z) const {
    const auto fx = static_cast<float>(x), fz = static_cast<float>(z);
    return packed(to_byte(coverage_.noise(fx * CLOUD, fz * CLOUD)), to_byte(coverage_.noise(fx * CLOUD + 523.3f, fz * CLOUD + 871.9f)),
                  to_byte(coverage_.noise(fx * PUFF - 157.9f, fz * PUFF + 733.1f)), to_byte(coverage_.noise(fx * PUFF + 997.7f, fz * PUFF - 389.3f)));
}

Channels CloudField::in_cell(int32_t x, int32_t z, double seconds, float instability) const {
    const uint32_t a = raw(x, z), b = raw_life(x, z);
    std::array<float, 8> all{};
    for (int c = 0; c < 4; c++) {
        all[static_cast<size_t>(c)] = byte_of(a, c);
        all[static_cast<size_t>(c) + 4] = byte_of(b, c);
    }
    return mix(all, clouds::cell_at((x + 0.5) * SBG_CLOUD_CELL, (z + 0.5) * SBG_CLOUD_CELL), seconds, instability);
}

Channels CloudField::sample(double cloud_x, double cloud_z, double seconds, float instability) const {
    const double u = cloud_x / SBG_CLOUD_CELL - 0.5, v = cloud_z / SBG_CLOUD_CELL - 0.5;
    const int64_t i0 = java::floor_long(u), j0 = java::floor_long(v);
    const auto wu = spline(static_cast<float>(u - static_cast<double>(i0))), wv = spline(static_cast<float>(v - static_cast<double>(j0)));
    std::array<float, 8> sum{};
    for (size_t b = 0; b < 4; b++) {
        for (size_t a = 0; a < 4; a++) {
            const float k = wu[a] * wv[b];
            const auto x = static_cast<int32_t>(static_cast<uint64_t>(i0) - 1 + a), z = static_cast<int32_t>(static_cast<uint64_t>(j0) - 1 + b);
            const uint32_t channels = raw(x, z), life = raw_life(x, z);
            for (int c = 0; c < 4; c++) {
                sum[static_cast<size_t>(c)] += k * byte_of(channels, c);
                sum[static_cast<size_t>(c) + 4] += k * byte_of(life, c);
            }
        }
    }
    return mix(sum, clouds::cell_at(cloud_x, cloud_z), seconds, instability);
}

// ---- The weather at a place ------------------------------------------------------------------------------------------------------------------

namespace {

// A weather system of AUTO is a few kilometres across, so a view (5.5 km) often has the edge of one. Smaller and every view would be a patchwork, and
// clear or overcast skies would be rare. It rides the wind with its clouds.
constexpr float REGION = 8000;

// Set against the climate of land in the middle latitudes (CloudFieldTest): a third of the time clear, a third broken, a third overcast; rain on a
// place 10% of the time, thunderstorms 1 to 2%.
constexpr float COVERAGE_SECONDS = 1500, COVERAGE_MEAN = 0.3f, COVERAGE_SWING = 5;
constexpr float WETNESS_SECONDS = 2300, WETNESS_MEAN = -0.39f, WETNESS_FOLLOW = 0.35f, WETNESS_SWING = 0.22f;
// Inversions come with slow high-pressure systems; they need cloud to cap, and air not too moist.
constexpr float INVERSION_SECONDS = 2900, INVERSION_MEAN = 0.45f, INVERSION_SWING = 4, INVERSION_CLOUDY = 0.1f, INVERSION_MOIST = 0.1f, INVERSION_RAMP = 0.25f;
// The character of the days wanders in every mode, at the pace of a day of the game. A lid goes with stable air.
constexpr float INSTABILITY_SECONDS = 4000, INSTABILITY_SWING = 1.6f, INSTABILITY_CAPPED = 0.5f;

struct Region {
    float x, z;
    Region(double world_x, double world_z, double seconds)
        : x(static_cast<float>((world_x - clouds::drift_x(seconds)) / REGION)), z(static_cast<float>((world_z - clouds::drift_z(seconds)) / REGION)) {}
};

float phase(double seconds, float period) { return static_cast<float>(seconds / period); }

}  // namespace

Bias CloudField::bias(int32_t mode, double x, double z, double seconds) const {
    Bias b = mode == SBG_WEATHER_AUTO ? wandering(x, z, seconds) : weather::mode_bias(mode);
    b.instability = instability(b, x, z, seconds);
    if (!std::isnan(inversion_)) b.inversion = inversion_;
    return b;
}

// The fractions keep the axes off the planes of the lattice, where the noise is muted: a line along one swung half as far.
float CloudField::instability(const Bias& bias, double x, double z, double seconds) const {
    const Region r(x, z, seconds);
    const float free = java::clamp(
        bias.instability + INSTABILITY_SWING * climate_.noise3D(r.x + 57.43f, r.z + 83.19f, phase(seconds, INSTABILITY_SECONDS)), 0, 1);
    return free * (1.0f - INSTABILITY_CAPPED * smoothstep(SBG_INVERSION_ONSET, SBG_INVERSION_FULL, bias.inversion));
}

Bias CloudField::wandering(double x, double z, double seconds) const {
    const Region r(x, z, seconds);
    const float coverage =
        java::clamp(COVERAGE_MEAN + COVERAGE_SWING * climate_.noise3D(r.x + 0.31f, r.z + 0.67f, phase(seconds, COVERAGE_SECONDS)), -1, 1);
    // Rain comes with cloud: the wetter systems are the overcast ones.
    const float wetness = java::clamp(
        WETNESS_MEAN + WETNESS_FOLLOW * coverage + WETNESS_SWING * climate_.noise3D(r.z + 41.9f, phase(seconds, WETNESS_SECONDS), r.x + 0.53f), -0.5f, 0.5f);
    return {coverage, wetness, inversion(coverage, wetness, r.x, r.z, seconds), 0.5f};
}

// It counts only where there is cloud to cap and the air is too dry to break it, so clear skies, rain and storms keep how often they come.
float CloudField::inversion(float coverage, float wetness, float rx, float rz, double seconds) const {
    const float capped = smoothstep(INVERSION_CLOUDY, INVERSION_CLOUDY + INVERSION_RAMP, coverage)
        * (1.0f - smoothstep(INVERSION_MOIST - INVERSION_RAMP, INVERSION_MOIST, wetness));
    if (capped <= 0) return 0;
    return capped
        * java::clamp(INVERSION_MEAN + INVERSION_SWING * climate_.noise3D(rx + 23.71f, rz + 11.37f, phase(seconds, INVERSION_SECONDS)), 0, 1);
}

Bias CloudField::bias(int32_t mode, std::span<const WeatherZone> zones, double x, double z, double seconds) const {
    Bias b = bias(mode, x, z, seconds);
    for (const WeatherZone& zone : zones) {
        const float w = weather::weight(zone, x, z);
        if (w >= 1) {
            b = bias(zone.mode, x, z, seconds);
        } else if (w > 0) {
            b = weather::mixed(b, bias(zone.mode, x, z, seconds), w);
        }
    }
    return b;
}

}  // namespace stonebreak
