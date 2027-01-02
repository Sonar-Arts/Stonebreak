#include "game/error.hpp"
#include "game/living/types.hpp"
#include "game/saves/fields.hpp"
#include "game/saves/records.hpp"
#include "game/saves/text.hpp"

#include <algorithm>

namespace stonebreak::saves {

namespace {

constexpr int32_t kLongestRecord = 1 << 20;  // so that a damaged length is not believed

SavedValue text_value(std::string s) { return {SBG_VALUE_TEXT, 0, 0, std::move(s)}; }
SavedValue whole_value(int32_t v) { return {SBG_VALUE_WHOLE, v, 0, {}}; }
SavedValue real_value(float v) { return {SBG_VALUE_REAL, 0, v, {}}; }
SavedValue flag_value(bool v) { return {SBG_VALUE_FLAG, v ? 1 : 0, 0, {}}; }

// What is in "customData".
class Values {
public:
    explicit Values(const Fields& all) : there_(all.filled_object("customData")), fields_(there_.value_or("")) {}

    std::string text(std::string_view key) const {
        if (!there_) throw Error("Missing or invalid object key: customData");
        return fields_.need_text(key);
    }
    std::optional<std::string_view> maybe(std::string_view key) const { return fields_.text(key); }
    int32_t whole(std::string_view key) const { return fields_.whole(key, 0); }
    bool flag(std::string_view key) const { return fields_.flag(key, false); }
    float real(std::string_view key) const {
        const auto v = fields_.decimal(key);
        return v ? static_cast<float>(parse_double(*v).value_or(0)) : 0;
    }

private:
    std::optional<std::string_view> there_;
    Fields fields_;
};

// What a type keeps has to be there as far as it is a text; the rest is 0 without it.
void read_values(const Content& content, std::string_view type, const Values& from, EntityRecord& e) {
    auto& v = e.values;
    if (type == "BLOCK_DROP") {
        const std::string block = from.text("blockType");
        v["despawnTimer"] = real_value(from.real("despawnTimer"));
        v["stackCount"] = whole_value(from.whole("stackCount"));
        if (content.block_table().named(block) == nullptr) throw Error("No BlockType named " + block);
        v["blockType"] = {SBG_VALUE_BLOCK, 0, 0, block};
    } else if (type == "ITEM_DROP") {
        for (const char* key : {"itemId", "itemCount", "stackCount"}) v[key] = whole_value(from.whole(key));
        v["isBlockType"] = flag_value(from.flag("isBlockType"));
        v["despawnTimer"] = real_value(from.real("despawnTimer"));
        if (const auto state = from.maybe("itemState")) v["itemState"] = text_value(std::string(*state));
    } else if (type == "COW") {
        v["textureVariant"] = text_value(from.text("textureVariant"));
        v["canBeMilked"] = flag_value(from.flag("canBeMilked"));
        v["milkRegenTimer"] = real_value(from.real("milkRegenTimer"));
        v["aiState"] = text_value(from.text("aiState"));
    } else if (type == "CHICKEN" || type == "GOOSE") {
        v["aiState"] = text_value(from.text("aiState"));
    } else if (type == "SHEEP") {
        v["textureVariant"] = text_value(from.text("textureVariant"));
        v["aiState"] = text_value(from.text("aiState"));
    } else if (type == "GOBLIN") {
        v["loadout"] = text_value(from.text("loadout"));
    }
}

std::array<float, 3> direction(const Fields& f, std::string_view key) {
    std::array<float, 3> out{0, 100, 0};  // also what a velocity is that does not read
    if (const auto at = f.xyz(key)) {
        for (size_t i = 0; i < 3; i++) out[i] = parse_float((*at)[i]).value_or(0);
    }
    return out;
}

EntityRecord read_fields(const Content& content, std::string_view text) {
    const Fields f(text);
    EntityRecord e;
    const std::string type = f.need_text("entityType");
    const auto number = entity_type(type);
    if (!number) throw Error("No enum constant com.stonebreak.mobs.entities.EntityType." + type);
    e.type = *number;
    e.position = {0, 100, 0};
    if (const auto at = f.xyz("position")) {
        for (size_t i = 0; i < 3; i++) e.position[i] = parse_double((*at)[i]).value_or(0);
    }
    e.velocity = direction(f, "velocity");
    e.rotation = direction(f, "rotation");
    e.health = static_cast<float>(f.need_double("health"));
    e.most_health = static_cast<float>(f.need_double("maxHealth"));
    e.age = static_cast<float>(f.need_double("age"));
    e.alive = f.flag("alive", false);
    read_values(content, type, Values(f), e);
    e.blobs = Blobs::read(f.text("scriptData").value_or(""));
    return e;
}

template <class T>
std::string xyz(const std::array<T, 3>& v) {
    return "{\"x\": " + number(v[0]) + ", \"y\": " + number(v[1]) + ", \"z\": " + number(v[2]) + "}";
}

void put_u32(std::string& out, size_t v) {
    for (int shift = 24; shift >= 0; shift -= 8) out += static_cast<char>(static_cast<unsigned char>(v >> shift));
}

int32_t take_i32(std::string_view& s) {
    if (s.size() < 4) throw Error("the section ends early");
    uint32_t v = 0;
    for (size_t i = 0; i < 4; i++) v = v << 8 | static_cast<unsigned char>(s[i]);
    s.remove_prefix(4);
    return static_cast<int32_t>(v);
}

}  // namespace

const std::vector<std::string_view>& entity_types() {
    static const std::vector<std::string_view> kAll = [] {
        std::vector<std::string_view> all;
        for (int32_t i = 0; i < SBG_ENTITY_TYPES; i++) all.emplace_back(living::type_of(i)->id);
        return all;
    }();
    return kAll;
}

std::optional<int32_t> entity_type(std::string_view name) {
    const auto& all = entity_types();
    const auto it = std::find(all.begin(), all.end(), name);
    return it == all.end() ? std::nullopt : std::optional(static_cast<int32_t>(it - all.begin()));
}

EntityRecord EntityRecord::read(const Content& content, std::string_view bytes) {
    const std::string text = repaired(bytes);
    try {
        return read_fields(content, text);
    } catch (const Error& e) {
        throw Error(std::string("Failed to deserialize EntityData: ") + e.what());
    }
}

std::string EntityRecord::text() const {
    if (type < 0 || static_cast<size_t>(type) >= entity_types().size()) throw Error("no entity type " + std::to_string(type));
    std::string out = "{\n  \"entityType\": \"";
    out += entity_types()[static_cast<size_t>(type)];
    out += "\",\n  \"position\": " + xyz(position) + ",\n  \"velocity\": " + xyz(velocity) + ",\n  \"rotation\": " + xyz(rotation);
    out += ",\n  \"health\": " + number(health) + ",\n  \"maxHealth\": " + number(most_health) + ",\n  \"age\": " + number(age);
    out += std::string(",\n  \"alive\": ") + (alive ? "true" : "false") + ",\n  \"customData\": {\n";
    size_t left = values.size();
    for (const auto& [name, v] : values) {
        out += "    \"" + name + "\": ";
        switch (v.kind) {
            case SBG_VALUE_NONE: out += "null"; break;
            case SBG_VALUE_FLAG: out += v.whole != 0 ? "true" : "false"; break;
            case SBG_VALUE_WHOLE: out += std::to_string(v.whole); break;
            case SBG_VALUE_REAL: out += number(v.real); break;
            default:
                out += '"';
                escape(out, v.text);
                out += '"';
        }
        out += --left > 0 ? ",\n" : "\n";
    }
    out += "  }";
    if (!blobs.empty()) out += ",\n  \"scriptData\": \"" + blobs.text() + '"';
    return out += "\n}";
}

std::optional<std::string> join_entities(const std::vector<std::string>& texts) {
    if (texts.empty()) return std::nullopt;
    std::string out;
    put_u32(out, texts.size());
    for (const std::string& text : texts) {
        put_u32(out, text.size());
        out += text;
    }
    return out;
}

std::optional<std::string> write_entities(const std::vector<EntityRecord>& all) {
    std::vector<std::string> texts;
    for (const EntityRecord& e : all) texts.push_back(e.text());
    return join_entities(texts);
}

namespace {

// One after the other: what is wrong with one is said before anything about those behind it.
template <class Each>
void each_entity(std::string_view section, const Each& each) {
    if (section.empty()) return;
    const auto most = static_cast<int64_t>(section.size() / 4);
    const int32_t count = take_i32(section);
    if (count < 0 || count > most) throw Error("Bad entity count " + std::to_string(count));
    for (int32_t i = 0; i < count; i++) {
        const int32_t size = take_i32(section);
        if (size < 0 || size > kLongestRecord) throw Error("Bad entity record length " + std::to_string(size));
        if (section.size() < static_cast<size_t>(size)) throw Error("Truncated entity record: expected " + std::to_string(size) + " bytes");
        each(section.substr(0, static_cast<size_t>(size)));
        section.remove_prefix(static_cast<size_t>(size));
    }
}

}  // namespace

std::vector<std::string_view> split_entities(std::string_view section) {
    std::vector<std::string_view> out;
    each_entity(section, [&](std::string_view text) { out.push_back(text); });
    return out;
}

std::vector<EntityRecord> read_entities(const Content& content, std::string_view section) {
    std::vector<EntityRecord> out;
    each_entity(section, [&](std::string_view text) {
        try {
            out.push_back(EntityRecord::read(content, text));
        } catch (const Error& e) {
            throw Error("Unreadable entity record " + std::to_string(out.size()) + ": " + e.what());
        }
    });
    return out;
}

}  // namespace stonebreak::saves
