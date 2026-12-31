// Proof B: C# (.NET 11) inside a C++ program, from a private runtime folder, beside the engine's libraries.
// Usage: dotnet_host <folder with runtime/, engine/, Host.dll, v1/, v2/> [leave-running]
#include "../shared/libraries.hpp"

#include <cenda/entity.h>
#include <cenda/kernels.h>
#include <cenda/voxel_world.h>
#include <coreclr_delegates.h>
#include <hostfxr.h>
#include <mason/container.h>
#include <mason/paint.h>
#include <mason/platform.h>

#include <atomic>
#include <chrono>
#include <cstdio>
#include <cstdlib>
#include <cstring>
#include <filesystem>
#include <string>
#include <thread>
#include <type_traits>
#include <utility>
#include <vector>
#include <xmmintrin.h>
#if !defined(_WIN32)
#include <csignal>
#endif

namespace fs = std::filesystem;
using Clock = std::chrono::steady_clock;

namespace {

int failed = 0;
void check(bool ok, const char* what) {
    std::printf("%s  %s\n", ok ? "ok  " : "FAIL", what);
    std::fflush(stdout);
    failed += !ok;
}
[[noreturn]] void give_up(const std::string& why) {
    std::printf("FAIL  %s\n", why.c_str());
    std::fflush(stdout);
    std::_Exit(1);
}
double ms(Clock::time_point from) { return std::chrono::duration<double, std::milli>(Clock::now() - from).count(); }
std::string utf8(const fs::path& p) {
    const auto s = p.generic_u8string();
    return {reinterpret_cast<const char*>(s.data()), s.size()};
}
bool in_folder(std::string path, std::string folder) {
#if defined(_WIN32)
    for (std::string* s : {&path, &folder})
        for (char& c : *s) c = static_cast<char>(std::tolower(static_cast<unsigned char>(c)));
#endif
    return path.rfind(folder + "/", 0) == 0;
}

// ---- the engine -------------------------------------------------------------------------------------------------------

#define KERNELS(X) \
    X(ck_abi_version) X(ck_noise_simplex_fbm) X(ck_noise_destroy) X(ck_gen_grid_2d) X(ce_abi_version) X(ce_world_create) X(ce_world_destroy) \
    X(ce_type_define) X(ce_spawn) X(ce_count) X(cv_abi_version) X(cv_world_create_with_generator) X(cv_world_destroy) X(cv_block_table_set) \
    X(cv_layer_define) X(cv_get) X(cv_stream_create) X(cv_stream_destroy) X(cv_stream_set_centers) X(cv_stream_tick) X(cv_stream_stats_get) \
    X(cv_test_toy_generator_create) X(cv_test_toy_generator_destroy) X(mct_format_read) X(mct_last_error)
#define PAINT(X) X(mp_abi_version) X(mp_raster_create) X(mp_surface_destroy) X(mp_surface_clear) X(mp_surface_color_at)
#define PLATFORM(X) X(mpl_abi_version) X(mpl_choose_system) X(mpl_start) X(mpl_system) X(mpl_stop)

struct Functions {
#define X(name) std::add_pointer_t<decltype(::name)> name = nullptr;
    KERNELS(X) PAINT(X) PLATFORM(X)
#undef X
} engine;

void* open_engine(const fs::path& folder, const std::string& name) {
#if defined(_WIN32)
    const std::string file = utf8(folder / (name + ".dll"));
#else
    const std::string file = utf8(folder / ("lib" + name + ".so"));
#endif
    void* lib = libs::open(file);
    if (lib == nullptr) give_up(file + ": " + libs::error());
    return lib;
}

void load_engine(const fs::path& folder) {
    void* lib = nullptr;
#define X(name) \
    if ((engine.name = reinterpret_cast<decltype(engine.name)>(libs::symbol(lib, #name))) == nullptr) give_up("the engine has no " #name);
    lib = open_engine(folder, "cenda_kernels");
    KERNELS(X)
    lib = open_engine(folder, "mason_paint");
    PAINT(X)
    lib = open_engine(folder, "mason_platform");
    PLATFORM(X)
#undef X
    if (engine.ck_abi_version() != CK_ABI_VERSION || engine.ce_abi_version() != CE_ABI_VERSION || engine.cv_abi_version() != CV_ABI_VERSION ||
        engine.mp_abi_version() != MP_ABI_VERSION || engine.mpl_abi_version() != MPL_ABI_VERSION) give_up("the engine has another ABI than the SDK");
}

// A piece of land that the engine's worker threads generate.
struct Land {
    const cv_generator* generator = engine.cv_test_toy_generator_create(42);
    cv_world* world = nullptr;
    cv_stream* stream = nullptr;

    explicit Land(int workers) {
        cv_world_desc d{};
        d.min_y = -384;
        d.max_y = 640;
        world = engine.cv_world_create_with_generator(&d, generator);
        if (world == nullptr) give_up("the engine made no world");
        const uint16_t solid = CV_BLOCK_CUBE | CV_BLOCK_OPAQUE | CV_BLOCK_SKY_OPAQUE | CV_BLOCK_VIS_OPAQUE;
        const uint16_t flags[6] = {0, solid, solid, CV_BLOCK_TRANSLUCENT | CV_BLOCK_TRANSPARENT,
                                   CV_BLOCK_CUBE | CV_BLOCK_OPAQUE | CV_BLOCK_VIS_OPAQUE, CV_BLOCK_CUBE | CV_BLOCK_TRANSPARENT};
        engine.cv_block_table_set(world, flags, 6);
        engine.cv_layer_define(world, 0, CV_LAYER_SAVED | CV_LAYER_NETWORK);
        cv_stream_desc s{};
        s.generator = generator;
        s.worker_threads = workers;
        s.mesh_flags = CV_MESH_SMOOTH_LIGHTING | CV_MESH_GREEDY;
        stream = engine.cv_stream_create(world, &s);
        if (stream == nullptr) give_up("the engine made no stream");
    }
    void look_from(int64_t x) const {
        const cv_center c{x, 32, 0, 96, 48, 16, 8};
        engine.cv_stream_set_centers(stream, &c, 1);
    }
    cv_stream_stats tick() const {
        const cv_event* events = nullptr;
        if (engine.cv_stream_tick(stream, nullptr, &events) < 0) give_up("the engine's stream failed");
        cv_stream_stats s{};
        engine.cv_stream_stats_get(stream, &s);
        return s;
    }
    static bool idle(const cv_stream_stats& s) {
        return s.cubes_generating + s.installs_pending + s.cubes_meshing + s.meshes_pending + s.populating + s.unloads_pending + s.cubes_queued +
                   s.plan_pending == 0;
    }
    // Until two more plans have found nothing to do.
    void settle() const {
        const auto from = Clock::now();
        for (int64_t plans = -1;;) {
            const cv_stream_stats s = tick();
            if (!idle(s)) plans = -1;
            else if (plans < 0) plans = s.plans_total;
            else if (s.plans_total >= plans + 2) return;
            if (ms(from) > 60000) give_up("the engine's workers did not finish");
            std::this_thread::sleep_for(std::chrono::milliseconds(1));
        }
    }
    ~Land() {
        engine.cv_stream_destroy(stream); // waits for its workers
        engine.cv_world_destroy(world);
        engine.cv_test_toy_generator_destroy(generator);
    }
    Land(const Land&) = delete;
    Land& operator=(const Land&) = delete;
};

// Workers with something to do for as long as it exists: the viewer moves on whenever the land is there.
struct BusyWorkers {
    Land land{2};
    std::atomic<bool> stop{false};
    std::atomic<int64_t> meshed{0};
    std::thread owner{[this] {
        int64_t x = 0;
        land.look_from(x);
        while (!stop) {
            const cv_stream_stats s = land.tick();
            meshed = s.meshed_total;
            if (Land::idle(s) && s.meshed_total > 0) land.look_from(x += 1000);
            std::this_thread::sleep_for(std::chrono::milliseconds(1));
        }
    }};
    ~BusyWorkers() {
        stop = true;
        owner.join();
    }
};

uint64_t mix(uint64_t hash, uint32_t value) { return (hash ^ value) * 1099511628211u; }

// Questions with known answers, as one hash. Rules.UseEngine asks the same.
uint64_t ask(cv_world* world, ce_world* entities) {
    uint64_t hash = 14695981039346656037u;
    void* noise = engine.ck_noise_simplex_fbm(4, 2.0f, 0.5f, 0.01f);
    float grid[32 * 32];
    if (engine.ck_gen_grid_2d(noise, grid, -400, 250, 32, 32, 1, 1, 1337) != 0) return 0;
    engine.ck_noise_destroy(noise);
    for (const float f : grid) {
        uint32_t bits;
        std::memcpy(&bits, &f, 4);
        hash = mix(hash, bits);
    }
    for (int64_t z = 0; z < 32; z++)
        for (int64_t y = -8; y < 56; y++)
            for (int64_t x = 0; x < 32; x++) hash = mix(hash, static_cast<uint32_t>(engine.cv_get(world, x, y, z)));
    if (engine.ce_spawn(entities, 3, 0, 7, 0, 0, 0) == 0) return 0;
    if (engine.mct_format_read(nullptr) != nullptr) return 0; // throws and catches inside the engine
    for (const char* c = engine.mct_last_error(); *c != 0; c++) hash = mix(hash, static_cast<uint8_t>(*c));
    return hash;
}
// The same on land that is generated for it, so on worker threads.
uint64_t ask_new_land(ce_world* entities) {
    const Land land(2);
    land.look_from(0);
    land.settle();
    return ask(land.world, entities);
}

bool paint_and_platform_answer() {
    mp_surface* s = engine.mp_raster_create(64, 64);
    const bool painted = s != nullptr && engine.mp_surface_clear(s, 0xFF3366CC) == MP_OK && engine.mp_surface_color_at(s, 10, 10) == 0xFF3366CC;
    engine.mp_surface_destroy(s);
    int32_t warning = 0;
    return painted && engine.mpl_choose_system(MPL_POLICY_X11, 1, nullptr, nullptr, 1, 1, &warning, nullptr) == MPL_SYSTEM_X11;
}

// ---- what the process shares --------------------------------------------------------------------------------------------

#if defined(_WIN32)
// A fault in C++ is still C++'s to handle, with the runtime's own handler in front of it.
bool cpp_handles_its_fault() {
    __try {
        *static_cast<volatile int*>(nullptr) = 1;
    } __except (GetExceptionCode() == EXCEPTION_ACCESS_VIOLATION ? EXCEPTION_EXECUTE_HANDLER : EXCEPTION_CONTINUE_SEARCH) {
        return true;
    }
    return false;
}
#else
const std::pair<int, const char*> kSignals[] = {{SIGSEGV, "SEGV"}, {SIGBUS, "BUS"}, {SIGFPE, "FPE"}, {SIGILL, "ILL"}, {SIGABRT, "ABRT"}, {SIGTRAP, "TRAP"},
                                                {SIGINT, "INT"}, {SIGTERM, "TERM"}, {SIGQUIT, "QUIT"}, {SIGPIPE, "PIPE"}, {SIGCHLD, "CHLD"}, {SIGCONT, "CONT"},
                                                {SIGHUP, "HUP"}};
using Handlers = std::vector<void (*)(int)>;
Handlers signal_handlers() {
    Handlers out;
    for (const auto& s : kSignals) {
        struct sigaction a {};
        sigaction(s.first, nullptr, &a);
        out.push_back(a.sa_handler);
    }
    return out;
}
std::string changed(const Handlers& a, const Handlers& b) {
    std::string out;
    for (size_t i = 0; i < a.size(); i++)
        if (a[i] != b[i]) out += std::string(out.empty() ? "" : " ") + kSignals[i].second;
    return out;
}
volatile std::sig_atomic_t terminated = 0;
#endif

bool cpp_catches_its_exception() {
    try {
        throw std::string("mine");
    } catch (const std::string& s) {
        return s == "mine";
    }
}

extern "C" int native_side(int v) { return v * 3; }

// ---- C# --------------------------------------------------------------------------------------------------------------------

#if defined(_WIN32)
#define FXR_FILE "hostfxr.dll"
#else
#define FXR_FILE "libhostfxr.so"
#endif

struct Scripts {
    int (*load)(const char*);
    int (*unload)();
    int (*tick)(const float*, float*, int);
    int (*fails)(int);
    uint64_t (*use_engine)(const void*, cv_world*, ce_world*);
    int (*last_error)(char*, int);
    long long (*allocated)();
    int (*call_back)(int (*)(int), int);
};

std::basic_string<char_t> native_text(const std::string& ascii) { return {ascii.begin(), ascii.end()}; }

Scripts start_dotnet(const fs::path& here, const fs::path& program) {
    const fs::path root = here / "runtime";
    fs::path fxr;
    for (const auto& d : fs::directory_iterator(root / "host" / "fxr")) fxr = d.path() / FXR_FILE;
    void* lib = libs::open(utf8(fxr));
    if (lib == nullptr) give_up(utf8(fxr) + ": " + libs::error());
    const auto init = reinterpret_cast<hostfxr_initialize_for_runtime_config_fn>(libs::symbol(lib, "hostfxr_initialize_for_runtime_config"));
    const auto get = reinterpret_cast<hostfxr_get_runtime_delegate_fn>(libs::symbol(lib, "hostfxr_get_runtime_delegate"));
    const auto close = reinterpret_cast<hostfxr_close_fn>(libs::symbol(lib, "hostfxr_close"));
    if (init == nullptr || get == nullptr || close == nullptr) give_up("hostfxr lacks a function");
    // A path's own characters are char_t: wchar_t on Windows, char elsewhere.
    const hostfxr_initialize_parameters p{sizeof(p), program.c_str(), root.c_str()};
    hostfxr_handle handle = nullptr;
    int rc = init((here / "Host.runtimeconfig.json").c_str(), &p, &handle);
    if (rc < 0 || handle == nullptr) give_up("hostfxr_initialize_for_runtime_config " + std::to_string(rc));
    load_assembly_and_get_function_pointer_fn load = nullptr;
    rc = get(handle, hdt_load_assembly_and_get_function_pointer, reinterpret_cast<void**>(&load));
    close(handle);
    if (rc != 0 || load == nullptr) give_up("hostfxr_get_runtime_delegate " + std::to_string(rc));
    const fs::path dll = here / "Host.dll";
    const auto entry = [&](auto& to, const char* name) {
        void* f = nullptr;
        const int r = load(dll.c_str(), native_text("Bridge.Entry, Host").c_str(), native_text(name).c_str(), UNMANAGEDCALLERSONLY_METHOD, nullptr, &f);
        if (r != 0) give_up(std::string(name) + " " + std::to_string(r));
        to = reinterpret_cast<std::remove_reference_t<decltype(to)>>(f);
    };
    Scripts s{};
    entry(s.load, "Load");
    entry(s.unload, "Unload");
    entry(s.tick, "Tick");
    entry(s.fails, "Fails");
    entry(s.use_engine, "UseEngine");
    entry(s.last_error, "LastError");
    entry(s.allocated, "Allocated");
    entry(s.call_back, "CallBack");
    return s;
}

void run(const fs::path& here, const fs::path& program) {
    // The engine first: its libraries, answers to compare with, and workers that stay busy to the end.
#if !defined(_WIN32)
    const Handlers untouched = signal_handlers();
#endif
    load_engine(here / "engine");
    ce_world* entities = engine.ce_world_create(8);
    const ce_type_desc type{1, 1, 1, 0, 0};
    engine.ce_type_define(entities, 3, &type, nullptr);
    const Land land(2);
    land.look_from(0);
    land.settle();
    const uint64_t answer = ask(land.world, entities);
    check(answer != 0 && ask_new_land(entities) == answer, "engine answers twice the same before .NET starts");
    check(paint_and_platform_answer(), "mason_paint and mason_platform answer");
    check(engine.mpl_start(MPL_POLICY_X11, "headless", 0) == 1 && engine.mpl_system() == MPL_SYSTEM_HEADLESS, "mason_platform starts, without a desktop");
#if !defined(_WIN32)
    const Handlers with_engine = signal_handlers();
    check(with_engine == untouched, "the engine takes no signal handlers");
#endif
    const unsigned rounding = _mm_getcsr() & ~0x3Fu;
    BusyWorkers workers;

    const auto start = Clock::now();
    const Scripts cs = start_dotnet(here, program);
    const std::string v1 = utf8(here / "v1" / "Content.dll"), v2 = utf8(here / "v2" / "Content.dll");
    check(cs.load(v1.c_str()) == 1, "content version 1 loads");
    std::printf("      start to first script: %.0f ms\n", ms(start));

    int own = 0, foreign = 0;
    for (const auto& i : libs::images()) {
        const std::string name = i.path.substr(i.path.find_last_of('/') + 1);
        for (const char* part : {"coreclr", "clrjit", "hostfxr", "hostpolicy", "System.Native", "System.Private"})
            if (name.find(part) != std::string::npos) in_folder(i.path, utf8(here / "runtime")) ? own++ : foreign++;
    }
    check(own >= 4 && foreign == 0, "the runtime comes from the private folder, all of it");
    check(libs::images_with("ck_abi_version").size() == 1, "one image of the engine in the process");

    // What C# must do.
    std::vector<float> positions(1000, 2.f), intents(1000);
    check(cs.tick(positions.data(), intents.data(), 1000) == 1000 && intents[999] == -1.f, "script reads and writes native memory");
    char message[256];
    const auto fails_with = [&](int how, const char* what) {
        message[0] = 0;
        return cs.fails(how) == -1 && cs.last_error(message, sizeof message) > 0 && std::strstr(message, what) != nullptr;
    };
    check(fails_with(0, "InvalidOperationException: goblin has no camp"), "exception arrives as an error");
    check(fails_with(1, "NullReferenceException"), "so does a null reference");
    check(fails_with(2, "DivideByZeroException"), "and a division by zero");

    // The engine with C# beside it. The same order as EngineApi in Engine.cs.
    const struct {
        const void* functions[7];
    } api{{reinterpret_cast<const void*>(engine.ck_noise_simplex_fbm), reinterpret_cast<const void*>(engine.ck_noise_destroy),
           reinterpret_cast<const void*>(engine.ck_gen_grid_2d), reinterpret_cast<const void*>(engine.cv_get),
           reinterpret_cast<const void*>(engine.ce_spawn), reinterpret_cast<const void*>(engine.mct_format_read),
           reinterpret_cast<const void*>(engine.mct_last_error)}};
    check(ask(land.world, entities) == answer && ask_new_land(entities) == answer, "engine answers C++ as before, new land included");
    const int before = engine.ce_count(entities, CE_COUNT_PENDING);
    check(cs.use_engine(&api, land.world, entities) == answer, "engine answers C# the same");
    check(engine.ce_count(entities, CE_COUNT_PENDING) == before + 1, "an entity spawned by C# is there for C++");
    check(paint_and_platform_answer(), "mason_paint and mason_platform still answer");
    uint64_t elsewhere = 0;
    int ticked = 0;
    std::thread([&] {
        elsewhere = cs.use_engine(&api, land.world, entities);
        ticked = cs.tick(positions.data(), intents.data(), 1000);
    }).join();
    check(elsewhere == answer && ticked == 1000, "the same on another thread of the host");

    // Speed and garbage, with the workers running.
    const int64_t meshed = workers.meshed;
    for (int round = 0; round < 2; round++) { // let the JIT settle
        for (int i = 0; i < 200000; i++) cs.tick(positions.data(), intents.data(), 1);
        for (int i = 0; i < 50; i++) cs.use_engine(&api, land.world, entities);
        std::this_thread::sleep_for(std::chrono::milliseconds(500));
    }
    std::vector<double> times;
    times.reserve(200);
    const long long bytes = cs.allocated();
    for (int r = 0; r < 200; r++) {
        const auto t = Clock::now();
        for (int i = 0; i < 10000; i++) cs.tick(positions.data(), intents.data(), 1);
        times.push_back(ms(t));
    }
    const bool nothing = cs.allocated() == bytes;
    std::sort(times.begin(), times.end());
    std::printf("      10,000 calls into C#: best %.3f ms, middle %.3f ms, worst of 200 ticks %.3f ms\n", times.front(), times[100], times.back());
    check(times.back() < 5, "10,000 calls stay under 5 ms, a tenth of a server tick");
    check(nothing, "2,000,000 calls allocate nothing");
    int wrong = 0;
    const long long bytes_engine = cs.allocated();
    for (int i = 0; i < 20; i++) wrong += cs.use_engine(&api, land.world, entities) != answer;
    check(wrong == 0 && cs.allocated() == bytes_engine, "neither do 1.3 million engine calls from C#");
    cs.call_back(native_side, 200000);
    const auto t = Clock::now();
    cs.call_back(native_side, 10000);
    std::printf("      10,000 calls back into C++: %.3f ms\n", ms(t));

    // Reloading.
    bool gone = true, right = true;
    double reload = 0;
    for (int i = 0; i < 20; i++) {
        const int want = i % 2 == 0 ? 2 : 1;
        const auto from = Clock::now();
        gone &= cs.unload() == 1;
        gone &= cs.load((want == 2 ? v2 : v1).c_str()) == want;
        reload += ms(from);
        right &= cs.use_engine(&api, land.world, entities) == answer && ask(land.world, entities) == answer;
    }
    check(gone, "20 reloads: the new version answers, the old one is freed");
    std::printf("      one reload: %.2f ms\n", reload / 20);
    check(right, "engine answers C# and C++ the same after each of them");
    check(ask_new_land(entities) == answer, "and makes the same new land");
    check(cs.tick(positions.data(), intents.data(), 1000) == 1000, "ticks after reloading");
    std::printf("      the engine's workers built %lld meshes meanwhile\n", static_cast<long long>(workers.meshed - meshed));
    check(workers.meshed > meshed, "the engine's workers were at work");

    // What .NET does to the process.
    check((_mm_getcsr() & ~0x3Fu) == rounding, "floating point mode as before");
    check(cpp_catches_its_exception(), "C++ catches its own exceptions");
#if defined(_WIN32)
    check(cpp_handles_its_fault(), "C++ handles its own access violation");
#else
    std::printf("      signal handlers .NET took: %s\n", changed(with_engine, signal_handlers()).c_str());
    struct sigaction mine {};
    mine.sa_handler = [](int) { terminated = 1; };
    sigaction(SIGTERM, &mine, nullptr);
    std::raise(SIGTERM);
    check(terminated == 1, "a SIGTERM handler the host sets afterwards is the one that runs");
    check(fails_with(1, "NullReferenceException"), "null references still arrive as errors");
#endif
    check(cs.unload() == 1, "content unloads at the end");
    engine.ce_world_destroy(entities);
    engine.mpl_stop();
}

} // namespace

int main(int argc, char** argv) {
    if (argc < 2) give_up("usage: dotnet_host <folder> [leave-running]");
    const fs::path here = fs::canonical(fs::path(argv[1])), program = fs::absolute(fs::path(argv[0]));
    if (argc > 2 && std::strcmp(argv[2], "leave-running") == 0) {
        // A host that returns without stopping anything: workers at work, content loaded.
        load_engine(here / "engine");
        auto* workers = new BusyWorkers;
        const Scripts cs = start_dotnet(here, program);
        if (cs.load(utf8(here / "v1" / "Content.dll").c_str()) != 1) give_up("content does not load");
        while (workers->meshed == 0) std::this_thread::sleep_for(std::chrono::milliseconds(1));
        std::printf("leaving\n");
        return 0;
    }
    run(here, program);
    if (failed != 0) std::printf("%d checks FAILED\n", failed);
    else std::printf("all checks passed\n");
    return failed != 0;
}
