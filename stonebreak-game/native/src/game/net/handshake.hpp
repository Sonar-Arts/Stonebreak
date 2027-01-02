// Packets of coming, staying and going. C2S = client to server, S2C = server to client.
#pragma once

#include "game/generation/versions.hpp"
#include "game/net/limits.hpp"

#include <cstdint>
#include <string>

namespace stonebreak::net {

// The first thing a client says. The last two may be missing: a server has to be able to tell an old client why it cannot join.
struct HandshakeC2S {
    int32_t protocol_version = 0;
    std::string username;
    std::string client_secret;       // what the server gave it when it joined first; proves the name is its own
    int32_t compression_codecs = 0;  // mnt_blob_methods of the client, 0 to 255
};

inline constexpr int32_t MAX_MODEL_TEXT = 512;

// The client may come in: who it is, and everything its own generator needs to make the same land. Numbers of generation/versions.hpp.
struct WelcomeS2C {
    int32_t player_id = 0;
    int64_t world_seed = 0;
    int32_t generator_type = SBG_TERRAIN_STANDARD;
    int32_t terrain_scale = generation::DEFAULT_SCALE;
    int32_t climate_layout = generation::DEFAULT_LAYOUT;
    int32_t height_curve = generation::CURRENT_CURVE;
    std::string model_path = "checkpoints/v4";  // of worlds from before there was a choice
    std::string model_id;
    int32_t standard_shape = generation::CURRENT_SHAPE;
    int32_t world_features = generation::CURRENT_FEATURES;
    double spawn_x = 0, spawn_y = 0, spawn_z = 0;
    std::string client_secret;
};

// In place of the welcome's end for somebody new: make a character first.
struct NeedsCharacterCreationS2C {
    int32_t player_id = 0;
    int64_t world_seed = 0;
};

struct KeepAliveS2C {
    int64_t nonce = 0;
    int32_t last_rtt_ms = 0;
};
struct KeepAliveC2S {
    int64_t nonce = 0;
};

struct DisconnectC2S {
    std::string reason;
};
struct KickS2C {
    std::string reason;
};

}  // namespace stonebreak::net
