#include "game/character/rules.hpp"

#include "game/error.hpp"
#include "game/java.hpp"

#include <algorithm>

namespace stonebreak::character {

namespace {

constexpr Points kFirst{4, 3, 1}, kLater{3, 1, 1};

template <class T>
void need_row(const T* row, int32_t count, const char* what) {
    if (count < 0 || (row == nullptr && count > 0)) throw Error(std::string("no ") + what);
}
std::string need_text(const char* text, const char* what) {
    if (text == nullptr) throw Error(std::string("no ") + what);
    return text;
}

}  // namespace

std::optional<std::string_view> class_of_key(std::string_view key) {
    const size_t end = key.find(':');
    return end == std::string_view::npos || end == 0 ? std::nullopt : std::optional(key.substr(0, end));
}

Points granted_with(int32_t level) { return level <= 1 ? kFirst : kLater; }

Points granted(int32_t level) {
    if (level < 1) return {};
    const auto sum = [&](int32_t first, int32_t later) { return plus(first, times(later, level - 1)); };
    return {sum(kFirst.talent, kLater.talent), sum(kFirst.skill, kLater.skill), sum(kFirst.feat, kLater.feat)};
}

Rules::Rules(const sbg_rules_data& d) {
    need_row(d.classes, d.class_count, "classes");
    need_row(d.feats, d.feat_count, "feats");
    need_row(d.weapons, d.weapon_count, "weapon groups");
    for (int32_t i = 0; i < d.class_count; i++) {
        const sbg_class& from = d.classes[i];
        Class c{need_text(from.id, "class id"), need_text(from.name, "class name"), {}, from.abilities};
        need_row(from.paths, from.path_count, "paths");
        for (int32_t p = 0; p < from.path_count; p++) {
            const sbg_talent_path& path = from.paths[p];
            if (path.ability < 0 || path.ability >= from.abilities) throw Error(c.id + ": path " + std::to_string(p) + " grants ability " + std::to_string(path.ability) + ", which is none");
            Path to{need_text(path.name, "path name"), path.ability, {}};
            for (size_t t = 0; t < to.talents.size(); t++) to.talents[t] = {need_text(path.talents[t].name, "talent name"), path.talents[t].most};
            c.paths.push_back(std::move(to));
        }
        classes.push_back(std::move(c));
    }
    for (int32_t i = 0; i < d.feat_count; i++) feats.push_back({need_text(d.feats[i].id, "feat id"), need_text(d.feats[i].name, "feat name"), d.feats[i].level});
    for (int32_t i = 0; i < d.weapon_count; i++) weapons.push_back(need_text(d.weapons[i], "weapon group"));
    std::copy_n(d.gates, gates.size(), gates.begin());
    std::copy_n(d.weapon_levels, weapon_levels.size(), weapon_levels.begin());
    extra_class_price = d.extra_class_price;
    training_at_start = d.training_at_start;
    training_ranks = d.training_ranks;
    training_most = d.training_most;
    if (training_ranks < 1) throw Error("a point for weapons needs at least one rank");
}

const Class* Rules::find_class(std::string_view id) const {
    const auto it = std::find_if(classes.begin(), classes.end(), [&](const Class& c) { return c.id == id; });
    return it == classes.end() ? nullptr : &*it;
}
const Feat* Rules::find_feat(std::string_view id) const {
    const auto it = std::find_if(feats.begin(), feats.end(), [&](const Feat& f) { return f.id == id; });
    return it == feats.end() ? nullptr : &*it;
}

// The numbers are read as Integer.parseInt does, so "p+0" and "p00" are path 0 too.
std::optional<Rules::Node> Rules::talent(std::string_view key) const {
    if (!is_talent_key(key)) return std::nullopt;
    const auto parts = java::split(key, ':');
    if (parts.size() != 3) return std::nullopt;
    if (parts[1].empty()) throw Error("'" + std::string(key) + "' is no talent's key");
    const auto path = java::parse_int(parts[1].substr(1)), tier = java::parse_int(parts[2]);
    const auto id = class_of_key(key);
    const Class* c = id ? find_class(*id) : nullptr;
    if (c == nullptr || !path || !tier || *path < 0 || *path >= static_cast<int32_t>(c->paths.size()) || *tier < 0 || *tier >= SBG_TIERS) return std::nullopt;
    return Node{c, *path, *tier};
}

std::optional<Rules::Ability> Rules::ability(std::string_view key) const {
    const auto id = class_of_key(key);
    if (is_talent_key(key) || !id) return std::nullopt;
    const Class* c = find_class(*id);
    const auto index = java::parse_int(key.substr(id->size() + 1));
    if (c == nullptr || !index || *index < 0 || *index >= c->abilities) return std::nullopt;
    return Ability{c, *index};
}

int32_t Rules::tier(std::string_view key) const {
    const auto node = talent(key);
    return node ? node->tier : -1;
}

std::string Rules::key(const Node& node, int32_t tier) { return node.of->id + ":p" + std::to_string(node.path) + ':' + std::to_string(tier); }

std::optional<int32_t> Rules::weapon_of(std::string_view skill) const {
    for (size_t i = 0; i < weapons.size(); i++) {
        const std::string& own = weapons[i];
        // The group may be written in any case, the word before it may not.
        const size_t word = own.find('.') + 1;
        if (skill.size() == own.size() && skill.substr(0, word) == std::string_view(own).substr(0, word)
            && java::equals_ignore_case(skill.substr(word), std::string_view(own).substr(word)))
            return static_cast<int32_t>(i);
    }
    return std::nullopt;
}

int32_t Rules::price(int32_t place) const { return plus(1, times(std::max(0, minus(place, 1)), extra_class_price)); }

int32_t Rules::price_of(const Counts& ranks, const std::vector<std::string>& taken) const {
    int32_t sum = 0;
    for (size_t place = 0; place < taken.size(); place++) sum = plus(sum, times(ranks_in(ranks, taken[place]), price(static_cast<int32_t>(place))));
    return sum;
}

int32_t Rules::training_earned(const Counts& ranks, const std::vector<std::string>& taken) const {
    int32_t sum = training_at_start;
    for (const std::string& id : taken) sum = plus(sum, std::min(ranks_in(ranks, id) / training_ranks, training_most));
    return sum;
}

int32_t Rules::training_spent(const Counts& skills) const {
    int32_t sum = 0;
    for (const std::string& weapon : weapons) sum += trained(skills.get(weapon, 0));
    return sum;
}

int32_t ranks_in(const Counts& ranks, std::string_view id) {
    int32_t sum = 0;
    ranks.each([&](const std::string& key, int32_t n) {
        if (key.size() > id.size() && key[id.size()] == ':' && key.starts_with(id)) sum = plus(sum, n);
    });
    return sum;
}

}  // namespace stonebreak::character
