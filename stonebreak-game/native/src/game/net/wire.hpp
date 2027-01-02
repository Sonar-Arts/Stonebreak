// How fields lie in the game's packets. A packet's layout is said once, for both ways: it names the fields in their order to a Writer that writes
// them or a Reader that fills them.
//
// Nothing but PacketError comes out of reading, whatever the bytes are.
#pragma once

#include "game/net/item_stack.hpp"

#include "mason/host/packet_buffer.hpp"
#include "mason/host/packets.hpp"

#include <cstdint>
#include <string>
#include <vector>

namespace stonebreak::net {

using mason::host::PacketBuffer;
using mason::host::PacketDirection;
using mason::host::PacketError;
using mason::host::PacketRegistry;

// Block and cube coordinates: zigzag LEB128, a byte near the origin and ten at most.
void write_varlong(PacketBuffer& out, int64_t v);
int64_t read_varlong(PacketBuffer& in);

// Places in the world: the cell as a varlong and how far into it as a float, so that they are as exact far out as near the origin. What is no
// number goes out as 0.
void write_position(PacketBuffer& out, double v);
double read_position(PacketBuffer& in);

// A count from 0 to `most`; `what` is for the error.
int32_t read_count(PacketBuffer& in, int32_t most, const char* what);

// UTF-8 as Java reads it, of a length somebody else read and checked.
std::string read_text(PacketBuffer& in, int32_t bytes);
void write_text(PacketBuffer& out, std::string_view text);

class Writer {
public:
    explicit Writer(PacketBuffer& to) : out(to) {}

    // Numbers at the width of their type.
    template <class... T>
    void fixed(const T&... values) {
        (one(values), ...);
    }
    void varint(int32_t v) { out.varint(v); }
    void byte(int32_t v) { out.u8(static_cast<uint8_t>(v)); }  // 0 to 255
    void cell(int64_t x, int64_t y, int64_t z) {
        write_varlong(out, x);
        write_varlong(out, y);
        write_varlong(out, z);
    }
    void position(double x, double y, double z) {
        write_position(out, x);
        write_position(out, y);
        write_position(out, z);
    }
    void text(const std::string& s, int32_t most_units) { out.string(s, most_units); }
    void bytes(const std::vector<uint8_t>& b, int32_t most) { out.bytes(b, most); }
    void stack(const NetItemStack& s) { write(out, s); }
    // Numbers behind their count. Only who reads holds them to the limit.
    template <class T>
    void list(const std::vector<T>& numbers, int32_t, const char*) {
        out.varint(static_cast<int32_t>(numbers.size()));
        for (const T& v : numbers) one(v);
    }

    PacketBuffer& out;

private:
    void one(bool v) { out.boolean(v); }
    void one(int8_t v) { out.u8(static_cast<uint8_t>(v)); }
    void one(int16_t v) { out.i16(v); }
    void one(int32_t v) { out.i32(v); }
    void one(int64_t v) { out.i64(v); }
    void one(float v) { out.f32(v); }
    void one(double v) { out.f64(v); }
};

class Reader {
public:
    explicit Reader(PacketBuffer& from) : in(from) {}

    template <class... T>
    void fixed(T&... values) {
        (one(values), ...);
    }
    void varint(int32_t& v) { v = in.read_varint(); }
    void byte(int32_t& v) { v = in.read_u8(); }
    void cell(int64_t& x, int64_t& y, int64_t& z) {
        x = read_varlong(in);
        y = read_varlong(in);
        z = read_varlong(in);
    }
    void position(double& x, double& y, double& z) {
        x = read_position(in);
        y = read_position(in);
        z = read_position(in);
    }
    void text(std::string& s, int32_t most_units) { s = in.read_string(most_units); }
    void bytes(std::vector<uint8_t>& b, int32_t most) { b = in.read_bytes(most); }
    void stack(NetItemStack& s) { s = read_stack(in); }
    template <class T>
    void list(std::vector<T>& numbers, int32_t most, const char* what) {
        numbers.resize(static_cast<size_t>(read_count(in, most, what)));
        for (T& v : numbers) one(v);
    }

    PacketBuffer& in;

private:
    void one(bool& v) { v = in.read_boolean(); }
    void one(int8_t& v) { v = static_cast<int8_t>(in.read_u8()); }
    void one(int16_t& v) { v = in.read_i16(); }
    void one(int32_t& v) { v = in.read_i32(); }
    void one(int64_t& v) { v = in.read_i64(); }
    void one(float& v) { v = in.read_f32(); }
    void one(double& v) { v = in.read_f64(); }
};

// Adds a packet. Its layout is a lambda without captures, [](auto& w, auto& p): p is const when w writes.
template <class T, class Layout>
void add(PacketRegistry& registry, PacketDirection direction, int32_t id, const char* name, Layout) {
    registry.add<T>(
        direction, id, name,
        [](PacketBuffer& out, const T& p) {
            Writer w(out);
            Layout{}(w, p);
        },
        [](PacketBuffer& in) {
            T p;
            Reader r(in);
            Layout{}(r, p);
            return p;
        });
}

}  // namespace stonebreak::net
