#include "game/character/character.hpp"

#include "game/error.hpp"

#include <algorithm>
#include <utility>

namespace stonebreak::character {

namespace {

template <class T>
void need_row(const T* row, int32_t count, const char* what) {
    if (count < 0 || (row == nullptr && count > 0)) throw Error(std::string("no ") + what);
}

int32_t xp_to_next(int32_t level) { return plus(200, times(level / 5, 50)); }

}  // namespace

// ---- states ------------------------------------------------------------------------------------------------------------------------------------------------

namespace {

Rows rows_of(const sbg_named_count* from, int32_t count) {
    need_row(from, count, "counts");
    Rows rows;
    for (int32_t i = 0; i < count; i++) {
        if (from[i].name == nullptr) throw Error("a count without a name");
        rows.push_back({from[i].name, from[i].count});
    }
    return rows;
}

// putAll
void put_all(Counts& to, const Rows& rows) {
    to.reserve_for(rows.size());
    for (const Row& r : rows) to.put(r.name, r.count);
}

}  // namespace

Counts counts_of(const sbg_named_count* from, int32_t count) {
    Counts out;
    put_all(out, rows_of(from, count));
    return out;
}

int32_t count_of(const Rows& in, std::string_view name) {
    const auto it = std::find_if(in.begin(), in.end(), [&](const Row& r) { return r.name == name; });
    return it == in.end() ? 0 : it->count;
}
bool State::has_feat(std::string_view id) const { return std::find(feats.begin(), feats.end(), id) != feats.end(); }

std::vector<std::string> texts_of(const char* const* from, int32_t count) {
    need_row(from, count, "names");
    std::vector<std::string> out;
    for (int32_t i = 0; i < count; i++) {
        if (from[i] == nullptr) throw Error("a name is missing");
        out.emplace_back(from[i]);
    }
    return out;
}

State State::of(const sbg_character_state& from) {
    State s;
    if (from.character != nullptr) s.character = from.character;
    if (from.classes != nullptr) s.classes = texts_of(from.classes, from.class_count);
    s.ranks = rows_of(from.ranks, from.rank_count);
    s.skills = rows_of(from.skills, from.skill_count);
    s.feats = texts_of(from.feats, from.feat_count);
    if (from.scores != nullptr) std::copy_n(from.scores, SBG_SCORES, s.scores.emplace().begin());
    s.talent_points = from.talent_points;
    s.skill_points = from.skill_points;
    s.feat_points = from.feat_points;
    s.score_points = from.score_points;
    s.level = from.level;
    s.xp = from.xp;
    return s;
}

std::array<int32_t, SBG_SCORES> with_background(std::array<int32_t, SBG_SCORES> scores, const int32_t* more) {
    if (more == nullptr) return scores;
    for (size_t i = 0; i < scores.size(); i++) scores[i] = std::max(1, plus(scores[i], more[i]));
    return scores;
}

// ---- levels ------------------------------------------------------------------------------------------------------------------------------------------------

Character::Character(std::shared_ptr<const Rules> rules) : rules_(std::move(rules)) {
    const Points first = granted(1);
    talent_points_ = first.talent;
    skill_points_ = first.skill;
    feat_points_ = first.feat;
    scores_.fill(10);
    publish();
}

void Character::add_xp(int32_t amount) {
    if (amount <= 0) return;
    xp_ = plus(xp_, amount);
    while (xp_ >= xp_to_next(level_)) {
        xp_ -= xp_to_next(level_);
        level_ = plus(level_, 1);
        const Points more = granted_with(level_);
        talent_points_ = plus(talent_points_, more.talent);
        skill_points_ = plus(skill_points_, more.skill);
        feat_points_ = plus(feat_points_, more.feat);
    }
}

// Going down never takes back what is spent, so the points stop at 0.
void Character::set_level(int32_t level) {
    level = std::max(1, level);
    const Points now = granted(level), before = granted(level_);
    const auto moved = [](int32_t points, int32_t to, int32_t from) { return std::max(0, minus(plus(points, to), from)); };
    talent_points_ = moved(talent_points_, now.talent, before.talent);
    skill_points_ = moved(skill_points_, now.skill, before.skill);
    feat_points_ = moved(feat_points_, now.feat, before.feat);
    level_ = level;
    xp_ = 0;
    derive();
}

void Character::progress(int32_t level, int32_t xp, const Points& points, int32_t score_points) {
    level_ = std::max(1, level);
    xp_ = std::max(0, xp);
    talent_points_ = std::max(0, points.talent);
    skill_points_ = std::max(0, points.skill);
    feat_points_ = std::max(0, points.feat);
    score_points_ = std::max(0, score_points);
    derive();
}

void Character::pick(std::optional<std::string> id) {
    class_ = std::move(id);
    ledger_++;
}

void Character::apply_background(const int32_t* scores, const sbg_named_count* skills, int32_t count) {
    const Rows more = rows_of(skills, count);
    scores_ = with_background(scores_, scores);
    Counts with = skills_.copied();
    for (const Row& r : more) with.add(r.name, r.count);
    skills_.clear();
    skills_.put_all(with);
    ledger_++;
    derive();
}

// ---- talents ------------------------------------------------------------------------------------------------------------------------------------------------

// A class is taken with its first rank.
bool Character::add_rank(std::string_view key) {
    if (lock(key)) return false;
    ledger_++;
    const std::string id(*class_of_key(key));
    const auto class_before = class_;
    const int32_t before = spent();
    ranks_.add(key, 1);
    if (std::find(classes_.begin(), classes_.end(), id) == classes_.end()) classes_.push_back(id);
    follow_first_class(class_before);
    talent_points_ = minus(talent_points_, minus(spent(), before));
    undos_.push_back({Spent::Rank, std::string(key), -1, class_before});
    return true;
}

std::optional<std::string> Character::lock(std::optional<std::string_view> key) const {
    if (!key) return "Unknown talent";
    if (const auto ability = rules_->ability(*key)) {
        std::vector<std::string_view> by;
        for (const Path& path : ability->of->paths) {
            if (path.ability == ability->index) by.push_back(path.name);
        }
        std::string text = "Comes with ";
        for (size_t i = 0; i < by.size(); i++) text.append(i == 0 ? "" : i + 1 == by.size() ? " or " : ", ").append(by[i]);
        return text;
    }
    const auto node = rules_->talent(*key);
    if (!node) return "Unknown talent";
    if (rank(*key) >= node->talent().most) return "Max rank";
    const int32_t gate = rules_->gates[static_cast<size_t>(node->tier)];
    if (ranks_below(ranks_, node->of->id, node->tier) < gate) {
        constexpr const char* kNumerals[] = {"I", "II", "III", "IV"};
        return "Needs " + std::to_string(gate) + " ranks in " + (node->tier == 1 ? "Tier I" : std::string("Tiers I\u2013") + kNumerals[node->tier - 1]);
    }
    if (node->tier > 0 && rank(Rules::key(*node, node->tier - 1)) <= 0)
        return "Needs " + node->of->paths[static_cast<size_t>(node->path)].talents[static_cast<size_t>(node->tier - 1)].name;
    const int32_t price = class_price(node->of->id);
    if (talent_points_ < price) return "Not enough CP (costs " + std::to_string(price) + ")";
    return std::nullopt;
}

// The slot it has, or the one it would have.
int32_t Character::class_price(std::optional<std::string_view> id) const {
    const auto it = id ? std::find(classes_.begin(), classes_.end(), *id) : classes_.end();
    return rules_->price(static_cast<int32_t>(it - classes_.begin()));
}

bool Character::has_ability(std::string_view key) const {
    const auto ability = rules_->ability(key);
    if (!ability) return false;
    for (size_t p = 0; p < ability->of->paths.size(); p++) {
        if (ability->of->paths[p].ability != ability->index) continue;
        for (int32_t t = 0; t < SBG_TIERS; t++) {
            if (rank(Rules::key({ability->of, static_cast<int32_t>(p), t}, t)) > 0) return true;
        }
    }
    return false;
}

int32_t Character::ranks_below(const Counts& ranks, std::string_view id, int32_t tier) const {
    int32_t sum = 0;
    ranks.each([&](const std::string& key, int32_t n) {
        const int32_t t = rules_->tier(key);
        if (t >= 0 && t < tier && class_of_key(key) == id) sum = plus(sum, n);
    });
    return sum;
}

// It may keep its ranks: the gate of its tier and the talent above it.
bool Character::stands(const Counts& ranks, const Rules::Node& node) const {
    return ranks_below(ranks, node.of->id, node.tier) >= rules_->gates[static_cast<size_t>(node.tier)]
           && (node.tier == 0 || ranks.get(Rules::key(node, node.tier - 1), 0) > 0);
}

namespace {

// Every talent of a key's class: paths in their order, tiers in theirs. Until `take` says false.
template <class Take>
bool each_talent(const Rules& rules, std::string_view key, const Take& take) {
    const auto id = class_of_key(key);
    const Class* c = id ? rules.find_class(*id) : nullptr;
    if (c == nullptr) return true;
    for (size_t p = 0; p < c->paths.size(); p++) {
        for (int32_t t = 0; t < SBG_TIERS; t++) {
            if (!take(Rules::Node{c, static_cast<int32_t>(p), t})) return false;
        }
    }
    return true;
}

}  // namespace

bool Character::removable(std::string_view key) {
    if (rank(key) <= 0) return false;
    ranks_.add(key, -1);
    const auto may = [&] {
        if (rules_->training_earned(ranks_, classes_) < rules_->training_spent(skills_)) return false;
        return each_talent(*rules_, key, [&](const Rules::Node& node) { return rank(Rules::key(node, node.tier)) <= 0 || stands(ranks_, node); });
    };
    bool result;
    try {
        result = may();
    } catch (...) {
        ranks_.add(key, 1);
        throw;
    }
    ranks_.add(key, 1);
    return result;
}

// What a class costs follows from its place, so a class that leaves makes the later ones cheaper.
bool Character::remove_rank(std::string_view key) {
    if (!removable(key)) return false;
    ledger_++;
    const int32_t before = spent();
    ranks_.add(key, -1);
    ranks_.remove_if_is(key, 0);
    leave_class(class_of_key(key).value_or("null"));
    follow_first_class(class_);
    talent_points_ = minus(talent_points_, minus(spent(), before));
    return true;
}

void Character::leave_class(std::string_view id) {
    if (class_ranks(id) != 0) return;
    const auto it = std::find(classes_.begin(), classes_.end(), id);
    if (it != classes_.end()) classes_.erase(it);
}

void Character::follow_first_class(std::optional<std::string> otherwise) { class_ = classes_.empty() ? std::move(otherwise) : std::optional(classes_.front()); }

// ---- skills, feats, scores, weapons -----------------------------------------------------------------------------------------------------------------------------

// The ranks of weapon groups are skills too, but not for skill points.
void Character::add_skill(std::string_view id) {
    if (skill_points_ <= 0 || rules_->weapon_of(id)) return;
    skill_points_--;
    ledger_++;
    skills_.add(id, 1);
    undos_.push_back({Spent::Skill, std::string(id), -1, std::nullopt});
}

bool Character::feat_open(std::string_view id) const {
    if (feat_points_ <= 0 || has_feat(id)) return false;
    const Feat* feat = rules_->find_feat(id);
    return feat != nullptr && feat->level <= level_;
}
void Character::add_feat(std::string_view id) {
    if (!feat_open(id)) return;
    feat_points_--;
    ledger_++;
    feats_.put(id, 1);
    undos_.push_back({Spent::Feat, std::string(id), -1, std::nullopt});
}

void Character::raise_score(int32_t score) {
    if (score_points_ <= 0 || score < 0 || score >= SBG_SCORES) return;
    score_points_--;
    int32_t& s = scores_[static_cast<size_t>(score)];
    s = plus(s, 1);
    ledger_++;
    derive();
    undos_.push_back({Spent::Score, {}, score, std::nullopt});
}
void Character::lower_score(int32_t score) {
    if (score < 0 || score >= SBG_SCORES || scores_[static_cast<size_t>(score)] <= 1) return;
    scores_[static_cast<size_t>(score)]--;
    score_points_ = plus(score_points_, 1);
    ledger_++;
    derive();
}

const std::string& Character::weapon_skill(int32_t group) const {
    if (group < 0 || group >= static_cast<int32_t>(rules_->weapons.size())) throw Error("no weapon group " + std::to_string(group));
    return rules_->weapons[static_cast<size_t>(group)];
}
int32_t Character::weapon(int32_t group) const { return trained(skill(weapon_skill(group))); }
void Character::set_weapon(int32_t group, int32_t rank) {
    const std::string& id = weapon_skill(group);
    if (rank < 0 || rank >= SBG_TRAINED_RANKS) throw Error("no weapon rank " + std::to_string(rank));
    ledger_++;
    if (rank == 0) {
        skills_.remove(id);
    } else {
        skills_.put(id, rank);
    }
}
bool Character::weapon_open(int32_t group) const {
    const int32_t next = weapon(group) + 1;
    return minus(rules_->training_earned(ranks_, classes_), rules_->training_spent(skills_)) > 0 && next < SBG_TRAINED_RANKS
           && level_ >= rules_->weapon_levels[static_cast<size_t>(next)];
}
bool Character::train_weapon(int32_t group) {
    if (!weapon_open(group)) return false;
    set_weapon(group, weapon(group) + 1);
    undos_.push_back({Spent::Training, {}, group, std::nullopt});
    return true;
}

// ---- taking back ------------------------------------------------------------------------------------------------------------------------------------------------

bool Character::undo() {
    if (undos_.empty()) return false;
    const Undo last = std::move(undos_.back());
    undos_.pop_back();
    ledger_++;
    switch (last.kind) {
        case Spent::Rank: {
            const int32_t before = spent();
            ranks_.add(last.key, -1);
            ranks_.remove_if_is(last.key, 0);
            leave_class(*class_of_key(last.key));
            follow_first_class(last.class_before);
            talent_points_ = minus(talent_points_, minus(spent(), before));
            break;
        }
        case Spent::Skill:
            skill_points_ = plus(skill_points_, 1);
            skills_.add(last.key, -1);
            skills_.remove_if_is(last.key, 0);
            break;
        case Spent::Feat:
            feat_points_ = plus(feat_points_, 1);
            feats_.remove(last.key);
            break;
        case Spent::Score: lower_score(last.index); return true;
        case Spent::Training: set_weapon(last.index, std::max(0, weapon(last.index) - 1)); break;
    }
    derive();
    return true;
}

// A point that is given back here is no allocation any more, so undo must not find it.
void Character::forget(Spent kind, std::string_view key, int32_t index) {
    const auto it = std::find_if(undos_.rbegin(), undos_.rend(), [&](const Undo& u) { return u.kind == kind && u.key == key && u.index == index; });
    if (it != undos_.rend()) undos_.erase(std::next(it).base());
}

// What stood on the rank goes too, unless one of those was there before: then nothing happens. Nor may it leave more weapon ranks than are earned.
bool Character::refund_rank(std::string_view key, const State& since) {
    if (!rules_->talent(key) || rank(key) <= count_of(since.ranks, key)) return false;
    const std::string id(*class_of_key(key));
    Counts ranks = ranks_.copied();
    ranks.add(key, -1);
    ranks.remove_if_is(key, 0);
    for (bool changed = true; changed;) {
        changed = false;
        const bool all = each_talent(*rules_, key, [&](const Rules::Node& node) {
            const std::string k = Rules::key(node, node.tier);
            if (ranks.get(k, 0) <= 0 || stands(ranks, node)) return true;
            if (count_of(since.ranks, k) > 0) return false;
            ranks.remove(k);
            changed = true;
            return true;
        });
        if (!all) return false;
    }
    std::vector<std::string> classes = classes_;
    if (ranks_in(ranks, id) == 0) {
        const auto it = std::find(classes.begin(), classes.end(), id);
        if (it != classes.end()) classes.erase(it);
    }
    if (rules_->training_earned(ranks, classes) < rules_->training_spent(skills_)) return false;
    ledger_++;
    ranks_.each([&](const std::string& k, int32_t n) {
        for (int32_t gone = minus(n, ranks.get(k, 0)); gone > 0; gone--) forget(Spent::Rank, k, -1);
    });
    const int32_t before = spent();
    ranks_.clear();
    ranks_.put_all(ranks);
    classes_ = std::move(classes);
    follow_first_class(since.character);
    talent_points_ = minus(talent_points_, minus(spent(), before));
    derive();
    return true;
}

bool Character::refund_skill(std::string_view id, const State& since) {
    if (rules_->weapon_of(id) || skill(id) <= count_of(since.skills, id)) return false;
    skill_points_ = plus(skill_points_, 1);
    ledger_++;
    skills_.add(id, -1);
    skills_.remove_if_is(id, 0);
    forget(Spent::Skill, id, -1);
    return true;
}

bool Character::refund_weapon(int32_t group, const State& since) {
    const int32_t rank = weapon(group);
    if (rank <= trained(count_of(since.skills, weapon_skill(group)))) return false;
    set_weapon(group, rank - 1);
    forget(Spent::Training, {}, group);
    return true;
}

bool Character::refund_feat(std::string_view id, const State& since) {
    if (since.has_feat(id) || !feats_.remove(id)) return false;
    feat_points_ = plus(feat_points_, 1);
    ledger_++;
    forget(Spent::Feat, id, -1);
    return true;
}

bool Character::refund_score(int32_t score, const State& since) {
    if (!since.scores) throw Error("no scores to compare with");
    if (score < 0 || score >= SBG_SCORES || scores_[static_cast<size_t>(score)] <= (*since.scores)[static_cast<size_t>(score)]) return false;
    lower_score(score);
    forget(Spent::Score, {}, score);
    return true;
}

// ---- as a whole -----------------------------------------------------------------------------------------------------------------------------------------------------

void Character::take(const State& s) {
    ledger_++;
    class_ = s.character;
    ranks_.clear();
    put_all(ranks_, s.ranks);
    skills_.clear();
    put_all(skills_, s.skills);
    feats_.clear();
    for (const std::string& feat : s.feats) feats_.put(feat, 1);
    if (s.scores) scores_ = *s.scores;
    talent_points_ = s.talent_points;
    skill_points_ = s.skill_points;
    feat_points_ = s.feat_points;
    score_points_ = s.score_points;
    derive();
}

void Character::load(const State& s) {
    take(s);
    level_ = std::max(1, s.level);
    xp_ = std::max(0, s.xp);
    if (s.classes) {
        classes_ = *s.classes;
    } else {
        // From before several classes: what was spent then had other prices, so the points are worked out from the level.
        classes_ = classes_by_ranks();
        talent_points_ = std::max(0, minus(granted(level_).talent, spent()));
    }
    drop_ability_ranks();
    follow_first_class(s.character);
}

void Character::restore(const State& s) {
    if (!s.scores || !s.classes) throw Error("that is no whole state");
    take(s);
    classes_ = *s.classes;
    level_ = s.level;
    xp_ = s.xp;
}

bool Character::differs(const State& s) const {
    const auto same = [](const Counts& own, const Rows& other) {
        return own.size() == other.size() && std::all_of(other.begin(), other.end(), [&](const Row& r) {
            const int32_t* n = own.find(r.name);
            return n != nullptr && *n == r.count;
        });
    };
    return class_ != s.character || classes_ != s.classes || !same(ranks_, s.ranks) || !same(skills_, s.skills) || feats_.size() != s.feats.size()
           || !std::all_of(s.feats.begin(), s.feats.end(), [&](const std::string& feat) { return has_feat(feat); }) || scores_ != s.scores
           || score_points_ != s.score_points || talent_points_ != s.talent_points || skill_points_ != s.skill_points || feat_points_ != s.feat_points
           || level_ != s.level || xp_ != s.xp;
}

// The picked one first, the others in the order of the rules.
std::vector<std::string> Character::classes_by_ranks() const {
    std::vector<std::string> out;
    if (class_ && class_ranks(*class_) > 0) out.push_back(*class_);
    for (const Class& c : rules_->classes) {
        if (class_ranks(c.id) > 0 && std::find(out.begin(), out.end(), c.id) == out.end()) out.push_back(c.id);
    }
    return out;
}

// Abilities could be bought once. Their ranks go, and what they cost comes back.
void Character::drop_ability_ranks() {
    if (ranks_.all([](const std::string& key, int32_t) { return is_talent_key(key); })) return;
    const int32_t before = spent();
    ranks_.remove_keys([](const std::string& key) { return !is_talent_key(key); });
    std::erase_if(classes_, [&](const std::string& id) { return class_ranks(id) == 0; });
    talent_points_ = plus(talent_points_, minus(before, spent()));
}

// ---- the view -----------------------------------------------------------------------------------------------------------------------------------------------------------

void Character::publish() {
    const auto rows = [](const Counts& from, std::vector<sbg_named_count>& to) {
        to.clear();
        from.each([&](const std::string& key, int32_t n) { to.push_back({key.c_str(), n}); });
        to.push_back({nullptr, 0});  // so that an empty one is somewhere too
    };
    rows(ranks_, rank_rows_);
    rows(skills_, skill_rows_);
    class_rows_.clear();
    for (const std::string& id : classes_) class_rows_.push_back(id.c_str());
    class_rows_.push_back(nullptr);
    feat_rows_.clear();
    feat_names_.clear();
    feats_.each([&](const std::string& id, char) {
        const Feat* feat = rules_->find_feat(id);
        feat_rows_.push_back(id.c_str());
        feat_names_.push_back(feat == nullptr ? id.c_str() : feat->name.c_str());
    });
    feat_rows_.push_back(nullptr);
    feat_names_.push_back(nullptr);

    sbg_character_state& s = view_.state;
    s.character = class_ ? class_->c_str() : nullptr;
    s.classes = class_rows_.data();
    s.ranks = rank_rows_.data();
    s.skills = skill_rows_.data();
    s.feats = feat_rows_.data();
    s.scores = scores_.data();
    s.class_count = static_cast<int32_t>(classes_.size());
    s.rank_count = static_cast<int32_t>(ranks_.size());
    s.skill_count = static_cast<int32_t>(skills_.size());
    s.feat_count = static_cast<int32_t>(feats_.size());
    s.talent_points = talent_points_;
    s.skill_points = skill_points_;
    s.feat_points = feat_points_;
    s.score_points = score_points_;
    s.level = level_;
    s.xp = xp_;

    const Class* c = class_ ? rules_->find_class(*class_) : nullptr;
    view_.background = background_ ? background_->c_str() : nullptr;
    view_.title = c != nullptr ? c->name.c_str() : class_ ? class_->c_str() : "Adventurer";
    view_.feat_names = feat_names_.data();
    view_.ledger = ledger_;
    view_.changes++;
    view_.undos = static_cast<int32_t>(undos_.size());
    view_.xp_to_next = xp_to_next(level_);
    view_.talent_points_spent = spent();
    view_.training_earned = rules_->training_earned(ranks_, classes_);
    view_.training_spent = rules_->training_spent(skills_);
    const auto score = [&](int32_t which) { return static_cast<float>(scores_[static_cast<size_t>(which)]); };
    view_.max_health = score(SBG_CONSTITUTION) * SBG_HEALTH_PER_CONSTITUTION;
    view_.max_stamina = score(SBG_DEXTERITY) * SBG_STAMINA_PER_DEXTERITY;
    view_.max_mana = score(SBG_WISDOM) * SBG_MANA_PER_WISDOM;
    view_.mana_regen = score(SBG_WISDOM) * SBG_MANA_REGEN_PER_WISDOM;
}

}  // namespace stonebreak::character
