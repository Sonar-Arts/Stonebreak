// The names of the block states of a world, and the numbers its cells have for them. What is named is how a block looks (state::mesh_key): what
// changes all the time, as a furnace's contents do, would grow the table for ever.
#pragma once

#include "stonebreak/world.h"

#include <deque>
#include <filesystem>
#include <mutex>
#include <optional>
#include <shared_mutex>
#include <string>
#include <string_view>
#include <unordered_map>
#include <vector>

namespace stonebreak {

// A state that is all content and has no look: the cell still has a number, so that walks over states find it.
inline constexpr std::string_view kStateTextOnly = "#payload";

class StateNames {
public:
    StateNames(sbg_state_named_fn named, void* user);

    int32_t number(std::optional<std::string_view> name);
    int32_t find(std::string_view name) const;
    const char* name(int32_t number) const;
    int32_t count() const;
    void replace(const std::vector<std::string_view>& names);
    bool load(const std::filesystem::path& file);
    void save(const std::filesystem::path& file);

    static std::vector<std::string> fixed();

private:
    static constexpr int32_t kMost = 0xFFFF;

    sbg_state_named_fn named_;
    void* user_;
    mutable std::shared_mutex mutex_;
    std::deque<std::string> texts_;      // every one there ever was: others may hold on to them
    std::vector<const std::string*> by_number_;  // [0] is nothing
    std::unordered_map<std::string_view, int32_t> numbers_;
    std::mutex save_mutex_;
    int32_t saved_ = -1;  // how many there were the last time
};

}  // namespace stonebreak

struct sbg_states : stonebreak::StateNames {
    using StateNames::StateNames;
};
