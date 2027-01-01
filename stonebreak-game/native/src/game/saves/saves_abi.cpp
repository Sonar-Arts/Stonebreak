// stonebreak/saves.h
#include "game/abi.hpp"
#include "game/handle.hpp"
#include "game/saves/files.hpp"
#include "game/saves/player_names.hpp"
#include "game/saves/records.hpp"
#include "game/saves/regions.hpp"
#include "game/saves/save_points.hpp"
#include "game/saves/world_files.hpp"

#include <algorithm>
#include <memory>

using namespace stonebreak;
using namespace stonebreak::saves;
using abi::give;
using abi::guard;
using abi::need;

struct sbg_saving {
    SavePoints points;
};

namespace {

// ---- what the host gives ---------------------------------------------------------------------------------------------------------------------------

std::string_view view(const void* bytes, int64_t size) {
    if (size < 0 || (bytes == nullptr && size > 0)) throw Error("no bytes");
    return {static_cast<const char*>(bytes), static_cast<size_t>(size)};
}
std::string text(const sbg_saved_text& t) { return t.data == nullptr ? std::string() : std::string(view(t.data, t.size)); }
std::optional<std::string> maybe(const sbg_saved_text& t) { return t.data == nullptr ? std::nullopt : std::optional(text(t)); }
LocalTime time(const sbg_saved_time& t) { return {t.second, t.nano}; }

template <class T>
std::span<const T> row(const T* from, int32_t count, const char* what) {
    if (count < 0 || (from == nullptr && count > 0)) throw Error(std::string("no ") + what);
    return {from, static_cast<size_t>(count)};
}

template <class T>
Counts<T> counts(const sbg_saved_count* from, int32_t count) {
    Counts<T> out;
    for (const auto& c : row(from, count, "counts")) out.insert_or_assign(text(c.name), static_cast<T>(c.count));
    return out;
}
Names names(const sbg_saved_text* from, int32_t count) {
    Names out;
    for (const auto& n : row(from, count, "names")) out.insert(text(n));
    return out;
}
std::vector<SavedStack> stacks(const sbg_saved_stack* from, int32_t count) {
    std::vector<SavedStack> out;
    for (const auto& s : row(from, count, "slots")) out.push_back({s.item, s.count, maybe(s.state)});
    return out;
}

WorldRecord record(const sbg_saved_world& w) {
    WorldRecord r;
    r.seed = w.seed;
    r.name = text(w.name);
    std::copy_n(w.spawn, 3, r.spawn.begin());
    r.explicit_spawn = w.explicit_spawn != 0;
    r.created = time(w.created);
    r.last_played = time(w.last_played);
    r.played_ms = w.played_ms;
    r.ticks = w.ticks;
    r.cheats = w.cheats != 0;
    r.pvp = w.pvp != 0;
    r.weather_seconds = w.weather_seconds;
    r.weather = w.weather;
    const auto zones = row(w.zones, w.zone_count, "zones");
    r.zones.assign(zones.begin(), zones.end());
    r.supercells = text(w.supercells);
    r.format = w.format;
    r.generator = w.generator;
    r.terrain_scale = w.terrain_scale;
    r.climate = w.climate;
    r.height_curve = w.height_curve;
    r.features = w.features;
    r.standard_shape = w.standard_shape;
    r.model = text(w.model);
    r.model_id = text(w.model_id);
    r.min_y = w.min_y;
    r.max_y = w.max_y;
    r.cube_edge = w.cube_edge;
    r.blobs = Blobs::read(text(w.blobs));
    return r;
}

PlayerRecord record(const sbg_saved_player& p) {
    PlayerRecord r;
    std::copy_n(p.position, 3, r.position.begin());
    std::copy_n(p.rotation, 2, r.rotation.begin());
    r.health = p.health;
    r.flight = p.flight != 0;
    r.flying = p.flying != 0;
    r.spectator = p.spectator != 0;
    r.game_mode = p.game_mode;
    r.hotbar = p.hotbar;
    r.saved = time(p.saved);
    r.world = maybe(p.world);
    r.secret = maybe(p.secret);
    r.look = maybe(p.look);
    if (p.seated != 0) r.vehicle = {p.vehicle[0], p.vehicle[1], p.vehicle[2]};
    r.slots = stacks(p.slots, p.slot_count);
    r.worn = stacks(p.worn, p.worn_count);
    r.character = maybe(p.character);
    if (p.class_order_count != SBG_NONE) {
        r.class_order.emplace();
        for (const auto& n : row(p.class_order, p.class_order_count, "class order")) r.class_order->push_back(text(n));
    }
    r.cp = p.cp;
    r.sp = p.sp;
    r.fp = p.fp;
    r.ap = p.ap;
    r.level = p.level;
    r.xp = p.xp;
    std::copy_n(p.scores, 6, r.scores.begin());
    r.ability_cp = counts<int32_t>(p.ability_cp, p.ability_cp_count);
    r.skills = counts<int32_t>(p.skills, p.skill_count);
    r.feats = names(p.feats, p.feat_count);
    r.entities_killed = p.entities_killed;
    r.damage_dealt = p.damage_dealt;
    r.distance = p.distance;
    r.walked = p.walked;
    r.sprinted = p.sprinted;
    r.in_air = p.in_air;
    r.seconds_in_air = p.seconds_in_air;
    r.seconds_fishing = p.seconds_fishing;
    r.bass_caught = p.bass_caught;
    r.items_crafted = p.items_crafted;
    r.kills = counts<int64_t>(p.kills, p.kill_count);
    for (const auto& v : row(p.variants, p.variant_count, "variants")) r.variants.insert_or_assign(text(v.of), names(v.names, v.count));
    r.weaknesses = names(p.weaknesses, p.weakness_count);
    std::copy_n(p.fresh, SBG_RUNES, r.runes.fresh.begin());
    std::copy_n(p.stable, SBG_RUNES, r.runes.stable.begin());
    r.runes.slots.clear();
    for (const auto& s : row(p.spells, p.spell_count, "spells")) {
        if (s.size < 0 || s.size > SBG_SPELL_RUNES) throw Error("a spelling of " + std::to_string(s.size) + " runes");
        r.runes.slots.push_back({{s.runes, s.runes + s.size}, {s.origins, s.origins + s.size}});
    }
    r.runes.last_rest = p.last_rest;
    r.runes.cantrip = p.cantrip;
    r.blobs = Blobs::read(text(p.blobs));
    return r;
}

EntityRecord record(const sbg_saved_entity& e) {
    EntityRecord r;
    r.type = e.type;
    r.alive = e.alive != 0;
    std::copy_n(e.position, 3, r.position.begin());
    std::copy_n(e.velocity, 3, r.velocity.begin());
    std::copy_n(e.rotation, 3, r.rotation.begin());
    r.health = e.health;
    r.most_health = e.most_health;
    r.age = e.age;
    for (const auto& v : row(e.values, e.value_count, "values")) r.values.insert_or_assign(text(v.name), SavedValue{v.kind, v.whole, v.real, text(v.text)});
    r.blobs = Blobs::read(text(e.blobs));
    return r;
}

// ---- what the host gets: a struct whose texts and rows belong to the object behind it ----------------------------------------------------------------

sbg_saved_text plain(const std::string& s) { return {s.c_str(), static_cast<int64_t>(s.size())}; }
sbg_saved_text plain(const std::optional<std::string>& s) { return s ? plain(*s) : sbg_saved_text{nullptr, 0}; }
sbg_saved_time plain(const LocalTime& t) { return {t.second, t.nano}; }

template <class T>
int32_t size_of(const T& all) {
    return static_cast<int32_t>(all.size());
}

// The text of blobs, or none.
struct KeptText {
    std::string text;
    explicit KeptText(const Blobs& b) : text(b.text()) {}
    sbg_saved_text plain() const { return text.empty() ? sbg_saved_text{nullptr, 0} : ::plain(text); }
};

struct GivenWorld : sbg_saved_world {
    WorldRecord record;
    KeptText kept;

    explicit GivenWorld(WorldRecord from) : sbg_saved_world{}, record(std::move(from)), kept(record.blobs) {
        const WorldRecord& r = record;
        seed = r.seed;
        name = plain(r.name);
        std::copy(r.spawn.begin(), r.spawn.end(), spawn);
        explicit_spawn = r.explicit_spawn;
        cheats = r.cheats;
        pvp = r.pvp;
        format = r.format;
        created = plain(r.created);
        last_played = plain(r.last_played);
        played_ms = r.played_ms;
        ticks = r.ticks;
        weather_seconds = r.weather_seconds;
        zones = r.zones.data();
        zone_count = size_of(r.zones);
        supercells = plain(r.supercells);
        weather = r.weather;
        generator = r.generator;
        terrain_scale = r.terrain_scale;
        climate = r.climate;
        height_curve = r.height_curve;
        features = r.features;
        standard_shape = r.standard_shape;
        model = plain(r.model);
        model_id = plain(r.model_id);
        min_y = r.min_y;
        max_y = r.max_y;
        cube_edge = r.cube_edge;
        blobs = kept.plain();
    }
    GivenWorld(const GivenWorld&) = delete;
    GivenWorld& operator=(const GivenWorld&) = delete;
};

struct GivenPlayer : sbg_saved_player {
    PlayerRecord record;
    KeptText kept;
    std::vector<sbg_saved_stack> slots_row, worn_row;
    std::vector<sbg_saved_text> order_row, feats_row, weaknesses_row;
    std::vector<sbg_saved_count> cp_row, skills_row, kills_row;
    std::vector<std::vector<sbg_saved_text>> seen_rows;
    std::vector<sbg_saved_names> variants_row;
    std::vector<sbg_saved_spell> spells_row;

    explicit GivenPlayer(PlayerRecord from) : sbg_saved_player{}, record(std::move(from)), kept(record.blobs) {
        const PlayerRecord& r = record;
        std::copy(r.position.begin(), r.position.end(), position);
        std::copy(r.rotation.begin(), r.rotation.end(), rotation);
        health = r.health;
        flight = r.flight;
        flying = r.flying;
        spectator = r.spectator;
        game_mode = r.game_mode;
        hotbar = r.hotbar;
        seated = r.vehicle ? 1 : 0;
        if (r.vehicle) std::copy(r.vehicle->begin(), r.vehicle->end(), vehicle);
        saved = plain(r.saved);
        world = plain(r.world);
        secret = plain(r.secret);
        look = plain(r.look);
        slots = stacks(r.slots, slots_row);
        slot_count = size_of(slots_row);
        worn = stacks(r.worn, worn_row);
        worn_count = size_of(worn_row);
        character = plain(r.character);
        class_order_count = SBG_NONE;
        if (r.class_order) {
            class_order = texts(*r.class_order, order_row);
            class_order_count = size_of(order_row);
        }
        cp = r.cp;
        sp = r.sp;
        fp = r.fp;
        ap = r.ap;
        level = r.level;
        xp = r.xp;
        std::copy(r.scores.begin(), r.scores.end(), scores);
        ability_cp = numbers(r.ability_cp, cp_row);
        ability_cp_count = size_of(cp_row);
        skills = numbers(r.skills, skills_row);
        skill_count = size_of(skills_row);
        feats = texts(r.feats, feats_row);
        feat_count = size_of(feats_row);
        entities_killed = r.entities_killed;
        damage_dealt = r.damage_dealt;
        distance = r.distance;
        walked = r.walked;
        sprinted = r.sprinted;
        in_air = r.in_air;
        seconds_in_air = r.seconds_in_air;
        seconds_fishing = r.seconds_fishing;
        bass_caught = r.bass_caught;
        items_crafted = r.items_crafted;
        kills = numbers(r.kills, kills_row);
        kill_count = size_of(kills_row);
        seen_rows.resize(r.variants.size());
        for (const auto& [of, seen] : r.variants) {
            auto& row = seen_rows[variants_row.size()];
            const sbg_saved_text* first = texts(seen, row);
            variants_row.push_back({plain(of), first, size_of(row)});
        }
        variants = variants_row.data();
        variant_count = size_of(variants_row);
        weaknesses = texts(r.weaknesses, weaknesses_row);
        weakness_count = size_of(weaknesses_row);
        std::copy(r.runes.fresh.begin(), r.runes.fresh.end(), fresh);
        std::copy(r.runes.stable.begin(), r.runes.stable.end(), stable);
        for (const SavedSpell& s : r.runes.slots) {
            sbg_saved_spell one{};
            one.size = size_of(s.runes);
            std::copy(s.runes.begin(), s.runes.end(), one.runes);
            std::copy(s.origins.begin(), s.origins.end(), one.origins);
            spells_row.push_back(one);
        }
        spells = spells_row.data();
        spell_count = size_of(spells_row);
        cantrip = r.runes.cantrip;
        last_rest = r.runes.last_rest;
        blobs = kept.plain();
    }
    GivenPlayer(const GivenPlayer&) = delete;
    GivenPlayer& operator=(const GivenPlayer&) = delete;

private:
    static const sbg_saved_stack* stacks(const std::vector<SavedStack>& from, std::vector<sbg_saved_stack>& row) {
        for (const SavedStack& s : from) row.push_back({s.item, s.count, plain(s.state)});
        return row.data();
    }
    template <class All>
    static const sbg_saved_text* texts(const All& from, std::vector<sbg_saved_text>& row) {
        for (const std::string& s : from) row.push_back(plain(s));
        return row.data();
    }
    template <class T>
    static const sbg_saved_count* numbers(const Counts<T>& from, std::vector<sbg_saved_count>& row) {
        for (const auto& [name, count] : from) row.push_back({plain(name), count});
        return row.data();
    }
};

struct GivenEntities : sbg_saved_entities {
    std::vector<EntityRecord> records;
    std::vector<KeptText> kept;
    std::vector<std::vector<sbg_saved_value>> values;
    std::vector<sbg_saved_entity> row;

    explicit GivenEntities(std::vector<EntityRecord> from) : sbg_saved_entities{}, records(std::move(from)) {
        values.resize(records.size());
        for (const EntityRecord& r : records) kept.emplace_back(r.blobs);
        for (size_t i = 0; i < records.size(); i++) {
            const EntityRecord& r = records[i];
            for (const auto& [name, v] : r.values) values[i].push_back({plain(name), v.kind, v.whole, v.real, plain(v.text)});
            sbg_saved_entity e{};
            e.type = r.type;
            e.alive = r.alive;
            std::copy(r.position.begin(), r.position.end(), e.position);
            std::copy(r.velocity.begin(), r.velocity.end(), e.velocity);
            std::copy(r.rotation.begin(), r.rotation.end(), e.rotation);
            e.health = r.health;
            e.most_health = r.most_health;
            e.age = r.age;
            e.value_count = size_of(values[i]);
            e.values = values[i].data();
            e.blobs = kept[i].plain();
            row.push_back(e);
        }
        all = row.data();
        count = size_of(row);
    }
    GivenEntities(const GivenEntities&) = delete;
    GivenEntities& operator=(const GivenEntities&) = delete;
};

struct GivenOpened : sbg_opened_world {
    Opened opened;
    std::optional<GivenWorld> given_world;
    std::optional<GivenPlayer> given_player;

    explicit GivenOpened(Opened from) : sbg_opened_world{}, opened(std::move(from)) {
        outcome = opened.outcome;
        if (opened.world) world = &given_world.emplace(std::move(*opened.world));
        if (opened.player) player = &given_player.emplace(std::move(*opened.player));
        error = plain(opened.error);
        world_notice = plain(opened.world_notice);
        player_notice = plain(opened.player_notice);
    }
    GivenOpened(const GivenOpened&) = delete;
    GivenOpened& operator=(const GivenOpened&) = delete;
};

struct GivenFile : sbg_saved_file {
    std::string content;
    explicit GivenFile(std::string from) : sbg_saved_file{}, content(std::move(from)) {
        bytes = reinterpret_cast<const uint8_t*>(content.data());
        size = static_cast<int64_t>(content.size());
    }
    GivenFile(const GivenFile&) = delete;
    GivenFile& operator=(const GivenFile&) = delete;
};

struct GivenRegion : sbg_region {
    Region region;
    std::vector<int64_t> places;
    explicit GivenRegion(Region from) : sbg_region{}, region(std::move(from)) {
        kind = region.kind;
        cube_edge = region.cube_edge;
        region_edge = region.region_edge;
        count = size_of(region.present);
        generation = region.generation;
        x = region.x;
        y = region.y;
        z = region.z;
        stored = region.stored;
        raw = region.raw;
        present = region.present.data();
        if (kind == SBG_REGION_CUBES) {
            places = region.cubes();
            cubes = places.data();
        }
        both = region.both;
    }
    GivenRegion(const GivenRegion&) = delete;
    GivenRegion& operator=(const GivenRegion&) = delete;
};

struct GivenReport : sbg_store_report {
    StoreReport report;
    std::vector<sbg_saved_text> row;
    explicit GivenReport(StoreReport from) : sbg_store_report{}, report(std::move(from)) {
        files = report.files;
        cube_files = report.cube_files;
        column_files = report.column_files;
        block_states = report.block_states;
        cubes = report.cubes;
        columns = report.columns;
        stored = report.stored;
        raw = report.raw;
        for (const std::string& p : report.problems) row.push_back(plain(p));
        problems = row.data();
        problem_count = size_of(row);
    }
    GivenReport(const GivenReport&) = delete;
    GivenReport& operator=(const GivenReport&) = delete;
};

// ---- the rest ----------------------------------------------------------------------------------------------------------------------------------------

int32_t most_of(int32_t of) {
    switch (of) {
        case SBG_BLOBS_WORLD: return SBG_WORLD_BLOBS_MOST;
        case SBG_BLOBS_PLAYER: return SBG_PLAYER_BLOBS_MOST;
        case SBG_BLOBS_ENTITY: return SBG_ENTITY_BLOBS_MOST;
        default: throw Error("script data of nothing: " + std::to_string(of));
    }
}

WorldFiles files_of(const char* folder) {
    if (folder == nullptr || *folder == '\0') throw Error("no folder");
    return WorldFiles(path_of(folder));
}
std::filesystem::path path(const char* p) {
    if (p == nullptr || *p == '\0') throw Error("no path");
    return path_of(p);
}

static_assert(sizeof(char16_t) == sizeof(uint16_t));
WorldFiles::Name player(const uint16_t* name, int32_t units) {
    if (name == nullptr) return std::nullopt;
    if (units < 0) throw Error("no name");
    return std::u16string_view(reinterpret_cast<const char16_t*>(name), static_cast<size_t>(units));
}

template <class Body>
auto with(sbg_saving* saving, const Body& body) {
    return guard(SBG_ERROR, [&] { return static_cast<int32_t>(body(need(saving, "saving").points)); });
}

}  // namespace

// ---- records ---------------------------------------------------------------------------------------------------------------------------------------

const sbg_saved_world* sbg_saved_world_read(const void* bytes, int64_t size) {
    return guard(nullptr, [&]() -> const sbg_saved_world* { return new GivenWorld(WorldRecord::read(view(bytes, size))); });
}
void sbg_saved_world_drop(const sbg_saved_world* world) { delete static_cast<const GivenWorld*>(world); }
int32_t sbg_saved_world_text(const sbg_saved_world* world, char* out, int32_t cap) {
    return guard(SBG_ERROR, [&] { return give(std::string_view(record(need(world, "world")).text()), out, cap); });
}

const sbg_saved_player* sbg_saved_player_read(const void* bytes, int64_t size, const sbg_saved_time* now) {
    return guard(nullptr, [&]() -> const sbg_saved_player* { return new GivenPlayer(PlayerRecord::read(view(bytes, size), time(need(now, "time")))); });
}
void sbg_saved_player_drop(const sbg_saved_player* player) { delete static_cast<const GivenPlayer*>(player); }
int32_t sbg_saved_player_text(const sbg_saved_player* player, char* out, int32_t cap) {
    return guard(SBG_ERROR, [&] { return give(std::string_view(record(need(player, "player")).text()), out, cap); });
}
int32_t sbg_saved_look(const void* bytes, int64_t size, char* out, int32_t cap) {
    return guard(SBG_ERROR, [&] { return give(saved_look(view(bytes, size)), out, cap); });
}

int32_t sbg_saved_entities_text(const sbg_saved_entity* all, int32_t count, char* out, int32_t cap) {
    return guard(SBG_ERROR, [&] {
        std::vector<EntityRecord> records;
        for (const auto& e : row(all, count, "entities")) records.push_back(record(e));
        return give(write_entities(records), out, cap);
    });
}
const sbg_saved_entities* sbg_saved_entities_read(sbg_content* content, const void* bytes, int64_t size) {
    return guard(nullptr, [&]() -> const sbg_saved_entities* { return new GivenEntities(read_entities(need(content, "content").content, view(bytes, size))); });
}
void sbg_saved_entities_drop(const sbg_saved_entities* entities) { delete static_cast<const GivenEntities*>(entities); }

const char* sbg_entity_type_name(int32_t type) {
    return guard(nullptr, [&]() -> const char* {
        const auto& all = entity_types();
        return type < 0 || type >= size_of(all) ? nullptr : all[static_cast<size_t>(type)].data();
    });
}

// ---- what scripts keep -----------------------------------------------------------------------------------------------------------------------------

int32_t sbg_blob_get(const char* blobs, const char* name, void* out, int32_t cap) {
    return guard(SBG_ERROR, [&] {
        const Blobs all = Blobs::read(abi::view(blobs));
        const std::string* found = all.find(abi::view(name));
        if (found == nullptr) return SBG_NONE + 0;
        if (out != nullptr && cap >= size_of(*found)) std::copy(found->begin(), found->end(), static_cast<char*>(out));
        return size_of(*found);
    });
}
int32_t sbg_blob_put(int32_t of, const char* blobs, const char* name, const void* data, int32_t size, char* out, int32_t cap) {
    return guard(SBG_ERROR, [&] {
        Blobs all = Blobs::read(abi::view(blobs));
        if (data == nullptr) {
            all.remove(abi::view(name));
        } else {
            all.put(abi::view(name), std::string(view(data, size)));
        }
        if (all.empty()) return SBG_NONE + 0;
        const std::string text = all.text();
        if (data != nullptr && size_of(text) > most_of(of)) throw Error("script data '" + std::string(abi::view(name)) + "' does not fit: " + std::to_string(text.size()) + " bytes of text");
        return give(std::string_view(text), out, cap);
    });
}
int32_t sbg_blob_name(const char* blobs, int32_t index, char* out, int32_t cap) {
    return guard(SBG_ERROR, [&] {
        const Blobs all = Blobs::read(abi::view(blobs));
        if (index < 0 || index >= size_of(all.all())) return SBG_NONE + 0;
        return give(std::string_view(std::next(all.all().begin(), index)->first), out, cap);
    });
}

// ---- names and folders -----------------------------------------------------------------------------------------------------------------------------

int32_t sbg_save_folder(int32_t which, const char* instead, const char* home, char* out, int32_t cap) {
    return guard(SBG_ERROR, [&] {
        const auto of = home == nullptr ? std::nullopt : std::optional<std::string>(home);
        return give(std::string_view(utf8_of(save_folder(which, abi::view(instead), of))), out, cap);
    });
}
int32_t sbg_player_file(const uint16_t* name, int32_t units, char* out, int32_t cap) {
    return guard(SBG_ERROR, [&] { return give(std::string_view(file_of_player(player(name, units).value_or(u""))), out, cap); });
}
int32_t sbg_player_file_before(const uint16_t* name, int32_t units, char* out, int32_t cap) {
    return guard(SBG_ERROR, [&] { return give(std::string_view(old_file_of_player(player(name, units))), out, cap); });
}
int32_t sbg_player_of_file(const char* file, uint16_t* out, int32_t cap) {
    return guard(SBG_ERROR, [&] {
        const std::u16string name = decoded_name(abi::view(file));
        if (out != nullptr) std::copy_n(name.begin(), std::min(size_of(name), std::max(0, cap)), out);
        return size_of(name);
    });
}

// ---- files -----------------------------------------------------------------------------------------------------------------------------------------

int32_t sbg_file_replace(const char* file, const void* bytes, int64_t size, int32_t durable) {
    return guard(SBG_ERROR, [&] {
        replace_file(path(file), view(bytes, size), durable != 0);
        return SBG_OK;
    });
}
int32_t sbg_world_save(const char* folder, const sbg_saved_world* world) {
    return guard(SBG_ERROR, [&] {
        files_of(folder).write(record(need(world, "world")));
        return SBG_OK;
    });
}
int32_t sbg_player_save(const char* folder, const sbg_saved_player* player) {
    return guard(SBG_ERROR, [&] {
        files_of(folder).write(record(need(player, "player")));
        return SBG_OK;
    });
}
int32_t sbg_world_refusal(int32_t format, int64_t min_y, int64_t max_y, int32_t cube_edge, const char* folder, char* out, int32_t cap) {
    return guard(SBG_ERROR, [&] { return give(refusal(format, min_y, max_y, cube_edge, std::string(abi::view(folder))), out, cap); });
}
const sbg_opened_world* sbg_world_open(const char* folder, const sbg_saved_time* now) {
    return guard(nullptr, [&]() -> const sbg_opened_world* { return new GivenOpened(files_of(folder).open(time(need(now, "time")))); });
}
void sbg_opened_world_drop(const sbg_opened_world* opened) { delete static_cast<const GivenOpened*>(opened); }

int32_t sbg_player_file_save(const char* folder, const uint16_t* name, int32_t units, const void* bytes, int64_t size) {
    return guard(SBG_ERROR, [&] {
        files_of(folder).write_player(player(name, units), view(bytes, size));
        return SBG_OK;
    });
}
int32_t sbg_player_file_load(const char* folder, const uint16_t* name, int32_t units, const sbg_saved_file** out) {
    return guard(SBG_ERROR, [&] {
        auto& to = need(out, "place for the file");
        to = nullptr;
        auto bytes = files_of(folder).read_player(player(name, units));
        if (!bytes) return 0;
        to = new GivenFile(std::move(*bytes));
        return 1;
    });
}
void sbg_saved_file_drop(const sbg_saved_file* file) { delete static_cast<const GivenFile*>(file); }
int32_t sbg_player_file_set_aside(const char* folder, const uint16_t* name, int32_t units, char* out, int32_t cap) {
    return guard(SBG_ERROR, [&] {
        if (out == nullptr || cap < 1024) throw Error("no room for the file's name");
        return give(std::string_view(utf8_of(files_of(folder).set_player_aside(player(name, units)))), out, cap);
    });
}

// ---- the files of the cubes -----------------------------------------------------------------------------------------------------------------------

const sbg_region* sbg_region_read(const char* file) {
    return guard(nullptr, [&]() -> const sbg_region* { return new GivenRegion(Region::read(path(file))); });
}
void sbg_region_drop(const sbg_region* region) { delete static_cast<const GivenRegion*>(region); }
int32_t sbg_region_files(const char* cubes, char* out, int32_t cap) {
    return guard(SBG_ERROR, [&] {
        std::string names;
        for (const auto& file : region_files(path(cubes))) names += utf8_of(file.filename()) + '/';
        return give(std::string_view(names), out, cap);
    });
}
int64_t sbg_region_cube_count(const char* cubes) {
    return guard(0, [&] { return cube_count(path(cubes)); });
}
const sbg_store_report* sbg_store_check(const char* folder) {
    return guard(nullptr, [&]() -> const sbg_store_report* { return new GivenReport(check_store(path(folder))); });
}
void sbg_store_report_drop(const sbg_store_report* report) { delete static_cast<const GivenReport*>(report); }
int32_t sbg_cube_bytes_check(sbg_content* content, const void* bytes, int64_t size, char* out, int32_t cap) {
    return guard(SBG_ERROR, [&] { return give(check_cube_bytes(need(content, "content").content, view(bytes, size)), out, cap); });
}

// ---- when a world is saved ----------------------------------------------------------------------------------------------------------------------

sbg_saving* sbg_saving_create(int64_t now_ms) {
    return guard(nullptr, [&] { return new sbg_saving{SavePoints(now_ms)}; });
}
void sbg_saving_destroy(sbg_saving* saving) { delete saving; }
int32_t sbg_saving_begin(sbg_saving* saving, int32_t kind, int32_t there) {
    return with(saving, [&](SavePoints& p) { return p.begin(kind, there); });
}
void sbg_saving_auto_end(sbg_saving* saving) {
    with(saving, [](SavePoints& p) { return p.auto_end(), 0; });
}
int32_t sbg_saving_auto_runs(sbg_saving* saving) {
    return with(saving, [](SavePoints& p) { return p.auto_runs(); });
}
int64_t sbg_saving_played(sbg_saving* saving, int64_t now_ms) {
    return guard(0, [&] { return need(saving, "saving").points.played(now_ms); });
}
void sbg_saving_suspend(sbg_saving* saving) {
    with(saving, [](SavePoints& p) { return p.suspend(), 0; });
}
void sbg_saving_resume(sbg_saving* saving, int64_t now_ms) {
    with(saving, [&](SavePoints& p) { return p.resume(now_ms), 0; });
}
int32_t sbg_saving_suspended(sbg_saving* saving) {
    return with(saving, [](SavePoints& p) { return p.suspended(); });
}
int32_t sbg_saving_close(sbg_saving* saving) {
    return with(saving, [](SavePoints& p) { return p.close(); });
}
int32_t sbg_saving_closed(sbg_saving* saving) {
    return with(saving, [](SavePoints& p) { return p.closed(); });
}
