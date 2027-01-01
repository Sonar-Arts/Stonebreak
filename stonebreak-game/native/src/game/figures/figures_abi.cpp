// stonebreak/figures.h: files and measures
#include "game/figures/handles.hpp"

#include <algorithm>

using namespace stonebreak;

namespace {

using abi::kept;

const Figure& of(const sbg_figure* f) { return abi::figure_of(f); }
Figures& figures(sbg_content* c) { return abi::figures_of(c); }

template <class T>
std::shared_ptr<const T> value(sbg_content* c, const mason::host::AssetType<T>& type, int64_t asset, int32_t staged) {
    return staged != 0 ? c->assets.value(type, mason::host::Required{asset, true}) : c->assets.value(type, asset);
}

void box(const Figure& f, const char* look, float out[6]) {
    const mml_mesh& mesh = f.look(abi::view(look))->mesh();
    std::copy_n(mesh.low, 3, out);
    std::copy_n(mesh.high, 3, out + 3);
}

}  // namespace

void sbg_figure_keep(const sbg_figure* figure) {
    if (figure != nullptr) of(figure).keep();
}
void sbg_figure_drop(const sbg_figure* figure) {
    if (figure != nullptr) of(figure).drop();
}

const sbg_figure* sbg_figure_at(sbg_content* content, const char* path) {
    return abi::guard(nullptr, [&] { return kept(figures(content).at(std::string(abi::view(path)))); });
}
const sbg_figure* sbg_figure_read(sbg_content* content, const void* bytes, int64_t size, const char* name) {
    return abi::guard(nullptr, [&] {
        if (bytes == nullptr || size < 0) throw Error("no bytes");
        return kept(figures(content).read({static_cast<const char*>(bytes), static_cast<size_t>(size)}, std::string(abi::view(name))));
    });
}

const void* sbg_figure_model(const sbg_figure* figure, const char* look) {
    return abi::guard(nullptr, [&]() -> const void* { return of(figure).look(abi::view(look))->native(); });
}
void* sbg_figure_new_clip(const sbg_figure* figure, const char* state) {
    return abi::guard(nullptr, [&]() -> void* {
        const auto clip = of(figure).clip(abi::view(state));
        if (!clip) return nullptr;
        cm_clip* const copy = cm_clip_clone(clip->document());
        if (copy == nullptr) throw Error(cm_last_error());
        return copy;
    });
}
int32_t sbg_figure_models(sbg_content* content, sbg_model_read_fn read, sbg_model_release_fn release, void* user) {
    return abi::guard(SBG_ERROR, [&] {
        if (read == nullptr || release == nullptr) throw Error("both functions are needed");
        figures(content).read_models_by([=](const uint8_t* omo, int64_t size, const std::string& called) -> std::shared_ptr<const mml_model> {
            sbg_bytes wrong;
            const void* made = read(user, omo, size, called.c_str(), &wrong);
            if (made == nullptr) throw Error(called + ": " + wrong.bytes);
            return {static_cast<const mml_model*>(made), [=](const mml_model* m) { release(user, m); }};
        });
        return SBG_OK;
    });
}

int32_t sbg_figure_type(const sbg_content* content) {
    return abi::guard(SBG_ERROR, [&] { return abi::need(content, "content").figures.type().number(); });
}
const sbg_figure* sbg_figure_value(sbg_content* content, int64_t asset, int32_t staged) {
    return abi::guard(nullptr, [&]() -> const sbg_figure* {
        const auto v = value(content, figures(content).type(), asset, staged);
        return v ? kept(*v) : nullptr;
    });
}

int32_t sbg_figure_catalog_type(const sbg_content* content) {
    return abi::guard(SBG_ERROR, [&] { return abi::need(content, "content").figures.catalog_type().number(); });
}
int32_t sbg_figure_catalog_value(sbg_content* content, int64_t asset, int32_t staged, char* out, int32_t cap) {
    return abi::guard(SBG_ERROR, [&] {
        const auto all = value(content, figures(content).catalog_type(), asset, staged);
        if (!all) throw Error("the catalog of figures has no value");
        std::string paths;
        for (const auto& [path, figure] : *all) paths += (paths.empty() ? "" : "\n") + path;
        return abi::give(std::string_view(paths), out, cap);
    });
}
int32_t sbg_figures_take(sbg_content* content) {
    return abi::guard(SBG_ERROR, [&] { return figures(content).take(); });
}
const sbg_figure* sbg_figure_of(sbg_content* content, const char* id) {
    return abi::guard(nullptr, [&]() -> const sbg_figure* { return id == nullptr ? nullptr : kept(figures(content).of(id)); });
}
int32_t sbg_figures_forget(sbg_content* content) {
    return abi::guard(SBG_ERROR, [&] {
        figures(content).forget();
        return SBG_OK;
    });
}
int32_t sbg_figures_changed(const sbg_content* content) { return content != nullptr && content->figures.changed() ? 1 : 0; }
int32_t sbg_figures_version(const sbg_content* content) { return content == nullptr ? 0 : content->figures.version(); }

int32_t sbg_figure_measures(const sbg_figure* figure, sbg_measures* out) {
    return abi::guard(SBG_ERROR, [&] {
        abi::need(out, "room for the measures") = of(figure).fitting_character().measures();
        return SBG_OK;
    });
}
int32_t sbg_player_measures(sbg_content* content, sbg_measures* out) {
    return abi::guard(SBG_ERROR, [&] {
        abi::need(out, "room for the measures") = figures(content).player()->character().measures();
        return SBG_OK;
    });
}
int32_t sbg_figure_box(const sbg_figure* figure, const char* look, float out[6]) {
    return abi::guard(SBG_ERROR, [&] {
        box(of(figure), look, &abi::need(out, "room for the box"));
        return SBG_OK;
    });
}
int32_t sbg_figure_box_of(sbg_content* content, const char* id, const char* look, float out[6]) {
    return abi::guard(SBG_ERROR, [&] {
        const auto figure = id == nullptr ? nullptr : figures(content).of(id);
        if (!figure) return static_cast<int32_t>(SBG_NONE);
        box(*figure, look, &abi::need(out, "room for the box"));
        return static_cast<int32_t>(SBG_OK);
    });
}
void* sbg_figure_new_sockets(const sbg_figure* figure, const char* look) {
    return abi::guard(nullptr, [&]() -> void* { return of(figure).new_sockets(abi::view(look)); });
}
int32_t sbg_figure_joints(const sbg_figure* figure, const char* look) {
    return abi::guard(SBG_ERROR, [&] { return of(figure).look(abi::view(look))->joints(); });
}
