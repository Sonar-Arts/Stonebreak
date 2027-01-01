#include "game/figures/model.hpp"

#include "game/error.hpp"

#include <algorithm>
#include <vector>

namespace stonebreak {

std::shared_ptr<const mml_model> read_model(const uint8_t* omo, int64_t size, const std::string& called) {
    mml_model* const made = mml_read(omo, size, 0);
    if (made == nullptr) throw Error(called + ": " + mml_last_error());
    return {made, [](const mml_model* m) { mml_destroy(const_cast<mml_model*>(m)); }};
}

Model::Model(std::shared_ptr<const mml_model> model, const std::string& called) : model_(std::move(model)) {
    if (mml_mesh_get(native(), &mesh_) < 0) throw Error(called + ": " + mml_last_error());
}

std::shared_ptr<const Clip> Clip::read(const uint8_t* omanim, int64_t size, const std::string& called) {
    const auto out = std::make_shared<Clip>();
    int32_t result = CM_OK;
    out->document_.reset(cm_clip_read(omanim, size, &result));
    if (!out->document_ || cm_clip_header_get(out->document(), &out->header_) < 0) throw Error(called + ": " + cm_last_error());
    out->rig_clip_.reset(cm_clip_to_rig(out->document(), out->header_.loop));
    if (!out->rig_clip_) throw Error(called + ": " + cm_last_error());
    return out;
}

std::string Clip::unbound(const cr_rig* rig) const {
    std::vector<const char*> ids(static_cast<size_t>(std::max(0, cm_clip_unbound(document(), rig, nullptr, 0))));
    if (!ids.empty()) cm_clip_unbound(document(), rig, ids.data(), static_cast<int32_t>(ids.size()));
    std::string out;
    for (const char* id : ids) out += (out.empty() ? "" : ", ") + std::string(id);
    return out;
}

}  // namespace stonebreak
