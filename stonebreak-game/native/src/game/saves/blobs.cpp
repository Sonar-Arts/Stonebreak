#include "game/saves/blobs.hpp"

#include "game/error.hpp"
#include "game/java.hpp"
#include "game/saves/text.hpp"

#include <algorithm>

namespace stonebreak::saves {

bool Blobs::is_name(std::string_view name) {
    return !name.empty() && name.size() <= 64 && std::all_of(name.begin(), name.end(), [](char c) {
        return (c >= 'a' && c <= 'z') || (c >= 'A' && c <= 'Z') || (c >= '0' && c <= '9') || c == '.' || c == '_' || c == ':' || c == '/' || c == '-';
    });
}

Blobs Blobs::read(std::string_view text) {
    Blobs out;
    if (text.empty()) return out;
    for (const std::string_view entry : java::split(text, ';')) {
        const size_t at = entry.find('=');
        const std::string_view name = entry.substr(0, at);
        auto bytes = at == std::string_view::npos ? std::nullopt : from_base64(entry.substr(at + 1));
        if (!bytes || !is_name(name)) {
            log::warn("[LOAD] script data: an entry cannot be read and is left out (" + std::string(name.substr(0, 64)) + ")");
            continue;
        }
        out.all_.insert_or_assign(std::string(name), std::move(*bytes));
    }
    return out;
}

std::string Blobs::text() const {
    std::string out;
    for (const auto& [name, bytes] : all_) {
        if (!out.empty()) out += ';';
        out += name + '=' + base64(bytes);
    }
    return out;
}

const std::string* Blobs::find(std::string_view name) const {
    const auto it = all_.find(name);
    return it == all_.end() ? nullptr : &it->second;
}

void Blobs::put(std::string_view name, std::string bytes) {
    if (!is_name(name)) throw Error("no name for script data: '" + std::string(name) + "'");
    all_.insert_or_assign(std::string(name), std::move(bytes));
}

void Blobs::remove(std::string_view name) {
    if (const auto it = all_.find(name); it != all_.end()) all_.erase(it);
}

}  // namespace stonebreak::saves
