#include "game/net/wire.hpp"

#include "game/java.hpp"
#include "game/java_math.hpp"

#include <cmath>

namespace stonebreak::net {

void write_varlong(PacketBuffer& out, int64_t value) {
    uint64_t v = (static_cast<uint64_t>(value) << 1) ^ static_cast<uint64_t>(value >> 63);
    for (; v > 0x7F; v >>= 7) out.u8(static_cast<uint8_t>(v | 0x80));
    out.u8(static_cast<uint8_t>(v));
}

int64_t read_varlong(PacketBuffer& in) {
    uint64_t v = 0;
    for (int shift = 0; shift < 70; shift += 7) {
        if (in.remaining() == 0) throw PacketError("Truncated VarLong");
        const uint8_t b = in.read_u8();
        v |= static_cast<uint64_t>(b & 0x7F) << shift;
        if ((b & 0x80) == 0) return static_cast<int64_t>((v >> 1) ^ (0 - (v & 1)));
    }
    throw PacketError("VarLong too large");
}

void write_position(PacketBuffer& out, double value) {
    if (!std::isfinite(value)) value = 0;
    double cell = std::floor(value);
    auto offset = static_cast<float>(value - cell);
    if (offset >= 1.0F) {  // rounded up at the top of the cell
        cell += 1;
        offset = 0;
    }
    write_varlong(out, java::to_long(cell));
    out.f32(offset);
}

double read_position(PacketBuffer& in) {
    const int64_t cell = read_varlong(in);
    const float offset = in.read_f32();
    if (!(offset >= 0.0F && offset < 1.0F)) throw PacketError("Invalid position offset: " + java::to_string(offset));
    return static_cast<double>(cell) + static_cast<double>(offset);
}

int32_t read_count(PacketBuffer& in, int32_t most, const char* what) {
    const int32_t n = in.read_varint();
    if (n < 0 || n > most) throw PacketError(std::string("Invalid ") + what + " count: " + std::to_string(n));
    return n;
}

std::string read_text(PacketBuffer& in, int32_t bytes) {
    const auto from = in.read_raw(bytes);
    return mason::host::repaired_utf8({reinterpret_cast<const char*>(from.data()), from.size()});
}

void write_text(PacketBuffer& out, std::string_view text) { out.raw({reinterpret_cast<const uint8_t*>(text.data()), text.size()}); }

}  // namespace stonebreak::net
