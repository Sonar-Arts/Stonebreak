#include "game/error.hpp"
#include "game/java.hpp"
#include "game/saves/fields.hpp"
#include "game/saves/records.hpp"
#include "game/saves/text.hpp"

#include <algorithm>
#include <utility>

namespace stonebreak::saves {

// ---- runes ---------------------------------------------------------------------------------------------------------------------------------------

namespace {

constexpr std::string_view kRunes[] = {"FIRE", "WATER", "ELECTRICITY", "WIND", "KINETIC", "LUMINOSITY", "BLIGHT", "PROJECTILE", "RADIUS", "DURATION", "POWER"};
constexpr std::string_view kOrigins[] = {"FRESH", "STABILIZED"};
static_assert(std::size(kRunes) == SBG_RUNES);
constexpr int32_t kMostOfARune = 999;  // no rule, only something a save can have

int32_t rune(const Json& name) {
    const std::string text = name.null() ? "" : name.as_text();
    if (text == "MOMENTUM") return SBG_RUNE_KINETIC;  // its name until it was changed
    const auto it = std::find(std::begin(kRunes), std::end(kRunes), text);
    return it == std::end(kRunes) ? SBG_NONE : static_cast<int32_t>(it - std::begin(kRunes));
}

// JsonNode.asLong.
int64_t as_long(const Json& v, int64_t otherwise) {
    switch (v.kind()) {
        case Json::Kind::Bool: return v.as_bool() ? 1 : 0;
        case Json::Kind::Real: return to_long(v.as_double());
        case Json::Kind::Integer: {
            const std::string digits = v.as_text();
            const bool minus = digits.starts_with('-');
            uint64_t bits = 0;  // of a larger one the lowest
            for (const char c : std::string_view(digits).substr(minus ? 1 : 0)) bits = bits * 10 + static_cast<uint64_t>(c - '0');
            return static_cast<int64_t>(minus ? 0 - bits : bits);
        }
        case Json::Kind::Text: {
            const std::string text = v.as_text();
            std::string_view s = java::trim(text);
            if (s.starts_with('+')) s.remove_prefix(1);
            if (s.empty()) return otherwise;
            try {
                if (s.find_first_not_of("0123456789", s.front() == '-' ? 1 : 0) == std::string_view::npos) return to_long(s);
            } catch (const Error&) {
                return otherwise;
            }
            const auto real = parse_double(s);
            return real ? to_long(*real) : otherwise;
        }
        default: return otherwise;
    }
}

std::array<int32_t, SBG_RUNES> rune_counts(const Json& of) {
    std::array<int32_t, SBG_RUNES> out{};
    for (const auto& [name, count] : of.members()) {
        int32_t r = SBG_NONE;
        if (name == "MOMENTUM") {
            r = SBG_RUNE_KINETIC;
        } else if (const auto it = std::find(std::begin(kRunes), std::end(kRunes), name); it != std::end(kRunes)) {
            r = static_cast<int32_t>(it - std::begin(kRunes));
        }
        std::optional<int32_t> n;
        if (count.kind() == Json::Kind::Integer) n = java::parse_int(count.as_text());
        if (count.kind() == Json::Kind::Real && count.as_double() >= -2147483648.0 && count.as_double() <= 2147483647.0) n = java::to_int(count.as_double());
        if (r >= 0 && n) out[static_cast<size_t>(r)] = java::add(out[static_cast<size_t>(r)], *n);
    }
    for (int32_t& n : out) n = std::clamp(n, 0, kMostOfARune);
    return out;
}

// A spelling begins with an element, and has no rune nobody knows.
SavedSpell spell(const Json& slot) {
    SavedSpell s;
    for (const Json* r : slot["spelling"].elements()) s.runes.push_back(rune(*r));
    const bool good = !s.runes.empty() && std::find(s.runes.begin(), s.runes.end(), SBG_NONE) == s.runes.end() && s.runes.front() < SBG_RUNE_ELEMENTS
                      && s.runes.size() <= SBG_SPELL_RUNES;
    if (!good) return {};
    for (const Json* o : slot["inscribed"].elements()) {
        const auto it = o->null() ? std::end(kOrigins) : std::find(std::begin(kOrigins), std::end(kOrigins), o->as_text());
        s.origins.push_back(it == std::end(kOrigins) ? SBG_NONE : static_cast<int32_t>(it - std::begin(kOrigins)));
    }
    s.origins.resize(s.runes.size(), SBG_NONE);
    return s;
}

// What is broken is dropped, never the whole.
SavedRunes runes_of(const Json& j) {
    SavedRunes r;
    if (!j.is_object()) return r;
    r.fresh = rune_counts(j["freshRunes"]);
    r.stable = rune_counts(j["stableRunes"]);
    const auto slots = j["spellSlots"].elements();
    for (size_t i = 0; i < r.slots.size() && i < slots.size(); i++) r.slots[i] = spell(*slots[i]);
    r.last_rest = std::max<int64_t>(-1, as_long(j["lastRestDay"], -1));
    const int32_t cantrip = rune(j["cantrip"]);
    r.cantrip = cantrip >= 0 && cantrip < SBG_RUNE_ELEMENTS ? cantrip : SBG_RUNE_FIRE;
    return r;
}

std::string_view rune_name(int32_t r) {
    if (r < 0 || r >= SBG_RUNES) throw Error("no rune " + std::to_string(r));
    return kRunes[r];
}

std::string text_of(const SavedRunes& r) {
    std::string out = "{";
    const auto counts = [&](const char* name, const std::array<int32_t, SBG_RUNES>& of) {
        out += std::string("\"") + name + "\":{";
        bool first = true;
        for (int32_t i = 0; i < SBG_RUNES; i++) {
            if (of[static_cast<size_t>(i)] <= 0) continue;
            if (!std::exchange(first, false)) out += ',';
            out += '"';
            out += kRunes[i];
            out += "\":" + std::to_string(of[static_cast<size_t>(i)]);
        }
        out += "},";
    };
    counts("freshRunes", r.fresh);
    counts("stableRunes", r.stable);
    out += "\"spellSlots\":[";
    for (size_t i = 0; i < r.slots.size(); i++) {
        const SavedSpell& s = r.slots[i];
        out += i > 0 ? ",{" : "{";
        if (!s.runes.empty()) {
            out += "\"spelling\":[";
            for (size_t k = 0; k < s.runes.size(); k++) (out += k > 0 ? ",\"" : "\"").append(rune_name(s.runes[k])) += '"';
            out += "],\"inscribed\":[";
            for (size_t k = 0; k < s.runes.size(); k++) {
                const int32_t o = k < s.origins.size() ? s.origins[k] : SBG_NONE;
                if (k > 0) out += ',';
                out += o == SBG_RUNE_FRESH ? "\"FRESH\"" : o == SBG_RUNE_STABILIZED ? "\"STABILIZED\"" : "null";
            }
            out += ']';
        }
        out += '}';
    }
    out += "],\"lastRestDay\":" + std::to_string(r.last_rest) + ",\"cantrip\":\"";
    out += rune_name(r.cantrip);
    return out += "\"}";
}

// ---- reading -------------------------------------------------------------------------------------------------------------------------------------

// Reads a field that may be broken: then it is what it was, and the log says so.
template <class Read>
void tolerant(const char* field, const Read& read) {
    try {
        read();
    } catch (const Error& e) {
        log::warn(std::string("[LOAD] player.json: unreadable '") + field + "' (" + e.what() + "); using the default");
    }
}

std::array<double, 3> place(const Fields& f, std::string_view key) {
    std::array<double, 3> out{0, 100, 0};
    if (const auto at = f.xyz(key)) {
        for (size_t i = 0; i < 3; i++) out[i] = parse_double((*at)[i]).value_or(0);
    }
    return out;
}

int32_t of_slot(const Fields& item, const char* key, size_t slot) {
    const auto v = item.digits(key);
    const std::string where = "inventory slot " + std::to_string(slot) + " has ";
    if (!v) throw Error(where + "no readable " + key);
    try {
        return to_int(*v);
    } catch (const Error&) {
        throw Error(where + "an invalid " + key);
    }
}

// The items of a list, where each ends with its brace.
std::vector<SavedStack> stacks_of(std::string_view list, size_t count) {
    std::vector<SavedStack> out(count);
    for (size_t slot = 0; slot < count && !list.empty(); slot++) {
        const size_t end = list.find('}');
        const std::string_view item = list.substr(0, end);
        list = end == std::string_view::npos ? std::string_view() : list.substr(end + 1);
        const auto skip_space = [&] {
            while (!list.empty() && space(list.front())) list.remove_prefix(1);
        };
        skip_space();
        if (list.starts_with(',')) {
            list.remove_prefix(1);
            skip_space();
        }
        if (blank(item)) continue;
        const Fields f(item);
        SavedStack& s = out[slot];
        s.item = of_slot(f, "id", slot);
        s.count = of_slot(f, "count", slot);
        const auto state = f.any_text("state");
        if (state && !blank(*state)) s.state = *state;
    }
    return out;
}

// Names and whole numbers. One that does not fit throws, and then there are none.
Counts<int32_t> counts_of(const Fields& f, std::string_view key) {
    Counts<int32_t> out;
    each_named(f.object(key).value_or(""), [](std::string_view s) { return digits_in(s, true); },
               [&](std::string_view name, std::string_view value) { out.insert_or_assign(std::string(name), to_int(value)); });
    return out;
}

// Up to six, by their place; what is no number stays.
void read_scores(const Fields& f, std::array<int32_t, 6>& scores) {
    const auto list = f.filled_list("abilityScores");
    if (!list) return;
    const auto parts = java::split(*list, ',');
    for (size_t i = 0; i < scores.size() && i < parts.size(); i++) scores[i] = java::parse_int(java::trim(parts[i])).value_or(scores[i]);
}

void read_statistics(const Fields& all, PlayerRecord& p) {
    const Fields f(all.filled_object("statistics").value_or(""));
    const auto real = [&](std::string_view key) {
        const auto v = f.decimal(key);
        return v ? parse_double(*v).value_or(0) : 0.0;
    };
    p.entities_killed = to_long(real("entitiesKilled"));
    p.damage_dealt = real("damageDealt");
    p.distance = real("totalDistance");
    p.walked = real("distanceWalked");
    p.sprinted = real("distanceSprinted");
    p.in_air = real("distanceInAir");
    p.seconds_in_air = real("timeInAir");
    p.seconds_fishing = real("timeFishing");
    p.bass_caught = to_long(real("bassCaught"));
    p.items_crafted = to_long(real("itemsCrafted"));
    each_named(all.object("killsByEntityType").value_or(""), [](std::string_view s) { return digits_in(s, false); },
               [&](std::string_view name, std::string_view value) {
                   if (!entity_type(name)) return;
                   try {
                       p.kills.insert_or_assign(std::string(name), to_long(value));
                   } catch (const Error&) {  // too many to count
                   }
               });
}

void read_discoveries(const Fields& f, PlayerRecord& p) {
    each_named(f.object("variantsSeen").value_or(""), list_in, [&](std::string_view type, std::string_view list) {
        Names seen;
        each_quoted(list, true, [&](std::string_view name) { seen.emplace(name); });
        p.variants.insert_or_assign(std::string(type), std::move(seen));
    });
    each_quoted(f.list("weaknessesDiscovered").value_or(""), true, [&](std::string_view name) { p.weaknesses.emplace(name); });
}

std::optional<std::string> some(const std::optional<std::string_view>& s) { return s ? std::optional<std::string>(*s) : std::nullopt; }

PlayerRecord read_fields(std::string_view text, LocalTime now) {
    const Fields f(text);
    PlayerRecord p;
    p.position = place(f, "position");
    tolerant("rotation", [&] {
        const auto at = f.xy("rotation");
        if (!at) return;
        std::array<float, 2> rotation{};
        for (size_t i = 0; i < 2; i++) {
            const auto v = parse_float((*at)[i]);
            if (!v) throw Error("For input string: \"" + std::string((*at)[i]) + "\"");
            rotation[i] = *v;
        }
        p.rotation = rotation;
    });
    if (const auto health = f.decimal("health")) p.health = parse_float(*health).value_or(p.health);
    p.flight = f.flag("flightEnabled", false);
    p.flying = f.flag("isFlying", false);
    p.spectator = f.flag("spectator", false);
    const auto whole = [&](const char* key, int32_t& v) {
        tolerant(key, [&] { v = f.whole(key, v); });
    };
    whole("gameMode", p.game_mode);
    whole("selectedHotbarSlot", p.hotbar);
    p.saved = now;
    tolerant("lastSaved", [&] { p.saved = LocalTime::read(f.need_text("lastSaved")); });
    p.world = some(f.text("worldName"));
    p.secret = some(f.text("clientSecret"));
    std::optional<Json> tree;
    const auto json = [&]() -> const Json& {
        if (!tree) tree = Json::parse_first(text);
        return *tree;
    };
    if (f.mentions("appearance")) {
        tolerant("appearance", [&] {
            if (const Json& look = json()["appearance"]; look.is_object()) p.look = jackson(look);
        });
    }
    if (f.mentions("vehicle")) p.vehicle = place(f, "vehicle");

    const auto slots = f.list("inventory");
    if (!slots) throw Error("inventory array is missing");
    p.slots = stacks_of(*slots, p.slots.size());
    if (const auto worn = f.list("equipment")) p.worn = stacks_of(*worn, p.worn.size());

    p.character = some(f.text("characterClass"));
    whole("remainingCp", p.cp);
    whole("remainingSp", p.sp);
    whole("remainingFp", p.fp);
    if (const auto order = f.list("classInvestmentOrder")) {
        p.class_order.emplace();
        each_quoted(*order, false, [&](std::string_view name) { p.class_order->emplace_back(name); });
    }
    tolerant("spentAbilityCp", [&] { p.ability_cp = counts_of(f, "spentAbilityCp"); });
    tolerant("skillLevels", [&] { p.skills = counts_of(f, "skillLevels"); });
    each_quoted(f.list("acquiredFeats").value_or(""), false, [&](std::string_view name) { p.feats.emplace(name); });
    read_scores(f, p.scores);
    whole("remainingAp", p.ap);
    whole("level", p.level);
    p.level = std::max(1, p.level);
    whole("xp", p.xp);
    p.xp = std::max(0, p.xp);
    if (f.mentions("statistics")) read_statistics(f, p);
    if (f.mentions("discoveries")) read_discoveries(f, p);
    if (f.mentions("runes")) tolerant("runes", [&] { p.runes = runes_of(json()["runes"]); });
    p.blobs = Blobs::read(f.text("scriptData").value_or(""));
    return p;
}

// ---- writing -------------------------------------------------------------------------------------------------------------------------------------

std::string in_quotes(std::string_view s) {
    std::string out = "\"";
    escape(out, s);
    return out += '"';
}

void write_stacks(std::string& out, const char* field, const std::vector<SavedStack>& stacks) {
    out += std::string("  \"") + field + "\": [\n";
    for (size_t i = 0; i < stacks.size(); i++) {
        const SavedStack& s = stacks[i];
        out += "    {\"id\": " + std::to_string(s.item) + ", \"count\": " + std::to_string(s.count);
        if (s.state) out += ", \"state\": " + in_quotes(*s.state);
        out += i + 1 < stacks.size() ? "},\n" : "}\n";
    }
    out += "  ],\n";
}

// `write` puts one of `all` into the text; between them comes a comma.
template <class All, class Write>
void write_all(std::string& out, const All& all, const Write& write) {
    bool first = true;
    for (const auto& one : all) {
        if (!std::exchange(first, false)) out += ", ";
        write(one);
    }
}

}  // namespace

std::optional<std::string> look_of(std::string_view json) {
    try {
        const Json look = Json::parse_first(json);
        return look.is_object() ? std::optional(jackson(look)) : std::nullopt;
    } catch (const Error&) {
        return std::nullopt;
    }
}

std::optional<std::string> saved_look(std::string_view bytes) {
    try {
        const Json file = Json::parse_first(repaired(bytes));
        const Json& look = file["appearance"];
        return look.is_object() ? std::optional(jackson(look)) : std::nullopt;
    } catch (const Error&) {
        return std::nullopt;
    }
}

PlayerRecord PlayerRecord::read(std::string_view bytes, LocalTime now) {
    const std::string text = repaired(bytes);
    try {
        return read_fields(text, now);
    } catch (const Error& e) {
        throw Error(std::string("Failed to deserialize PlayerData: ") + e.what());
    }
}

std::string PlayerRecord::text() const {
    std::string out = "{\n";
    const auto line = [&](const char* key, const std::string& value) { out.append("  \"").append(key).append("\": ").append(value).append(",\n"); };
    const auto whole = [&](const char* key, int64_t value) { line(key, std::to_string(value)); };
    const auto flag = [&](const char* key, bool value) { line(key, value ? "true" : "false"); };

    out += "  \"position\": {\n    \"x\": " + number(position[0]) + ",\n    \"y\": " + number(position[1]) + ",\n    \"z\": " + number(position[2]) + "\n  },\n";
    out += "  \"rotation\": {\n    \"x\": " + number(rotation[0]) + ",\n    \"y\": " + number(rotation[1]) + "\n  },\n";
    line("health", number(health));
    flag("flightEnabled", flight);
    flag("isFlying", flying);
    flag("spectator", spectator);
    whole("gameMode", game_mode);
    whole("selectedHotbarSlot", hotbar);
    if (world) line("worldName", in_quotes(*world));
    if (secret) line("clientSecret", in_quotes(*secret));
    if (const auto object = look ? look_of(*look) : std::nullopt) line("appearance", *object);
    if (vehicle) line("vehicle", "{\"x\": " + number((*vehicle)[0]) + ", \"y\": " + number((*vehicle)[1]) + ", \"z\": " + number((*vehicle)[2]) + "}");
    line("lastSaved", in_quotes(saved.text()));
    write_stacks(out, "inventory", slots);
    write_stacks(out, "equipment", worn);

    line("characterClass", character ? in_quotes(*character) : "null");
    const auto names = [&](const char* before, const auto& all, const char* after) {
        out += before;
        write_all(out, all, [&](const std::string& name) { out += in_quotes(name); });
        out += after;
    };
    const auto counts = [&](const char* key, const Counts<int32_t>& all) {
        out.append("  \"").append(key).append("\": {");
        write_all(out, all, [&](const auto& e) { out += in_quotes(e.first) + ": " + std::to_string(e.second); });
        out += "},\n";
    };
    if (class_order) names("  \"classInvestmentOrder\": [", *class_order, "],\n");
    whole("remainingCp", cp);
    whole("remainingSp", sp);
    whole("remainingFp", fp);
    counts("spentAbilityCp", ability_cp);
    counts("skillLevels", skills);
    names("  \"acquiredFeats\": [", feats, "],\n");
    out += "  \"abilityScores\": [";
    write_all(out, scores, [&](int32_t score) { out += std::to_string(score); });
    out += "],\n";
    whole("remainingAp", ap);
    whole("level", level);
    whole("xp", xp);

    out += "  \"statistics\": {\n";
    const auto statistic = [&](const char* key, const std::string& value) { out.append("    \"").append(key).append("\": ").append(value).append(",\n"); };
    statistic("entitiesKilled", std::to_string(entities_killed));
    statistic("damageDealt", number(damage_dealt));
    statistic("totalDistance", number(distance));
    statistic("distanceWalked", number(walked));
    statistic("distanceSprinted", number(sprinted));
    statistic("distanceInAir", number(in_air));
    statistic("timeInAir", number(seconds_in_air));
    // Before the kills: these are read up to the first brace that closes.
    statistic("timeFishing", number(seconds_fishing));
    statistic("bassCaught", std::to_string(bass_caught));
    statistic("itemsCrafted", std::to_string(items_crafted));
    out += "    \"killsByEntityType\": {";
    write_all(out, kills, [&](const auto& e) { out += '"' + e.first + "\": " + std::to_string(e.second); });
    out += "}\n  },\n";

    out += "  \"discoveries\": {\n    \"variantsSeen\": {";
    write_all(out, variants, [&](const auto& e) { names(('"' + e.first + "\": [").c_str(), e.second, "]"); });
    out += "},\n";
    names("    \"weaknessesDiscovered\": [", weaknesses, "]\n  },\n");

    line("runes", text_of(runes));
    if (!blobs.empty()) line("scriptData", in_quotes(blobs.text()));
    out.erase(out.size() - 2);
    return out += "\n}";
}

}  // namespace stonebreak::saves
