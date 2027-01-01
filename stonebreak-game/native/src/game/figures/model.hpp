// What a figure is made of: models and clips as the engine holds them. They never change, so any thread may read them, and they live as long as
// somebody has one: a body holds what it is posed by.
#pragma once

#include "game/engine.hpp"

#include <cstdint>
#include <functional>
#include <memory>
#include <string>
#include <string_view>

namespace stonebreak {

template <class T, void (*Destroy)(T*)>
struct Destroys {
    void operator()(T* p) const { Destroy(p); }
};
template <class T, void (*Destroy)(T*)>
using Owned = std::unique_ptr<T, Destroys<T, Destroy>>;

// Reads an .omo; whoever holds the last of it lets it go. Throws Error when it is none, has no mesh or a picture nobody can read.
using ModelReader = std::function<std::shared_ptr<const mml_model>(const uint8_t* omo, int64_t size, const std::string& called)>;
std::shared_ptr<const mml_model> read_model(const uint8_t* omo, int64_t size, const std::string& called);

class Model {
public:
    Model(std::shared_ptr<const mml_model> model, const std::string& called);

    const mml_model* native() const { return model_.get(); }
    const mml_mesh& mesh() const { return mesh_; }
    const cr_rig* rig() const { return mml_rig(model_.get()); }
    int32_t joints() const { return mesh_.joint_count; }

private:
    std::shared_ptr<const mml_model> model_;
    mml_mesh mesh_{};
};

// A clip as a graph takes it (its events, curves and tracks), and as a rig plays it.
class Clip {
public:
    static std::shared_ptr<const Clip> read(const uint8_t* omanim, int64_t size, const std::string& called);

    const cm_clip* document() const { return document_.get(); }
    const cr_clip* rig_clip() const { return rig_clip_.get(); }
    // The ids of the tracks no joint takes, "" for none.
    std::string unbound(const cr_rig* rig) const;
    float seconds() const { return header_.duration; }
    bool loops() const { return header_.loop != 0; }

private:
    Owned<cm_clip, cm_clip_destroy> document_;
    Owned<cr_clip, cr_clip_destroy> rig_clip_;
    cm_header header_{};
};

}  // namespace stonebreak
