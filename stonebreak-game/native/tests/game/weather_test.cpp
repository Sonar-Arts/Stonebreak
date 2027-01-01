// The weather's own pieces that no Java class shows: the arithmetic under it, how weathers are mixed, and a relief's worker. What the whole of it gives
// is compared with the Java it was in the game's tests (CloudFieldParityTest and its like).
#include "check.hpp"

#include "game/java_math.hpp"
#include "game/weather/clouds.hpp"
#include "game/weather/lightning.hpp"
#include "game/weather/relief.hpp"
#include "game/weather/weather.hpp"

#include "java_compat.hpp"

#include <bit>
#include <cmath>
#include <limits>
#include <numbers>
#include <thread>

using namespace stonebreak;

namespace {

struct Hash {
    uint64_t h = 0xcbf29ce484222325ull;
    void put(double v) { h = (h ^ std::bit_cast<uint64_t>(v)) * 0x100000001b3ull; }
};

// The hashes are of java.lang.StrictMath's answers to the same numbers.
void arithmetic() {
    JavaRandom random(7);
    const auto next = [&] { return random.nextDouble() - 0.5; };
    constexpr double TURN[] = {1, 10, 1000, 1.6e6}, POWER[] = {1, 50, 1500}, SIZE[] = {1, 1e-310, 1e-170, 1e300, 1e9};
    constexpr int COUNT = 400000;
    Hash sin, cos, exp, hypot, near;
    for (int i = 0; i < COUNT; i++) sin.put(java::sin(next() * TURN[i % 4]));
    for (int i = 0; i < COUNT; i++) cos.put(java::cos(next() * TURN[i % 4]));
    for (int i = 0; i < COUNT; i++) exp.put(java::exp(next() * POWER[i % 3]));
    for (int i = 0; i < COUNT; i++) {
        const double x = next() * SIZE[i % 5], y = next() * SIZE[i / 5 % 5];
        hypot.put(java::hypot(x, y));
    }
    constexpr double PI = std::numbers::pi;
    for (const double x : {PI / 2, -PI / 2, PI, -PI, 3 * PI / 2, 100 * PI, 0.0, -0.0, 1e-10, 0.3, 0.79}) {
        near.put(java::sin(x));
        near.put(java::cos(x));
    }
    CHECK(sin.h == 0x33e94e4eaf4cddb2);
    CHECK(cos.h == 0x8c21c6710b991372);
    CHECK(exp.h == 0x24e9ddef400e0f74);
    CHECK(hypot.h == 0xa3710f931aa9c67d);
    CHECK(near.h == 0x0e74693d534e70eb);

    const float nan = std::numeric_limits<float>::quiet_NaN();
    CHECK(std::isnan(java::max(nan, 1)) && std::isnan(java::max(1, nan)) && std::isnan(java::min(nan, 1)) && std::isnan(java::clamp(nan, 0, 1)));
    CHECK(std::signbit(java::min(0.0f, -0.0f)) && std::signbit(java::min(-0.0f, 0.0f)));
    CHECK(!std::signbit(java::max(0.0f, -0.0f)) && !std::signbit(java::max(-0.0f, 0.0f)));
    CHECK(java::to_long(1e300) == std::numeric_limits<int64_t>::max() && java::to_long(-1e300) == std::numeric_limits<int64_t>::min() && java::to_long(NAN) == 0);
    CHECK(java::long_div(-1, 64) == -1 && java::long_mod(-1, 64) == 63 && java::long_div(-64, 64) == -1 && java::long_mod(-64, 64) == 0);
}

void numbers() {
    constexpr double INF = std::numeric_limits<double>::infinity();
    CHECK(java::parse_double(" -12.5e1f ") == -125.0);
    CHECK(java::parse_double("+.5") == 0.5 && java::parse_double("5.") == 5.0);
    CHECK(java::parse_double("-Infinity") == -INF && std::isnan(*java::parse_double("NaN")));
    CHECK(java::parse_double("1e999") == INF && java::parse_double("-1e-999") == 0.0 && std::signbit(*java::parse_double("-1e-999")));
    CHECK(java::parse_double("0." + std::string(400, '0') + "1") == 0.0 && java::parse_double(std::string(400, '9')) == INF);
    for (const char* wrong : {"", " ", "-", "--1", "+-1", "1e", "e1", ".", "f", "inf", "nan", "1 2", "1,2", "0x1p3"}) CHECK(!java::parse_double(wrong));
}

void mixing() {
    const Bias bias{0.1f, 0.2f, 0.6f, 0.5f};
    const Bias piled = weather::plus(bias, 0.5f);
    CHECK(piled.coverage == 0.6f && piled.wetness == 0.2f && piled.inversion == 0.6f && piled.instability == 0.5f);  // terrain leaves the lid alone
    const Bias half = weather::mixed(bias, {0.3f, 0, 1, 0.5f}, 0.5f);
    CHECK(std::abs(half.coverage - 0.2f) < 1e-6f && std::abs(half.wetness - 0.1f) < 1e-6f && std::abs(half.inversion - 0.8f) < 1e-6f);
    const Bias none = weather::mixed(bias, weather::mode_bias(SBG_WEATHER_STORM), 0);
    CHECK(none.coverage == bias.coverage && none.wetness == bias.wetness && none.inversion == bias.inversion && none.instability == bias.instability);
}

void lightning_by_frames() {
    const auto storm = [](double, double, double) { return Column{1, SBG_CLOUD_CUMULONIMBUS, 152, 288, 1, 1}; };
    const auto whole = lightning::between(11, 500, 510, 40, -70, 4000, storm);
    size_t sliced = 0;
    for (double t = 500; t < 510; t += 1.0 / 64) {
        for (const sbg_strike& s : lightning::between(11, t, t + 1.0 / 64, 40, -70, 4000, storm)) CHECK(sliced < whole.size() && whole[sliced++].seed == s.seed);
    }
    CHECK(!whole.empty() && sliced == whole.size());
    CHECK(lightning::between(11, 500, 510, 40, -70, 4000, [](double, double, double) { return Column{1, SBG_CLOUD_NIMBOSTRATUS, 160, 200, 1, 0.7f}; }).empty());
    CHECK(lightning::between(11, 510, 510, 40, -70, 4000, storm).empty());
    CHECK(lightning::between(11, -1e7, 510, 40, -70, 4000, storm).size() == whole.size());  // only the last ten seconds
}

void a_reliefs_worker() {
    TerrainRelief relief(1);
    int asked = 0;
    std::thread worker([&] {
        const std::vector<int32_t> flat(size_t{SBG_RELIEF_TILE} * SBG_RELIEF_TILE, 90);
        while (const auto tile = relief.next()) {
            asked++;
            relief.heights(*tile, flat.data());
        }
    });
    relief.focus({TerrainRelief::tile_of(-5, 5)});
    const auto wait = [&](TilePos tile) {
        while (relief.tile(tile) == nullptr) std::this_thread::yield();
    };
    wait({-1, 0});
    for (int32_t x = -2; x <= 0; x++) {
        for (int32_t z = -1; z <= 1; z++) wait({x, z});
    }
    CHECK(relief.at(-5, 5).height == 90 && relief.at(-5, 5).steer == 0);
    relief.focus({});  // nobody is anywhere
    while (relief.tile({-1, 0}) != nullptr) std::this_thread::yield();
    CHECK(relief.at(-5, 5).height == 0);
    relief.close();
    worker.join();
    CHECK(asked == 25);  // three by three tiles and what lies around them, each once
    CHECK(!relief.next());
}

}  // namespace

int main() {
    arithmetic();
    numbers();
    mixing();
    lightning_by_frames();
    a_reliefs_worker();
    return report();
}
