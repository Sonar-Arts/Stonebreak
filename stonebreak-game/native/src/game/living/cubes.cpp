// Entities are kept with the cubes they stand in: saved with them, gone with them, and back with them.
//
// One over the top of all loaded cubes of its column is in air that is known and never loaded: it belongs to the highest cube under it, so a bird over a
// hill is saved and goes with the hill. One with no cube under it belongs to none: it stays, is not let live, and is not saved.
//
// A record that its host does not know what to make of (SBG_NONE) is no entity here. It stays with its cube, and each save has it again, byte for byte.
//
// The section "entities.gen" marks the cubes of a column that had its first animals, so that none come again.
#include "game/abi.hpp"
#include "game/java_math.hpp"
#include "game/living/entities.hpp"

#include <algorithm>
#include <optional>
#include <string>
#include <string_view>
#include <vector>

namespace stonebreak::living {

namespace {

constexpr std::string_view kSection = "entities";
constexpr std::string_view kBegun = "entities.gen";
constexpr std::string_view kBegunVersion{"\1", 1};

sbg_saved_text plain(const std::string& s) { return {s.data(), static_cast<int64_t>(s.size())}; }

// A record as a host reads it.
struct Given {
    sbg_saved_entity entity{};

    explicit Given(const saves::EntityRecord& r) : blobs_(r.blobs.text()) {
        for (const auto& [name, v] : r.values) values_.push_back({plain(name), v.kind, v.whole, v.real, plain(v.text)});
        entity.type = r.type;
        entity.alive = r.alive ? 1 : 0;
        std::copy(r.position.begin(), r.position.end(), entity.position);
        std::copy(r.velocity.begin(), r.velocity.end(), entity.velocity);
        std::copy(r.rotation.begin(), r.rotation.end(), entity.rotation);
        entity.health = r.health;
        entity.most_health = r.most_health;
        entity.age = r.age;
        entity.value_count = static_cast<int32_t>(values_.size());
        entity.values = values_.data();
        entity.blobs = plain(blobs_);
    }
    Given(const Given&) = delete;
    Given& operator=(const Given&) = delete;

private:
    std::vector<sbg_saved_value> values_;
    std::string blobs_;
};

std::optional<CubePos> owner(const World& world, const Vec3d& p) {
    CubePos c{java::floor_long(p.x) >> 5, std::min(java::floor_long(p.y) >> 5, (world.max_y() >> 5) - 1), java::floor_long(p.z) >> 5};
    for (; c.y >= world.min_y() >> 5; --c.y) {
        if (world.has_cube(c)) return c;
    }
    return std::nullopt;
}

}  // namespace

bool Entity::keep(saves::EntityRecord& to) {
    sbg_kept kept{to};
    return asked(host_.keep(host_.user, who_, &kept)) != SBG_NONE;
}

void Entity::restored(const saves::EntityRecord& from) {
    put({from.position[0], from.position[1], from.position[2]});
    s.age = from.age;
    blobs = from.blobs.text();
    if (s.type == SBG_DINGHY) return;  // it lies still, and its host has counted the hits it still takes
    s.vx = from.velocity[0];
    s.vy = from.velocity[1];
    s.vz = from.velocity[2];
    s.health = java::min(from.health, s.max_health);
    if (creature_) {
        s.pitch = from.rotation[0];
        s.yaw = from.rotation[1];
        s.roll = from.rotation[2];
        s.max_health = from.most_health;
    }
    s.alive = from.alive ? 1 : 0;
}

void Entities::index() {
    if (!by_cube_stale_) return;
    by_cube_.clear();
    if (const World* world = place_.world()) {
        for (const Ref& e : all(true)) {
            if (const auto c = owner(*world, e->at())) by_cube_[*c].push_back(e);
        }
    }
    by_cube_stale_ = false;
}

std::vector<Ref> Entities::of_cube(const CubePos& c) {
    const std::lock_guard lock(mutex_);
    index();
    const auto it = by_cube_.find(c);
    return it == by_cube_.end() ? List() : it->second;
}

void Entities::clear_cube(const CubePos& c) {
    const std::lock_guard lock(mutex_);
    tell_bodies(false);
    const ce_filter filter = {-1, 1 /* alive */, 4 /* shadows */, 0, 0};
    const double low[3] = {static_cast<double>(c.x << 5), static_cast<double>(c.y << 5), static_cast<double>(c.z << 5)};
    const double box[6] = {low[0], low[1], low[2], low[0] + 32, low[1] + 32, low[2] + 32};
    std::vector<ce_handle> found(by_slot_.size() + 1);
    const int32_t n = ce_query_box(world_.get(), box, &filter, found.data(), static_cast<int32_t>(found.size()));
    found.resize(static_cast<size_t>(std::max(n, 0)));
    for (const Ref& e : named(found)) {
        if (e->s.type != SBG_REMOTE_PLAYER) remove(*e);
    }
}

void Entities::installed(Cube& cube, const CubePos& c) {
    unknown_.erase(c);
    std::string bytes;
    if (!cube.section(kSection, bytes)) return;
    struct Saved {
        std::string_view text;
        std::optional<saves::EntityRecord> record;
    };
    std::vector<Saved> saved;
    try {
        for (const std::string_view text : saves::split_entities(bytes)) {
            saved.push_back({text, std::nullopt});
            try {
                saved.back().record = saves::EntityRecord::read(place_.world()->content(), text);
            } catch (const Error& e) {
                const std::string why = "Unreadable entity record " + std::to_string(saved.size() - 1) + ": " + e.what();
                if (!keep_unreadable) throw Error(why);
                log::warn(why + "; it is kept as it is");
            }
        }
    } catch (const Error& e) {
        log::warn("The entities of cube " + std::to_string(c.x) + " " + std::to_string(c.y) + " " + std::to_string(c.z) + " cannot be read and are dropped: " + e.what());
        cube.set_section(kSection, nullptr);
        return;
    }
    // At once: a save right after this has to find them, or the section would be written without them.
    for (size_t i = 0; i < saved.size(); ++i) {
        sbg_entity* made = nullptr;
        int32_t answer = SBG_NONE;
        if (saved[i].record) {
            const Given given(*saved[i].record);
            answer = asked(host_.restore(host_.user, &given.entity, &made));
        }
        if (answer == SBG_NONE) unknown_[c].push_back({i, std::string(saved[i].text)});
        if (answer == SBG_NONE || made == nullptr) continue;
        made->restored(*saved[i].record);
        add(*made);
    }
    const std::lock_guard lock(mutex_);
    by_cube_stale_ = true;
}

void Entities::saving(Cube& cube, const CubePos& c) {
    std::vector<saves::EntityRecord> kept;
    for (const Ref& e : of_cube(c)) {
        // One that is leaving is saved by whoever took it, as a camp does its goblins.
        if (!e->alive() || e->s.shadow != 0 || e->s.type == SBG_REMOTE_PLAYER || state(*e) == SBG_ENTITY_LEAVING) continue;
        const sbg_entity_state& s = e->s;
        saves::EntityRecord record;
        if (!e->keep(record)) continue;
        record.type = s.type;
        record.position = {s.x, s.y, s.z};
        record.velocity = {s.vx, s.vy, s.vz};
        record.rotation = {s.pitch, s.yaw, s.roll};
        record.health = s.health;
        record.most_health = s.max_health;
        record.age = s.age;
        record.alive = true;
        record.blobs = saves::Blobs::read(e->blobs);
        kept.push_back(std::move(record));
    }
    std::vector<std::string> texts;
    for (const saves::EntityRecord& record : kept) texts.push_back(record.text());
    if (const auto it = unknown_.find(c); it != unknown_.end()) {
        for (const Unknown& u : it->second) texts.insert(texts.begin() + static_cast<std::ptrdiff_t>(std::min(u.place, texts.size())), u.text);
    }
    const std::optional<std::string> section = saves::join_entities(texts);
    const std::string_view bytes = section ? *section : std::string_view();
    cube.set_section(kSection, section ? &bytes : nullptr);
}

void Entities::column_ready(const CubePos& c) {
    const World& world = *place_.world();
    int64_t top = world.min_y();
    if (!world.closed()) cv_top_y(world.voxels(), (c.x << 5) + 16, (c.z << 5) + 16, &top);
    const int64_t surface = top - 1;
    if (!world.inside(surface)) return;
    std::string begun;
    const World::CubeRef at = world.cube({c.x, surface >> 5, c.z});
    if (at == nullptr || at->section(kBegun, begun)) return;
    if (asked(host_.settle(host_.user, c.x, c.z)) == SBG_NONE) return;  // another time, when somebody knows animals
    // All of them: another time the surface may be in another cube.
    for (int64_t y = world.min_y() >> 5; y < world.max_y() >> 5; ++y) {
        if (const World::CubeRef cube = world.cube({c.x, y, c.z})) cube->set_section(kBegun, &kBegunVersion);
    }
    const std::lock_guard lock(mutex_);
    by_cube_stale_ = true;
}

void Entities::cube(int32_t what, Cube* cube, const CubePos& c) {
    if (place_.world() == nullptr || !place_.world()->decides()) return;
    switch (what) {
        case SBG_CUBE_INSTALLED:
        case SBG_CUBE_STAYS: installed(abi::need(cube, "cube"), c); break;
        case SBG_CUBE_SAVING: saving(abi::need(cube, "cube"), c); break;
        case SBG_CUBE_PENDING:
            for (const Ref& e : of_cube(c)) {
                if (e->s.shadow == 0 && e->s.type != SBG_REMOTE_PLAYER) remove(*e);
            }
            break;
        case SBG_CUBE_GONE: unknown_.erase(c); break;
        case SBG_COLUMN_READY: column_ready(c); break;
        default: break;
    }
}

}  // namespace stonebreak::living
