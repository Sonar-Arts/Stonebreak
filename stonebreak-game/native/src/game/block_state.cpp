#include "game/block_state.hpp"

#include "game/error.hpp"
#include "game/facing.hpp"
#include "game/java.hpp"

#include <algorithm>
#include <array>
#include <limits>
#include <utility>
#include <vector>

namespace stonebreak {

namespace facing {

int32_t exact(std::string_view name) {
    const auto it = std::find(std::begin(NAMES), std::end(NAMES), name);
    return it == std::end(NAMES) ? SBG_NONE : static_cast<int32_t>(it - std::begin(NAMES));
}

int32_t parse(std::string_view name) { return std::max(NORTH, exact(java::upper(java::trim(name)))); }

}  // namespace facing

namespace {

constexpr char kSeparator = '^';
constexpr std::string_view kFacing = "facing";
constexpr std::string_view kAnim = "anim";
// The cell's middle, which a door turns about.
constexpr float kMiddle = 0.5f;

TextView filled(std::string_view s) { return s.empty() ? std::nullopt : TextView(s); }

// "key=value" with a key; the value may be empty.
std::optional<std::pair<std::string_view, std::string_view>> pair_of(std::string_view s) {
    const size_t eq = s.find('=');
    if (eq == std::string_view::npos || eq == 0) return std::nullopt;
    return std::pair(s.substr(0, eq), s.substr(eq + 1));
}

// The pairs after the prefix of "door:state=Open;facing=EAST", without blanks. Nothing for a text with another prefix.
template <class Each>
void fields(TextView payload, std::string_view prefix, const Each& each) {
    if (!payload || !payload->starts_with(prefix)) return;
    for (const std::string_view part : java::split(payload->substr(prefix.size()), ';')) {
        if (const auto p = pair_of(part)) each(java::trim(p->first), java::trim(p->second));
    }
}

std::string number(int32_t n) { return std::to_string(n); }

}  // namespace

// ---- any cell ----------------------------------------------------------------------------------------------------------------------

namespace state {

TextView payload(TextView raw) { return raw ? filled(raw->substr(0, raw->find(kSeparator))) : std::nullopt; }

TextView meta(TextView raw) {
    const size_t at = raw ? raw->find(kSeparator) : std::string_view::npos;
    return at == std::string_view::npos ? std::nullopt : filled(raw->substr(at + 1));
}

std::string whole(TextView raw) {
    std::string out(raw.value_or(""));
    if (out.find(kSeparator) == std::string::npos) out += kSeparator;
    return out;
}

Text compose(TextView payload, TextView meta) {
    if (!meta || meta->empty()) return payload && !payload->empty() ? Text(*payload) : std::nullopt;
    std::string out(payload.value_or(""));
    return (out += kSeparator) += *meta;
}

TextView get(TextView raw, std::string_view key) {
    const TextView m = meta(raw);
    if (!m) return std::nullopt;
    for (const std::string_view part : java::split(*m, ',')) {
        if (const auto p = pair_of(part); p && p->first == key) return filled(p->second);
    }
    return std::nullopt;
}

Text with(TextView raw, std::string_view key, TextView value) {
    std::vector<std::pair<std::string_view, std::string_view>> pairs;
    const auto put = [&](std::string_view k, std::string_view v) {
        const auto same = std::find_if(pairs.begin(), pairs.end(), [&](const auto& p) { return p.first == k; });
        if (same == pairs.end()) {
            pairs.emplace_back(k, v);
        } else {
            same->second = v;
        }
    };
    if (const TextView m = meta(raw)) {
        for (const std::string_view part : java::split(*m, ',')) {
            if (const auto p = pair_of(part); p && !p->second.empty()) put(p->first, p->second);
        }
    }
    if (value) {
        put(key, *value);
    } else {
        std::erase_if(pairs, [&](const auto& p) { return p.first == key; });
    }
    std::string joined;
    for (const auto& [k, v] : pairs) {
        if (!joined.empty()) joined += ',';
        ((joined += k) += '=') += v;
    }
    return compose(payload(raw), joined);
}

int32_t facing(TextView raw) {
    const TextView v = get(raw, kFacing);
    return v ? facing::exact(*v) : SBG_NONE;
}

Text with_facing(TextView raw, int32_t f) { return with(raw, kFacing, f < 0 || f == facing::NORTH ? std::nullopt : TextView(facing::name(f))); }

bool storable(std::string_view value) {
    if (value.empty() || value.size() > 32) return false;
    bool space = true;  // none at the start, none after another
    for (const char c : value) {
        if (c == ' ') {
            if (space) return false;
            space = true;
            continue;
        }
        space = false;
        if (!((c >= '0' && c <= '9') || (c >= 'A' && c <= 'Z') || (c >= 'a' && c <= 'z') || c == '_' || c == '.' || c == '-')) return false;
    }
    return !space;
}

namespace {

// Of a payload alone. Slots and other contents never make a new mesh, and neither does the mark of a leaf somebody placed.
TextView payload_key(TextView raw) {
    if (!raw || java::blank(*raw)) return std::nullopt;
    if (raw->starts_with("workbench:") || raw->starts_with("chest:") || raw->starts_with("meat_rack:") || *raw == "leaf:placed") return std::nullopt;
    const size_t colon = raw->find(':');
    if (colon == std::string_view::npos) return raw;
    constexpr std::string_view key = "state=";
    const size_t at = raw->find(key, colon + 1);
    if (at == std::string_view::npos) return raw;  // all of it names the look
    const std::string_view value = raw->substr(at + key.size());
    return value.substr(0, value.find(';'));
}

}  // namespace

Text facing_key(TextView variant, int32_t f) {
    if (f <= facing::NORTH) return variant ? Text(*variant) : std::nullopt;
    std::string out(variant.value_or(""));
    return (out += kSeparator) += facing::name(f);
}

Text mesh_key(TextView raw) { return facing_key(payload_key(payload(raw)), facing(raw)); }

bool turns(const Content& content, int32_t block) {
    return block == content.blocks.PALISADE || (content.rules(block) & SBG_FACES_PLACER) != 0;
}

int32_t quarter_turns(const Content& content, int32_t block, TextView raw) {
    if (block == content.blocks.PALISADE) return palisade::facing_of(payload(raw));
    return (content.rules(block) & SBG_FACES_PLACER) != 0 ? std::max(0, facing(raw)) : 0;
}

Text facing_state(const Content& content, int32_t block, int32_t f) {
    if (block == content.blocks.PALISADE) return palisade::to_state(f);
    return (content.rules(block) & SBG_FACES_PLACER) != 0 ? with_facing(std::nullopt, f) : std::nullopt;
}

int32_t turns_of_key(const Content& content, int32_t block, TextView key) {
    if (!key) return -1;
    if ((content.rules(block) & SBG_FACES_PLACER) != 0) {
        const size_t at = key->rfind(kSeparator);
        return at == std::string_view::npos ? -1 : std::max(-1, facing::exact(key->substr(at + 1)));
    }
    for (int32_t f = 0; f < 4; f++) {
        const Text state = facing_state(content, block, f);
        const Text k = mesh_key(state ? TextView(*state) : std::nullopt);
        if (k && *k == *key) return f;
    }
    return -1;
}

int32_t placed_facing(const Content& content, int32_t block, float x, float z) {
    // A corner wall is made with its open quarter at -X -Z, an eighth of a turn from the front.
    return (content.rules(block) & SBG_CORNER_WALL) != 0 ? facing::of_look(z - x, -x - z) : facing::of_look(-x, -z);
}

Text shown(const Content& content, int32_t block, TextView raw) {
    const Sbo* file = content.block_file(block);
    if (const TextView anim = get(raw, kAnim); anim && file != nullptr && file->state(*anim) != nullptr) return std::string(*anim);
    if (const Text variant = mesh_key(payload(raw))) return variant;
    return std::string(file == nullptr || file->default_state() == nullptr ? "" : file->default_state());
}

}  // namespace state

// ---- doors -------------------------------------------------------------------------------------------------------------------------

namespace door {

sbg_door parse(TextView payload) {
    sbg_door out{0, facing::NORTH};
    fields(payload, "door:", [&](std::string_view key, std::string_view value) {
        if (key == "state") out.open = java::equals_ignore_case(value, "Open") ? 1 : 0;
        if (key == "facing") out.facing = facing::parse(value);
    });
    return out;
}

std::string to_state(const sbg_door& d) { return std::string("door:state=") + (d.open != 0 ? "Open" : "Closed") + ";facing=" + std::string(facing::name(d.facing)); }

sbg_door placed(double placer_x, double placer_z, int32_t x, int32_t z) {
    return {0, facing::of_look(static_cast<float>(placer_x - (x + 0.5)), static_cast<float>(placer_z - (z + 0.5)))};
}

facing::Point anchor(const sbg_door& d) {
    const facing::Point middle = facing::turn(kMiddle, kMiddle, d.facing);
    return {kMiddle - middle.x, kMiddle - middle.z};
}

void box(const sbg_door& d, const float m[6], int32_t x, int32_t y, int32_t z, float out[6]) {
    const facing::Point a = facing::turn(m[0], m[2], d.facing);
    const facing::Point b = facing::turn(m[3], m[5], d.facing);
    const facing::Point at = anchor(d);
    const float base_x = static_cast<float>(x) + at.x;
    const float base_z = static_cast<float>(z) + at.z;
    const auto base_y = static_cast<float>(y);
    out[0] = base_x + std::min(a.x, b.x);
    out[1] = base_y + m[1];
    out[2] = base_z + std::min(a.z, b.z);
    out[3] = base_x + std::max(a.x, b.x);
    out[4] = base_y + m[4];
    out[5] = base_z + std::max(a.z, b.z);
}

}  // namespace door

// ---- torches -----------------------------------------------------------------------------------------------------------------------

namespace torch {

namespace {

// The model is two pixels wide; what is aimed at is fatter, so that it can be hit.
constexpr float kHalfWidth = 0.1875f;
// Of one on a wall, along its facing from the middle of the cell: the wall's edge, how far it leans in, and where it glows.
constexpr float kWall = -0.5f;
constexpr float kReach = -0.05f;
constexpr double kEmber = -0.22;

}  // namespace

sbg_torch make(bool side, int32_t f) {
    if (!side) return {0, facing::NORTH, {0, -1, 0}};
    f = facing::of_turns(f);
    return {1, f, {-facing::DX[f], 0, -facing::DZ[f]}};
}

sbg_torch parse(TextView payload) {
    bool side = false;
    int32_t f = facing::NORTH;
    fields(payload, "torch:", [&](std::string_view key, std::string_view value) {
        if (key == "state") side = java::equals_ignore_case(value, "Side");
        if (key == "facing") f = facing::parse(value);
    });
    return make(side, f);
}

std::string to_state(const sbg_torch& t) { return std::string("torch:state=") + (t.side != 0 ? "Side" : "Ground") + ";facing=" + std::string(facing::name(t.facing)); }

std::optional<sbg_torch> on(int32_t nx, int32_t ny, int32_t nz) {
    if (ny < 0) return std::nullopt;
    return ny > 0 ? make(false, facing::NORTH) : make(true, facing::of_look(static_cast<float>(nx), static_cast<float>(nz)));
}

void box(const sbg_torch& t, int32_t x, int32_t y, int32_t z, float out[6]) {
    const float cx = static_cast<float>(x) + 0.5f;
    const float cz = static_cast<float>(z) + 0.5f;
    const auto fy = static_cast<float>(y);
    if (t.side == 0) {
        const float ground[6] = {cx - kHalfWidth, fy, cz - kHalfWidth, cx + kHalfWidth, fy + 0.625f, cz + kHalfWidth};
        std::copy(std::begin(ground), std::end(ground), out);
        return;
    }
    const auto dx = static_cast<float>(facing::DX[t.facing]);
    const auto dz = static_cast<float>(facing::DZ[t.facing]);
    const float ax = cx + dx * kWall, bx = cx + dx * kReach;
    const float az = cz + dz * kWall, bz = cz + dz * kReach;
    const float wx = dx == 0 ? kHalfWidth : 0.0f;
    const float wz = dz == 0 ? kHalfWidth : 0.0f;
    const float wall[6] = {std::min(ax, bx) - wx, fy + 0.125f, std::min(az, bz) - wz, std::max(ax, bx) + wx, fy + 0.8125f, std::max(az, bz) + wz};
    std::copy(std::begin(wall), std::end(wall), out);
}

void ember(const sbg_torch& t, int64_t x, int64_t y, int64_t z, double out[3]) {
    out[0] = static_cast<double>(x) + 0.5;
    out[1] = static_cast<double>(y) + 0.6;
    out[2] = static_cast<double>(z) + 0.5;
    if (t.side == 0) return;
    out[0] += facing::DX[t.facing] * kEmber;
    out[1] = static_cast<double>(y) + 0.68;
    out[2] += facing::DZ[t.facing] * kEmber;
}

}  // namespace torch

// ---- the spiked wall ---------------------------------------------------------------------------------------------------------------

namespace palisade {

int32_t facing_of(TextView payload) {
    int32_t f = facing::NORTH;
    fields(payload, "palisade:", [&](std::string_view key, std::string_view value) {
        if (key == "facing") f = facing::parse(value);
    });
    return f;
}

std::string to_state(int32_t f) { return "palisade:facing=" + std::string(facing::name(f)); }

// The pieces of the model are made to this rule (Open Mason project SB_Palisade): to the side the facing points at, or, for a stretch along
// the facing itself, to its clockwise side. It depends on the facing and the stretch alone, so two neighbours with one facing always agree.
void lean(int32_t f, int32_t ax, int32_t az, int32_t out[2]) {
    const int32_t fx = facing::DX[facing::of_turns(f)];
    const int32_t fz = facing::DZ[facing::of_turns(f)];
    const int32_t px = -az;
    const int32_t pz = ax;
    int32_t side = px * fx + pz * fz;
    if (side == 0) side = px * -fz + pz * fx;
    out[0] = side > 0 ? px : -px;
    out[1] = side > 0 ? pz : -pz;
}

int32_t beside(float look_x, float look_z, const int32_t around[9]) {
    struct Joined {
        int32_t dx, dz, facing;
    };
    const auto at = [&](int32_t dx, int32_t dz) { return around[(dx + 1) * 3 + dz + 1]; };
    std::vector<Joined> joined;
    for (int32_t dx = -1; dx <= 1; dx++) {
        for (int32_t dz = -1; dz <= 1; dz++) {
            if ((dx == 0 && dz == 0) || at(dx, dz) < 0) continue;
            // A corner joins only when neither cell between is a wall.
            if (dx != 0 && dz != 0 && (at(dx, 0) >= 0 || at(0, dz) >= 0)) continue;
            joined.push_back({dx, dz, at(dx, dz)});
        }
    }
    int32_t best = facing::of_look(look_x, look_z);
    int32_t best_score = -1;
    float best_look = -std::numeric_limits<float>::infinity();
    for (int32_t f = 0; f < 4; f++) {
        int32_t score = 0;
        for (const Joined& j : joined) {
            int32_t ours[2], theirs[2];
            lean(f, j.dx, j.dz, ours);
            lean(j.facing, j.dx, j.dz, theirs);
            if (ours[0] == theirs[0] && ours[1] == theirs[1]) score++;
        }
        const float look = static_cast<float>(facing::DX[f]) * look_x + static_cast<float>(facing::DZ[f]) * look_z;
        if (score > best_score || (score == best_score && look > best_look)) {
            best = f;
            best_score = score;
            best_look = look;
        }
    }
    return best;
}

}  // namespace palisade

// ---- stalagmites: the state (the rules are in stalagmite.cpp) ------------------------------------------------------------------------

namespace stalagmite {

sbg_stalagmite make(int32_t size, bool hanging, int32_t f) { return {std::clamp<int32_t>(size, 1, SBG_STALAGMITE_CELLS), hanging ? 1 : 0, facing::of_turns(std::max(0, f))}; }

sbg_stalagmite parse(TextView payload) {
    int32_t size = 1;
    bool hanging = false;
    int32_t f = facing::NORTH;
    fields(payload, "stalagmite:", [&](std::string_view key, std::string_view value) {
        if (key == "size") size = java::parse_int(value).value_or(1);
        if (key == "hanging") hanging = java::equals_ignore_case(value, "true");
        if (key == "facing") f = facing::parse(value);
    });
    // The names of the file's own states are standing ones.
    constexpr std::string_view own = "Stalagmite";
    if (payload && payload->size() == own.size() + 1 && payload->starts_with(own)) {
        const int32_t n = payload->back() - '0';
        if (n >= 1 && n <= SBG_STALAGMITE_CELLS) size = n;
    }
    return make(size, hanging, f);
}

std::string to_state(const sbg_stalagmite& s) {
    return "stalagmite:size=" + number(s.size) + ";hanging=" + (s.hanging != 0 ? "true" : "false") + ";facing=" + std::string(facing::name(s.facing));
}

}  // namespace stalagmite

// ---- plants and soil ----------------------------------------------------------------------------------------------------------------

namespace plants {

namespace {

constexpr std::string_view kWheat = "wheat_crop:state=";
constexpr std::array<std::string_view, 6> kWheatStages = {"Sprout", "Young", "Stalks", "Tall", "Heading", "Ripe"};
constexpr std::string_view kSoil = "tilled_dirt:state=";
constexpr std::array<std::string_view, 4> kMoistures = {"Dry", "Damp", "Moist", "Wet"};
constexpr std::string_view kBush = "blueberry_bush:";
constexpr std::array<std::string_view, 7> kBushStages = {"Sprout", "Young", "Bushy", "Mature", "Berries_Unripe", "Berries_Ripening", "Berries_Ripe"};
constexpr int32_t kRipeBush = 6;

template <size_t N>
int32_t stage(TextView payload, std::string_view prefix, const std::array<std::string_view, N>& names) {
    if (!payload || !payload->starts_with(prefix)) return SBG_NONE;
    const auto it = std::find(names.begin(), names.end(), payload->substr(prefix.size()));
    return it == names.end() ? SBG_NONE : static_cast<int32_t>(it - names.begin());
}

template <size_t N>
std::string named(std::string_view prefix, const std::array<std::string_view, N>& names, int32_t stage) {
    if (stage < 0 || static_cast<size_t>(stage) >= N) throw Error("no such stage: " + number(stage));
    return std::string(prefix) + std::string(names[static_cast<size_t>(stage)]);
}

}  // namespace

int32_t wheat_stage(TextView payload) { return stage(payload, kWheat, kWheatStages); }
std::string wheat_state(int32_t s) { return named(kWheat, kWheatStages, s); }
int32_t moisture(TextView payload) { return std::max(0, stage(payload, kSoil, kMoistures)); }
std::string soil_state(int32_t m) { return named(kSoil, kMoistures, m); }

int32_t bush_stage_named(std::string_view name) {
    const auto it = std::find_if(kBushStages.begin(), kBushStages.end(), [&](std::string_view s) { return java::equals_ignore_case(s, name); });
    return it == kBushStages.end() ? SBG_NONE : static_cast<int32_t>(it - kBushStages.begin());
}

std::optional<sbg_bush> bush(TextView payload) {
    sbg_bush out{SBG_NONE, 0};
    fields(payload, kBush, [&](std::string_view key, std::string_view value) {
        if (key == "state") out.stage = bush_stage_named(value);
        // A time nobody can read: it grows with the next tick rather than never.
        if (key == "grow") out.ticks_left = java::parse_int(value).value_or(0);
    });
    if (out.stage < 0) return std::nullopt;
    out.ticks_left = out.stage == kRipeBush ? -1 : std::max(0, out.ticks_left);
    return out;
}

std::string bush_state(const sbg_bush& b, bool with_time) {
    const std::string s = named(std::string(kBush) + "state=", kBushStages, b.stage);
    return with_time && b.stage != kRipeBush ? s + ";grow=" + number(std::max(0, b.ticks_left)) : s;
}

}  // namespace plants

}  // namespace stonebreak
