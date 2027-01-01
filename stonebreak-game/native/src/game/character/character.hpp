// A character: its class, ranks, skills, feats, scores and points, and every way they are spent and given back.
#pragma once

#include "game/character/rules.hpp"

#include <cstdint>
#include <memory>
#include <optional>
#include <string>
#include <string_view>
#include <vector>

namespace stonebreak::character {

// A sbg_character_state with its own texts, since it may be the view of the character it is for. Its rows keep their order.
struct Row {
    std::string name;
    int32_t count = 0;
};
using Rows = std::vector<Row>;
struct State {
    std::optional<std::string> character;
    std::optional<std::vector<std::string>> classes;
    Rows ranks, skills;
    std::vector<std::string> feats;
    std::optional<std::array<int32_t, SBG_SCORES>> scores;
    int32_t talent_points = 0, skill_points = 0, feat_points = 0, score_points = 0;
    int32_t level = 1, xp = 0;

    static State of(const sbg_character_state& from);
    bool has_feat(std::string_view id) const;
};
int32_t count_of(const Rows& in, std::string_view name);  // 0 for what is not there

Counts counts_of(const sbg_named_count* from, int32_t count);
std::vector<std::string> texts_of(const char* const* from, int32_t count);

std::array<int32_t, SBG_SCORES> with_background(std::array<int32_t, SBG_SCORES> scores, const int32_t* more);

class Character {
public:
    explicit Character(std::shared_ptr<const Rules> rules);
    Character(const Character&) = delete;
    Character& operator=(const Character&) = delete;

    const sbg_character_view& view() const { return view_; }
    void publish();  // after a change: makes the view anew

    void add_xp(int32_t amount);
    void set_level(int32_t level);
    void progress(int32_t level, int32_t xp, const Points& points, int32_t score_points);

    void pick(std::optional<std::string> id);
    void set_background(std::optional<std::string> id) { background_ = std::move(id); }
    void apply_background(const int32_t* scores, const sbg_named_count* skills, int32_t count);

    bool add_rank(std::string_view key);
    bool remove_rank(std::string_view key);
    bool removable(std::string_view key);
    std::optional<std::string> lock(std::optional<std::string_view> key) const;
    int32_t rank(std::string_view key) const { return ranks_.get(key, 0); }
    int32_t class_ranks(std::string_view id) const { return ranks_in(ranks_, id); }
    int32_t class_price(std::optional<std::string_view> id) const;
    bool has_ability(std::string_view key) const;

    void add_skill(std::string_view id);
    int32_t skill(std::string_view id) const { return skills_.get(id, 0); }
    void add_feat(std::string_view id);
    bool feat_open(std::string_view id) const;
    bool has_feat(std::string_view id) const { return feats_.find(id) != nullptr; }
    void raise_score(int32_t score);
    void lower_score(int32_t score);
    int32_t weapon(int32_t group) const;
    void set_weapon(int32_t group, int32_t rank);
    bool weapon_open(int32_t group) const;
    bool train_weapon(int32_t group);

    bool undo();
    void forget_undos() { undos_.clear(); }
    bool refund_rank(std::string_view key, const State& since);
    bool refund_skill(std::string_view id, const State& since);
    bool refund_feat(std::string_view id, const State& since);
    bool refund_score(int32_t score, const State& since);
    bool refund_weapon(int32_t group, const State& since);

    void load(const State& state);
    void restore(const State& state);
    bool differs(const State& state) const;

    // creation.cpp
    std::string creation() const;
    void join(std::string_view json);

private:
    void take(const State& state);  // what load and restore both take as it is
    enum class Spent { Rank, Skill, Feat, Score, Training };
    struct Undo {
        Spent kind;
        std::string key;
        int32_t index = -1;
        std::optional<std::string> class_before;
        bool operator==(const Undo&) const = default;
    };

    const std::string& weapon_skill(int32_t group) const;
    int32_t ranks_below(const Counts& ranks, std::string_view class_id, int32_t tier) const;
    bool stands(const Counts& ranks, const Rules::Node& node) const;
    int32_t spent() const { return rules_->price_of(ranks_, classes_); }
    void follow_first_class(std::optional<std::string> otherwise);
    void leave_class(std::string_view id);
    void forget(Spent kind, std::string_view key, int32_t index);
    std::vector<std::string> classes_by_ranks() const;
    void drop_ability_ranks();
    void derive() { view_.derived++; }

    std::shared_ptr<const Rules> rules_;
    std::optional<std::string> background_ = "adventurer";
    std::optional<std::string> class_;
    Counts ranks_, skills_;
    std::vector<std::string> classes_;  // in the order they were taken
    Names feats_;
    std::array<int32_t, SBG_SCORES> scores_;
    int32_t level_ = 1, xp_ = 0;
    int32_t talent_points_, skill_points_, feat_points_, score_points_ = 27;
    int32_t ledger_ = 0;
    std::vector<Undo> undos_;

    // What the view points to.
    sbg_character_view view_{};
    std::vector<sbg_named_count> rank_rows_, skill_rows_;
    std::vector<const char*> class_rows_, feat_rows_, feat_names_;
};

}  // namespace stonebreak::character
