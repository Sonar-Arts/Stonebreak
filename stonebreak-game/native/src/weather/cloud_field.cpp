#include "cloud_field.hpp"

namespace stonebreak::weather {

namespace {

/* Cells across one feature of each of CloudPattern. All broad: single clouds are the 3D noise's. */
constexpr float BROAD_CELLS = 76.0f, FINE_CELLS = 26.0f, TYPE_CELLS = 46.0f, HIGH_CELLS = 90.0f;
/* Spreads the fractal noise, which clusters near 0, over most of a byte. */
constexpr float NOISE_GAIN = 1.7f;

/* Clouds gather in fields this many blocks across, which live this many seconds. */
constexpr double FIELD_BLOCKS = 1920.0, FIELD_SECONDS = 1100.0;
constexpr double MOISTURE_BLOCKS = 2400.0, MOISTURE_SECONDS = 1300.0;
/* Lift of the middle of a field against its gaps, and per unit of the air's coverage. */
constexpr float FIELD_LIFT = 0.95f, COVERAGE_LIFT = 0.84f;
/* All of it changes over a few hundred blocks: any steeper, and the map would draw the edge of a cloud, which is the
 * noise's to draw. The lift a storm gives the air under it, and the moisture there; over a desert much of its rain dries up. */
constexpr float STORM_LIFT = 0.60f, STORM_WET = 1.10f, STORM_LAND = 0.16f, STORM_LEAST = 0.9f;
/* The air that rises in it sinks around it, and clears the sky there: the lift and moisture that costs. So its towers are
 * seen from the ground. */
constexpr float MOAT_LIFT = 0.50f, MOAT_WET = 0.20f, SUPER_MOAT = 1.1f;

/* Inversion from which the deck forms and is whole, and moisture over which convection breaks it. */
constexpr float DECK_ONSET = 0.5f, DECK_FULL = 0.75f, DECK_DRY = 0.5f, DECK_BROKEN = 0.64f;

/* Instability from which heaps grow into towers in the middle of a field, and with nothing to stop them. */
constexpr float GROW_FROM = 0.45f, GROW_FREE = 0.95f;

/* The most moisture of air without a storm in it, which only rains. */
constexpr float CALM_WET = 0.78f;

constexpr float ZONE_EDGE = 1.0f / 3.0f;

float unit(uint64_t h) { return static_cast<float>(h >> 40) * 0x1.0p-24f; }

/* How far a place, relative to a supercell's middle, is under its updraft: there everything rises, and nothing falls. */
float updraft(const Storm& s, float dx, float dz) {
    const float r = s.radius();
    return 1.0f - smoothstep(0.35f * r, 1.05f * r, std::hypot(dx, dz));
}

uint32_t toByte(float noise) {
    return static_cast<uint32_t>(std::lround(clamp(0.5f + 0.5f * noise * NOISE_GAIN, 0.0f, 1.0f) * 255.0f));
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
      places_(seed ^ 0x4F5247LL, 2, 0.5, 2.0),
      masses_(seed),
      storms_(seed) {}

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

CloudLocal CloudField::local(const State& state, double x, double z, std::span<const Storm> storms) const {
    const Air air = this->air(state, x, z);
    const double seconds = state.seconds, cx = cloudX(x, seconds), cz = cloudZ(z, seconds);
    /* Offsets keep the axes off the simplex lattice's planes, where the noise is muted. */
    const float field = clamp(0.5f + 0.5f * NOISE_GAIN * places_.noise3D(static_cast<float>(cx / FIELD_BLOCKS) + 0.31f,
            static_cast<float>(cz / FIELD_BLOCKS) + 0.67f, static_cast<float>(seconds / FIELD_SECONDS)), 0.0f, 1.0f);
    const float moisture = clamp(0.5f + 0.5f * NOISE_GAIN * places_.noise3D(static_cast<float>(cz / MOISTURE_BLOCKS) + 41.9f,
            static_cast<float>(cx / MOISTURE_BLOCKS) + 17.3f, static_cast<float>(seconds / MOISTURE_SECONDS) + 5.7f), 0.0f, 1.0f);
    float storm = 0.0f, moat = 0.0f, dry = 0.0f;
    for (const Storm& s : storms) {
        const auto dx = static_cast<float>(cx - s.x), dz = static_cast<float>(cz - s.z);
        if (std::hypot(dx, dz) > static_cast<float>(Storms::REACH)) continue;
        const Storm::Rain rain = s.rain();
        const float d = std::hypot(dx - rain.x, dz - rain.z) / rain.radius, strength = s.strength(seconds);
        storm = std::max(storm, strength * (1.0f - (s.super ? smoothstep(0.30f, 1.45f, d) : smoothstep(0.80f, 1.05f, d))));
        moat = std::max(moat, strength * (1.0f - smoothstep(1.5f, Storms::MOAT, d)));
        if (s.super) {
            dry = std::max(dry, strength * updraft(s, dx, dz));
            moat = std::max(moat, SUPER_MOAT * strength * (1.0f - smoothstep(2.4f, 3.8f, std::hypot(dx, dz) / s.radius())));
        }
    }
    storm *= 1.0f - dry;
    moat = std::max(moat * (1.0f - storm), 1.8f * dry);
    const float wet = mix(std::min(moisture + air.wetness, CALM_WET) - MOAT_WET * moat, STORM_WET + STORM_LAND * land_.at(x, z).moisture, storm);
    CloudLocal out;
    out.lift = COVERAGE_LIFT * air.coverage + FIELD_LIFT * (field - 0.5f) + STORM_LIFT * storm - MOAT_LIFT * moat;
    /* It makes its own cloud, even in a clear sky. */
    out.lift = std::max(out.lift, mix(out.lift, STORM_LEAST, storm));
    out.wet = wet;
    out.deck = smoothstep(DECK_ONSET, DECK_FULL, air.inversion) * (1.0f - smoothstep(DECK_DRY, DECK_BROKEN, wet));
    out.instability = air.instability;
    out.base = air.base;
    out.grow = smoothstep(GROW_FROM, GROW_FREE, air.instability) * smoothstep(0.35f, 0.75f, field) * (1.0f - air.inversion);
    out.mid = air.mid;
    out.high = air.high;
    return out;
}

std::vector<Storm> CloudField::storms(const State& state, double x, double z, double range) const {
    return storms_.near(x, z, state.seconds, state.day, range, state.summoned, [&](double bx, double bz, double born, float day) {
        return airOver(LandMap::NEUTRAL, {state.mode, state.zones, born, day}, bx, bz);
    });
}

float CloudField::gloom(const State& state, double x, double z) const {
    const double cx = cloudX(x, state.seconds), cz = cloudZ(z, state.seconds);
    float out = 0.0f;
    for (const Storm& s : storms(state, x, z, 1000.0)) {
        if (s.super) out = std::max(out, s.strength(state.seconds) * updraft(s, static_cast<float>(cx - s.x), static_cast<float>(cz - s.z)));
    }
    return out;
}

Air CloudField::airOver(const Land& land, const State& state, double x, double z) const {
    Air a = masses_.at(state.mode, x, z, state.seconds, state.day, land);
    for (const Zone& zone : state.zones) {
        const auto d = static_cast<float>(std::hypot(x - zone.x, z - zone.z));
        const float w = 1.0f - smoothstep(zone.radius * (1.0f - ZONE_EDGE), zone.radius, d);
        if (w > 0.0f) a = lerp(a, masses_.at(zone.mode, x, z, state.seconds, state.day, land), w);
    }
    if (!std::isnan(forcedInversion_)) a.inversion = forcedInversion_;
    return a;
}

} // namespace stonebreak::weather
