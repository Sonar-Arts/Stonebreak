#include "storms.hpp"

#include <algorithm>

namespace stonebreak::weather {

namespace {

/* The traits a seed draws, one after the other. */
class Dice {
public:
    explicit Dice(uint64_t seed) : state_(seed) {}
    float unit() { return static_cast<float>((state_ = mix64(state_ + 0x9E3779B97F4A7C15ULL)) >> 40) * 0x1.0p-24f; }
    float between(float lo, float hi) { return mix(lo, hi, unit()); }

private:
    uint64_t state_;
};

constexpr float RADIUS_MIN = 230.0f, RADIUS_MAX = 460.0f;
constexpr float SUPER_RADIUS_MIN = 270.0f, SUPER_RADIUS_MAX = 400.0f;
constexpr float TOP_MIN = 400.0f;
/* Tops from which the rising air meets the ceiling and spreads into an anvil, and how far its head stands out of it. */
constexpr float ANVIL_FROM = 500.0f, DOME = 34.0f;

/* A supercell: its top, which its head may bulge over by some fifty blocks; its base, high and dry; how low its wall cloud
 * hangs; and the seconds in which its great tower turns once. */
constexpr float SUPER_TOP_MIN = 700.0f, SUPER_TOP_MAX = 925.0f;
constexpr float SUPER_BASE_MIN = 192.0f, SUPER_BASE_MAX = 222.0f, WALL_MIN = 158.0f, WALL_MAX = 170.0f;
constexpr double TURN_MIN = 260.0, TURN_MAX = 480.0;
constexpr float SUMMON_LIFE = 2400.0f;

const float DOWNWIND = static_cast<float>(std::atan2(WIND_Z, WIND_X));

float pulse(float v, float from, float whole, float going, float gone) {
    return smoothstep(from, whole, v) * (1.0f - smoothstep(going, gone, v));
}

} // namespace

float Storm::strength(double seconds) const {
    const float age = static_cast<float>(seconds - born) / life;
    return room * (super ? pulse(age, 0.0f, 0.12f, 0.80f, 0.94f) : pulse(age, 0.0f, 0.18f, 0.80f, 1.0f));
}

float Storm::radius() const {
    return super ? Dice(seed).between(SUPER_RADIUS_MIN, SUPER_RADIUS_MAX) : Dice(seed).between(RADIUS_MIN, RADIUS_MAX);
}

Storm::Rain Storm::rain() const {
    if (!super) return {0.0f, 0.0f, 1.35f * radius()};
    Dice dice(seed ^ 0x5241494EULL);
    const float way = DOWNWIND + dice.between(-0.7f, 0.7f), wet = wetness();
    const float ahead = mix(1.55f, 1.05f, wet) * dice.between(0.92f, 1.08f) * radius();
    return {ahead * std::cos(way), ahead * std::sin(way), mix(0.60f, 1.30f, wet) * dice.between(0.9f, 1.1f) * radius()};
}

float Storm::wetness() const {
    return super ? Dice(seed ^ 0x57455454ULL).unit() : 1.0f;
}

Storm Storms::called(const Summon& s) {
    return {mix64(static_cast<uint64_t>(s.seed)), s.born, SUMMON_LIFE, cloudX(s.x, s.born), cloudZ(s.z, s.born), 1.0f, true};
}

float Storms::odds(const Air& air) {
    /* Moist, cloudy, unstable air, as CloudField::local has it storm. */
    return smoothstep(0.15f, 0.75f, air.coverage) * smoothstep(-0.32f, 0.12f, air.wetness) * smoothstep(0.48f, 0.80f, air.instability);
}

Storms::Candidate Storms::candidate(const Grid& grid, int64_t i, int64_t j, double seconds, int back) const {
    const uint64_t place = mix64(static_cast<uint64_t>(seed_) ^ grid.salt
            ^ mix64(static_cast<uint64_t>(i) << 32 ^ (static_cast<uint64_t>(j) & 0xFFFFFFFFu)));
    const double phase = static_cast<double>(Dice(place).unit());
    const double slot = std::floor(seconds / grid.slot - phase) - back;
    Dice dice(place ^ mix64(static_cast<uint64_t>(static_cast<int64_t>(slot))));
    Candidate c{};
    c.chance = dice.unit();
    c.storm.seed = mix64(place + 7 * static_cast<uint64_t>(static_cast<int64_t>(slot)) + 1);
    c.storm.born = (slot + phase) * grid.slot;
    c.storm.super = grid.super;
    c.storm.life = dice.between(static_cast<float>(grid.lifeMin), static_cast<float>(grid.lifeMax));
    c.storm.x = (static_cast<double>(i) + static_cast<double>(dice.between(0.15f, 0.85f))) * grid.cell;
    c.storm.z = (static_cast<double>(j) + static_cast<double>(dice.between(0.15f, 0.85f))) * grid.cell;
    return c;
}

StormBody Storms::body(const Storm& storm, double x, double z, double seconds) {
    const bool super = storm.super;
    const auto age = static_cast<float>(seconds - storm.born), part = age / storm.life;
    const float grown = smoothstep(0.0f, super ? 0.30f : 0.40f, part);
    const float wet = storm.wetness();
    Dice dice(storm.seed ^ 0x424F4459ULL);
    StormBody b{};
    b.x = static_cast<float>(storm.x - cloudX(x, seconds));
    b.z = static_cast<float>(storm.z - cloudZ(z, seconds));
    b.base = super ? mix(SUPER_BASE_MAX, SUPER_BASE_MIN, clamp(wet + dice.between(-0.3f, 0.3f), 0.0f, 1.0f)) : shared::CLOUD_STORM_BASE;
    b.strength = storm.strength(seconds);
    /* A supercell falls in from its foot: its anvil drifts on alone. */
    b.anvilStrength = super ? pulse(part, 0.0f, 0.12f, 0.88f, 1.0f) : b.strength;

    /* The wind up there blows a little aside of the wind below, another way in every storm, and tilts it. */
    const float turn = DOWNWIND + dice.between(-0.6f, 0.6f);
    b.windX = std::cos(turn);
    b.windZ = std::sin(turn);
    const float lean = super ? dice.between(-0.10f, 0.25f) : dice.between(-0.05f, 0.22f);
    b.leanX = lean * b.windX;
    b.leanZ = lean * b.windZ;

    const float radius = storm.radius() * mix(0.6f, 1.0f, grown);
    const float tall = clamp(dice.between(0.0f, 0.75f) + 0.45f * storm.vigour, 0.0f, 1.0f);
    const float full = super ? dice.between(SUPER_TOP_MIN, SUPER_TOP_MAX) : mix(TOP_MIN, shared::CLOUD_LOW_TOP, tall);
    const auto tower = [&](int k, float cx, float cz, float r, float height) {
        /* Towers do not rise all at once: each has its hour, and swells and sinks a little all its life. */
        const float hour = k == 0 ? 0.0f : dice.between(0.0f, 0.30f), swell = super && k == 0 ? 0.02f : 0.06f;
        const float rise = smoothstep(hour, hour + (super ? 0.30f : 0.40f), part)
                * (1.0f - swell + swell * std::sin(age / 70.0f + dice.between(0.0f, 6.28f)));
        b.cores[static_cast<size_t>(k)] = {cx, cz, r * mix(0.7f, 1.0f, rise), b.base + (full - b.base) * height * mix(0.25f, 1.0f, rise)};
    };
    const float great = (super ? mix(0.50f, 0.68f, wet) * dice.between(0.9f, 1.1f) : dice.between(0.55f, 0.80f)) * radius;
    tower(0, 0.0f, 0.0f, great, 1.0f);
    const float side = dice.between(0.0f, 6.28f);
    for (int k = 1; k <= 2; k++) {
        const float a = side + static_cast<float>(k) * dice.between(1.6f, 2.8f), d = dice.between(0.55f, 0.95f) * radius;
        tower(k, d * std::cos(a), d * std::sin(a), dice.between(0.35f, 0.60f) * radius * (super ? 0.8f : 1.0f),
              super ? dice.between(0.25f, 0.60f) : dice.between(0.50f, 0.90f));
    }
    if (super) {
        /* One stands over the rain. */
        const Storm::Rain rain = storm.rain();
        tower(1, dice.between(0.75f, 1.0f) * rain.x, dice.between(0.75f, 1.0f) * rain.z, dice.between(0.60f, 0.85f) * rain.radius * mix(0.6f, 1.0f, grown),
              mix(0.22f, 0.62f, wet) * dice.between(0.9f, 1.1f));
    }
    /* The flank: a row of younger towers, lower and lower, on the side the anvil does not cover. */
    const float row = turn + 3.14f + (dice.unit() < 0.5f ? -1.0f : 1.0f) * dice.between(0.3f, 1.3f);
    for (int k = 3; k < StormBody::CORES; k++) {
        const float n = static_cast<float>(k - 2), a = row + dice.between(-0.25f, 0.25f), d = (0.55f + 0.50f * n) * radius;
        tower(k, d * std::cos(a), d * std::sin(a), (0.50f - 0.07f * n) * radius * (super ? 0.85f : 1.0f),
              (0.80f - 0.19f * n) * dice.between(0.8f, 1.2f));
    }

    const float head = b.cores[0].top;
    const float spread = smoothstep(ANVIL_FROM - 40.0f, ANVIL_FROM + 40.0f, head) * (super ? smoothstep(0.15f, 0.45f, part) : smoothstep(0.22f, 0.65f, part));
    b.anvilTop = head - (super ? dice.between(45.0f, 85.0f) : DOME);
    b.anvilDepth = (super ? dice.between(95.0f, 165.0f) : dice.between(45.0f, 100.0f)) * mix(0.5f, 1.0f, spread);
    b.anvilLength = spread * (radius + (super ? dice.between(550.0f, 1150.0f) : dice.between(450.0f, 1150.0f)));
    b.anvilWidth = spread * (1.2f * radius + (super ? dice.between(0.40f, 0.80f) : dice.between(0.25f, 0.60f)) * b.anvilLength);
    b.noiseX = dice.between(0.0f, 4096.0f);
    b.noiseZ = dice.between(0.0f, 4096.0f);

    const Storm::Rain rain = storm.rain();
    if (super) {
        b.super = 1.0f;
        /* Most turn one way; one in eight the other. */
        const double way = dice.unit() < 0.125f ? -1.0 : 1.0;
        const double turns = (seconds - storm.born) / static_cast<double>(dice.between(static_cast<float>(TURN_MIN), static_cast<float>(TURN_MAX)));
        b.turn = static_cast<float>(way * 6.283185307179586 * (turns - std::floor(turns)));
        b.twist = static_cast<float>(way) * dice.between(0.0012f, 0.0040f);
        b.pouches = dice.unit() < 0.25f ? 0.0f : dice.between(16.0f, 44.0f) * smoothstep(0.22f, 0.40f, part);
        b.rainAhead = std::hypot(rain.x, rain.z);
        b.aheadX = rain.x / b.rainAhead;
        b.aheadZ = rain.z / b.rainAhead;
        /* The wall cloud hangs behind the rain, under the hardest of the updraft. */
        const float behind = std::atan2(-rain.z, -rain.x) + dice.between(-0.8f, 0.8f), out = dice.between(0.05f, 0.40f) * great;
        const float lowered = pulse(part, 0.25f, 0.40f, 0.70f, 0.82f) * (dice.unit() < 0.15f ? 0.35f : 1.0f);
        b.wallX = out * std::cos(behind);
        b.wallZ = out * std::sin(behind);
        b.wallRadius = dice.between(0.32f, 0.52f) * great;
        b.wallBottom = mix(b.base, dice.between(WALL_MIN, WALL_MAX), lowered);
        b.shelfRadius = 1.02f * rain.radius;
        b.shelf = pulse(part, 0.25f, 0.42f, 0.72f, 0.88f) * smoothstep(0.25f, 0.55f, wet) * dice.between(0.8f, 1.0f);
        /* The foot: plates stacked into a bell, over a waist that is slimmer the drier the storm. */
        b.bellRadius = mix(great, great * mix(2.10f, 1.60f, wet) * dice.between(0.88f, 1.12f), smoothstep(0.10f, 0.35f, part));
        b.bellHeight = dice.between(0.22f, 0.36f) * (full - b.base);
        b.waist = mix(0.62f, 0.95f, wet) * dice.between(0.92f, 1.05f);
        b.grooves = dice.between(26.0f, 58.0f);
        b.grooveLength = b.bellHeight / dice.between(2.2f, 4.4f);
        b.tail = lowered * (dice.unit() < 0.3f ? 0.0f : dice.between(0.9f, 1.6f) * great);
    }
    const float room = std::abs(lean) * (full - b.base) + 150.0f;
    b.towersReach = std::max({2.35f * radius, b.rainAhead + b.shelfRadius, 1.3f * b.bellRadius, b.tail + great}) + room;
    b.reach = std::max(b.towersReach, std::hypot(b.anvilLength, 0.6f * b.anvilWidth) + room);
    return b;
}

} // namespace stonebreak::weather
