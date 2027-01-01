// stonebreak/figures.h: what a body wears
#include "game/figures/handles.hpp"

#include <algorithm>

using namespace stonebreak;

namespace {

Worn& worn_of(const sbg_worn* w) { return const_cast<sbg_worn&>(abi::need(w, "body to dress")).worn; }

std::string needed(const char* text, const char* what) { return std::string(abi::view(&abi::need(text, what))); }

std::optional<Numbers16> numbers(const float* m) {
    if (m == nullptr) return std::nullopt;
    Numbers16 out;
    std::copy_n(m, 16, out.begin());
    return out;
}

std::vector<std::string> texts(const char* const* all, int32_t count) {
    std::vector<std::string> out;
    for (int32_t i = 0; i < count; i++) out.emplace_back(all[i]);
    return out;
}

}  // namespace

sbg_worn* sbg_worn_create(void) {
    return abi::guard(nullptr, [&] { return new sbg_worn; });
}
void sbg_worn_destroy(sbg_worn* worn) { delete worn; }
int32_t sbg_worn_version(const sbg_worn* worn) { return worn == nullptr ? 0 : worn->worn.version(); }
const sbg_outfit* sbg_worn_now(const sbg_worn* worn) {
    return abi::guard(nullptr, [&]() -> const sbg_outfit* { return abi::kept(worn_of(worn).now()); });
}
void sbg_outfit_drop(const sbg_outfit* outfit) {
    if (outfit != nullptr) static_cast<const Outfit*>(outfit)->drop();
}

int64_t sbg_worn_hang(sbg_worn* worn, const sbg_mount* mount) {
    return abi::guard(static_cast<int64_t>(SBG_ERROR), [&] {
        const sbg_mount& given = abi::need(mount, "mount");
        Mount m;
        m.name = needed(given.name, "name");
        m.socket = abi::view(given.socket);
        m.shows = given.shows;
        if (given.shows == SBG_SHOWS_FIGURE) m.figure = abi::shared(given.figure);
        m.item = given.item;
        if (given.look != nullptr) m.look = given.look;
        m.offset = numbers(given.offset);
        m.attach = numbers(given.attach);
        for (int32_t i = 0; i < given.point_count; i++) m.points.emplace_back(given.points[i].name, *numbers(given.points[i].at));
        return worn_of(worn).hang(std::move(m));
    });
}
int64_t sbg_worn_put_on(sbg_worn* worn, const sbg_garment* garment) {
    return abi::guard(static_cast<int64_t>(SBG_ERROR), [&] {
        const sbg_garment& given = abi::need(garment, "garment");
        return worn_of(worn).put_on({needed(given.name, "name"), abi::shared(given.figure), given.look == nullptr ? std::string(kDefaultLook) : given.look,
                                     texts(given.hides, given.hide_count), 0});
    });
}
int32_t sbg_worn_unhang(sbg_worn* worn, const char* name) {
    return abi::guard(SBG_ERROR, [&] { return worn_of(worn).unhang(abi::view(name)) ? 1 : 0; });
}
int32_t sbg_worn_take_off(sbg_worn* worn, const char* name) {
    return abi::guard(SBG_ERROR, [&] { return worn_of(worn).take_off(abi::view(name)) ? 1 : 0; });
}
int32_t sbg_worn_clear(sbg_worn* worn) {
    return abi::guard(SBG_ERROR, [&] { return worn_of(worn).clear() ? 1 : 0; });
}

int32_t sbg_worn_wear(sbg_worn* worn, sbg_content* content, const char* name, const char* socket, const char* path, const char* look) {
    return abi::done([&] { worn_of(worn).wear(abi::figures_of(content), needed(name, "name"), socket, path, look); });
}
int32_t sbg_worn_dress(sbg_worn* worn, sbg_content* content, const char* name, const char* path, const char* look, const char* const* hides,
                       int32_t hide_count) {
    return abi::done([&] { worn_of(worn).dress(abi::figures_of(content), needed(name, "name"), path, look, texts(hides, hide_count)); });
}
int32_t sbg_worn_look(sbg_worn* worn, sbg_content* content, const sbg_cosmetics* cosmetics, const sbg_look_row* rows, int32_t count) {
    return abi::done([&] { worn_of(worn).dress(abi::figures_of(content), abi::need(sbg_cosmetics_get(cosmetics), "catalogue"), rows, count); });
}
int32_t sbg_worn_renew(sbg_worn* worn, sbg_content* content) {
    return abi::done([&] { worn_of(worn).renew(abi::figures_of(content)); });
}
int32_t sbg_covered_group(const char* garment, char* out, int32_t cap) {
    return abi::guard(SBG_ERROR, [&] { return abi::give(covered_group(abi::view(garment)), out, cap); });
}
int32_t sbg_figure_mount_point(const sbg_figure* figure, const char* look, float out[16]) {
    return abi::guard(SBG_ERROR, [&] {
        const auto at = mount_point(*abi::figure_of(figure).look(abi::view(look)));
        if (at) std::copy_n(at->m, 16, &abi::need(out, "room"));
        return at ? 1 : 0;
    });
}

int32_t sbg_worn_resolve(sbg_worn* worn, const sbg_outfit* outfit, const void* sockets, const float* skin, int32_t joints, const float* pre,
                         const float* root, sbg_hung* out) {
    return abi::done([&] {
        const auto all = static_cast<const Outfit&>(abi::need(outfit, "outfit")).shared_from_this();
        if (sockets == nullptr) throw Error("no sockets");
        abi::need(out, "room") = worn_of(worn).resolve(all, static_cast<const cr_sockets*>(sockets), skin, joints, pre, root);
    });
}
