// What the game keeps of a loaded cube beside its blocks: states that are more than a look, and the sections others save with it.
//
// In the voxel world it is one blob: u32 'SBC1' | u16 n | n x (u16 length, name | u32 length, bytes), everything big-endian. The section "states" is
// u32 n | n x (u16 cell | u32 length, text). The others belong to whoever wrote them.
#pragma once

#include "game/world/positions.hpp"

#include <cstdint>
#include <map>
#include <shared_mutex>
#include <string>
#include <string_view>
#include <vector>

namespace stonebreak {

class Cube {
public:
    explicit Cube(const CubePos& at) : pos(at) {}

    const CubePos pos;

    bool text(uint16_t cell, std::string& out) const;  // the whole raw state, where the cell has one here
    bool has_text(uint16_t cell) const;
    void set_text(uint16_t cell, const std::string* raw);
    std::map<uint16_t, std::string> texts() const;

    bool section(std::string_view name, std::string& out) const;
    void set_section(std::string_view name, const std::string_view* bytes);  // NULL takes it away

    // All of it. With `room` for that, it counts as written down.
    std::string bytes(size_t room);
    void read(std::string_view bytes);  // bytes that are none leave nothing

    bool dirty() const;
    void touch();
    // Its bytes, if they changed since they were last taken.
    bool take(std::string& out);

private:
    std::string bytes_locked() const;

    mutable std::shared_mutex mutex_;
    std::map<uint16_t, std::string> texts_;
    std::map<std::string, std::string, std::less<>> sections_;
    bool dirty_ = false;
};

}  // namespace stonebreak
