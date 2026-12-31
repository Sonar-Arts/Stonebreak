#include "lightning.hpp"

namespace stonebreak::weather {

namespace {
constexpr double BUCKET_SECONDS = 2.0;
constexpr double CELL_BLOCKS = 64.0;
/* Chance that a cell under a thundercloud strikes in a bucket. Real storms flash about 4 times a minute; this gives a
 * sky full of storm several strikes a minute within earshot, one clap at a time. */
constexpr double STRIKE_CHANCE = 0.0005;
/* A longer gap (a stall, a jump of the clock) skips the backlog. */
constexpr double MAX_WINDOW_SECONDS = 10.0;

double unit(uint64_t h) { return static_cast<double>(h >> 11) * 0x1.0p-53; }
} // namespace

std::vector<Strike> strikesBetween(int64_t seed, double from, double to, double x, double z, double range,
                                   const StormsAt& storms) {
    std::vector<Strike> out;
    if (to <= from) return out;
    from = std::max(from, to - MAX_WINDOW_SECONDS);
    const auto first = static_cast<int64_t>(std::floor(from / BUCKET_SECONDS)), last = static_cast<int64_t>(std::floor(to / BUCKET_SECONDS));
    for (int64_t bucket = first; bucket <= last; bucket++) {
        const double start = static_cast<double>(bucket) * BUCKET_SECONDS;
        const double cx = cloudX(x, start), cz = cloudZ(z, start);
        const auto cell = [](double v) { return static_cast<int64_t>(std::floor(v / CELL_BLOCKS)); };
        for (int64_t i = cell(cx - range); i <= cell(cx + range); i++) {
            for (int64_t j = cell(cz - range); j <= cell(cz + range); j++) {
                const uint64_t h = mix64(static_cast<uint64_t>(seed) ^ mix64(static_cast<uint64_t>(bucket)
                        ^ mix64(static_cast<uint64_t>(i) << 32 ^ (static_cast<uint64_t>(j) & 0xFFFFFFFFu))));
                if (unit(h) >= STRIKE_CHANCE * static_cast<double>(FIERCEST)) continue;
                const double seconds = start + unit(mix64(h + 1)) * BUCKET_SECONDS;
                if (seconds < from || seconds >= to) continue;
                const double sx = x + (static_cast<double>(i) + unit(mix64(h + 2))) * CELL_BLOCKS - cx;
                const double sz = z + (static_cast<double>(j) + unit(mix64(h + 3))) * CELL_BLOCKS - cz;
                /* Judged at the bucket's start, so everyone asks the same question. */
                if (std::hypot(sx - x, sz - z) > range
                    || unit(h) >= STRIKE_CHANCE * static_cast<double>(storms(sx, sz, start))) continue;
                out.push_back({seconds, sx, sz, mix64(h + 4)});
            }
        }
    }
    std::sort(out.begin(), out.end(), [](const Strike& a, const Strike& b) { return a.seconds < b.seconds; });
    return out;
}

} // namespace stonebreak::weather
