#include "game/terrain_model/zip.hpp"

#include "game/error.hpp"

#include <algorithm>
#include <array>
#include <cstdint>
#include <fstream>
#include <vector>

namespace stonebreak::terrain {

namespace {

class Inflater {
public:
    Inflater(std::string_view in, const std::function<void(std::string_view)>& out) : in_(in), out_(out) { window_.reserve(kPart + kWindow); }

    void run() {
        bool last = false;
        while (!last) {
            last = bits(1) != 0;
            switch (bits(2)) {
                case 0: stored(); break;
                case 1: coded(fixed_lengths(), fixed_distances()); break;
                case 2: dynamic(); break;
                default: throw Error("zip: an unknown kind of block");
            }
        }
        give(0);
    }

private:
    static constexpr size_t kWindow = 32768, kPart = 1 << 20;
    static constexpr int kLongest = 15;

    // Canonical codes: how many there are of each length, and the symbols in their order.
    struct Codes {
        std::array<uint16_t, kLongest + 1> count{};
        std::vector<uint16_t> symbols;

        explicit Codes(const std::vector<uint8_t>& lengths) : symbols(lengths.size()) {
            for (const uint8_t n : lengths) count[n]++;
            count[0] = 0;
            std::array<uint16_t, kLongest + 2> at{};
            for (size_t n = 1; n <= kLongest; n++) at[n + 1] = static_cast<uint16_t>(at[n] + count[n]);
            for (size_t s = 0; s < lengths.size(); s++) {
                if (lengths[s] != 0) symbols[at[lengths[s]]++] = static_cast<uint16_t>(s);
            }
        }
    };

    uint32_t bits(int n) {
        while (have_ < n) {
            if (at_ >= in_.size()) throw Error("zip: it ends early");
            hold_ |= uint32_t{static_cast<unsigned char>(in_[at_++])} << have_;
            have_ += 8;
        }
        const uint32_t v = hold_ & ((1u << n) - 1);
        hold_ >>= n;
        have_ -= n;
        return v;
    }

    uint16_t symbol(const Codes& codes) {
        int code = 0, first = 0, index = 0;
        for (size_t n = 1; n <= kLongest; n++) {
            code |= static_cast<int>(bits(1));
            const int count = codes.count[n];
            if (code - count < first) return codes.symbols[static_cast<size_t>(index + code - first)];
            index += count;
            first = (first + count) << 1;
            code <<= 1;
        }
        throw Error("zip: an unknown code");
    }

    // Keeps what a later copy can reach.
    void give(size_t keep) {
        if (window_.size() <= keep) return;
        const size_t n = window_.size() - keep;
        out_(std::string_view(window_.data() + given_, window_.size() - given_));
        window_.erase(window_.begin(), window_.begin() + static_cast<std::ptrdiff_t>(n));
        given_ = window_.size();
    }

    void put(char c) {
        window_.push_back(c);
        if (window_.size() >= kPart) give(kWindow);
    }

    void stored() {
        hold_ = 0;
        have_ = 0;
        const uint32_t n = bits(16), check = bits(16);
        if ((n ^ 0xFFFF) != check || at_ + n > in_.size()) throw Error("zip: a broken block");
        for (uint32_t i = 0; i < n; i++) put(in_[at_++]);
    }

    void coded(const Codes& lengths, const Codes& distances) {
        constexpr std::array<uint16_t, 29> base = {3, 4, 5, 6, 7, 8, 9, 10, 11, 13, 15, 17, 19, 23, 27, 31, 35, 43, 51, 59, 67, 83, 99, 115, 131, 163, 195, 227, 258};
        constexpr std::array<uint8_t, 29> more = {0, 0, 0, 0, 0, 0, 0, 0, 1, 1, 1, 1, 2, 2, 2, 2, 3, 3, 3, 3, 4, 4, 4, 4, 5, 5, 5, 5, 0};
        constexpr std::array<uint16_t, 30> back = {1, 2, 3, 4, 5, 7, 9, 13, 17, 25, 33, 49, 65, 97, 129, 193, 257, 385, 513, 769, 1025, 1537, 2049, 3073, 4097, 6145, 8193, 12289, 16385, 24577};
        constexpr std::array<uint8_t, 30> further = {0, 0, 0, 0, 1, 1, 2, 2, 3, 3, 4, 4, 5, 5, 6, 6, 7, 7, 8, 8, 9, 9, 10, 10, 11, 11, 12, 12, 13, 13};
        while (true) {
            size_t s = symbol(lengths);
            if (s < 256) {
                put(static_cast<char>(s));
                continue;
            }
            if (s == 256) return;
            s -= 257;
            if (s >= base.size()) throw Error("zip: an unknown length");
            const uint32_t n = base[s] + bits(more[s]);
            const size_t d = symbol(distances);
            if (d >= back.size()) throw Error("zip: an unknown distance");
            const size_t distance = back[d] + bits(further[d]);
            if (distance > window_.size()) throw Error("zip: a copy from before the start");
            for (uint32_t i = 0; i < n; i++) put(window_[window_.size() - distance]);
        }
    }

    void dynamic() {
        constexpr std::array<uint8_t, 19> order = {16, 17, 18, 0, 8, 7, 9, 6, 10, 5, 11, 4, 12, 3, 13, 2, 14, 1, 15};
        const size_t literals = bits(5) + 257, distances = bits(5) + 1, codes = bits(4) + 4;
        std::vector<uint8_t> lengths(19);
        for (size_t i = 0; i < codes; i++) lengths[order[i]] = static_cast<uint8_t>(bits(3));
        const Codes of_lengths(lengths);
        lengths.clear();
        while (lengths.size() < literals + distances) {
            const uint16_t s = symbol(of_lengths);
            if (s < 16) {
                lengths.push_back(static_cast<uint8_t>(s));
                continue;
            }
            if (s == 16 && lengths.empty()) throw Error("zip: nothing to repeat");
            const uint8_t what = s == 16 ? lengths.back() : uint8_t{0};
            const size_t times = s == 16 ? 3 + bits(2) : s == 17 ? 3 + bits(3) : 11 + bits(7);
            lengths.insert(lengths.end(), times, what);
        }
        if (lengths.size() != literals + distances) throw Error("zip: too many lengths");
        const auto split = lengths.begin() + static_cast<std::ptrdiff_t>(literals);
        coded(Codes({lengths.begin(), split}), Codes({split, lengths.end()}));
    }

    static const Codes& fixed_lengths() {
        static const Codes& codes = *new Codes([] {
            std::vector<uint8_t> n(288, 8);
            std::fill(n.begin() + 144, n.begin() + 256, uint8_t{9});
            std::fill(n.begin() + 256, n.begin() + 280, uint8_t{7});
            return n;
        }());
        return codes;
    }
    static const Codes& fixed_distances() {
        static const Codes& codes = *new Codes(std::vector<uint8_t>(30, 5));
        return codes;
    }

    std::string_view in_;
    const std::function<void(std::string_view)>& out_;
    std::vector<char> window_;
    size_t given_ = 0;  // of the window, from its start
    size_t at_ = 0;
    uint32_t hold_ = 0;
    int have_ = 0;
};

class Reader {
public:
    explicit Reader(std::string_view s) : s_(s) {}
    uint32_t u16(size_t at) const { return byte(at) | byte(at + 1) << 8; }
    uint32_t u32(size_t at) const { return u16(at) | u16(at + 2) << 16; }
    std::string_view part(size_t at, size_t n) const {
        if (at > s_.size() || n > s_.size() - at) throw Error("zip: it ends early");
        return s_.substr(at, n);
    }

private:
    uint32_t byte(size_t at) const {
        if (at >= s_.size()) throw Error("zip: it ends early");
        return static_cast<unsigned char>(s_[at]);
    }
    std::string_view s_;
};

}  // namespace

void inflate(std::string_view deflated, const std::function<void(std::string_view)>& out) { Inflater(deflated, out).run(); }

void unzip(const files::Path& archive, const std::function<std::optional<files::Path>(std::string_view name)>& where) {
    const std::optional<std::string> bytes = files::read(archive);
    if (!bytes) throw Error(files::text(archive) + ": cannot be read");
    const size_t end = bytes->rfind("PK\x05\x06");
    if (end == std::string::npos) return;
    const Reader zip(*bytes);
    const uint32_t count = zip.u16(end + 10);
    size_t at = zip.u32(end + 16);
    for (uint32_t i = 0; i < count; i++) {
        if (zip.u32(at) != 0x02014b50) throw Error("zip: a broken list of files");
        const uint32_t method = zip.u16(at + 10), packed = zip.u32(at + 20), size = zip.u32(at + 24), local = zip.u32(at + 42);
        const uint32_t name = zip.u16(at + 28);
        const std::optional<files::Path> to = where(zip.part(at + 46, name));
        at += size_t{46} + name + zip.u16(at + 30) + zip.u16(at + 32);
        if (!to) continue;
        const std::string_view data = zip.part(size_t{local} + 30 + zip.u16(local + 26) + zip.u16(local + 28), packed);
        std::ofstream file(*to, std::ios::binary | std::ios::trunc);
        uint64_t written = 0;
        const auto put = [&](std::string_view part) {
            file.write(part.data(), static_cast<std::streamsize>(part.size()));
            written += part.size();
        };
        if (method == 0) put(data);
        else if (method == 8) inflate(data, put);
        else throw Error("zip: an unknown way of packing");
        file.close();
        if (!file) throw Error(files::text(*to) + ": cannot be written");
        if (written != size) throw Error("zip: a file of the wrong size");
    }
}

}  // namespace stonebreak::terrain
