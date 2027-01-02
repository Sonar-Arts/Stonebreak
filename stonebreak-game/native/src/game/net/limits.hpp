// What both ends of a connection have to agree on before anything else, and the longest texts that several packets share. Texts are counted in
// UTF-16 units.
#pragma once

#include <cstdint>

namespace stonebreak::net {

// A server takes only clients of its own version. Any change of a packet's bytes, or of what they mean, needs the next number: Java's
// ProtocolVersion has the same one and says what each of them changed.
inline constexpr int32_t PROTOCOL_VERSION = 54;

inline constexpr int32_t MAX_SECTION_ENTRIES = 4096;  // all blocks of a section of 16 x 16 x 16
inline constexpr int32_t MAX_NAME = 32;
inline constexpr int32_t MAX_CHAT = 256;
inline constexpr int32_t MAX_REASON = 128;
inline constexpr int32_t MAX_SECRET = 64;

}  // namespace stonebreak::net
