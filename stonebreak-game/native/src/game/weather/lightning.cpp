#include "game/weather/lightning.hpp"

#include "game/java.hpp"
#include "game/java_math.hpp"

#include <algorithm>
#include <cmath>

namespace stonebreak::lightning {

namespace {

constexpr double BUCKET_SECONDS = 2;
constexpr int32_t CELL = 64;  // blocks
// That a cell strikes in a bucket. Real thunderstorms flash about 4 times a minute; this gives a full STORM sky several a minute within earshot, so
// that thunder rolls one clap at a time.
constexpr double CHANCE = 0.0005;
constexpr double MAX_WINDOW_SECONDS = 10;  // of a longer gap (a stall, a jump of the clock) the rest is skipped

uint64_t mix(uint64_t z) {  // the end of SplitMix64
    z = (z ^ (z >> 30)) * 0xBF58476D1CE4E5B9ull;
    z = (z ^ (z >> 27)) * 0x94D049BB133111EBull;
    return z ^ (z >> 31);
}

double unit(uint64_t h) { return static_cast<double>(h >> 11) * 0x1.0p-53; }

}  // namespace

std::vector<sbg_strike> between(int64_t seed, double from, double to, double x, double z, double range, const Columns& columns) {
    std::vector<sbg_strike> out;
    if (to <= from) return out;
    from = std::max(from, to - MAX_WINDOW_SECONDS);
    const int64_t last = java::floor_long(to / BUCKET_SECONDS);
    for (int64_t bucket = java::floor_long(from / BUCKET_SECONDS); bucket <= last; bucket++) {
        const double start = static_cast<double>(bucket) * BUCKET_SECONDS;
        // Cells lie in cloud space, so a storm carries its lightning with it.
        const double drift_x = clouds::drift_x(start), drift_z = clouds::drift_z(start);
        const auto cell = [](double at) { return int64_t{java::to_int(std::floor(at / CELL))}; };
        const int64_t x1 = cell(x - drift_x + range), z1 = cell(z - drift_z + range);
        for (int64_t i = cell(x - drift_x - range); i <= x1; i++) {
            for (int64_t j = cell(z - drift_z - range); j <= z1; j++) {
                const uint64_t where = mix(static_cast<uint64_t>(i) << 32 ^ (static_cast<uint64_t>(j) & 0xFFFFFFFFull));
                const uint64_t h = mix(static_cast<uint64_t>(seed) ^ mix(static_cast<uint64_t>(bucket) * 0x9E3779B97F4A7C15ull ^ where));
                if (unit(h) >= CHANCE) continue;
                const double seconds = start + unit(mix(h + 1)) * BUCKET_SECONDS;
                if (seconds < from || seconds >= to) continue;
                const double sx = (static_cast<double>(i) + unit(mix(h + 2))) * CELL + drift_x;
                const double sz = (static_cast<double>(j) + unit(mix(h + 3))) * CELL + drift_z;
                if ((sx - x) * (sx - x) + (sz - z) * (sz - z) > range * range) continue;
                // By the cloud at the bucket's start, so that everybody asks the same question.
                const Column column = columns(sx, sz, start);
                if (clouds::clear(column) || clouds::TYPES[static_cast<size_t>(column.type)].storm == 0) continue;
                out.push_back({seconds, sx, sz, static_cast<int64_t>(mix(h + 4))});
            }
        }
    }
    std::stable_sort(out.begin(), out.end(), [](const sbg_strike& a, const sbg_strike& b) { return a.seconds < b.seconds; });
    return out;
}

}  // namespace stonebreak::lightning
