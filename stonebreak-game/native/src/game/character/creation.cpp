// The record a new character goes to the server with, and comes back in. The server reads it as a save (saves/player_record.cpp), so the names are a
// save's where both have one.
#include "game/character/character.hpp"

#include "game/java.hpp"
#include "game/json.hpp"
#include "game/saves/fields.hpp"
#include "game/saves/text.hpp"

namespace stonebreak::character {

namespace {

void quote(std::string& out, std::string_view text) {
    out += '"';
    for (const char c : text) {
        if (c == '\\' || c == '"') out += '\\';
        out += c;
    }
    out += '"';
}

template <class Each>
void list(std::string& out, const char* name, char open, char close, const Each& each) {
    out.append(",\"").append(name).append("\":") += open;
    bool first = true;
    each([&](auto&& write) {
        if (!first) out += ',';
        first = false;
        write();
    });
    out += close;
}

}  // namespace

std::string Character::creation() const {
    std::string out = "{\"background\":";
    quote(out, background_.value_or(""));
    out += ",\"characterClass\":";
    if (class_) {
        quote(out, *class_);
    } else {
        out += "null";
    }
    out += ",\"inventory\":[]";  // the server owns it, but no record is read without one
    list(out, "classOrder", '[', ']', [&](const auto& next) {
        for (const std::string& id : classes_) next([&] { quote(out, id); });
    });
    list(out, "abilityScores", '[', ']', [&](const auto& next) {
        for (const int32_t score : scores_) next([&] { out += std::to_string(score); });
    });
    const auto number = [&](const char* name, int32_t n) { out.append(",\"").append(name).append("\":").append(std::to_string(n)); };
    number("remainingAp", score_points_);
    number("remainingCp", talent_points_);
    number("remainingSp", skill_points_);
    number("remainingFp", feat_points_);
    const auto counts = [&](const char* name, const Counts& of) {
        list(out, name, '{', '}', [&](const auto& next) {
            of.each([&](const std::string& key, int32_t n) {
                next([&] {
                    quote(out, key);
                    out += ':' + std::to_string(n);
                });
            });
        });
    };
    counts("spentAbilityCp", ranks_);
    counts("skillLevels", skills_);
    list(out, "acquiredFeats", '[', ']', [&](const auto& next) {
        feats_.each([&](const std::string& id, char) { next([&] { quote(out, id); }); });
    });
    return out += '}';
}

// Level and xp are not in it. A number that does not fit throws, and what came before it stays, as it always did.
void Character::join(std::string_view json) {
    const std::string text = saves::repaired(json);
    const saves::Fields f(text);
    if (const auto id = f.any_text("background")) background_ = *id;
    ledger_++;
    if (const auto id = f.any_text("characterClass"); id && *id != "null") class_ = *id;
    if (const auto scores = f.filled_list("abilityScores")) {
        const auto parts = java::split(*scores, ',');
        if (parts.size() == scores_.size()) {
            for (size_t i = 0; i < parts.size(); i++) scores_[i] = java::parse_int(java::trim(parts[i])).value_or(10);
        }
    }
    const auto points = [&](const char* name, int32_t& to) {
        const int32_t n = f.whole(name, -1);
        if (n >= 0) to = n;
    };
    points("remainingAp", score_points_);
    points("remainingCp", talent_points_);
    points("remainingSp", skill_points_);
    points("remainingFp", feat_points_);
    const auto counts = [&](const char* name, Counts& to) {
        const auto object = f.object(name);
        if (!object) return;
        Counts read;
        saves::each_named(*object, [](std::string_view s) { return saves::digits_in(s, false); },
                          [&](std::string_view key, std::string_view n) { read.put(key, saves::to_int(n)); });
        to.clear();
        to.put_all(read);
    };
    counts("spentAbilityCp", ranks_);
    counts("skillLevels", skills_);
    if (const auto feats = f.list("acquiredFeats")) {
        Names read;
        saves::each_quoted(*feats, true, [&](std::string_view id) { read.put(id, 1); });
        feats_.clear();
        read.each([&](const std::string& id, char) { feats_.put(id, 1); });
    }
    classes_.clear();
    if (const auto order = f.list("classOrder")) {
        saves::each_quoted(*order, true, [&](std::string_view id) { classes_.emplace_back(id); });
    } else {
        classes_ = classes_by_ranks();
    }
    drop_ability_ranks();
    follow_first_class(class_);
    derive();
}

}  // namespace stonebreak::character
