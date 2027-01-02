#include "recording.hpp"

#include "game/terrain_model/digest.hpp"
#include "game/vehicles/boat.hpp"
#include "stonebreak/things.h"

#include <algorithm>
#include <bit>
#include <charconv>
#include <fstream>
#include <stdexcept>
#include <tuple>

namespace stonebreak::replay {

std::vector<std::string_view> words(std::string_view line) {
    std::vector<std::string_view> out;
    for (size_t at = 0;;) {
        const size_t end = line.find(' ', at);
        out.push_back(line.substr(at, end == std::string_view::npos ? end : end - at));
        if (end == std::string_view::npos) return out;
        at = end + 1;
    }
}

std::string from_hex(std::string_view hex) {
    const auto digit = [](char c) { return c <= '9' ? c - '0' : c - 'a' + 10; };
    std::string out(hex.size() / 2, '\0');
    for (size_t i = 0; i < out.size(); i++) out[i] = static_cast<char>(digit(hex[2 * i]) << 4 | digit(hex[2 * i + 1]));
    return out;
}

std::string to_hex(std::string_view bytes) {
    static constexpr char kDigits[] = "0123456789abcdef";
    std::string out;
    out.reserve(bytes.size() * 2);
    for (const char c : bytes) {
        const auto b = static_cast<unsigned char>(c);
        out += kDigits[b >> 4];
        out += kDigits[b & 15];
    }
    return out;
}

namespace {

template <class Word>
Word word_of(std::string_view hex) {
    Word v = 0;
    std::from_chars(hex.data(), hex.data() + hex.size(), v, 16);
    return v;
}

template <class Word>
std::string hex_of(Word v) {
    std::string out(sizeof v * 2, '0');
    for (size_t i = out.size(); i-- > 0; v = static_cast<Word>(v >> 4)) out[i] = "0123456789abcdef"[v & 15];
    return out;
}

}  // namespace

float float_of(std::string_view hex) { return std::bit_cast<float>(word_of<uint32_t>(hex)); }
double double_of(std::string_view hex) { return std::bit_cast<double>(word_of<uint64_t>(hex)); }
std::string bits(float v) { return hex_of(v != v ? 0x7fc00000U : std::bit_cast<uint32_t>(v)); }
std::string bits(double v) { return hex_of(v != v ? 0x7ff8000000000000U : std::bit_cast<uint64_t>(v)); }

Script Script::read(const std::string& path) {
    std::ifstream in(path, std::ios::binary);
    if (!in) throw std::runtime_error("no recording at " + path);
    Script s;
    enum { JOIN, BEGIN, TICKS } part = JOIN;
    for (std::string line; std::getline(in, line);) {
        const auto w = words(line);
        if (w[0] == "recording" && w.at(1) != "3") throw std::runtime_error(path + " is of format " + std::string(w[1]));
        if (w[0] == "scene") s.scene = w.at(1);
        else if (w[0] == "world-seed") s.world_seed = std::stoll(std::string(w.at(1)));
        else if (w[0] == "chance-seed") s.chance_seed = std::stoll(std::string(w.at(1)));
        else if (w[0] == "players") s.players = std::stoi(std::string(w.at(1)));
        else if (w[0] == "quiet") s.quiet = w.at(1) == "1";
        else if (w[0] == "spawn") for (int i = 0; i < 3; i++) s.spawn[i] = static_cast<double>(float_of(w.at(static_cast<size_t>(i) + 1)));
        else if (w[0] == "cubes" && part == TICKS) s.ticks.back().push_back(line);  // after a restart
        else if (w[0] == "cubes") part = BEGIN;
        else if (w[0] == "tick") {
            part = TICKS;
            s.ticks.emplace_back();
        } else if (w[0].starts_with("in")) (part == JOIN ? s.join : part == BEGIN ? s.begin : s.ticks.back()).push_back(line);
    }
    return s;
}

// ---- Writing -------------------------------------------------------------------------------------------------------------------------------------

std::vector<CubePos> Writer::there(const World& world) {
    std::vector<CubePos> out;
    for (const World::CubeRef& c : world.cubes()) out.push_back(c->pos);  // in this order already
    return out;
}

Writer::Cells Writer::read(const World& world, const CubePos& c) {
    Cells out;
    out.revision = cv_cube_revision(world.voxels(), c.x, c.y, c.z);
    out.ids.resize(CV_CUBE_CELLS);
    cv_cube_read_ids(world.voxels(), c.x, c.y, c.z, out.ids.data());
    for (int32_t layer = 0; layer < 3; layer++) {
        out.layers[layer].resize(CV_CUBE_CELLS);
        cv_layer_read_cube(world.voxels(), layer, c.x, c.y, c.z, out.layers[layer].data());
    }
    return out;
}

void Writer::cubes(const std::string& title, const World& world) {
    terrain::Sha256 all;
    const std::vector<CubePos> cubes = there(world);
    before_.clear();
    for (const CubePos& c : cubes) {
        Cells cells = read(world, c);
        const std::string at = std::to_string(c.x) + " " + std::to_string(c.y) + " " + std::to_string(c.z) + " ";
        all.add(at.data(), at.size());
        all.add(cells.ids.data(), cells.ids.size() * 2);
        for (const auto& layer : cells.layers) all.add(layer.data(), layer.size() * 2);
        before_[{c.y, c.z, c.x}] = std::move(cells);
    }
    line(title + " " + std::to_string(cubes.size()) + " " + all.hex().substr(0, 32));
}

void Writer::changes(const World& world) {
    for (const CubePos& c : there(world)) {
        const auto was = before_.find({c.y, c.z, c.x});
        if (was != before_.end() && was->second.revision == cv_cube_revision(world.voxels(), c.x, c.y, c.z)) continue;
        Cells is = read(world, c);
        if (was == before_.end()) {
            terrain::Sha256 d;
            d.add(is.ids.data(), is.ids.size() * 2);
            for (const auto& layer : is.layers) d.add(layer.data(), layer.size() * 2);
            line("cube " + std::to_string(c.x) + " " + std::to_string(c.y) + " " + std::to_string(c.z) + " " + d.hex().substr(0, 32));
            before_[{c.y, c.z, c.x}] = std::move(is);
            continue;
        }
        const Cells& old = was->second;
        for (int32_t y = 0; y < 32; y++) for (int32_t z = 0; z < 32; z++) for (int32_t x = 0; x < 32; x++) {
            const auto i = static_cast<size_t>(CV_CELL_INDEX(x, y, z));
            if (old.ids[i] == is.ids[i] && old.layers[0][i] == is.layers[0][i] && old.layers[1][i] == is.layers[1][i] && old.layers[2][i] == is.layers[2][i]) continue;
            const char* const state = world.states().name(is.layers[1][i]);
            const sbg_block* const block = world.content().block(is.ids[i]);
            line("block " + std::to_string((c.x << 5) + x) + " " + std::to_string((c.y << 5) + y) + " " + std::to_string((c.z << 5) + z) + " "
                 + (block == nullptr ? "AIR" : block->name) + " " + std::to_string(static_cast<int16_t>(is.layers[0][i])) + " "
                 + (state == nullptr || *state == 0 ? "-" : state) + " " + std::to_string(static_cast<int16_t>(is.layers[2][i])));
        }
        was->second = std::move(is);
    }
}

int32_t Writer::number(const living::Entity& e) {
    const auto [it, fresh] = numbers_.try_emplace(&e, first_ + static_cast<int32_t>(numbers_.size()));
    if (fresh) by_number_.emplace_back(const_cast<living::Entity*>(&e));
    return it->second;
}

living::Ref Writer::numbered(int32_t n) const { return by_number_.at(static_cast<size_t>(n - first_)); }

void Writer::other_world() {
    first_ += static_cast<int32_t>(numbers_.size());
    numbers_.clear();
    by_number_.clear();
}

void Writer::packet(const std::string& way, const std::string& name, const std::string& bytes, size_t whole) {
    line(way + " " + name + " " + (bytes.size() <= whole ? to_hex(bytes) : "#" + std::to_string(bytes.size()) + " " + terrain::sha256(bytes).substr(0, 32)));
}

namespace {

// What Entity.networkVisualState says of the kinds that come here without creatures.
std::string visual(living::Entity& e) {
    auto* const plain = static_cast<sbg_entity*>(&e);
    switch (e.s.type) {
        case SBG_DINGHY: return vehicles::boat_of(e).text();
        case SBG_BOBBER: {
            const sbg_bobber_state* const b = sbg_bobber_values(plain);
            return b->floats == 0 ? "cast" : b->bites != 0 ? "bite" : "float";
        }
        case SBG_FIRE_BOLT: return sbg_flight_values(plain)->spent != 0 ? "Impact" : "-";
        default: return "-";
    }
}

}  // namespace

void Writer::entities(const living::Entities& all, const Content& content) {
    for (const living::Ref& e : all.all(false)) {
        const sbg_entity_state& s = e->s;
        const std::string n = std::to_string(number(*e));
        line("entity " + n + " " + std::string(saves::entity_types().at(static_cast<size_t>(s.type))) + " " + bits(s.x) + " " + bits(s.y) + " " + bits(s.z) + " " + bits(s.vx) + " "
             + bits(s.vy) + " " + bits(s.vz) + " " + bits(s.yaw) + " " + bits(s.health) + " " + bits(s.age) + " " + (s.on_ground != 0 ? "1" : "0") + " -");
        const living::Entity* const carrier = e->carrier();
        line("body " + n + " " + bits(s.pitch) + " " + bits(s.yaw) + " " + bits(s.roll) + " " + bits(s.submersion) + " " + (s.in_water != 0 ? "1" : "0") + " " + (s.alive != 0 ? "1" : "0") + " "
             + std::to_string(s.network) + " " + std::to_string(s.owner) + " " + (carrier == nullptr ? "-" : std::to_string(number(*carrier))) + " " + std::to_string(s.seat) + " " + visual(*e));
        if (s.type == SBG_ITEM_DROP || s.type == SBG_BLOCK_DROP) {
            const sbg_drop_state* const d = sbg_drop_values(static_cast<sbg_entity*>(e.get()));
            std::string name;
            if (s.type == SBG_BLOCK_DROP) name = content.block(d->item)->name;
            else if (const sbg_item* item = content.item(d->item)) name = item->title;
            else name = content.block(d->item)->title;
            if (s.type == SBG_ITEM_DROP) std::ranges::replace(name, ' ', '_');
            line("drop " + n + " " + name + " " + std::to_string(d->count) + " " + bits(d->left) + " " + bits(d->phase));
        }
    }
}

}  // namespace stonebreak::replay
