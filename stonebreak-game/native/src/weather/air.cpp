#include "air.hpp"

#include "cloud_field.hpp"

namespace stonebreak::weather {

namespace {

/* AUTO's weather systems: blocks across, and seconds over which they change where they are. */
constexpr double SYSTEM_BLOCKS = 8000.0;
constexpr double COVERAGE_SECONDS = 1500.0, WETNESS_SECONDS = 2300.0, INVERSION_SECONDS = 2900.0;
constexpr double INSTABILITY_SECONDS = 4000.0;
/* AUTO's mix of skies, held by weather_test (climatology): mostly broken cumulus, rain on a point about a tenth of the
 * time, thunderstorms 1-3%. */
constexpr float COVERAGE_MEAN = 0.31f, COVERAGE_SWING = 3.3f;
constexpr float WETNESS_MEAN = -0.40f, WETNESS_FOLLOW = 0.32f, WETNESS_SWING = 0.50f;
constexpr float INVERSION_MEAN = 0.35f, INVERSION_SWING = 3.6f;
constexpr float INSTABILITY_SWING = 1.6f;
/* What a day of broken cloud goes without, so that the higher layers show through its gaps. */
constexpr float BROKEN_GAPS = 0.16f;
/* The middle and the high cloud: patches in most skies, more of them where there is more cloud. */
constexpr float MID_MEAN = 0.18f, MID_FOLLOW = 0.18f, HIGH_MEAN = 0.17f, HIGH_FOLLOW = 0.12f;

/* The masses of warm and cold air. */
constexpr double MASS_BLOCKS = 14000.0, MASS_SECONDS = 9000.0;
/* Blocks between the samples that say which way it gets warmer. */
constexpr double FRONT_PROBE = 400.0;
/* Contrast (noise a MASS_BLOCKS) from which two masses make a front, and a sharp one. */
constexpr float FRONT_FAINT = 0.5f, FRONT_SHARP = 1.3f;

/* The base of fair cloud, blocks, in moist air and in dry. */
constexpr float BASE_MOIST = 168.0f, BASE_DRY = 238.0f;

/* 1 from b to c, 0 outside a .. d. */
float band(float v, float a, float b, float c, float d) { return smoothstep(a, b, v) * (1.0f - smoothstep(c, d, v)); }

} // namespace

Air lerp(const Air& a, const Air& b, float t) {
    return {mix(a.coverage, b.coverage, t), mix(a.wetness, b.wetness, t), mix(a.inversion, b.inversion, t),
            mix(a.instability, b.instability, t), mix(a.base, b.base, t), mix(a.mid, b.mid, t), mix(a.high, b.high, t)};
}

float heating(float day) { return static_cast<float>(std::cos(6.283185307179586 * (static_cast<double>(day) - 0.36))); }

void LandMap::set(int32_t cellX, int32_t cellZ, const Land& land) {
    cells_[static_cast<uint64_t>(static_cast<uint32_t>(cellX)) << 32 | static_cast<uint32_t>(cellZ)] = land;
}

Land LandMap::cell(int64_t i, int64_t j) const {
    const auto found = cells_.find((static_cast<uint64_t>(i) & 0xFFFFFFFFu) << 32 | (static_cast<uint64_t>(j) & 0xFFFFFFFFu));
    return found == cells_.end() ? NEUTRAL : found->second;
}

Land LandMap::at(double x, double z) const {
    if (cells_.empty()) return NEUTRAL;
    const double u = x / CELL - 0.5, v = z / CELL - 0.5;
    const double i0 = std::floor(u), j0 = std::floor(v);
    const float fu = smoothstep(0.0f, 1.0f, static_cast<float>(u - i0)), fv = smoothstep(0.0f, 1.0f, static_cast<float>(v - j0));
    Land out{0.0f, 0.0f, 0.0f};
    for (int k = 0; k < 4; k++) {
        const int a = k & 1, b = k >> 1;
        const Land c = cell(static_cast<int64_t>(i0) + a, static_cast<int64_t>(j0) + b);
        const float w = (a != 0 ? fu : 1.0f - fu) * (b != 0 ? fv : 1.0f - fv);
        out.heat += w * c.heat;
        out.moisture += w * c.moisture;
        out.swing += w * c.swing;
    }
    return out;
}

AirMasses::AirMasses(int64_t seed) : systems_(seed ^ 0x434C494DLL, 2, 0.5, 2.0), masses_(seed ^ 0x4D415353LL, 1, 0.5, 2.0) {}

Front AirMasses::front(double x, double z, double seconds) const {
    const double cx = cloudX(x, seconds), cz = cloudZ(z, seconds);
    const auto warmth = [&](double dx, double dz) {
        return masses_.noise3D(static_cast<float>((cx + dx) / MASS_BLOCKS) + 0.31f, static_cast<float>((cz + dz) / MASS_BLOCKS) + 0.67f,
                               static_cast<float>(seconds / MASS_SECONDS));
    };
    const float here = warmth(0, 0);
    constexpr auto per = static_cast<float>(MASS_BLOCKS / FRONT_PROBE);
    const float gx = (warmth(FRONT_PROBE, 0) - here) * per, gz = (warmth(0, FRONT_PROBE) - here) * per;
    const float contrast = std::hypot(gx, gz);
    if (contrast < FRONT_FAINT) return {0.0f, 0.0f, 0.0f};
    /* The masses ride the wind: warmer air downwind means that it is the cold that is coming. */
    const float ahead = (gx * static_cast<float>(WIND_X) + gz * static_cast<float>(WIND_Z))
            / (contrast * static_cast<float>(std::hypot(WIND_X, WIND_Z)));
    const float sharp = smoothstep(FRONT_FAINT, FRONT_SHARP, contrast);
    return {here / contrast * static_cast<float>(MASS_BLOCKS), sharp * smoothstep(0.1f, 0.5f, ahead), sharp * smoothstep(0.1f, 0.5f, -ahead)};
}

Air AirMasses::free(double x, double z, double seconds) const {
    const auto rx = static_cast<float>(cloudX(x, seconds) / SYSTEM_BLOCKS), rz = static_cast<float>(cloudZ(z, seconds) / SYSTEM_BLOCKS);
    const auto time = [seconds](double period) { return static_cast<float>(seconds / period); };
    Air a{};
    a.coverage = clamp(COVERAGE_MEAN + COVERAGE_SWING * systems_.noise3D(rx + 0.31f, rz + 0.67f, time(COVERAGE_SECONDS)), -1.0f, 1.0f);
    /* Rain comes with cloud: the moist systems are the overcast ones. */
    a.wetness = clamp(WETNESS_MEAN + WETNESS_FOLLOW * a.coverage
            + WETNESS_SWING * systems_.noise3D(rz + 41.9f, time(WETNESS_SECONDS), rx + 0.53f), -0.5f, 0.5f);
    a.instability = 0.5f;
    a.mid = MID_MEAN + MID_FOLLOW * a.coverage;
    a.high = HIGH_MEAN + HIGH_FOLLOW * a.coverage;
    a.coverage -= BROKEN_GAPS * band(a.coverage, -0.1f, 0.15f, 0.3f, 0.5f);

    const Front f = front(x, z, seconds);
    const float d = f.distance;
    /* The cold air wedges in under the warm: steep, narrow, violent. */
    const float line = f.cold * band(d, -500.0f, -50.0f, 250.0f, 700.0f);
    const float behind = f.cold * band(d, -4500.0f, -3000.0f, -900.0f, -400.0f);
    a.coverage += 0.65f * line - 0.45f * behind;
    a.wetness += 0.42f * line - 0.12f * behind;
    a.instability += 0.35f * line + 0.15f * behind;
    a.high += 0.35f * f.cold * band(d, -300.0f, 100.0f, 700.0f, 1800.0f);
    /* The warm air climbs over the cold ahead of it, as its cloud comes down: high, middle, low. */
    a.high += 0.55f * f.warm * band(d, -4600.0f, -3400.0f, -2000.0f, -1000.0f);
    a.mid += 1.10f * f.warm * band(d, -3000.0f, -1900.0f, -900.0f, 0.0f);
    const float sheet = f.warm * band(d, -1500.0f, -900.0f, -100.0f, 400.0f);
    a.coverage = mix(a.coverage, 0.95f, sheet);
    a.wetness = mix(a.wetness, 0.16f, sheet);
    a.instability -= 0.55f * sheet;
    a.coverage = clamp(a.coverage, -1.0f, 1.0f);

    /* An inversion needs cloud to cap, and air too dry for convection to break it. */
    a.inversion = smoothstep(0.1f, 0.35f, a.coverage) * (1.0f - smoothstep(-0.15f, 0.1f, a.wetness))
            * clamp(INVERSION_MEAN + INVERSION_SWING * systems_.noise3D(rx + 23.71f, rz + 11.37f, time(INVERSION_SECONDS)), 0.0f, 1.0f);
    return a;
}

Air AirMasses::at(Mode mode, double x, double z, double seconds, float day, const Land& land) const {
    Air a{};
    switch (mode) {
        case Mode::Clear:  a = {-1.80f, -0.60f, 0.00f, 0.40f, 0.0f, -0.60f, -0.15f}; break;
        case Mode::Cloudy: a = { 0.10f, -0.32f, 0.00f, 0.55f, 0.0f,  0.10f,  0.10f}; break;
        case Mode::Rain:   a = { 0.50f,  0.09f, 0.00f, 0.40f, 0.0f,  0.30f,  0.10f}; break;
        case Mode::Storm:  a = { 0.60f,  0.40f, 0.00f, 0.80f, 0.0f,  0.10f,  0.25f}; break;
        case Mode::Auto:   a = free(x, z, seconds); break;
    }
    /* No two days alike: the instability wanders about the mode's own. */
    const float wander = INSTABILITY_SWING * systems_.noise3D(static_cast<float>(cloudX(x, seconds) / SYSTEM_BLOCKS) + 57.43f,
            static_cast<float>(cloudZ(z, seconds) / SYSTEM_BLOCKS) + 83.19f, static_cast<float>(seconds / INSTABILITY_SECONDS));
    const float sun = heating(day) * land.swing;
    a.instability = clamp(a.instability + wander + 0.30f * sun + 0.22f * land.heat, 0.0f, 1.0f);
    /* The heaps are the day's: they fill the sky in the afternoon, and by dawn most have gone. */
    a.coverage += 0.16f * sun * (1.0f - smoothstep(0.5f, 1.0f, a.coverage)) + 0.10f * land.moisture;
    a.wetness += 0.05f * sun + 0.09f * land.moisture;
    /* A night's cold ground, and a cold sea, put a lid on the air over them; a lid goes with stable air. */
    a.inversion *= clamp(1.0f - 0.35f * sun - 0.3f * land.heat, 0.0f, 1.3f);
    a.inversion = std::min(a.inversion, 1.0f);
    a.instability *= 1.0f - 0.5f * smoothstep(0.5f, 0.75f, a.inversion);
    const float dry = 0.45f - 0.8f * a.wetness - 0.45f * land.moisture + 0.12f * sun;
    a.base = mix(BASE_MOIST, BASE_DRY, clamp(dry, 0.0f, 1.0f));
    return a;
}

} // namespace stonebreak::weather
