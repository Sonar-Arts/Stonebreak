#include "cloud_field.hpp"

namespace stonebreak::weather {

namespace {

/* Cells across one feature of each of CloudPattern. All broad: single clouds are the 3D noise's. */
constexpr float BROAD_CELLS = 60.0f, FINE_CELLS = 26.0f, TYPE_CELLS = 46.0f, HIGH_CELLS = 90.0f;
/* Spreads the fractal noise, which clusters near 0, over most of a byte. */
constexpr float NOISE_GAIN = 1.7f;

/* AUTO's weather systems: blocks across, and seconds over which they change where they are. */
constexpr double SYSTEM_BLOCKS = 8000.0;
constexpr double COVERAGE_SECONDS = 1500.0, WETNESS_SECONDS = 2300.0, INVERSION_SECONDS = 2900.0;
constexpr double INSTABILITY_SECONDS = 4000.0;
/* AUTO's mix of skies, held by weather_test (climatology): mostly broken cumulus, rain on a point about a tenth of the
 * time, thunderstorms 1-3%. */
constexpr float COVERAGE_MEAN = 0.30f, COVERAGE_SWING = 2.6f;
constexpr float WETNESS_MEAN = -0.36f, WETNESS_FOLLOW = 0.32f, WETNESS_SWING = 0.50f;
constexpr float INVERSION_MEAN = 0.35f, INVERSION_SWING = 3.6f;
constexpr float INSTABILITY_SWING = 1.6f;

/* Clouds gather in fields this many blocks across, which live this many seconds. */
constexpr double FIELD_BLOCKS = 1920.0, FIELD_SECONDS = 1100.0;
constexpr double MOISTURE_BLOCKS = 2400.0, MOISTURE_SECONDS = 1300.0;
/* Lift of the middle of a field against its gaps, and per unit of the climate's coverage. */
constexpr float FIELD_LIFT = 0.95f, COVERAGE_LIFT = 0.84f;
/* Where the moisture makes a storm, a field fuses into one supercell: the lift and moisture its middle gains. */
constexpr float SUPERCELL_LIFT = 0.30f, SUPERCELL_WET = 0.16f;

/* Inversion from which the deck forms and is whole, and moisture over which convection breaks it. */
constexpr float DECK_ONSET = 0.5f, DECK_FULL = 0.75f, DECK_DRY = 0.5f, DECK_BROKEN = 0.64f;

constexpr float ZONE_EDGE = 1.0f / 3.0f;

float unit(uint64_t h) { return static_cast<float>(h >> 40) * 0x1.0p-24f; }

uint32_t toByte(float noise) {
    return static_cast<uint32_t>(std::lround(clamp(0.5f + 0.5f * noise * NOISE_GAIN, 0.0f, 1.0f) * 255.0f));
}

Climate lerp(const Climate& a, const Climate& b, float t) {
    return {mix(a.coverage, b.coverage, t), mix(a.wetness, b.wetness, t), mix(a.inversion, b.inversion, t),
            mix(a.instability, b.instability, t)};
}

} // namespace

Epoch Epoch::at(double seconds) {
    const double turns = seconds / EPOCH_SECONDS;
    const double index = std::floor(turns);
    const double angle = (turns - index) * 1.5707963267948966;
    return {static_cast<int64_t>(index), static_cast<float>(std::cos(angle)), static_cast<float>(std::sin(angle))};
}

CloudField::CloudField(int64_t seed)
    : seed_(seed),
      pattern_(seed ^ 0x434C4F5544LL, 2, 0.5, 2.0),
      systems_(seed ^ 0x434C494DLL, 2, 0.5, 2.0),
      places_(seed ^ 0x4F5247LL, 2, 0.5, 2.0) {}

uint32_t CloudField::cell(int64_t epoch, int64_t cellX, int64_t cellZ) const {
    /* An epoch's field is a far-off part of the noise, mirrored and transposed by chance. */
    const uint64_t h = mix64(static_cast<uint64_t>(seed_) ^ mix64(static_cast<uint64_t>(epoch)));
    auto x = static_cast<float>((h & 1) != 0 ? -cellX : cellX), z = static_cast<float>((h & 2) != 0 ? -cellZ : cellZ);
    if ((h & 4) != 0) std::swap(x, z);
    uint32_t out = 0;
    constexpr float cells[4] = {BROAD_CELLS, FINE_CELLS, TYPE_CELLS, HIGH_CELLS};
    for (int c = 0; c < 4; c++) {
        const uint64_t o = mix64(h + static_cast<uint64_t>(c) + 1);
        const float ox = 256.0f * unit(o), oz = 256.0f * unit(mix64(o));
        out |= toByte(pattern_.noise(x / cells[c] + ox, z / cells[c] + oz)) << (8 * c);
    }
    return out;
}

CloudColumn CloudField::column(const CloudLocal& local, double x, double z, double seconds) const {
    const double u = cloudX(x, seconds) / shared::CLOUD_CELL - 0.5, v = cloudZ(z, seconds) / shared::CLOUD_CELL - 0.5;
    const double i0 = std::floor(u), j0 = std::floor(v);
    const Spline wu(static_cast<float>(u - i0)), wv(static_cast<float>(v - j0));
    const Epoch e = Epoch::at(seconds);
    const float share[2] = {e.going, e.coming};
    float sum[4] = {};
    for (int k = 0; k < 2; k++) {
        if (share[k] == 0.0f) continue;
        for (int b = 0; b < 4; b++) {
            for (int a = 0; a < 4; a++) {
                const uint32_t c = cell(e.index + k, static_cast<int64_t>(i0) - 1 + a, static_cast<int64_t>(j0) - 1 + b);
                const float w = share[k] * wu.w[a] * wv.w[b];
                for (int n = 0; n < 4; n++) sum[n] += w * (static_cast<float>((c >> (8 * n)) & 0xFF) / 255.0f - 0.5f);
            }
        }
    }
    return shared::cloudResolve(local, CloudPattern{sum[0], sum[1], sum[2], sum[3]});
}

CloudLocal CloudField::local(const Climate& climate, double x, double z, double seconds) const {
    const double cx = cloudX(x, seconds), cz = cloudZ(z, seconds);
    /* Offsets keep the axes off the simplex lattice's planes, where the noise is muted. */
    const float field = clamp(0.5f + 0.5f * NOISE_GAIN * places_.noise3D(static_cast<float>(cx / FIELD_BLOCKS) + 0.31f,
            static_cast<float>(cz / FIELD_BLOCKS) + 0.67f, static_cast<float>(seconds / FIELD_SECONDS)), 0.0f, 1.0f);
    const float moisture = clamp(0.5f + 0.5f * NOISE_GAIN * places_.noise3D(static_cast<float>(cz / MOISTURE_BLOCKS) + 41.9f,
            static_cast<float>(cx / MOISTURE_BLOCKS) + 17.3f, static_cast<float>(seconds / MOISTURE_SECONDS) + 5.7f), 0.0f, 1.0f);
    const float wet = moisture + climate.wetness;
    const float supercell = smoothstep(0.5f, 0.75f, field)
            * smoothstep(shared::CLOUD_WET_RAIN, shared::CLOUD_WET_STORM, wet);
    CloudLocal out;
    out.lift = COVERAGE_LIFT * climate.coverage + FIELD_LIFT * (field - 0.5f) + SUPERCELL_LIFT * supercell;
    out.wet = wet + SUPERCELL_WET * supercell;
    out.deck = smoothstep(DECK_ONSET, DECK_FULL, climate.inversion) * (1.0f - smoothstep(DECK_DRY, DECK_BROKEN, wet));
    out.instability = climate.instability;
    return out;
}

Climate CloudField::modeClimate(Mode mode, double x, double z, double seconds) const {
    const auto rx = static_cast<float>(cloudX(x, seconds) / SYSTEM_BLOCKS), rz = static_cast<float>(cloudZ(z, seconds) / SYSTEM_BLOCKS);
    const auto time = [seconds](double period) { return static_cast<float>(seconds / period); };
    Climate c{};
    switch (mode) {
        case Mode::Clear:  c = {-1.80f, -0.60f, 0.00f, 0.40f}; break;
        case Mode::Cloudy: c = { 0.22f, -0.32f, 0.00f, 0.55f}; break;
        case Mode::Rain:   c = { 0.50f,  0.09f, 0.00f, 0.40f}; break;
        case Mode::Storm:  c = { 0.60f,  0.40f, 0.00f, 0.80f}; break;
        case Mode::Auto: {
            c.coverage = clamp(COVERAGE_MEAN + COVERAGE_SWING
                    * systems_.noise3D(rx + 0.31f, rz + 0.67f, time(COVERAGE_SECONDS)), -1.0f, 1.0f);
            /* Rain comes with cloud: the moist systems are the overcast ones. */
            c.wetness = clamp(WETNESS_MEAN + WETNESS_FOLLOW * c.coverage + WETNESS_SWING
                    * systems_.noise3D(rz + 41.9f, time(WETNESS_SECONDS), rx + 0.53f), -0.5f, 0.5f);
            /* An inversion needs cloud to cap, and air too dry for convection to break it. */
            c.inversion = smoothstep(0.1f, 0.35f, c.coverage) * (1.0f - smoothstep(-0.15f, 0.1f, c.wetness))
                    * clamp(INVERSION_MEAN + INVERSION_SWING
                            * systems_.noise3D(rx + 23.71f, rz + 11.37f, time(INVERSION_SECONDS)), 0.0f, 1.0f);
            c.instability = 0.5f;
            break;
        }
    }
    /* No two days alike: the instability wanders about the mode's own. A lid goes with stable air. */
    const float free = clamp(c.instability + INSTABILITY_SWING
            * systems_.noise3D(rx + 57.43f, rz + 83.19f, time(INSTABILITY_SECONDS)), 0.0f, 1.0f);
    c.instability = free * (1.0f - 0.5f * smoothstep(DECK_ONSET, DECK_FULL, c.inversion));
    return c;
}

Climate CloudField::climate(Mode mode, std::span<const Zone> zones, double x, double z, double seconds) const {
    Climate c = modeClimate(mode, x, z, seconds);
    for (const Zone& zone : zones) {
        const auto d = static_cast<float>(std::hypot(x - zone.x, z - zone.z));
        const float w = 1.0f - smoothstep(zone.radius * (1.0f - ZONE_EDGE), zone.radius, d);
        if (w > 0.0f) c = lerp(c, modeClimate(zone.mode, x, z, seconds), w);
    }
    if (!std::isnan(forcedInversion_)) c.inversion = forcedInversion_;
    return c;
}

} // namespace stonebreak::weather
