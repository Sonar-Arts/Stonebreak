// stonebreak/character.h: characters, discoveries and looks. The plain structs are in vitals.cpp and notes.cpp.
#include "stonebreak/character.h"

#include "game/abi.hpp"
#include "game/character/character.hpp"
#include "game/character/looks.hpp"
#include "game/character/notes.hpp"

#include <algorithm>
#include <utility>

using namespace stonebreak;
using namespace stonebreak::character;
using abi::give;
using abi::guard;
using abi::maybe;
using abi::need;
using abi::view;

struct sbg_character {
    Character it;
};

namespace {

Character& of(sbg_character* c) { return need(c, "character").it; }
const Character& of(const sbg_character* c) { return need(c, "character").it; }
const Rules& of(const sbg_rules* r) { return *need(r, "rules").rules; }

std::optional<std::string> owned(const char* text) { return text == nullptr ? std::nullopt : std::optional(std::string(text)); }

template <class Act>
int32_t doing(const Act& act) {
    return guard(SBG_ERROR, [&] {
        act();
        return SBG_OK;
    });
}

// What changes a character. Texts are copied before, as they may come from its view. That is made anew in any case: a change that fails halfway has happened up to there.
template <class Act>
int32_t changing(sbg_character* c, const Act& act) {
    return guard(SBG_ERROR, [&]() -> int32_t {
        Character& it = of(c);
        try {
            const int32_t result = act(it);
            it.publish();
            return result;
        } catch (...) {
            it.publish();
            throw;
        }
    });
}
template <class Act>
int32_t doing(sbg_character* c, const Act& act) {
    return changing(c, [&](Character& it) {
        act(it);
        return SBG_OK;
    });
}
template <class Ask>
int32_t asking(const sbg_character* c, const Ask& ask) {
    return guard(SBG_ERROR, [&]() -> int32_t { return ask(of(c)); });
}

}  // namespace

// ---- rules ----------------------------------------------------------------------------------------------------------------------------------------------------------------------

sbg_rules* sbg_rules_create(const sbg_rules_data* data) {
    return guard(nullptr, [&] { return new sbg_rules{std::make_shared<const Rules>(need(data, "rules"))}; });
}
void sbg_rules_destroy(sbg_rules* rules) { delete rules; }

void sbg_points_granted(int32_t level, int32_t out[3]) {
    const Points p = granted(level);
    out[0] = p.talent;
    out[1] = p.skill;
    out[2] = p.feat;
}

int32_t sbg_ranks_in(const sbg_named_count* ranks, int32_t count, const char* id, int32_t* out) {
    return doing([&] { need(out, "place for the answer") = id == nullptr ? 0 : ranks_in(counts_of(ranks, count), id); });
}
int32_t sbg_ranks_price(const sbg_rules* rules, const sbg_named_count* ranks, int32_t count, const char* const* classes, int32_t class_count, int32_t* out) {
    return doing([&] { need(out, "place for the answer") = of(rules).price_of(counts_of(ranks, count), texts_of(classes, class_count)); });
}
int32_t sbg_ranks_training(const sbg_rules* rules, const sbg_named_count* ranks, int32_t count, const char* const* classes, int32_t class_count, int32_t* out) {
    return doing([&] { need(out, "place for the answer") = of(rules).training_earned(counts_of(ranks, count), texts_of(classes, class_count)); });
}
int32_t sbg_skills_training(const sbg_rules* rules, const sbg_named_count* skills, int32_t count) {
    return guard(SBG_ERROR, [&] { return of(rules).training_spent(counts_of(skills, count)); });
}
int32_t sbg_rank_price(const sbg_rules* rules, int32_t place) {
    return guard(SBG_ERROR, [&] { return of(rules).price(place); });
}
void sbg_background_scores(const int32_t scores[SBG_SCORES], const int32_t more[SBG_SCORES], int32_t out[SBG_SCORES]) {
    std::array<int32_t, SBG_SCORES> s{};
    std::copy_n(scores, s.size(), s.begin());
    std::ranges::copy(with_background(s, more), out);
}
int32_t sbg_background_skills(const sbg_named_count* skills, int32_t count, const sbg_named_count* more, int32_t more_count, sbg_named_count* out) {
    return guard(SBG_ERROR, [&] {
        if (count < 0 || more_count < 0 || out == nullptr) throw Error("no skills");
        int32_t n = 0;
        const auto add = [&](const sbg_named_count& s) {
            if (s.name == nullptr) throw Error("a skill without a name");
            const auto it = std::find_if(out, out + n, [&](const sbg_named_count& o) { return view(o.name) == s.name; });
            if (it == out + n) {
                out[n++] = s;
            } else {
                it->count = plus(it->count, s.count);
            }
        };
        std::for_each_n(skills, count, add);
        std::for_each_n(more, more_count, add);
        return n;
    });
}
int32_t sbg_score_modifier(int32_t score) { return minus(score, 10) >> 1; }

// ---- a character --------------------------------------------------------------------------------------------------------------------------------------------------------------------

sbg_character* sbg_character_create(const sbg_rules* rules) {
    return guard(nullptr, [&] { return new sbg_character{Character(need(rules, "rules").rules)}; });
}
void sbg_character_destroy(sbg_character* c) { delete c; }
const sbg_character_view* sbg_character_get(const sbg_character* c) {
    return guard(nullptr, [&] { return &of(c).view(); });
}

int32_t sbg_character_xp(sbg_character* c, int32_t amount) {
    return doing(c, [&](Character& it) { it.add_xp(amount); });
}
int32_t sbg_character_level(sbg_character* c, int32_t level) {
    return doing(c, [&](Character& it) { it.set_level(level); });
}
int32_t sbg_character_progress(sbg_character* c, int32_t level, int32_t xp, int32_t talent, int32_t skill, int32_t feat, int32_t score) {
    return doing(c, [&](Character& it) { it.progress(level, xp, {talent, skill, feat}, score); });
}
int32_t sbg_character_pick(sbg_character* c, const char* id) {
    return doing(c, [&](Character& it) { it.pick(owned(id)); });
}
int32_t sbg_character_set_background(sbg_character* c, const char* id) {
    return doing(c, [&](Character& it) { it.set_background(owned(id)); });
}
int32_t sbg_character_background(sbg_character* c, const int32_t scores[SBG_SCORES], const sbg_named_count* skills, int32_t count) {
    return doing(c, [&](Character& it) { it.apply_background(scores, skills, count); });
}

int32_t sbg_character_rank_add(sbg_character* c, const char* key) {
    return key == nullptr ? 0 : changing(c, [&](Character& it) { return it.add_rank(std::string(key)) ? 1 : 0; });
}
int32_t sbg_character_rank_remove(sbg_character* c, const char* key) {
    return key == nullptr ? 0 : changing(c, [&](Character& it) { return it.remove_rank(std::string(key)) ? 1 : 0; });
}
int32_t sbg_character_rank_removable(sbg_character* c, const char* key) {
    // It tries, which can move the ranks about.
    return key == nullptr ? 0 : changing(c, [&](Character& it) { return it.removable(std::string(key)) ? 1 : 0; });
}
int32_t sbg_character_rank_lock(const sbg_character* c, const char* key, char* out, int32_t cap) {
    return asking(c, [&](const Character& it) { return give(it.lock(maybe(key)), out, cap); });
}
int32_t sbg_character_rank(const sbg_character* c, const char* key) {
    return c == nullptr || key == nullptr ? 0 : c->it.rank(key);
}
int32_t sbg_character_class_ranks(const sbg_character* c, const char* id) {
    return c == nullptr || id == nullptr ? 0 : c->it.class_ranks(id);
}
int32_t sbg_character_class_price(const sbg_character* c, const char* id) {
    return asking(c, [&](const Character& it) { return it.class_price(maybe(id)); });
}
int32_t sbg_character_has_ability(const sbg_character* c, const char* key) {
    return asking(c, [&](const Character& it) { return key != nullptr && it.has_ability(key) ? 1 : 0; });
}

int32_t sbg_character_skill_add(sbg_character* c, const char* id) {
    return doing(c, [&](Character& it) { it.add_skill(std::string(&need(id, "skill"))); });
}
int32_t sbg_character_skill(const sbg_character* c, const char* id) {
    return c == nullptr || id == nullptr ? 0 : c->it.skill(id);
}
int32_t sbg_character_feat_add(sbg_character* c, const char* id) {
    return id == nullptr ? SBG_OK : doing(c, [&](Character& it) { it.add_feat(std::string(id)); });
}
int32_t sbg_character_feat_open(const sbg_character* c, const char* id) {
    return asking(c, [&](const Character& it) { return id != nullptr && it.feat_open(id) ? 1 : 0; });
}
int32_t sbg_character_has_feat(const sbg_character* c, const char* id) {
    return asking(c, [&](const Character& it) { return id != nullptr && it.has_feat(id) ? 1 : 0; });
}
int32_t sbg_character_score_raise(sbg_character* c, int32_t score) {
    return doing(c, [&](Character& it) { it.raise_score(score); });
}
int32_t sbg_character_score_lower(sbg_character* c, int32_t score) {
    return doing(c, [&](Character& it) { it.lower_score(score); });
}
int32_t sbg_character_weapon(const sbg_character* c, int32_t group) {
    return asking(c, [&](const Character& it) { return it.weapon(group); });
}
int32_t sbg_character_weapon_set(sbg_character* c, int32_t group, int32_t rank) {
    return doing(c, [&](Character& it) { it.set_weapon(group, rank); });
}
int32_t sbg_character_weapon_open(const sbg_character* c, int32_t group) {
    return asking(c, [&](const Character& it) { return it.weapon_open(group) ? 1 : 0; });
}
int32_t sbg_character_weapon_train(sbg_character* c, int32_t group) {
    return changing(c, [&](Character& it) { return it.train_weapon(group) ? 1 : 0; });
}

int32_t sbg_character_undo(sbg_character* c) {
    return changing(c, [&](Character& it) { return it.undo() ? 1 : 0; });
}
int32_t sbg_character_undo_forget(sbg_character* c) {
    return doing(c, [&](Character& it) { it.forget_undos(); });
}
int32_t sbg_character_refund(sbg_character* c, int32_t kind, const char* key, int32_t index, const sbg_character_state* since) {
    return changing(c, [&](Character& it) -> int32_t {
        const State was = State::of(need(since, "state"));
        switch (kind) {
            case SBG_SPENT_RANK: return key != nullptr && it.refund_rank(std::string(key), was) ? 1 : 0;
            case SBG_SPENT_SKILL: return key != nullptr && it.refund_skill(std::string(key), was) ? 1 : 0;
            case SBG_SPENT_FEAT: return key != nullptr && it.refund_feat(std::string(key), was) ? 1 : 0;
            case SBG_SPENT_SCORE: return it.refund_score(index, was) ? 1 : 0;
            case SBG_SPENT_TRAINING: return it.refund_weapon(index, was) ? 1 : 0;
            default: throw Error("nothing is spent as " + std::to_string(kind));
        }
    });
}

int32_t sbg_character_load(sbg_character* c, const sbg_character_state* state) {
    return doing(c, [&](Character& it) { it.load(State::of(need(state, "state"))); });
}
int32_t sbg_character_restore(sbg_character* c, const sbg_character_state* state) {
    return doing(c, [&](Character& it) { it.restore(State::of(need(state, "state"))); });
}
int32_t sbg_character_differs(const sbg_character* c, const sbg_character_state* state) {
    return asking(c, [&](const Character& it) { return it.differs(State::of(need(state, "state"))) ? 1 : 0; });
}
int32_t sbg_character_creation(const sbg_character* c, char* out, int32_t cap) {
    return asking(c, [&](const Character& it) { return give(std::string_view(it.creation()), out, cap); });
}
int32_t sbg_character_join(sbg_character* c, const void* json, int64_t size) {
    if (json == nullptr || size <= 0) return SBG_OK;
    return doing(c, [&](Character& it) { it.join({static_cast<const char*>(json), static_cast<size_t>(size)}); });
}

// ---- discoveries ------------------------------------------------------------------------------------------------------------------------------------------------------------------------

sbg_discoveries* sbg_discoveries_create(void) {
    return guard(nullptr, [] { return new sbg_discoveries{}; });
}
void sbg_discoveries_destroy(sbg_discoveries* d) { delete d; }
int32_t sbg_discoveries_see(sbg_discoveries* d, int32_t type, const char* variant) {
    return doing([&] { need(d, "discoveries").it.see(type, &need(variant, "variant")); });
}
int32_t sbg_discoveries_seen(const sbg_discoveries* d, int32_t type, const char* variant) {
    return guard(SBG_ERROR, [&] { return need(d, "discoveries").it.seen(type, &need(variant, "variant")) ? 1 : 0; });
}
int32_t sbg_discoveries_find_weakness(sbg_discoveries* d, int32_t type) {
    return doing([&] { need(d, "discoveries").it.find_weakness(type); });
}
int32_t sbg_discoveries_weakness(const sbg_discoveries* d, int32_t type) {
    return guard(SBG_ERROR, [&] { return need(d, "discoveries").it.weakness(type) ? 1 : 0; });
}
int32_t sbg_discoveries_clear(sbg_discoveries* d) {
    return doing([&] { need(d, "discoveries").it.clear(); });
}
int32_t sbg_discoveries_put(sbg_discoveries* d, int32_t type, const char* const* variants, int32_t count) {
    return doing([&] { need(d, "discoveries").it.put(type, texts_of(variants, count)); });
}
int32_t sbg_discoveries_variants(const sbg_discoveries* d, int32_t type, const char* const** out) {
    return guard(SBG_ERROR, [&]() -> int32_t {
        const auto* rows = need(d, "discoveries").it.variants(type);
        if (rows == nullptr) return SBG_NONE;
        if (out != nullptr) *out = rows->data();
        return static_cast<int32_t>(rows->size());
    });
}

// ---- looks --------------------------------------------------------------------------------------------------------------------------------------------------------------------------------

namespace {

// A look and the rows that show it.
struct Given : sbg_look {
    explicit Given(Look from) : look(std::move(from)) {
        for (const auto& [slot, item] : look.items) lines.push_back({slot.c_str(), item.c_str(), SBG_LOOK_ITEM, 0});
        for (const auto& [slot, color] : look.tints) lines.push_back({slot.c_str(), nullptr, SBG_LOOK_TINT, color});
        for (const auto& [slot, shown] : look.groups) lines.push_back({slot.c_str(), nullptr, SBG_LOOK_GROUP, shown ? 1 : 0});
        rows = lines.data();
        count = static_cast<int32_t>(lines.size());
    }
    Look look;
    std::vector<sbg_look_row> lines;
};

const Cosmetics& of(const sbg_cosmetics* c) { return need(c, "cosmetics").it; }
std::string_view bytes(const void* data, int64_t size) {
    if (size < 0 || (data == nullptr && size > 0)) throw Error("no bytes");
    return {static_cast<const char*>(data), static_cast<size_t>(size)};
}
int32_t give_bytes(std::string_view from, void* out, int32_t cap) {
    if (out != nullptr && cap > 0) std::copy_n(from.data(), std::min(from.size(), static_cast<size_t>(cap)), static_cast<char*>(out));
    return static_cast<int32_t>(from.size());
}

}  // namespace

sbg_cosmetics* sbg_cosmetics_read(const void* json, int64_t size) {
    return guard(nullptr, [&] { return new sbg_cosmetics{Cosmetics(Json::parse_first(bytes(json, size)))}; });
}
void sbg_cosmetics_destroy(sbg_cosmetics* c) { delete c; }
const sbg_cosmetics_view* sbg_cosmetics_get(const sbg_cosmetics* c) {
    return guard(nullptr, [&] { return &of(c).view(); });
}

const sbg_look* sbg_look_read(const void* record, int64_t size) {
    return guard(nullptr, [&]() -> const sbg_look* { return new Given(Look::read(bytes(record, size))); });
}
const sbg_look* sbg_look_fill(const sbg_cosmetics* cosmetics, const sbg_look_row* rows, int32_t count) {
    return guard(nullptr, [&]() -> const sbg_look* {
        Look look = Look::of(rows, count);
        of(cosmetics).fill(look);
        return new Given(std::move(look));
    });
}
const sbg_look* sbg_look_accept(const sbg_cosmetics* cosmetics, const void* record, int64_t size) {
    return guard(nullptr, [&]() -> const sbg_look* { return new Given(of(cosmetics).accept(bytes(record, size))); });
}
void sbg_look_drop(const sbg_look* look) { delete static_cast<const Given*>(look); }
int32_t sbg_look_problem(const sbg_cosmetics* cosmetics, const sbg_look_row* rows, int32_t count, char* out, int32_t cap) {
    return guard(SBG_ERROR, [&] { return give(of(cosmetics).problem(Look::of(rows, count)), out, cap); });
}
int32_t sbg_look_write(const char* character, const sbg_look_row* rows, int32_t count, int32_t form, void* out, int32_t cap) {
    return guard(SBG_ERROR, [&] { return give_bytes(Look::of(rows, count).write(character, form), out, cap); });
}
int32_t sbg_creation_with_look(const void* creation, int64_t size, const char* look, char* out, int32_t cap) {
    return guard(SBG_ERROR, [&] { return give(std::string_view(creation_with_look(bytes(creation, size), &need(look, "look"))), out, cap); });
}
