// An .sbo: a block or an item as Open Mason saved it. The engine reads the container; what the game takes out of it is here.
#pragma once

#include "game/gameplay.hpp"
#include "stonebreak/content.h"

#include "mason/container.h"

#include <memory>
#include <mutex>
#include <string>
#include <string_view>
#include <vector>

namespace stonebreak {

// The plain struct of the header, with what is behind it. Never changes.
class Sbo : public sbg_sbo, public std::enable_shared_from_this<Sbo> {
public:
    // Throws Error with what is wrong with it. A wrong checksum is only logged.
    static std::shared_ptr<const Sbo> read(std::string_view bytes, const std::string& called);

    ~Sbo();
    Sbo(const Sbo&) = delete;
    Sbo& operator=(const Sbo&) = delete;

    const mct_file* mct() const { return handle_; }
    const mct_info& info() const { return info_; }
    const std::vector<mct_state>& states() const { return states_; }
    const mct_state* state(std::string_view which) const;  // null: there is none of that name
    const char* default_state() const;                  // null: it has no states

    // For holders on the other side of the C API.
    void keep() const;
    void drop() const;

private:
    Sbo() = default;

    mct_file* handle_ = nullptr;
    mct_info info_{};
    std::vector<mct_state> states_;
    std::unique_ptr<Gameplay> data_;

    mutable std::mutex mutex_;  // for the two below
    mutable int kept_ = 0;
    mutable std::shared_ptr<const Sbo> self_;
};

// OPAQUE | CUTOUT | TRANSLUCENT as SBG_LAYER_*; anything else is opaque.
int32_t parse_render_layer(std::string_view name);

struct Rendering {
    int32_t layer = SBG_LAYER_OPAQUE;
    bool transparent = false;  // it hides no neighbour's face
};
// What comes of what the file says and the most see-through of its materials: these can only raise the layer, one that is not opaque hides
// nothing, and neither does an animated block, which is not in the land's mesh.
Rendering drawn_as(const Rendering& said, int32_t materials, bool animated);

}  // namespace stonebreak
