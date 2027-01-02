#include "game/server/builds.hpp"

#include "mason/host/utf8.hpp"

#include <algorithm>
#include <utility>

namespace stonebreak::server {

namespace {

using character::Class;
using character::Points;
using saves::PlayerRecord;

const sbg_rules_data kNoTables{nullptr, nullptr, nullptr, 0, 0, 0, {}, {}, 0, 0, 1, 0};

character::Counts counts_of(const saves::Counts<int32_t>& all) {
    character::Counts out;
    for (const auto& [name, count] : all) out.put(name, count);
    return out;
}

character::Rows rows_of(const saves::Counts<int32_t>& all) {
    character::Rows out;
    for (const auto& [name, count] : all) out.push_back({name, count});
    return out;
}

bool key_valid(std::string_view key) { return !key.empty() && mason::host::to_utf16(key).size() <= static_cast<size_t>(builds::MAX_KEY_LENGTH); }

// Of skills that are paid with skill points: weapons have points of their own.
int64_t skill_points(const character::Rules& rules, const saves::Counts<int32_t>& skills) {
    int64_t sum = 0;
    for (const auto& [name, level] : skills) {
        if (!rules.weapon_of(name)) sum += level;
    }
    return sum;
}

bool bounded(const saves::Counts<int32_t>& ledger, int64_t most) {
    return ledger.size() <= static_cast<size_t>(builds::MAX_LEDGER_ENTRIES)
           && std::all_of(ledger.begin(), ledger.end(), [&](const auto& e) { return e.second >= 0 && e.second <= most && key_valid(e.first); });
}

// Nothing when one of them cannot be.
std::optional<int64_t> score_sum(const std::array<int32_t, 6>& scores) {
    int64_t sum = 0;
    for (const int32_t s : scores) {
        if (s < 1 || s > builds::MAX_ABILITY_SCORE) return std::nullopt;
        sum += s;
    }
    return sum;
}

// The classes in the order they were taken, which sets their prices: each that has ranks once. Nothing when ranks or order cannot be. A record from before
// there was an order gets the one that loading would make: the picked class, then the others as the tables have them.
std::optional<std::vector<std::string>> investment_order(const character::Rules& rules, const PlayerRecord& r) {
    if (r.ability_cp.size() > static_cast<size_t>(builds::MAX_LEDGER_ENTRIES)) return std::nullopt;
    saves::Names ranked;
    for (const auto& [key, rank] : r.ability_cp) {
        if (rank < 0) return std::nullopt;
        const auto node = rules.talent(key);
        if (!node || rank > node->talent().most) return std::nullopt;
        if (rank > 0) ranked.emplace(*character::class_of_key(key));
    }
    std::vector<std::string> order;
    if (!r.class_order) {
        if (r.character && ranked.contains(*r.character)) order.push_back(*r.character);
        for (const Class& c : rules.classes) {
            if (ranked.contains(c.id) && std::find(order.begin(), order.end(), c.id) == order.end()) order.push_back(c.id);
        }
        return order;
    }
    if (r.class_order->size() > rules.classes.size() || saves::Names(r.class_order->begin(), r.class_order->end()).size() != r.class_order->size()) return std::nullopt;
    std::copy_if(r.class_order->begin(), r.class_order->end(), std::back_inserter(order), [&](const std::string& id) { return ranked.contains(id); });
    return order.size() == ranked.size() ? std::optional(order) : std::nullopt;
}

// ---- builds nobody here knows -----------------------------------------------------------------------------------------------------------------------------

saves::Counts<int32_t> without_zeros(const saves::Counts<int32_t>& all) {
    saves::Counts<int32_t> out;
    for (const auto& e : all) {
        if (e.second != 0) out.insert(e);
    }
    return out;
}

// The order counts only for classes with ranks, and a client makes one for a save that has none.
std::optional<std::vector<std::string>> ranked_order(const PlayerRecord& r) {
    if (!r.class_order) return std::nullopt;
    std::vector<std::string> out;
    for (const std::string& id : *r.class_order) {
        const bool ranked = std::any_of(r.ability_cp.begin(), r.ability_cp.end(), [&](const auto& e) { return e.second > 0 && character::class_of_key(e.first) == std::string_view(id); });
        if (ranked) out.push_back(id);
    }
    return out;
}

bool same_build(const PlayerRecord& a, const PlayerRecord& b) {
    const auto one = ranked_order(a), other = ranked_order(b);
    return a.character == b.character && (!one || !other || *one == *other) && without_zeros(a.ability_cp) == without_zeros(b.ability_cp)
           && without_zeros(a.skills) == without_zeros(b.skills) && a.feats == b.feats && a.scores == b.scores;
}

// ---- what was counted and seen -----------------------------------------------------------------------------------------------------------------------------

bool none_less(const PlayerRecord& now, const PlayerRecord& before) {
    const auto keeps = [](auto a, auto b) { return !(a < b); };
    return keeps(now.entities_killed, before.entities_killed) && keeps(now.damage_dealt, before.damage_dealt) && keeps(now.distance, before.distance)
           && keeps(now.walked, before.walked) && keeps(now.sprinted, before.sprinted) && keeps(now.in_air, before.in_air)
           && keeps(now.seconds_in_air, before.seconds_in_air) && keeps(now.seconds_fishing, before.seconds_fishing) && keeps(now.bass_caught, before.bass_caught)
           && keeps(now.items_crafted, before.items_crafted);
}

// Nothing that was recorded is lost: what the report leaves out is taken from before. False when it has less of something, or more than anybody can have.
bool merge_records(PlayerRecord& now, const PlayerRecord& before) {
    constexpr auto kMost = static_cast<size_t>(builds::MAX_COSMETIC_ENTRIES);
    if (!none_less(now, before) || now.kills.size() > kMost || now.variants.size() > kMost) return false;
    saves::Counts<int64_t> kills = before.kills;
    for (const auto& [type, count] : now.kills) {
        const auto old = before.kills.find(type);
        if (count < 0 || (old != before.kills.end() && count < old->second) || !key_valid(type)) return false;
        kills.insert_or_assign(type, count);
    }
    saves::Counts<saves::Names> variants = before.variants;
    for (const auto& [type, seen] : now.variants) {
        const auto old = before.variants.find(type);
        if (!key_valid(type) || seen.size() > static_cast<size_t>(builds::MAX_VARIANTS_PER_TYPE)
            || (old != before.variants.end() && !std::includes(seen.begin(), seen.end(), old->second.begin(), old->second.end())) || !std::all_of(seen.begin(), seen.end(), key_valid)) {
            return false;
        }
        variants.insert_or_assign(type, seen);
    }
    if (kills.size() > kMost || variants.size() > kMost || now.weaknesses.size() > kMost
        || !std::includes(now.weaknesses.begin(), now.weaknesses.end(), before.weaknesses.begin(), before.weaknesses.end())
        || !std::all_of(now.weaknesses.begin(), now.weaknesses.end(), key_valid)) {
        return false;
    }
    now.kills = std::move(kills);
    now.variants = std::move(variants);
    return true;
}

struct Pools {
    int64_t cp, sp, fp, ap;
};

// What is left of each kind after the report's spending: what the server has for him, and what he spent before, less what he spends now.
std::optional<Pools> pools_after(const Builds& builds, const character::Character& stats, const PlayerRecord& r, const std::vector<std::string>& order) {
    const character::Rules& rules = *builds.rules();
    const sbg_character_view& has = stats.view();
    const character::Counts ranks = counts_of(r.ability_cp), skills = counts_of(r.skills);
    Pools left{};
    left.cp = int64_t{has.state.talent_points} + has.talent_points_spent - rules.price_of(ranks, order);
    if (left.cp < 0) return std::nullopt;

    saves::Counts<int32_t> held;
    for (int32_t i = 0; i < has.state.skill_count; i++) held.insert_or_assign(has.state.skills[i].name, has.state.skills[i].count);
    const int64_t owned = has.state.skill_points + skill_points(rules, held);
    if (!bounded(r.skills, std::max<int64_t>(owned, SBG_TRAINED_RANKS - 1))) return std::nullopt;
    left.sp = owned - skill_points(rules, r.skills);
    if (left.sp < 0) return std::nullopt;
    // Training comes with ranks. Old saves may have more of it than they earned, which they keep.
    const int32_t training = rules.training_spent(skills);
    if (training > has.training_spent && training > rules.training_earned(ranks, order)) return std::nullopt;

    if (r.feats.size() > static_cast<size_t>(builds::MAX_LEDGER_ENTRIES)) return std::nullopt;
    for (const std::string& id : r.feats) {
        const character::Feat* feat = rules.find_feat(id);
        if (feat == nullptr || (!stats.has_feat(id) && feat->level > has.state.level)) return std::nullopt;
    }
    left.fp = int64_t{has.state.feat_points} + has.state.feat_count - static_cast<int64_t>(r.feats.size());
    if (left.fp < 0) return std::nullopt;

    const auto sum = score_sum(r.scores);
    if (!sum) return std::nullopt;
    int64_t before = 0;
    for (int32_t i = 0; i < SBG_SCORES; i++) before += has.state.scores[i];
    left.ap = has.state.score_points - (*sum - before);
    if (left.ap < 0 || *sum + left.ap > builds::MAX_SCORE_BUDGET) return std::nullopt;
    return left;
}

}  // namespace

// ---- the tables -------------------------------------------------------------------------------------------------------------------------------------------

Builds::Builds(const sbg_rules_host& host)
    : rules_(host.builds != nullptr ? host.builds->rules : std::make_shared<const character::Rules>(kNoTables)), known_(host.builds != nullptr) {
    for (int32_t i = 0; i < host.background_count; i++) backgrounds_.emplace(host.backgrounds[i].id, &host.backgrounds[i]);
}

const sbg_background* Builds::background(std::optional<std::string_view> id) const {
    if (!id) return nullptr;
    const auto it = backgrounds_.find(*id);
    return it == backgrounds_.end() ? nullptr : it->second;
}

void take_record(character::Character& into, const Builds& builds, const PlayerRecord& r) {
    character::State s;
    s.character = r.character;
    s.classes = r.class_order;
    s.ranks = rows_of(r.ability_cp);
    s.skills = rows_of(r.skills);
    s.feats.assign(r.feats.begin(), r.feats.end());
    s.scores = r.scores;
    s.talent_points = r.cp;
    s.skill_points = r.sp;
    s.feat_points = r.fp;
    s.score_points = r.ap;
    s.level = r.level;
    s.xp = r.xp;
    if (builds.known()) {
        into.load(s);
    } else {
        if (!s.classes) s.classes.emplace();
        s.level = std::max(1, s.level);
        s.xp = std::max(0, s.xp);
        into.restore(s);
    }
    into.publish();
}

// ---- what is spent for good -------------------------------------------------------------------------------------------------------------------------------------------

SpendFloor SpendFloor::of(const PlayerRecord& r) { return {r.ability_cp, r.skills, r.feats, r.scores}; }

bool SpendFloor::admits(const PlayerRecord& r) const {
    const auto covers = [](const saves::Counts<int32_t>& has, const saves::Counts<int32_t>& least) {
        return std::all_of(least.begin(), least.end(), [&](const auto& e) {
            const auto it = has.find(e.first);
            return (it == has.end() ? 0 : it->second) >= e.second;
        });
    };
    if (!covers(r.ability_cp, ability_cp) || !covers(r.skills, skills) || !std::includes(r.feats.begin(), r.feats.end(), feats.begin(), feats.end())) return false;
    return !scores || std::equal(scores->begin(), scores->end(), r.scores.begin(), [](int32_t least, int32_t has) { return has >= least; });
}

// ---- reports -------------------------------------------------------------------------------------------------------------------------------------------

namespace builds {

std::optional<PlayerRecord> normalize(const Builds& builds, const character::Character& stats, const PlayerRecord& baseline, const SpendFloor& floor, const PlayerRecord& candidate) {
    if (!floor.admits(candidate)) return std::nullopt;
    const sbg_character_state& has = stats.view().state;
    PlayerRecord out = candidate;
    if (builds.known()) {
        if (!builds.has_class(candidate.character)) return std::nullopt;
        auto order = investment_order(*builds.rules(), candidate);
        if (!order) return std::nullopt;
        const auto left = pools_after(builds, stats, candidate, *order);
        if (!left) return std::nullopt;
        out.class_order = std::move(*order);
        out.cp = static_cast<int32_t>(left->cp);
        out.sp = static_cast<int32_t>(left->sp);
        out.fp = static_cast<int32_t>(left->fp);
        out.ap = static_cast<int32_t>(left->ap);
    } else {
        if (!same_build(candidate, baseline)) return std::nullopt;
        out.character = baseline.character;
        out.class_order = baseline.class_order;
        out.ability_cp = baseline.ability_cp;
        out.skills = baseline.skills;
        out.cp = has.talent_points;
        out.sp = has.skill_points;
        out.fp = has.feat_points;
        out.ap = has.score_points;
    }
    out.level = has.level;
    out.xp = has.xp;
    if (!merge_records(out, baseline)) return std::nullopt;
    // What he has is the server's, whatever he says.
    out.slots = baseline.slots;
    out.worn = baseline.worn;
    out.hotbar = baseline.hotbar;
    out.blobs = {};
    if (out.text().size() > static_cast<size_t>(MAX_ACCEPTED_BYTES)) return std::nullopt;
    out.blobs = baseline.blobs;  // the scripts'; it does not count against him
    return out;
}

std::optional<PlayerRecord> normalize_creation(const Builds& builds, const PlayerRecord& candidate) {
    const Points first = character::granted(1);
    const auto sum = score_sum(candidate.scores);
    if (!sum) return std::nullopt;
    // Somebody may have given up scores below 10 for more points than the usual 27.
    const int32_t ap = std::clamp(candidate.ap, 0, CREATION_BUDGET - 6);
    if (*sum + ap > MAX_SCORE_BUDGET) return std::nullopt;

    PlayerRecord out = candidate;
    out.cp = first.talent;
    out.sp = first.skill;
    out.fp = first.feat;
    if (builds.known()) {
        const character::Rules& rules = *builds.rules();
        if (!builds.has_class(candidate.character)) return std::nullopt;
        auto order = investment_order(rules, candidate);
        if (!order) return std::nullopt;
        const character::Counts ranks = counts_of(candidate.ability_cp);
        const int64_t talents = rules.price_of(ranks, *order);
        if (!bounded(candidate.skills, std::max<int64_t>(first.skill, SBG_TRAINED_RANKS - 1))) return std::nullopt;
        const int64_t skills = skill_points(rules, candidate.skills);
        if (rules.training_spent(counts_of(candidate.skills)) > rules.training_earned(ranks, *order)) return std::nullopt;
        for (const std::string& id : candidate.feats) {
            const character::Feat* feat = rules.find_feat(id);
            if (feat == nullptr || feat->level > 1) return std::nullopt;
        }
        if (talents > first.talent || skills > first.skill || candidate.feats.size() > static_cast<size_t>(first.feat)) return std::nullopt;
        out.class_order = std::move(*order);
        out.cp -= static_cast<int32_t>(talents);
        out.sp -= static_cast<int32_t>(skills);
        out.fp -= static_cast<int32_t>(candidate.feats.size());
    } else {
        // What any of it costs is not known here. He keeps the points for it.
        out.character.reset();
        out.class_order.reset();
        out.ability_cp.clear();
        out.skills.clear();
        out.feats.clear();
    }
    out.level = 1;
    out.xp = 0;
    out.ap = ap;
    out.runes = {};
    out.blobs = {};
    return out;
}

std::optional<PlayerRecord> fresh_character(const Builds& builds, const PlayerRecord* creation, const std::optional<std::string>& background, const std::optional<std::string>& world,
                                            const Vec3d& spawn) {
    PlayerRecord r;
    if (creation != nullptr) {
        r = *creation;
    } else {
        const Points first = character::granted(1);
        r.cp = first.talent;
        r.sp = first.skill;
        r.fp = first.feat;
        r.saved = saves::LocalTime::now();
    }
    const auto sum = score_sum(r.scores);
    if (!sum || *sum + r.ap > CREATION_BUDGET) return std::nullopt;
    if (const sbg_background* from = builds.background(background)) {
        r.scores = character::with_background(r.scores, from->scores);
        for (int32_t i = 0; i < from->skill_count; i++) {
            int32_t& level = r.skills[from->skills[i].name];
            level = character::plus(level, from->skills[i].count);
        }
    }
    r.level = 1;
    r.xp = 0;
    r.world = world;
    r.slots.assign(SBG_FIRST_WORN, {});
    r.hotbar = 0;
    r.health = 20.0f;
    r.runes = {};
    r.entities_killed = r.bass_caught = r.items_crafted = 0;
    r.damage_dealt = r.distance = r.walked = r.sprinted = r.in_air = r.seconds_in_air = r.seconds_fishing = 0;
    r.kills.clear();
    r.variants.clear();
    r.weaknesses.clear();
    r.position = {spawn.x, spawn.y, spawn.z};
    r.rotation = {};
    return r;
}

}  // namespace builds

}  // namespace stonebreak::server
