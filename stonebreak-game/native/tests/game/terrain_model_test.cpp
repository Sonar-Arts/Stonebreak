// The terrain model without a model: made-up tiles and a made-up machine. What the Java before it did is held by the parity tests of
// stonebreak-game; here is what those cannot see.
#include "check.hpp"

#include "game/terrain_model/columns.hpp"
#include "game/terrain_model/digest.hpp"
#include "game/terrain_model/pipe.hpp"
#include "game/terrain_model/text.hpp"
#include "game/terrain_model/zip.hpp"

#include "game/abi.hpp"

#include <atomic>
#include <future>
#include <random>

using namespace stonebreak;
using namespace stonebreak::terrain;
using namespace std::chrono_literals;

namespace {

// ---- A machine and a terrain library ------------------------------------------------------------------------------------------------------------

struct Fake {
    std::map<std::string, std::string> properties;
    std::string file;  // what a download gives
    int32_t status = 200;
    std::atomic<int> tiles{0}, closed{0};
    std::promise<void> begun, go;
    bool held = false;
} fake;

struct Made {
    std::vector<int16_t> values;
};

int32_t property(void*, const char* name, sbg_bytes* out) {
    const auto p = fake.properties.find(name);
    if (p == fake.properties.end()) return 0;
    sbg_bytes_put(out, p->second.data(), static_cast<int64_t>(p->second.size()));
    return 1;
}
int32_t run(void*, const char* const*, int32_t, int32_t, int32_t* code, sbg_bytes* out) {
    *code = 0;
    const std::string_view text = "A card, 24564";
    sbg_bytes_put(out, text.data(), static_cast<int64_t>(text.size()));
    return SBG_OK;
}
int32_t download(void*, const char*, int32_t, int32_t, sbg_download* to, sbg_bytes*) {
    for (size_t at = 0; at < fake.file.size(); at += 1000) {
        const std::string_view part = std::string_view(fake.file).substr(at, 1000);
        if (sbg_download_put(to, part.data(), static_cast<int64_t>(part.size())) != SBG_OK) break;
    }
    return fake.status;
}

sbtg_terrain* const kTerrain = reinterpret_cast<sbtg_terrain*>(&fake);

int32_t make_tile(sbtg_terrain*, int32_t, int64_t, int32_t x, int32_t, int32_t, sbtg_tile** out) {
    if (fake.held && fake.tiles == 0) {
        fake.begun.set_value();
        fake.go.get_future().wait();
    }
    fake.tiles++;
    auto* t = new Made{std::vector<int16_t>(4 * PLANES, static_cast<int16_t>(x))};
    *out = reinterpret_cast<sbtg_tile*>(t);
    return 0;
}

int32_t maker(void*, sbg_tile_maker* m, sbg_bytes*) {
    m->last_error = [] { return "nothing"; };
    m->open = [](const char*, const char*, const sbtg_terrain_options*) { return kTerrain; };
    m->close = [](sbtg_terrain*) { fake.closed++; };
    m->info = [](sbtg_terrain*) { return "{\"model_id\":\"fake\"}"; };
    m->warmup = [](sbtg_terrain*) { return 0; };
    m->set_world = [](sbtg_terrain*, int32_t, const char*) { return 0; };
    m->set_lanes = [](sbtg_terrain*, int32_t) { return 0; };
    m->lanes = [](sbtg_terrain*) { return 1; };
    m->tile = make_tile;
    m->tile_lane = nullptr;
    m->planes = [](const sbtg_tile* t, int32_t* planes, int32_t* rows, int32_t* cols) {
        *planes = PLANES;
        *rows = *cols = 2;
        return static_cast<const int16_t*>(reinterpret_cast<const Made*>(t)->values.data());
    };
    m->surface_count = [](const sbtg_tile*) { return 0; };
    m->surface_name = nullptr;
    m->surface = nullptr;
    m->tile_free = [](sbtg_tile* t) { delete reinterpret_cast<Made*>(t); };
    m->stats = [](sbtg_terrain*, char* out, int32_t cap) { return abi::give(std::string_view("{}"), out, cap); };
    m->release = [](sbtg_terrain*) { return 0; };
    m->trim = [](sbtg_terrain*) { return 0; };
    return SBG_OK;
}

const sbg_model_host kHost = {nullptr, property, run, download, maker, "/lib/engine.so", "/lib/terrain.so", 65536, 16, 0};

struct Folder {
    files::Path path;
    Folder() {
        std::random_device r;
        path = std::filesystem::temp_directory_path() / ("sb-terrain-model-" + std::to_string(r()));
        files::make_folders(path);
    }
    ~Folder() { files::remove_tree(path); }
};

// ---- Parts -----------------------------------------------------------------------------------------------------------------------------------------

void digests_and_numbers() {
    CHECK(sha256("") == "e3b0c44298fc1c149afbf4c8996fb92427ae41e4649b934ca495991b7852b855");
    CHECK(sha256("abc") == "ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad");
    CHECK(sha1("abc") == "a9993e364706816aba3e25717850c26c9cd0d89d");
    for (const size_t n : {55u, 56u, 63u, 64u, 65u, 127u, 1000u}) {  // in one piece and in many
        const std::string text(n, 'x');
        Sha256 s;
        for (size_t i = 0; i < n; i += 7) s.add(text.data() + i, std::min<size_t>(7, n - i));
        CHECK(s.hex() == sha256(text));
    }
    // Java rounds the digits it shows, halves up: 0.15 is 0.2, where printf has 0.1.
    CHECK(fixed(0.15, 1) == "0.2" && fixed(0.25, 1) == "0.3" && fixed(9.96, 1) == "10.0" && fixed(0.04, 1) == "0.0" && fixed(85.5, 0) == "86" && fixed(1234.0, 1) == "1234.0");
    CHECK(decode_long("0x10") == 16 && decode_long("-010") == -8 && decode_long("#f") == 15 && decode_long("7") == 7 && !decode_long("") && !decode_long("1 ") && !decode_long("--1"));
}

void u16(std::string& s, size_t v) {
    s += static_cast<char>(v & 0xFF);
    s += static_cast<char>(v >> 8 & 0xFF);
}
void u32(std::string& s, size_t v) {
    u16(s, v & 0xFFFF);
    u16(s, v >> 16);
}

// An archive of files as they are.
std::string archive(const std::map<std::string, std::string>& all) {
    std::string out, list;
    for (const auto& [name, text] : all) {
        const size_t at = out.size();
        const auto head = [&](std::string& s) {
            for (const size_t v : {20u, 0u, 0u, 0u, 0u}) u16(s, v);
            u32(s, 0);
            u32(s, text.size());
            u32(s, text.size());
            u16(s, name.size());
            u16(s, 0);
        };
        out += "PK\x03\x04";
        head(out);
        out += name + text;
        list += "PK\x01\x02";
        u16(list, 20);
        head(list);
        for (int i = 0; i < 3; i++) u16(list, 0);
        u32(list, 0);
        u32(list, at);
        list += name;
    }
    const size_t at = out.size();
    out += list + "PK\x05\x06";
    u32(out, 0);
    u16(out, all.size());
    u16(out, all.size());
    u32(out, list.size());
    u32(out, at);
    u16(out, 0);
    return out;
}

void a_compiler_that_is_downloaded() {
    const Folder folder;
    const Machine machine(kHost);
    const Places places(machine);
    const Nvrtc nvrtc(machine, places);
    const std::string library(5000, 'l');
    fake.file = archive({{"nvidia/cuda_nvrtc/lib64/lib.so", library}, {"nvidia/cuda_nvrtc/lib64/builtins.so", "b"}, {"nvidia/cuda_nvrtc/nvrtc.h", "h"}});
    Wheel wheel{"https://example.org/w.whl", sha256(fake.file), static_cast<int64_t>(fake.file.size()), "lib.so", {{"lib.so", sha256(library)}, {"builtins.so", sha256("b")}}};
    const files::Path to = folder.path / "nvrtc" / "12";
    std::vector<std::string> said, noted;
    const auto get = [&] {
        nvrtc.download(wheel, to, [&](const std::string& line) { noted.push_back(line); }, [&](const std::string& text, double) { said.push_back(text); });
    };
    get();
    CHECK(files::read(to / "lib.so") == library && files::read(to / "builtins.so") == "b" && !files::exists(to / "nvrtc.h"));
    CHECK(verify(to, wheel.files) && files::list(to.parent_path()).size() == 1);  // nothing is left beside it
    CHECK(said.size() == 7 && said[0] == "Downloading the CUDA compiler: 0 / 0 MB" && said.back() == "Unpacking the CUDA compiler");
    CHECK(noted.size() == 2 && noted[0] == "downloading https://example.org/w.whl");
    // Another file, or one with other contents, does not take the place of a good one.
    wheel.sha256 = std::string(64, '0');
    CHECK(throws<Error>(get));
    wheel.sha256 = sha256(fake.file);
    wheel.files["lib.so"] = std::string(64, '0');
    CHECK(throws<Error>(get));
    CHECK(files::read(to / "lib.so") == library && files::list(to.parent_path()).size() == 1);
}

void what_is_shown_of_its_memory() {
    VramWatch watch;
    int asked = 0;
    std::optional<std::string> status;
    const auto look = [&](int64_t ms) {
        return watch.latest(ms, [&] {
            asked++;
            return status;
        });
    };
    CHECK(!look(10'000) && asked == 1);
    status = R"({"vram":{"device":"cuda:1","process_bytes":7}})";
    CHECK(!look(10'999) && asked == 1);  // not asked again within a second
    CHECK(look(11'000)->process == 7 && asked == 2);
    status = R"({"vram":{"device":"cuda:1","process_bytes":8}})";
    CHECK(look(11'500)->process == 7 && look(12'000)->process == 8 && asked == 3);
    status.reset();  // the pipeline is gone, and so is the section
    CHECK(!look(13'000) && !look(13'001));
}

// ---- Waiting ---------------------------------------------------------------------------------------------------------------------------------------

void who_waits_for_the_far_terrain_is_let_go() {
    const auto cache = std::make_shared<TileCache>([](const std::shared_ptr<TileAsk>&, int64_t, int32_t, int32_t, int32_t, int32_t) {}, 1, 1, 0, 16, 8);
    const auto gate = std::make_shared<Gate>();
    std::atomic<int> let_go{0};
    std::vector<std::thread> waiting;
    for (int i = 0; i < 4; i++) {
        waiting.emplace_back([&, i] {
            const Deferred d(3, gate);
            try {
                cache->tile(i % 2 * 16, 0);
            } catch (const TileError& e) {
                if (e.result() == SBG_TILE_CANCELLED) let_go++;
            }
        });
    }
    auto other = std::async(std::launch::async, [&] { return throws<TileError>([&] { cache->tile(0, 0); }); });
    std::this_thread::sleep_for(20ms);
    gate->close();
    for (std::thread& t : waiting) t.join();
    CHECK(let_go == 4);
    CHECK(other.wait_for(10ms) == std::future_status::timeout);  // who waits without the gate still does
    const Deferred d(3, gate);
    CHECK(throws<TileError>([&] { cache->tile(64, 0); }));  // and nobody begins to wait any more
    cache->close();
    CHECK(other.get());
}

void a_world_is_left_while_a_tile_is_made() {
    const Folder folder;
    fake.properties = {{"user.dir", files::text(folder.path)}, {"stonebreak.terrain.nvrtc", "/lib/nvrtc.so"}, {"stonebreak.tgmpipe.device", "cuda:0"}};
    files::make_folders(folder.path / "Models/DaedalusTGM-Exp/checkpoints/exp2-r3/native");
    files::write(folder.path / "Models/DaedalusTGM-Exp/checkpoints/exp2-r3/native/manifest.json", "{}");
    fake.held = true;
    sbg_model* model = sbg_model_create(&kHost);
    CHECK(model != nullptr && sbg_model_start(model, nullptr, nullptr) == SBG_OK);
    sbg_tiles* tiles = sbg_tiles_create(model, 5, 1, 0, 0, 0, 2, 0);
    auto first = std::async(std::launch::async, [&] {
        const sbg_tile* t = nullptr;
        const int32_t result = sbg_tiles_get(tiles, 256, 0, &t);
        const bool good = result == SBG_OK && t->tile_x == 1 && t->height[3] == 1;
        sbg_tile_release(t);
        return good;
    });
    fake.begun.get_future().wait();
    auto second = std::async(std::launch::async, [&] {
        const sbg_tile* t = nullptr;
        return sbg_tiles_get(tiles, 512, 0, &t);
    });
    std::this_thread::sleep_for(20ms);
    auto stop = std::async(std::launch::async, [&] { return sbg_model_stop(model); });
    CHECK(stop.wait_for(50ms) == std::future_status::timeout && fake.closed == 0);  // the model is not taken away from under it
    fake.go.set_value();
    CHECK(stop.get() == SBG_OK && first.get() && second.get() == SBG_TILE_FAILED && fake.closed == 1 && fake.tiles == 1);
    CHECK(sbg_model_is_shut_down(model) == 1);
    sbg_tiles_destroy(tiles);
    // And it comes back.
    CHECK(sbg_model_start(model, nullptr, nullptr) == SBG_OK && sbg_model_is_shut_down(model) == 0);
    sbg_model_destroy(model);
    CHECK(fake.closed == 2);
}

// Many threads on few tiles of a cache that is too small, while another one is closed under them.
void everybody_at_once() {
    const auto count = std::make_shared<std::atomic<int>>(0);
    const TileFetch fetch = [count](const std::shared_ptr<TileAsk>& ask, int64_t, int32_t x, int32_t z, int32_t, int32_t) {
        ++*count;
        const std::vector<int16_t> plane(256, static_cast<int16_t>(x));
        sbg_tile t{};
        t.tile_x = x, t.tile_z = z, t.x0 = x * 16, t.z0 = z * 16, t.rows = t.cols = 16;
        t.height = t.biome = t.water = plane.data();
        if (x % 5 == 4) ask->refuse(failed("no"));
        else ask->answer(TileRef(Tile::copy(t)));
    };
    const auto cache = std::make_shared<TileCache>(fetch, 1, 1, 0, 16, 4);
    cache->grow(8);
    std::atomic<int> wrong{0}, refused{0};
    std::atomic<bool> closed{false};
    std::vector<std::thread> all;
    for (int n = 0; n < 8; n++) {
        all.emplace_back([&, n] {
            std::minstd_rand r(static_cast<unsigned>(n + 1));
            for (int i = 0; i < 4000; i++) {
                const auto x = static_cast<int32_t>(r() % 192), tile = x / 16;
                try {
                    if (cache->tile(x, 3)->height[0] != tile) wrong++;
                } catch (const TileError& e) {
                    if (e.result() == SBG_TILE_FAILED ? tile % 5 != 4 : !closed) wrong++;
                    refused++;
                }
                if (n == 0 && i == 3900) {
                    closed = true;
                    cache->close();
                }
            }
        });
    }
    for (std::thread& t : all) t.join();
    CHECK(wrong == 0 && refused > 1000 && *count > 100 && cache->kept() == 8);
}

}  // namespace

int main() {
    digests_and_numbers();
    a_compiler_that_is_downloaded();
    what_is_shown_of_its_memory();
    who_waits_for_the_far_terrain_is_let_go();
    a_world_is_left_while_a_tile_is_made();
    everybody_at_once();
    return report();
}
