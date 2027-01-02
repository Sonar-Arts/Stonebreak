// stonebreak/client.h
#include "game/abi.hpp"
#include "game/client/land.hpp"
#include "game/handle.hpp"
#include "game/world/cube_records.hpp"

#include <utility>

using namespace stonebreak;
using client::Land;

namespace {

Land& of(sbg_client_land* land) { return abi::need(land, "land"); }

std::vector<uint8_t> copy(const void* bytes, int64_t size) {
    const auto* p = static_cast<const uint8_t*>(bytes);
    return size <= 0 ? std::vector<uint8_t>() : std::vector<uint8_t>(p, p + size);
}

// Texts that lie one after the other, each with its zero.
std::vector<std::string_view> texts(const char* all, int32_t count) {
    std::vector<std::string_view> out;
    for (int32_t i = 0; i < count; i++) {
        out.emplace_back(all);
        all += out.back().size() + 1;
    }
    return out;
}

template <class Body>
int32_t done(const Body& body) {
    return abi::guard(SBG_ERROR, [&] {
        body();
        return SBG_OK;
    });
}

}  // namespace

sbg_client_land* sbg_client_land_create(const sbg_client_land_host* host) {
    return abi::guard(nullptr, [&] { return new sbg_client_land(abi::need(host, "host")); });
}
void sbg_client_land_destroy(sbg_client_land* land) { delete land; }
int32_t sbg_client_land_bind(sbg_client_land* land, sbg_world* world) {
    return done([&] { of(land).bind(world); });
}
int32_t sbg_client_land_reset(sbg_client_land* land) {
    return done([&] { of(land).reset(); });
}

int32_t sbg_client_land_column(sbg_client_land* land, int64_t cx, int64_t cz, const void* bytes, int64_t size) {
    return done([&] { of(land).accept_column(cx, cz, copy(bytes, size)); });
}
int32_t sbg_client_land_cube(sbg_client_land* land, int64_t cx, int64_t cy, int64_t cz, const void* bytes, int64_t size, const int32_t* cells, const char* states, int32_t count) {
    return done([&] {
        std::vector<Land::State> held;
        for (const std::string_view text : texts(states, count)) held.push_back({static_cast<uint16_t>(*cells++), std::string(text)});
        of(land).accept_cube({cx, cy, cz}, copy(bytes, size), std::move(held));
    });
}
int32_t sbg_client_land_names(sbg_client_land* land, int32_t first, const char* names, int32_t count) {
    return done([&] { of(land).accept_names(first, texts(names, count)); });
}

int32_t sbg_client_land_block(sbg_client_land* land, sbg_world* world, int64_t x, int64_t y, int64_t z, int32_t block) {
    return done([&] { of(land).change(world, {Land::Change::block, {x, y, z}, block, {}, {}}); });
}
int32_t sbg_client_land_state(sbg_client_land* land, sbg_world* world, int64_t x, int64_t y, int64_t z, const char* state, int32_t ack) {
    return done([&] { of(land).change(world, {Land::Change::state, {x, y, z}, ack, state == nullptr ? Text() : Text(state), {}}); });
}
int32_t sbg_client_land_section(sbg_client_land* land, sbg_world* world, int32_t what, int64_t sx, int64_t sy, int64_t sz, const int32_t* packed, int32_t count) {
    return done([&] {
        if (what < SBG_CLIENT_LAND_BLOCKS || what > SBG_CLIENT_LAND_WATER) throw Error("no such kind of section: " + std::to_string(what));
        const auto kind = what == SBG_CLIENT_LAND_BLOCKS ? Land::Change::blocks : what == SBG_CLIENT_LAND_SNOW ? Land::Change::snow : Land::Change::water;
        std::vector<int32_t> numbers;
        if (count > 0) numbers.assign(packed, packed + count);
        of(land).change(world, {kind, {sx * 16, sy * 16, sz * 16}, 0, {}, std::move(numbers)});
    });
}

int32_t sbg_client_land_heard(sbg_client_land* land, int32_t what, int64_t cx, int64_t cy, int64_t cz) {
    return done([&] { of(land).heard(what, {cx, cy, cz}); });
}
int32_t sbg_client_land_pump(sbg_client_land* land, int64_t budget) {
    return done([&] { of(land).pump(budget); });
}
int32_t sbg_client_land_tick(sbg_client_land* land, void* stream, const sbg_viewer* viewers, int32_t count) {
    return done([&] { of(land).tick(static_cast<cv_stream*>(stream), {viewers, static_cast<size_t>(std::max(0, count))}); });
}
int32_t sbg_client_land_audit(sbg_client_land* land, sbg_world* world, int32_t most) {
    return abi::guard(SBG_ERROR, [&] { return of(land).audit(abi::need(world, "world"), most); });
}

int32_t sbg_client_land_get(const sbg_client_land* land, sbg_client_land_values* out) {
    return done([&] { abi::need(out, "room for the values") = abi::need(land, "land").values(); });
}
int32_t sbg_client_land_pending(const sbg_client_land* land, int64_t cx, int64_t cy, int64_t cz) { return land != nullptr && land->pending({cx, cy, cz}) ? 1 : 0; }

uint32_t sbg_cube_checksum(const void* bytes, int64_t size) {
    return crc32c({static_cast<const uint8_t*>(bytes), static_cast<size_t>(std::max<int64_t>(0, size))});
}
