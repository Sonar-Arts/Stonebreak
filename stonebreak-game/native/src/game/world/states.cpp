#include "game/world/states.hpp"

#include "game/block_state.hpp"
#include "game/error.hpp"
#include "game/java.hpp"
#include "game/saves/files.hpp"

#include <algorithm>

namespace stonebreak {

StateNames::StateNames(sbg_state_named_fn named, void* user) : named_(nullptr), user_(user), by_number_{nullptr} {
    for (const std::string& s : fixed()) number(s);
    named_ = named;
}

std::vector<std::string> StateNames::fixed() {
    std::vector<std::string> out;
    for (int32_t size = 1; size <= 3; size++) {
        for (const bool hanging : {false, true}) {
            for (int32_t facing = 0; facing < 4; facing++) out.push_back(stalagmite::to_state(stalagmite::make(size, hanging, facing)));
        }
    }
    out.emplace_back("StalagmiteUpper");
    out.emplace_back("StalagmiteLower");
    return out;
}

int32_t StateNames::find(std::string_view name) const {
    const std::shared_lock lock(mutex_);
    const auto it = numbers_.find(name);
    return it == numbers_.end() ? 0 : it->second;
}

int32_t StateNames::number(std::optional<std::string_view> name) {
    if (!name || java::blank(*name)) return 0;
    if (const int32_t known = find(*name); known != 0) return known;
    int32_t number = 0;
    const char* text = nullptr;
    {
        const std::unique_lock lock(mutex_);
        if (const auto it = numbers_.find(*name); it != numbers_.end()) return it->second;
        number = static_cast<int32_t>(by_number_.size());
        if (number > kMost) throw Error("block state table full (" + std::to_string(kMost) + " names)");
        const std::string& kept = texts_.emplace_back(*name);
        by_number_.push_back(&kept);
        numbers_.emplace(kept, number);
        text = kept.c_str();
    }
    if (named_ != nullptr) named_(user_, number, text);
    return number;
}

const char* StateNames::name(int32_t number) const {
    const std::shared_lock lock(mutex_);
    return number > 0 && static_cast<size_t>(number) < by_number_.size() ? by_number_[static_cast<size_t>(number)]->c_str() : nullptr;
}

int32_t StateNames::count() const {
    const std::shared_lock lock(mutex_);
    return static_cast<int32_t>(by_number_.size()) - 1;
}

void StateNames::replace(const std::vector<std::string_view>& names) {
    const std::vector<std::string> first = fixed();
    bool same = names.size() >= first.size();
    for (size_t i = 0; same && i < first.size(); i++) same = names[i] == first[i];
    if (!same) throw Error("block state table does not start with the fixed stalagmite states");
    std::vector<const char*> told;
    {
        const std::unique_lock lock(mutex_);
        numbers_.clear();
        by_number_.assign(1, nullptr);
        for (const std::string_view n : names) {
            const std::string& kept = texts_.emplace_back(n);
            numbers_.insert_or_assign(std::string_view(kept), static_cast<int32_t>(by_number_.size()));
            by_number_.push_back(&kept);
            told.push_back(kept.c_str());
        }
    }
    if (named_ == nullptr) return;
    for (size_t i = 0; i < told.size(); i++) named_(user_, static_cast<int32_t>(i) + 1, told[i]);
}

bool StateNames::load(const std::filesystem::path& file) {
    if (!std::filesystem::exists(file)) return false;
    const std::string all = saves::read_file(file);
    // As Java reads lines: they end with \n, \r or both, and the last one needs no end.
    std::vector<std::string_view> names;
    for (size_t at = 0; at < all.size();) {
        const size_t end = std::min(all.find_first_of("\r\n", at), all.size());
        names.push_back(std::string_view(all).substr(at, end - at));
        at = end + 1;
        if (end + 1 < all.size() && all[end] == '\r' && all[end + 1] == '\n') at++;
    }
    replace(names);
    return true;
}

void StateNames::save(const std::filesystem::path& file) {
    const std::lock_guard one(save_mutex_);
    std::string lines;
    int32_t n = 0;
    {
        const std::shared_lock lock(mutex_);
        n = static_cast<int32_t>(by_number_.size()) - 1;
        if (n == saved_) return;
        for (size_t i = 1; i < by_number_.size(); i++) (lines += *by_number_[i]) += '\n';
    }
    saves::replace_file(file, lines, true);
    saved_ = n;
}

}  // namespace stonebreak
