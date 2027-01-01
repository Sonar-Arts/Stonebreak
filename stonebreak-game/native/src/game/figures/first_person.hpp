// A player's own body seen through its eyes: the view layer of its graph, whose arms were made around the character's eyes at rest, looking down -Z.
#pragma once

#include "game/figures/player_body.hpp"
#include "game/mat4.hpp"

#include <memory>
#include <vector>

namespace stonebreak {

class FirstPerson {
public:
    explicit FirstPerson(std::shared_ptr<const PlayerGraph> kind);

    // Where a camera sits, of a body posed into `skin` and `world` with `base`. What walking shakes is taken out.
    Vec3f camera(const float* skin, const float* world, const Mat4& base, float seconds);

    // The body as its owner sees it, drawn with `projection`: pulled toward the eye, where it clips into no wall, and only the arms of it.
    void compose(const GraphBody& body, const Mat4& base, const float* view, const float* world_projection, float* skin, float* world);

    struct Palette {
        float* skin;
        float* world;
    };
    // The same for a camera, with the eyes of the body where the camera is. `truth` is where the arms really are, which is where things leave from.
    void update(const GraphBody& body, const Mat4& view, const float* world_projection, Palette truth, Palette drawn);

    const Mat4& projection() const { return projection_; }
    const Mat4& pull() const { return pull_; }
    const Vec3f& eyes() const { return eyes_; }  // at rest
    // What puts a point near the true hands where the drawn ones are.
    Mat4 true_to_drawn(const Mat4& view) const;
    std::vector<float> shown() const;  // 1 for each joint that is drawn

private:
    Vec3f eyes_of(const float* skin, const float* world) const;

    std::shared_ptr<const PlayerGraph> kind_;
    Owned<cr_mask, cr_mask_destroy> arms_;
    Owned<cr_stabilizer, cr_stabilizer_destroy> still_;
    Vec3f eyes_;
    Mat4 projection_, pull_;
};

}  // namespace stonebreak
