#include "game/generation/spawner.hpp"

#include "game/java.hpp"
#include "game/java_math.hpp"

#include <algorithm>
#include <cmath>
#include <limits>
#include <numbers>
#include <unordered_set>

namespace stonebreak::generation {

namespace {

constexpr int32_t EDGE = 32;          // of a cube
constexpr int32_t AREA = 4;           // 16 x 16 blocks in a column of cubes
constexpr float SHADE_SHARE = 0.1f;   // of the animals elsewhere: the Shade is the Vestiges'
constexpr int32_t NEAREST = 24;       // to a player that anything comes
constexpr int32_t GROUP_SPREAD = 5;   // how far from the first the others stand, each way
constexpr float FULL_FOG = 0.6f;      // properly night, not dusk

constexpr NightRule GOBLINS{.type = SBG_GOBLIN, .fewest = 2, .most = 4, .limit = 8, .away = 0.0f, .apart = 32.0f};
constexpr NightRule VESTIGES{.type = SBG_VESTIGE, .fewest = 1, .most = 2, .limit = 2, .away = 32.0f, .apart = 0.0f};

bool is_animal(int32_t type) { return type == SBG_COW || type == SBG_CHICKEN || type == SBG_SHEEP || type == SBG_GOOSE; }
bool comes_by_itself(int32_t type) { return is_animal(type) || type == SBG_GOBLIN || type == SBG_VESTIGE || type == SBG_BASS; }

// How often a group of animals that found a place stays there.
float animals_like(const Land& land, const Spot& at) { return land.is_shade(at) ? SHADE_SHARE : 1.0f; }

std::vector<Player> living(std::vector<Player> players) {
    std::erase_if(players, [](const Player& p) { return p.alive == 0; });
    return players;
}

bool within(const Spot& at, const std::vector<Player>& players, double blocks) {
    return std::ranges::any_of(players, [&](const Player& p) { return distance(at, place_of(p)) <= blocks; });
}

bool in_view(const Spot& at, const std::vector<Player>& players, int32_t more) {
    return std::ranges::any_of(players, [&](const Player& p) { return distance(at, place_of(p)) <= p.view * 16.0 + more; });
}

double to_nearest(const Spot& at, const std::vector<Player>& players) {
    double best = std::numeric_limits<double>::infinity();
    for (const Player& p : players) {
        if (const double d = distance(at, place_of(p)); d < best) best = d;
    }
    return best;
}

// A place round somebody, NEAREST blocks away or more.
std::optional<Spot> place_near(Spawning& s, const Spot& somebody, int32_t farthest) {
    const int32_t outer = std::max(farthest, NEAREST + 1);
    const double angle = s.chance.part() * (std::numbers::pi * 2);
    const double far = static_cast<float>(NEAREST) + s.chance.part() * static_cast<float>(outer - NEAREST);
    return standing_place(s.content, s.land, java::floor_long(somebody[0] + java::cos(angle) * far), java::floor_long(somebody[2] + java::sin(angle) * far));
}

std::optional<Spot> place_beside(Spawning& s, const Spot& first) {
    const int64_t x = java::floor_long(first[0]) + s.chance.number(GROUP_SPREAD * 2 + 1) - GROUP_SPREAD;
    const int64_t z = java::floor_long(first[2]) + s.chance.number(GROUP_SPREAD * 2 + 1) - GROUP_SPREAD;
    return standing_place(s.content, s.land, x, z);
}

template <class Get>
auto all(const Get& get) {
    using T = std::remove_pointer_t<decltype(get.second)>;
    std::vector<T> out(64);
    for (;;) {
        const int32_t n = get.first(out.data(), static_cast<int32_t>(out.size()));
        const bool fits = n <= static_cast<int32_t>(out.size());
        out.resize(static_cast<size_t>(std::max(0, n)));
        if (fits) return out;
    }
}

}  // namespace

std::vector<Player> Spawning::players() const {
    return all(std::pair([&](Player* out, int32_t cap) { return host.players(host.user, out, cap); }, static_cast<Player*>(nullptr)));
}

std::vector<Creature> LivingCreatures::all() const {
    std::vector<Creature> out;
    for (const living::Ref& e : entities_.all(true)) {
        if (e->alive() && comes_by_itself(e->s.type)) out.push_back({e->who(), {e->s.x, e->s.y, e->s.z}, e->s.type, e->s.called != 0});
    }
    return out;
}
int32_t LivingCreatures::near(const Spot& at) const {
    const Vec3d p{at[0], at[1], at[2]};
    return static_cast<int32_t>(entities_.find(-1, false, &p, 5).size());
}
void LivingCreatures::remove(int64_t who) {
    if (const living::Ref e = entities_.named(who)) entities_.remove(*e);
}
void LivingCreatures::turn(int64_t who, float yaw) {
    if (const living::Ref e = entities_.named(who)) {
        e->s.pitch = e->s.roll = 0;
        e->s.yaw = yaw;
    }
}

bool can_spawn(const Content& content, const Land& land, const Creatures& there, int32_t type, const Spot& at) {
    const int64_t x = java::floor_long(at[0]);
    const int64_t y = java::floor_long(at[1]);
    const int64_t z = java::floor_long(at[2]);
    if (type == SBG_BASS) return land.still_water(x, y, z) && is_fresh_water(land, x, z);
    if (!comes_by_itself(type)) return false;
    return can_stand(content, y, [&](int64_t h) { return land.block(x, h, z); }) && there.near(at) < 3;
}

int32_t animal_limit(int32_t area) {
    constexpr float EACH = 35.0f / 289.0f;  // 35 in what a player sees who sees 8 chunks far
    return java::round(EACH * static_cast<float>(area));
}

// ---- Animals -------------------------------------------------------------------------------------------------------------------------------------------

float Spawner::weight(const Land& land, int64_t cx, int64_t cz) {
    const CubePos key{cx, 0, cz};
    if (const auto known = weights_.find(key); known != weights_.end()) return known->second;
    const Spot middle{static_cast<double>(cx * EDGE + EDGE / 2), 0.0, static_cast<double>(cz * EDGE + EDGE / 2)};
    const int32_t biome = land.biome(middle);
    const float weight = biome == SBG_BIOME_SHADE ? SHADE_SHARE : 1.0f;
    if (biome != SBG_NONE) {  // a world without land yet says so for now, not for good
        if (weights_.size() >= 16384) weights_.clear();
        weights_.emplace(key, weight);
    }
    return weight;
}

int32_t Spawner::most(const Land& land, const std::vector<Player>& players) {
    std::unordered_set<CubePos, PositionHash> seen;
    float weight_of_all = 0;
    for (const Player& p : players) {
        const int64_t far = int64_t{p.view} * 16;
        const int64_t x = java::floor_long(p.x);
        const int64_t z = java::floor_long(p.z);
        for (int64_t cx = java::long_div(x - far, EDGE); cx <= java::long_div(x + far, EDGE); cx++) {
            for (int64_t cz = java::long_div(z - far, EDGE); cz <= java::long_div(z + far, EDGE); cz++) {
                if (seen.contains({cx, 0, cz}) || !land.ready(cx, cz)) continue;
                seen.insert({cx, 0, cz});
                weight_of_all += weight(land, cx, cz);
            }
        }
    }
    return animal_limit(java::round(weight_of_all * static_cast<float>(AREA)));
}

void Spawner::animals_come(Spawning& s) {
    constexpr int32_t KINDS[] = {SBG_COW, SBG_CHICKEN, SBG_SHEEP, SBG_GOOSE};
    constexpr int32_t MOST_AT_ONCE = 16;
    const std::vector<Player> players = living(s.players());
    if (players.empty()) return;
    const int32_t limit = most(s.land, players);
    if (limit <= 0) return;
    const auto there = std::ranges::count_if(s.creatures(), [&](const Creature& c) { return is_animal(c.type) && in_view(place_of(c), players, 0); });
    const int32_t wanted = std::min(limit - static_cast<int32_t>(there), MOST_AT_ONCE);
    int32_t came = 0;
    for (int32_t attempt = 0; attempt < wanted * 4 + 8 && came < wanted; attempt++) {
        const Player& p = players[static_cast<size_t>(s.chance.number(static_cast<int32_t>(players.size())))];
        const auto spot = place_near(s, place_of(p), p.view * 16);
        if (!spot || s.chance.part() >= animals_like(s.land, *spot)) continue;
        const int32_t kind = KINDS[s.chance.number(4)];
        const int32_t group = std::min(wanted - came, 2 + s.chance.number(3));
        for (int32_t i = 0; i < group; i++) {
            const auto at = i == 0 ? spot : place_beside(s, *spot);
            if (!at || !can_spawn(s.content, s.land, s.there, kind, *at)) continue;
            const int32_t look = kind == SBG_COW ? s.chance.number(SBG_COW_LOOKS) : 0;
            if (s.place(kind, look, *at)) came++;
        }
    }
}

void Spawner::animals_go(const Spawning& s) {
    constexpr int32_t PAST_VIEW = 16;
    constexpr int32_t MOST_AT_ONCE = 8;  // of a surplus, so that no herd vanishes together
    constexpr double NEVER_WITHIN = 16;
    const std::vector<Player> players = s.players();
    if (players.empty()) return;
    const std::vector<Creature> creatures = s.creatures();
    std::vector<std::pair<double, size_t>> stay;  // how far from the nearest player
    for (size_t i = 0; i < creatures.size(); i++) {
        if (!is_animal(creatures[i].type)) continue;
        const Spot at = place_of(creatures[i]);
        if (in_view(at, players, PAST_VIEW)) {
            stay.emplace_back(to_nearest(at, players), i);
        } else {
            s.remove(creatures[i]);
        }
    }
    int32_t surplus = static_cast<int32_t>(stay.size()) - most(s.land, players);
    if (surplus <= 0) return;
    std::ranges::stable_sort(stay, std::ranges::greater(), &std::pair<double, size_t>::first);
    int32_t gone = 0;
    for (const auto& [far, i] : stay) {
        if (surplus <= 0 || gone >= MOST_AT_ONCE) break;
        if (creatures[i].called || far <= NEVER_WITHIN) continue;
        s.remove(creatures[i]);
        surplus--;
        gone++;
    }
}

// ---- The night ---------------------------------------------------------------------------------------------------------------------------------------------

std::vector<Player> ShadeClock::run(const std::vector<Player>& players, float seconds, const Land& land) {
    std::unordered_map<int32_t, float> next;
    std::vector<Player> round;
    for (const Player& p : players) {
        if (p.alive == 0 || !land.is_shade(place_of(p))) continue;
        float t = at(p.number) + seconds;
        if (t >= lap_) {
            t -= lap_;
            round.push_back(p);
        }
        next.insert_or_assign(p.number, t);
    }
    seconds_ = std::move(next);
    return round;
}

float ShadeClock::at(int32_t player) const {
    const auto known = seconds_.find(player);
    return known == seconds_.end() ? 0.0f : known->second;
}

// A band of goblins every night, here and there, but seldom in the Shade. There Vestiges come for whoever lingers in its fog.
void Spawner::night(Spawning& s, float seconds) {
    if (clock_.run(seconds)) {
        const std::vector<Player> players = s.players();
        for (const Player& p : vestiges_.run(players, clock_.last(), s.land)) {
            if (s.host.fog(s.host.user) >= FULL_FOG) night_group(s, VESTIGES, p);
        }
    }
    if (bands_.run(seconds) && s.night()) {
        const std::vector<Player> players = s.players();
        if (!players.empty()) night_group(s, GOBLINS, players[static_cast<size_t>(s.chance.number(static_cast<int32_t>(players.size())))]);
    }
    if (night_leave_.run(seconds)) {
        constexpr double GONE_BEYOND = 64;
        const std::vector<Player> players = s.players();
        if (players.empty()) return;
        const std::vector<Creature> creatures = s.creatures();
        for (size_t i = 0; i < creatures.size(); i++) {
            const Creature& c = creatures[i];
            if ((c.type == SBG_GOBLIN || c.type == SBG_VESTIGE) && !c.called && !within(place_of(c), players, GONE_BEYOND) && s.host.stays(s.host.user, c.who) == 0) {
                s.remove(creatures[i]);
            }
        }
    }
}

void Spawner::night_group(Spawning& s, const NightRule& rule, const Player& player) {
    constexpr int32_t ATTEMPTS = 4;
    constexpr int32_t FARTHEST = 48;
    std::vector<Creature> same = s.creatures();
    std::erase_if(same, [&](const Creature& c) { return c.type != rule.type; });
    const int32_t room = rule.limit - static_cast<int32_t>(same.size());
    if (room < rule.fewest) return;

    const Spot somebody = place_of(player);
    const auto right = [&](const Spot& at) {
        if (rule.type == SBG_GOBLIN) return s.host.camp(s.host.user, at[0], at[1], at[2]) == 0;  // a camp's land is its own goblins'
        return s.land.is_shade(at) && s.land.is_shade(somebody);
    };
    const auto free = [&](const Spot& at) {
        return rule.apart <= 0 || std::ranges::none_of(same, [&](const Creature& c) { return distance(place_of(c), at) < rule.apart; });
    };
    std::optional<Spot> spot;
    for (int32_t i = 0; i < ATTEMPTS && !spot; i++) {
        spot = place_near(s, somebody, FARTHEST);
        if (spot && !(distance(*spot, somebody) >= rule.away && right(*spot) && free(*spot))) spot.reset();
    }
    if (!spot) return;
    if (rule.type == SBG_GOBLIN && s.land.is_shade(*spot) && s.chance.part() >= 0.02f) return;  // about one band a night there

    const int32_t size = std::min(room, rule.fewest + s.chance.number(rule.most - rule.fewest + 1));
    std::vector<int64_t> group;
    for (int32_t i = 0; i < size; i++) {
        const auto at = i == 0 ? spot : place_beside(s, *spot);
        if (!at || !can_spawn(s.content, s.land, s.there, rule.type, *at) || !right(*at)) continue;
        if (const auto placed = s.place(rule.type, 0, *at)) group.push_back(*placed);
    }
    if (!group.empty()) s.host.group(s.host.user, group.data(), static_cast<int32_t>(group.size()));
}

// ---- Bass --------------------------------------------------------------------------------------------------------------------------------------------------

// They take no room from the animals on land.
void Spawner::fish(Spawning& s, float seconds) {
    if (schools_.run(seconds)) {
        for (const Player& p : living(s.players())) school(s, p);
    }
    if (fish_leave_.run(seconds)) {
        const std::vector<Player> players = s.players();
        if (players.empty()) return;
        const std::vector<Creature> creatures = s.creatures();
        for (size_t i = 0; i < creatures.size(); i++) {
            if (creatures[i].type == SBG_BASS && !within(place_of(creatures[i]), players, 80)) s.remove(creatures[i]);
        }
    }
}

void Spawner::school(Spawning& s, const Player& player) {
    constexpr int32_t LIMIT = 16;  // within 80 blocks of a player
    constexpr int32_t ATTEMPTS = 32;  // most columns are dry
    constexpr int32_t NEAR = 20;
    constexpr int32_t FAR = 56;
    constexpr double APART = 14;
    constexpr int32_t FEWEST = 2;
    constexpr int32_t MOST = 4;
    std::vector<Creature> others = s.creatures();
    std::erase_if(others, [](const Creature& c) { return c.type != SBG_BASS; });
    const Spot somebody = place_of(player);
    if (LIMIT - std::ranges::count_if(others, [&](const Creature& c) { return distance(place_of(c), somebody) <= 80; }) < MOST) return;
    for (int32_t i = 0; i < ATTEMPTS; i++) {
        const double angle = s.chance.fine_part() * std::numbers::pi * 2;
        const double far = NEAR + s.chance.fine_part() * (FAR - NEAR);
        const auto spot = fresh_water_spot(s.land, java::floor_long(somebody[0] + java::cos(angle) * far), java::floor_long(somebody[2] + java::sin(angle) * far));
        if (!spot || std::ranges::any_of(others, [&](const Creature& c) { return distance(place_of(c), *spot) < APART; })) continue;
        const int32_t size = FEWEST + s.chance.number(MOST - FEWEST + 1);
        std::vector<int64_t> group;
        for (int32_t k = 0; k < size; k++) {
            Spot at = *spot;
            if (k > 0) {
                at[0] += s.chance.fine_part() * 2 - 1;
                at[2] += s.chance.fine_part() * 2 - 1;
            }
            const bool wet = s.land.still_water(java::floor_long(at[0]), java::floor_long(at[1]), java::floor_long(at[2]));
            const auto placed = s.place(SBG_BASS, 0, wet ? at : *spot);
            if (!placed) continue;
            s.there.turn(*placed, s.chance.part() * 360.0f);
            group.push_back(*placed);
        }
        if (!group.empty()) s.host.group(s.host.user, group.data(), static_cast<int32_t>(group.size()));
        return;
    }
}

void Spawner::tick(Spawning& s, float seconds) {
    if (animals_.run(seconds)) animals_come(s);
    if (animals_leave_.run(seconds)) animals_go(s);
    night(s, seconds);
    fish(s, seconds);
}

// ---- The first animals -----------------------------------------------------------------------------------------------------------------------------------------

void animals_begin(const Content& content, const Land& land, const Creatures* there, const sbg_spawn_host& host, int64_t seed, int64_t cx, int64_t cz) {
    struct Herd {
        int32_t kind;
        double often;
        int32_t fewest;
        int32_t most;
    };
    constexpr Herd HERDS[] = {{SBG_COW, 0.3, 1, 4}, {SBG_CHICKEN, 0.3, 1, 4}, {SBG_SHEEP, 0.3, 1, 4}, {SBG_GOOSE, 0.2, 3, 5}};
    constexpr int32_t ATTEMPTS = 20;
    const int64_t x0 = cx * EDGE;
    const int64_t z0 = cz * EDGE;

    bool grass = false;
    for (int32_t i = 0; i < EDGE && !grass; i += 4) {
        for (int32_t k = 0; k < EDGE && !grass; k += 4) grass = land.block(x0 + i, land.top(x0 + i, z0 + k) - 1, z0 + k) == content.blocks.GRASS;
    }
    if (!grass) return;

    JavaRandom random(static_cast<int64_t>(static_cast<uint64_t>(seed) ^ 0x6A09E667F3BCC909U ^ (static_cast<uint64_t>(cx) * 0x9E3779B97F4A7C15U) ^
                                           (static_cast<uint64_t>(cz) * 0xC2B2AE3D27D4EB4FU)));
    for (const Herd& herd : HERDS) {
        if (random.nextDouble() >= herd.often) continue;
        const int32_t wanted = herd.fewest + random.nextInt(herd.most - herd.fewest + 1);
        int32_t came = 0;
        for (int32_t attempt = 0; attempt < ATTEMPTS && came < wanted; attempt++) {
            const int64_t x = x0 + random.nextInt(EDGE);
            const int64_t z = z0 + random.nextInt(EDGE);
            int64_t y = land.top(x, z);
            while (y > SBG_MIN_Y && land.block(x, y - 1, z) == content.blocks.AIR) y--;
            if (y <= SBG_MIN_Y || y >= SBG_MAX_Y - 1 || land.block(x, y - 1, z) != content.blocks.GRASS || land.block(x, y, z) != content.blocks.AIR ||
                land.block(x, y + 1, z) != content.blocks.AIR) {
                continue;
            }
            const Spot at{static_cast<double>(x) + 0.5, static_cast<double>(y), static_cast<double>(z) + 0.5};
            if (there != nullptr && !can_spawn(content, land, *there, herd.kind, at)) continue;
            const int32_t look = herd.kind == SBG_COW ? random.nextInt(SBG_COW_LOOKS) : 0;
            int64_t who = 0;
            host.place(host.user, herd.kind, look, at[0], at[1], at[2], &who);
            came++;
        }
    }
}

}  // namespace stonebreak::generation
