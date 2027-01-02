#include "game/net/handshake.hpp"

#include "game/java.hpp"
#include "game/net/protocol.hpp"
#include "game/net/wire.hpp"
#include "game/saves/text.hpp"

namespace stonebreak::net {

namespace {

void encode_handshake(PacketBuffer& out, const HandshakeC2S& p) {
    out.i32(p.protocol_version);
    out.string(p.username, MAX_NAME);
    out.string(p.client_secret, MAX_SECRET);
    out.u8(static_cast<uint8_t>(p.compression_codecs));
}

HandshakeC2S decode_handshake(PacketBuffer& in) {
    HandshakeC2S p;
    p.protocol_version = in.read_i32();
    p.username = in.read_string(MAX_NAME);
    if (in.remaining() > 0) p.client_secret = in.read_string(MAX_SECRET);
    if (in.remaining() > 0) p.compression_codecs = in.read_u8();
    return p;
}

void encode_welcome(PacketBuffer& out, const WelcomeS2C& p) {
    Writer w(out);
    w.fixed(p.player_id, p.world_seed);
    w.byte(p.generator_type);
    w.byte(p.terrain_scale);
    w.byte(p.climate_layout);
    w.byte(p.height_curve);
    w.text(p.model_path, MAX_MODEL_TEXT);
    w.text(p.model_id, MAX_MODEL_TEXT);
    w.byte(p.standard_shape);
    w.byte(p.world_features);
    w.position(p.spawn_x, p.spawn_y, p.spawn_z);
    w.text(p.client_secret, MAX_SECRET);
}

int32_t read_choice(PacketBuffer& in, int32_t first, int32_t last, const char* what) {
    const int32_t v = in.read_u8();
    if (v < first || v > last) throw PacketError(std::string("Unknown ") + what + " " + std::to_string(v));
    return v;
}

void read_model(PacketBuffer& in, WelcomeS2C& p) {
    const std::string path = in.read_string(MAX_MODEL_TEXT);
    const std::string id = in.read_string(MAX_MODEL_TEXT);
    if (saves::blank(path)) return;  // the oldest
    p.model_path = generation::model_path(path.c_str());  // Java hands it over as a C string too, which ends at a 0
    p.model_id = java::trim(id);
    if (p.model_path.empty()) throw PacketError("a terrain model needs a path");
}

WelcomeS2C decode_welcome(PacketBuffer& in) {
    WelcomeS2C p;
    p.player_id = in.read_i32();
    p.world_seed = in.read_i64();
    p.generator_type = read_choice(in, SBG_TERRAIN_STANDARD, SBG_TERRAIN_MODEL, "terrain generator");
    p.terrain_scale = read_choice(in, 0, generation::SCALES - 1, "terrain scale");
    p.climate_layout = read_choice(in, 0, generation::LAYOUTS - 1, "climate layout");
    p.height_curve = read_choice(in, 1, generation::CURVES, "height curve");
    read_model(in, p);
    p.standard_shape = read_choice(in, 1, generation::SHAPES, "Standard shape");
    p.world_features = read_choice(in, 0, generation::FEATURES - 1, "world feature set");
    p.spawn_x = read_position(in);
    p.spawn_y = read_position(in);
    p.spawn_z = read_position(in);
    p.client_secret = in.read_string(MAX_SECRET);
    return p;
}

}  // namespace

void add_handshake_packets(PacketRegistry& r) {
    using enum PacketDirection;
    add<DisconnectC2S>(r, serverbound, 5, "DisconnectC2S", [](auto& w, auto& p) { w.text(p.reason, MAX_REASON); });
    r.add<HandshakeC2S>(serverbound, 6, "HandshakeC2S", encode_handshake, decode_handshake);
    add<KeepAliveC2S>(r, serverbound, 10, "KeepAliveC2S", [](auto& w, auto& p) { w.fixed(p.nonce); });

    add<KickS2C>(r, clientbound, 15, "KickS2C", [](auto& w, auto& p) { w.text(p.reason, MAX_REASON); });
    r.add<WelcomeS2C>(clientbound, 16, "WelcomeS2C", encode_welcome, decode_welcome);
    add<KeepAliveS2C>(r, clientbound, 20, "KeepAliveS2C", [](auto& w, auto& p) { w.fixed(p.nonce, p.last_rtt_ms); });
    add<NeedsCharacterCreationS2C>(r, clientbound, 24, "NeedsCharacterCreationS2C", [](auto& w, auto& p) { w.fixed(p.player_id, p.world_seed); });
}

}  // namespace stonebreak::net
