#include "game/sbo.hpp"

#include "game/engine.hpp"
#include "game/error.hpp"
#include "game/java.hpp"

#include <algorithm>

namespace stonebreak {

namespace {

// The same description Open Mason's plugin and Java's formats module have (stonebreak-formats, sbo.json).
constexpr char kDescription[] =
#include "sbo_format.inc"
    ;
constexpr char kGameData[] = "/extensions/stonebreak:gameplay";

const mct_format* format() {
    static const mct_format* const read = mct_format_read(kDescription);  // for good
    if (read == nullptr) throw Error(std::string("the description of .sbo files: ") + mct_last_error());
    return read;
}

// Files before 1.11 have it among the game's properties.
Rendering rendering(const mct_file* file) {
    const char* said = mct_json(file, "/rendering");
    if (said == nullptr) said = mct_json(file, "/extensions/stonebreak:gameplay/gameProperties");
    if (said == nullptr) return {};
    const Json r = Json::parse(said);
    return {parse_render_layer(r.has_value("renderLayer") ? r["renderLayer"].as_text() : ""), r["transparent"].as_bool()};
}

using Model = std::unique_ptr<co_doc, void (*)(co_doc*)>;

Model model_of(const uint8_t* omo, int64_t size, const std::string& name) {
    int32_t result = CO_OK;
    Model model(omo == nullptr ? nullptr : co_doc_read(omo, size, &result), co_doc_destroy);
    if (!model) throw Error(name + ": invalid .omo: " + (omo == nullptr ? "there is none" : co_last_error()));
    return model;
}

// The most see-through of the model's materials.
int32_t material_layer(const mct_info& info, const std::string& name) {
    const Model model = model_of(info.content, info.content_size, name);
    std::vector<co_material> materials(static_cast<size_t>(std::max(0, co_doc_materials_get(model.get(), nullptr, 0))));
    co_doc_materials_get(model.get(), materials.data(), static_cast<int32_t>(materials.size()));
    int32_t layer = SBG_LAYER_OPAQUE;
    for (const co_material& m : materials) layer = std::max(layer, parse_render_layer(m.render_layer == nullptr ? "" : m.render_layer));
    return layer;
}

}  // namespace

int32_t parse_render_layer(std::string_view name) {
    const std::string n = java::upper(java::trim(name));
    return n == "TRANSLUCENT" ? SBG_LAYER_TRANSLUCENT : n == "CUTOUT" ? SBG_LAYER_CUTOUT : SBG_LAYER_OPAQUE;
}

Rendering drawn_as(const Rendering& said, int32_t materials, bool animated) {
    const int32_t layer = std::max(said.layer, materials);
    return {layer, said.transparent || layer != SBG_LAYER_OPAQUE || animated};
}

std::shared_ptr<const Sbo> Sbo::read(std::string_view bytes, const std::string& called) {
    const std::shared_ptr<Sbo> out(new Sbo());
    if (bytes.empty()) throw Error(called + ": the file is empty");
    out->handle_ = mct_open(format(), reinterpret_cast<const uint8_t*>(bytes.data()), static_cast<int64_t>(bytes.size()), called.c_str(), 0);
    if (out->handle_ == nullptr) throw Error(called + ": " + mct_last_error());
    mct_info& info = out->info_;
    if (mct_get(out->handle_, &info) < 0) throw Error(called + ": " + mct_last_error());
    if (info.notes != nullptr) log::warn(called + ": " + info.notes);
    for (int32_t i = 0; i < info.states; i++) {
        mct_state s{};
        if (mct_state_get(out->handle_, i, &s) < 0) throw Error(called + ": " + mct_last_error());
        out->states_.push_back(s);
        // A block without the model of one of its states is no block.
        if (info.is_model != 0 && i != info.default_state) model_of(s.content, s.content_size, called + ", state " + s.name);
    }

    out->id = info.id;
    out->name = info.name;
    out->type = info.type;
    out->file = out->handle_;
    out->is_model = info.is_model;
    out->animated = std::any_of(out->states_.begin(), out->states_.end(), [](const mct_state& s) { return s.clip != nullptr; }) ? 1 : 0;
    const Rendering said = rendering(out->handle_);
    const Rendering drawn = drawn_as(said, info.is_model != 0 ? material_layer(info, called) : SBG_LAYER_OPAQUE, out->animated != 0);
    out->render_layer = drawn.layer;
    out->transparent = drawn.transparent ? 1 : 0;

    if (const char* data = mct_json(out->handle_, kGameData)) {
        try {
            out->data_ = gameplay::read(Json::parse(data));
            out->gameplay = out->data_.get();
        } catch (const Error& e) {
            log::warn(std::string("Ignoring the unreadable game data of ") + (info.id == nullptr ? called : info.id) + ": " + e.what());
        }
    }
    return out;
}

Sbo::~Sbo() {
    if (handle_ != nullptr) mct_close(handle_);
}

const mct_state* Sbo::state(std::string_view which) const {
    const auto it = std::find_if(states_.begin(), states_.end(), [&](const mct_state& s) { return which == s.name; });
    return it == states_.end() ? nullptr : &*it;
}

const char* Sbo::default_state() const {
    return info_.default_state < 0 ? nullptr : states_[static_cast<size_t>(info_.default_state)].name;
}

void Sbo::keep() const {
    const std::lock_guard lock(mutex_);
    if (kept_++ == 0) self_ = shared_from_this();
}

void Sbo::drop() const {
    std::shared_ptr<const Sbo> last;  // goes after the lock
    const std::lock_guard lock(mutex_);
    if (kept_ > 0 && --kept_ == 0) last = std::move(self_);
}

}  // namespace stonebreak
