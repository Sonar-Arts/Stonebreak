#include "game/net/world.hpp"

#include "game/java.hpp"
#include "game/net/limits.hpp"
#include "game/net/protocol.hpp"
#include "game/net/wire.hpp"

#include <algorithm>
#include <cmath>
#include <span>

namespace stonebreak::net {

namespace {

std::span<const uint8_t> bytes_of(const SharedBytes& bytes) { return bytes == nullptr ? std::span<const uint8_t>() : std::span<const uint8_t>(*bytes); }

void encode_names(PacketBuffer& out, const BlockStateNamesS2C& p) {
    out.varint(p.first_id);
    out.varint(static_cast<int32_t>(p.names.size()));
    for (const std::string& name : p.names) out.string(name, BlockStateNamesS2C::MAX_TEXT);
}

BlockStateNamesS2C decode_names(PacketBuffer& in) {
    BlockStateNamesS2C p;
    p.first_id = in.read_varint();
    if (p.first_id < 1 || p.first_id > 0xFFFF) throw PacketError("Invalid block-state id: " + std::to_string(p.first_id));
    const int32_t count = read_count(in, BlockStateNamesS2C::MAX_NAMES, "block-state name");
    if (p.first_id + count - 1 > 0xFFFF) throw PacketError("Block-state ids past 65535");
    for (int32_t i = 0; i < count; i++) p.names.push_back(in.read_string(BlockStateNamesS2C::MAX_TEXT));
    return p;
}

// ---- Cubes

void write_cubes(PacketBuffer& out, const std::vector<CubePos>& cubes) {
    Writer w(out);
    w.varint(static_cast<int32_t>(cubes.size()));
    for (const CubePos& c : cubes) w.cell(c.x, c.y, c.z);
}

std::vector<CubePos> read_cubes(PacketBuffer& in, const char* what) {
    std::vector<CubePos> cubes(static_cast<size_t>(read_count(in, MAX_LISTED_CUBES, what)));
    Reader r(in);
    for (CubePos& c : cubes) r.cell(c.x, c.y, c.z);
    return cubes;
}

void encode_request(PacketBuffer& out, const CubeRequestC2S& p) { write_cubes(out, p.cubes); }
CubeRequestC2S decode_request(PacketBuffer& in) { return {read_cubes(in, "cube request")}; }
void encode_unload(PacketBuffer& out, const CubeUnloadC2S& p) { write_cubes(out, p.cubes); }
CubeUnloadC2S decode_unload(PacketBuffer& in) { return {read_cubes(in, "cube unload")}; }

void encode_hashes(PacketBuffer& out, const CubeHashesC2S& p) {
    if (p.cubes.size() != p.hashes.size()) throw PacketError("one hash per cube");
    write_cubes(out, p.cubes);
    for (const int32_t hash : p.hashes) out.i32(hash);
}

CubeHashesC2S decode_hashes(PacketBuffer& in) {
    CubeHashesC2S p{read_cubes(in, "cube hash"), {}};
    if (static_cast<size_t>(in.remaining()) < p.cubes.size() * 4) throw PacketError("Truncated cube hashes");
    for (size_t i = 0; i < p.cubes.size(); i++) p.hashes.push_back(in.read_i32());
    return p;
}

void encode_ack(PacketBuffer& out, const CubeAckC2S& p) { Writer(out).fixed(p.processed_cubes, p.processed_kib, p.desired_cubes_per_tick); }

CubeAckC2S decode_ack(PacketBuffer& in) {
    CubeAckC2S p;
    Reader(in).fixed(p.processed_cubes, p.processed_kib, p.desired_cubes_per_tick);
    const auto fits = [](int32_t v) { return v >= 0 && v <= CubeAckC2S::MAX_PROCESSED; };
    if (!fits(p.processed_cubes) || !fits(p.processed_kib) || !std::isfinite(p.desired_cubes_per_tick) || p.desired_cubes_per_tick < 0) {
        throw PacketError("Invalid cube ack: " + std::to_string(p.processed_cubes) + " / " + std::to_string(p.processed_kib) + " / " + java::to_string(p.desired_cubes_per_tick));
    }
    return p;
}

void encode_data(PacketBuffer& out, const CubeDataS2C& p) {
    PacketBuffer body;
    Writer w(body);
    w.varint(static_cast<int32_t>(p.columns.size()));
    for (const CubeDataS2C::Column& c : p.columns) {
        write_varlong(body, c.x);
        write_varlong(body, c.z);
        body.bytes(bytes_of(c.bytes), CubeDataS2C::MAX_RECORD_BYTES);
    }
    w.varint(static_cast<int32_t>(p.cubes.size()));
    for (const CubeDataS2C::Cube& c : p.cubes) {
        w.cell(c.at.x, c.at.y, c.at.z);
        body.bytes(bytes_of(c.bytes), CubeDataS2C::MAX_RECORD_BYTES);
        w.varint(static_cast<int32_t>(c.states.size()));
        for (const CubeDataS2C::State& s : c.states) {
            w.varint(s.cell);
            w.text(s.value, CubeDataS2C::MAX_STATE);
        }
    }
    out.blob(body.data(), CubeDataS2C::MAX_RAW_BYTES);
}

SharedBytes read_record(PacketBuffer& in) { return std::make_shared<const std::vector<uint8_t>>(in.read_bytes(CubeDataS2C::MAX_RECORD_BYTES)); }

CubeDataS2C decode_data(PacketBuffer& in) {
    const std::vector<uint8_t> raw = in.read_blob(CubeDataS2C::MAX_RAW_BYTES);
    PacketBuffer body{std::span<const uint8_t>(raw)};
    Reader r(body);
    CubeDataS2C p;
    const int32_t columns = read_count(body, CubeDataS2C::MAX_COLUMNS, "column");
    for (int32_t i = 0; i < columns; i++) {
        CubeDataS2C::Column& c = p.columns.emplace_back();
        c.x = read_varlong(body);
        c.z = read_varlong(body);
        c.bytes = read_record(body);
    }
    const int32_t cubes = read_count(body, CubeDataS2C::MAX_CUBES, "cube");
    for (int32_t i = 0; i < cubes; i++) {
        CubeDataS2C::Cube& c = p.cubes.emplace_back();
        r.cell(c.at.x, c.at.y, c.at.z);
        c.bytes = read_record(body);
        const int32_t states = read_count(body, CubeDataS2C::MAX_STATES, "payload state");
        for (int32_t k = 0; k < states; k++) {
            CubeDataS2C::State& s = c.states.emplace_back();
            s.cell = read_count(body, CubeDataS2C::MAX_STATES - 1, "state cell");
            s.value = body.read_string(CubeDataS2C::MAX_STATE);
        }
    }
    if (body.remaining() > 0) throw PacketError("Trailing bytes in cube batch");
    return p;
}

// ---- The rest

int32_t read_mode(PacketBuffer& in) {
    const int32_t mode = in.read_u8();
    return mode < SBG_WEATHER_MODES ? mode : SBG_WEATHER_AUTO;
}

void encode_weather_set(PacketBuffer& out, const WeatherSetC2S& p) {
    out.u8(static_cast<uint8_t>(p.mode));
    out.boolean(p.world);
}

WeatherSetC2S decode_weather_set(PacketBuffer& in) {
    WeatherSetC2S p;
    p.mode = read_mode(in);
    p.world = in.read_boolean();
    return p;
}

void encode_weather(PacketBuffer& out, const WeatherSyncS2C& p) {
    Writer w(out);
    w.fixed(p.seconds);
    w.byte(p.mode);
    w.byte(static_cast<int32_t>(p.zones.size()));
    for (const sbg_weather_zone& z : p.zones) {
        w.fixed(z.x, z.z, z.radius);
        w.byte(z.mode);
    }
}

WeatherSyncS2C decode_weather(PacketBuffer& in) {
    WeatherSyncS2C p;
    p.seconds = in.read_f64();
    p.mode = read_mode(in);
    const int32_t count = std::min<int32_t>(in.read_u8(), SBG_ZONES_MOST);
    for (int32_t i = 0; i < count; i++) {
        sbg_weather_zone& z = p.zones.emplace_back();
        Reader(in).fixed(z.x, z.z, z.radius);
        z.mode = read_mode(in);
    }
    return p;
}

void encode_watch(PacketBuffer& out, const GoblinWatchS2C& p) {
    const auto text = [&](const std::string& s) { out.string(mason::host::first_units(s, GoblinWatchS2C::MAX_TEXT), GoblinWatchS2C::MAX_TEXT); };
    const size_t cards = std::min<size_t>(p.cards.size(), GoblinWatchS2C::MAX_CARDS);
    out.boolean(p.active);
    out.u8(static_cast<uint8_t>(cards));
    for (size_t i = 0; i < cards; i++) {
        const GoblinWatchS2C::Card& card = p.cards[i];
        const size_t rows = std::min<size_t>(card.rows.size(), GoblinWatchS2C::MAX_ROWS);
        text(card.title);
        out.u8(static_cast<uint8_t>(rows));
        for (size_t k = 0; k < rows; k++) {
            const GoblinWatchS2C::Row& row = card.rows[k];
            out.boolean(row.section);
            text(row.label);
            text(row.value);
            out.u8(static_cast<uint8_t>(row.tone));
        }
    }
}

GoblinWatchS2C decode_watch(PacketBuffer& in) {
    GoblinWatchS2C p;
    p.active = in.read_boolean();
    const int32_t cards = std::min<int32_t>(in.read_u8(), GoblinWatchS2C::MAX_CARDS);
    for (int32_t i = 0; i < cards; i++) {
        GoblinWatchS2C::Card& card = p.cards.emplace_back();
        card.title = in.read_string(GoblinWatchS2C::MAX_TEXT);
        const int32_t rows = std::min<int32_t>(in.read_u8(), GoblinWatchS2C::MAX_ROWS);
        for (int32_t k = 0; k < rows; k++) {
            GoblinWatchS2C::Row& row = card.rows.emplace_back();
            row.section = in.read_boolean();
            row.label = in.read_string(GoblinWatchS2C::MAX_TEXT);
            row.value = in.read_string(GoblinWatchS2C::MAX_TEXT);
            row.tone = in.read_u8();
        }
    }
    return p;
}

}  // namespace

int32_t CubeDataS2C::Cube::payload_bytes() const {
    size_t n = bytes_of(bytes).size() + 32;
    for (const State& s : states) n += static_cast<size_t>(mason::host::utf16_units(s.value)) + 4;
    return static_cast<int32_t>(n);
}

int32_t CubeDataS2C::raw_size() const {
    size_t n = 8;
    for (const Column& c : columns) n += bytes_of(c.bytes).size() + 24;
    for (const Cube& c : cubes) n += static_cast<size_t>(c.payload_bytes());
    return static_cast<int32_t>(n);
}

void add_world_packets(PacketRegistry& r) {
    using enum PacketDirection;
    add<BlockChangeC2S>(r, serverbound, 1, "BlockChangeC2S", [](auto& w, auto& p) {
        w.fixed(p.x, p.y, p.z, p.block, p.was);
        w.text(p.state, BlockChangeC2S::MAX_STATE);
        w.varint(p.seq);
    });
    r.add<CubeRequestC2S>(serverbound, 11, "CubeRequestC2S", encode_request, decode_request);
    add<SnowLayerC2S>(r, serverbound, 12, "SnowLayerC2S", [](auto& w, auto& p) {
        w.fixed(p.x, p.y, p.z, p.layers);
        w.varint(p.seq);
    });
    r.add<CubeHashesC2S>(serverbound, 15, "CubeHashesC2S", encode_hashes, decode_hashes);
    add<TimeSetC2S>(r, serverbound, 18, "TimeSetC2S", [](auto& w, auto& p) { w.fixed(p.ticks); });
    add<BlockToggleC2S>(r, serverbound, 19, "BlockToggleC2S", [](auto& w, auto& p) {
        w.fixed(p.x, p.y, p.z);
        w.varint(p.seq);
    });
    add<CheatsSetC2S>(r, serverbound, 23, "CheatsSetC2S", [](auto& w, auto& p) { w.fixed(p.enabled); });
    r.add<CubeUnloadC2S>(serverbound, 30, "CubeUnloadC2S", encode_unload, decode_unload);
    add<BlockBreakStartC2S>(r, serverbound, 32, "BlockBreakStartC2S", [](auto& w, auto& p) { w.fixed(p.x, p.y, p.z); });
    r.add<CubeAckC2S>(serverbound, 33, "CubeAckC2S", encode_ack, decode_ack);
    r.add<WeatherSetC2S>(serverbound, 38, "WeatherSetC2S", encode_weather_set, decode_weather_set);

    r.add<CubeDataS2C>(clientbound, 1, "CubeDataS2C", encode_data, decode_data);
    add<BlockChangeS2C>(r, clientbound, 2, "BlockChangeS2C", [](auto& w, auto& p) {
        w.cell(p.x, p.y, p.z);
        w.fixed(p.block);
    });
    add<MultiBlockChangeS2C>(r, clientbound, 3, "MultiBlockChangeS2C", [](auto& w, auto& p) {
        w.cell(p.section_x, p.section_y, p.section_z);
        w.list(p.packed, MAX_SECTION_ENTRIES, "multi-block-change");
    });
    add<TimeSyncS2C>(r, clientbound, 19, "TimeSyncS2C", [](auto& w, auto& p) { w.fixed(p.ticks, p.speed, p.frozen); });
    add<BlockMetaS2C>(r, clientbound, 21, "BlockMetaS2C", [](auto& w, auto& p) {
        w.cell(p.section_x, p.section_y, p.section_z);
        w.fixed(p.kind);
        w.list(p.packed, MAX_SECTION_ENTRIES, "block-meta");
    });
    add<BlockStateS2C>(r, clientbound, 22, "BlockStateS2C", [](auto& w, auto& p) {
        w.cell(p.x, p.y, p.z);
        w.text(p.state, BlockStateS2C::MAX_STATE);
        w.varint(p.ack);
    });
    add<CheatsStateS2C>(r, clientbound, 26, "CheatsStateS2C", [](auto& w, auto& p) { w.fixed(p.enabled); });
    r.add<WeatherSyncS2C>(clientbound, 31, "WeatherSyncS2C", encode_weather, decode_weather);
    add<SoundEventS2C>(r, clientbound, 32, "SoundEventS2C", [](auto& w, auto& p) {
        w.fixed(p.subject);
        w.varint(p.subject_id);
        w.text(p.event, SoundEventS2C::MAX_EVENT);
        w.position(p.x, p.y, p.z);
    });
    add<PvpStateS2C>(r, clientbound, 35, "PvpStateS2C", [](auto& w, auto& p) { w.fixed(p.enabled); });
    r.add<BlockStateNamesS2C>(clientbound, 36, "BlockStateNamesS2C", encode_names, decode_names);
    r.add<GoblinWatchS2C>(clientbound, 40, "GoblinWatchS2C", encode_watch, decode_watch);
}

}  // namespace stonebreak::net
