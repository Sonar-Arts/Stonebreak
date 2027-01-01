#include "game/terrain_model/digest.hpp"

#include "game/error.hpp"

#include <algorithm>
#include <bit>
#include <cstring>
#include <fstream>
#include <span>
#include <vector>

namespace stonebreak::terrain {

namespace {

constexpr std::array<uint32_t, 64> K = {
    0x428a2f98, 0x71374491, 0xb5c0fbcf, 0xe9b5dba5, 0x3956c25b, 0x59f111f1, 0x923f82a4, 0xab1c5ed5, 0xd807aa98, 0x12835b01, 0x243185be, 0x550c7dc3, 0x72be5d74,
    0x80deb1fe, 0x9bdc06a7, 0xc19bf174, 0xe49b69c1, 0xefbe4786, 0x0fc19dc6, 0x240ca1cc, 0x2de92c6f, 0x4a7484aa, 0x5cb0a9dc, 0x76f988da, 0x983e5152, 0xa831c66d,
    0xb00327c8, 0xbf597fc7, 0xc6e00bf3, 0xd5a79147, 0x06ca6351, 0x14292967, 0x27b70a85, 0x2e1b2138, 0x4d2c6dfc, 0x53380d13, 0x650a7354, 0x766a0abb, 0x81c2c92e,
    0x92722c85, 0xa2bfe8a1, 0xa81a664b, 0xc24b8b70, 0xc76c51a3, 0xd192e819, 0xd6990624, 0xf40e3585, 0x106aa070, 0x19a4c116, 0x1e376c08, 0x2748774c, 0x34b0bcb5,
    0x391c0cb3, 0x4ed8aa4a, 0x5b9cca4f, 0x682e6ff3, 0x748f82ee, 0x78a5636f, 0x84c87814, 0x8cc70208, 0x90befffa, 0xa4506ceb, 0xbef9a3f7, 0xc67178f2};

uint32_t big(const unsigned char* p) { return uint32_t{p[0]} << 24 | uint32_t{p[1]} << 16 | uint32_t{p[2]} << 8 | uint32_t{p[3]}; }

std::string hex_of(std::span<const uint32_t> words) {
    constexpr char digits[] = "0123456789abcdef";
    std::string out;
    for (const uint32_t w : words) {
        for (int shift = 28; shift >= 0; shift -= 4) out += digits[w >> shift & 15];
    }
    return out;
}

// What ends a message of `size` bytes, of which the last ones are `rest`.
std::vector<unsigned char> padded(const unsigned char* rest, uint64_t size) {
    std::vector<unsigned char> out(rest, rest + size % 64);
    out.push_back(0x80);
    while (out.size() % 64 != 56) out.push_back(0);
    for (int shift = 56; shift >= 0; shift -= 8) out.push_back(static_cast<unsigned char>(size * 8 >> shift));
    return out;
}

}  // namespace

void Sha256::block(const unsigned char* p) {
    std::array<uint32_t, 64> w;
    for (size_t i = 0; i < 16; i++) w[i] = big(p + 4 * i);
    for (size_t i = 16; i < 64; i++) {
        const uint32_t a = w[i - 15], b = w[i - 2];
        w[i] = w[i - 16] + w[i - 7] + (std::rotr(a, 7) ^ std::rotr(a, 18) ^ a >> 3) + (std::rotr(b, 17) ^ std::rotr(b, 19) ^ b >> 10);
    }
    auto [a, b, c, d, e, f, g, h] = h_;
    for (size_t i = 0; i < 64; i++) {
        const uint32_t t1 = h + (std::rotr(e, 6) ^ std::rotr(e, 11) ^ std::rotr(e, 25)) + ((e & f) ^ (~e & g)) + K[i] + w[i];
        const uint32_t t2 = (std::rotr(a, 2) ^ std::rotr(a, 13) ^ std::rotr(a, 22)) + ((a & b) ^ (a & c) ^ (b & c));
        h = g, g = f, f = e, e = d + t1, d = c, c = b, b = a, a = t1 + t2;
    }
    const std::array<uint32_t, 8> add = {a, b, c, d, e, f, g, h};
    for (size_t i = 0; i < 8; i++) h_[i] += add[i];
}

void Sha256::add(const void* data, size_t size) {
    const auto* p = static_cast<const unsigned char*>(data);
    size_t have = size_ % 64;
    size_ += size;
    if (have > 0) {
        const size_t n = std::min(size, 64 - have);
        std::memcpy(rest_.data() + have, p, n);
        p += n, size -= n, have += n;
        if (have < 64) return;
        block(rest_.data());
    }
    for (; size >= 64; p += 64, size -= 64) block(p);
    if (size > 0) std::memcpy(rest_.data(), p, size);
}

std::string Sha256::hex() {
    const std::vector<unsigned char> end = padded(rest_.data(), size_);
    for (size_t i = 0; i < end.size(); i += 64) block(end.data() + i);
    return hex_of(h_);
}

std::string sha256(std::string_view bytes) {
    Sha256 s;
    s.add(bytes.data(), bytes.size());
    return s.hex();
}

std::string sha256_of_file(const files::Path& p) {
    std::ifstream in(p, std::ios::binary);
    if (!in) throw Error(files::text(p) + ": cannot be read");
    Sha256 s;
    std::vector<char> part(1 << 16);
    while (in) {
        in.read(part.data(), static_cast<std::streamsize>(part.size()));
        s.add(part.data(), static_cast<size_t>(in.gcount()));
    }
    if (in.bad()) throw Error(files::text(p) + ": cannot be read");
    return s.hex();
}

std::string sha1(std::string_view bytes) {
    std::array<uint32_t, 5> h = {0x67452301, 0xefcdab89, 0x98badcfe, 0x10325476, 0xc3d2e1f0};
    const auto take = [&](const unsigned char* p) {
        std::array<uint32_t, 80> w;
        for (size_t i = 0; i < 16; i++) w[i] = big(p + 4 * i);
        for (size_t i = 16; i < 80; i++) w[i] = std::rotl(w[i - 3] ^ w[i - 8] ^ w[i - 14] ^ w[i - 16], 1);
        auto [a, b, c, d, e] = h;
        for (size_t i = 0; i < 80; i++) {
            const uint32_t f = i < 20 ? ((b & c) | (~b & d)) + 0x5a827999 : i < 40 ? (b ^ c ^ d) + 0x6ed9eba1 : i < 60 ? ((b & c) | (b & d) | (c & d)) + 0x8f1bbcdc : (b ^ c ^ d) + 0xca62c1d6;
            const uint32_t t = std::rotl(a, 5) + f + e + w[i];
            e = d, d = c, c = std::rotl(b, 30), b = a, a = t;
        }
        h[0] += a, h[1] += b, h[2] += c, h[3] += d, h[4] += e;
    };
    const auto* p = reinterpret_cast<const unsigned char*>(bytes.data());
    const size_t whole = bytes.size() / 64 * 64;
    for (size_t i = 0; i < whole; i += 64) take(p + i);
    const std::vector<unsigned char> end = padded(p + whole, bytes.size());
    for (size_t i = 0; i < end.size(); i += 64) take(end.data() + i);
    return hex_of(h);
}

}  // namespace stonebreak::terrain
