#include "server/config.hpp"

#include "mason/host/settings.hpp"
#include "stonebreak/saves.h"

#include <charconv>
#include <functional>
#include <stdexcept>
#include <string_view>

namespace stonebreak::program {

namespace fs = std::filesystem;

fs::path path_of(const std::string& utf8) { return std::u8string(reinterpret_cast<const char8_t*>(utf8.data()), utf8.size()); }
std::string text_of(const fs::path& path) {
    const std::u8string text = path.u8string();
    return {reinterpret_cast<const char*>(text.data()), text.size()};
}

namespace {

#if defined(_WIN32)
constexpr const char* kWorldgen = "stonebreak_worldgen.dll";
#elif defined(__APPLE__)
constexpr const char* kWorldgen = "libstonebreak_worldgen.dylib";
#else
constexpr const char* kWorldgen = "libstonebreak_worldgen.so";
#endif

int64_t number(const std::string& name, const std::string& text, int64_t least, int64_t most) {
    int64_t v = 0;
    const auto [end, error] = std::from_chars(text.data(), text.data() + text.size(), v);
    if (error != std::errc() || end != text.data() + text.size() || v < least || v > most) {
        throw std::runtime_error(name + " needs a whole number from " + std::to_string(least) + " to " + std::to_string(most) + ", not '" + text + "'");
    }
    return v;
}

// A seed: a number, or any word, which stands for one as it does in the game.
int64_t seed_of(const std::string& text) {
    int64_t v = 0;
    const auto [end, error] = std::from_chars(text.data(), text.data() + text.size(), v);
    if (error == std::errc() && end == text.data() + text.size()) return v;
    uint32_t h = 0;  // java.lang.String.hashCode, for text of ASCII
    for (const char c : text) h = h * 31 + static_cast<unsigned char>(c);
    return static_cast<int32_t>(h);
}

fs::path saves_folder() {
    std::string out(4096, '\0');
    const int32_t n = sbg_save_folder(SBG_FOLDER_WORLDS, nullptr, nullptr, out.data(), static_cast<int32_t>(out.size()));
    if (n <= 0 || n >= static_cast<int32_t>(out.size())) throw std::runtime_error("no folder for worlds: give one with --data");
    out.resize(static_cast<size_t>(n));
    return path_of(out).parent_path() / "server";
}

}  // namespace

std::string usage() {
    return "stonebreak-server [options]\n"
           "  --data <folder>        where worlds/, logs/ and server.json are (default: the user's own folder for saves, in server/)\n"
           "  --world <name>         the world to open or to make\n"
           "  --seed <number|word>   of a new world\n"
           "  --address <address>    of this machine, to listen on (default: all)\n"
           "  --port <n>             0: any that is free, which is printed\n"
           "  --view <n>             how far players may see, x 16 blocks\n"
           "  --connections <n>, --connections-per-address <n>\n"
           "  --silence <seconds>    until somebody who says nothing is gone\n"
           "  --no-console           do not read commands\n"
           "  --resources <folder>   the game's files\n"
           "  --worldgen <library>   the generator of the land\n"
           "For tests: --chance <n>, --hello-ms <n>, --keepalive-ticks <n>, --outbound-kib <n>\n"
           "world, seed, address, port, view and the connections can also be set in server.json. 'help' in the console lists the commands.\n";
}

Config configure(const std::vector<std::string>& arguments, const fs::path& home) {
    Config c;
    c.resources = home / "resources";
    c.worldgen = home / kWorldgen;
    std::vector<std::function<void()>> given;  // after the file: what is typed counts more
    for (size_t i = 0; i < arguments.size(); i++) {
        const std::string& name = arguments[i];
        if (name == "--help" || name == "-h") {
            c.help = true;
            return c;
        }
        if (name == "--no-console") {
            c.console = false;
            continue;
        }
        if (i + 1 == arguments.size()) throw std::runtime_error(name.starts_with("--") ? name + " needs a value" : "what is '" + name + "'?");
        const std::string value = arguments[++i];
        const auto whole = [&](int32_t& to, int32_t least, int32_t most) {
            const auto v = static_cast<int32_t>(number(name, value, least, most));
            given.emplace_back([&to, v] { to = v; });
        };
        if (name == "--data") c.data = path_of(value);
        else if (name == "--resources") c.resources = path_of(value);
        else if (name == "--worldgen") c.worldgen = path_of(value);
        else if (name == "--world") given.emplace_back([&c, value] { c.world = value; });
        else if (name == "--seed") given.emplace_back([&c, value] { c.seed = seed_of(value); });
        else if (name == "--chance") c.chance = number(name, value, INT64_MIN, INT64_MAX);
        else if (name == "--address") given.emplace_back([&c, value] { c.address = value; });
        else if (name == "--port") whole(c.port, 0, 65535);
        else if (name == "--view") whole(c.view, 2, 64);
        else if (name == "--connections") whole(c.connections, 1, 10000);
        else if (name == "--connections-per-address") whole(c.connections_per_address, 1, 10000);
        else if (name == "--silence") whole(c.silence_seconds, 1, 86400);
        else if (name == "--hello-ms") whole(c.hello_millis, 10, 600000);
        else if (name == "--keepalive-ticks") whole(c.keepalive_ticks, 1, 100000);
        else if (name == "--outbound-kib") whole(c.outbound_kib, 1, 1 << 20);
        else throw std::runtime_error("what is '" + name + "'?");
    }
    if (c.data.empty()) c.data = saves_folder();
    c.data = fs::absolute(c.data);
    fs::create_directories(c.data);

    mason::host::Settings file;
    auto& world = file.add<std::string>("world", c.world);
    auto& seed = file.add<std::string>("seed", "");
    auto& address = file.add<std::string>("address", "");
    auto& port = file.add<int32_t>("port", c.port, {.min = 0, .max = 65535});
    auto& view = file.add<int32_t>("view", c.view, {.min = 2, .max = 64});
    auto& connections = file.add<int32_t>("connections", c.connections, {.min = 1, .max = 10000});
    auto& per_address = file.add<int32_t>("connectionsPerAddress", c.connections_per_address, {.min = 1, .max = 10000});
    auto& silence = file.add<int32_t>("silenceSeconds", c.silence_seconds, {.min = 1, .max = 86400});
    if (!file.load(c.data / "server.json")) file.save(c.data / "server.json");
    c.world = world.get();
    if (!seed.get().empty()) c.seed = seed_of(seed.get());
    c.address = address.get();
    c.port = port.get();
    c.view = view.get();
    c.connections = connections.get();
    c.connections_per_address = per_address.get();
    c.silence_seconds = silence.get();
    for (const auto& set : given) set();

    // It names a folder: nothing that leads out of it.
    const fs::path name = path_of(c.world);
    if (c.world.empty() || name.has_parent_path() || name.has_root_path() || c.world == "." || c.world == ".." || c.world.find_first_of("/\\:*?\"<>|") != std::string::npos) {
        throw std::runtime_error("'" + c.world + "' is no name for a world");
    }
    return c;
}

}  // namespace stonebreak::program
