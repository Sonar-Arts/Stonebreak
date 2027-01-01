#include "game/character/looks.hpp"

#include "game/engine.hpp"
#include "game/error.hpp"
#include "game/java.hpp"
#include "game/java_math.hpp"
#include "game/saves/text.hpp"

#include <algorithm>
#include <cmath>
#include <memory>
#include <set>

namespace stonebreak::character {

namespace {

constexpr std::string_view kNone = SBG_NOTHING_WORN;
constexpr size_t kMostRead = SBG_LOOK_MOST_BYTES * 4;  // JSON is longer

bool is_none(std::string_view id) { return java::equals_ignore_case(id, kNone); }

// A text that has to be there.
std::string need(const Json& of, const char* field) {
    const Json& v = of[field];
    if (!v.is_text() || saves::blank(v.as_text())) throw Error(std::string("missing ") + field + " in " + saves::jackson(of));
    return std::string(java::strip(v.as_text()));
}
std::optional<std::string> maybe(const Json& of, const char* field) { return of.has_value(field) ? std::optional(of[field].as_text()) : std::nullopt; }
std::string text_or(const Json& of, const char* field, std::string_view otherwise) { return of.has_value(field) ? of[field].as_text() : std::string(otherwise); }

// "#rrggbb"
int32_t color_of(std::string_view text) {
    int32_t rgb = 0;
    bool good = text.size() == 7 && text[0] == '#';
    for (size_t i = 1; good && i < text.size(); i++) {
        const char c = text[i];
        const int digit = c >= '0' && c <= '9' ? c - '0' : c >= 'a' && c <= 'f' ? c - 'a' + 10 : c >= 'A' && c <= 'F' ? c - 'A' + 10 : -1;
        good = digit >= 0;
        rgb = rgb * 16 + std::max(0, digit);
    }
    if (!good) throw Error("a colour must be #rrggbb, got " + std::string(text));
    return rgb;
}

const char* row(const std::optional<std::string>& s) { return s ? s->c_str() : nullptr; }

// Where a unit comes in UTF-16: halves of pairs come before U+E000 .. U+FFFF.
int order(char c) {
    const int byte = static_cast<unsigned char>(c);
    return byte >= 0xF0 ? 0xEE - 1 : byte;
}

}  // namespace

bool ByUnits::operator()(std::string_view a, std::string_view b) const {
    const auto [at, bt] = std::mismatch(a.begin(), a.end(), b.begin(), b.end());
    if (at == a.end() || bt == b.end()) return at == a.end() && bt != b.end();
    return order(*at) != order(*bt) ? order(*at) < order(*bt) : static_cast<unsigned char>(*at) < static_cast<unsigned char>(*bt);
}

// ---- the catalogue ------------------------------------------------------------------------------------------------------------------------------------------------------------

Cosmetics::Cosmetics(const Json& file) {
    const std::string format = "stonebreak.cosmetics";
    if (file["format"].as_text() != format) throw Error("not a " + format + " document");
    const int32_t version = file["version"].as_int(0);
    if (version != 1 && version != 2) throw Error("unsupported " + format + " version " + (file.has("version") ? saves::jackson(file["version"]) : ""));
    std::set<std::string, std::less<>> names;  // of everything a look has a value for
    const auto unique = [&](std::string name) {
        if (!names.insert(name).second) throw Error("duplicate slot name " + name);
        return name;
    };
    for (const Json* t : file["tints"].elements()) {
        std::string name = unique(need(*t, "name"));
        tints_.push_back({std::move(name), color_of(need(*t, "default"))});
    }
    for (const Json* g : file["groups"].elements()) groups_.push_back(unique(g->is_text() ? g->as_text() : need(*g, "name")));
    for (const Json* s : file["slots"].elements()) {
        Slot slot;
        slot.name = unique(need(*s, "name"));
        const std::string kind = java::upper(java::strip(text_or(*s, "kind", "socket")));
        if (kind != "SOCKET" && kind != "GARMENT") throw Error("slot " + slot.name + " has unknown kind " + kind);
        slot.kind = kind == "GARMENT" ? SBG_WORN_AS_GARMENT : SBG_WORN_ON_SOCKET;
        if (slot.kind == SBG_WORN_ON_SOCKET) slot.socket = need(*s, "socket");
        if (const auto usual = maybe(*s, "default")) {
            const std::string_view id = java::strip(*usual);
            if (!id.empty() && !is_none(id)) slot.usual = java::upper(id);
        }
        slot.required = (*s)["required"].as_bool();
        if (slot.required && !slot.usual) throw Error("required slot " + slot.name + " has no default");
        slot.nothing = text_or(*s, "none", "None");
        slots_.push_back(std::move(slot));
    }
    for (const Json* i : file["items"].elements()) {
        Item item;
        item.id = need(*i, "id");
        item.key = java::upper(item.id);
        if (is_none(item.id)) throw Error("item id " + std::string(kNone) + " is reserved");
        item.slot = need(*i, "slot");
        const Slot* owner = slot(item.slot);
        if (owner == nullptr) throw Error("item " + item.id + " names unknown slot " + item.slot);
        if (owner->kind == SBG_WORN_AS_GARMENT && i->has_value("socket")) throw Error("garment item " + item.id + " cannot name a socket");
        for (const Json* c : (*i)["covers"].elements()) {
            if (!c->is_text() || saves::blank(c->as_text())) throw Error("item " + item.id + " has a blank covers entry");
            item.covers.emplace_back(java::strip(c->as_text()));
        }
        item.name = text_or(*i, "name", item.id);
        item.asset = need(*i, "asset");
        item.variant = maybe(*i, "variant");
        item.socket = maybe(*i, "socket");
        if (this->item(item.key) != nullptr) throw Error("duplicate item " + item.id);
        items_.push_back(std::move(item));
    }
    for (const Slot& s : slots_) {
        if (!s.usual) continue;
        const Item* i = item(*s.usual);
        if (i == nullptr || i->slot != s.name) throw Error("slot " + s.name + " defaults to " + *s.usual + ", which is not one of its items");
    }
    publish();
}

void Cosmetics::publish() {
    for (const Tint& t : tints_) tint_rows_.push_back({t.name.c_str(), t.color});
    for (const std::string& g : groups_) group_rows_.push_back(g.c_str());
    for (const Slot& s : slots_) slot_rows_.push_back({s.name.c_str(), row(s.socket), s.nothing.c_str(), row(s.usual), s.kind, s.required ? 1 : 0});
    for (Item& i : items_) {
        for (const std::string& c : i.covers) i.cover_rows.push_back(c.c_str());
        item_rows_.push_back({i.id.c_str(), i.slot.c_str(), i.name.c_str(), i.asset.c_str(), row(i.variant), row(i.socket), i.cover_rows.data(), static_cast<int32_t>(i.covers.size())});
    }
    view_ = {tint_rows_.data(), group_rows_.data(), slot_rows_.data(), item_rows_.data(), static_cast<int32_t>(tints_.size()), static_cast<int32_t>(groups_.size()),
             static_cast<int32_t>(slots_.size()), static_cast<int32_t>(items_.size())};
}

const Cosmetics::Slot* Cosmetics::slot(std::string_view name) const {
    const auto it = std::find_if(slots_.begin(), slots_.end(), [&](const Slot& s) { return s.name == name; });
    return it == slots_.end() ? nullptr : &*it;
}
const Cosmetics::Item* Cosmetics::item(std::string_view id) const {
    const std::string key = java::upper(id);
    const auto it = std::find_if(items_.begin(), items_.end(), [&](const Item& i) { return i.key == key; });
    return it == items_.end() ? nullptr : &*it;
}

std::optional<std::string> Cosmetics::problem(const Look& look) const {
    for (const auto& [name, id] : look.items) {
        const Slot* s = slot(name);
        if (s == nullptr) return "unknown equipment slot " + name;
        if (id == kNone) {
            if (s->required) return "equipment slot " + name + " cannot be empty";
            continue;
        }
        const Item* i = item(id);
        if (i == nullptr) return "unknown item " + id;
        if (i->slot != name) return "item " + id + " does not fit slot " + name;
    }
    for (const auto& [name, color] : look.tints) {
        if (std::none_of(tints_.begin(), tints_.end(), [&](const Tint& t) { return t.name == name; })) return "unknown tint " + name;
    }
    for (const auto& [name, shown] : look.groups) {
        if (std::find(groups_.begin(), groups_.end(), name) == groups_.end()) return "unknown group " + name;
    }
    return std::nullopt;
}

void Cosmetics::fill(Look& look) const {
    for (const Slot& s : slots_) look.items.try_emplace(s.name, s.usual.value_or(std::string(kNone)));
    for (const Tint& t : tints_) look.tints.try_emplace(t.name, t.color);
    for (const std::string& g : groups_) look.groups.try_emplace(g, true);
}

Look Cosmetics::accept(std::string_view record) const {
    Look look = Look::read(record);
    if (const auto why = problem(look)) throw Error(*why);
    fill(look);
    return look;
}

// ---- a look ---------------------------------------------------------------------------------------------------------------------------------------------------------------------

Look Look::of(const sbg_look_row* rows, int32_t count) {
    if (count < 0 || (rows == nullptr && count > 0)) throw Error("no rows");
    Look look;
    for (int32_t i = 0; i < count; i++) {
        const sbg_look_row& r = rows[i];
        if (r.slot == nullptr) throw Error("a value without a slot");
        switch (r.kind) {
            case SBG_LOOK_ITEM: look.items.insert_or_assign(r.slot, r.item == nullptr ? std::string(kNone) : std::string(r.item)); break;
            case SBG_LOOK_TINT: look.tints.insert_or_assign(r.slot, r.value); break;
            case SBG_LOOK_GROUP: look.groups.insert_or_assign(r.slot, r.value != 0); break;
            default: throw Error("slot " + std::string(r.slot) + " has no kind " + std::to_string(r.kind));
        }
    }
    return look;
}

namespace {

struct DropRecord {
    void operator()(cc_look* l) const { cc_look_destroy(l); }
};
struct DropBytes {
    void operator()(cc_bytes* b) const { cc_bytes_destroy(b); }
};
using Record = std::unique_ptr<cc_look, DropRecord>;

void need_engine() {
    if (!engine::bound()) throw Error("a look's record needs the engine");
}

void good(int32_t result) {
    if (result < 0) throw Error(cc_last_error());
}

int32_t channel(float c) { return java::round(java::clamp(c, 0, 1) * 255.0f); }

}  // namespace

Look Look::read(std::string_view bytes) {
    if (bytes.empty() || bytes.size() > kMostRead) throw Error("no look record");
    need_engine();
    int32_t result = 0;
    const Record record(cc_look_read(reinterpret_cast<const uint8_t*>(bytes.data()), static_cast<int64_t>(bytes.size()), &result));
    if (!record) throw Error(cc_last_error());
    Look look;
    for (int32_t i = 0, n = cc_look_count(record.get()); i < n; i++) {
        const char *name = nullptr, *text = nullptr;
        int32_t type = 0, flag = 0;
        float color[3] = {}, number = 0;
        good(cc_look_get(record.get(), i, &name, &type, color, &flag, &number, &text));
        const std::string slot = saves::repaired(name);  // somebody may have sent anything
        switch (type) {
            case CC_LOOK_STRING: look.items.insert_or_assign(slot, text == nullptr || *text == '\0' ? std::string(kNone) : java::upper(saves::repaired(text))); break;
            case CC_LOOK_COLOR: look.tints.insert_or_assign(slot, channel(color[0]) << 16 | channel(color[1]) << 8 | channel(color[2])); break;
            case CC_LOOK_BOOL: look.groups.insert_or_assign(slot, flag != 0); break;
            default: throw Error("slot " + slot + " has an unsupported type");
        }
    }
    return look;
}

std::string Look::write(const char* character, int32_t form) const {
    if (form != SBG_LOOK_BINARY && form != SBG_LOOK_JSON) throw Error("a look has no form " + std::to_string(form));
    need_engine();
    const Record record(cc_look_create());
    if (!record) throw Error(cc_last_error());
    good(cc_look_set_character(record.get(), character == nullptr ? "" : character));
    for (const auto& [name, id] : items) good(cc_look_set_string(record.get(), name.c_str(), id.c_str()));
    for (const auto& [name, rgb] : tints) {
        const auto part = [&](int shift) { return static_cast<float>(rgb >> shift & 0xFF) / 255.0f; };
        const float color[3] = {part(16), part(8), part(0)};
        good(cc_look_set_color(record.get(), name.c_str(), color));
    }
    for (const auto& [name, shown] : groups) good(cc_look_set_bool(record.get(), name.c_str(), shown ? 1 : 0));
    const std::unique_ptr<cc_bytes, DropBytes> bytes(form == SBG_LOOK_JSON ? cc_look_write_json(record.get()) : cc_look_write_binary(record.get()));
    if (!bytes) throw Error(cc_last_error());
    return {reinterpret_cast<const char*>(cc_bytes_data(bytes.get())), static_cast<size_t>(cc_bytes_size(bytes.get()))};
}

std::string creation_with_look(std::string_view creation, std::string_view look) {
    const Json root = Json::parse_first(creation);
    if (!root.is_object()) throw Error("the character is no JSON object");
    const std::string value = saves::jackson(Json::parse_first(look));
    std::string out = "{";
    bool there = false;
    const auto member = [&](std::string_view name, const std::string& text) {
        if (out.size() > 1) out += ',';
        saves::jackson_text(out, name);
        out += ':' + text;
    };
    for (const auto& [name, v] : root.members()) {
        const bool is_look = name == "appearance";
        there = there || is_look;
        member(name, is_look ? value : saves::jackson(v));
    }
    if (!there) member("appearance", value);
    return out += '}';
}

}  // namespace stonebreak::character
