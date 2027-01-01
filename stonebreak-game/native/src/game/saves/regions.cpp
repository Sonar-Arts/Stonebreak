#include "game/saves/regions.hpp"

#include "game/error.hpp"
#include "game/saves/files.hpp"
#include "game/saves/records.hpp"
#include "game/saves/text.hpp"

#include <algorithm>
#include <array>
#include <fstream>

namespace fs = std::filesystem;

namespace stonebreak::saves {

namespace {

constexpr int64_t kSector = 4096;
constexpr int64_t kFixed = 64;  // bytes of a header before its entries
constexpr int64_t kEntry = 24;

template <class T>
T little(std::string_view s, size_t at) {
    std::make_unsigned_t<T> v = 0;
    for (size_t i = 0; i < sizeof(T); i++) v = static_cast<std::make_unsigned_t<T>>(v | static_cast<std::make_unsigned_t<T>>(static_cast<std::make_unsigned_t<T>>(static_cast<unsigned char>(s[at + i])) << (8 * i)));
    return static_cast<T>(v);
}

uint32_t crc32c(std::string_view s) {
    static const auto kTable = [] {
        std::array<uint32_t, 256> t{};
        for (uint32_t i = 0; i < 256; i++) {
            uint32_t c = i;
            for (int k = 0; k < 8; k++) c = (c & 1) != 0 ? c >> 1 ^ 0x82F63B78u : c >> 1;
            t[i] = c;
        }
        return t;
    }();
    uint32_t c = ~0u;
    for (const char b : s) c = kTable[(c ^ static_cast<unsigned char>(b)) & 255] ^ c >> 8;
    return ~c;
}

struct Header {
    Region region;
    int64_t sectors = 0;
};

std::string part(std::ifstream& in, int64_t at, int64_t size) {
    std::string out(static_cast<size_t>(size), '\0');
    in.clear();
    in.seekg(at);
    in.read(out.data(), size);
    if (in.gcount() != size) throw Error("unexpected end of file");
    return out;
}

std::optional<Header> header(std::ifstream& in, int64_t at, int64_t size) {
    if (at + kFixed > size) return std::nullopt;
    const std::string fixed = part(in, at, kFixed);
    if (!fixed.starts_with("CVRG") || little<uint16_t>(fixed, 4) != 1) return std::nullopt;
    Header h;
    h.region.kind = little<uint16_t>(fixed, 6);
    h.region.cube_edge = little<int32_t>(fixed, 8);
    h.region.region_edge = little<int32_t>(fixed, 12);
    const int64_t count = little<int32_t>(fixed, 16);
    h.sectors = little<int32_t>(fixed, 20);
    if ((h.region.kind != SBG_REGION_CUBES && h.region.kind != SBG_REGION_COLUMNS) || count <= 0 || count > 4096 || h.sectors <= 0 || h.sectors > 64) return std::nullopt;
    const int64_t length = kFixed + kEntry * count;
    if (length + 4 > h.sectors * kSector || at + length + 4 > size) return std::nullopt;
    const std::string body = part(in, at, length + 4);
    if (crc32c(std::string_view(body).substr(0, static_cast<size_t>(length))) != little<uint32_t>(body, static_cast<size_t>(length))) return std::nullopt;
    h.region.generation = little<int64_t>(body, 24);
    h.region.x = little<int64_t>(body, 32);
    h.region.y = little<int64_t>(body, 40);
    h.region.z = little<int64_t>(body, 48);
    for (int64_t i = 0; i < count; i++) {
        const auto e = static_cast<size_t>(kFixed + i * kEntry);
        if ((little<uint32_t>(body, e + 20) & 1) == 0) continue;
        h.region.present.push_back(static_cast<int32_t>(i));
        h.region.stored += little<uint32_t>(body, e + 8);
        h.region.raw += little<uint32_t>(body, e + 12);
    }
    return h;
}

}  // namespace

Region Region::read(const fs::path& file) {
    std::error_code error;
    const auto size = static_cast<int64_t>(fs::file_size(file, error));
    std::ifstream in(file, std::ios::binary);
    if (error || !in) throw Error(utf8_of(file));
    const auto first = header(in, 0, size);
    const int64_t sectors = first ? first->sectors : file.extension() == ".cvc" ? 7 : 4;
    const auto second = header(in, sectors * kSector, size);
    if (!first && !second) throw Error(utf8_of(file.filename()) + ": no valid header slot");
    Region r = (!first || (second && second->region.generation > first->region.generation) ? second : first)->region;
    r.both = first && second;
    return r;
}

std::vector<int64_t> Region::cubes() const {
    std::vector<int64_t> out;
    out.reserve(present.size() * 3);
    const auto at = [&](int64_t region, int32_t inside) {
        return static_cast<int64_t>(static_cast<uint64_t>(region) * static_cast<uint64_t>(static_cast<int64_t>(region_edge)) + static_cast<uint64_t>(inside));
    };
    for (const int32_t i : present) {
        out.push_back(at(x, i & 7));
        out.push_back(at(y, i >> 6 & 7));
        out.push_back(at(z, i >> 3 & 7));
    }
    return out;
}

std::vector<fs::path> region_files(const fs::path& cubes) {
    std::vector<fs::path> out;
    std::error_code error;
    if (!fs::is_directory(cubes, error)) return out;
    try {
        for (const auto& entry : fs::directory_iterator(cubes)) {
            const fs::path kind = entry.path().extension();
            if ((kind == ".cvr" || kind == ".cvc") && fs::is_regular_file(entry.path(), error)) out.push_back(entry.path());
        }
    } catch (const fs::filesystem_error& e) {
        throw Error(utf8_of(cubes) + ": " + e.code().message());
    }
    std::sort(out.begin(), out.end(), [](const fs::path& a, const fs::path& b) { return a.native() < b.native(); });
    return out;
}

int64_t cube_count(const fs::path& cubes) {
    int64_t n = 0;
    try {
        for (const fs::path& file : region_files(cubes)) {
            if (file.extension() != ".cvr") continue;
            try {
                n += static_cast<int64_t>(Region::read(file).present.size());
            } catch (const Error&) {  // the store sets it aside when it writes there next
            }
        }
    } catch (const Error&) {
        return n;
    }
    return n;
}

StoreReport check_store(const fs::path& world) {
    StoreReport r;
    const fs::path cubes = world / "cubes";
    try {
        for (const fs::path& file : region_files(cubes)) {
            r.files++;
            try {
                const Region region = Region::read(file);
                if (region.cube_edge != SBG_SAVE_CUBE_EDGE) {
                    r.problems.push_back(utf8_of(file.filename()) + ": cube edge " + std::to_string(region.cube_edge) + " (expected " + std::to_string(SBG_SAVE_CUBE_EDGE) + ")");
                }
                const bool of_cubes = region.kind == SBG_REGION_CUBES;
                (of_cubes ? r.cube_files : r.column_files)++;
                (of_cubes ? r.cubes : r.columns) += static_cast<int64_t>(region.present.size());
                r.stored += region.stored;
                r.raw += region.raw;
            } catch (const Error& e) {
                r.problems.push_back(std::string("unreadable region ") + e.what());
            }
        }
    } catch (const Error& e) {
        r.problems.push_back("cannot list " + utf8_of(cubes) + ": " + e.what());
    }
    const fs::path table = cubes / "block_states.txt";
    std::error_code error;
    if (fs::is_regular_file(table, error)) {
        try {
            const std::string names = read_file(table);
            if (repaired(names) != names) throw Error("it is no UTF-8");
            for (size_t i = 0; i < names.size(); i++) {
                const bool end = names[i] == '\n' || names[i] == '\r';
                if (!end && (i == 0 || names[i - 1] == '\n' || names[i - 1] == '\r')) r.block_states++;
            }
        } catch (const Error& e) {
            r.problems.push_back(std::string("block-state table unreadable: ") + e.what());
        }
    } else if (r.cubes > 0) {
        r.problems.push_back("block-state table missing (block_states.txt)");
    }
    return r;
}

std::optional<std::string> check_cube_bytes(const Content& content, std::string_view bytes) {
    if (bytes.empty()) return std::nullopt;
    const auto all = static_cast<int64_t>(bytes.size());
    const auto take = [&](size_t n) {
        if (bytes.size() < n) throw Error("it ends early");
        const std::string_view out = bytes.substr(0, n);
        bytes.remove_prefix(n);
        return out;
    };
    const auto number = [&](size_t n) {
        int64_t v = 0;
        for (const char c : take(n)) v = v << 8 | static_cast<unsigned char>(c);
        return v;
    };
    try {
        if (take(4) != "SBC1") return "game blob has no SBC1 magic";
        const int64_t sections = number(2);
        for (int64_t i = 0; i < sections; i++) {
            const std::string_view name = take(static_cast<size_t>(number(2)));
            const auto length = static_cast<int32_t>(static_cast<uint32_t>(number(4)));
            if (length < 0 || length > all) return "game blob section " + std::to_string(i) + " has a bad length " + std::to_string(length);
            const std::string_view section = take(static_cast<size_t>(length));
            if (name != "entities") continue;
            try {
                read_entities(content, section);
            } catch (const Error& e) {
                return std::string("entity section unreadable (") + e.what() + ")";
            }
        }
        if (!bytes.empty()) return "game blob has " + std::to_string(bytes.size()) + " trailing bytes";
        return std::nullopt;
    } catch (const Error& e) {
        return std::string("game blob truncated (") + e.what() + ")";
    }
}

}  // namespace stonebreak::saves
