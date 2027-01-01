#include "game/world/cube.hpp"

#include <mutex>
#include <optional>

namespace stonebreak {

namespace {

constexpr uint32_t kMagic = 0x53424331;  // "SBC1"
constexpr std::string_view kStates = "states";

void put(std::string& to, uint64_t v, int bytes) {
    for (int i = bytes - 1; i >= 0; i--) to += static_cast<char>(v >> (8 * i));
}

class Reader {
public:
    explicit Reader(std::string_view from) : left_(from) {}

    std::optional<uint32_t> number(size_t bytes) {
        if (left_.size() < bytes) return std::nullopt;
        uint32_t v = 0;
        for (size_t i = 0; i < bytes; i++) v = (v << 8) | static_cast<unsigned char>(left_[i]);
        left_.remove_prefix(bytes);
        return v;
    }
    std::optional<std::string_view> part(size_t length_bytes) {
        const auto n = number(length_bytes);
        if (!n || *n > left_.size()) return std::nullopt;
        const std::string_view out = left_.substr(0, *n);
        left_.remove_prefix(*n);
        return out;
    }

private:
    std::string_view left_;
};

bool read_states(std::string_view from, std::map<uint16_t, std::string>& to) {
    Reader in(from);
    const auto n = in.number(4);
    if (!n) return false;
    for (int32_t i = 0; i < static_cast<int32_t>(*n); i++) {
        const auto cell = in.number(2);
        const auto text = cell ? in.part(4) : std::nullopt;
        if (!text) return false;
        to.insert_or_assign(static_cast<uint16_t>(*cell), std::string(*text));
    }
    return true;
}

}  // namespace

bool Cube::text(uint16_t cell, std::string& out) const {
    const std::shared_lock lock(mutex_);
    const auto it = texts_.find(cell);
    if (it == texts_.end()) return false;
    out = it->second;
    return true;
}

bool Cube::has_text(uint16_t cell) const {
    const std::shared_lock lock(mutex_);
    return texts_.contains(cell);
}

void Cube::set_text(uint16_t cell, const std::string* raw) {
    const std::unique_lock lock(mutex_);
    const auto it = texts_.find(cell);
    if (raw == nullptr) {
        if (it == texts_.end()) return;
        texts_.erase(it);
    } else if (it == texts_.end()) {
        texts_.emplace(cell, *raw);
    } else if (it->second != *raw) {
        it->second = *raw;
    } else {
        return;
    }
    dirty_ = true;
}

std::map<uint16_t, std::string> Cube::texts() const {
    const std::shared_lock lock(mutex_);
    return texts_;
}

bool Cube::section(std::string_view name, std::string& out) const {
    const std::shared_lock lock(mutex_);
    const auto it = sections_.find(name);
    if (it == sections_.end()) return false;
    out = it->second;
    return true;
}

void Cube::set_section(std::string_view name, const std::string_view* bytes) {
    const std::unique_lock lock(mutex_);
    const auto it = sections_.find(name);
    if (bytes == nullptr) {
        if (it == sections_.end()) return;
        sections_.erase(it);
    } else if (it == sections_.end()) {
        sections_.emplace(name, *bytes);
    } else if (it->second != *bytes) {
        it->second = *bytes;
    } else {
        return;  // the same again does not make the cube be saved again
    }
    dirty_ = true;
}

std::string Cube::bytes_locked() const {
    std::string states;
    if (!texts_.empty()) {
        put(states, texts_.size(), 4);
        for (const auto& [cell, text] : texts_) {
            put(states, cell, 2);
            put(states, text.size(), 4);
            states += text;
        }
    }
    const size_t n = (states.empty() ? 0 : 1) + sections_.size() - (sections_.contains(kStates) ? 1 : 0);
    std::string out;
    if (n == 0) return out;
    const auto add = [&](std::string_view name, std::string_view bytes) {
        put(out, name.size(), 2);
        out += name;
        put(out, bytes.size(), 4);
        out += bytes;
    };
    put(out, kMagic, 4);
    put(out, n, 2);
    if (!states.empty()) add(kStates, states);
    for (const auto& [name, bytes] : sections_) {
        if (name != kStates) add(name, bytes);
    }
    return out;
}

std::string Cube::bytes(size_t room) {
    const std::unique_lock lock(mutex_);
    std::string out = bytes_locked();
    if (out.size() <= room) dirty_ = false;
    return out;
}

bool Cube::take(std::string& out) {
    const std::unique_lock lock(mutex_);
    if (!dirty_) return false;
    dirty_ = false;
    out = bytes_locked();
    return true;
}

void Cube::read(std::string_view bytes) {
    const std::unique_lock lock(mutex_);
    texts_.clear();
    sections_.clear();
    dirty_ = false;
    if (bytes.size() < 6) return;
    Reader in(bytes);
    if (in.number(4) != kMagic) return;
    const uint32_t n = *in.number(2);
    for (uint32_t i = 0; i < n; i++) {
        const auto name = in.part(2);
        const auto data = name ? in.part(4) : std::nullopt;
        if (!data || (*name == kStates && !read_states(*data, texts_))) {
            texts_.clear();
            sections_.clear();
            return;
        }
        if (*name != kStates) sections_.insert_or_assign(std::string(*name), std::string(*data));
    }
}

bool Cube::dirty() const {
    const std::shared_lock lock(mutex_);
    return dirty_;
}

void Cube::touch() {
    const std::unique_lock lock(mutex_);
    dirty_ = true;
}

}  // namespace stonebreak
