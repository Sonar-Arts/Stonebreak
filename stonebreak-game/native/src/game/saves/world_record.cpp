#include "game/error.hpp"
#include "game/java.hpp"
#include "game/saves/fields.hpp"
#include "game/saves/records.hpp"
#include "game/saves/text.hpp"
#include "game/weather/weather.hpp"

#include <algorithm>
#include <span>

namespace stonebreak::saves {

namespace {

constexpr std::string_view kWeather[] = {"CLEAR", "CLOUDY", "RAIN", "STORM", "AUTO"};
constexpr std::string_view kGenerators[] = {"STANDARD", "DIFFUSION"};  // SBG_TERRAIN_*
constexpr std::string_view kScales[] = {"ONE_TO_FOUR", "ONE_TO_TWO", "ONE_TO_ONE"};
constexpr std::string_view kClimates[] = {"BELTS", "ZONES", "LATITUDE"};

// The model of every world saved without one.
constexpr std::string_view kFirstModel = "checkpoints/v4";

int32_t named(std::span<const std::string_view> names, const std::optional<std::string_view>& name, int32_t otherwise) {
    if (!name) return otherwise;
    const auto it = std::find_if(names.begin(), names.end(), [n = java::trim(*name)](std::string_view one) { return java::equals_ignore_case(one, n); });
    return it == names.end() ? otherwise : static_cast<int32_t>(it - names.begin());
}

std::string_view name_of(std::span<const std::string_view> names, int32_t i, const char* what) {
    if (i < 0 || static_cast<size_t>(i) >= names.size()) throw Error(std::string("no ") + what + " " + std::to_string(i));
    return names[static_cast<size_t>(i)];
}

// A version number of the game's own; what nobody knows is the oldest.
int32_t version(const Fields& f, std::string_view key, int32_t oldest, int32_t newest) {
    const int64_t v = f.whole_long(key, oldest);
    return v < oldest || v > newest ? oldest : static_cast<int32_t>(v);
}

WorldRecord read_fields(const Fields& f) {
    WorldRecord w;
    w.seed = f.need_long("seed");
    w.name = f.need_text("worldName");
    if (const auto at = f.xyz("spawnPosition")) {
        for (size_t i = 0; i < 3; i++) w.spawn[i] = parse_double((*at)[i]).value_or(0);
    }
    w.explicit_spawn = f.flag("hasExplicitSpawn", false);
    w.created = LocalTime::read(f.need_text("creationTime"));
    w.last_played = LocalTime::read(f.need_text("lastPlayed"));
    w.played_ms = f.need_long("totalPlayTimeMillis");
    w.ticks = f.whole_long("worldTimeTicks", w.ticks);
    w.cheats = f.flag("cheatsEnabled", false);
    w.pvp = f.flag("pvpEnabled", false);
    w.weather_seconds = f.whole_long("weatherSeconds", 0);
    w.weather = named(kWeather, f.text("weatherMode"), SBG_WEATHER_AUTO);
    if (const auto zones = f.text("weatherZones")) w.zones = weather::parse_zones(*zones);
    w.supercells = f.text("supercells").value_or("");
    w.format = f.whole("formatVersion", SBG_OLD_SAVE_FORMAT);
    w.generator = named(kGenerators, f.text("generatorType"), SBG_TERRAIN_MODEL);  // before one could choose, there was only this
    w.terrain_scale = named(kScales, f.text("terrainScale"), SBG_DEFAULT_TERRAIN_SCALE);
    w.climate = named(kClimates, f.text("climateLayout"), SBG_DEFAULT_CLIMATE_LAYOUT);
    w.height_curve = version(f, "heightCurve", SBG_OLDEST_CURVE, SBG_CURRENT_CURVE);
    w.features = version(f, "worldFeatures", SBG_OLDEST_FEATURES, SBG_CURRENT_FEATURES);
    w.standard_shape = version(f, "standardShape", SBG_OLDEST_SHAPE, SBG_CURRENT_SHAPE);
    const auto model = f.text("terrainModel");
    if (!model || blank(*model)) {
        w.model = kFirstModel;
    } else {
        w.model = java::trim(*model);
        std::replace(w.model.begin(), w.model.end(), '\\', '/');
        if (w.model.empty()) throw Error("a terrain model needs a path");
        w.model_id = java::trim(f.text("terrainModelId").value_or(""));
    }
    w.min_y = f.whole_long("minY", SBG_OLD_MIN_Y);
    w.max_y = f.whole_long("maxY", SBG_OLD_MAX_Y);
    w.cube_edge = f.whole("cubeEdge", SBG_OLD_CUBE_EDGE);
    w.blobs = Blobs::read(f.text("scriptData").value_or(""));
    return w;
}

}  // namespace

WorldRecord WorldRecord::read(std::string_view bytes) {
    const std::string text = repaired(bytes);
    try {
        return read_fields(Fields(text));
    } catch (const Error& e) {
        throw Error(std::string("Failed to deserialize WorldData: ") + e.what());
    }
}

std::string WorldRecord::text() const {
    std::string out = "{\n";
    const auto plain = [&](std::string_view key, std::string_view value) {
        out += "  \"";
        out += key;
        out += "\": ";
        out += value;
        out += ",\n";
    };
    const auto quoted = [&](std::string_view key, std::string_view value) {
        std::string s = "\"";
        escape(s, value);
        plain(key, s += '"');
    };
    const auto flag = [&](std::string_view key, bool value) { plain(key, value ? "true" : "false"); };

    plain("seed", std::to_string(seed));
    quoted("worldName", name);
    out += "  \"spawnPosition\": {\n    \"x\": " + number(spawn[0]) + ",\n    \"y\": " + number(spawn[1]) + ",\n    \"z\": " + number(spawn[2]) + "\n  },\n";
    flag("hasExplicitSpawn", explicit_spawn);
    quoted("creationTime", created.text());
    quoted("lastPlayed", last_played.text());
    plain("totalPlayTimeMillis", std::to_string(played_ms));
    plain("worldTimeTicks", std::to_string(ticks));
    flag("cheatsEnabled", cheats);
    flag("pvpEnabled", pvp);
    plain("weatherSeconds", std::to_string(weather_seconds));
    quoted("weatherMode", name_of(kWeather, weather, "weather"));
    quoted("weatherZones", weather::format(zones));
    if (!supercells.empty()) quoted("supercells", supercells);
    plain("formatVersion", std::to_string(format));
    quoted("generatorType", name_of(kGenerators, generator, "generator"));
    quoted("terrainScale", name_of(kScales, terrain_scale, "terrain scale"));
    quoted("climateLayout", name_of(kClimates, climate, "climate layout"));
    plain("heightCurve", std::to_string(height_curve));
    plain("worldFeatures", std::to_string(features));
    plain("standardShape", std::to_string(standard_shape));
    quoted("terrainModel", model);
    quoted("terrainModelId", model_id);
    plain("minY", std::to_string(min_y));
    plain("maxY", std::to_string(max_y));
    plain("cubeEdge", std::to_string(cube_edge));
    if (!blobs.empty()) quoted("scriptData", blobs.text());
    out.erase(out.size() - 2);
    return out += "\n}";
}

}  // namespace stonebreak::saves
