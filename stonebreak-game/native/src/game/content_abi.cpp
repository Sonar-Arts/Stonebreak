// stonebreak/content.h
#include "game/abi.hpp"
#include "game/handle.hpp"

#include <optional>
#include <string>
#include <vector>

using namespace stonebreak;

sbg_content::sbg_content(mas_registry* registry, const sbg_host& h)
    : host(h),
      assets(registry, source(), {[this](const mas_job& job) { host.run(host.user, &job); }, {}, {}}, [](const std::string& text) { log::error(text); }),
      content(assets),
      figures(assets, content),
      shapes(content) {}

mason::host::AssetSource sbg_content::source() {
    const auto ask = [](int32_t answer, sbg_bytes& got, const std::string& path) -> std::optional<std::string> {
        if (answer < 0) throw mason::host::Error(path + ": " + (got.bytes.empty() ? "cannot be read" : got.bytes));
        return answer == 0 ? std::nullopt : std::optional(std::move(got.bytes));
    };
    return {[this, ask](const std::string& path) {
                sbg_bytes got;
                return ask(host.read(host.user, path.c_str(), &got), got, path);
            },
            [this, ask](const std::string& folder, const std::string& suffix) {
                sbg_bytes got;
                const std::string all = ask(host.list(host.user, folder.c_str(), suffix.c_str(), &got), got, folder).value_or("");
                std::vector<std::string> paths;
                for (size_t at = 0; at < all.size(); at += paths.back().size() + 1) paths.emplace_back(all.c_str() + at);
                return paths;
            }};
}

namespace {

template <class T>
int32_t rows(const std::vector<T>& from, const T** out) {
    if (out != nullptr) *out = from.data();
    return static_cast<int32_t>(from.size());
}

const Sbo& of(const sbg_sbo* s) { return static_cast<const Sbo&>(abi::need(s, "file")); }

const sbg_sbo* kept(const std::shared_ptr<const Sbo>& s) {
    if (!s) return nullptr;
    s->keep();
    return s.get();
}

}  // namespace

const sbg_gameplay* sbg_gameplay_read(const char* json) {
    return abi::guard(nullptr, [&]() -> const sbg_gameplay* { return gameplay::read(Json::parse(abi::view(json))).release(); });
}
void sbg_gameplay_drop(const sbg_gameplay* gameplay) { delete static_cast<const Gameplay*>(gameplay); }

int32_t sbg_tier_parse(const char* text) { return text == nullptr ? -1 : gameplay::parse_tier(text); }
int32_t sbg_tier_name(int32_t tier, char* out, int32_t cap) {
    return abi::guard(SBG_ERROR, [&] { return abi::give(std::string_view(gameplay::tier_name(tier)), out, cap); });
}
int32_t sbg_dictionary_name(const char* id, char* out, int32_t cap) {
    return abi::guard(SBG_ERROR, [&] { return abi::give(std::string_view(gameplay::dictionary_name(abi::view(id))), out, cap); });
}

void sbg_sbo_keep(const sbg_sbo* sbo) {
    if (sbo != nullptr) of(sbo).keep();
}
void sbg_sbo_drop(const sbg_sbo* sbo) {
    if (sbo != nullptr) of(sbo).drop();
}
const sbg_sbo* sbg_sbo_read(const void* bytes, int64_t size, const char* name) {
    return abi::guard(nullptr, [&] {
        if (!engine::bound()) throw Error("sbg_engine first: the engine reads the files");
        if (bytes == nullptr || size < 0) throw Error("no bytes");
        return kept(Sbo::read({static_cast<const char*>(bytes), static_cast<size_t>(size)}, std::string(abi::view(name))));
    });
}

sbg_content* sbg_content_create(void* registry, const sbg_host* host) {
    return abi::guard(nullptr, [&] {
        const sbg_host& h = abi::need(host, "host");
        if (registry == nullptr || h.read == nullptr || h.list == nullptr || h.run == nullptr) throw Error("a registry and its host's functions are needed");
        if (!engine::bound()) throw Error("sbg_engine comes first");
        return new sbg_content(static_cast<mas_registry*>(registry), h);
    });
}
void sbg_content_destroy(sbg_content* content) { delete content; }

int32_t sbg_content_run(sbg_content* content, const void* job) {
    return abi::guard(SBG_ERROR, [&] { return abi::need(content, "content").assets.run(*static_cast<const mas_job*>(job)) ? 1 : 0; });
}
int32_t sbg_content_handle(sbg_content* content, const void* event) {
    return abi::guard(SBG_ERROR, [&] { return abi::need(content, "content").assets.handle(*static_cast<const mas_event*>(event)) ? 1 : 0; });
}

int32_t sbg_content_sbo_type(const sbg_content* content) {
    return abi::guard(SBG_ERROR, [&] { return abi::need(content, "content").content.sbo_type().number(); });
}
const sbg_sbo* sbg_content_sbo(sbg_content* content, int64_t asset, int32_t staged) {
    return abi::guard(nullptr, [&]() -> const sbg_sbo* {
        sbg_content& c = abi::need(content, "content");
        const auto value = staged != 0 ? c.assets.value(c.content.sbo_type(), mason::host::Required{asset, true}) : c.assets.value(c.content.sbo_type(), asset);
        return value ? kept(*value) : nullptr;
    });
}

int32_t sbg_content_start(sbg_content* content) {
    return abi::guard(SBG_ERROR, [&] {
        abi::need(content, "content").content.start();
        return SBG_OK;
    });
}
int32_t sbg_content_load(sbg_content* content) {
    return abi::guard(SBG_ERROR, [&] {
        abi::need(content, "content").content.load();
        return SBG_OK;
    });
}
int32_t sbg_content_changed(const sbg_content* content) { return content != nullptr && content->content.changed() ? 1 : 0; }
int32_t sbg_content_take(sbg_content* content) {
    return abi::guard(SBG_ERROR, [&] {
        abi::need(content, "content").content.take();
        return SBG_OK;
    });
}

int32_t sbg_content_files(sbg_content* content, int32_t kind, const sbg_sbo* const** out) {
    return abi::guard(SBG_ERROR, [&] { return rows(abi::need(content, "content").content.files(kind).plain, out); });
}
const sbg_sbo* sbg_content_file(sbg_content* content, int32_t kind, const char* id) {
    return abi::guard(nullptr, [&]() -> const sbg_sbo* { return abi::need(content, "content").content.files(kind).find(abi::view(id)); });
}
const sbg_sbo* sbg_content_file_numbered(sbg_content* content, int32_t kind, int32_t number) {
    return abi::guard(nullptr, [&]() -> const sbg_sbo* { return abi::need(content, "content").content.files(kind).find(number); });
}
int32_t sbg_content_blocks(sbg_content* content, const sbg_block** out) {
    return abi::guard(SBG_ERROR, [&] { return rows(abi::need(content, "content").content.block_table().rows, out); });
}
int32_t sbg_content_items(sbg_content* content, const sbg_item** out) {
    return abi::guard(SBG_ERROR, [&] { return rows(abi::need(content, "content").content.item_table().rows, out); });
}
const char* sbg_content_default_state(sbg_content* content, int32_t item) {
    return abi::guard(nullptr, [&] { return abi::need(content, "content").content.default_state(item); });
}
