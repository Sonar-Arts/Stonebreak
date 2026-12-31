/* The clouds (src/weather/): layouts that never come back, the mix of skies, rain and lightning under the clouds that
 * make them, and the client's map against the field itself. Prints what it measured. */
#include "weather/cloud_light.hpp"
#include "weather/lightning.hpp"
#include "weather/pattern_store.hpp"
#include "weather/weather_map.hpp"

#include <atomic>
#include <cstring>
#include <cstdio>
#include <mutex>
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

CloudLocal weather(float lift, float wet, float deck, float instability) {
    return {lift, wet, deck, instability, 190.0f, 0.5f, 0.1f, 0.1f};
}

/* Mid-morning: neither the height of the day's heat nor of the night's cold. */
constexpr float MORNING = 0.11f;

CloudLocal under(const CloudField& f, Mode mode, double x, double z, double t, float day = MORNING) {
    return f.local({mode, {}, t, day}, x, z);
}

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
    const CloudLocal fair = weather(0.1f, 0.2f, 0.0f, 0.5f);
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
    const CloudLocal fair = weather(0.1f, 0.2f, 0.0f, 0.5f);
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
            const CloudColumn c = f.column(under(f, static_cast<Mode>(m), x, z, t), x, z, t);
            n++;
            cover[m] += static_cast<double>(c.cover);
            rain[m] += c.rain > 0.1f ? 1 : 0;
            storm[m] += c.storm > 0.5f && c.cover > 0.5f ? 1 : 0;
            if (c.cover > 0) tallest[m] = std::max(tallest[m], static_cast<double>(c.top));
            check(c.base >= shared::CLOUD_SLAB_BOTTOM && c.top <= shared::CLOUD_LOW_TOP && c.top > c.base, "columns stay in the slab");
        }
        cover[m] /= n; rain[m] /= n; storm[m] /= n;
        std::printf("mode %d: cover %.2f, raining %.2f, storm %.2f, tallest %.0f\n", m, cover[m], rain[m], storm[m], tallest[m]);
    }
    check(cover[0] < 0.05 && rain[0] <= 0, "CLEAR is clear and dry");
    check(cover[1] > 0.3 && cover[1] < 0.65, "CLOUDY is broken cloud");
    check(cover[2] > cover[1] && cover[3] > cover[2], "RAIN and STORM are cloudier");
    check(rain[1] < 0.05 && rain[2] > 0.25 && rain[3] > rain[2], "it rains when it should");
    check(storm[2] < 0.05 && storm[3] > 0.07, "it storms when it should");
}

/* AUTO's mix of skies, seen from the ground: the share of cloudy columns within 1500 blocks. */
void climatology() {
    std::atomic<int> clear{0}, overcast{0}, layered{0}, skies{0}, next{0};
    std::atomic<long> rain{0}, storm{0}, columns{0}, deck{0};
    const auto work = [&] {
        const CloudField f(SEED);
        for (int k; (k = next.fetch_add(1)) < 600;) {
            const double t = AUTO_SAMPLE_SECONDS * k, ox = 7000.0 * (k % 13);
            double cloudy = 0, middle = 0, high = 0;
            int n = 0;
            for (double x = -1500; x <= 1500; x += 110) {
                for (double z = -1500; z <= 1500; z += 110) {
                    if (x * x + z * z > 1500.0 * 1500.0) continue;
                    const CloudColumn c = f.column(under(f, Mode::Auto, ox + x, z, t, static_cast<float>(k % 24) / 24.0f), ox + x, z, t);
                    n++;
                    cloudy += static_cast<double>(drawn(c.cover));
                    middle += static_cast<double>(drawn(c.mid));
                    high += static_cast<double>(drawn(c.high));
                    rain += c.rain > 0.1f ? 1 : 0;
                    storm += c.storm > 0.5f && c.cover > 0.5f ? 1 : 0;
                    deck += c.deck > 0.5f ? 1 : 0;
                }
            }
            columns += n;
            const double share = cloudy / n;
            clear += share < 0.08 ? 1 : 0;
            overcast += share > 0.85 ? 1 : 0;
            /* Low cloud, and higher cloud in a tenth of the sky or more, seen through its gaps. */
            layered += share > 0.08 && (1 - share) * std::max(middle, high) / n > 0.1 ? 1 : 0;
            skies++;
        }
    };
    {
        std::vector<std::jthread> threads;
        for (int i = 0; i < 6; i++) threads.emplace_back(work);
    }
    const double s = skies, c = static_cast<double>(columns);
    const double clearShare = clear / s, overcastShare = overcast / s, rainShare = static_cast<double>(rain) / c, stormShare = static_cast<double>(storm) / c;
    std::printf("auto: clear %.2f, scattered or broken %.2f, overcast %.2f, layered %.2f; rain %.3f, storm %.4f, deck %.2f\n", clearShare,
                1 - clearShare - overcastShare, overcastShare, layered / s, rainShare, stormShare, static_cast<double>(deck) / c);
    check(clearShare > 0.08 && clearShare < 0.24, "some skies are clear");
    check(1 - clearShare - overcastShare > 0.5, "most skies are scattered or broken cloud");
    check(overcastShare > 0.12 && overcastShare < 0.35, "some are overcast");
    check(layered / s > 0.35, "higher cloud shows through the gaps of the low in many");
    check(rainShare > 0.06 && rainShare < 0.14, "it rains on a point about a tenth of the time");
    check(stormShare > 0.008 && stormShare < 0.035, "it storms there one to three percent of it");
}

/* How often it is this way over AUTO's skies: a column a time, at an hour, over a land. */
struct Share { double heaps = 0, storm = 0, rain = 0, base = 0; };

Share share(float day, const Land& land) {
    Share sum;
    std::mutex adding;
    std::atomic<int> next{0};
    constexpr int SKIES = 500, COLUMNS = 60;
    const auto work = [&] {
        CloudField f(SEED);
        for (int k; (k = next.fetch_add(1)) < SKIES;) {
            const double t = AUTO_SAMPLE_SECONDS * k, x = 7000.0 * (k % 13);
            for (int i = -1; i < 9; i++) for (int j = -1; j < 9; j++)
                f.land().set(static_cast<int32_t>(x / LandMap::CELL) + i, j, land);
            Share s;
            for (int i = 0; i < COLUMNS; i++) {
                const double cx = x + 230.0 * (i % 10), cz = 230.0 * (i / 10);
                const CloudColumn c = f.column(under(f, Mode::Auto, cx, cz, t, day), cx, cz, t);
                s.heaps += static_cast<double>(drawn(c.cover)) * static_cast<double>(c.top - c.base) / 100.0;
                s.storm += c.storm > 0.5f ? 1 : 0;
                s.rain += c.rain > 0.1f ? 1 : 0;
                s.base += static_cast<double>(c.base);
            }
            const std::lock_guard lock(adding);
            sum.heaps += s.heaps / (SKIES * COLUMNS); sum.storm += s.storm / (SKIES * COLUMNS);
            sum.rain += s.rain / (SKIES * COLUMNS); sum.base += s.base / (SKIES * COLUMNS);
        }
    };
    std::vector<std::jthread> threads;
    for (int i = 0; i < 6; i++) threads.emplace_back(work);
    threads.clear();
    return sum;
}

void landAndClock() {
    constexpr Land DESERT{0.9f, -0.9f, 1.0f}, SEA{0.0f, 0.7f, 0.1f}, SWAMP{0.2f, 0.8f, 0.7f};
    const Share noon = share(0.36f, LandMap::NEUTRAL), night = share(0.86f, LandMap::NEUTRAL);
    const Share seaDay = share(0.36f, SEA), seaNight = share(0.86f, SEA), desert = share(0.36f, DESERT), swamp = share(0.36f, SWAMP);
    const auto say = [](const char* what, const Share& s) {
        std::printf("%-15s heaps %.2f, rain %.3f, storm %.4f, base %.0f\n", what, s.heaps, s.rain, s.storm, s.base);
    };
    say("afternoon", noon); say("night", night); say("sea by day", seaDay); say("sea by night", seaNight); say("desert", desert); say("swamp", swamp);
    check(noon.heaps > 1.25 * night.heaps, "heaps are the day's");
    check(noon.storm > 1.3 * night.storm, "so are storms");
    check(seaDay.heaps - seaNight.heaps < 0.5 * (noon.heaps - night.heaps), "the sea keeps its weather through the night");
    check(swamp.rain > 1.5 * desert.rain && swamp.storm > 1.5 * desert.storm, "it rains on wet land, not on the desert");
    check(desert.base > swamp.base + 15, "and dry air lifts the clouds");
}

/* What a place sees as a front of either kind comes over it. */
void fronts() {
    struct Leg { double high = 0, mid = 0, rain = 0, storm = 0, cover = 0; int n = 0; };
    constexpr int LEGS = 14;
    constexpr float FROM = -5000.0f, LEG = 500.0f;
    Leg cold[LEGS], warm[LEGS];
    std::mutex adding;
    std::atomic<int> next{0};
    double fronted = 0;
    const auto work = [&] {
        const CloudField f(SEED);
        const AirMasses masses(SEED);
        for (int k; (k = next.fetch_add(1)) < 40000;) {
            const double x = 911.0 * (k % 200), z = 1733.0 * (k / 200), t = 977.0 * (k % 37);
            const Front front = masses.front(x, z, t);
            const auto leg = static_cast<int>(std::floor((front.distance - FROM) / LEG));
            if (leg < 0 || leg >= LEGS || std::max(front.cold, front.warm) < 0.7f) continue;
            const CloudColumn c = f.column(under(f, Mode::Auto, x, z, t), x, z, t);
            const std::lock_guard lock(adding);
            Leg& l = (front.cold > front.warm ? cold : warm)[leg];
            l.high += static_cast<double>(c.high); l.mid += static_cast<double>(c.mid); l.rain += c.rain > 0.1f ? 1 : 0;
            l.storm += c.storm > 0.5f ? 1 : 0; l.cover += static_cast<double>(c.cover); l.n++;
            fronted++;
        }
    };
    {
        std::vector<std::jthread> threads;
        for (int i = 0; i < 6; i++) threads.emplace_back(work);
    }
    const auto most = [](const Leg* legs, double Leg::* part) {
        int best = 0;
        for (int i = 1; i < LEGS; i++) if (legs[i].*part / std::max(legs[i].n, 1) > legs[best].*part / std::max(legs[best].n, 1)) best = i;
        return best;
    };
    for (const Leg* legs : {warm, cold}) {
        std::printf("%s front, blocks into the warm air: high mid cover rain storm\n", legs == warm ? "warm" : "cold");
        for (int i = 0; i < LEGS; i++) {
            const double n = std::max(legs[i].n, 1);
            std::printf("  %6.0f %5d  %.2f %.2f %.2f %.2f %.3f\n", static_cast<double>(FROM + LEG * static_cast<float>(i)), legs[i].n,
                        legs[i].high / n, legs[i].mid / n, legs[i].cover / n, legs[i].rain / n, legs[i].storm / n);
        }
    }
    check(most(warm, &Leg::high) < most(warm, &Leg::mid) && most(warm, &Leg::mid) < most(warm, &Leg::rain),
          "a warm front is announced by cirrus, then altostratus, then it rains");
    const int line = most(cold, &Leg::storm);
    check(line == 9 || line == 10, "a cold front storms along its line");
    check(cold[line].storm / cold[line].n > 2.0 * warm[most(warm, &Leg::rain)].storm / warm[most(warm, &Leg::rain)].n, "more than a warm one");
    check(cold[6].cover / cold[6].n < 0.8 * cold[line].cover / cold[line].n, "and clears behind");
}

/* Heaps of every size in one sky, and no two skies alike. */
void sizes() {
    const CloudField f(SEED);
    double tallest = 0, low = 0, tall = 0, n = 0;
    for (int k = 0; k < 40; k++) {
        const double t = 4100.0 * k;
        for (int i = 0; i < 900; i++) {
            const double x = 150.0 * (i % 30), z = 150.0 * (i / 30);
            const CloudLocal w = under(f, Mode::Cloudy, x, z, t, 0.36f);
            const CloudColumn c = f.column(w, x, z, t);
            check(c.top <= shared::cloudCeiling(w) + 0.01f, "nothing grows over the ceiling");
            check(c.rain > 0.0f || c.base >= w.base - shared::CLOUD_BASE_SPREAD - 0.01f, "nor hangs under what the map says");
            if (c.cover < 0.4f || c.deck > 0.1f) continue;
            const auto height = static_cast<double>(c.top - c.base);
            tallest = std::max(tallest, height);
            low += height < 90 ? 1 : 0;
            tall += height > 230 ? 1 : 0;
            n++;
        }
    }
    std::printf("heaps of a cloudy afternoon: %.2f under 90 blocks, %.2f over 230, tallest %.0f\n", low / n, tall / n, tallest);
    check(low / n > 0.03 && tall / n > 0.05 && tall / n < 0.45 && tallest > 330, "small ones and towers");
}

/* Clouds stand in groups: where there are any there are plenty, and little of the sky has so few that they are lone specks. */
void groups() {
    const CloudField f(SEED);
    int specks = 0, headSpecks = 0, clouds = 0, heads = 0;
    for (int k = 0; k < 40; k++) {
        const double t = 4100.0 * k;
        for (int i = 0; i < 900; i++) {
            const double x = 150.0 * (i % 30), z = 150.0 * (i / 30);
            const CloudColumn c = f.column(under(f, Mode::Cloudy, x, z, t), x, z, t);
            clouds += c.cover > 0.05f ? 1 : 0;
            specks += c.cover > 0.05f && c.cover < 0.4f ? 1 : 0;
            heads += c.mid > 0.05f ? 1 : 0;
            headSpecks += c.mid > 0.05f && c.mid < 0.4f ? 1 : 0;
        }
    }
    const double low = static_cast<double>(specks) / clouds, mid = static_cast<double>(headSpecks) / heads;
    std::printf("specks: %.2f of the cloudy sky, %.2f of the middle layer's\n", low, mid);
    check(low < 0.33 && mid < 0.42, "clouds stand in groups");
}

void seaOfClouds() {
    const CloudField f(SEED);
    float thinnest = 1, low = 1e9f, high = 0;
    double broken = 0;
    int gaps = 0, n = 0;
    for (int i = 0; i < 6000; i++) {
        const double x = 41.0 * (i % 80), z = 47.0 * (i / 80);
        const CloudColumn full = f.column(weather(0.0f, 0.2f, 1.0f, 0.2f), x, z, 100);
        const CloudColumn weak = f.column(weather(0.0f, 0.2f, 0.25f, 0.2f), x, z, 100);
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
            const float r = f.column(weather(0.35f, 0.72f, 0.0f, 0.5f), x, z, 50).rain;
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
    const State state{Mode::Auto, zones, 3000, MORNING};
    map.update(f, state, 200, -300, 0, true);
    float worst = 0;
    for (int i = 0; i < 400; i++) {
        const double x = -5000 + 25.0 * i, z = 3000 - 17.0 * i;
        worst = std::max(worst, std::abs(map.sample(x, z).lift - f.local(state, x, z).lift));
    }
    std::printf("weather map against the field: lift off by at most %.3f\n", static_cast<double>(worst));
    check(worst < 0.12f, "the map is the field, smoothed");
    /* A new weather rolls in: part of the way in five seconds, nearly there in a minute. */
    const State clear{Mode::Clear, {}, 3000, MORNING};
    const float before = map.sample(500, 500).lift;
    const int32_t version = map.version();
    for (int i = 0; i < 300; i++) map.update(f, clear, 200, -300, 1.0f / 60, false);
    const float five = map.sample(500, 500).lift;
    for (int i = 0; i < 3300; i++) map.update(f, clear, 200, -300, 1.0f / 60, false);
    const float minute = map.sample(500, 500).lift, target = f.local(clear, 500, 500).lift;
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

/* Every storm its own shape, and none of them jumps. */
void storms() {
    const CloudField f(SEED);
    const auto bodies = [&](double t) {
        std::vector<StormBody> out;
        for (const Storm& s : f.storms({Mode::Storm, {}, t, 0.3f}, 0, 0, 9000)) out.push_back(Storms::body(s, 0, 0, t));
        return out;
    };
    std::vector<StormBody> grown;
    double jump = 0;
    bool inside = true;
    for (int k = 0; k < 6; k++) {
        const double t = 1700.0 * k;
        for (const Storm& s : f.storms({Mode::Storm, {}, t, 0.3f}, 0, 0, 9000)) {
            const StormBody a = Storms::body(s, 0, 0, t), b = Storms::body(s, 0, 0, t + 1);
            for (size_t c = 0; c < a.cores.size(); c++) {
                inside &= a.cores[c].top <= (s.super ? 950.0f : shared::CLOUD_LOW_TOP) && std::hypot(a.cores[c].x, a.cores[c].z) + a.cores[c].radius < a.towersReach;
                jump = std::max(jump, static_cast<double>(std::abs(a.cores[c].top - b.cores[c].top)));
            }
            jump = std::max(jump, static_cast<double>(std::abs(a.strength - b.strength)) * 100);
            if (t > s.born + 0.45 * static_cast<double>(s.life) && a.strength > 0.9f) grown.push_back(a);
        }
    }
    check(inside, "a storm is under the ceiling and within its reach");
    check(jump < 6, "a storm grows, it does not jump");
    float low = 1e9f, high = 0;
    double alike = 1e9;
    int anvils = 0;
    for (size_t i = 0; i < grown.size(); i++) {
        low = std::min(low, grown[i].cores[0].top);
        high = std::max(high, grown[i].cores[0].top);
        anvils += grown[i].anvilLength > 200 ? 1 : 0;
        for (size_t j = 0; j < i; j++) {
            double d = std::abs(grown[i].anvilLength - grown[j].anvilLength) / 4;
            for (size_t c = 0; c < grown[i].cores.size(); c++) {
                const StormCore &a = grown[i].cores[c], &b = grown[j].cores[c];
                d += static_cast<double>(std::hypot(a.x - b.x, a.z - b.z) + std::abs(a.radius - b.radius) + std::abs(a.top - b.top));
            }
            alike = std::min(alike, d);
        }
    }
    std::printf("storms: %zu grown, %d with an anvil, tops %.0f .. %.0f, most alike two differ by %.0f blocks in all\n", grown.size(), anvils,
                static_cast<double>(low), static_cast<double>(high), alike);
    check(high - low > 150 && anvils > 0 && anvils < static_cast<int>(grown.size()), "some are low, some meet the ceiling");
    check(alike > 60, "no two are alike");
    const auto once = bodies(5000), again = bodies(5000);
    check(!once.empty() && std::memcmp(once.data(), again.data(), once.size() * sizeof(StormBody)) == 0, "everyone sees the same");
}

/* Supercells: rare, tall, long-lived, no two alike, their updraft dry beside their rain. */
void supercells() {
    const CloudField f(SEED);
    /* As far as the ground is drawn at the usual settings. */
    constexpr double SIGHT = 1150.0, DAY = 2400.0;
    constexpr int PLACES = 24, DAYS = 40;
    std::atomic<int> next{0}, seen{0};
    std::mutex adding;
    std::vector<StormBody> grown;
    const auto work = [&] {
        for (int p; (p = next.fetch_add(1)) < PLACES;) {
            const double x = 40000.0 * p, z = 23000.0 * (p % 5);
            std::vector<uint64_t> known;
            for (double t = 0; t < DAYS * DAY; t += 200) {
                const auto day = static_cast<float>(t / DAY - std::floor(t / DAY));
                for (const Storm& s : f.storms({Mode::Auto, {}, t, day}, x, z, SIGHT)) {
                    if (!s.super || s.strength(t) < 0.9f || std::ranges::count(known, s.seed) != 0) continue;
                    known.push_back(s.seed);
                    seen++;
                    const std::lock_guard lock(adding);
                    grown.push_back(Storms::body(s, x, z, s.born + 0.6 * static_cast<double>(s.life)));
                }
            }
        }
    };
    {
        std::vector<std::jthread> threads;
        for (int i = 0; i < 6; i++) threads.emplace_back(work);
    }
    const double days = static_cast<double>(PLACES * DAYS) / seen;
    float low = 1e9f, high = 0;
    double alike = 1e9;
    for (size_t i = 0; i < grown.size(); i++) {
        const StormBody& a = grown[i];
        low = std::min(low, a.cores[0].top);
        high = std::max(high, a.cores[0].top);
        for (size_t j = 0; j < i; j++) {
            const StormBody& b = grown[j];
            double d = static_cast<double>(std::abs(a.anvilLength - b.anvilLength) / 4 + std::abs(a.shelfRadius * a.shelf - b.shelfRadius * b.shelf));
            for (size_t c = 0; c < a.cores.size(); c++) {
                d += static_cast<double>(std::hypot(a.cores[c].x - b.cores[c].x, a.cores[c].z - b.cores[c].z) + std::abs(a.cores[c].top - b.cores[c].top));
            }
            alike = std::min(alike, d);
        }
    }
    std::printf("supercells: one in sight every %.1f days, %zu of them, tops %.0f .. %.0f, most alike two differ by %.0f blocks in all\n",
                days, grown.size(), static_cast<double>(low), static_cast<double>(high), alike);
    check(days > 3 && days < 5, "a supercell is seen every three to five days");
    check(low > 650 && high < 960, "they stand over every other storm, under the ceiling");
    check(alike > 60, "no two supercells are alike");

    /* One called up: grown at once, and dry under its tower. */
    const Summon summon{1000, 0, 0, 7};
    const State state{Mode::Cloudy, {}, 2000, 0.3f, std::span(&summon, 1)};
    const auto near = f.storms(state, 1160, 290, 500);
    check(near.size() == 1 && near[0].super && near[0].strength(2000) > 0.99f, "a storm called up is there");
    if (near.empty()) return;
    const double x = near[0].x + WIND_X * 2000, z = near[0].z + WIND_Z * 2000;
    const Storm::Rain rain = near[0].rain();
    check(f.column(f.local(state, x, z), x, z, 2000).rain < 0.05f, "it is dry under the updraft");
    check(f.gloom(state, x, z) > 0.9f && f.gloom(state, x + 3000, z) == 0.0f, "and dark");
    const double rx = x + static_cast<double>(rain.x), rz = z + static_cast<double>(rain.z);
    check(f.column(f.local(state, rx, rz), rx, rz, 2000).storm > 0.5f, "it storms beside it");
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
    landAndClock();
    fronts();
    sizes();
    groups();
    seaOfClouds();
    rainIsSmooth();
    mapFollowsTheField();
    patternIsTheField();
    storms();
    supercells();
    lightning();
    sunlight();
    std::printf(failures == 0 ? "weather: all good\n" : "weather: %d failed\n", failures);
    return failures == 0 ? 0 : 1;
}
