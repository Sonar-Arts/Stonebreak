#include "game/gameplay.hpp"

#include "game/dice.hpp"
#include "game/error.hpp"
#include "game/java.hpp"

#include <algorithm>
#include <array>
#include <cmath>
#include <map>
#include <set>
#include <vector>

namespace stonebreak::gameplay {

namespace {

constexpr std::array<std::string_view, 4> kTiers = {"wood", "stone", "iron", "diamond"};
constexpr std::array<std::string_view, SBG_SIDES> kSides = {"up",   "down",      "north",     "south",     "east",
                                                            "west", "northeast", "northwest", "southeast", "southwest"};
// A box may be taller than its cell: a fence's is.
constexpr float kTallestBox = 1.5f;

template <class T>
std::string text_of(const T& v) {
    return java::to_string(v);
}

// Runs `make` for one row; one that is wrong is left out.
template <class Make>
void row(const char* what, const Make& make) {
    try {
        make();
    } catch (const Error& e) {
        log::warn(std::string("Skipping invalid ") + what + " in manifest: " + e.what());
    }
}

class Reader {
public:
    explicit Reader(Gameplay& to) : to_(to), arena_(to.arena) {}

    void all(const Json& root) {
        properties(root["gameProperties"]);
        recipes(root["recipes"]);
        smelting(root["smeltingRecipes"]);
        to_.burn_ticks = std::max(0, root["fuel"]["burnTicks"].as_int());
        drops(root["drops"]);
        tool(root["tool"]);
        weapon(root["weapon"]);
        to_.dictionaries = names(root["dictionaries"], "dictionaries", true, to_.dictionary_count);
        fuel_table(root["fuelTable"]);
        to_.connect_tags = names(root["connectTags"], "connectTags", false, to_.connect_tag_count);
        parts(root["multipart"]);
        if (root["held"].is_object()) {
            try {
                held(root["held"]);
            } catch (const Error& e) {
                log::warn(std::string("Ignoring invalid held block in manifest: ") + e.what());
            }
        }
    }

    void held(const Json& h) {
        if (!h.is_object()) throw Error("held must be an object");
        std::vector<sbg_held_point> points;
        std::set<std::string> seen;
        const Json& p = h["points"];
        if (!p.null()) {
            if (!p.is_object()) throw Error("held points must be an object");
            for (const auto& [name, v] : p.members()) {
                if (!v.is_object()) throw Error("held point " + name + " must be an object");
                sbg_held_point point{};
                vector(v["position"], point.position);
                vector(v["rotation"], point.rotation);
                const std::string_view n = java::strip(name);
                if (n.empty()) throw Error("point name cannot be blank");
                if (!seen.insert(java::lower(n)).second) throw Error("duplicate held point " + std::string(n));
                point.name = arena_.text(n);
                points.push_back(point);
            }
        }
        sbg_held out{};
        const std::string socket = h.has("socket") ? h["socket"].as_text() : "";
        if (java::blank(socket)) throw Error("socket cannot be blank");
        vector(h["position"], out.position);
        vector(h["rotation"], out.rotation);
        out.scale = h.has("scale") ? h["scale"].as_float() : 1.0f;
        if (!std::isfinite(out.scale) || out.scale <= 0) throw Error("scale must be > 0, got " + text_of(out.scale));
        out.socket = arena_.text(java::strip(socket));
        out.points = arena_.array(points);
        out.point_count = static_cast<int32_t>(points.size());
        to_.held = arena_.one(out);
    }

private:
    const char* text_or_null(const std::optional<std::string>& s) { return s ? arena_.text(*s) : nullptr; }

    static int32_t tier(const Json& v, const char* where) {
        if (v.null()) return 0;
        if (v.is_number()) return v.as_int();
        const int32_t t = parse_tier(v.as_text());
        if (t >= 0) return t;
        log::warn("Unknown tier '" + v.as_text() + "' at " + where + " — treating as 0");
        return 0;
    }

    static void vector(const Json& v, float out[3]) {
        if (v.null()) return;
        if (!v.is_array() || v.items().size() != 3) throw Error("a vector must be [x, y, z]");
        for (size_t i = 0; i < 3; i++) {
            if (!v.items()[i].is_number()) throw Error("a vector component must be a number");
            out[i] = v.items()[i].as_float();
            if (!std::isfinite(out[i])) throw Error("vector components must be finite");
        }
    }

    void properties(const Json& p) {
        if (p.null()) return;
        const auto number = [&](const char* name, int32_t otherwise) { return p.has(name) ? p[name].as_int() : otherwise; };
        const auto flag = [&](const char* name, bool otherwise) { return (p.has(name) ? p[name].as_bool() : otherwise) ? 1 : 0; };
        sbg_properties out{};
        out.number = number("numericId", -1);
        out.hardness = p.has("hardness") ? p["hardness"].as_float() : 1.0f;
        out.solid = flag("solid", true);
        out.breakable = flag("breakable", true);
        out.atlas_x = number("atlasX", -1);
        out.atlas_y = number("atlasY", -1);
        out.flower = flag("flower", false);
        out.stackable = flag("stackable", false);
        out.max_stack = number("maxStackSize", 64);
        out.placeable = flag("placeable", true);
        out.required_tier = p.has("requiredTier") ? std::max(0, tier(p["requiredTier"], "gameProperties.requiredTier")) : 0;
        out.facing = flag("facing", false);
        out.category = p.has("category") ? arena_.text(p["category"].as_text()) : nullptr;
        out.material = p.has_value("material") ? text_or_null(material(p["material"].as_text())) : nullptr;
        to_.properties = arena_.one(out);
    }

    // ---- crafting ------------------------------------------------------------------------------------------------------------

    using Ingredients = std::vector<std::pair<std::string, int32_t>>;

    static void check_ingredient(std::string_view item, int32_t count) {
        if (java::blank(item)) throw Error("ingredient item cannot be blank");
        if (count < 1) throw Error("ingredient count must be >= 1, got " + std::to_string(count));
    }

    void recipes(const Json& r) {
        if (r.null()) return;
        std::vector<sbg_recipe> out;
        std::vector<std::pair<std::set<std::pair<std::string, int32_t>>, int32_t>> known;
        const auto add = [&](const Ingredients& listed, int32_t output, bool always) {
            if (listed.empty()) throw Error("a recipe needs at least one ingredient");
            if (output < 1) throw Error("outputCount must be >= 1, got " + std::to_string(output));
            Ingredients merged;
            for (const auto& [item, count] : listed) {
                const auto same = std::find_if(merged.begin(), merged.end(), [&](const auto& m) { return m.first == item; });
                if (same == merged.end()) {
                    merged.emplace_back(item, count);
                } else {
                    same->second = java::add(same->second, count);
                }
            }
            for (const auto& [item, count] : merged) check_ingredient(item, count);
            // The same recipe twice: mirrored grid patterns.
            auto key = std::pair(std::set(merged.begin(), merged.end()), output);
            if (std::find(known.begin(), known.end(), key) != known.end()) return;
            known.push_back(std::move(key));
            std::vector<sbg_ingredient> kept;
            for (const auto& [item, count] : merged) kept.push_back({arena_.text(item), count, 0});
            out.push_back({arena_.array(kept), static_cast<int32_t>(kept.size()), output, always ? 1 : 0, 0});
        };
        for (const Json* recipe : r["assembly"].elements()) {
            row("recipe", [&] {
                Ingredients listed;
                for (const Json* i : (*recipe)["ingredients"].elements()) {
                    const Json& item = (*i)["item"];
                    const std::string name = item.null() ? "" : item.as_text();
                    const int32_t count = (*i)["count"].as_int(1);
                    check_ingredient(name, count);
                    listed.emplace_back(java::strip(name), count);
                }
                add(listed, (*recipe)["outputCount"].as_int(1), (*recipe)["alwaysSucceeds"].as_bool());
            });
        }
        // Grid patterns, from before the crafting rework: only how much they take matters now.
        for (const Json* recipe : r["shaped"].elements()) {
            row("recipe", [&] {
                Ingredients cells;
                for (const Json* slot : (*recipe)["pattern"].elements()) {
                    if (const std::string item = slot->as_text(); !slot->null() && !java::blank(item)) cells.emplace_back(java::strip(item), 1);
                }
                add(cells, (*recipe)["outputCount"].as_int(1), false);
            });
        }
        to_.recipes = arena_.array(out);
        to_.recipe_count = static_cast<int32_t>(out.size());
    }

    void smelting(const Json& s) {
        std::vector<sbg_smelting> out;
        for (const Json& r : s["recipes"].items()) {
            row("smelting recipe", [&] {
                const std::string input = r.has("input") ? r["input"].as_text() : "";
                const int32_t count = r.has("outputCount") ? r["outputCount"].as_int() : 1;
                if (java::blank(input)) throw Error("inputObjectId cannot be blank");
                if (count < 1) throw Error("outputCount must be >= 1, got " + std::to_string(count));
                out.push_back({arena_.text(input), count, 0});
            });
        }
        to_.smelting = arena_.array(out);
        to_.smelting_count = static_cast<int32_t>(out.size());
    }

    void fuel_table(const Json& t) {
        if (t.null()) return;
        std::vector<sbg_fuel> out;
        for (const Json& e : t["entries"].items()) {
            row("fuel table entry", [&] {
                const std::string ingredient = e.has("ingredient") ? e["ingredient"].as_text() : "";
                const int32_t ticks = e["burnTicks"].as_int();
                if (java::blank(ingredient)) throw Error("fuel table ingredient must not be blank");
                if (ticks < 1) throw Error("burnTicks must be >= 1, got " + std::to_string(ticks));
                out.push_back({arena_.text(java::strip(ingredient)), ticks, 0});
            });
        }
        to_.fuel_table = arena_.one(sbg_fuel_table{arena_.array(out), static_cast<int32_t>(out.size()), 0});
    }

    const char* const* names(const Json& list, const char* what, bool dictionary, int32_t& count) {
        if (list.null()) return nullptr;
        if (!list.is_array()) {
            log::warn(std::string("Ignoring non-array '") + what + "' in manifest");
            return nullptr;
        }
        std::vector<std::string> kept;
        for (const Json& v : list.items()) {
            if (!v.is_text()) continue;
            const std::string text = v.as_text();
            std::string_view name = java::strip(text);
            if (dictionary && name.starts_with('#')) name = java::strip(name.substr(1));
            if (!name.empty() && std::find(kept.begin(), kept.end(), name) == kept.end()) kept.emplace_back(name);
        }
        std::vector<const char*> out;
        for (const std::string& name : kept) out.push_back(arena_.text(name));
        count = static_cast<int32_t>(out.size());
        return arena_.array(out);
    }

    // ---- drops ---------------------------------------------------------------------------------------------------------------

    std::pair<const sbg_drop*, int32_t> drop_lines(const Json& list, const std::string& where) {
        std::vector<sbg_drop> out;
        for (const Json& d : list.items()) {
            row(("drop entry (" + where + ")").c_str(), [&] {
                const std::string object = d.has("objectId") ? d["objectId"].as_text() : "";
                const int32_t min = d.has("min") ? d["min"].as_int() : 1;
                const int32_t max = d.has("max") ? d["max"].as_int() : min;
                const float chance = d.has("chance") ? d["chance"].as_float() : 1.0f;
                if (java::blank(object)) throw Error("objectId cannot be blank");
                if (min < 0) throw Error("minCount must be >= 0, got " + std::to_string(min));
                if (max < min) throw Error("maxCount must be >= minCount, got " + std::to_string(max) + " < " + std::to_string(min));
                if (!(chance >= 0 && chance <= 1)) throw Error("chance must be in [0,1], got " + text_of(chance));
                out.push_back({arena_.text(object), min, max, chance, 0});
            });
        }
        return {arena_.array(out), static_cast<int32_t>(out.size())};
    }

    void drops(const Json& d) {
        if (!d.is_object()) return;
        sbg_drops out{};
        std::tie(out.drops, out.count) = drop_lines(d["default"], "default");
        std::vector<sbg_tool_drops> tools;
        for (const Json& o : d["byTool"].items()) {
            const std::string tool = o.has("tool") ? o["tool"].as_text() : "";
            const auto [lines, count] = drop_lines(o["drops"], "byTool[" + tool + "]");
            if (java::blank(tool)) {
                log::warn("Skipping invalid tool drop override in manifest: toolObjectId cannot be blank");
                continue;
            }
            if (std::any_of(tools.begin(), tools.end(), [&](const sbg_tool_drops& t) { return t.tool == tool; })) {
                log::warn("Ignoring invalid drops block in manifest: duplicate tool override: " + tool);
                return;
            }
            tools.push_back({arena_.text(tool), lines, count, 0});
        }
        out.by_tool = arena_.array(tools);
        out.by_tool_count = static_cast<int32_t>(tools.size());
        to_.drops = arena_.one(out);
    }

    // ---- tools and weapons --------------------------------------------------------------------------------------------------

    void tool(const Json& t) {
        if (!t.is_object()) return;
        try {
            sbg_tool out{};
            const std::optional<std::string> tool_class = material(t["toolClass"].as_text());
            if (!tool_class || !t.has("toolClass")) throw Error("toolClass cannot be blank");
            out.tier = t.has("tier") ? tier(t["tier"], "tool.tier") : 0;
            if (out.tier < 0) throw Error("tier must be >= 0, got " + std::to_string(out.tier));
            out.speed = t.has("speedMultiplier") ? t["speedMultiplier"].as_float() : 1.0f;
            if (!std::isfinite(out.speed) || out.speed <= 0) throw Error("speedMultiplier must be > 0, got " + text_of(out.speed));
            out.durability = t["durability"].as_int();
            if (t.has_value("durability") && out.durability < 1) throw Error("durability must be >= 1, got " + std::to_string(out.durability));
            out.attack_damage = t.has_value("attackDamage") ? t["attackDamage"].as_float() : -1.0f;
            if (t.has_value("attackDamage") && !(std::isfinite(out.attack_damage) && out.attack_damage >= 0)) {
                throw Error("attackDamage must be >= 0, got " + text_of(out.attack_damage));
            }
            std::vector<std::string> kept;
            for (const Json& m : t["materials"].items()) {
                const std::optional<std::string> name = material(m.as_text());
                if (name && std::find(kept.begin(), kept.end(), *name) == kept.end()) kept.push_back(*name);
            }
            std::vector<const char*> materials;
            for (const std::string& name : kept) materials.push_back(arena_.text(name));
            out.tool_class = arena_.text(*tool_class);
            out.materials = arena_.array(materials);
            out.material_count = static_cast<int32_t>(materials.size());
            to_.tool = arena_.one(out);
        } catch (const Error& e) {
            log::warn(std::string("Ignoring invalid tool block in manifest: ") + e.what());
        }
    }

    void weapon(const Json& w) {
        if (!w.is_object()) return;
        try {
            sbg_weapon out{};
            const auto name = [&](const char* field) {
                const std::optional<std::string> n = w.has(field) ? material(w[field].as_text()) : std::nullopt;
                if (!n) throw Error(std::string(field) + " cannot be blank");
                return *n;
            };
            const std::string group = name("group");
            const std::string type = name("damageType");
            // Older files have a number alone.
            out.dice = w.has_value("dice") ? dice::parse(w["dice"].as_text()) : dice::flat(w.has("damage") ? w["damage"].as_float() : -1.0f);
            out.swing_seconds = w["swingSeconds"].as_float();
            if (!std::isfinite(out.swing_seconds) || out.swing_seconds <= 0) throw Error("swingSeconds must be > 0, got " + text_of(out.swing_seconds));
            out.group = arena_.text(group);
            out.damage_type = arena_.text(type);
            to_.weapon = arena_.one(out);
        } catch (const Error& e) {
            log::warn(std::string("Ignoring invalid weapon block in manifest: ") + e.what());
        }
    }

    // ---- shapes ---------------------------------------------------------------------------------------------------------------

    sbg_condition condition(int32_t side, const std::string& text) {
        std::string_view t = java::strip(text);
        sbg_condition out{side, SBG_TEST_FULL_CUBE, nullptr, 0, 0};
        if (t.starts_with('!')) {
            out.negate = 1;
            t = java::strip(t.substr(1));
        }
        if (java::equals_ignore_case(t, "full_cube")) return out;
        if (java::equals_ignore_case(t, "same")) {
            out.test = SBG_TEST_SAME;
            return out;
        }
        if (!java::equals_ignore_case(t.substr(0, 4), "tag:")) throw Error("unknown neighbour condition '" + text + "'");
        t = java::strip(t.substr(4));
        if (t.empty()) throw Error("tag condition needs a tag");
        out.test = SBG_TEST_TAG;
        out.tag = arena_.text(t);
        return out;
    }

    void parts(const Json& list) {
        if (list.null()) return;
        if (!list.is_array()) {
            log::warn("Ignoring non-array 'multipart' in manifest");
            return;
        }
        std::vector<sbg_part> out;
        for (const Json& p : list.items()) {
            row("multipart part", [&] {
                std::map<int32_t, sbg_condition> when;
                for (const auto& [key, value] : p["when"].members()) {
                    const std::string name = java::lower(java::strip(key));
                    const auto side = std::find(kSides.begin(), kSides.end(), name);
                    if (side == kSides.end()) throw Error("unknown side '" + key + "'");
                    const auto s = static_cast<int32_t>(side - kSides.begin());
                    when.insert_or_assign(s, condition(s, value.as_text()));
                }
                std::vector<float> boxes;
                for (const Json& b : p["boxes"].items()) {
                    if (!b.is_array() || b.items().size() != 6) throw Error("a box is [minX, minY, minZ, maxX, maxY, maxZ]");
                    const size_t from = boxes.size();
                    for (const Json& v : b.items()) boxes.push_back(v.as_float());
                    for (size_t axis = 0; axis < 3; axis++) {
                        const float lo = boxes[from + axis];
                        const float hi = boxes[from + axis + 3];
                        const float limit = axis == 1 ? kTallestBox : 1.0f;
                        if (!std::isfinite(lo) || !std::isfinite(hi) || lo < 0 || hi > limit || lo >= hi) {
                            throw Error(std::string("box ") + "xyz"[axis] + " range [" + text_of(lo) + ", " + text_of(hi)
                                        + "] must satisfy 0 <= min < max <= " + text_of(limit));
                        }
                    }
                }
                const std::string state = p.has_value("state") ? p["state"].as_text() : "";
                if (java::blank(state)) throw Error("part state must not be blank");
                std::vector<sbg_condition> conditions;
                for (const auto& [side, c] : when) conditions.push_back(c);
                out.push_back({arena_.text(java::strip(state)), arena_.array(conditions), arena_.array(boxes), static_cast<int32_t>(conditions.size()),
                               static_cast<int32_t>(boxes.size() / 6)});
            });
        }
        to_.parts = arena_.array(out);
        to_.part_count = static_cast<int32_t>(out.size());
    }

    Gameplay& to_;
    Arena& arena_;
};

}  // namespace

std::unique_ptr<Gameplay> read(const Json& root) {
    if (!root.is_object()) throw Error("it must be an object");
    auto out = std::make_unique<Gameplay>();
    Reader(*out).all(root);
    return out;
}

std::unique_ptr<Gameplay> read_held(const Json& held) {
    auto out = std::make_unique<Gameplay>();
    Reader(*out).held(held);
    return out;
}

int32_t parse_tier(std::string_view text) {
    std::string t = java::lower(java::trim(text));
    if (t == "wooden") t = "wood";
    const auto named = std::find(kTiers.begin(), kTiers.end(), t);
    return named != kTiers.end() ? static_cast<int32_t>(named - kTiers.begin()) : java::parse_int(t).value_or(-1);
}

std::string tier_name(int32_t tier) {
    return tier >= 0 && static_cast<size_t>(tier) < kTiers.size() ? std::string(kTiers[static_cast<size_t>(tier)]) : std::to_string(tier);
}

std::optional<std::string> material(std::string_view name) {
    const std::string_view t = java::trim(name);
    return t.empty() ? std::nullopt : std::optional(java::lower(t));
}

std::string dictionary_name(std::string_view id) {
    id = java::strip(id);
    if (id.starts_with('#')) id.remove_prefix(1);
    if (const size_t colon = id.find(':'); colon != std::string_view::npos) id.remove_prefix(colon + 1);
    std::string out;
    bool first = true;
    for (const char c : id) {
        if (c == '_' || c == ' ' || (c >= '\t' && c <= '\r')) {
            first = true;
            continue;
        }
        if (first && !out.empty()) out += ' ';
        out += first ? java::upper(std::string_view(&c, 1)) : std::string(1, c);
        first = false;
    }
    return out;
}

}  // namespace stonebreak::gameplay
