#include "game/figures/first_person.hpp"

#include "game/error.hpp"

namespace stonebreak {

namespace {

void check(int32_t result, const char* (*why)() = cr_last_error) {
    if (result < 0) throw Error(why());
}

}  // namespace

FirstPerson::FirstPerson(std::shared_ptr<const PlayerGraph> kind) : kind_(std::move(kind)) {
    const Model& model = *kind_->figure()->look();
    arms_.reset(cr_mask_create(model.rig(), 0.0f));
    still_.reset(cr_stabilizer_create(nullptr));
    if (!arms_ || !still_) throw Error(cr_last_error());
    int32_t missing = 0;
    check(cc_char_view_mask(kind_->figure()->character().native(), model.rig(), CC_VIEW_FIRST_PERSON, arms_.get(), &missing), cc_last_error);
    std::vector<float> skin(static_cast<size_t>(model.joints()) * 16), world(skin.size());
    check(cr_rig_pose_locals(model.rig(), nullptr, nullptr, 0, nullptr, skin.data(), world.data(), nullptr));
    eyes_ = eyes_of(skin.data(), world.data());
}

Vec3f FirstPerson::eyes_of(const float* skin, const float* world) const {
    float at[3] = {};
    check(cc_char_eyes_point(kind_->figure()->character().native(), kind_->figure()->look()->rig(), skin, world, at), cc_last_error);
    return {at[0], at[1], at[2]};
}

Vec3f FirstPerson::camera(const float* skin, const float* world, const Mat4& base, float seconds) {
    const Vec3f eye = base.moved(eyes_of(skin, world));
    const float raw[] = {eye.x, eye.y, eye.z};
    float out[3] = {};
    check(cr_stabilizer_update(still_.get(), raw, base.m, seconds, out));
    return {out[0], out[1], out[2]};
}

void FirstPerson::compose(const GraphBody& body, const Mat4& base, const float* view, const float* world_projection, float* skin, float* world) {
    cr_first_person_desc lens{};
    lens.fov_y_deg = SBG_FIRST_PERSON_LENS;
    float projection[16], pull[16];
    check(cr_first_person_projection(view, world_projection, &lens, projection, pull));
    projection_ = Mat4::of(projection);
    pull_ = Mat4::of(pull);
    const Mat4 placed = pull_ * base;
    body.view(CG_VIEW_FIRST_PERSON, placed.m, skin, world);
    check(cr_palette_hide(body.rig(), arms_.get(), world, skin));
}

void FirstPerson::update(const GraphBody& body, const Mat4& view, const float* world_projection, Palette truth, Palette drawn) {
    const Mat4 base = view.inverted().translated(-eyes_.x, -eyes_.y, -eyes_.z);
    body.view(CG_VIEW_FIRST_PERSON, base.m, truth.skin, truth.world);
    compose(body, base, view.m, world_projection, drawn.skin, drawn.world);
}

Mat4 FirstPerson::true_to_drawn(const Mat4& view) const { return projection_ * view * pull_ * view.inverted_affine(); }

std::vector<float> FirstPerson::shown() const {
    std::vector<float> out(static_cast<size_t>(kind_->figure()->look()->joints()));
    check(cr_mask_get(arms_.get(), out.data()));
    return out;
}

}  // namespace stonebreak
