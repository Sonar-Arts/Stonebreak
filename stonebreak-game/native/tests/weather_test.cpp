/* The clouds (src/weather/): layouts that never come back, the mix of skies, rain and lightning under the clouds that
 * make them, and the client's map against the field itself. Prints what it measured. */
#include "weather/cloud_light.hpp"
#include "weather/lightning.hpp"
#include "weather/pattern_store.hpp"
#include "weather/weather_map.hpp"

#include <atomic>
#include <cstdio>
#include <thread>
#include <vector>

using namespace stonebreak::weather;

namespace {
int failures = 0;

void check(bool ok, const char* what) {
    if (ok) return;
    failures++;
    std::printf("FAILED: %s\n", what);
}

constexpr int64_t SEED = 987654321;
constexpr double AUTO_SAMPLE_SECONDS = 4100.0;

/* About how much of the sky is cloud where the coverage is `cover`: the noise that must clear 1 - cover is spread about
 * 0.5. */
float drawn(float cover) { return smoothstep(0.2f, 0.8f, cover); }

/* The cover of a square of sky about (x, z), a column every 96 blocks. */
std::vector<float> sky(const CloudField& f, const CloudLocal& w, double x, double z, double t) {
    std::vector<float> out;
    for (int j = 0; j < 80; j++)
        for (int i = 0; i < 80; i++) out.push_back(f.column(w, x + 96.0 * i, z + 96.0 * j, t).cover);
    return out;
}

double correlation(const std::vector<float>& a, const std::vector<float>& b) {
    double ma = 0, mb = 0;
    for (size_t i = 0; i < a.size(); i++) { ma += static_cast<double>(a[i]); mb += static_cast<double>(b[i]); }
    ma /= static_cast<double>(a.size());
    mb /= static_cast<double>(a.size());
    double ab = 0, aa = 0, bb = 0;
    for (size_t i = 0; i < a.size(); i++) {
        const double p = static_cast<double>(a[i]) - ma, q = static_cast<double>(b[i]) - mb;
        ab += p * q; aa += p * p; bb += q * q;
    }
    return ab / std::sqrt(aa * bb + 1e-12);
}

double mean(const std::vector<float>& a) {
    double m = 0;
    for (float v : a) m += static_cast<double>(v);
    return m / static_cast<double>(a.size());
}

void layoutsNeverComeBack() {
    const CloudField f(SEED);
    const CloudLocal fair{0.1f, 0.2f, 0.0f, 0.5f};
    /* Riding along with the wind, and standing still. */
    const auto now = sky(f, fair, 0, 0, 0);
    const auto along = [&](double t) { return sky(f, fair, WIND_X * t, WIND_Z * t, t); };
    std::printf("layout with the wind: 1 min %.2f, 5 min %.2f, 10 min %.2f; from the ground: 1 min %.2f, 10 min %.2f\n",
                correlation(now, along(60)), correlation(now, along(300)), correlation(now, along(600)),
                correlation(now, sky(f, fair, 0, 0, 60)), correlation(now, sky(f, fair, 0, 0, 600)));
    check(correlation(now, along(60)) > 0.8, "clouds change gently from minute to minute");
    check(std::abs(correlation(now, along(600))) < 0.2, "a new layout after ten minutes, seen from the wind");
    check(std::abs(correlation(now, sky(f, fair, 0, 0, 600))) < 0.2, "a new layout after ten minutes, seen from the ground");
    std::vector<std::vector<float>> skies;
    for (int k = 0; k < 20; k++) skies.push_back(along(960.0 * k));
    double worst = 0;
    for (size_t a = 0; a < skies.size(); a++)
        for (size_t b = 0; b < a; b++) worst = std::max(worst, std::abs(correlation(skies[a], skies[b])));
    std::printf("most alike two of 20 later skies: %.2f\n", worst);
    check(worst < 0.3, "no layout comes back");
    double low = 1, high = 0;
    for (const auto& s : skies) { low = std::min(low, mean(s)); high = std::max(high, mean(s)); }
    std::printf("cover of the same weather over time: %.2f .. %.2f\n", low, high);
    check(high - low < 0.25, "turning into a new layout does not change how cloudy it is");
}

void epochsMeet() {
    const CloudField f(SEED);
    const CloudLocal fair{0.1f, 0.2f, 0.0f, 0.5f};
    float worst = 0;
    for (int k = 1; k < 5; k++) {
        for (int i = 0; i < 500; i++) {
            const double t = EPOCH_SECONDS * k;
            worst = std::max(worst, std::abs(f.column(fair, 37.0 * i, 11.0 * i, t - 0.02).cover - f.column(fair, 37.0 * i, 11.0 * i, t + 0.02).cover));
        }
    }
    check(worst < 0.03f, "nothing jumps where one epoch hands over to the next");
}

void skiesOfTheModes() {
    const CloudField f(SEED);
    double cover[5] = {}, rain[5] = {}, storm[5] = {}, tallest[5] = {};
    for (int m = 0; m < 4; m++) {
        int n = 0;
        for (int i = 0; i < 6000; i++) {
            const double x = 131.0 * (i % 100), z = 173.0 * (i / 100), t = 700.0 * (i % 7);
            const CloudColumn c = f.column(f.local(f.climate(static_cast<Mode>(m), {}, x, z, t), x, z, t), x, z, t);
            n++;
            cover[m] += static_cast<double>(c.cover);
            rain[m] += c.rain > 0.1f ? 1 : 0;
            storm[m] += c.storm > 0.5f && c.cover > 0.5f ? 1 : 0;
            if (c.cover > 0) tallest[m] = std::max(tallest[m], static_cast<double>(c.top));
            check(c.base >= shared::CLOUD_SLAB_BOTTOM && c.top <= shared::CLOUD_SLAB_TOP && c.top > c.base, "columns stay in the slab");
        }
        cover[m] /= n; rain[m] /= n; storm[m] /= n;
        std::printf("mode %d: cover %.2f, raining %.2f, storm %.2f, tallest %.0f\n", m, cover[m], rain[m], storm[m], tallest[m]);
    }
    check(cover[0] < 0.05 && rain[0] <= 0, "CLEAR is clear and dry");
    check(cover[1] > 0.3 && cover[1] < 0.65, "CLOUDY is broken cloud");
    check(cover[2] > cover[1] && cover[3] > cover[2], "RAIN and STORM are cloudier");
    check(rain[1] < 0.05 && rain[2] > 0.25 && rain[3] > rain[2], "it rains when it should");
    check(storm[2] < 0.12 && storm[3] > 0.15, "it storms when it should");
}

/* AUTO's mix of skies, seen from the ground: the share of cloudy columns within 1500 blocks. */
void climatology() {
    std::atomic<int> clear{0}, overcast{0}, skies{0}, next{0};
    std::atomic<long> rain{0}, storm{0}, columns{0}, deck{0};
    const auto work = [&] {
        const CloudField f(SEED);
        for (int k; (k = next.fetch_add(1)) < 600;) {
            const double t = AUTO_SAMPLE_SECONDS * k, ox = 7000.0 * (k % 13);
            double cloudy = 0;
            int n = 0;
            for (double x = -1500; x <= 1500; x += 110) {
                for (double z = -1500; z <= 1500; z += 110) {
                    if (x * x + z * z > 1500.0 * 1500.0) continue;
                    const Climate climate = f.climate(Mode::Auto, {}, ox + x, z, t);
                    const CloudColumn c = f.column(f.local(climate, ox + x, z, t), ox + x, z, t);
                    n++;
                    cloudy += static_cast<double>(drawn(c.cover));
                    rain += c.rain > 0.1f ? 1 : 0;
                    storm += c.storm > 0.5f && c.cover > 0.5f ? 1 : 0;
                    deck += c.deck > 0.5f ? 1 : 0;
                }
            }
            columns += n;
            const double share = cloudy / n;
            clear += share < 0.08 ? 1 : 0;
            overcast += share > 0.85 ? 1 : 0;
            skies++;
        }
    };
    {
        std::vector<std::jthread> threads;
        for (int i = 0; i < 6; i++) threads.emplace_back(work);
    }
    const double s = skies, c = static_cast<double>(columns);
    const double clearShare = clear / s, overcastShare = overcast / s, rainShare = static_cast<double>(rain) / c, stormShare = static_cast<double>(storm) / c;
    std::printf("auto: clear %.2f, scattered or broken %.2f, overcast %.2f; rain %.3f, storm %.4f, deck %.2f\n", clearShare,
                1 - clearShare - overcastShare, overcastShare, rainShare, stormShare, static_cast<double>(deck) / c);
    check(clearShare > 0.08 && clearShare < 0.24, "some skies are clear");
    check(1 - clearShare - overcastShare > 0.5, "most skies are scattered or broken cloud");
    check(overcastShare > 0.15 && overcastShare < 0.35, "some are overcast");
    check(rainShare > 0.06 && rainShare < 0.14, "it rains on a point about a tenth of the time");
    check(stormShare > 0.008 && stormShare < 0.035, "it storms there one to three percent of it");
}

void seaOfClouds() {
    const CloudField f(SEED);
    float thinnest = 1, low = 1e9f, high = 0;
    double broken = 0;
    int gaps = 0, n = 0;
    for (int i = 0; i < 6000; i++) {
        const double x = 41.0 * (i % 80), z = 47.0 * (i / 80);
        const CloudColumn full = f.column({0.0f, 0.2f, 1.0f, 0.2f}, x, z, 100);
        const CloudColumn weak = f.column({0.0f, 0.2f, 0.25f, 0.2f}, x, z, 100);
        thinnest = std::min(thinnest, full.cover);
        low = std::min(low, full.top);
        high = std::max(high, full.top);
        broken += static_cast<double>(weak.cover);
        gaps += weak.cover < 0.6f ? 1 : 0;
        n++;
    }
    std::printf("full deck: thinnest %.2f, tops %.0f..%.0f; weak deck: cover %.2f, gaps %.2f\n", static_cast<double>(thinnest),
                static_cast<double>(low), static_cast<double>(high), broken / n, static_cast<double>(gaps) / n);
    check(thinnest > 0.9f, "a full deck has no holes");
    check(high - low < 30, "and a level top");
    check(gaps > n / 20, "a weak one breaks up");
}

void rainIsSmooth() {
    const CloudField f(SEED);
    float worst = 0, most = 0;
    for (int z = 0; z < 4000; z += 397) {
        float last = -1;
        for (int x = 0; x < 2000; x++) {
            const float r = f.column({0.35f, 0.72f, 0.0f, 0.5f}, x, z, 50).rain;
            if (last >= 0) worst = std::max(worst, std::abs(r - last));
            most = std::max(most, r);
            last = r;
        }
    }
    std::printf("rain: most %.2f, steepest %.3f a block\n", static_cast<double>(most), static_cast<double>(worst));
    check(most > 0.5f && worst < 0.12f, "rain fades in over blocks");
}

void mapFollowsTheField() {
    const CloudField f(SEED);
    WeatherMap map;
    const std::vector<Zone> zones{{500, 500, 1500.0f, Mode::Storm}};
    const State state{Mode::Auto, zones, 3000};
    map.update(f, state, 200, -300, 0, true);
    float worst = 0;
    for (int i = 0; i < 400; i++) {
        const double x = -5000 + 25.0 * i, z = 3000 - 17.0 * i;
        worst = std::max(worst, std::abs(map.sample(x, z).lift - f.local(f.climate(state.mode, zones, x, z, 3000), x, z, 3000).lift));
    }
    std::printf("weather map against the field: lift off by at most %.3f\n", static_cast<double>(worst));
    check(worst < 0.12f, "the map is the field, smoothed");
    /* A new weather rolls in: part of the way in five seconds, nearly there in a minute. */
    const State clear{Mode::Clear, {}, 3000};
    const float before = map.sample(500, 500).lift;
    const int32_t version = map.version();
    for (int i = 0; i < 300; i++) map.update(f, clear, 200, -300, 1.0f / 60, false);
    const float five = map.sample(500, 500).lift;
    for (int i = 0; i < 3300; i++) map.update(f, clear, 200, -300, 1.0f / 60, false);
    const float minute = map.sample(500, 500).lift, target = f.local(f.climate(Mode::Clear, {}, 500, 500, 3000), 500, 500, 3000).lift;
    check(five < before && five > target + 0.4f * (before - target), "a new weather rolls in");
    check(std::abs(minute - target) < 0.05f * std::abs(before - target) + 0.05f, "and arrives");
    check(map.version() >= version + 55, "a full pass every second");
}

void patternIsTheField() {
    const CloudField f(SEED);
    PatternStore store(f);
    std::vector<uint32_t> cells(static_cast<size_t>(200) * 150);
    store.prepare(7, -50, -20, 128);
    store.fill(7, -60, -30, 200, 150, cells.data());
    bool same = true;
    for (int j = 0; j < 150; j++)
        for (int i = 0; i < 200; i++) same = same && cells[static_cast<size_t>(j * 200 + i)] == f.cell(7, -60 + i, -30 + j);
    check(same, "prepared cells are the field's");
}

void lightning() {
    const auto always = [](double, double, double) { return true; };
    const auto never = [](double, double, double) { return false; };
    const auto all = strikesBetween(SEED, 1000, 1008, 50, 60, 2000, always);
    auto parts = strikesBetween(SEED, 1000, 1003.7, 50, 60, 2000, always);
    const auto rest = strikesBetween(SEED, 1003.7, 1008, 50, 60, 2000, always);
    parts.insert(parts.end(), rest.begin(), rest.end());
    bool same = parts.size() == all.size();
    for (size_t i = 0; same && i < all.size(); i++) same = parts[i].seed == all[i].seed && parts[i].seconds == all[i].seconds;
    check(same, "frames do not change the strikes");
    check(strikesBetween(SEED, 1000, 1008, 50, 60, 2000, never).empty(), "no thundercloud, no lightning");
    int n = 0;
    for (int k = 0; k < 60; k++) n += static_cast<int>(strikesBetween(SEED, 10.0 * k, 10.0 * k + 10, 0, 0, 1000, always).size());
    std::printf("lightning: %.1f a minute within 1000 blocks of a sky all storm\n", n / 10.0);
    check(n > 60 && n < 250, "a storm strikes a few times a minute");
}

void sunlight() {
    float noon[96], low[96], set[96];
    bakeSunlight(1.0f, 1.0f, 1.0f, 32, noon);
    bakeSunlight(0.02f, 1.0f, 1.0f, 32, low);
    bakeSunlight(-0.04f, 1.0f, 1.0f, 32, set);
    check(std::abs(noon[0] - 1) < 0.02f && std::abs(noon[2] - 1) < 0.02f, "noon light is white");
    check(low[0] > 1.5f * low[2] && low[0] > 0.1f, "low light is red");
    check(set[0] == 0.0f && set[93] > 0.05f, "the high cloud keeps the sun longest");
    check(sunLightsHighestCloud(0.0f) && !sunLightsHighestCloud(-0.2f), "then it is night there too");
}
} // namespace

int main() {
    layoutsNeverComeBack();
    epochsMeet();
    skiesOfTheModes();
    climatology();
    seaOfClouds();
    rainIsSmooth();
    mapFollowsTheField();
    patternIsTheField();
    lightning();
    sunlight();
    std::printf(failures == 0 ? "weather: all good\n" : "weather: %d failed\n", failures);
    return failures == 0 ? 0 : 1;
}
