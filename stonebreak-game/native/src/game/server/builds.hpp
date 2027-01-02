// What a player may say of his own character. Level, experience and the points that are left are the server's; the player says what he spent them on, and
// that is held to what he has. What he spent may shrink only to what was last committed.
//
// WITHOUT RULES (stonebreak/rules.h, `builds`) nobody here knows a class or what a rank costs: a saved build stays as it is, a report that changes any of it
// is refused, and a new character has no class and no background.
#pragma once

#include "game/character/character.hpp"
#include "game/saves/records.hpp"
#include "game/vec.hpp"
#include "stonebreak/rules.h"

#include <array>
#include <cstdint>
#include <map>
#include <memory>
#include <optional>
#include <set>
#include <string>
#include <string_view>
#include <vector>

namespace stonebreak::server {

// The tables the rules came with, as the server uses them.
class Builds {
public:
    explicit Builds(const sbg_rules_host& host);

    bool known() const { return known_; }
    const std::shared_ptr<const character::Rules>& rules() const { return rules_; }  // never null; without tables it has nothing in it
    const sbg_background* background(std::optional<std::string_view> id) const;     // null: none
    bool has_class(const std::optional<std::string>& id) const { return !id || rules_->find_class(*id) != nullptr; }

private:
    std::shared_ptr<const character::Rules> rules_;
    std::map<std::string, const sbg_background*, std::less<>> backgrounds_;
    bool known_;
};

// Puts a record into a character. By the rules, which mend old builds on the way; without them it stays as it is written.
void take_record(character::Character& into, const Builds& builds, const saves::PlayerRecord& record);

// What was spent for good: a report may not go below it.
struct SpendFloor {
    saves::Counts<int32_t> ability_cp;
    saves::Counts<int32_t> skills;
    saves::Names feats;
    std::optional<std::array<int32_t, 6>> scores;

    static SpendFloor of(const saves::PlayerRecord& accepted);
    bool admits(const saves::PlayerRecord& candidate) const;
};

namespace builds {

constexpr int32_t MAX_SCORE_BUDGET = 90;      // scores and what is left for them, at most: the 87 of a new character and what a background adds
constexpr int32_t CREATION_BUDGET = 87;       // 6 x 10 and 27 points
constexpr int32_t MAX_ABILITY_SCORE = MAX_SCORE_BUDGET - 5;
constexpr int32_t MAX_LEDGER_ENTRIES = 64;
constexpr int32_t MAX_COSMETIC_ENTRIES = 128;
constexpr int32_t MAX_VARIANTS_PER_TYPE = 64;
constexpr int32_t MAX_KEY_LENGTH = 64;        // UTF-16 units
constexpr int32_t MAX_ACCEPTED_BYTES = 32 * 1024;

// The report with everything that is the server's put in; nothing when it is refused. Both records were read by PlayerRecord::read, which makes runes what
// they can be.
std::optional<saves::PlayerRecord> normalize(const Builds& builds, const character::Character& stats, const saves::PlayerRecord& baseline, const SpendFloor& floor,
                                             const saves::PlayerRecord& candidate);

// The same for a new character, which is of level 1: nothing when it spent more than it has.
std::optional<saves::PlayerRecord> normalize_creation(const Builds& builds, const saves::PlayerRecord& candidate);

// What somebody new begins with, from a normalized creation or without one: the background's gifts, no slots, the place players begin at. Nothing when its
// scores cost more than there is.
std::optional<saves::PlayerRecord> fresh_character(const Builds& builds, const saves::PlayerRecord* creation, const std::optional<std::string>& background,
                                                   const std::optional<std::string>& world, const Vec3d& spawn);

}  // namespace builds

}  // namespace stonebreak::server
