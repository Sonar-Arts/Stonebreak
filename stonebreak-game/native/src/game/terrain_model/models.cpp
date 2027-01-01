#include "game/terrain_model/models.hpp"

#include "game/generation/versions.hpp"
#include "game/java.hpp"
#include "game/json.hpp"
#include "game/terrain_model/tile.hpp"

#include <algorithm>
#include <fstream>

namespace stonebreak::terrain {

namespace {

// Real files made by the model's scripts/make_release.py. The game reads only native/ in it.
constexpr const char* kDefault = "checkpoints/exp2-r3";
constexpr const char* kExport = "native";

bool retired(std::string path) {
    std::replace(path.begin(), path.end(), '\\', '/');
    while (path.ends_with('/')) path.pop_back();
    return path == "checkpoints/v2" || path == "checkpoints/v3" || path == "checkpoints/v4";
}

bool is_model(const files::Path& folder) { return files::is_file(folder / kExport / "manifest.json"); }

bool is_pointer(const files::Path& p) {
    constexpr std::string_view begins = "version https://git-lfs.github.com/spec/";
    std::error_code e;
    if (!files::is_file(p) || std::filesystem::file_size(p, e) >= 1024 || e) return false;
    return files::read(p).value_or("").starts_with(begins);
}

}  // namespace

ModelRef::ModelRef(std::string_view p, std::string_view id) : path(generation::model_path(p)), content_id(java::trim(id)) {}

std::string ModelRef::display_name() const { return generation::model_title(path, content_id); }

std::string Models::default_path() const { return machine_.filled("stonebreak.tgmpipe.model").value_or(kDefault); }

files::Path Models::folder(const std::string& path) const {
    const files::Path p = files::path(path);
    return p.is_absolute() ? p : places_.project() / p;
}

ModelRef Models::ref_of(const std::string& path) const {
    const files::Path at = folder(path), project = files::normal(places_.project()), full = files::normal(at);
    std::string stored = path;
    if (files::path(path).is_absolute() && files::inside(full, project)) {  // so that it means the same on another machine
        const files::Path from = full.lexically_relative(project);
        stored = from == "." ? "" : files::text(from);
    }
    return {stored, content_id(at)};
}

std::string Models::content_id(const files::Path& folder) const {
    const files::Path file = folder / "release.json";
    if (!files::is_file(file)) return "";
    try {
        const Json id = Json::parse_first(files::read(file).value_or(""))["content_id"];
        return std::string(java::trim(id.null() ? "" : id.as_text()));
    } catch (const Error& e) {
        log::warn("unreadable " + files::text(file) + ": " + e.what());
        return "";
    }
}

std::optional<std::string> Models::problem(const std::string& path) const {
    const files::Path at = folder(path), exported = at / kExport;
    const std::string how =
        "The DaedalusTGM-Exp model release is stored with Git LFS: install git-lfs, then run 'git lfs install' and 'git lfs pull' in the Stonebreak checkout";
    if (retired(path)) return "terrain model " + path + " was retired (EXP-1 models were removed on 2026-11-19); the default is " + kDefault;
    if (!is_model(at)) {
        return "terrain model " + path + " is not installed (" + files::text(exported / "manifest.json") + " is missing). " + how +
               (path == kDefault ? "." : ", or pick an installed model with -Dstonebreak.tgmpipe.model.");
    }
    std::string pointers;
    try {
        for (const files::Path& p : files::list(exported)) {
            if (is_pointer(p)) pointers += (pointers.empty() ? "" : ", ") + (kExport + ("/" + files::text(p.filename())));
        }
    } catch (const Error& e) {
        return "terrain model " + path + " is unreadable (" + files::text(exported) + "): " + e.what();
    }
    if (pointers.empty()) return std::nullopt;
    return "terrain model " + path + " has Git LFS pointer files instead of its export (" + pointers + " in " + files::text(at) + "). " + how + ".";
}

void Models::need(const std::string& path) const {
    if (const auto why = problem(path)) throw failed(*why);
}

Models::Choice Models::resolve(const ModelRef& ref) const {
    const std::optional<std::string> forced = machine_.filled("stonebreak.tgmpipe.model");
    if (forced && machine_.is("stonebreak.tgmpipe.forceModel", "true")) {
        const bool own = same(ref, *forced);
        return {*forced, own, own ? std::nullopt : std::optional(notice(ref, *forced, "forced by -Dstonebreak.tgmpipe.forceModel"))};
    }
    const auto instead = [&](const char* why) -> Choice {
        const std::string path = default_path();
        return {path, false, notice(ref, path, why)};
    };
    if (retired(ref.path)) return instead("retired");
    const files::Path at = folder(ref.path);
    if (is_model(at) && (!ref.is_release() || ref.content_id == content_id(at))) return {ref.path, true, std::nullopt};
    if (ref.is_release()) {
        if (const auto found = find_release(ref.content_id)) {  // it was given another name
            log::info("terrain model " + ref.display_name() + " found at " + *found + " (saved as " + ref.path + ")");
            return {*found, true, std::nullopt};
        }
    }
    return instead("not installed");
}

bool Models::same(const ModelRef& ref, const std::string& path) const {
    const ModelRef other = ref_of(path);
    if (ref.is_release()) return ref.content_id == other.content_id;
    return !other.is_release() && files::normal(folder(ref.path)) == files::normal(folder(path));
}

std::string Models::notice(const ModelRef& ref, const std::string& running, const std::string& why) const {
    return "This world was made with terrain model " + ref.display_name() + " (" + why + "): unexplored terrain will come from " + ref_of(running).display_name() +
           " instead and will not line up with the explored area. " +
           (retired(ref.path) ? "That model was removed from the game (EXP-1, 2026-11-19)." : "Install " + ref.path + " to keep this world seamless.");
}

// One or two folders below checkpoints.
std::optional<std::string> Models::find_release(const std::string& id) const {
    const files::Path project = places_.project(), checkpoints = project / "checkpoints";
    std::vector<files::Path> all;
    try {
        for (const files::Path& p : files::list(checkpoints)) {
            if (!files::is_folder(p)) continue;
            all.push_back(p);
            try {
                for (const files::Path& q : files::list(p)) {
                    if (files::is_folder(q)) all.push_back(q);
                }
            } catch (const Error&) {
                // one that cannot be read is none
            }
        }
    } catch (const Error&) {
        return std::nullopt;
    }
    std::sort(all.begin(), all.end(), [](const files::Path& a, const files::Path& b) { return a.native() < b.native(); });
    for (const files::Path& p : all) {
        if (!files::is_file(p / "release.json") || !is_model(p) || content_id(p) != id) continue;
        const std::u8string from = p.lexically_relative(project).generic_u8string();
        return std::string(from.begin(), from.end());
    }
    return std::nullopt;
}

}  // namespace stonebreak::terrain
